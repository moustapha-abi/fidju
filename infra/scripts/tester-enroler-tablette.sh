#!/usr/bin/env bash
# Essai de infra/scripts/enroler-tablette.sh sans Keycloak : un FAUX serveur d'administration (python3,
# 127.0.0.1, port libre) garde en mémoire les clients créés et enregistre chaque requête reçue. Aucun
# secret réel : le secret du compte de service et la clé publique sont fabriqués ici, pour l'essai.
#
# Ce que l'essai prouve (issue #641, L1-OPS-02a ; ADR 0087, format `fidju-tablette-<UUID>` copié par le
# back-office) :
#   1. `creer`, `controler` et `desactiver` visent le MÊME client fidju-tablette-<UUID> que l'<id> soit
#      `fidju-tablette-<UUID>` ou `<UUID>` : nom affiché, kid et JWKS compris, sans jamais fabriquer
#      `fidju-tablette-fidju-tablette-…` ; un client voisin n'est pas touché ;
#   2. un préfixe doublé, un préfixe seul, une valeur vide, une majuscule, un espace ou un retour à la
#      ligne sont refusés AVANT tout appel réseau (le faux serveur ne reçoit rien), code 2, message en
#      français ;
#   3. les identifiants courts de essayer-connexion-chauffeur.sh (`ci-chauffeur-<hex>`) et du développement
#      (`dev-1`) restent acceptés.
#
# Autre version du script à essayer (par exemple l'ancienne, pour vérifier que l'essai la refuse) :
#   FIDJU_ENROLER_TABLETTE=/chemin/enroler-tablette.sh infra/scripts/tester-enroler-tablette.sh
# (le fichier controler-clients-tablette.sh doit se trouver dans le même dossier).
# Lancé par la CI (job « Pile de recette »). Outils : bash, curl, jq, openssl, python3.
set -uo pipefail
ici="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
outil="${FIDJU_ENROLER_TABLETTE:-$ici/enroler-tablette.sh}"
[ -f "$outil" ] || { echo "script introuvable : $outil" >&2; exit 2; }
dossier="$(mktemp -d)"
pid_serveur=""
arreter() { [ -z "$pid_serveur" ] || kill "$pid_serveur" 2>/dev/null; rm -rf "$dossier"; }
trap arreter EXIT
echecs=0
ok() { printf '  [ok]     %s\n' "$*"; }
ko() { printf '  [ÉCHEC]  %s\n' "$*"; echecs=$((echecs + 1)); }

# --- Faux serveur d'administration Keycloak ------------------------------------------------------------------
cat >"$dossier/faux-keycloak.py" <<'PY'
import json, sys, urllib.parse
from http.server import BaseHTTPRequestHandler, HTTPServer

journal, fichier_port, secret_attendu = sys.argv[1], sys.argv[2], sys.argv[3]
SCOPES = ["acr", "basic", "profile", "roles", "web-origins"]
etat = {"clients": {}, "n": 0}


