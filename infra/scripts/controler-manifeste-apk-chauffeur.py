#!/usr/bin/env python3
"""Contrôle du manifeste fusionné de l'APK chauffeur (issues #804, suite de #802, et #884).

Le téléphone du chauffeur est en mode kiosque (ADR 0055 et 0056) : l'app n'ouvre ni lien ni
navigateur. Le manifeste fusionné ne doit donc contenir :
1. ni « io.flutter.plugins.urllauncher.WebViewActivity » (url_launcher_android) ;
2. ni requête « <queries> » d'intention « android.intent.action.VIEW » sur « http » ou « https » ;
3. ni service ou intention « android.support.customtabs.action.CustomTabsService ».

Position au premier plan seulement (issue #884) :
4. le service « com.baseflow.geolocator.GeolocatorLocationService » est présent (sans lui, le
   suivi continu reste muet), non exporté et sans type de premier plan ;
5. ni autorisation de localisation en arrière-plan, ni autorisation de service de premier plan.

Le manifeste est lu dans l'APK construit (« apkanalyzer manifest print », SDK Android) : c'est
celui qui sera installé, quel que soit le rangement des fichiers intermédiaires de Gradle. Un
fichier « .xml » déjà décodé est lu tel quel (essais sans SDK Android).

Tout ce qui empêche de lire le manifeste de l'app chauffeur fait échouer le contrôle.

Usage : controler-manifeste-apk-chauffeur.py <app.apk | manifeste.xml>
Variable : FIDJU_APKANALYZER, chemin d'apkanalyzer (sinon $ANDROID_HOME/cmdline-tools puis PATH).
"""

import os
import shutil
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ANDROID = "{http://schemas.android.com/apk/res/android}"
PAQUET = "sn.fidju.chauffeur"
ACTIVITE_PRINCIPALE = {f"{PAQUET}.MainActivity", ".MainActivity"}
NAVIGATEUR_INTEGRE = "io.flutter.plugins.urllauncher.WebViewActivity"
ONGLETS = "android.support.customtabs.action.CustomTabsService"
VOIR = "android.intent.action.VIEW"
SCHEMAS = {"http", "https"}
SERVICE_POSITION = "com.baseflow.geolocator.GeolocatorLocationService"
ARRIERE_PLAN = "android.permission.ACCESS_BACKGROUND_LOCATION"
PREMIER_PLAN = "android.permission.FOREGROUND_SERVICE"


def echec(message):
    print(f"ÉCHEC : {message}", file=sys.stderr)
    sys.exit(1)


def apkanalyzer():
    chemin = os.environ.get("FIDJU_APKANALYZER")
    if chemin:
        return chemin
    for variable in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        sdk = os.environ.get(variable)
        if not sdk:
            continue
        outils = Path(sdk) / "cmdline-tools"
        for candidat in [outils / "latest", *sorted(outils.glob("*"), reverse=True)]:
            binaire = candidat / "bin" / "apkanalyzer"
            if binaire.is_file():
                return str(binaire)
    trouve = shutil.which("apkanalyzer")
    if trouve:
        return trouve
    echec("apkanalyzer introuvable (SDK Android, cmdline-tools) : manifeste non contrôlé.")


def lire(source):
    if not source.is_file():
        echec(f"fichier introuvable : {source}")
    if source.suffix == ".xml":
        return source.read_bytes()
    try:
        resultat = subprocess.run(
            [apkanalyzer(), "manifest", "print", str(source)], capture_output=True, check=False
        )
    except OSError as erreur:
        echec(f"apkanalyzer ne se lance pas : {erreur}")
    if resultat.returncode != 0:
        sys.stderr.write(resultat.stderr.decode("utf-8", errors="replace"))
        echec(f"apkanalyzer a échoué (code {resultat.returncode}) sur {source}.")
    return resultat.stdout


def analyser(contenu):
    try:
        manifeste = ET.fromstring(contenu)
    except ET.ParseError as erreur:
        echec(f"manifeste illisible : {erreur}")
    if manifeste.tag != "manifest" or manifeste.get("package") != PAQUET:
        echec(f"ce n'est pas le manifeste de l'app chauffeur (paquet attendu : {PAQUET}).")
    # Témoin : sans l'activité principale, un contrôle « rien trouvé » ne prouverait rien.
    activites = {a.get(f"{ANDROID}name") for a in manifeste.findall("application/activity")}
    if not activites & ACTIVITE_PRINCIPALE:
        echec("activité principale introuvable : manifeste incomplet ou mal lu.")
    return manifeste


def refus(manifeste):
    trouves = []
    noms = [
        (element.tag, valeur)
        for element in manifeste.iter()
        for attribut, valeur in element.attrib.items()
        if attribut in (f"{ANDROID}name", f"{ANDROID}targetActivity")
    ]
    for balise, valeur in noms:
        if valeur == NAVIGATEUR_INTEGRE:
            trouves.append(f"<{balise}> « {NAVIGATEUR_INTEGRE} » : navigateur intégré.")
        if valeur == ONGLETS:
            trouves.append(f"<{balise}> « {ONGLETS} » : onglets d'un navigateur.")
    for intention in manifeste.findall("queries/intent"):
        actions = {a.get(f"{ANDROID}name") for a in intention.findall("action")}
        schemas = {d.get(f"{ANDROID}scheme", "").lower() for d in intention.findall("data")}
        if VOIR in actions:
            for schema in sorted(schemas & SCHEMAS):
                trouves.append(f"<queries> : intention « {VOIR} » sur le schéma « {schema} ».")
    return trouves


def refus_position(manifeste):
    trouves = []
    services = [
        s for s in manifeste.findall("application/service") if s.get(f"{ANDROID}name") == SERVICE_POSITION
    ]
    if not services:
        trouves.append(f"service « {SERVICE_POSITION} » absent : le suivi de la position reste muet.")
    for service in services:
        if service.get(f"{ANDROID}foregroundServiceType") is not None:
            trouves.append(f"service « {SERVICE_POSITION} » avec un type de premier plan.")
        if service.get(f"{ANDROID}exported") != "false":
            trouves.append(f"service « {SERVICE_POSITION} » exporté, ou export non précisé.")
    for permission in manifeste.iter():
        if not permission.tag.startswith("uses-permission"):
            continue
        nom = permission.get(f"{ANDROID}name", "")
        if nom == ARRIERE_PLAN or nom.startswith(PREMIER_PLAN):
            trouves.append(f"autorisation « {nom} » : position au premier plan seulement.")
    return trouves


def main():
    if len(sys.argv) != 2:
        echec("usage : controler-manifeste-apk-chauffeur.py <app.apk | manifeste.xml>")
    source = Path(sys.argv[1])
    manifeste = analyser(lire(source))
    trouves = refus(manifeste)
    position = refus_position(manifeste)
    for ligne in position:
        print(f"REFUSÉ : {ligne}", file=sys.stderr)
    if trouves:
        for ligne in trouves:
            print(f"REFUSÉ : {ligne}", file=sys.stderr)
        echec(
            f"le manifeste fusionné de {source.name} permet d'ouvrir un lien ou un navigateur "
            "(mode kiosque, issue #804). Le retrait se fait dans le manifeste de l'app "
            "(mobile/chauffeur, tools:node=\"remove\")."
        )
    if position:
        echec(f"le manifeste fusionné de {source.name} ne respecte pas les règles de position (issue #884).")
    print(
        f"Manifeste fusionné de {source.name} conforme : pas de WebViewActivity, pas de requête "
        "VIEW http/https, pas de CustomTabsService ; position au premier plan seulement."
    )


if __name__ == "__main__":
    main()
