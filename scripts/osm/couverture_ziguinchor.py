#!/usr/bin/env python3
"""Couverture OpenStreetMap de la commune de Ziguinchor (story L0-06, issue #61).

Interroge l'API Overpass sur l'emprise de la commune (limite administrative
OSM si elle existe, sinon rectangle de repli) et produit :

- ``osm-ziguinchor.json`` : données utiles triées et comptages, stables d'un
  lancement à l'autre tant que les données OSM ne changent pas ;
- ``osm-ziguinchor-reperes.csv`` : repères nommés (nom, catégorie, quartier
  déduit, coordonnées, identifiant OSM) ;
- un résumé Markdown, ajouté au fichier passé par ``--resume`` (par exemple
  ``$GITHUB_STEP_SUMMARY``).

Bibliothèque standard Python 3 uniquement. Lecture seule : rien n'est écrit
dans OpenStreetMap.

Données © les contributeurs d'OpenStreetMap, sous licence ODbL 1.0.
"""

from __future__ import annotations

import argparse
import csv
import json
import math
import re
import sys
import time
import unicodedata
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

# --------------------------------------------------------------------------
# Paramètres
# --------------------------------------------------------------------------

POINTS_ACCES = (
    "https://overpass-api.de/api/interpreter",
    "https://overpass.kumi.systems/api/interpreter",
    "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
)
USER_AGENT = (
    "FIDJU-couverture-osm/1.0 "
    "(Africa Blue Interaction, projet FIDJU Ziguinchor; contact@africa.blue-interaction.com)"
)
DELAI_HTTP_S = 240
ESSAIS_PAR_POINT = 2
PAUSE_ENTRE_REQUETES_S = 3

# Centre-ville (environs de la mairie) et emprise attendue de la commune.
CENTRE_VILLE = (12.5681, -16.2719)
EMPRISE_ATTENDUE = {"sud": 12.52, "ouest": -16.33, "nord": 12.62, "est": -16.21}
# Une limite administrative n'est retenue comme « commune » que si son
# rectangle englobant reste dans cette zone élargie.
EMPRISE_TOLERANCE = {"sud": 12.45, "ouest": -16.42, "nord": 12.70, "est": -16.12}

TYPES_QUARTIER = ("suburb", "quarter", "neighbourhood")
TYPES_LIEUX_HABITES = TYPES_QUARTIER + ("village", "hamlet", "isolated_dwelling", "locality")
# Types admis pour rattacher un repère à un quartier. Les quartiers
# périphériques sont parfois saisis en place=village ou hamlet ; place=locality
# (lieu-dit, souvent un simple bâtiment) et isolated_dwelling sont exclus.
TYPES_RATTACHEMENT = TYPES_QUARTIER + ("village", "hamlet")
RAYON_QUARTIER_PROCHE_M = 1000

# Liste de référence des quartiers, à confirmer localement.
QUARTIERS_REFERENCE = (
    "Escale", "Boucotte", "Santhiaba", "Tilène", "Lyndiane", "Kandé", "Néma",
    "Belfort", "Goumel", "Djibock", "Colobane", "Kenya", "Peyrissac", "Diéfaye",
    "Boudody", "Grand-Dakar", "Alwar", "Kandialang", "Djiringho", "Château d'eau",
    "Soucoupapaye", "Diabir", "Coboda", "Cobitène", "Kadior",
)
# Graphies concurrentes connues : l'orthographe des noms locaux varie d'une
# source à l'autre.
VARIANTES_QUARTIERS = {
    "Kenya": ("Kénia", "Kenia"),
    "Diéfaye": ("Djefaye", "Djéfaye", "Diefaye", "Djiéfaye"),
    "Colobane": ("Kolobane",),
    "Cobitène": ("Kobitène",),
    "Djiringho": ("Djiringo", "Diringho"),
    "Soucoupapaye": ("Soukoupapaye",),
    "Lyndiane": ("Lydiane", "Lindiane"),
    "Djibock": ("Djibok",),
    "Diabir": ("Djabir",),
    "Grand-Dakar": ("Grand Dakar",),
}
# Bâtiments d'habitation : jamais retenus comme repères (données personnelles).
BATIMENTS_HABITATION = {
    "house", "residential", "apartments", "detached", "semidetached_house",
    "terrace", "hut", "bungalow", "farm", "dormitory",
}

CATEGORIES = (
    "aeroport", "transport", "marche", "sante", "pharmacie", "enseignement",
    "culte", "banque", "station_service", "administration", "hotel", "stade",
    "place_publique", "rond_point", "pont", "autre",
)
LIBELLES_CATEGORIES = {
    "aeroport": "Aéroport",
    "transport": "Gares routières, embarcadère, arrêts",
    "marche": "Marchés",
    "sante": "Hôpitaux et centres de santé",
    "pharmacie": "Pharmacies",
    "enseignement": "Écoles et universités",
    "culte": "Lieux de culte",
    "banque": "Banques et distributeurs",
    "station_service": "Stations-service",
    "administration": "Administrations",
    "hotel": "Hôtels et hébergements",
    "stade": "Stades et terrains de sport",
    "place_publique": "Places",
    "rond_point": "Ronds-points nommés",
    "pont": "Ponts nommés",
    "autre": "Autres lieux nommés",
}

