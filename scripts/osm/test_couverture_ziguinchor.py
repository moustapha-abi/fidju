"""Tests du script de couverture OSM (sans réseau).

Lancement : python3 -m unittest discover -s scripts/osm -p 'test_*.py'
"""

import json
import tempfile
import unittest
from pathlib import Path

import couverture_ziguinchor as c


def carre(lat0, lon0, cote):
    pts = [(lat0, lon0), (lat0, lon0 + cote), (lat0 + cote, lon0 + cote), (lat0 + cote, lon0), (lat0, lon0)]
    return [{"lat": a, "lon": b} for a, b in pts]


def bornes(geom):
    return {
        "minlat": min(p["lat"] for p in geom), "maxlat": max(p["lat"] for p in geom),
        "minlon": min(p["lon"] for p in geom), "maxlon": max(p["lon"] for p in geom),
    }


COMMUNE = {
    "type": "relation", "id": 111,
    "tags": {"boundary": "administrative", "admin_level": "8", "name": "Ziguinchor"},
    "bounds": {"minlat": 12.53, "minlon": -16.32, "maxlat": 12.61, "maxlon": -16.22},
}
REGION = {
    "type": "relation", "id": 222,
    "tags": {"boundary": "administrative", "admin_level": "4", "name": "Région de Ziguinchor"},
    "bounds": {"minlat": 12.3, "minlon": -16.8, "maxlat": 13.0, "maxlon": -15.9},
}
SENEGAL = {
    "type": "relation", "id": 333,
    "tags": {"boundary": "administrative", "admin_level": "2", "name": "Sénégal"},
    "bounds": {"minlat": 12.3, "minlon": -17.6, "maxlat": 16.7, "maxlon": -11.3},
}


def jeu_de_donnees():
    geom_boucotte = carre(12.560, -16.280, 0.010)
    lieux = {
        "osm3s": {"timestamp_osm_base": "2026-10-23T10:00:00Z"},
        "elements": [
            {"type": "way", "id": 10, "tags": {"place": "neighbourhood", "name": "Boucotte"},
             "geometry": geom_boucotte, "bounds": bornes(geom_boucotte)},
            {"type": "node", "id": 11, "lat": 12.585, "lon": -16.270, "tags": {"place": "suburb", "name": "Tilène"}},
            {"type": "node", "id": 12, "lat": 12.580, "lon": -16.300, "tags": {"place": "village", "name": "Kandé"}},
            {"type": "node", "id": 13, "lat": 12.582, "lon": -16.272, "tags": {"place": "square", "name": "Place de l'Indépendance"}},
        ],
    }
    reperes = {
        "osm3s": {"timestamp_osm_base": "2026-10-23T10:01:00Z"},
        "elements": [
            {"type": "node", "id": 20, "lat": 12.565, "lon": -16.275, "tags": {"amenity": "marketplace", "name": "Marché Saint-Maur"}},
            {"type": "way", "id": 21, "center": {"lat": 12.586, "lon": -16.271},
             "tags": {"amenity": "hospital", "name": "Hôpital régional", "addr:street": "Avenue X"}},
            {"type": "node", "id": 22, "lat": 12.50, "lon": -16.10, "tags": {"amenity": "school", "name": "École isolée"}},
            {"type": "node", "id": 23, "lat": 12.57, "lon": -16.27, "tags": {"amenity": "pharmacy"}},
            {"type": "node", "id": 20, "lat": 12.565, "lon": -16.275, "tags": {"amenity": "marketplace", "name": "Marché Saint-Maur"}},
            {"type": "node", "id": 24, "lat": 12.58, "lon": -16.27, "tags": {"amenity": "parking"}},
        ],
    }
    route = [{"lat": 12.560, "lon": -16.280}, {"lat": 12.570, "lon": -16.280}]
    voies = {
        "osm3s": {"timestamp_osm_base": "2026-10-23T10:02:00Z"},
        "elements": [
            {"type": "way", "id": 30, "tags": {"highway": "primary", "name": "Avenue Émile Badiane"}, "geometry": route},
            {"type": "way", "id": 31, "tags": {"highway": "primary", "name": "Avenue Émile Badiane"}, "geometry": route},
            {"type": "way", "id": 32, "tags": {"highway": "residential"}, "geometry": route},
            {"type": "way", "id": 33, "tags": {"highway": "primary", "junction": "roundabout", "name": "Rond-point Jean-Paul II"},
             "geometry": route},
            {"type": "count", "id": 0, "tags": {"nodes": "0", "ways": "4321", "relations": "0", "total": "4321"}},
        ],
    }
    return lieux, reperes, voies


