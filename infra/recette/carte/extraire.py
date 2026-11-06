#!/usr/bin/env python3
"""Fond de carte de Ziguinchor pour la recette (L1-TRK-03, partie 2a ; emprise du département :
L1-TRK-04, partie 1).

Produit, dans le dossier donné par --sortie, les fichiers servis sous /carte/ par le service
`carte` de la recette (infra/recette/README.md, « Fond de carte ») :

  carte/ziguinchor.pmtiles          tuiles vectorielles (schéma Protomaps), emprise ci-dessous ;
  carte/polices/noto/<a>-<b>.pbf    glyphes (police GoNotoKurrent, Noto Sans) pour les libellés ;
  carte/polices/vide.pbf            plage de glyphes vide, servie pour une plage absente ;
  carte/source.json                 provenance : build, emprise, nombre de tuiles, empreintes ;
  carte/LICENCES.txt                licences et attribution ;
  carte/OFL.txt                     texte intégral de la SIL Open Font License 1.1 (copie de OFL.txt).

Sources, figées ici (les changer passe par une pull request) :
  - tuiles : build quotidien Protomaps du jour PROTOMAPS_BUILD, issu d'OpenStreetMap (ODbL),
    lu par requêtes par plages (Range) : seules les tuiles de l'emprise sont téléchargées ;
  - glyphes : paquet npm smp-noto-glyphs, version et empreinte d'intégrité figées.

Même logique que `pmtiles extract --bbox`, écrite avec la bibliothèque PMTiles de Protomaps
(paquet `pmtiles`, version et empreinte figées dans requirements.txt) : extraction vérifiable en
CI sans autre outil, et essayée sans réseau par test_extraire.py.

Usage :
  python3 extraire.py --sortie <dossier>
  python3 extraire.py --sortie <dossier> --source <fichier.pmtiles> --glyphes <paquet.tgz> \
      --glyphes-integrite sha512-…      # essais, sans réseau
"""

from __future__ import annotations

import argparse
import base64
import gzip
import hashlib
import io
import json
import math
import mmap
import os
import re
import sys
import tarfile
import time
import urllib.error
import urllib.request
from typing import Callable

from pmtiles.reader import Reader
from pmtiles.tile import Compression, TileType, deserialize_directory, deserialize_header, find_tile, zxy_to_tileid
from pmtiles.writer import Writer

# Build Protomaps (schéma de tuiles v4). Protomaps garde tous les builds de la semaine écoulée et
# le dernier build de chaque version du schéma (https://docs.protomaps.com/basemaps/downloads) :
# un build plus ancien peut disparaître. L'image déjà construite reste sur GHCR (image-carte.sh) ;
# seule une nouvelle extraction demande un build disponible.
PROTOMAPS_BUILD = "20261030"
SOURCE_URL = f"https://build.protomaps.com/{PROTOMAPS_BUILD}.pmtiles"

# Emprise : département de Ziguinchor (relation OSM 5568936, rectangle arrondi au centième de degré
# dans l'issue #164 : 12,36 à 12,65 N, −16,54 à −15,89 E ; rectangle exact dans
# docs/cartographie/donnees/osm-ziguinchor.json), plus une marge de 0,02° (environ 2 km) de chaque
# côté, comme l'emprise de la ville qu'elle remplace (−16,35, 12,50, −16,19, 12,64).
# Ordre : ouest, sud, est, nord.
DEPARTEMENT = (-16.54, 12.36, -15.89, 12.65)
MARGE = 0.02
EMPRISE = (-16.56, 12.34, -15.87, 12.67)
ZOOM_MAX = 15

# Centre-ville : centre de l'emprise attendue du rapport de couverture OSM
# (docs/cartographie/couverture-osm-ziguinchor.md : 12,52 à 12,62 N, −16,33 à −16,21 E), qui était
# aussi le centre de l'ancienne emprise. Centre proposé à l'ouverture (en-tête PMTiles) et tuile
# témoin du contrôle de sortie au zoom maximal. Ordre : longitude, latitude.
CENTRE_VILLE = (-16.27, 12.57)

