#!/bin/sh
# FIDJU — active les crochets git du dépôt sur ce poste (à lancer une fois après le clonage).
set -e

repo_root="$(git rev-parse --show-toplevel)"
cd "$repo_root"

chmod +x .githooks/*
git config core.hooksPath .githooks

echo "Crochets git activés : la poussée directe vers main est désormais refusée sur ce poste."
