#!/usr/bin/env python3
"""Contrôle du site public avant publication sur GitHub Pages (story L0-08, issue #81).

Usage :
    python3 infra/site/verifier_site.py site                 # contrôles bloquants
    python3 infra/site/verifier_site.py site --publication   # + version définitive exigée

Contrôles bloquants (code de sortie 1) :
  - fichiers attendus présents ; CNAME égal à « fidju.sn » ;
  - chaque page HTML porte une seule politique de sécurité du contenu (CSP), égale mot pour mot à
    CSP_ATTENDUE (revue conformité, R12) ; aucune redirection « meta http-equiv=refresh » ;
  - aucune ressource chargée depuis un autre site : pas de script, d'iframe, d'objet ni de
    formulaire ; aucun src, href de feuille de style, de police ou d'icône, srcset ou url() CSS
    vers une adresse absolue ; pas d'@import (critère de L0-08 : ni traceur, ni cookie, ni police
    ou script chargé depuis un tiers) ;
  - chaque lien interne « #ancre » vise un identifiant présent dans la page ;
  - chaque lien relatif vers une page ou un fichier du site vise un fichier existant ;
  - une page qui porte une marque de version de travail porte <meta name="robots" content="noindex">,
    et une page sans marque ne la porte pas, sauf 404.html (revue conformité, R13).

Marques de version de travail :
  - classes « avertissement-brouillon » (bandeau), « a-trancher » (passages à trancher par le
    product owner titulaire), « a-completer » (emplacements à compléter) ;
  - tout crochet « [ » ou « ] » dans le texte visible des pages, y compris écrit en entité
    (&#91;), et dans les attributs lus par l'utilisateur (alt, title, aria-label, placeholder,
    meta description) : un passage non tranché reste détectable même sans sa balise <mark>
    (revue conformité, R11) ; les commentaires HTML ne comptent pas ;
  - commentaires HTML internes à l'équipe, marqués BROUILLON ou TEXTE-POLITIQUE (R15).

Avec --publication, code de sortie 3 s'il reste une marque de version de travail. La revue
conformité (R9) interdit de publier ces passages. Le workflow .github/workflows/site.yml ne publie
alors pas automatiquement.

Tests : python3 -I -m unittest discover -s infra/site -p 'test_*.py'

Aucune dépendance hors de la bibliothèque standard de Python.
"""

from __future__ import annotations

import re
import sys
from html.parser import HTMLParser
from pathlib import Path

FICHIERS_ATTENDUS = [
    "index.html",
    "confidentialite.html",
    "404.html",
    "style.css",
    "favicon.svg",
    "CNAME",
    "fonts/outfit-latin-wght.woff2",
]
DOMAINE = "fidju.sn"
# Valeur exacte, identique sur chaque page (R12). Toute différence, même un ajout, est une anomalie.
CSP_ATTENDUE = (
    "default-src 'none'; style-src 'self'; font-src 'self'; img-src 'self'; "
    "base-uri 'none'; form-action 'none'"
)
# Pages qui peuvent porter noindex en version définitive.
NOINDEX_PERMANENT = {"404.html"}
ATTRIBUTS_LUS = {"alt", "title", "aria-label", "placeholder"}
COMMENTAIRE_INTERNE = re.compile(r"\b(BROUILLON|TEXTE-POLITIQUE)\b")
ELEMENTS_INTERDITS = {"script", "iframe", "object", "embed", "form", "frame", "applet"}
# Seul lien absolu admis : l'adresse canonique de la page sur fidju.sn (aucune requête).
LIENS_ABSOLUS_ADMIS = {("link", "canonical")}
MARQUES_TRAVAIL = {
    "avertissement-brouillon": "bandeau « Version de travail »",
    "a-trancher": "passage entre crochets à trancher",
    "a-completer": "emplacement de texte à compléter",
}
ABSOLU = re.compile(r"^\s*(?:[a-z][a-z0-9+.-]*:)?//", re.IGNORECASE)


