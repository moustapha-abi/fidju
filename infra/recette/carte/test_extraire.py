"""Essais de extraire.py, sans réseau : source PMTiles et paquet de glyphes factices.

  python3 -m unittest discover -s infra/recette/carte -p 'test_*.py' -v

Bibliothèque `pmtiles` requise (requirements.txt).
"""

from __future__ import annotations

import base64
import gzip
import hashlib
import http.server
import io
import json
import os
import sys
import tarfile
import tempfile
import threading
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import extraire  # noqa: E402
from pmtiles.reader import Reader  # noqa: E402
from pmtiles.tile import Compression, TileType, zxy_to_tileid  # noqa: E402
from pmtiles.writer import Writer  # noqa: E402

# Emprise de la source factice : plus large que celle du département, pour vérifier le découpage.
EMPRISE_SOURCE = (-16.70, 12.20, -15.70, 12.95)

# Rectangle englobant de la relation OSM 5568936 (département de Ziguinchor), relevé par le
# rapport de couverture OSM.
DONNEES_OSM = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "..", "docs", "cartographie",
                           "donnees", "osm-ziguinchor.json")


def contenu_tuile(z: int, x: int, y: int) -> bytes:
    # Mer factice : tuiles identiques au zoom 15 au nord de 12,90 (dédoublonnage) ; ailleurs,
    # contenu propre à la tuile, assez gros pour dépasser la taille minimale.
    if z == 15 and y < extraire.tuile_y(12.90, 15):
        return gzip.compress(b"mer", mtime=0)
    graine = f"{z}/{x}/{y}".encode()
    return gzip.compress(b"".join(hashlib.sha256(graine + bytes([i])).digest() for i in range(8)), mtime=0)


def ecrire_source(chemin: str) -> int:
    ids = []
    ouest, sud, est, nord = EMPRISE_SOURCE
    for z in range(0, 16):
        for x in range(extraire.tuile_x(ouest, z), extraire.tuile_x(est, z) + 1):
            for y in range(extraire.tuile_y(nord, z), extraire.tuile_y(sud, z) + 1):
                ids.append((zxy_to_tileid(z, x, y), z, x, y))
    ids.sort()
    with open(chemin, "wb") as f:
        w = Writer(f)
        for tile_id, z, x, y in ids:
            w.write_tile(tile_id, contenu_tuile(z, x, y))
        w.finalize(
            {"tile_type": TileType.MVT, "tile_compression": Compression.GZIP},
            {"version": "4.0.0", "attribution": "factice", "planetiler:osm:osmosisreplicationtime": "2026-10-30"},
        )
    return len(ids)


def paquet_glyphes() -> tuple[bytes, str]:
    tampon = io.BytesIO()
    with tarfile.open(fileobj=tampon, mode="w:gz") as archive:
        fichiers = {f"package/fixtures/glyphs/{d}-{d + 255}.pbf.gz": gzip.compress(b"glyphes %d" % d) for d in
                    range(0, 256 * 12, 256)}
        fichiers["package/lib/noto.js"] = b"// ignore"
        for nom, contenu in fichiers.items():
            info = tarfile.TarInfo(nom)
            info.size = len(contenu)
            archive.addfile(info, io.BytesIO(contenu))
    donnees = tampon.getvalue()
    return donnees, "sha512-" + base64.b64encode(hashlib.sha512(donnees).digest()).decode()


class ExtractionTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.dossier = tempfile.mkdtemp()
        cls.source = os.path.join(cls.dossier, "source.pmtiles")
        ecrire_source(cls.source)
        cls.paquet = os.path.join(cls.dossier, "glyphes.tgz")
        donnees, cls.integrite = paquet_glyphes()
        with open(cls.paquet, "wb") as f:
            f.write(donnees)

    def lancer(self, *options: str) -> tuple[int, str]:
        sortie = tempfile.mkdtemp(dir=self.dossier)
        code = extraire.main(["--sortie", sortie, "--source", self.source, "--glyphes", self.paquet, *options])
        return code, os.path.join(sortie, "carte")

    def test_extraction_complete(self):
        code, sortie = self.lancer("--glyphes-integrite", self.integrite)
        self.assertEqual(code, 0)
        with open(os.path.join(sortie, "ziguinchor.pmtiles"), "rb") as f:
            donnees = f.read()
        lecteur = Reader(lambda o, n: donnees[o : o + n])
        entete = lecteur.header()
        self.assertEqual((entete["min_zoom"], entete["max_zoom"]), (0, 15))
        self.assertEqual(
            (entete["min_lon_e7"], entete["min_lat_e7"], entete["max_lon_e7"], entete["max_lat_e7"]),
            (-165600000, 123400000, -158700000, 126700000),
        )
        # Ouverture sur le centre-ville, et non sur le centre de l'emprise.
        self.assertEqual((entete["center_lon_e7"], entete["center_lat_e7"], entete["center_zoom"]),
                         (-162700000, 125700000, 13))
        self.assertEqual(entete["tile_compression"], Compression.GZIP)
        attendues = extraire.tuiles_emprise(extraire.EMPRISE, 15)
        self.assertEqual(entete["addressed_tiles_count"], len(attendues))
        # Tuiles de l'emprise gardées à l'identique (centre-ville, confins est et ouest du
        # département), tuiles hors emprise absentes.
        for lon, lat in ((-16.27, 12.57), (-15.88, 12.40), (-16.55, 12.65)):
            z, x, y = 15, extraire.tuile_x(lon, 15), extraire.tuile_y(lat, 15)
            self.assertEqual(lecteur.get(z, x, y), contenu_tuile(z, x, y), (lon, lat))
        for lon, lat in ((-16.60, 12.57), (-15.80, 12.57), (-16.27, 12.30), (-16.27, 12.72)):
            self.assertIsNone(lecteur.get(15, extraire.tuile_x(lon, 15), extraire.tuile_y(lat, 15)), (lon, lat))
        self.assertEqual(lecteur.metadata()["attribution"], "factice")
        # Glyphes décompressés, plage vide, provenance et licences.
        with open(os.path.join(sortie, "polices", "noto", "0-255.pbf"), "rb") as f:
            self.assertEqual(f.read(), b"glyphes 0")
        self.assertEqual(os.path.getsize(os.path.join(sortie, "polices", "vide.pbf")), 0)
        with open(os.path.join(sortie, "source.json"), encoding="utf-8") as f:
            provenance = json.load(f)
        self.assertEqual(provenance["sha256"], hashlib.sha256(donnees).hexdigest())
        self.assertEqual(provenance["emprise"], {"ouest": -16.56, "sud": 12.34, "est": -15.87, "nord": 12.67})
        self.assertEqual(provenance["tuiles"], len(attendues))
        self.assertEqual(provenance["tuiles_demandees"], len(attendues))
        self.assertEqual(provenance["taille"], len(donnees))
        self.assertEqual(provenance["glyphes"]["plages"], 12)
        self.assertEqual(provenance["date_donnees_osm"], "2026-10-30")
        with open(os.path.join(sortie, "LICENCES.txt"), encoding="utf-8") as f:
            licences = f.read()
        for attendu in ("extrait d'OpenStreetMap", "Open Database License (ODbL) 1.0",
                        "© les contributeurs d'OpenStreetMap", f"Source : build Protomaps Basemaps {self.source}",
                        "GoNotoKurrent", "go-noto-universal", "Modified Version", "/carte/OFL.txt",
                        "smp-noto-glyphs", "Copyright (c) 2024 Awana Digital",
                        "The above copyright notice and this permission notice shall be included"):
            self.assertIn(attendu, licences)
        # Texte intégral de l'OFL 1.1 joint, copie exacte du fichier versionné.
        with open(os.path.join(sortie, "OFL.txt"), "rb") as f, open(extraire.OFL, "rb") as g:
            ofl = f.read()
            self.assertEqual(ofl, g.read())
        self.assertTrue(ofl.startswith(b"Copyright The Noto Project Authors (https://github.com/notofonts)\n"))
        self.assertIn(b"5) The Font Software, modified or unmodified", ofl)

    def test_controle_refuse_sans_tuile_du_centre_ville(self):
        code, sortie = self.lancer("--glyphes-integrite", self.integrite)
        self.assertEqual(code, 0)
        chemin = os.path.join(sortie, "ziguinchor.pmtiles")
        tuiles = len(extraire.tuiles_emprise(extraire.EMPRISE, 15))
        self.assertEqual(extraire.controler_pmtiles(chemin, tuiles)["taille"], os.path.getsize(chemin))
        original = extraire.CENTRE_VILLE
        extraire.CENTRE_VILLE = (-16.60, 12.57)  # hors emprise : tuile absente du fichier produit
        try:
            with self.assertRaisesRegex(extraire.Echec, "centre-ville absente"):
                extraire.controler_pmtiles(chemin, tuiles)
        finally:
            extraire.CENTRE_VILLE = original

    def test_controle_refuse_taille_hors_bornes(self):
        code, sortie = self.lancer("--glyphes-integrite", self.integrite)
        self.assertEqual(code, 0)
        chemin = os.path.join(sortie, "ziguinchor.pmtiles")
        tuiles = len(extraire.tuiles_emprise(extraire.EMPRISE, 15))
        original = extraire.TAILLE_MAX
        extraire.TAILLE_MAX = os.path.getsize(chemin) - 1
        try:
            with self.assertRaisesRegex(extraire.Echec, "taille inattendue"):
                extraire.controler_pmtiles(chemin, tuiles)
        finally:
            extraire.TAILLE_MAX = original

    def test_licence_ofl_incomplete_refusee(self):
        incomplet = os.path.join(self.dossier, "OFL-incomplet.txt")
        with open(incomplet, "w", encoding="utf-8") as f:
            f.write("Copyright The Noto Project Authors\nSIL OPEN FONT LICENSE Version 1.1\n")
        original = extraire.OFL
        extraire.OFL = incomplet
        try:
            code, _ = self.lancer("--glyphes-integrite", self.integrite)
        finally:
            extraire.OFL = original
        self.assertEqual(code, 1)

    def test_extraction_reproductible(self):
        _, a = self.lancer("--glyphes-integrite", self.integrite)
        _, b = self.lancer("--glyphes-integrite", self.integrite)
        for nom in ("ziguinchor.pmtiles", "polices/noto/0-255.pbf"):
            with open(os.path.join(a, nom), "rb") as fa, open(os.path.join(b, nom), "rb") as fb:
                self.assertEqual(fa.read(), fb.read(), nom)

    def test_glyphes_refuses_si_empreinte_differente(self):
        code, _ = self.lancer("--glyphes-integrite", "sha512-" + base64.b64encode(b"x" * 64).decode())
        self.assertEqual(code, 1)

    def test_glyphes_refuses_si_plage_inattendue(self):
        tampon = io.BytesIO()
        with tarfile.open(fileobj=tampon, mode="w:gz") as archive:
            contenu = gzip.compress(b"x")
            info = tarfile.TarInfo("package/fixtures/glyphs/10-265.pbf.gz")
            info.size = len(contenu)
            archive.addfile(info, io.BytesIO(contenu))
        with self.assertRaises(extraire.Echec):
            extraire.extraire_glyphes(tampon.getvalue(), tempfile.mkdtemp(dir=self.dossier))

    def test_source_inconnue(self):
        code = extraire.main(["--sortie", tempfile.mkdtemp(dir=self.dossier), "--source", "http://exemple.invalid/x"])
        self.assertEqual(code, 1)

    def serveur_plages(self):
        """Serveur HTTP local qui répond aux requêtes par plages ; comportement réglable par classe."""
        with open(self.source, "rb") as f:
            donnees = f.read()

        class Plages(http.server.BaseHTTPRequestHandler):
            etag: str | None = '"a"'
            decalage = 0  # décalage de la plage servie (et annoncée) par rapport à la plage demandée
            raccourci = 0  # octets retirés de la fin de la plage annoncée dans Content-Range

            requetes = 0

            def do_GET(self):  # noqa: N802
                Plages.requetes += 1
                debut, fin = (int(v) for v in self.headers["Range"].removeprefix("bytes=").split("-"))
                debut, fin = debut + Plages.decalage, fin + Plages.decalage
                self.send_response(206)
                if Plages.etag is not None:
                    self.send_header("ETag", Plages.etag)
                self.send_header("Content-Range", f"bytes {debut}-{fin - Plages.raccourci}/{len(donnees)}")
                self.send_header("Content-Length", str(fin - debut + 1))
                self.end_headers()
                self.wfile.write(donnees[debut : fin + 1])

            def log_message(self, *args):
                pass

        serveur = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Plages)
        threading.Thread(target=serveur.serve_forever, daemon=True).start()
        self.addCleanup(serveur.server_close)
        self.addCleanup(serveur.shutdown)
        return Plages, f"http://127.0.0.1:{serveur.server_port}/build.pmtiles"

    def test_lecture_http_par_plages(self):
        plages, url = self.serveur_plages()
        lire = extraire.source_http(url)
        sortie = tempfile.mkdtemp(dir=self.dossier)
        resultat = extraire.extraire_tuiles(lire, sortie)
        self.assertEqual(resultat["tuiles"], len(extraire.tuiles_emprise(extraire.EMPRISE, 15)))
        # Lectures groupées : quelques requêtes pour les 2 816 tuiles, pas une par tuile.
        self.assertLess(plages.requetes, 20)
        # Même fichier que l'extraction depuis le fichier local.
        code, local = self.lancer("--glyphes-integrite", self.integrite)
        self.assertEqual(code, 0)
        with open(resultat["chemin"], "rb") as fa, open(os.path.join(local, "ziguinchor.pmtiles"), "rb") as fb:
            self.assertEqual(fa.read(), fb.read())
        # Source modifiée pendant la lecture : refus.
        plages.etag = '"b"'
        with self.assertRaisesRegex(extraire.Echec, "ETag différent"):
            lire(0, 127)

    def test_lecture_http_refusee_sans_etag(self):
        plages, url = self.serveur_plages()
        plages.etag = None
        with self.assertRaisesRegex(extraire.Echec, "sans ETag"):
            extraire.source_http(url)(0, 127)

    def test_lecture_http_refusee_si_plage_decalee(self):
        # Le serveur renvoie une plage de même longueur mais qui ne commence pas à l'offset demandé.
        plages, url = self.serveur_plages()
        plages.decalage = 16
        with self.assertRaisesRegex(extraire.Echec, "différente de la plage demandée"):
            extraire.source_http(url)(0, 127)

    def test_lecture_http_refusee_si_plage_incomplete(self):
        # Content-Range au bon offset mais qui ne couvre pas toute la longueur demandée.
        plages, url = self.serveur_plages()
        plages.raccourci = 1
        with self.assertRaisesRegex(extraire.Echec, "différente de la plage demandée"):
            extraire.source_http(url)(0, 127)