class TestEmprise(unittest.TestCase):
    def test_retient_la_commune_et_pas_la_region(self):
        zone = c.choisir_zone([SENEGAL, REGION, COMMUNE])
        self.assertEqual(zone["methode"], "limite_administrative")
        self.assertEqual(zone["limite"]["id_osm"], "relation/111")
        self.assertEqual(zone["id_zone_overpass"], 3600000111)
        self.assertEqual(zone["niveaux_infracommunaux"], "9|10|11")

    def test_repli_sur_le_rectangle(self):
        zone = c.choisir_zone([SENEGAL, REGION])
        self.assertEqual(zone["methode"], "rectangle")
        self.assertEqual(zone["rectangle"], c.EMPRISE_ATTENDUE)
        self.assertIn("(12.52,-16.33,12.62,-16.21)", c.requete_reperes(zone))

    def test_rectangle_impose(self):
        force = {"sud": 12.5, "ouest": -16.4, "nord": 12.7, "est": -16.2}
        zone = c.choisir_zone([COMMUNE], force)
        self.assertEqual(zone["methode"], "rectangle")
        self.assertEqual(zone["rectangle"], force)

    def test_requetes_sur_la_zone(self):
        zone = c.choisir_zone([COMMUNE])
        for requete in (c.requete_lieux(zone), c.requete_reperes(zone), c.requete_voies(zone)):
            self.assertIn("area(id:3600000111)->.zone;", requete)
            self.assertIn("(area.zone)", requete)


class TestGeometrie(unittest.TestCase):
    def test_point_dans_polygone(self):
        way = {"type": "way", "geometry": carre(0, 0, 1)}
        self.assertTrue(c.contient(c.segments(way), 0.5, 0.5))
        self.assertFalse(c.contient(c.segments(way), 1.5, 0.5))

    def test_multipolygone_avec_trou(self):
        rel = {"type": "relation", "members": [
            {"type": "way", "role": "outer", "geometry": carre(0, 0, 3)},
            {"type": "way", "role": "inner", "geometry": carre(1, 1, 1)},
        ]}
        segs = c.segments(rel)
        self.assertTrue(c.contient(segs, 0.5, 0.5))
        self.assertFalse(c.contient(segs, 1.5, 1.5))

    def test_longueur(self):
        # 0,01 degré de latitude vaut environ 1,11 km.
        lg = c.longueur_m([{"lat": 12.56, "lon": -16.28}, {"lat": 12.57, "lon": -16.28}])
        self.assertAlmostEqual(lg, 1112, delta=5)


class TestCategories(unittest.TestCase):
    def test_categories(self):
        cas = {
            "marche": {"amenity": "marketplace"},
            "pharmacie": {"healthcare": "pharmacy"},
            "sante": {"healthcare": "centre"},
            "enseignement": {"amenity": "university"},
            "culte": {"amenity": "place_of_worship"},
            "banque": {"amenity": "bank"},
            "station_service": {"amenity": "fuel"},
            "transport": {"amenity": "ferry_terminal"},
            "aeroport": {"aeroway": "aerodrome"},
            "administration": {"office": "government"},
            "hotel": {"tourism": "hotel"},
            "stade": {"leisure": "stadium"},
            "place_publique": {"place": "square"},
            "rond_point": {"highway": "primary", "junction": "roundabout", "name": "Rond-point"},
            "pont": {"highway": "trunk", "bridge": "yes", "name": "Pont Émile Badiane"},
            "autre": {"shop": "bakery", "name": "Boulangerie"},
        }
        for attendu, tags in cas.items():
            with self.subTest(attendu=attendu):
                self.assertEqual(c.categorie(tags)[0], attendu)

    def test_sans_categorie(self):
        self.assertIsNone(c.categorie({"shop": "bakery"}))
        self.assertIsNone(c.categorie({"highway": "residential", "name": "Rue 1"}))

    def test_habitations_exclues(self):
        self.assertIsNone(c.categorie({"building": "house", "name": "Maison d'une famille"}))
        self.assertEqual(c.categorie({"building": "yes", "name": "Préfecture"})[0], "autre")
        self.assertEqual(c.categorie({"building": "house", "tourism": "guest_house", "name": "Auberge"})[0], "hotel")

    def test_nettoyage_des_noms(self):
        self.assertEqual(c.nettoyer("Pont Émile Ba­diane "), "Pont Émile Badiane")
        self.assertEqual(c.nettoyer("Rue  du​ Commerce"), "Rue du Commerce")


