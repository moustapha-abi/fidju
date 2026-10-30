#!/usr/bin/env python3
"""Convertit les aperçus rendus par capturer.js en images WebP du site public.

Usage (depuis la racine du dépôt) :
    python3 -I docs/design/apercus/convertir.py <dossier des PNG de capturer.js>

Pour chaque aperçu, deux fichiers dans site/images/ : 560 px de large (écrans haute densité) et
280 px (filtre Lanczos), en WebP avec transparence autour des coins arrondis du téléphone.
Dépendance : Pillow (avec la prise en charge de WebP).
"""

from __future__ import annotations

import sys
from pathlib import Path

from PIL import Image

RACINE = Path(__file__).resolve().parents[3]
IMAGES = RACINE / "site" / "images"
APERCUS = ["apercu-commande", "apercu-suivi"]


def main(dossier: Path) -> None:
    IMAGES.mkdir(exist_ok=True)
    for nom in APERCUS:
        im = Image.open(dossier / f"{nom}.png").convert("RGBA")
        for largeur in (560, 280):
            hauteur = round(im.height * largeur / im.width)
            r = im if im.width == largeur else im.resize((largeur, hauteur), Image.LANCZOS)
            chemin = IMAGES / f"{nom}-{largeur}.webp"
            r.save(chemin, "WEBP", quality=82, alpha_quality=90, method=6)
            print(f"{chemin.relative_to(RACINE)} : {r.width} × {r.height}, {chemin.stat().st_size} octets")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        print("usage : convertir.py <dossier des PNG>", file=sys.stderr)
        sys.exit(2)
    main(Path(sys.argv[1]))
