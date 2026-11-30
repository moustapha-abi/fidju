# shellcheck shell=bash
# Réglages pgBackRest de FIDJU, traduits des variables FIDJU_BACKUP_* en options pgBackRest
# (variables PGBACKREST_*). Fichier lu par `source`, jamais lancé seul : il est utilisé par
# pgbackrest.sh (commande d'archivage de PostgreSQL et sauvegardes) et par restaurer-pgbackrest.sh.
# Pas de fichier pgbackrest.conf : aucun secret n'est écrit sur disque, et le serveur PostgreSQL de
# restauration reprend les mêmes réglages par son environnement (restore_command).
#
# Variables lues (liste et rôle : infra/runbooks/sauvegarde-restauration.md) :
#   FIDJU_BACKUP_RETENTION_DAYS     obligatoire : durée de conservation, en jours
#   FIDJU_BACKUP_CIPHER_PASS        phrase de chiffrement (aes-256-cbc), ou
#   FIDJU_BACKUP_CIPHER_PASS_FILE   fichier qui la contient (secret Docker) : l'une des deux, obligatoire
#   FIDJU_BACKUP_REPO_TYPE          posix (défaut) ou s3
#   FIDJU_BACKUP_REPO_PATH          chemin du dépôt (posix) ou préfixe dans le conteneur (s3)
#   FIDJU_BACKUP_S3_ENDPOINT, FIDJU_BACKUP_S3_REGION, FIDJU_BACKUP_S3_BUCKET   obligatoires si s3
#   FIDJU_BACKUP_S3_KEY[_FILE], FIDJU_BACKUP_S3_KEY_SECRET[_FILE]              obligatoires si s3
#   FIDJU_BACKUP_S3_URI_STYLE       host ou path (facultatif : défaut de pgBackRest)
#   FIDJU_BACKUP_STANZA             nom de la stanza (défaut : fidju)
#   FIDJU_BACKUP_PGDATA             dossier de données (défaut : PGDATA de l'image)
#
# Aucune valeur n'est écrite ici : la durée de conservation et les secrets viennent de
# l'environnement, et le script refuse de continuer s'ils manquent. Aucun secret n'est affiché.

# Valeur d'un secret : la variable NOM, sinon le contenu du fichier NOM_FILE (sans retour à la ligne final).
fidju_backup_secret() {
  local nom="$1" fichier="${1}_FILE"
  if [ -n "${!nom:-}" ]; then
    printf '%s' "${!nom}"
  elif [ -n "${!fichier:-}" ]; then
    if [ ! -r "${!fichier}" ]; then
      echo "pgbackrest : fichier secret illisible (${fichier})." >&2
      return 1
    fi
    printf '%s' "$(<"${!fichier}")"
  fi
}