ORDRE_VOIES = (
    "motorway", "trunk", "primary", "secondary", "tertiary", "unclassified",
    "residential", "living_street", "service", "pedestrian", "track", "road",
    "footway", "path", "steps", "cycleway",
)
VOIES_ROULABLES = {
    "motorway", "motorway_link", "trunk", "trunk_link", "primary", "primary_link",
    "secondary", "secondary_link", "tertiary", "tertiary_link", "unclassified",
    "residential", "living_street", "service", "track", "road",
}

ETIQUETTES_CONSERVEES = (
    "name", "name:fr", "name:wo", "alt_name", "old_name", "official_name",
    "short_name", "religion", "operator", "addr:street", "addr:suburb",
    "addr:housenumber", "healthcare", "isced:level",
)


# --------------------------------------------------------------------------
# Accès Overpass
# --------------------------------------------------------------------------

class ErreurOverpass(RuntimeError):
    pass


def interroger(requete: str, points_acces=POINTS_ACCES, journal=print) -> dict:
    """Envoie une requête Overpass, avec repli sur les points d'accès suivants."""
    corps = urllib.parse.urlencode({"data": requete}).encode("utf-8")
    erreurs = []
    for url in points_acces:
        for essai in range(1, ESSAIS_PAR_POINT + 1):
            demande = urllib.request.Request(
                url,
                data=corps,
                headers={
                    "User-Agent": USER_AGENT,
                    "Accept": "application/json",
                    "Content-Type": "application/x-www-form-urlencoded",
                },
                method="POST",
            )
            debut = time.monotonic()
            try:
                with urllib.request.urlopen(demande, timeout=DELAI_HTTP_S) as reponse:
                    brut = reponse.read()
                donnees = json.loads(brut.decode("utf-8"))
                remarque = donnees.get("remark", "")
                if "runtime error" in remarque or "Query timed out" in remarque:
                    raise ErreurOverpass(f"remarque Overpass : {remarque.strip()}")
                journal(
                    f"  {url} : {len(donnees.get('elements', []))} éléments, "
                    f"{len(brut) / 1e6:.1f} Mo, {time.monotonic() - debut:.0f} s"
                )
                donnees["_point_acces"] = url
                return donnees
            except urllib.error.HTTPError as exc:
                message = f"{url} essai {essai} : HTTP {exc.code}"
                attente = 20 * essai if exc.code in (429, 502, 503, 504) else 0
            except (urllib.error.URLError, TimeoutError, OSError, ValueError, ErreurOverpass) as exc:
                message = f"{url} essai {essai} : {exc}"
                attente = 10 * essai
            erreurs.append(message)
            journal(f"  échec — {message}")
            if essai < ESSAIS_PAR_POINT and attente:
                time.sleep(attente)
            elif essai < ESSAIS_PAR_POINT:
                break
    raise ErreurOverpass("tous les points d'accès ont échoué :\n" + "\n".join(erreurs))


def requete_limites() -> str:
    lat, lon = CENTRE_VILLE
    return f"""[out:json][timeout:90];
is_in({lat},{lon})->.a;
area.a["boundary"="administrative"]->.b;
(rel(pivot.b);way(pivot.b););
out tags bb;"""


def filtre_zone(zone: dict) -> tuple[str, str]:
    """Renvoie (préambule, filtre) Overpass pour la zone choisie."""
    if zone["methode"] == "limite_administrative":
        return f"area(id:{zone['id_zone_overpass']})->.zone;\n", "(area.zone)"
    e = zone["rectangle"]
    return "", f"({e['sud']},{e['ouest']},{e['nord']},{e['est']})"


def requete_lieux(zone: dict) -> str:
    preambule, f = filtre_zone(zone)
    niveaux = zone.get("niveaux_infracommunaux") or "9|10|11"
    types = "|".join(TYPES_LIEUX_HABITES + ("square",))
    return f"""[out:json][timeout:180];
{preambule}(
  nwr["place"~"^({types})$"]{f};
  rel["boundary"="administrative"]["admin_level"~"^({niveaux})$"]{f};
);
out tags geom;"""


def requete_hors_limite(zone: dict) -> str | None:
    """Lieux habités situés dans l'emprise attendue mais hors de la limite OSM."""
    if zone["methode"] != "limite_administrative":
        return None
    preambule, f = filtre_zone(zone)
    e = EMPRISE_ATTENDUE
    types = "|".join(TYPES_LIEUX_HABITES)
    return f"""[out:json][timeout:90];
{preambule}nwr["place"~"^({types})$"]({e['sud']},{e['ouest']},{e['nord']},{e['est']})->.r;
nwr["place"~"^({types})$"]{f}->.z;
(.r; - .z;);
out tags center;"""


