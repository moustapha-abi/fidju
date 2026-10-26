#!/usr/bin/env bash
# FIDJU — vérifie que les dossiers de plateforme committés d'une app sont ceux
# que produit `flutter create` avec la version de Flutter installée, aux
# réglages volontaires près (appliquer-reglages-plateforme.sh). Lancé par la CI
# (.github/workflows/mobile.yml) ; utilisable en local avec Flutter 3.47.7.
#
# Usage : verifier-dossiers-plateforme.sh <passager|chauffeur> <plateformes>
#   exemple : verifier-dossiers-plateforme.sh passager android,ios
#
# Deux contrôles :
#  1. Dossiers complets, sur le commit courant (HEAD) : dans une copie du dépôt
#     extraite de HEAD, `flutter create` sur l'app ne doit ajouter ni modifier
#     aucun fichier suivi par git (pubspec.lock mis à part, que `flutter create`
#     réécrit toujours).
#  2. Contenu identique, sur l'arbre de travail : une génération neuve, dans un
#     dossier vide, avec les réglages volontaires appliqués, doit être identique
#     aux fichiers suivis par git sous android/, ios/ et .metadata, lus tels
#     qu'ils sont sur le disque (modifications non committées comprises). Les
#     écarts sont affichés (diff). En CI, l'arbre de travail est le commit
#     vérifié : les deux contrôles portent alors sur le même contenu.
set -euo pipefail

if [ "$#" -ne 2 ]; then
  echo "Usage : $0 <passager|chauffeur> <plateformes>" >&2
  exit 2
fi

app="$1"
platforms="$2"
scripts="$(cd "$(dirname "$0")" && pwd)"
racine="$(git -C "$scripts" rev-parse --show-toplevel)"
travail="$(mktemp -d)"
copie="$travail/copie"
neuf="$travail/neuf/$app"

# Appelée par le trap EXIT ci-dessous.
# shellcheck disable=SC2329
nettoyer() {
  git -C "$racine" worktree remove --force "$copie" >/dev/null 2>&1 || true
  rm -rf "$travail"
}
trap nettoyer EXIT

create=(flutter create --template=app --platforms="$platforms" --org sn.fidju --project-name "$app")
echo "Commande de référence : ${create[*]} ."
flutter --version 2>&1 | awk 'NR==1'
statut=0

# --- 1. Dossiers complets -----------------------------------------------------
git -C "$racine" worktree add --detach --quiet "$copie" HEAD
(cd "$copie/mobile/$app" && "${create[@]}" . >"$travail/create-copie.log" 2>&1) || {
  cat "$travail/create-copie.log"
  exit 1
}
ecarts="$(git -C "$copie" status --porcelain --untracked-files=all -- "mobile/$app" \
  | grep -v "^.. mobile/$app/pubspec.lock$" || true)"
if [ -n "$ecarts" ]; then
  statut=1
  echo
  echo "::error::Dossiers de plateforme incomplets : flutter create ajoute ou modifie ces fichiers (?? ajouté, M modifié)."
  echo "$ecarts"
  git -C "$copie" diff -- "mobile/$app" ":(exclude)mobile/$app/pubspec.lock" || true
else
  echo "1. Dossiers complets : flutter create n'ajoute ni ne modifie aucun fichier suivi."
fi

# --- 2. Contenu identique à une génération neuve --------------------------------
mkdir -p "$neuf"
(cd "$neuf" && "${create[@]}" --no-pub . >"$travail/create-neuf.log" 2>&1) || {
  cat "$travail/create-neuf.log"
  exit 1
}
"$scripts/appliquer-reglages-plateforme.sh" "$neuf" "$app"

# Fichiers que git suivrait de chaque côté (les .gitignore générés s'appliquent).
git -C "$neuf" init --quiet
git -C "$neuf" add --all
liste_neuf="$travail/neuf.txt"
liste_depot="$travail/depot.txt"
chemins=()
for platform in ${platforms//,/ }; do
  chemins+=("$platform")
done
chemins+=(.metadata)
git -C "$neuf" ls-files -- "${chemins[@]}" | sort >"$liste_neuf"
(cd "$racine/mobile/$app" && git ls-files -- "${chemins[@]}" | sort) >"$liste_depot"

manquants="$(comm -23 "$liste_neuf" "$liste_depot")"
en_trop="$(comm -13 "$liste_neuf" "$liste_depot")"
if [ -n "$manquants" ]; then
  statut=1
  echo
  echo "::error::Fichiers générés par flutter create absents du dépôt :"
  echo "$manquants"
fi
if [ -n "$en_trop" ]; then
  statut=1
  echo
  echo "::error::Fichiers committés que flutter create ne génère pas (à justifier dans appliquer-reglages-plateforme.sh) :"
  echo "$en_trop"
fi

differents=0
while IFS= read -r fichier; do
  if ! cmp -s "$neuf/$fichier" "$racine/mobile/$app/$fichier"; then
    differents=$((differents + 1))
    statut=1
    echo
    if grep -Iq . "$neuf/$fichier" 2>/dev/null || [ ! -s "$neuf/$fichier" ]; then
      echo "::error::Contenu différent : mobile/$app/$fichier (--- flutter create, +++ dépôt)"
      diff -u --label "flutter-create/$fichier" --label "depot/$fichier" \
        "$neuf/$fichier" "$racine/mobile/$app/$fichier" || true
      echo "Contenu complet généré par flutter create :"
      echo "----- début $fichier -----"
      cat "$neuf/$fichier"
      echo "----- fin $fichier -----"
    else
      echo "::error::Fichier binaire différent : mobile/$app/$fichier ($(sha256sum "$neuf/$fichier" | cut -d' ' -f1) attendu)"
    fi
  fi
done < <(comm -12 "$liste_neuf" "$liste_depot")

if [ "$statut" -eq 0 ]; then
  echo "2. Contenu identique : $(wc -l <"$liste_depot") fichiers conformes à flutter create (réglages volontaires appliqués)."
else
  echo
  echo "Écarts : $differents fichier(s) de contenu différent."
fi
exit "$statut"