fidju_backup_env() {
  local jours type phrase cle secret
  jours="${FIDJU_BACKUP_RETENTION_DAYS:-}"
  if ! [[ "$jours" =~ ^[1-9][0-9]*$ ]]; then
    echo "pgbackrest : FIDJU_BACKUP_RETENTION_DAYS manquant ou invalide (entier de jours, au moins 1)." >&2
    return 1
  fi
  phrase="$(fidju_backup_secret FIDJU_BACKUP_CIPHER_PASS)" || return 1
  if [ -z "$phrase" ]; then
    echo "pgbackrest : phrase de chiffrement absente (FIDJU_BACKUP_CIPHER_PASS ou FIDJU_BACKUP_CIPHER_PASS_FILE)." >&2
    return 1
  fi
  type="${FIDJU_BACKUP_REPO_TYPE:-posix}"
  # La phrase publique du développement (pgbackrest.env.example) ne protège rien : refusée dès qu'un
  # dépôt s3 ou un fichier secret est configuré, c'est-à-dire hors du développement.
  if [[ "$phrase" == dev-fidju-* ]] && { [ "$type" = s3 ] || [ -n "${FIDJU_BACKUP_CIPHER_PASS_FILE:-}" ]; }; then
    echo "pgbackrest : phrase de chiffrement de développement refusée avec un dépôt s3 ou un fichier secret." >&2
    return 1
  fi

  # L'image timescaledb-ha fixe PGBACKREST_CONFIG vers son propre fichier
  # (/home/postgres/pgdata/backup/pgbackrest.conf), absent ici : pgBackRest refuse alors toute
  # commande (erreur 055). Aucun fichier de configuration n'est lu : seules les variables ci-dessous
  # comptent, sans réglage hérité de l'image.
  unset PGBACKREST_CONFIG_PATH PGBACKREST_CONFIG_INCLUDE_PATH
  export PGBACKREST_CONFIG=/dev/null

  export PGBACKREST_STANZA="${FIDJU_BACKUP_STANZA:-fidju}"
  if [ -n "${FIDJU_BACKUP_PGDATA:-${PGDATA:-}}" ]; then
    export PGBACKREST_PG1_PATH="${FIDJU_BACKUP_PGDATA:-$PGDATA}"
  fi
  export PGBACKREST_REPO1_TYPE="$type"
  export PGBACKREST_REPO1_PATH="${FIDJU_BACKUP_REPO_PATH:-/var/lib/pgbackrest}"
  export PGBACKREST_REPO1_CIPHER_TYPE=aes-256-cbc
  export PGBACKREST_REPO1_CIPHER_PASS="$phrase"
  # Conservation par durée : une sauvegarde complète est supprimée quand elle a plus de N jours, sauf
  # la dernière complète d'avant la fenêtre, gardée pour que tout instant des N jours soit restaurable.
  # Les sauvegardes différentielles et incrémentales expirent avec leur complète ; les WAL aussi.
  export PGBACKREST_REPO1_RETENTION_FULL_TYPE=time
  export PGBACKREST_REPO1_RETENTION_FULL="$jours"
  # Journal sur la sortie d'erreur seulement (celle de PostgreSQL pour l'archivage) : pas de fichier.
  export PGBACKREST_LOG_LEVEL_FILE=off

  case "$type" in
    posix) ;;
    s3)
      local manquant=0 v
      for v in FIDJU_BACKUP_S3_ENDPOINT FIDJU_BACKUP_S3_REGION FIDJU_BACKUP_S3_BUCKET; do
        if [ -z "${!v:-}" ]; then
          echo "pgbackrest : ${v} manquant (dépôt s3)." >&2
          manquant=1
        fi
      done
      cle="$(fidju_backup_secret FIDJU_BACKUP_S3_KEY)" || return 1
      secret="$(fidju_backup_secret FIDJU_BACKUP_S3_KEY_SECRET)" || return 1
      if [ -z "$cle" ] || [ -z "$secret" ]; then
        echo "pgbackrest : clé d'accès S3 absente (FIDJU_BACKUP_S3_KEY[_FILE], FIDJU_BACKUP_S3_KEY_SECRET[_FILE])." >&2
        manquant=1
      fi
      [ "$manquant" -eq 0 ] || return 1
      export PGBACKREST_REPO1_S3_ENDPOINT="$FIDJU_BACKUP_S3_ENDPOINT"
      export PGBACKREST_REPO1_S3_REGION="$FIDJU_BACKUP_S3_REGION"
      export PGBACKREST_REPO1_S3_BUCKET="$FIDJU_BACKUP_S3_BUCKET"
      export PGBACKREST_REPO1_S3_KEY="$cle"
      export PGBACKREST_REPO1_S3_KEY_SECRET="$secret"
      if [ -n "${FIDJU_BACKUP_S3_URI_STYLE:-}" ]; then
        export PGBACKREST_REPO1_S3_URI_STYLE="$FIDJU_BACKUP_S3_URI_STYLE"
      fi
      ;;
    *)
      echo "pgbackrest : FIDJU_BACKUP_REPO_TYPE doit valoir posix ou s3 (reçu : ${type})." >&2
      return 1
      ;;
  esac
}