GLYPHES_URL = "https://registry.npmjs.org/smp-noto-glyphs/-/smp-noto-glyphs-2.0.0.tgz"
GLYPHES_INTEGRITE = (
    "sha512-t79KjrmgF78rhFtSi3MmvJcmY9n7j3xyA2O1kUXs1Snj+UZEiubKZwr9IASMtDKnClF/BthUuWmJAGgK+RD/ZA=="
)

# Garde-fous : une extraction hors de ces bornes est refusée.
TAILLE_MIN = 20_000
TAILLE_MAX = 40_000_000
TUILES_MAX = 5_000
TELECHARGEMENT_MAX = 50_000_000
# Lectures groupées : tuiles voisines dans la source lues en une seule requête par plage, comme
# `pmtiles extract`. Jusqu'à ECART_MAX octets hors emprise lus entre deux tuiles d'une même
# lecture, LECTURE_MAX octets au plus par lecture (sauf tuile seule plus grosse). Le surplus lu
# reste compté dans TELECHARGEMENT_MAX.
ECART_MAX = 16_384
LECTURE_MAX = 4_000_000
GLYPHE_MAX = 2_000_000

ATTRIBUTION = "© les contributeurs d'OpenStreetMap"
AGENT = "FIDJU-recette-carte (infra/recette/carte/extraire.py)"


def journal(message: str) -> None:
    print(f"[carte] {message}", file=sys.stderr, flush=True)


class Echec(Exception):
    pass


# --- Lecture de la source -------------------------------------------------------------------


PLAGE_RECUE = re.compile(r"^bytes ([0-9]+)-([0-9]+)/([0-9]+|\*)$")


def source_http(url: str) -> Callable[[int, int], bytes]:
    """Lecture par plages d'un fichier distant.

    Chaque réponse doit être une 206 avec un ETag, le même tout du long, et un Content-Range qui
    commence à l'offset demandé et couvre exactement la longueur demandée.
    """
    etat: dict[str, object] = {"etag": None, "total": 0}

    def lire(offset: int, longueur: int) -> bytes:
        fin = offset + longueur - 1
        requete = urllib.request.Request(url, headers={"Range": f"bytes={offset}-{fin}", "User-Agent": AGENT})
        for essai in range(1, 6):
            try:
                with urllib.request.urlopen(requete, timeout=60) as reponse:
                    if reponse.status != 206:
                        raise Echec(f"requête par plage refusée ({reponse.status}) : {url}")
                    # Sans ETag, un changement de la source en cours de lecture passerait inaperçu.
                    etag = reponse.headers.get("ETag")
                    if not etag:
                        raise Echec("réponse par plage sans ETag : changement de la source invérifiable")
                    # La plage reçue doit être exactement celle demandée.
                    plage = PLAGE_RECUE.match(reponse.headers.get("Content-Range") or "")
                    if not plage or (int(plage.group(1)), int(plage.group(2))) != (offset, fin):
                        raise Echec(
                            f"plage reçue ({reponse.headers.get('Content-Range')!r}) différente de la plage "
                            f"demandée (octets {offset}-{fin})"
                        )
                    if etat["etag"] is None:
                        etat["etag"] = etag
                    elif etag != etat["etag"]:
                        raise Echec("la source a changé pendant l'extraction (ETag différent)")
                    donnees = reponse.read(longueur + 1)
                    if len(donnees) != longueur:
                        raise Echec(f"réponse tronquée ({len(donnees)} octets au lieu de {longueur})")
                    etat["total"] = int(etat["total"]) + longueur
                    if int(etat["total"]) > TELECHARGEMENT_MAX:
                        raise Echec("trop de données téléchargées : emprise ou source inattendue")
                    return donnees
            except urllib.error.HTTPError as erreur:
                if erreur.code == 404:
                    raise Echec(
                        f"build introuvable : {url}. Choisir un build disponible "
                        "(https://maps.protomaps.com/builds) et mettre à jour PROTOMAPS_BUILD."
                    ) from erreur
                if essai == 5:
                    raise
            except (urllib.error.URLError, TimeoutError, ConnectionError):
                if essai == 5:
                    raise
            time.sleep(2 * essai)
        raise Echec("lecture impossible")

    return lire