class Analyse(HTMLParser):
    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self.ids: set[str] = set()
        self.ancres: list[str] = []
        self.ressources: list[tuple[str, str, str]] = []  # (élément, attribut, valeur)
        self.liens: list[str] = []
        self.interdits: list[str] = []
        self.csp: list[str] = []
        self.refresh = False
        self.noindex = False
        self.classes: dict[str, int] = {}
        self.crochets: list[int] = []  # lignes où un crochet reste dans le texte visible
        self.commentaires_internes: list[int] = []
        self._ignore = 0  # profondeur dans <style>, <script>, <template> : texte non affiché

    def _crochet(self, texte: str, ligne: int) -> None:
        for i, c in enumerate(texte):
            if c in "[]":
                n = ligne + texte.count("\n", 0, i)
                if not self.crochets or self.crochets[-1] != n:
                    self.crochets.append(n)

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        a = {k: (v or "") for k, v in attrs}
        if "id" in a:
            self.ids.add(a["id"])
        for c in a.get("class", "").split():
            self.classes[c] = self.classes.get(c, 0) + 1
        if tag in ELEMENTS_INTERDITS:
            self.interdits.append(tag)
        if tag in ("style", "script", "template"):
            self._ignore += 1
        ligne = self.getpos()[0]
        for attr in ATTRIBUTS_LUS & a.keys():
            self._crochet(a[attr], ligne)
        if tag == "meta":
            equiv = a.get("http-equiv", "").lower()
            nom = a.get("name", "").lower()
            if equiv == "content-security-policy":
                self.csp.append(a.get("content", ""))
            if equiv == "refresh":
                self.refresh = True
            if nom == "robots" and "noindex" in a.get("content", "").lower():
                self.noindex = True
            if nom == "description":
                self._crochet(a.get("content", ""), ligne)
        rel = a.get("rel", "").lower()
        for attr in ("src", "srcset", "poster", "data", "background"):
            if attr in a:
                self.ressources.append((tag, attr, a[attr]))
        if "href" in a:
            href = a["href"]
            if tag == "link" and (tag, rel) not in LIENS_ABSOLUS_ADMIS:
                self.ressources.append((tag, f"href (rel={rel})", href))
            elif tag == "a":
                if href.startswith("#"):
                    self.ancres.append(href[1:])
                else:
                    self.liens.append(href)

    def handle_endtag(self, tag: str) -> None:
        if tag in ("style", "script", "template") and self._ignore:
            self._ignore -= 1

    def handle_data(self, data: str) -> None:
        if not self._ignore:
            self._crochet(data, self.getpos()[0])

    def handle_comment(self, data: str) -> None:
        if COMMENTAIRE_INTERNE.search(data):
            self.commentaires_internes.append(self.getpos()[0])