class H(BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def repondre(self, code, corps=None):
        donnees = b"" if corps is None else json.dumps(corps).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(donnees)))
        self.end_headers()
        self.wfile.write(donnees)

    def traiter(self, methode):
        url = urllib.parse.urlsplit(self.path)
        brut = self.rfile.read(int(self.headers.get("Content-Length") or 0)).decode()
        chemin = url.path[len("/auth"):] if url.path.startswith("/auth/") else url.path
        q = urllib.parse.parse_qs(url.query, keep_blank_values=True)
        if chemin == "/__reset":
            etat["clients"].clear(); etat["n"] = 0
            open(journal, "w").close()
            return self.repondre(204)
        if chemin == "/__etat":
            return self.repondre(200, {c["clientId"]: c["enabled"] for c in etat["clients"].values()})
        # Journal : jamais le secret (le corps du jeton n'est pas écrit).
        corps = None
        if brut and not chemin.endswith("/protocol/openid-connect/token"):
            try:
                corps = json.loads(brut)
            except ValueError:
                corps = brut
        with open(journal, "a") as f:
            f.write(json.dumps({"methode": methode, "chemin": chemin, "q": q, "corps": corps}, ensure_ascii=False) + "\n")
        if chemin == "/realms/master/protocol/openid-connect/token":
            champs = urllib.parse.parse_qs(brut)
            if champs.get("client_secret", [""])[0] != secret_attendu:
                return self.repondre(401, {"error": "unauthorized_client"})
            return self.repondre(200, {"access_token": "jeton-factice-" + "x" * 20})
        racine = "/admin/realms/fidju/"
        if not chemin.startswith(racine):
            return self.repondre(404, {"error": "inconnu"})
        r = chemin[len(racine):].split("/")
        cl = etat["clients"]
        if r == ["clients"] and methode == "GET":
            val = q.get("clientId", [""])[0]
            exact = "search" not in q
            return self.repondre(200, [c for c in cl.values() if (c["clientId"] == val if exact else c["clientId"].startswith(val))])
        if r == ["clients"] and methode == "POST":
            if any(c["clientId"] == corps["clientId"] for c in cl.values()):
                return self.repondre(409, {"errorMessage": "Client already exists"})
            etat["n"] += 1
            ident = "kc-%d" % etat["n"]
            cl[ident] = dict(corps, id=ident, protocolMappers=[])
            return self.repondre(201)
        if r == ["client-scopes"]:
            return self.repondre(200, [{"id": "portee-" + n, "name": n} for n in SCOPES])
        if r == ["roles", "DRIVER"]:
            return self.repondre(200, {"id": "role-driver", "name": "DRIVER"})
        if r[0] == "clients" and len(r) >= 2 and r[1] in cl:
            c = cl[r[1]]
            suite = r[2:]
            if not suite and methode == "GET":
                return self.repondre(200, c)
            if not suite and methode == "PUT":
                cl[r[1]] = dict(corps, id=r[1], protocolMappers=c["protocolMappers"])
                return self.repondre(204)
            if suite == ["default-client-scopes"]:
                return self.repondre(200, [{"id": "portee-" + n, "name": n} for n in c["defaultClientScopes"]])
            if suite == ["optional-client-scopes"]:
                return self.repondre(200, [])
            if suite[:1] in (["default-client-scopes"], ["optional-client-scopes"]):
                return self.repondre(204)
            if suite == ["protocol-mappers", "models"] and methode == "GET":
                return self.repondre(200, [{"id": "m-" + m["name"], "name": m["name"]} for m in c["protocolMappers"]])
            if suite == ["protocol-mappers", "models"] and methode == "POST":
                c["protocolMappers"].append(corps)
                return self.repondre(201)
            if suite[:2] == ["protocol-mappers", "models"]:
                return self.repondre(204)
            if suite == ["scope-mappings", "realm"] and methode == "GET":
                return self.repondre(200, [{"id": "role-driver", "name": "DRIVER"}])
            if suite == ["scope-mappings"]:
                return self.repondre(200, {})
            if suite == ["scope-mappings", "realm"]:
                return self.repondre(204)
        return self.repondre(404, {"error": "route inconnue du faux serveur : %s %s" % (methode, chemin)})

    def do_GET(self): self.traiter("GET")
    def do_POST(self): self.traiter("POST")
    def do_PUT(self): self.traiter("PUT")
    def do_DELETE(self): self.traiter("DELETE")


serveur = HTTPServer(("127.0.0.1", 0), H)
with open(fichier_port, "w") as f:
    f.write(str(serveur.server_address[1]))
serveur.serve_forever()
PY

secret="secret-factice-essai-enrolement"
journal="$dossier/requetes.jsonl"
: >"$journal"
python3 -I "$dossier/faux-keycloak.py" "$journal" "$dossier/port" "$secret" &
pid_serveur=$!
for _ in $(seq 1 50); do [ -s "$dossier/port" ] && break; sleep 0.1; done
[ -s "$dossier/port" ] || { echo "faux serveur non démarré" >&2; exit 2; }
port="$(<"$dossier/port")"
admin="http://127.0.0.1:$port/auth"
etat() { curl --silent --noproxy '*' "http://127.0.0.1:$port/__etat"; }
remettre_a_zero() { curl --silent --noproxy '*' --request POST "http://127.0.0.1:$port/__reset" >/dev/null; }

# Clé publique factice (EC P-256), fabriquée pour l'essai.
openssl ecparam -name prime256v1 -genkey -noout 2>/dev/null | openssl pkey -pubout -out "$dossier/cle.pem" 2>/dev/null
[ -s "$dossier/cle.pem" ] || { echo "clé d'essai non fabriquée" >&2; exit 2; }

# lancer <valeur de <id>> <action> [options] : sortie et code dans $sortie et $code ; secret sur l'entrée standard.
lancer() {
  local id="$1" action="$2"; shift 2
  sortie="$(printf '%s' "$secret" | "$outil" "$action" "$id" "$@" "$admin" fidju-essai 2>&1)"
  code=$?
}
nb() { wc -l <"$journal" | tr -d ' '; }
depuis() { tail -n +"$(($1 + 1))" "$journal"; } # requêtes reçues après la ligne $1

uuid=7b5c1c3e-9f0a-4b8e-8d2a-0c4f6e1a2b3d
autre=11111111-2222-4333-8444-555555555555

