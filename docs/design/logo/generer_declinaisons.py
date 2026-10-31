#!/usr/bin/env python3
"""Déclinaisons du logo FIDJU à partir de l'original fourni par le client.

Usage (depuis la racine du dépôt) :
    python3 -I docs/design/logo/generer_declinaisons.py

Entrée : docs/design/logo/logo-fidju-original.jpg (JPEG 1080 × 540, fond blanc), jamais modifié.

Le logo n'est ni redessiné, ni recoloré, ni déformé. Les seules opérations sont :
  - le blanchiment du fond : les pixels presque blancs (les trois composantes à 244 ou plus)
    reliés au bord de l'image deviennent blanc pur #FFFFFF, pour que le fond du logo se confonde
    avec un fond blanc de page ; le fond n'est pas rendu transparent (voir la charte, section 0) ;
  - le recadrage (logo complet, logo sans le slogan, lettre F pour l'icône) ;
  - le redimensionnement proportionnel (filtre Lanczos) ;
  - l'encodage en PNG (documents) et en WebP (site public).

Sorties :
  docs/design/logo/logo-fidju-complet.png       logo complet avec le slogan, recadré au plus près
  docs/design/logo/logo-fidju-sans-slogan.png   lettres FIDJU et tricycle, sans le slogan
  docs/design/logo/logo-fidju-icone.png         lettre F sur carré blanc, 512 × 512 (icônes)
  site/images/logo-fidju-entete.webp, -2x.webp  en-tête du site (48 et 96 px de haut)
  site/images/logo-fidju-complet-480.webp, -960.webp
  site/favicon.svg                              icône du site : la lettre F du logo (PNG intégré)
  site/apple-touch-icon.png                     icône 180 × 180 pour l'écran d'accueil iOS

Dépendance : Pillow (avec la prise en charge de WebP).
"""

from __future__ import annotations

import base64
import io
from collections import deque
from pathlib import Path

from PIL import Image, ImageDraw

RACINE = Path(__file__).resolve().parents[3]
LOGO = RACINE / "docs" / "design" / "logo"
SITE = RACINE / "site"
ORIGINAL = LOGO / "logo-fidju-original.jpg"

SEUIL_FOND = 244
# Cadres de recadrage, en pixels de l'original (gauche, haut, droite, bas ; bornes droite et bas exclues).
CADRE_COMPLET = (14, 93, 1058, 467)        # tout le dessin, slogan et vague compris
CADRE_SANS_SLOGAN = (26, 101, 1052, 348)   # lettres et tricycle ; le slogan commence à la ligne 348
CADRE_F = (26, 101, 261, 338)              # lettre F ; la lettre I commence à la colonne 261


def blanchir_fond(im: Image.Image) -> tuple[Image.Image, int]:
    """Passe en blanc pur le fond presque blanc relié au bord (parcours en largeur, 4 voisins)."""
    im = im.copy()
    px = im.load()
    l, h = im.size
    vu = bytearray(l * h)
    file: deque[tuple[int, int]] = deque()

    def fond(x: int, y: int) -> bool:
        r, v, b = px[x, y]
        return r >= SEUIL_FOND and v >= SEUIL_FOND and b >= SEUIL_FOND

    for x in range(l):
        for y in (0, h - 1):
            if fond(x, y) and not vu[y * l + x]:
                vu[y * l + x] = 1
                file.append((x, y))
    for y in range(h):
        for x in (0, l - 1):
            if fond(x, y) and not vu[y * l + x]:
                vu[y * l + x] = 1
                file.append((x, y))
    n = 0
    while file:
        x, y = file.popleft()
        px[x, y] = (255, 255, 255)
        n += 1
        for nx, ny in ((x + 1, y), (x - 1, y), (x, y + 1), (x, y - 1)):
            if 0 <= nx < l and 0 <= ny < h and not vu[ny * l + nx] and fond(nx, ny):
                vu[ny * l + nx] = 1
                file.append((nx, ny))
    return im, n


