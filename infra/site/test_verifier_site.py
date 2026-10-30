"""Tests de infra/site/verifier_site.py (story L0-08, revue conformité R11 à R15).

Lancement, à la racine du dépôt :
    python3 -I -m unittest discover -s infra/site -p 'test_*.py'

Chaque test copie le dossier site/ dans un dossier temporaire, le modifie, puis appelle le
contrôle. Aucune dépendance hors de la bibliothèque standard.
"""

from __future__ import annotations

import contextlib
import importlib.util
import io
import re
import shutil
import tempfile
import unittest
from pathlib import Path

ICI = Path(__file__).resolve().parent
SITE = ICI.parent.parent / "site"

_spec = importlib.util.spec_from_file_location("verifier_site", ICI / "verifier_site.py")
verifier_site = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(verifier_site)

BANDEAU = re.compile(r'\s*<p class="avertissement-brouillon">.*?</p>', re.DOTALL)
MARK_OUVRANTE = re.compile(r'<mark class="a-trancher">')
MARK_ENTIER = re.compile(r'<mark class="a-trancher">.*?</mark>', re.DOTALL)
COMMENTAIRE = re.compile(r"\s*<!--.*?-->", re.DOTALL)
NOINDEX = '  <meta name="robots" content="noindex">\n'


class VerifierSite(unittest.TestCase):
    def setUp(self) -> None:
        self._tmp = tempfile.TemporaryDirectory()
        self.racine = Path(self._tmp.name) / "site"
        shutil.copytree(SITE, self.racine)
        self.politique = self.racine / "confidentialite.html"

    def tearDown(self) -> None:
        self._tmp.cleanup()

    def lancer(self, publication: bool = True) -> tuple[int, str]:
        sortie = io.StringIO()
        with contextlib.redirect_stdout(sortie):
            code = verifier_site.verifier(self.racine, publication)
        return code, sortie.getvalue()

    def modifier(self, page: Path, *remplacements) -> None:
        texte = page.read_text(encoding="utf-8")
        for motif, valeur in remplacements:
            nouveau = motif.sub(valeur, texte) if hasattr(motif, "sub") else texte.replace(motif, valeur)
            self.assertNotEqual(nouveau, texte, f"remplacement sans effet : {motif}")
            texte = nouveau
        page.write_text(texte, encoding="utf-8")

    def version_definitive(self, garder_noindex: bool = False) -> None:
        """Bandeau, passages à trancher (texte compris), commentaires et noindex retirés.

        garder_noindex : pour les essais qui réintroduisent une marque de travail, afin que le
        code 3 (version de travail) ne soit pas masqué par l'anomalie « noindex absent ».
        """
        # Commentaires d'abord : l'un d'eux cite « <mark class="a-trancher"> ».
        remplacements = [(COMMENTAIRE, ""), (BANDEAU, ""), (MARK_ENTIER, "")]
        if not garder_noindex:
            remplacements.append((NOINDEX, ""))
        self.modifier(self.politique, *remplacements)
        if garder_noindex:
            self.modifier(
                self.politique,
                ('<meta name="referrer"', NOINDEX.strip() + '\n  <meta name="referrer"'),
            )

    # --- État du dépôt ---

    def test_site_du_depot_controles_bloquants_ok(self) -> None:
        code, sortie = self.lancer(publication=False)
        self.assertEqual(code, 0, sortie)

    def test_site_du_depot_version_de_travail_refusee(self) -> None:
        code, sortie = self.lancer()
        self.assertEqual(code, 3, sortie)

    # --- R11 : crochets dans le texte, sans bandeau ni <mark> ---

    def test_r11_crochets_sans_bandeau_ni_mark_refuses(self) -> None:
        # Essai de la revue : bandeau et balises <mark> retirés, texte entre crochets gardé.
        # Avant la correction, le script rendait 0 (« version publiable »).
        self.modifier(
            self.politique,
            (BANDEAU, ""),
            (MARK_OUVRANTE, ""),
        )
        code, sortie = self.lancer()
        self.assertEqual(code, 3, sortie)
        self.assertIn("crochet dans le texte visible", sortie)

    def test_r11_crochets_seuls_sans_commentaire_refuses(self) -> None:
        # Même essai, commentaires internes retirés aussi : seuls les crochets restent.
        self.modifier(
            self.politique,
            (BANDEAU, ""),
            (MARK_OUVRANTE, ""),
            (COMMENTAIRE, ""),
        )
        code, sortie = self.lancer()
        self.assertEqual(code, 3, sortie)
        self.assertIn("crochet dans le texte visible", sortie)
        self.assertNotIn("commentaire interne", sortie)

    def test_r11_un_seul_crochet_oublie_refuse_avec_sa_ligne(self) -> None:
        self.version_definitive(garder_noindex=True)
        self.modifier(self.politique, ("<h1>", "<h1>[à vérifier] "))
        ligne = next(
            i
            for i, l in enumerate(self.politique.read_text(encoding="utf-8").splitlines(), 1)
            if "[à vérifier]" in l
        )
        code, sortie = self.lancer()
        self.assertEqual(code, 3, sortie)
        self.assertIn(f"1 ligne(s) : {ligne}", sortie)

    def test_r11_crochet_en_entite_refuse(self) -> None:
        self.version_definitive(garder_noindex=True)
        self.modifier(self.politique, ("<h1>", "<h1>&#91;à vérifier&#93; "))
        code, sortie = self.lancer()
        self.assertEqual(code, 3, sortie)

    def test_r11_crochet_dans_un_attribut_lu_refuse(self) -> None:
        self.version_definitive(garder_noindex=True)
        self.modifier(self.politique, ('aria-label="FIDJU, accueil"', 'aria-label="FIDJU [accueil]"'))
        code, sortie = self.lancer()
        self.assertEqual(code, 3, sortie)

    def test_r11_crochet_dans_un_commentaire_ignore(self) -> None:
        self.version_definitive()
        self.modifier(self.politique, ("<main", "<!-- note [hors texte] -->\n  <main"))
        code, sortie = self.lancer()
        self.assertEqual(code, 0, sortie)

    def test_version_definitive_publiable(self) -> None:
        self.version_definitive()
        code, sortie = self.lancer()
        self.assertEqual(code, 0, sortie)
        self.assertIn("version publiable", sortie)

    # --- R12 : CSP exacte, pas de redirection meta ---

    def test_r12_csp_elargie_refusee(self) -> None:
        self.modifier(
            self.racine / "index.html",
            ("form-action 'none'\"", "form-action 'none'; script-src https://traceur.example\""),
        )
        code, sortie = self.lancer(publication=False)
        self.assertEqual(code, 1, sortie)
        self.assertIn("index.html : politique de sécurité du contenu différente", sortie)

    def test_r12_deuxieme_csp_refusee(self) -> None:
        self.modifier(
            self.racine / "index.html",
            ("<title>", '<meta http-equiv="Content-Security-Policy" content="img-src *">\n  <title>'),
        )
        code, sortie = self.lancer(publication=False)
        self.assertEqual(code, 1, sortie)

    def test_r12_meta_refresh_refuse(self) -> None:
        self.modifier(
            self.racine / "index.html",
            ("<title>", '<meta http-equiv="refresh" content="0; url=https://ailleurs.example">\n  <title>'),
        )
        code, sortie = self.lancer(publication=False)
        self.assertEqual(code, 1, sortie)
        self.assertIn("refresh", sortie)

    # --- R13 : noindex lié à la version de travail ---

    def test_r13_version_de_travail_sans_noindex_refusee(self) -> None:
        self.modifier(self.politique, (NOINDEX, ""))
        code, sortie = self.lancer(publication=False)
        self.assertEqual(code, 1, sortie)
        self.assertIn("noindex", sortie)

    def test_r13_version_definitive_avec_noindex_refusee(self) -> None:
        self.version_definitive()
        self.modifier(self.politique, ('<meta name="referrer"', NOINDEX.strip() + '\n  <meta name="referrer"'))
        code, sortie = self.lancer(publication=False)
        self.assertEqual(code, 1, sortie)
        self.assertIn("à retirer", sortie)

    # --- R15 : commentaires internes ---

    def test_r15_commentaire_interne_seul_refuse(self) -> None:
        self.version_definitive(garder_noindex=True)
        self.modifier(self.politique, ("<main", "<!-- TEXTE-POLITIQUE : à relire -->\n  <main"))
        code, sortie = self.lancer()
        self.assertEqual(code, 3, sortie)
        self.assertIn("commentaire interne", sortie)


if __name__ == "__main__":
    unittest.main()