# --- Critère 1 : les deux formes visent le même client, pour les trois actions ---------------------------
for forme in "$uuid" "fidju-tablette-$uuid"; do
  remettre_a_zero
  voisin="fidju-tablette-$autre"
  lancer "$autre" creer --cle-publique "$dossier/cle.pem" # un client voisin, qui ne doit jamais être touché
  [ "$code" = 0 ] || ko "client voisin non créé (code $code) : $sortie"
  client="fidju-tablette-$uuid"

  n="$(nb)"
  lancer "$forme" creer --cle-publique "$dossier/cle.pem"
  nouvelles="$(depuis "$n")"
  if [ "$code" = 0 ] && jq -e -s --arg c "$client" --arg u "$uuid" '
      any(.[]; .methode == "POST" and .chemin == "/admin/realms/fidju/clients"
        and .corps.clientId == $c and .corps.name == ("Tablette " + $u)
        and (.corps.attributes["jwks.string"] | fromjson | .keys[0].kid) == ("tablette-" + $u))' <<<"$nouvelles" >/dev/null; then
    ok "creer $forme : client $client (nom affiché, kid et JWKS)"
  else
    ko "creer $forme : client $client attendu avec son nom, son kid et son JWKS (code $code ; sortie : $sortie ; requêtes : $(jq -c '[.methode, .chemin, .corps.clientId, .corps.name]' <<<"$nouvelles" | head -n 6 | tr '\n' ' '))"
  fi
  if grep -q 'fidju-tablette-fidju-tablette' <<<"$nouvelles"; then ko "creer $forme : un client à préfixe doublé a été demandé"; else ok "creer $forme : aucun préfixe doublé dans les requêtes"; fi
  # Toute requête qui nomme un client nomme le bon (ou la recherche par préfixe de controler-tous).
  if jq -e -s --arg c "$client" 'all(.[] | .q.clientId[]?; . == $c or . == "fidju-tablette-")' <<<"$nouvelles" >/dev/null; then
    ok "creer $forme : seul $client est nommé dans les recherches"
  else
    ko "creer $forme : une recherche nomme un autre client"
  fi

  n="$(nb)"
  lancer "$forme" controler --cle-publique "$dossier/cle.pem"
  nouvelles="$(depuis "$n")"
  if [ "$code" = 0 ] && grep -qF "Client $client conforme." <<<"$sortie" &&
     jq -e -s --arg c "$client" 'any(.[]; .methode == "GET" and .chemin == "/admin/realms/fidju/clients" and .q.clientId == [$c] and (.q.search | not))' <<<"$nouvelles" >/dev/null; then
    ok "controler $forme : client $client lu et conforme, clé vérifiée"
  else
    ko "controler $forme : client $client attendu conforme (code $code ; sortie : $sortie)"
  fi

  n="$(nb)"
  lancer "$forme" desactiver
  nouvelles="$(depuis "$n")"
  if [ "$code" = 0 ] && [ "$(etat | jq -c --arg c "$client" --arg v "$voisin" '[.[$c], .[$v]]')" = '[false,true]' ] &&
     jq -e -s --arg c "$client" 'any(.[]; .methode == "GET" and .q.clientId == [$c])' <<<"$nouvelles" >/dev/null; then
    ok "desactiver $forme : $client désactivé, le client voisin reste actif"
  else
    ko "desactiver $forme : $client devait être désactivé et le voisin rester actif (code $code ; état : $(etat) ; sortie : $sortie)"
  fi
done

# Deux formes sur le même client : un seul client existe, mis à jour (pas de second client à préfixe doublé).
remettre_a_zero
lancer "$uuid" creer --cle-publique "$dossier/cle.pem"
lancer "fidju-tablette-$uuid" creer --cle-publique "$dossier/cle.pem"
if [ "$code" = 0 ] && [ "$(etat | jq -c 'keys')" = "[\"fidju-tablette-$uuid\"]" ]; then
  ok "creer deux fois (UUID seul puis forme préfixée) : un seul client, remis à l'état voulu"
else
  ko "creer deux fois : un seul client fidju-tablette-$uuid attendu (code $code ; état : $(etat))"
fi

# --- Identifiants courts : acceptés, comme avant ---------------------------------------------------------------
for court in ci-chauffeur-a1b2c3 dev-1; do
  for forme in "$court" "fidju-tablette-$court"; do
    remettre_a_zero
    lancer "$forme" creer --cle-publique "$dossier/cle.pem"
    if [ "$code" = 0 ] && [ "$(etat | jq -c 'keys')" = "[\"fidju-tablette-$court\"]" ]; then
      ok "identifiant court accepté : $forme -> fidju-tablette-$court"
    else
      ko "identifiant court $forme : client fidju-tablette-$court attendu (code $code ; état : $(etat) ; sortie : $sortie)"
    fi
  done