def hauteur(im: Image.Image, h: int) -> Image.Image:
    l = round(im.width * h / im.height)
    return im.resize((l, h), Image.LANCZOS)


def largeur(im: Image.Image, l: int) -> Image.Image:
    h = round(im.height * l / im.width)
    return im.resize((l, h), Image.LANCZOS)


def webp(im: Image.Image, chemin: Path, qualite: int = 90) -> None:
    im.save(chemin, "WEBP", quality=qualite, method=6)


def png(im: Image.Image, chemin: Path) -> None:
    im.save(chemin, "PNG", optimize=True)


def icone(f: Image.Image, cote: int, rayon: float = 0.0) -> Image.Image:
    """Lettre F centrée sur un carré blanc, avec une marge de 12 % ; coins arrondis si rayon > 0."""
    marge = round(cote * 0.12)
    interieur = cote - 2 * marge
    lettre = f.copy()
    lettre.thumbnail((interieur, interieur), Image.LANCZOS)
    fondu = Image.new("RGBA", (cote, cote), (255, 255, 255, 0))
    carre = Image.new("RGBA", (cote, cote), (255, 255, 255, 255))
    if rayon:
        masque = Image.new("L", (cote, cote), 0)
        ImageDraw.Draw(masque).rounded_rectangle((0, 0, cote - 1, cote - 1), round(cote * rayon), fill=255)
        fondu.paste(carre, (0, 0), masque)
    else:
        fondu = carre
    fondu.paste(lettre, ((cote - lettre.width) // 2, (cote - lettre.height) // 2))
    return fondu


def main() -> None:
    original = Image.open(ORIGINAL).convert("RGB")
    assert original.size == (1080, 540), original.size
    propre, n = blanchir_fond(original)
    print(f"fond blanchi : {n} pixels sur {original.width * original.height}")

    complet = propre.crop(CADRE_COMPLET)
    sans_slogan = propre.crop(CADRE_SANS_SLOGAN)
    lettre_f = propre.crop(CADRE_F)

    png(complet, LOGO / "logo-fidju-complet.png")
    png(sans_slogan, LOGO / "logo-fidju-sans-slogan.png")
    png(icone(lettre_f, 512).convert("RGB"), LOGO / "logo-fidju-icone.png")

    images = SITE / "images"
    images.mkdir(exist_ok=True)
    webp(hauteur(sans_slogan, 48), images / "logo-fidju-entete.webp")
    webp(hauteur(sans_slogan, 96), images / "logo-fidju-entete-2x.webp")
    webp(largeur(complet, 480), images / "logo-fidju-complet-480.webp")
    webp(largeur(complet, 960), images / "logo-fidju-complet-960.webp")

    png(icone(lettre_f, 180).convert("RGB"), SITE / "apple-touch-icon.png")

    # favicon.svg : la lettre F en PNG 96 × 96 intégrée (data URI) dans un SVG autonome. Le fichier
    # garde son nom attendu par infra/site/verifier_site.py et ne charge aucune autre ressource.
    tampon = io.BytesIO()
    icone(lettre_f, 96, rayon=0.22).save(tampon, "PNG", optimize=True)
    donnees = base64.b64encode(tampon.getvalue()).decode("ascii")
    (SITE / "favicon.svg").write_text(
        '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 96 96">\n'
        "  <!-- Lettre F du logo FIDJU, recadrée de l'original (docs/design/logo/generer_declinaisons.py). -->\n"
        f'  <image width="96" height="96" href="data:image/png;base64,{donnees}"/>\n'
        "</svg>\n",
        encoding="utf-8",
    )

    for chemin in sorted([*LOGO.glob("logo-fidju-*.png"), *images.glob("logo-*.webp"),
                          SITE / "apple-touch-icon.png", SITE / "favicon.svg"]):
        print(f"{chemin.relative_to(RACINE)} : {chemin.stat().st_size} octets")


if __name__ == "__main__":
    main()