def source_fichier(chemin: str) -> Callable[[int, int], bytes]:
    f = open(chemin, "rb")  # noqa: SIM115 (gardé ouvert pour mmap pendant l'extraction)
    carte = mmap.mmap(f.fileno(), 0, access=mmap.ACCESS_READ)

    def lire(offset: int, longueur: int) -> bytes:
        return carte[offset : offset + longueur]

    return lire


# --- Tuiles de l'emprise --------------------------------------------------------------------


def tuile_x(lon: float, z: int) -> int:
    n = 1 << z
    return min(n - 1, max(0, math.floor((lon + 180.0) / 360.0 * n)))


def tuile_y(lat: float, z: int) -> int:
    n = 1 << z
    rad = math.radians(lat)
    return min(n - 1, max(0, math.floor((1.0 - math.asinh(math.tan(rad)) / math.pi) / 2.0 * n)))


def tuiles_emprise(emprise: tuple[float, float, float, float], zoom_max: int) -> list[int]:
    ouest, sud, est, nord = emprise
    ids = []
    for z in range(0, zoom_max + 1):
        for x in range(tuile_x(ouest, z), tuile_x(est, z) + 1):
            for y in range(tuile_y(nord, z), tuile_y(sud, z) + 1):
                ids.append(zxy_to_tileid(z, x, y))
    return sorted(ids)


def lectures_groupees(plages: list[tuple[int, int]]) -> list[tuple[int, int, list[tuple[int, int]]]]:
    """Regroupe les plages (offset, longueur) des tuiles en lectures (début, fin, plages couvertes).

    Les tuiles de la source sont rangées par identifiant (courbe de Hilbert) : celles d'une même
    emprise y sont en grande partie voisines. Une lecture couvre la tuile suivante tant que l'écart
    avec la précédente ne dépasse pas ECART_MAX et que la lecture reste sous LECTURE_MAX.
    """
    groupes: list[tuple[int, int, list[tuple[int, int]]]] = []
    for offset, longueur in sorted(set(plages)):
        fin_tuile = offset + longueur
        if groupes:
            debut, fin, membres = groupes[-1]
            if offset - fin <= ECART_MAX and max(fin, fin_tuile) - debut <= LECTURE_MAX:
                membres.append((offset, longueur))
                groupes[-1] = (debut, max(fin, fin_tuile), membres)
                continue
        groupes.append((offset, fin_tuile, [(offset, longueur)]))
    return groupes


