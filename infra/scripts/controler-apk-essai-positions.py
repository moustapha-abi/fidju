#!/usr/bin/env python3
"""Contrôles de l'APK chauffeur d'essai des positions (issue #762, « #731 B »).

1. Le réglage des positions n'apparaît dans aucun workflow autre que celui de l'essai : l'APK
   publié sur /apk/ (job « apk-recette » de mobile.yml, puis apk-recette.yml) reste éteint.
2. La compilation d'essai passe à « flutter » exactement les mêmes arguments que la compilation de
   l'APK chauffeur de recette, plus le seul réglage des positions. Les deux étapes sont exécutées
   avec un faux « flutter » qui note ses arguments.
3. Mêmes versions de Flutter, de Java et des build-tools de signature.
4. L'essai ne se lance qu'à la main et ne peut pas déclencher la publication (apk-recette.yml).
5. Listes fermées du workflow d'essai : l'environnement « recette-signature » dans le seul job
   « signature », les deux secrets de la clé de signature dans ce seul job, aucune permission
   d'écriture hors « actions: write » du job « nettoyer ».

Usage : controler-apk-essai-positions.py [racine du dépôt]
"""

import os
import re
import subprocess
import sys
import tempfile
from pathlib import Path

import yaml

REGLAGE = "FIDJU_DRIVER_POSITION_CONFIG_REFRESH_SECONDS"
ESSAI = "apk-chauffeur-essai-positions.yml"
ETAPE_RECETTE = "Compilation Android de débogage pour la recette"
ETAPE_ESSAI = "Compilation Android de débogage pour l'essai"
INTERVALLE_FACTICE = "30"  # valeur de contrôle seulement, jamais compilée
# Listes fermées du workflow d'essai.
JOB_SIGNATURE = "signature"
ENVIRONNEMENT = "recette-signature"
SECRETS = {"SIGNATURE_RECETTE_KEYSTORE_B64", "SIGNATURE_RECETTE_KEYSTORE_PASSWORD"}
ECRITURES = {("nettoyer", "actions")}


def echec(message):
    print(f"ÉCHEC : {message}", file=sys.stderr)
    sys.exit(1)


def charger(chemin):
    with chemin.open(encoding="utf-8") as flux:
        return yaml.safe_load(flux)


def etape(workflow, job, nom):
    for e in workflow["jobs"][job]["steps"]:
        if e.get("name") == nom:
            return e
    echec(f"étape « {nom} » introuvable dans le job « {job} ».")


def version_java(workflow, job):
    for e in workflow["jobs"][job]["steps"]:
        if str(e.get("uses", "")).startswith("actions/setup-java@"):
            return e["with"]["java-version"]
    echec(f"installation de Java introuvable dans le job « {job} ».")


def expressions(noeud, cle=None):
    """Toutes les expressions GitHub d'un nœud : « ${{ … }} » et valeurs des « if »."""
    if isinstance(noeud, dict):
        for k, v in noeud.items():
            yield from expressions(v, k)
    elif isinstance(noeud, list):
        for v in noeud:
            yield from expressions(v, cle)
    elif isinstance(noeud, str):
        if cle == "if":
            yield noeud
        else:
            yield from re.findall(r"\$\{\{(.*?)\}\}", noeud, re.DOTALL)


def controler_listes_fermees(essai):
    # PyYAML lit la clé « on » comme le booléen True.
    declencheurs = essai[True]
    if not isinstance(declencheurs, dict) or set(declencheurs) != {"workflow_dispatch"}:
        echec("le workflow d'essai ne doit se lancer qu'à la main (workflow_dispatch).")
    if essai.get("permissions") != {}:
        echec("le workflow d'essai doit déclarer « permissions: {} » en tête.")
    hors_jobs = {k: v for k, v in essai.items() if k != "jobs"}
    for nom, noeud in [(None, hors_jobs), *essai["jobs"].items()]:
        for expression in expressions(noeud):
            # Seule forme admise : secrets.NOM (ni secrets['…'], ni toJSON(secrets)).
            for trouve in re.finditer(r"\bsecrets\b(\s*\.\s*([A-Za-z0-9_]+))?", expression, re.IGNORECASE):
                if nom != JOB_SIGNATURE or trouve.group(2) not in SECRETS:
                    echec(f"secret non admis dans le workflow d'essai : « {expression.strip()} ».")
        if nom is None:
            continue
        if "uses" in noeud or "secrets" in noeud:
            echec(f"job « {nom} » : aucun workflow appelé ni transmission de secrets.")
        if "environment" in noeud:
            environnement = noeud["environment"]
            if isinstance(environnement, dict):
                environnement = environnement.get("name")
            if nom != JOB_SIGNATURE or environnement != ENVIRONNEMENT:
                echec(f"job « {nom} » : environnement « {environnement} » non admis.")
        droits = noeud.get("permissions", {})
        if not isinstance(droits, dict):
            echec(f"job « {nom} » : permissions à détailler, « {droits} » non admis.")
        for portee, niveau in droits.items():
            if niveau not in ("read", "none") and (nom, portee) not in ECRITURES:
                echec(f"job « {nom} » : permission « {portee}: {niveau} » non admise.")