class TestAnalyse(unittest.TestCase):
    def setUp(self):
        self.zone = c.choisir_zone([COMMUNE])
        lieux, reperes, voies = jeu_de_donnees()
        self.d = c.analyser({}, lieux, reperes, voies, self.zone)

    def test_quartiers(self):
        noms = [q["nom"] for q in self.d["quartiers"]]
        self.assertEqual(noms, ["Boucotte", "Kandé", "Tilène"])
        self.assertEqual(self.d["comptages"]["quartiers_suburb_quarter_neighbourhood"], 2)

    def test_quartier_des_reperes(self):
        par_nom = {r["nom"]: r for r in self.d["reperes"]}
        self.assertEqual((par_nom["Marché Saint-Maur"]["quartier"], par_nom["Marché Saint-Maur"]["quartier_methode"]),
                         ("Boucotte", "polygone"))
        self.assertEqual((par_nom["Hôpital régional"]["quartier"], par_nom["Hôpital régional"]["quartier_methode"]),
                         ("Tilène", "plus_proche"))
        self.assertEqual(par_nom["École isolée"]["quartier"], "")
        self.assertIn("Place de l'Indépendance", par_nom)
        self.assertEqual(par_nom["Rond-point Jean-Paul II"]["categorie"], "rond_point")

    def test_comptages(self):
        k = self.d["comptages"]
        self.assertEqual(k["reperes_par_categorie"]["marche"], {"total": 1, "avec_nom": 1})
        self.assertEqual(k["reperes_par_categorie"]["pharmacie"], {"total": 1, "avec_nom": 0})
        self.assertEqual(k["voies_par_type"]["primary"]["troncons_avec_nom"], 3)
        self.assertEqual(k["voies_par_type"]["residential"]["troncons_sans_nom"], 1)
        self.assertEqual(k["noms_de_voies_distincts"], 2)
        self.assertEqual(k["batiments"], 4321)
        self.assertEqual(k["adresses"]["objets_avec_rue"], 1)
        self.assertEqual(self.d["source"]["date_donnees_osm"], "2026-10-23")

    def test_comparaison_reference(self):
        res = {r["quartier_reference"]: r for r in self.d["comparaison_quartiers_reference"]["resultats"]}
        self.assertEqual(res["Boucotte"]["statut"], "trouve")
        self.assertEqual(res["Tilène"]["statut"], "trouve")
        self.assertEqual(res["Kandé"]["statut"], "trouve")
        self.assertEqual(res["Peyrissac"]["statut"], "absent")

    def test_variantes_hors_limite_et_hors_reference(self):
        lieux, reperes, voies = jeu_de_donnees()
        lieux["elements"].append(
            {"type": "node", "id": 14, "lat": 12.545, "lon": -16.274, "tags": {"place": "neighbourhood", "name": "Kénia"}})
        lieux["elements"].append(
            {"type": "node", "id": 15, "lat": 12.566, "lon": -16.283, "tags": {"place": "neighbourhood", "name": "Diassi"}})
        hors = {"elements": [
            {"type": "node", "id": 16, "lat": 12.60, "lon": -16.32, "tags": {"place": "village", "name": "Diabir"}}]}
        d = c.analyser({}, lieux, reperes, voies, self.zone, hors)
        comp = d["comparaison_quartiers_reference"]
        res = {r["quartier_reference"]: r for r in comp["resultats"]}
        self.assertEqual(res["Kenya"]["statut"], "trouve")
        self.assertEqual(res["Diabir"]["statut"], "trouve_hors_limite")
        self.assertEqual(comp["lieux_osm_hors_reference"], ["Diassi (neighbourhood, node/15)"])
        self.assertEqual([q["nom"] for q in d["lieux_hors_limite_dans_emprise_attendue"]], ["Diabir"])

    def test_lieu_dit_jamais_retenu_comme_quartier(self):
        lieux, reperes, voies = jeu_de_donnees()
        geom = carre(12.5495, -16.2845, 0.001)
        # Bâtiment universitaire saisi à tort en place=locality, au plus près de deux repères.
        lieux["elements"].append({"type": "way", "id": 17, "tags": {"place": "locality", "name": "Cafétaria"},
                                  "geometry": geom, "bounds": bornes(geom)})
        lieux["elements"].append({"type": "node", "id": 18, "lat": 12.5505, "lon": -16.2975,
                                  "tags": {"place": "isolated_dwelling", "name": "Ferme"}})
        reperes["elements"].append({"type": "node", "id": 25, "lat": 12.5500, "lon": -16.2840,
                                    "tags": {"amenity": "university", "name": "Université"}})
        reperes["elements"].append({"type": "node", "id": 26, "lat": 12.5470, "lon": -16.2870,
                                    "tags": {"amenity": "library", "name": "Bibliothèque"}})
        d = c.analyser({}, lieux, reperes, voies, self.zone)
        self.assertIn("Cafétaria", [q["nom"] for q in d["quartiers"]])
        quartiers_reperes = {r["quartier"] for r in d["reperes"]}
        self.assertNotIn("Cafétaria", quartiers_reperes)
        self.assertNotIn("Ferme", quartiers_reperes)
        par_nom = {r["nom"]: r for r in d["reperes"]}
        self.assertEqual((par_nom["Université"]["quartier"], par_nom["Université"]["quartier_methode"]), ("", ""))

    def test_village_retenu_comme_quartier(self):
        loc = c.Localisateur(
            [{"id_osm": "node/1", "nom": "Kandé", "type": "village", "source": "place", "lat": 12.58, "lon": -16.30}],
            [{"type": "node", "id": 1, "lat": 12.58, "lon": -16.30, "tags": {"place": "village"}}],
        )
        self.assertEqual(loc.quartier(12.581, -16.301), ("Kandé", "plus_proche"))

    def test_requete_hors_limite(self):
        self.assertIn("(.r; - .z;);", c.requete_hors_limite(self.zone))
        self.assertIsNone(c.requete_hors_limite(c.choisir_zone([])))

    def test_sorties_stables(self):
        lieux, reperes, voies = jeu_de_donnees()
        reperes["elements"].reverse()
        voies["elements"].reverse()
        d2 = c.analyser({}, lieux, reperes, voies, self.zone)
        with tempfile.TemporaryDirectory() as tmp:
            a, b = Path(tmp, "a.json"), Path(tmp, "b.json")
            c.ecrire_json(self.d, a)
            c.ecrire_json(d2, b)
            self.assertEqual(a.read_text(encoding="utf-8"), b.read_text(encoding="utf-8"))
            csv_path = Path(tmp, "r.csv")
            c.ecrire_csv(self.d["reperes"], csv_path)
            lignes = csv_path.read_text(encoding="utf-8").splitlines()
            self.assertEqual(lignes[0], "nom,categorie,categorie_osm,quartier,quartier_methode,lat,lon,id_osm")
            self.assertEqual(len(lignes), 1 + len(self.d["reperes"]))
            json.loads(a.read_text(encoding="utf-8"))

    def test_resume(self):
        texte = c.resume_markdown(self.d)
        self.assertIn("© les contributeurs d'OpenStreetMap", texte)
        self.assertIn("| Marchés | 1 | 1 |", texte)


if __name__ == "__main__":
    unittest.main()