def extraire_tuiles(lire: Callable[[int, int], bytes], sortie: str) -> dict:
    entete = deserialize_header(lire(0, 127))
    if entete["internal_compression"] != Compression.GZIP:
        raise Echec("compression interne inattendue dans la source (gzip attendu)")
    if entete["tile_type"] != TileType.MVT:
        raise Echec("la source ne contient pas de tuiles vectorielles (MVT)")
    metadonnees = Reader(lire).metadata()
    zoom_max = min(ZOOM_MAX, entete["max_zoom"])

    repertoires: dict[tuple[int, int], list] = {}

    def repertoire(offset: int, longueur: int) -> list:
        cle = (offset, longueur)
        if cle not in repertoires:
            repertoires[cle] = deserialize_directory(lire(offset, longueur))
        return repertoires[cle]

    def trouver(tile_id: int):
        offset, longueur = entete["root_offset"], entete["root_length"]
        for _ in range(4):
            entree = find_tile(repertoire(offset, longueur), tile_id)
            if entree is None:
                return None
            if entree.run_length > 0:
                return entree
            offset, longueur = entete["leaf_directory_offset"] + entree.offset, entree.length
        raise Echec("répertoires trop profonds dans la source")

    ids = tuiles_emprise(EMPRISE, zoom_max)
    if len(ids) > TUILES_MAX:
        raise Echec(f"{len(ids)} tuiles demandées : emprise trop grande")
    journal(f"{len(ids)} tuiles à lire (zooms 0 à {zoom_max})")

    # Emplacement de chaque tuile présente dans la source, puis lecture groupée des données : une
    # requête par groupe de tuiles voisines, et non une par tuile.
    emplacements: dict[int, tuple[int, int]] = {}
    for tile_id in ids:
        entree = trouver(tile_id)
        if entree is not None:
            emplacements[tile_id] = (entree.offset, entree.length)
    if not emplacements:
        raise Echec("aucune tuile dans l'emprise")
    groupes = lectures_groupees(list(emplacements.values()))
    journal(f"{len(emplacements)} tuiles présentes, {len(groupes)} lectures groupées")
    contenus: dict[tuple[int, int], bytes] = {}
    for debut, fin, membres in groupes:
        bloc = lire(entete["tile_data_offset"] + debut, fin - debut)
        if len(bloc) != fin - debut:
            raise Echec("lecture tronquée dans la source")
        for offset, longueur in membres:
            contenus[(offset, longueur)] = bloc[offset - debut : offset - debut + longueur]

    chemin = os.path.join(sortie, "ziguinchor.pmtiles")
    with open(chemin, "wb") as f:
        ecrivain = Writer(f)
        for tile_id in ids:
            if tile_id in emplacements:
                ecrivain.write_tile(tile_id, contenus[emplacements[tile_id]])
        ouest, sud, est, nord = EMPRISE
        centre_lon, centre_lat = CENTRE_VILLE
        nouvel_entete = {
            "tile_type": entete["tile_type"],
            "tile_compression": entete["tile_compression"],
            "min_lon_e7": round(ouest * 1e7),
            "min_lat_e7": round(sud * 1e7),
            "max_lon_e7": round(est * 1e7),
            "max_lat_e7": round(nord * 1e7),
            "center_zoom": 13,
            "center_lon_e7": round(centre_lon * 1e7),
            "center_lat_e7": round(centre_lat * 1e7),
        }
        metadonnees = dict(metadonnees)
        metadonnees.setdefault("attribution", ATTRIBUTION)
        metadonnees["fidju:emprise"] = list(EMPRISE)
        ecrivain.finalize(nouvel_entete, metadonnees)

    return {"chemin": chemin, "tuiles": len(emplacements), "tuiles_demandees": len(ids), "zoom_max": zoom_max,
            "metadonnees": metadonnees}


def controler_pmtiles(chemin: str, tuiles_attendues: int) -> dict:
    taille = os.path.getsize(chemin)
    if not TAILLE_MIN <= taille <= TAILLE_MAX:
        raise Echec(f"taille inattendue du fichier PMTiles : {taille} octets")
    with open(chemin, "rb") as f:
        donnees = f.read()
    lecteur = Reader(lambda o, n: donnees[o : o + n])
    entete = lecteur.header()
    ouest, sud, est, nord = EMPRISE
    if (entete["min_lon_e7"], entete["min_lat_e7"], entete["max_lon_e7"], entete["max_lat_e7"]) != (
        round(ouest * 1e7),
        round(sud * 1e7),
        round(est * 1e7),
        round(nord * 1e7),
    ):
        raise Echec("emprise inattendue dans l'en-tête produit")
    if entete["addressed_tiles_count"] != tuiles_attendues or entete["tile_type"] != TileType.MVT:
        raise Echec("en-tête produit incohérent")
    # Tuile témoin : centre-ville au zoom maximal (et non le centre de l'emprise, qui tombe depuis
    # l'extension au département à quelques kilomètres au sud-est de la ville).
    centre_z = entete["max_zoom"]
    x = tuile_x(CENTRE_VILLE[0], centre_z)
    y = tuile_y(CENTRE_VILLE[1], centre_z)
    if not lecteur.get(centre_z, x, y):
        raise Echec("tuile du centre-ville absente au zoom maximal")
    return {"taille": taille, "sha256": hashlib.sha256(donnees).hexdigest(), "zoom_min": entete["min_zoom"],
            "zoom_max": entete["max_zoom"]}


# --- Glyphes --------------------------------------------------------------------------------


def telecharger(url_ou_chemin: str) -> bytes:
    if os.path.exists(url_ou_chemin):
        with open(url_ou_chemin, "rb") as f:
            return f.read()
    requete = urllib.request.Request(url_ou_chemin, headers={"User-Agent": AGENT})
    with urllib.request.urlopen(requete, timeout=120) as reponse:
        donnees = reponse.read(TELECHARGEMENT_MAX + 1)
    if len(donnees) > TELECHARGEMENT_MAX:
        raise Echec("paquet de glyphes trop gros")
    return donnees


