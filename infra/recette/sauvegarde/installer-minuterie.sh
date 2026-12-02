#!/usr/bin/env bash
# Installe (ou réinstalle) la minuterie de sauvegarde nocturne de la recette. GESTE HUMAIN, compte
# d'administration (root) sur le serveur de recette ; aucun agent ne le lance.
#
# Usage :
#   installer-minuterie.sh HH:MM            écrit les deux unités dans /etc/systemd/system, active la minuterie
#   installer-minuterie.sh --essai HH:MM    écrit les unités dans le dossier FIDJU_UNITES (essai, sans systemctl)
#   installer-minuterie.sh --retirer        arrête et supprime la minuterie
# HH:MM est l'heure de la sauvegarde, en UTC (au Sénégal, UTC et heure locale coïncident). Elle est
# obligatoire : la décision de l'heure (hors des heures d'exploitation) n'est pas prise dans le dépôt,
# runbook infra/runbooks/sauvegarde-restauration.md, section 10.
set -euo pipefail

dossier="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cible=/etc/systemd/system
essai=0

usage() {
  sed -n '2,/^set -euo/p' "${BASH_SOURCE[0]}" | sed '$d; s/^# \{0,1\}//' >&2
  exit 2
}

case "${1:-}" in
  --retirer)
    [ "$(id -u)" -eq 0 ] || { echo "À lancer en root." >&2; exit 1; }
    systemctl disable --now fidju-sauvegarde.timer 2>/dev/null || true
    rm -f "$cible/fidju-sauvegarde.timer" "$cible/fidju-sauvegarde.service"
    systemctl daemon-reload
    echo "Minuterie retirée."
    exit 0
    ;;
  --essai)
    essai=1
    cible="${FIDJU_UNITES:?FIDJU_UNITES manquant (dossier pour l essai)}"
    shift
    ;;
esac

[ "$#" -eq 1 ] || usage
heure="$1"
[[ "$heure" =~ ^([01][0-9]|2[0-3]):[0-5][0-9]$ ]] || {
  echo "Heure invalide : « $heure » (HH:MM attendu, 00:00 à 23:59, UTC)." >&2
  exit 2
}
if [ "$essai" = 0 ] && [ "$(id -u)" -ne 0 ]; then
  echo "À lancer en root." >&2
  exit 1
fi

install -d "$cible"
install -m 0644 "$dossier/fidju-sauvegarde.service" "$cible/fidju-sauvegarde.service"
sed "s/@HEURE@/$heure/g" "$dossier/fidju-sauvegarde.timer.modele" >"$cible/fidju-sauvegarde.timer"
chmod 0644 "$cible/fidju-sauvegarde.timer"
grep -qxF "OnCalendar=*-*-* ${heure}:00 UTC" "$cible/fidju-sauvegarde.timer" || {
  echo "Minuterie mal écrite." >&2
  exit 1
}

if [ "$essai" = 1 ]; then
  echo "Unités écrites dans $cible (essai)."
  exit 0
fi
systemctl daemon-reload
systemctl enable --now fidju-sauvegarde.timer
systemctl list-timers fidju-sauvegarde.timer --no-pager