done

# --- Critère 2 : refus avant tout appel réseau, code 2, message en français -----------------------------------
# refus <nom> <valeur de <id>> <fragment attendu du message>
refus() {
  local nom="$1" valeur="$2" motif="$3" action avant
  for action in creer controler desactiver; do
    avant="$(nb)"
    if [ "$action" = creer ]; then lancer "$valeur" creer --cle-publique "$dossier/cle.pem"; else lancer "$valeur" "$action"; fi
    if [ "$code" = 2 ] && [ "$(nb)" = "$avant" ] && grep -qF -- "$motif" <<<"$sortie"; then
      ok "$action refusé, aucune requête : $nom"
    else
      ko "$action : $nom devait être refusé (code 2, message contenant « $motif », aucune requête) : code $code, $(($(nb) - avant)) requête(s), sortie : $sortie"
    fi
  done
}
remettre_a_zero
refus "préfixe doublé" "fidju-tablette-fidju-tablette-$uuid" "répété"
refus "préfixe doublé sur un identifiant court" "fidju-tablette-fidju-tablette-dev-1" "répété"
refus "préfixe triplé" "fidju-tablette-fidju-tablette-fidju-tablette-$uuid" "répété"
refus "préfixe seul" "fidju-tablette-" "incomplet"
refus "préfixe sans tiret final" "fidju-tablette" "incomplet"
refus "valeur vide" "" "vide"
refus "majuscules dans l'UUID" "7B5C1C3E-9F0A-4B8E-8D2A-0C4F6E1A2B3D" "invalide"
refus "préfixe en majuscules" "FIDJU-TABLETTE-$uuid" "invalide"
refus "UUID en majuscules après le préfixe" "fidju-tablette-7B5C1C3E-9F0A-4B8E-8D2A-0C4F6E1A2B3D" "invalide"
refus "espace avant" " $uuid" "invalide"
refus "espace après" "fidju-tablette-$uuid " "invalide"
refus "espace au milieu" "fidju-tablette-7b5c 1c3e" "invalide"
refus "retour à la ligne après l'UUID" "$uuid"$'\n' "invalide"
refus "retour à la ligne après l'identifiant préfixé" "fidju-tablette-$uuid"$'\n' "invalide"
refus "deux lignes" "fidju-tablette-$uuid"$'\n'"fidju-tablette-$autre" "invalide"
refus "retour chariot" "fidju-tablette-$uuid"$'\r' "invalide"
refus "tiret au début" "-$uuid" "invalide"
refus "caractère hors alphabet" "fidju-tablette-$uuid;ls" "invalide"
refus "option prise pour l'identifiant" "--cle-publique" "invalide"

# Locale du poste : le refus des majuscules ne dépend pas de la langue (si une locale UTF-8 est installée).
for loc in fr_FR.UTF-8 fr_FR.utf8 C.UTF-8 C.utf8 en_US.UTF-8 en_US.utf8; do
  locale -a 2>/dev/null | grep -qx "$loc" || continue
  avant="$(nb)"
  sortie="$(printf '%s' "$secret" | LC_ALL="$loc" "$outil" controler "FIDJU-TABLETTE-$uuid" "$admin" fidju-essai 2>&1)"; code=$?
  if [ "$code" = 2 ] && [ "$(nb)" = "$avant" ] && grep -q 'invalide' <<<"$sortie"; then ok "locale $loc : majuscules refusées avant tout appel"; else ko "locale $loc : majuscules (code $code ; sortie : $sortie)"; fi
done

# controler-tous n'a pas d'<id> : il reste accepté, et ne fabrique aucun client.
remettre_a_zero
sortie="$(printf '%s' "$secret" | "$outil" controler-tous "$admin" fidju-essai 2>&1)"; code=$?
if [ "$code" = 0 ]; then ok "controler-tous : inchangé (aucun client, aucun écart)"; else ko "controler-tous : code $code ; sortie : $sortie"; fi

# Contre-épreuve : le faux serveur refuse un mauvais secret (l'essai ne passe donc pas par hasard).
remettre_a_zero
sortie="$(printf '%s' "mauvais-secret" | "$outil" controler "$uuid" "$admin" fidju-essai 2>&1)"; code=$?
if [ "$code" = 1 ] && grep -q 'refusé' <<<"$sortie"; then ok "contre-épreuve : un mauvais secret est refusé par le faux serveur"; else ko "contre-épreuve : mauvais secret (code $code ; sortie : $sortie)"; fi

[ "$echecs" -eq 0 ] || { printf '%d essai(s) en échec.\n' "$echecs"; exit 1; }
echo "Enrôlement d'une tablette : tous les essais passent."