def controler_integrite(donnees: bytes, integrite: str) -> None:
    algo, _, attendu = integrite.partition("-")
    if algo != "sha512":
        raise Echec("empreinte d'intégrité sha512 attendue")
    obtenu = base64.b64encode(hashlib.sha512(donnees).digest()).decode()
    if obtenu != attendu:
        raise Echec("empreinte du paquet de glyphes différente de celle attendue")


PLAGE = re.compile(r"^package/fixtures/glyphs/([0-9]+)-([0-9]+)\.pbf\.gz$")


def extraire_glyphes(paquet: bytes, sortie: str) -> int:
    dossier = os.path.join(sortie, "polices", "noto")
    os.makedirs(dossier, exist_ok=True)
    nombre = 0
    with tarfile.open(fileobj=io.BytesIO(paquet), mode="r:gz") as archive:
        for membre in archive.getmembers():
            m = PLAGE.match(membre.name)
            if not m or not membre.isfile():
                continue
            debut, fin = int(m.group(1)), int(m.group(2))
            if debut % 256 != 0 or fin != debut + 255 or fin > 65535:
                raise Echec(f"plage de glyphes inattendue : {membre.name}")
            contenu = archive.extractfile(membre)
            assert contenu is not None
            with gzip.GzipFile(fileobj=contenu) as gz:
                pbf = gz.read(GLYPHE_MAX + 1)
            if len(pbf) > GLYPHE_MAX:
                raise Echec(f"plage de glyphes trop grosse : {membre.name}")
            with open(os.path.join(dossier, f"{debut}-{fin}.pbf"), "wb") as f:
                f.write(pbf)
            nombre += 1
    if nombre < 10 or not os.path.getsize(os.path.join(dossier, "0-255.pbf")):
        raise Echec("glyphes latins absents du paquet")
    # Message protobuf vide (aucun glyphe) : servi pour une plage absente, sans erreur côté
    # MapLibre.
    open(os.path.join(sortie, "polices", "vide.pbf"), "wb").close()
    return nombre


# Texte intégral de l'OFL 1.1, précédé de l'avis de copyright de la police, versionné à côté de ce
# script et copié tel quel dans la sortie (article 2 de l'OFL : licence jointe à chaque copie).
OFL = os.path.join(os.path.dirname(os.path.abspath(__file__)), "OFL.txt")
OFL_MARQUES = ("Copyright The Noto Project Authors", "SIL OPEN FONT LICENSE Version 1.1 - 26 February 2007",
               "PERMISSION & CONDITIONS", "TERMINATION", "DISCLAIMER")

# Avis MIT du paquet smp-noto-glyphs : le paquet npm n'a pas de fichier LICENSE ; avis repris du
# fichier LICENSE.md du dépôt source (https://github.com/digidem/styled-map-package).
AVIS_MIT_GLYPHES = """\
    Copyright (c) 2024 Awana Digital

    Permission is hereby granted, free of charge, to any person obtaining a copy of this software
    and associated documentation files (the "Software"), to deal in the Software without
    restriction, including without limitation the rights to use, copy, modify, merge, publish,
    distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the
    Software is furnished to do so, subject to the following conditions:

    The above copyright notice and this permission notice shall be included in all copies or
    substantial portions of the Software.

    THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING
    BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND
    NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM,
    DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
    OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
"""


