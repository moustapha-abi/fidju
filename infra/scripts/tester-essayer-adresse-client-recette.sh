#!/usr/bin/env bash
# Essai de infra/scripts/essayer-adresse-client-recette.sh, sans docker : un faux serveur local (Python) joue le cœur
# derrière le frontal, avec le comportement voulu pour chaque cas. Il prouve que l'essai de l'adresse du client
#   - RÉUSSIT quand l'adresse comptée est celle de la connexion (20 et 60 appels admis par adresse, puis 429) ;
#   - ÉCHOUE quand le compteur suit X-Forwarded-For, X-Real-IP ou Forwarded (un client choisit son adresse), ou quand tous les
#     clients partagent un seul compteur (adresse du frontal comptée à la place de celle du client) ;
#   - s'ARRÊTE (code 2) quand la route est fermée (401), sans rien conclure.
# Ce que cet essai ne prouve PAS : le comportement du vrai Caddy et du vrai cœur. C'est le rôle du job « Client du cœur en
# recette » (étape « Adresse réelle du client derrière le frontal »), qui joue le script sur la vraie pile.
# Les clients sont des adresses de boucle locale (127.0.0.11 à 127.0.0.16). Aucun secret, aucun réseau extérieur.
# Usage : infra/scripts/tester-essayer-adresse-client-recette.sh
set -uo pipefail

racine="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
essai="$racine/infra/scripts/essayer-adresse-client-recette.sh"
dossier="$(mktemp -d)"
PID_SERVEUR=""
arreter() { if [ -n "$PID_SERVEUR" ]; then kill "$PID_SERVEUR" 2>/dev/null; wait "$PID_SERVEUR" 2>/dev/null; PID_SERVEUR=""; fi; }
trap 'arreter; rm -rf "$dossier"' EXIT
echecs=0
ok() { printf '  [ok]     %s\n' "$*"; }
ko() { printf '  [ÉCHEC]  %s\n' "$*"; echecs=$((echecs + 1)); }
for outil in curl python3; do command -v "$outil" >/dev/null || { echo "Outil manquant : $outil" >&2; exit 2; }; done

cat > "$dossier/faux-coeur.py" <<'PYTHON'
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

mode = sys.argv[1]
LIMITES = {"/api/v1/auth/otp/requests": 20, "/api/v1/auth/otp/verifications": 60}
compteurs = {chemin: {} for chemin in LIMITES}


def adresse_comptee(h):
    pair = h.client_address[0]
    if mode == "partage":
        return "tous"
    if mode == "xff" and h.headers.get("X-Forwarded-For"):
        return h.headers.get_all("X-Forwarded-For")[0].split(",")[0].strip()
    if mode == "realip" and h.headers.get("X-Real-IP"):
        return h.headers["X-Real-IP"].strip()
    if mode == "forwarded" and h.headers.get("Forwarded"):
        return h.headers["Forwarded"].split("for=")[1].split(";")[0]
    return pair


class Faux(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_POST(self):
        chemin = self.path
        self.rfile.read(int(self.headers.get("Content-Length", 0)))
        if chemin not in LIMITES:
            code = 404
        elif mode == "ferme":
            code = 401
        else:
            cle = adresse_comptee(self)
            n = compteurs[chemin].get(cle, 0) + 1
            compteurs[chemin][cle] = n
            code = 400 if n <= LIMITES[chemin] else 429
        self.send_response(code)
        self.send_header("Content-Length", "0")
        self.end_headers()


serveur = ThreadingHTTPServer(("127.0.0.1", 0), Faux)
print(serveur.server_address[1], flush=True)
serveur.serve_forever()
PYTHON

SOURCES="127.0.0.11 127.0.0.12 127.0.0.13 127.0.0.14 127.0.0.15 127.0.0.16"
jouer() { # mode ; sortie dans $dossier/sortie, code dans $code
  arreter; rm -f "$dossier/port"
  python3 -I "$dossier/faux-coeur.py" "$1" > "$dossier/port" 2>/dev/null &
  PID_SERVEUR=$!
  local fin=$((SECONDS + 10))
  until [ -s "$dossier/port" ]; do [ "$SECONDS" -lt "$fin" ] || { echo "Faux serveur non démarré." >&2; exit 2; }; sleep 0.1; done
  "$essai" --sans-docker "http://127.0.0.1:$(<"$dossier/port")" --sources "$SOURCES" > "$dossier/sortie" 2>&1
  code=$?
}
attendu() { # description, code attendu, motif attendu dans la sortie (facultatif)
  if [ "$code" != "$2" ]; then ko "$1 : code $code au lieu de $2"; sed 's/^/           /' "$dossier/sortie" | tail -n 25; return; fi
  if [ -n "${3:-}" ] && ! grep -qE -- "$3" "$dossier/sortie"; then ko "$1 : motif « $3 » absent"; sed 's/^/           /' "$dossier/sortie" | tail -n 25; return; fi
  ok "$1"
}

echo "Comportement attendu : adresse de la connexion comptée"
jouer fidele
attendu "compteur par adresse de connexion : l'essai réussit" 0 "Résultat : 10 cas conformes."
for motif in 'requestOtp, client A .* attendu : 21 \| obtenu : 21' 'verifyOtp, client C .* attendu : 61 \| obtenu : 61'; do
  if ! grep -qE "$motif" "$dossier/sortie"; then ko "rang du premier 429 absent du tableau : $motif"; fi
done

echo "Pannes : l'essai doit échouer"
jouer xff
attendu "le compteur suit X-Forwarded-For" 1 "ÉCART +[a-zA-Z]+, client C qui change"
jouer realip
attendu "le compteur suit X-Real-IP" 1 "ÉCART +[a-zA-Z]+, client C qui change"
jouer forwarded
attendu "le compteur suit Forwarded" 1 "ÉCART +[a-zA-Z]+, client C qui change"
jouer partage
attendu "un seul compteur pour tous les clients" 1 "ÉCART +[a-zA-Z]+, client B \\(autre adresse\\)"

echo "Précondition"
jouer ferme
attendu "route fermée (401) : arrêt sans conclusion" 2 "Route fermée ou cœur absent"

echo "Mode docker réservé à la CI"
for valeur in "" false; do
  if [ -z "$valeur" ]; then env -u GITHUB_ACTIONS "$essai" > "$dossier/sortie" 2>&1; else GITHUB_ACTIONS="$valeur" "$essai" > "$dossier/sortie" 2>&1; fi
  code=$?
  attendu "hors CI (GITHUB_ACTIONS=« $valeur ») : refus avant toute action" 2 "refusé hors CI"
done

echo
if [ "$echecs" -eq 0 ]; then echo "Tous les essais sont passés."; else echo "$echecs essai(s) en échec." >&2; exit 1; fi