def verifier(racine: Path, publication: bool) -> int:
    erreurs: list[str] = []
    travail: list[str] = []

    for f in FICHIERS_ATTENDUS:
        if not (racine / f).is_file():
            erreurs.append(f"fichier manquant : {f}")
    cname = racine / "CNAME"
    if cname.is_file() and cname.read_text(encoding="utf-8").strip() != DOMAINE:
        erreurs.append(f"CNAME doit contenir exactement « {DOMAINE} »")

    for css in sorted(racine.rglob("*.css")):
        texte = css.read_text(encoding="utf-8")
        rel = css.relative_to(racine)
        if re.search(r"@import\b", texte):
            erreurs.append(f"{rel} : @import interdit")
        for m in re.finditer(r"url\(\s*['\"]?([^'\")]+)", texte):
            if ABSOLU.match(m.group(1)):
                erreurs.append(f"{rel} : ressource externe {m.group(1)}")

    for page in sorted(racine.rglob("*.html")):
        rel = page.relative_to(racine)
        texte = page.read_text(encoding="utf-8")
        a = Analyse()
        a.feed(texte)

        if len(a.csp) != 1:
            erreurs.append(f"{rel} : {len(a.csp)} politique(s) de sécurité du contenu, une seule attendue")
        elif " ".join(a.csp[0].split()) != CSP_ATTENDUE:
            erreurs.append(
                f"{rel} : politique de sécurité du contenu différente de la valeur du site "
                f"(attendue : « {CSP_ATTENDUE} », trouvée : « {a.csp[0]} »)"
            )
        if a.refresh:
            erreurs.append(f"{rel} : redirection <meta http-equiv=\"refresh\"> interdite")
        for tag in sorted(set(a.interdits)):
            erreurs.append(f"{rel} : élément <{tag}> interdit")
        for tag, attr, valeur in a.ressources:
            if ABSOLU.match(valeur) or valeur.lower().startswith(("http:", "https:")):
                erreurs.append(f"{rel} : ressource externe <{tag} {attr}=\"{valeur}\">")
        for ancre in a.ancres:
            if ancre not in a.ids:
                erreurs.append(f"{rel} : lien vers #{ancre} sans identifiant correspondant")
        for lien in a.liens:
            if ABSOLU.match(lien) or re.match(r"^[a-z][a-z0-9+.-]*:", lien, re.IGNORECASE):
                continue  # mailto:, liens sortants éventuels : pas une ressource chargée
            cible = lien.split("#", 1)[0].split("?", 1)[0]
            if not cible:
                continue
            if cible.startswith("/"):
                chemin = racine / cible.lstrip("/")
            else:
                chemin = page.parent / cible
            candidats = [chemin, chemin / "index.html", chemin.with_name(chemin.name + ".html")]
            if not any(c.is_file() for c in candidats):
                erreurs.append(f"{rel} : lien vers « {lien} » sans fichier correspondant")

        marques: list[str] = []
        for classe, libelle in MARQUES_TRAVAIL.items():
            n = a.classes.get(classe, 0)
            if n:
                marques.append(f"{rel} : {n} × {libelle} (classe « {classe} »)")
        if a.crochets:
            lignes = ", ".join(str(n) for n in a.crochets)
            marques.append(
                f"{rel} : crochet dans le texte visible, {len(a.crochets)} ligne(s) : {lignes}"
            )
        if a.commentaires_internes:
            lignes = ", ".join(str(n) for n in a.commentaires_internes)
            marques.append(f"{rel} : commentaire interne BROUILLON ou TEXTE-POLITIQUE, ligne(s) {lignes}")
        travail.extend(marques)

        if marques and not a.noindex:
            erreurs.append(
                f"{rel} : version de travail sans <meta name=\"robots\" content=\"noindex\">"
            )
        if not marques and a.noindex and rel.as_posix() not in NOINDEX_PERMANENT:
            erreurs.append(
                f"{rel} : version définitive avec <meta name=\"robots\" content=\"noindex\"> à retirer"
            )

    for e in erreurs:
        print(f"::error::{e}")
    if erreurs:
        print(f"Échec : {len(erreurs)} anomalie(s).")
        return 1
    print("Contrôles bloquants : aucune anomalie.")

    if travail:
        print("Marques de version de travail :")
        for t in travail:
            print(f"  - {t}")
        if publication:
            print("Version de travail : la publication automatique est refusée (revue conformité, R9).")
            return 3
    else:
        print("Aucune marque de version de travail : version publiable.")
    return 0


def main(argv: list[str]) -> int:
    args = [x for x in argv if not x.startswith("--")]
    options = {x for x in argv if x.startswith("--")}
    if len(args) != 1 or options - {"--publication"}:
        print("usage : verifier_site.py <dossier du site> [--publication]", file=sys.stderr)
        return 2
    racine = Path(args[0])
    if not racine.is_dir():
        print(f"dossier introuvable : {racine}", file=sys.stderr)
        return 2
    return verifier(racine, "--publication" in options)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
