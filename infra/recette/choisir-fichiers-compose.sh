#!/usr/bin/env bash
# Choisit les fichiers docker compose de la pile de recette : compose.yaml seul, ou avec l'extension de
# sauvegarde pgBackRest (compose.sauvegarde.yaml, ADR 0074). Appelé par deployer.sh, et par le job
# « Pile de recette » de infra.yml, qui en éprouve les deux issues.
#
# Usage : choisir-fichiers-compose.sh <dossier-pile> <dossier-secrets>
# Sortie standard : la valeur de COMPOSE_FILE en noms de fichiers du dossier de la pile, séparés par « : »
#   compose.yaml                           sauvegarde non activée (phrase de chiffrement absente)
#   compose.yaml:compose.sauvegarde.yaml   sauvegarde activée
# Sortie d'erreur : une ligne « [deployer] SAUVEGARDE : … » qui dit l'état, et, si elle n'est pas
# activée, une annotation GitHub « ::warning » (visible dans le journal du job « Recette »).
#
# Le secret `pgbackrest_cipher_pass` est posé par un humain (infra/runbooks/sauvegarde-restauration.md,
# section 9) : ce script ne le crée pas et ne le lit pas, il constate seulement qu'il existe et n'est pas
# vide. Sans lui, la recette continue avec la pile d'avant, sans sauvegarde : un déploiement ne doit pas
# casser la recette pour un geste humain en attente.
# Avec lui, FIDJU_BACKUP_RETENTION_DAYS (écrit dans .env par le workflow) doit être un entier d'au moins 1 :
# sinon erreur, la valeur manquante est une faute du déploiement et non un geste humain.
set -euo pipefail

[ "$#" -eq 2 ] || {
  echo "usage : $0 <dossier-pile> <dossier-secrets>" >&2
  exit 2
}
pile="$1"
secrets="$2"

if [ ! -s "$secrets/pgbackrest_cipher_pass" ]; then
  echo "[deployer] SAUVEGARDE : NON ACTIVÉE, la phrase de chiffrement $secrets/pgbackrest_cipher_pass est absente ou vide. La recette garde la pile sans sauvegarde. Geste humain à faire : infra/runbooks/sauvegarde-restauration.md, section 9." >&2
  echo "::warning title=Sauvegardes de la recette non activées::pgbackrest_cipher_pass manque sur le serveur : la base de la recette n'est pas sauvegardée. Voir infra/runbooks/sauvegarde-restauration.md, section 9." >&2
  echo "compose.yaml"
  exit 0
fi

jours=""
[ ! -f "$pile/.env" ] || jours="$(sed -n 's/^FIDJU_BACKUP_RETENTION_DAYS=//p' "$pile/.env" | tail -n 1)"
[[ "$jours" =~ ^[1-9][0-9]*$ ]] || {
  echo "[deployer] ERREUR : FIDJU_BACKUP_RETENTION_DAYS absent ou invalide dans $pile/.env (entier d'au moins 1 attendu, 28 d'après l'ADR 0076, décision 4)." >&2
  exit 1
}
[ -f "$pile/compose.sauvegarde.yaml" ] || {
  echo "[deployer] ERREUR : $pile/compose.sauvegarde.yaml absent." >&2
  exit 1
}
echo "[deployer] SAUVEGARDE : activée (conservation ${jours} jours, archivage des WAL, dépôt local)." >&2
echo "compose.yaml:compose.sauvegarde.yaml"