def requete_reperes(zone: dict) -> str:
    preambule, f = filtre_zone(zone)
    return f"""[out:json][timeout:180];
{preambule}(
  nwr["amenity"]{f};
  nwr["shop"]["name"]{f};
  nwr["shop"~"^(mall|supermarket)$"]{f};
  nwr["tourism"]{f};
  nwr["leisure"~"^(stadium|sports_centre|park)$"]{f};
  nwr["leisure"]["name"]{f};
  nwr["office"]{f};
  nwr["healthcare"]{f};
  nwr["historic"]{f};
  nwr["aeroway"~"^(aerodrome|terminal)$"]{f};
  nwr["public_transport"="station"]{f};
  nwr["highway"="bus_stop"]{f};
  nwr["man_made"~"^(water_tower|pier|lighthouse|tower)$"]{f};
  nwr["building"]["name"]{f};
  nwr["landuse"="cemetery"]{f};
  nwr["addr:street"]{f};
  nwr["addr:housenumber"]{f};
);
out tags center;"""


def requete_voies(zone: dict) -> str:
    preambule, f = filtre_zone(zone)
    return f"""[out:json][timeout:240];
{preambule}way["highway"]{f};
out tags geom;
way["building"]{f};
out count;"""


# --------------------------------------------------------------------------
# Géométrie
# --------------------------------------------------------------------------

