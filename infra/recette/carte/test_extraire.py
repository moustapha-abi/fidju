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

# Emprise de la source factice : plus large que celle de Ziguinchor, pour vérifier le découpage.
EMPRISE_SOURCE = (-16.70, 12.20, -15.90, 12.95)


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
        self.assertEqual(entete["min_lon_e7"], -163500000)
        self.assertEqual(entete["max_lat_e7"], 126400000)
        self.assertEqual(entete["tile_compression"], Compression.GZIP)
        attendues = extraire.tuiles_emprise(extraire.EMPRISE, 15)
        self.assertEqual(entete["addressed_tiles_count"], len(attendues))
        # Tuiles de l'emprise gardées à l'identique, tuiles hors emprise absentes.
        z, x, y = 15, extraire.tuile_x(-16.27, 15), extraire.tuile_y(12.57, 15)
        self.assertEqual(lecteur.get(z, x, y), contenu_tuile(z, x, y))
        self.assertIsNone(lecteur.get(15, extraire.tuile_x(-16.60, 15), extraire.tuile_y(12.57, 15)))
        self.assertEqual(lecteur.metadata()["attribution"], "factice")
        # Glyphes décompressés, plage vide, provenance et licences.
        with open(os.path.join(sortie, "polices", "noto", "0-255.pbf"), "rb") as f:
            self.assertEqual(f.read(), b"glyphes 0")
        self.assertEqual(os.path.getsize(os.path.join(sortie, "polices", "vide.pbf")), 0)
        with open(os.path.join(sortie, "source.json"), encoding="utf-8") as f:
            provenance = json.load(f)
        self.assertEqual(provenance["sha256"], hashlib.sha256(donnees).hexdigest())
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

            def do_GET(self):  # noqa: N802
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


if __name__ == "__main__":
    unittest.main()
