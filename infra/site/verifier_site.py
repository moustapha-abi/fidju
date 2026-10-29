#!/usr/bin/env python3
"""Contrôle du site public avant publication sur GitHub Pages (story L0-08, issue #81).

Usage :
    python3 infra/site/verifier_site.py site                 # contrôles bloquants
    python3 infra/site/verifier_site.py site --publication   # + version définitive exigée

Contrôles bloquants (code de sortie 1) :
  - fichiers attendus présents ; CNAME égal à « fidju.sn » ;
  - chaque page HTML porte la politique de sécurité du contenu (CSP) du site ;
  - aucune ressource chargée depuis un autre site : pas de script, d'iframe, d'objet ni de
    formulaire ; aucun src, href de feuille de style, de police ou d'icône, srcset ou url() CSS
    vers une adresse absolue ; pas d'@import (critère de L0-08 : ni traceur, ni cookie, ni police
    ou script chargé depuis un tiers) ;
  - chaque lien interne « #ancre » vise un identifiant présent dans la page ;
  - chaque lien relatif vers une page ou un fichier du site vise un fichier existant.

Avec --publication, code de sortie 3 si la page porte encore des marques de version de travail :
bandeau « Version de travail », passages « a-trancher » (crochets à trancher par le product owner
titulaire) ou emplacements « a-completer ». La revue conformité (R9) interdit de publier ces
passages. Le workflow .github/workflows/site.yml ne publie alors pas automatiquement.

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
CSP_ATTENDUE = "default-src 'none'"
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
        self.csp: str | None = None
        self.classes: dict[str, int] = {}

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        a = {k: (v or "") for k, v in attrs}
        if "id" in a:
            self.ids.add(a["id"])
        for c in a.get("class", "").split():
            self.classes[c] = self.classes.get(c, 0) + 1
        if tag in ELEMENTS_INTERDITS:
            self.interdits.append(tag)
        if tag == "meta" and a.get("http-equiv", "").lower() == "content-security-policy":
            self.csp = a.get("content", "")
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

        if not a.csp or CSP_ATTENDUE not in a.csp:
            erreurs.append(f"{rel} : politique de sécurité du contenu absente ou modifiée")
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

        for classe, libelle in MARQUES_TRAVAIL.items():
            n = a.classes.get(classe, 0)
            if n:
                travail.append(f"{rel} : {n} × {libelle} (classe « {classe} »)")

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