def distance_m(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    r = 6371008.8
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dp, dl = p2 - p1, math.radians(lon2 - lon1)
    a = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * r * math.asin(math.sqrt(a))


def longueur_m(geometrie: list[dict]) -> float:
    total = 0.0
    for a, b in zip(geometrie, geometrie[1:]):
        if a and b:
            total += distance_m(a["lat"], a["lon"], b["lat"], b["lon"])
    return total


def segments(element: dict) -> list[tuple[tuple[float, float], tuple[float, float]]]:
    """Segments du contour d'un chemin fermé ou d'une relation multipolygone.

    La règle pair-impair ne demande pas d'assembler les anneaux : il suffit
    de compter les croisements sur l'ensemble des segments extérieurs et
    intérieurs.
    """
    traits = []
    if element["type"] == "way":
        traits.append(element.get("geometry") or [])
    elif element["type"] == "relation":
        for membre in element.get("members", []):
            if membre.get("type") == "way" and membre.get("role") in ("outer", "inner", ""):
                traits.append(membre.get("geometry") or [])
    resultat = []
    for trait in traits:
        points = [(p["lat"], p["lon"]) for p in trait if p]
        resultat.extend(zip(points, points[1:]))
    return resultat


def contient(segs, lat: float, lon: float) -> bool:
    dedans = False
    for (lat1, lon1), (lat2, lon2) in segs:
        if (lat1 > lat) != (lat2 > lat):
            lon_x = lon1 + (lat - lat1) * (lon2 - lon1) / (lat2 - lat1)
            if lon < lon_x:
                dedans = not dedans
    return dedans


def est_surface(element: dict) -> bool:
    if element["type"] == "relation":
        return True
    if element["type"] == "way":
        g = element.get("geometry") or []
        return len(g) >= 4 and g[0] == g[-1]
    return False


def centre(element: dict) -> tuple[float, float] | None:
    if "lat" in element and "lon" in element:
        return element["lat"], element["lon"]
    if "center" in element:
        return element["center"]["lat"], element["center"]["lon"]
    b = element.get("bounds")
    if b:
        return (b["minlat"] + b["maxlat"]) / 2, (b["minlon"] + b["maxlon"]) / 2
    g = [p for p in element.get("geometry") or [] if p]
    if g:
        return sum(p["lat"] for p in g) / len(g), sum(p["lon"] for p in g) / len(g)
    return None


def surface_rectangle(element: dict) -> float:
    b = element.get("bounds")
    if not b:
        return float("inf")
    return (b["maxlat"] - b["minlat"]) * (b["maxlon"] - b["minlon"])


# --------------------------------------------------------------------------
# Choix de l'emprise
# --------------------------------------------------------------------------

def nettoyer(texte: str) -> str:
    """Retire les caractères invisibles (trait d'union conditionnel, etc.) d'un nom."""
    texte = re.sub("[­​‌‍⁠﻿]", "", texte or "")
    return re.sub(r"\s+", " ", texte).strip()


def normaliser(texte: str) -> str:
    sans_accents = unicodedata.normalize("NFKD", texte or "")
    sans_accents = "".join(c for c in sans_accents if not unicodedata.combining(c))
    return re.sub(r"[^a-z0-9]", "", sans_accents.lower())


def niveau(element: dict) -> int:
    try:
        return int(element.get("tags", {}).get("admin_level", ""))
    except ValueError:
        return -1


def rectangle(element: dict) -> dict | None:
    b = element.get("bounds")
    if not b:
        return None
    return {
        "sud": round(b["minlat"], 5), "ouest": round(b["minlon"], 5),
        "nord": round(b["maxlat"], 5), "est": round(b["maxlon"], 5),
    }


def dans_tolerance(r: dict | None) -> bool:
    if not r:
        return False
    t = EMPRISE_TOLERANCE
    return r["sud"] >= t["sud"] and r["ouest"] >= t["ouest"] and r["nord"] <= t["nord"] and r["est"] <= t["est"]


def choisir_zone(elements: list[dict], rectangle_force: dict | None = None) -> dict:
    """Choisit la limite administrative de la commune, ou le rectangle de repli."""
    candidats = []
    for el in elements:
        tags = el.get("tags", {})
        r = rectangle(el)
        candidats.append({
            "id_osm": f"{el['type']}/{el['id']}",
            "nom": tags.get("name", ""),
            "admin_level": tags.get("admin_level", ""),
            "rectangle": r,
            "retenu_possible": "ziguinchor" in normaliser(tags.get("name", "")) and dans_tolerance(r),
        })
    candidats.sort(key=lambda c: (niveau({"tags": {"admin_level": c["admin_level"]}}), c["id_osm"]))
    zone = {
        "emprise_attendue": EMPRISE_ATTENDUE,
        "candidats_limites": candidats,
    }
    possibles = [c for c in candidats if c["retenu_possible"]]
    if rectangle_force is None and possibles:
        choix = max(possibles, key=lambda c: (int(c["admin_level"] or -1), c["id_osm"]))
        type_osm, ident = choix["id_osm"].split("/")
        base = 3600000000 if type_osm == "relation" else 2400000000
        n = int(choix["admin_level"] or 8)
        zone.update({
            "methode": "limite_administrative",
            "limite": choix,
            "id_zone_overpass": base + int(ident),
            "rectangle": choix["rectangle"],
            "niveaux_infracommunaux": "|".join(str(i) for i in range(n + 1, 12)) or "11",
        })
    else:
        zone.update({
            "methode": "rectangle",
            "limite": None,
            "rectangle": rectangle_force or EMPRISE_ATTENDUE,
            "motif": (
                "rectangle imposé en ligne de commande" if rectangle_force
                else "aucune limite administrative « Ziguinchor » compatible avec l'emprise attendue"
            ),
        })
    r, a = zone["rectangle"], EMPRISE_ATTENDUE
    zone["ecart_emprise_deg"] = {k: round(r[k] - a[k], 4) for k in ("sud", "ouest", "nord", "est")}
    return zone


# --------------------------------------------------------------------------
# Classement des repères
# --------------------------------------------------------------------------

def categorie(tags: dict) -> tuple[str, str] | None:
    """Renvoie (catégorie FIDJU, clé OSM « clé=valeur ») ou None."""
    a = tags.get("amenity", "")
    h = tags.get("healthcare", "")

    def cv(cle):
        return f"{cle}={tags[cle]}"

    if tags.get("aeroway") in ("aerodrome", "terminal"):
        return "aeroport", cv("aeroway")
    if a in ("bus_station", "ferry_terminal", "taxi"):
        return "transport", cv("amenity")
    if tags.get("public_transport") == "station":
        return "transport", cv("public_transport")
    if tags.get("man_made") == "pier":
        return "transport", cv("man_made")
    if tags.get("highway") == "bus_stop":
        return "transport", cv("highway")
    if a == "marketplace":
        return "marche", cv("amenity")
    if a == "pharmacy" or h == "pharmacy":
        return "pharmacie", cv("amenity") if a == "pharmacy" else cv("healthcare")
    if a in ("hospital", "clinic", "doctors", "dentist", "health_post"):
        return "sante", cv("amenity")
    if h:
        return "sante", cv("healthcare")
    if a in ("school", "university", "college", "kindergarten", "training", "library"):
        return "enseignement", cv("amenity")
    if a == "place_of_worship":
        return "culte", cv("amenity")
    if a in ("bank", "atm", "bureau_de_change", "money_transfer", "payment_centre"):
        return "banque", cv("amenity")
    if a == "fuel":
        return "station_service", cv("amenity")
    if a in ("townhall", "police", "courthouse", "post_office", "fire_station", "prison", "customs"):
        return "administration", cv("amenity")
    if tags.get("office") in ("government", "administrative"):
        return "administration", cv("office")
    if tags.get("tourism") in ("hotel", "guest_house", "hostel", "motel", "apartment", "camp_site"):
        return "hotel", cv("tourism")
    if tags.get("leisure") in ("stadium", "sports_centre"):
        return "stade", cv("leisure")
    if tags.get("leisure") == "pitch" and tags.get("name"):
        return "stade", cv("leisure")
    if tags.get("place") == "square":
        return "place_publique", cv("place")
    if tags.get("highway") == "pedestrian" and normaliser(tags.get("name", "")).startswith("place"):
        return "place_publique", cv("highway")
    if tags.get("highway") and tags.get("junction") in ("roundabout", "circular") and tags.get("name"):
        return "rond_point", cv("junction")
    if tags.get("highway") and tags.get("bridge") and normaliser(tags.get("name", "")).startswith("pont"):
        return "pont", "bridge=" + tags["bridge"]
    if tags.get("name"):
        if tags.get("building") in BATIMENTS_HABITATION and not any(
            k in tags for k in ("amenity", "shop", "tourism", "leisure", "office", "historic", "man_made", "craft")
        ):
            return None
        for cle in ("amenity", "shop", "tourism", "leisure", "office", "historic", "man_made",
                    "landuse", "building", "craft", "club"):
            if cle in tags:
                return "autre", cv(cle)
    return None


# --------------------------------------------------------------------------
# Traitement
# --------------------------------------------------------------------------

def arrondi(x: float) -> float:
    return round(x, 6)


def id_osm(el: dict) -> str:
    return f"{el['type']}/{el['id']}"


def etiquettes_utiles(tags: dict) -> dict:
    return {k: tags[k] for k in ETIQUETTES_CONSERVEES if k in tags and k != "name"}


class Localisateur:
    """Déduit le quartier d'un point : polygone d'abord, sinon point le plus proche."""

    def __init__(self, quartiers: list[dict], elements_lieux: list[dict]):
        self.polygones = []
        self.points = []
        par_id = {id_osm(e): e for e in elements_lieux}
        for q in quartiers:
            el = par_id.get(q["id_osm"])
            if el is None:
                continue
            if q["source"] == "limite_administrative" or (est_surface(el) and q["type"] in TYPES_QUARTIER):
                segs = segments(el)
                if segs:
                    rang = 0 if q["source"] == "limite_administrative" else 1
                    self.polygones.append((rang, surface_rectangle(el), q["nom"], segs))
            elif q["type"] in TYPES_RATTACHEMENT:
                self.points.append((q["nom"], q["lat"], q["lon"]))
        self.polygones.sort(key=lambda p: (p[0], p[1], p[2]))

    def quartier(self, lat: float, lon: float) -> tuple[str, str]:
        for _rang, _surf, nom, segs in self.polygones:
            if contient(segs, lat, lon):
                return nom, "polygone"
        meilleur = None
        for nom, plat, plon in self.points:
            d = distance_m(lat, lon, plat, plon)
            if d <= RAYON_QUARTIER_PROCHE_M and (meilleur is None or d < meilleur[0]):
                meilleur = (d, nom)
        if meilleur:
            return meilleur[1], "plus_proche"
        return "", ""


def extraire_quartiers(elements_lieux: list[dict], zone: dict) -> tuple[list[dict], list[dict]]:
    """Sépare les lieux habités (place=*) des limites infracommunales."""
    commune_id = zone["limite"]["id_osm"] if zone.get("limite") else None
    lieux, places = [], []
    for el in elements_lieux:
        tags = el.get("tags", {})
        c = centre(el)
        if c is None or id_osm(el) == commune_id:
            continue
        if tags.get("boundary") == "administrative":
            source, type_lieu = "limite_administrative", f"admin_level={tags.get('admin_level', '')}"
        elif tags.get("place") == "square":
            places.append(el)
            continue
        else:
            source, type_lieu = "place", tags.get("place", "")
        lieux.append({
            "id_osm": id_osm(el),
            "nom": nettoyer(tags.get("name", "")),
            "type": type_lieu,
            "source": source,
            "geometrie": "surface" if est_surface(el) else ("point" if el["type"] == "node" else "ligne"),
            "lat": arrondi(c[0]),
            "lon": arrondi(c[1]),
            "etiquettes": etiquettes_utiles(tags),
        })
    lieux.sort(key=lambda q: (normaliser(q["nom"]), q["id_osm"]))
    return lieux, places


def analyser_voies(elements_voies: list[dict]) -> tuple[dict, list[dict], list[dict], int | None]:
    par_type: dict[str, dict] = {}
    noms: dict[str, dict] = {}
    reperes_voies = []
    batiments = None
    for el in elements_voies:
        if el["type"] == "count":
            batiments = int(el.get("tags", {}).get("ways", el.get("tags", {}).get("total", 0)))
            continue
        tags = el.get("tags", {})
        type_voie = tags.get("highway", "")
        if not type_voie:
            continue
        nom = nettoyer(tags.get("name", ""))
        lg = longueur_m(el.get("geometry") or [])
        stat = par_type.setdefault(type_voie, {
            "troncons_avec_nom": 0, "troncons_sans_nom": 0, "km_avec_nom": 0.0, "km_sans_nom": 0.0,
        })
        if nom:
            stat["troncons_avec_nom"] += 1
            stat["km_avec_nom"] += lg / 1000
            entree = noms.setdefault(nom, {"nom": nom, "types": set(), "troncons": 0, "km": 0.0, "points": []})
            entree["types"].add(type_voie)
            entree["troncons"] += 1
            entree["km"] += lg / 1000
            c = centre(el)
            if c:
                entree["points"].append(c)
        else:
            stat["troncons_sans_nom"] += 1
            stat["km_sans_nom"] += lg / 1000
        if categorie(tags) and categorie(tags)[0] in ("rond_point", "pont", "place_publique"):
            reperes_voies.append(el)
    for stat in par_type.values():
        stat["km_avec_nom"] = round(stat["km_avec_nom"], 2)
        stat["km_sans_nom"] = round(stat["km_sans_nom"], 2)
    rues = []
    for entree in noms.values():
        pts = entree.pop("points")
        rues.append({
            "nom": entree["nom"],
            "types": sorted(entree["types"]),
            "troncons": entree["troncons"],
            "km": round(entree["km"], 2),
            "lat": arrondi(sum(p[0] for p in pts) / len(pts)) if pts else None,
            "lon": arrondi(sum(p[1] for p in pts) / len(pts)) if pts else None,
        })
    rues.sort(key=lambda r: (normaliser(r["nom"]), r["nom"]))
    cle_type = {t: i for i, t in enumerate(ORDRE_VOIES)}
    par_type = dict(sorted(par_type.items(), key=lambda kv: (cle_type.get(kv[0], 99), kv[0])))
    return par_type, rues, reperes_voies, batiments


def construire_reperes(elements: list[dict], localisateur: Localisateur) -> tuple[list[dict], dict, dict]:
    vus = set()
    reperes = []
    comptes_cat = {c: {"total": 0, "avec_nom": 0} for c in CATEGORIES}
    comptes_cles: dict[str, dict] = {}
    for el in elements:
        ident = id_osm(el)
        if ident in vus:
            continue
        vus.add(ident)
        tags = el.get("tags", {})
        cat = categorie(tags)
        if cat is None:
            continue
        nom_cat, cle = cat
        nom = nettoyer(tags.get("name", ""))
        comptes_cat[nom_cat]["total"] += 1
        cc = comptes_cles.setdefault(cle, {"categorie": nom_cat, "total": 0, "avec_nom": 0})
        cc["total"] += 1
        if not nom:
            continue
        comptes_cat[nom_cat]["avec_nom"] += 1
        cc["avec_nom"] += 1
        c = centre(el)
        if c is None:
            continue
        quartier, methode = localisateur.quartier(c[0], c[1])
        reperes.append({
            "id_osm": ident,
            "nom": nom,
            "categorie": nom_cat,
            "categorie_osm": cle,
            "quartier": quartier,
            "quartier_methode": methode,
            "lat": arrondi(c[0]),
            "lon": arrondi(c[1]),
            "etiquettes": etiquettes_utiles(tags),
        })
    ordre = {c: i for i, c in enumerate(CATEGORIES)}
    reperes.sort(key=lambda r: (ordre[r["categorie"]], normaliser(r["nom"]), r["id_osm"]))
    comptes_cles = dict(sorted(comptes_cles.items(), key=lambda kv: (ordre[kv[1]["categorie"]], kv[0])))
    return reperes, comptes_cat, comptes_cles


def _correspond(cles: set[str], variantes: set[str]) -> bool:
    return any(
        cle == v or (len(cle) >= 5 and cle in v) or (len(v) >= 5 and v in cle)
        for cle in cles for v in variantes
    )


def _variantes_lieu(q: dict) -> set[str]:
    noms = [q["nom"]] + [q["etiquettes"].get(k, "") for k in
                         ("alt_name", "old_name", "name:fr", "name:wo", "official_name")]
    return {normaliser(v) for v in noms if v}


def comparer_reference(quartiers: list[dict], rues: list[dict], reperes: list[dict],
                       hors_limite: list[dict] | None = None) -> dict:
    """Compare les lieux OSM à la liste de référence des quartiers (à confirmer localement)."""
    hors_limite = hors_limite or []
    lieux = [(q, _variantes_lieu(q)) for q in quartiers]
    lieux_hors = [(q, _variantes_lieu(q)) for q in hors_limite]
    autres_noms = [normaliser(r["nom"]) for r in rues] + [normaliser(r["nom"]) for r in reperes]
    resultats = []
    rattaches = set()
    for ref in QUARTIERS_REFERENCE:
        cles = {normaliser(ref)} | {normaliser(v) for v in VARIANTES_QUARTIERS.get(ref, ())}
        dedans = [q for q, v in lieux if _correspond(cles, v)]
        dehors = [q for q, v in lieux_hors if _correspond(cles, v)]
        rattaches.update(q["id_osm"] for q in dedans)
        mentions = sum(1 for n in autres_noms if any(len(c) >= 4 and c in n for c in cles))
        if dedans:
            statut = "trouve"
        elif dehors:
            statut = "trouve_hors_limite"
        elif mentions:
            statut = "mentionne"
        else:
            statut = "absent"
        resultats.append({
            "quartier_reference": ref,
            "statut": statut,
            "objets_osm": sorted(f"{q['nom']} ({q['type']}, {q['id_osm']})" for q in dedans + dehors),
            "mentions_dans_autres_noms": mentions,
        })
    hors_reference = sorted(
        (f"{q['nom']} ({q['type']}, {q['id_osm']})" for q in quartiers
         if q["id_osm"] not in rattaches and q["source"] == "place"),
        key=normaliser,
    )
    return {
        "avertissement": "Liste de référence à confirmer localement.",
        "resultats": resultats,
        "lieux_osm_hors_reference": hors_reference,
    }


def date_donnees(*reponses: dict) -> str:
    horodatages = [r.get("osm3s", {}).get("timestamp_osm_base", "") for r in reponses if r]
    horodatages = [h for h in horodatages if h]
    return min(horodatages)[:10] if horodatages else ""


def analyser(rep_limites: dict, rep_lieux: dict, rep_reperes: dict, rep_voies: dict, zone: dict,
             rep_hors_limite: dict | None = None) -> dict:
    """Assemble le jeu de données final à partir des réponses Overpass."""
    elements_lieux = rep_lieux.get("elements", [])
    quartiers, places = extraire_quartiers(elements_lieux, zone)
    hors_limite, _ = extraire_quartiers((rep_hors_limite or {}).get("elements", []), zone)
    localisateur = Localisateur(quartiers, elements_lieux)
    par_type, rues, reperes_voies, batiments = analyser_voies(rep_voies.get("elements", []))
    reperes, comptes_cat, comptes_cles = construire_reperes(
        rep_reperes.get("elements", []) + places + reperes_voies, localisateur
    )
    adresses = {"objets_avec_rue": 0, "objets_avec_numero": 0, "rues_distinctes_citees": 0}
    rues_citees = set()
    for el in {id_osm(e): e for e in rep_reperes.get("elements", [])}.values():
        tags = el.get("tags", {})
        if tags.get("addr:street"):
            adresses["objets_avec_rue"] += 1
            rues_citees.add(tags["addr:street"].strip())
        if tags.get("addr:housenumber"):
            adresses["objets_avec_numero"] += 1
    adresses["rues_distinctes_citees"] = len(rues_citees)

    types_quartier = {}
    for q in quartiers:
        types_quartier[q["type"]] = types_quartier.get(q["type"], 0) + 1
    roulables = [v for t, v in par_type.items() if t in VOIES_ROULABLES]
    comptages = {
        "quartiers_par_type": dict(sorted(types_quartier.items())),
        "quartiers_suburb_quarter_neighbourhood": sum(
            1 for q in quartiers if q["source"] == "place" and q["type"] in TYPES_QUARTIER
        ),
        "voies_par_type": par_type,
        "voies_roulables": {
            "troncons_avec_nom": sum(v["troncons_avec_nom"] for v in roulables),
            "troncons_sans_nom": sum(v["troncons_sans_nom"] for v in roulables),
            "km_avec_nom": round(sum(v["km_avec_nom"] for v in roulables), 2),
            "km_sans_nom": round(sum(v["km_sans_nom"] for v in roulables), 2),
        },
        "noms_de_voies_distincts": len(rues),
        "reperes_par_categorie": comptes_cat,
        "reperes_par_cle_osm": comptes_cles,
        "reperes_nommes": len(reperes),
        "adresses": adresses,
        "batiments": batiments,
    }
    return {
        "source": {
            "donnees": "OpenStreetMap, via l'API Overpass",
            "licence": "Open Database License (ODbL) 1.0",
            "attribution": "© les contributeurs d'OpenStreetMap",
            "date_donnees_osm": date_donnees(rep_lieux, rep_reperes, rep_voies),
            "script": "scripts/osm/couverture_ziguinchor.py",
        },
        "emprise": zone,
        "comptages": comptages,
        "comparaison_quartiers_reference": comparer_reference(quartiers, rues, reperes, hors_limite),
        "quartiers": quartiers,
        "lieux_hors_limite_dans_emprise_attendue": hors_limite,
        "voies_nommees": rues,
        "reperes": reperes,
    }


# --------------------------------------------------------------------------
# Écriture
# --------------------------------------------------------------------------

def ecrire_json(donnees: dict, chemin: Path) -> None:
    chemin.write_text(json.dumps(donnees, ensure_ascii=False, indent=2, sort_keys=False) + "\n", encoding="utf-8")


def ecrire_csv(reperes: list[dict], chemin: Path) -> None:
    with chemin.open("w", encoding="utf-8", newline="") as f:
        w = csv.writer(f, lineterminator="\n")
        w.writerow(["nom", "categorie", "categorie_osm", "quartier", "quartier_methode", "lat", "lon", "id_osm"])
        for r in reperes:
            w.writerow([r["nom"], r["categorie"], r["categorie_osm"], r["quartier"],
                        r["quartier_methode"], f"{r['lat']:.6f}", f"{r['lon']:.6f}", r["id_osm"]])


def resume_markdown(d: dict) -> str:
    c = d["comptages"]
    z = d["emprise"]
    l = []
    l.append("## Couverture OpenStreetMap de Ziguinchor")
    l.append("")
    l.append(f"Données du {d['source']['date_donnees_osm']} — {d['source']['attribution']}, licence ODbL.")
    l.append("")
    if z["methode"] == "limite_administrative":
        lim = z["limite"]
        l.append(f"Emprise : limite administrative « {lim['nom']} » ({lim['id_osm']}, admin_level {lim['admin_level']}), "
                 f"rectangle {lim['rectangle']}.")
    else:
        l.append(f"Emprise : rectangle {z['rectangle']} ({z.get('motif', '')}).")
    l.append("")
    l.append(f"- Quartiers (suburb, quarter, neighbourhood) : {c['quartiers_suburb_quarter_neighbourhood']}")
    l.append(f"- Lieux par type : {c['quartiers_par_type']}")
    vr = c["voies_roulables"]
    l.append(f"- Voies roulables : {vr['troncons_avec_nom']} tronçons nommés ({vr['km_avec_nom']} km), "
             f"{vr['troncons_sans_nom']} sans nom ({vr['km_sans_nom']} km)")
    l.append(f"- Noms de voies distincts : {c['noms_de_voies_distincts']}")
    l.append(f"- Repères nommés : {c['reperes_nommes']}")
    l.append(f"- Adresses : {c['adresses']}")
    l.append(f"- Bâtiments : {c['batiments']}")
    l.append("")
    l.append("| Type de voie | Nommés | Sans nom | km nommés | km sans nom |")
    l.append("| --- | ---: | ---: | ---: | ---: |")
    for t, v in c["voies_par_type"].items():
        l.append(f"| {t} | {v['troncons_avec_nom']} | {v['troncons_sans_nom']} | {v['km_avec_nom']} | {v['km_sans_nom']} |")
    l.append("")
    l.append("| Catégorie de repère | Total | Nommés |")
    l.append("| --- | ---: | ---: |")
    for cat, v in c["reperes_par_categorie"].items():
        l.append(f"| {LIBELLES_CATEGORIES[cat]} | {v['total']} | {v['avec_nom']} |")
    l.append("")
    l.append("| Quartier de référence (à confirmer) | Statut | Objets OSM |")
    l.append("| --- | --- | --- |")
    for r in d["comparaison_quartiers_reference"]["resultats"]:
        l.append(f"| {r['quartier_reference']} | {r['statut']} | {'; '.join(r['objets_osm'])} |")
    l.append("")
    autres = d["comparaison_quartiers_reference"]["lieux_osm_hors_reference"]
    l.append(f"Lieux OSM absents de la liste de référence : {'; '.join(autres) or 'aucun'}.")
    l.append("")
    dehors = d["lieux_hors_limite_dans_emprise_attendue"]
    l.append("Lieux habités de l'emprise attendue hors de la limite OSM : "
             + ("; ".join(f"{q['nom']} ({q['type']}, {q['id_osm']})" for q in dehors) or "aucun") + ".")
    l.append("")
    return "\n".join(l)


def principal(argv=None) -> int:
    p = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    p.add_argument("--sortie", default="docs/cartographie/donnees", help="dossier des fichiers produits")
    p.add_argument("--resume", help="fichier Markdown auquel ajouter le résumé (ex. $GITHUB_STEP_SUMMARY)")
    p.add_argument("--rectangle", help="impose un rectangle sud,ouest,nord,est au lieu de la limite administrative")
    args = p.parse_args(argv)

    force = None
    if args.rectangle:
        s, o, n, e = (float(x) for x in args.rectangle.split(","))
        force = {"sud": s, "ouest": o, "nord": n, "est": e}

    def journal(msg):
        print(msg, flush=True)

    journal("1/5 Limites administratives contenant le centre-ville")
    rep_limites = interroger(requete_limites(), journal=journal)
    zone = choisir_zone(rep_limites.get("elements", []), force)
    journal(f"   emprise : {zone['methode']} {zone.get('limite') or zone['rectangle']}")
    time.sleep(PAUSE_ENTRE_REQUETES_S)
    journal("2/5 Quartiers et lieux habités")
    rep_lieux = interroger(requete_lieux(zone), journal=journal)
    time.sleep(PAUSE_ENTRE_REQUETES_S)
    journal("3/5 Lieux habités de l'emprise attendue situés hors de la limite OSM")
    requete = requete_hors_limite(zone)
    rep_hors = interroger(requete, journal=journal) if requete else {}
    time.sleep(PAUSE_ENTRE_REQUETES_S)
    journal("4/5 Repères")
    rep_reperes = interroger(requete_reperes(zone), journal=journal)
    time.sleep(PAUSE_ENTRE_REQUETES_S)
    journal("5/5 Voies et bâtiments")
    rep_voies = interroger(requete_voies(zone), journal=journal)

    donnees = analyser(rep_limites, rep_lieux, rep_reperes, rep_voies, zone, rep_hors)
    sortie = Path(args.sortie)
    sortie.mkdir(parents=True, exist_ok=True)
    ecrire_json(donnees, sortie / "osm-ziguinchor.json")
    ecrire_csv(donnees["reperes"], sortie / "osm-ziguinchor-reperes.csv")
    resume = resume_markdown(donnees)
    journal(resume)
    if args.resume:
        with open(args.resume, "a", encoding="utf-8") as f:
            f.write(resume + "\n")
    return 0


if __name__ == "__main__":
    try:
        sys.exit(principal())
    except ErreurOverpass as exc:
        message = str(exc).replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A")
        print(f"::error title=Overpass injoignable::{message}", file=sys.stderr)
        sys.exit(2)