def arguments_flutter(workflow, job, nom):
    """Exécute l'étape de compilation avec un faux « flutter » et rend ses arguments."""
    e = etape(workflow, job, nom)
    env = {}
    for bloc in (workflow.get("env"), workflow["jobs"][job].get("env"), e.get("env")):
        for cle, valeur in (bloc or {}).items():
            texte = str(valeur)
            texte = texte.replace("${{ matrix.package }}", "chauffeur")
            texte = texte.replace("${{ inputs.intervalle_secondes }}", INTERVALLE_FACTICE)
            if "${{" in texte:
                echec(f"expression non prévue dans la variable {cle} de « {nom} ».")
            env[cle] = texte
    if "${{" in e["run"]:
        echec(f"expression interpolée dans la commande de « {nom} ».")
    with tempfile.TemporaryDirectory() as dossier:
        faux = Path(dossier) / "flutter"
        sortie = Path(dossier) / "arguments"
        faux.write_text('#!/bin/sh\nprintf \'%s\\n\' "$@" >> "$SORTIE"\n', encoding="utf-8")
        faux.chmod(0o755)
        env.update(PATH=f"{dossier}:{os.environ['PATH']}", SORTIE=str(sortie))
        subprocess.run(["bash", "-eo", "pipefail", "-c", e["run"]], env=env, check=True)
        if not sortie.exists():
            echec(f"« {nom} » n'appelle pas flutter.")
        return sortie.read_text(encoding="utf-8").splitlines()


def main():
    racine = Path(sys.argv[1] if len(sys.argv) > 1 else ".")
    dossier = racine / ".github" / "workflows"

    for chemin in sorted(dossier.glob("*.y*ml")):
        if chemin.name != ESSAI and REGLAGE in chemin.read_text(encoding="utf-8"):
            echec(
                f"{chemin.name} cite le réglage des positions : l'APK publié sur /apk/ doit rester "
                "éteint (issue #762 ; option A de C34 avant tout vrai chauffeur)."
            )

    mobile = charger(dossier / "mobile.yml")
    publication = charger(dossier / "apk-recette.yml")
    essai = charger(dossier / ESSAI)

    recette = arguments_flutter(mobile, "apk-recette", ETAPE_RECETTE)
    positions = arguments_flutter(essai, "compiler", ETAPE_ESSAI)
    attendu = f"--dart-define={REGLAGE}={INTERVALLE_FACTICE}"
    if positions.count(attendu) != 1:
        echec(f"la compilation d'essai doit passer une fois « {attendu} ».")
    sans = [a for a in positions if a != attendu]
    if sorted(sans) != sorted(recette):
        echec(
            "la compilation d'essai diffère de celle de l'APK chauffeur de recette "
            f"(manque : {sorted(set(recette) - set(sans))} ; en trop : {sorted(set(sans) - set(recette))})."
        )

    for libelle, a, b in (
        ("Flutter", mobile["env"]["FLUTTER_VERSION"], essai["env"]["FLUTTER_VERSION"]),
        ("Java", version_java(mobile, "apk-recette"), version_java(essai, "compiler")),
        (
            "build-tools",
            publication["env"]["FIDJU_BUILD_TOOLS_VERSION"],
            essai["env"]["FIDJU_BUILD_TOOLS_VERSION"],
        ),
    ):
        if a != b:
            echec(f"version de {libelle} différente : {a} en recette, {b} pour l'essai.")

    controler_listes_fermees(essai)
    surveilles = publication[True]["workflow_run"]["workflows"]
    if surveilles != [mobile["name"]] or essai["name"] in surveilles:
        echec("apk-recette.yml ne doit être déclenché que par le workflow « Mobile ».")

    print(
        "APK d'essai : mêmes réglages que l'APK chauffeur de recette, plus les positions ; "
        "aucun autre workflow ne les allume."
    )


if __name__ == "__main__":
    main()