def licences(source: str) -> str:
    return f"""\
Fond de carte de la recette FIDJU : licences et attribution
===========================================================

Données cartographiques (ziguinchor.pmtiles)
  © les contributeurs d'OpenStreetMap.
  Le fichier ziguinchor.pmtiles, téléchargeable publiquement sous /carte/ziguinchor.pmtiles, est
  un extrait d'OpenStreetMap (tuiles vectorielles du département de Ziguinchor), mis à disposition
  sous licence Open Database License (ODbL) 1.0 :
  https://opendatacommons.org/licenses/odbl/1-0/
  https://www.openstreetmap.org/copyright
  Source : build Protomaps Basemaps {source}
  (https://protomaps.com, données OpenStreetMap), découpé à l'emprise du département de Ziguinchor par
  infra/recette/carte/extraire.py ; provenance détaillée dans /carte/source.json.
  Attribution à afficher sur toute carte : « © les contributeurs d'OpenStreetMap », avec un lien
  vers https://www.openstreetmap.org/copyright.

Glyphes (polices/)
  Police GoNotoKurrent-Regular, assemblage des polices Noto Sans par le projet go-noto-universal
  (https://github.com/satbyy/go-noto-universal) : « Modified Version » des polices Noto au sens
  de la SIL Open Font License 1.1, sous cette même licence.
  Copyright The Noto Project Authors (https://github.com/notofonts).
  Texte intégral de la licence : /carte/OFL.txt (https://openfontlicense.org).
  Glyphes convertis au format PBF par le paquet npm smp-noto-glyphs 2.0.0
  (https://github.com/digidem/styled-map-package), sous licence MIT pour le paquet :
{AVIS_MIT_GLYPHES}"""


def copier_ofl(sortie: str) -> None:
    with open(OFL, encoding="utf-8") as f:
        texte = f.read()
    if not all(marque in texte for marque in OFL_MARQUES):
        raise Echec(f"texte de l'OFL 1.1 incomplet : {OFL}")
    with open(os.path.join(sortie, "OFL.txt"), "w", encoding="utf-8") as f:
        f.write(texte)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Fond de carte de Ziguinchor (recette FIDJU)")
    parser.add_argument("--sortie", required=True, help="dossier de sortie (le sous-dossier carte/ y est créé)")
    parser.add_argument("--source", default=SOURCE_URL, help="build PMTiles : adresse https ou fichier local")
    parser.add_argument("--glyphes", default=GLYPHES_URL, help="paquet de glyphes : adresse ou fichier local")
    parser.add_argument("--glyphes-integrite", default=GLYPHES_INTEGRITE)
    args = parser.parse_args(argv)

    sortie = os.path.join(args.sortie, "carte")
    os.makedirs(sortie, exist_ok=True)
    try:
        if args.source.startswith("https://"):
            lire = source_http(args.source)
        elif os.path.isfile(args.source):
            lire = source_fichier(args.source)
        else:
            raise Echec(f"source inconnue : {args.source}")
        journal(f"source : {args.source}")
        resultat = extraire_tuiles(lire, sortie)
        controle = controler_pmtiles(resultat["chemin"], resultat["tuiles"])
        journal(f"ziguinchor.pmtiles : {resultat['tuiles']} tuiles sur {resultat['tuiles_demandees']} demandées, "
                f"{controle['taille']} octets")

        paquet = telecharger(args.glyphes)
        controler_integrite(paquet, args.glyphes_integrite)
        plages = extraire_glyphes(paquet, sortie)
        journal(f"glyphes : {plages} plages")
        copier_ofl(sortie)
    except Echec as erreur:
        journal(f"ÉCHEC : {erreur}")
        return 1

    meta = resultat["metadonnees"]
    provenance = {
        "source": args.source,
        "build_protomaps": PROTOMAPS_BUILD if args.source == SOURCE_URL else None,
        "schema_tuiles": meta.get("version"),
        "date_donnees_osm": meta.get("planetiler:osm:osmosisreplicationtime"),
        "emprise": {"ouest": EMPRISE[0], "sud": EMPRISE[1], "est": EMPRISE[2], "nord": EMPRISE[3]},
        "zooms": [controle["zoom_min"], controle["zoom_max"]],
        "tuiles": resultat["tuiles"],
        "tuiles_demandees": resultat["tuiles_demandees"],
        "taille": controle["taille"],
        "sha256": controle["sha256"],
        "glyphes": {"paquet": args.glyphes, "integrite": args.glyphes_integrite, "plages": plages},
        "attribution": ATTRIBUTION,
    }
    with open(os.path.join(sortie, "source.json"), "w", encoding="utf-8") as f:
        json.dump(provenance, f, ensure_ascii=False, indent=2)
        f.write("\n")
    with open(os.path.join(sortie, "LICENCES.txt"), "w", encoding="utf-8") as f:
        f.write(licences(args.source))
    print(json.dumps(provenance, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    sys.exit(main())