class EmpriseTest(unittest.TestCase):
    def test_emprise_du_departement_avec_marge(self):
        # Département de l'issue #164 (relation OSM 5568936) élargi de 0,02° de chaque côté.
        self.assertEqual(extraire.DEPARTEMENT, (-16.54, 12.36, -15.89, 12.65))
        self.assertEqual(extraire.MARGE, 0.02)
        ouest, sud, est, nord = extraire.DEPARTEMENT
        m = extraire.MARGE
        attendue = tuple(round(v, 2) for v in (ouest - m, sud - m, est + m, nord + m))
        self.assertEqual(extraire.EMPRISE, attendue)
        self.assertEqual(extraire.EMPRISE, (-16.56, 12.34, -15.87, 12.67))

    def test_emprise_couvre_la_relation_osm(self):
        # Rectangle exact de la relation 5568936 : contenu dans l'emprise avec au moins 0,019° de
        # marge (l'arrondi au centième de l'issue rogne 0,001° à l'est : −15,88908 → −15,89).
        with open(DONNEES_OSM, encoding="utf-8") as f:
            texte = f.read()
        relations = [r for r in _limites(json.loads(texte)) if r.get("id_osm") == "relation/5568936"]
        self.assertEqual(len(relations), 1)
        r = relations[0]["rectangle"]
        ouest, sud, est, nord = extraire.EMPRISE
        for marge in (r["ouest"] - ouest, r["sud"] - sud, est - r["est"], nord - r["nord"]):
            self.assertGreaterEqual(marge, 0.019)
            self.assertLessEqual(marge, 0.025)

    def test_centre_ville_dans_l_emprise_et_la_couverture_osm(self):
        lon, lat = extraire.CENTRE_VILLE
        self.assertEqual((lon, lat), (-16.27, 12.57))
        # Couverture OSM de la ville : 12,52 à 12,62 N, −16,33 à −16,21 E.
        self.assertTrue(-16.33 < lon < -16.21 and 12.52 < lat < 12.62)
        ouest, sud, est, nord = extraire.EMPRISE
        self.assertTrue(ouest < lon < est and sud < lat < nord)

    def test_nombre_de_tuiles(self):
        # Zooms 0 à 15 : 2 816 tuiles (2 048 au zoom 15, 64 × 32), sous le plafond TUILES_MAX.
        ids = extraire.tuiles_emprise(extraire.EMPRISE, 15)
        self.assertEqual(len(ids), 2816)
        self.assertLessEqual(len(ids), extraire.TUILES_MAX)
        par_zoom = [len(extraire.tuiles_emprise(extraire.EMPRISE, z)) - len(extraire.tuiles_emprise(extraire.EMPRISE, z - 1))
                    if z else 1 for z in range(16)]
        self.assertEqual(par_zoom, [1, 1, 1, 1, 1, 1, 1, 1, 2, 4, 6, 15, 45, 144, 544, 2048])

    def test_lectures_groupees(self):
        loin = 24 + extraire.ECART_MAX + 1
        plages = [(0, 10), (10, 5), (10, 5), (20, 4), (loin, 3)]
        self.assertEqual(
            extraire.lectures_groupees(plages),
            [(0, 24, [(0, 10), (10, 5), (20, 4)]), (loin, loin + 3, [(loin, 3)])],
        )
        # Écart égal à ECART_MAX : même lecture.
        self.assertEqual(len(extraire.lectures_groupees([(0, 4), (4 + extraire.ECART_MAX, 4)])), 1)
        # Lecture plafonnée à LECTURE_MAX ; une tuile plus grosse forme une lecture à elle seule.
        lmax = extraire.LECTURE_MAX
        grosse = lmax + 1
        groupes = extraire.lectures_groupees([(0, 100), (100, lmax - 100), (lmax, 1), (lmax + 100, grosse)])
        self.assertEqual([(d, f) for d, f, _ in groupes],
                         [(0, lmax), (lmax, lmax + 1), (lmax + 100, lmax + 100 + grosse)])


def _limites(donnees):
    """Parcourt le JSON du rapport de couverture et rend tous les objets qui portent un `id_osm`."""
    if isinstance(donnees, dict):
        if "id_osm" in donnees and "rectangle" in donnees:
            yield donnees
        for valeur in donnees.values():
            yield from _limites(valeur)
    elif isinstance(donnees, list):
        for valeur in donnees:
            yield from _limites(valeur)


if __name__ == "__main__":
    unittest.main()
