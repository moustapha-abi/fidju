#!/usr/bin/env python3
"""Vectorisation du logo FIDJU à partir de l'original validé par le client.

Usage (depuis la racine du dépôt) :
    python3 -I docs/design/logo/vectoriel/generer_vectoriel.py
    python3 -I docs/design/logo/vectoriel/generer_vectoriel.py --controle DOSSIER

La première commande écrit les trois SVG dans docs/design/logo/vectoriel/. Avec --controle, le
script écrit aussi dans DOSSIER (hors du dépôt) les rendus, les planches « original | vectoriel |
différence » et les mesures de fidélité (controle.json).

Entrée : docs/design/logo/logo-fidju-original.jpg (JPEG 1080 × 540, fond blanc), jamais modifié.
Il n'existe pas de fichier vectoriel du créateur : le tracé suit les pixels de l'original, sans
rien redessiner.

Méthode
-------
1. Couleurs. Chaque couleur du dessin est mesurée sur des zones pleines : médiane des pixels situés
   à 4 px au moins de tout bord (distance au bord de la zone), hors du tricycle. La couleur
   mesurée est toujours retenue : le logo garde les couleurs du logo validé par le client, et non
   celles de la charte des écrans (décision du product owner du 31 octobre 2026). L'écart à la
   couleur d'écran correspondante (RVB rapporté à 441,7, et CIEDE2000) est donné pour information.
2. Couvertures (seuillage par couleur). Pour chaque couleur, une carte de couverture entre 0 et 1
   place le bord au demi-pixel près malgré l'adoucissement des bords. Le JPEG stocke la
   chrominance à demi-résolution et la luminance à pleine résolution : la chrominance dit quelle
   couleur occupe chaque endroit (décomposition de chaque pixel en blanc du fond et deux couleurs
   du dessin, lissée sur 2 px) ; la luminance dit où passe le bord (moyennée avec le canal bleu
   pour le jaune, dont la luminance est proche de celle du blanc). Là où le jaune touche le noir
   (lettres D et J), la part de jaune se lit sur la luminance seule.
3. Tracé des aplats (lettres, slogan, vague). Chaque carte est légèrement floutée (1,5 px pour
   les lettres, 1 px pour le slogan et la vague, sauf dans les pointes de moins de 7 px
   d'épaisseur), pour effacer les marches des blocs JPEG 8 × 8 ; puis agrandie 4 fois
   (bicubique) et tracée par potrace au seuil de 0,5 : courbes de Bézier lisses, coins conservés.
   Le noir passe sous le jaune là où les deux se touchent, sans liseré entre eux.
4. Lettre U et tricycle. Le tricycle a un rendu photographique : ses ombres et reflets sont de
   vrais dégradés dans l'original. Il est réduit à une palette de 48 aplats (k-moyennes dans
   l'espace CIELAB), tracés par vtracer en couches empilées, sans dégradé SVG.
   Empilement : la lettre U (noir plein, potrace), puis la forme blanche explicite du tricycle
   (toit, liseré qui le sépare du U, intérieur du U), puis les couches du tricycle, découpées par
   cette même forme. Le U est reconnu à son noir uni ; la roue avant, qui a le même noir que lui,
   lui est reprise par son ellipse (ROUE). Le toit est blanc pur sur fond blanc dans l'original :
   là où le JPEG n'en garde aucun contour (à droite, au-dessus de la cabine), son bord est
   prolongé en ligne droite entre les parties visibles (voir « toit_prolonge » dans la sortie).
5. Écriture. Coordonnées arrondies au centième de pixel pour les aplats, au dixième pour le
   tricycle ; commandes relatives ; aucun script, aucune image intégrée, aucune référence externe,
   aucune métadonnée.

Sorties (docs/design/logo/vectoriel/)
  logo-fidju-complet.svg       logo complet avec le slogan, même cadre que logo-fidju-complet.png
  logo-fidju-sans-slogan.svg   lettres et tricycle, même cadre que logo-fidju-sans-slogan.png
  logo-fidju-icone.svg         lettre F sur carré blanc 512 × 512, même découpe que logo-fidju-icone.png

Outils (versions utilisées pour les fichiers livrés)
  Python 3.13, NumPy 2.5, SciPy 1.18, Pillow 12.3, scikit-image 0.26 (licences BSD et HPND)
  potrace 1.16 (GPL-2.0, appelé en ligne de commande ; la licence ne s'étend pas aux tracés produits)
  vtracer 0.6 (module Python, MIT)
  rsvg-convert 2.58 (librsvg, LGPL-2.1), pour les rendus du contrôle seulement
"""

from __future__ import annotations

import argparse
import importlib.metadata
import json
import re
import shutil
import subprocess
import tempfile
from pathlib import Path

import numpy as np
import vtracer
from PIL import Image, ImageDraw, ImageFont
from scipy import ndimage as ndi
from scipy.cluster.vq import kmeans2
from skimage.color import deltaE_ciede2000, lab2rgb, rgb2lab

ICI = Path(__file__).resolve().parent
RACINE = ICI.parents[3]
LOGO = ICI.parent
ORIGINAL = LOGO / "logo-fidju-original.jpg"
ICONE_PNG = LOGO / "logo-fidju-icone.png"

# Cadres, en pixels de l'original (gauche, haut, droite, bas ; bornes droite et bas exclues).
# Ce sont ceux de generer_declinaisons.py, pour que les SVG se superposent aux PNG.
CADRE_COMPLET = (14, 93, 1058, 467)
CADRE_SANS_SLOGAN = (26, 101, 1052, 348)
CADRE_F = (26, 101, 261, 338)
LIGNE_SLOGAN = 348          # première ligne du slogan ; les lettres s'arrêtent au-dessus
ZONE_U = (729, 95, 1060, 352)  # cadre de la lettre U et du tricycle (le J s’arrête à x = 725)
POINT_U = (1010, 200)       # un pixel du jambage droit du U
Y_TOIT = 160                # le toit du tricycle, qui touche le fond, est au-dessus de cette ligne
ROUE = (961, 311, 29, 31)   # roue avant (pneu compris) : centre et demi-axes de l'ellipse, en px

# Couleurs d'écran de la charte (docs/design/charte.md, section 2). Elles ne s'appliquent pas au
# logo : elles servent seulement de fonds de contrôle et de repère d'écart, pour information.
CHARTE = {"jaune": (0xF6, 0xC2, 0x1C), "noir": (0x14, 0x14, 0x14), "vert": (0x1B, 0x7A, 0x2E)}
SEUIL_FOND = 248            # composantes minimales d'un pixel de fond (relié au bord)
ECHELLE = 4                 # agrandissement avant le tracé potrace
POTRACE = ["-k", "0.5", "-t", "40", "-a", "1.0", "-O", "0.4", "-u", "10"]
# Flou gaussien (écart type, en px) appliqué aux couvertures avant le tracé : il efface les marches
# des blocs JPEG 8 × 8 sur les grandes courbes des lettres. Plus faible pour le slogan et la vague,
# dont les coins et les pointes sont plus fins.
LISSAGE_LETTRES = 1.5
LISSAGE_SLOGAN = 1.0
# Tricycle : nombre d'aplats, agrandissement avant vtracer, réglages de vtracer.
TRICYCLE_COULEURS = 48
TRICYCLE_ECHELLE = 2
VTRACER = dict(colormode="color", hierarchical="stacked", mode="spline", filter_speckle=4,
               color_precision=8, layer_difference=1, corner_threshold=60, length_threshold=4.0,
               max_iterations=10, splice_threshold=45, path_precision=3)


# --------------------------------------------------------------------------- chemins SVG

class Chemin:
    """Liste de sous-chemins fermés : (départ, [(« L », (x, y)) | (« C », (x1, y1, x2, y2, x, y))])."""

    def __init__(self, sous=None):
        self.sous = sous or []

    def transformer(self, sx, sy, tx, ty):
        def p(v):
            return tuple(v[i] * (sx if i % 2 == 0 else sy) + (tx if i % 2 == 0 else ty) for i in range(len(v)))
        return Chemin([(p(d), [(c, p(v)) for c, v in segs]) for d, segs in self.sous])

    def boite(self, i):
        d, segs = self.sous[i]
        xs = [d[0]] + [v[-2] for _, v in segs]
        ys = [d[1]] + [v[-1] for _, v in segs]
        return min(xs), min(ys), max(xs), max(ys)

    def filtrer(self, garder):
        return Chemin([s for i, s in enumerate(self.sous) if garder(self.boite(i))])

    def __add__(self, autre):
        return Chemin(self.sous + autre.sous)

    def d(self, decimales):
        """Données de chemin en commandes relatives, coordonnées arrondies sans dérive."""
        q = 10 ** decimales

        def ent(v):
            return [round(x * q) for x in v]

        def nombre(n):
            signe = "-" if n < 0 else ""
            n = abs(n)
            e, f = divmod(n, q)
            fs = str(f).rjust(decimales, "0").rstrip("0") if decimales else ""
            if e == 0 and fs:
                return signe + "." + fs
            return signe + str(e) + ("." + fs if fs else "")

        morceaux: list[str] = []
        derniere = ""

        def emettre(cmd, valeurs):
            nonlocal derniere
            texte = ""
            for v in valeurs:
                s = nombre(v)
                if texte and not s.startswith("-"):
                    texte += " "
                texte += s
            if cmd != derniere:
                morceaux.append(cmd + texte)
            else:
                morceaux.append((" " if not texte.startswith("-") else "") + texte)
            derniere = cmd

        cur = (0, 0)
        for depart, segs in self.sous:
            d0 = ent(depart)
            if not morceaux:
                emettre("M", d0)
            else:
                emettre("m", [d0[0] - cur[0], d0[1] - cur[1]])
            derniere = "m"  # la commande suivante est toujours écrite
            cur = tuple(d0)
            for c, v in segs:
                v = ent(v)
                if c == "L":
                    if v[0] == cur[0] and v[1] == cur[1]:
                        continue
                    emettre("l", [v[0] - cur[0], v[1] - cur[1]])
                else:
                    emettre("c", [v[i] - cur[i % 2] for i in range(6)])
                cur = (v[-2], v[-1])
            morceaux.append("z")
            derniere = "z"
            cur = tuple(d0)
        return "".join(morceaux)


JETON = re.compile(r"[MmLlCcZzHhVv]|-?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?")


def lire_d(texte: str) -> Chemin:
    """Lit les données de chemin produites par potrace et vtracer (M, L, C, Z, absolues ou relatives)."""
    jetons = JETON.findall(texte)
    i = 0
    sous = []
    cur = (0.0, 0.0)
    depart = None
    segs = None
    cmd = None
    while i < len(jetons):
        t = jetons[i]
        if t.isalpha():
            cmd = t
            i += 1
            if cmd in "Zz":
                if segs is not None:
                    sous.append((depart, segs))
                cur = depart
                segs = None
                continue
        rel = cmd.islower()
        bx, by = cur if rel else (0.0, 0.0)
        if cmd in "Mm":
            x, y = float(jetons[i]) + bx, float(jetons[i + 1]) + by
            i += 2
            if segs is not None and segs:
                sous.append((depart, segs))
            depart = (x, y)
            segs = []
            cur = (x, y)
            cmd = "l" if rel else "L"
        elif cmd in "Ll":
            x, y = float(jetons[i]) + bx, float(jetons[i + 1]) + by
            i += 2
            segs.append(("L", (x, y)))
            cur = (x, y)
        elif cmd in "Cc":
            v = [float(jetons[i + k]) + (bx if k % 2 == 0 else by) for k in range(6)]
            i += 6
            segs.append(("C", tuple(v)))
            cur = (v[4], v[5])
        else:
            raise ValueError(f"commande de chemin non prise en charge : {cmd}")
    if segs:
        sous.append((depart, segs))
    return Chemin(sous)


# --------------------------------------------------------------------------- tracé

def disque(r: int) -> np.ndarray:
    y, x = np.ogrid[-r:r + 1, -r:r + 1]
    return x * x + y * y <= r * r


def agrandir(carte: np.ndarray, f: int) -> np.ndarray:
    im = Image.fromarray(carte.astype(np.float32), "F")
    return np.asarray(im.resize((carte.shape[1] * f, carte.shape[0] * f), Image.BICUBIC))


def potrace(couverture: np.ndarray, dossier: Path, nom: str, lissage: float = LISSAGE_LETTRES) -> Chemin:
    """Trace la couverture (0 à 1, pleine résolution) au seuil de 0,5, après flou et agrandissement."""
    h, w = couverture.shape
    if lissage:
        floue = ndi.gaussian_filter(couverture, lissage)
        # Le flou raccourcirait les pointes (vague, feuilles, extrémité jaune du F) : dans les parties
        # de moins de 7 px d'épaisseur, la couverture d'origine est gardée quand elle est plus forte.
        plein = couverture >= 0.5
        fin = ndi.binary_dilation(plein & ~ndi.binary_opening(plein, disque(3)), disque(2))
        couverture = np.where(fin, np.maximum(floue, couverture), floue)
    grande = agrandir(couverture, ECHELLE)
    gris = np.clip(255 - grande * 255, 0, 255).round().astype(np.uint8)
    pgm = dossier / f"{nom}.pgm"
    svg = dossier / f"{nom}.svg"
    Image.fromarray(gris).save(pgm)
    subprocess.run(["potrace", "-b", "svg", "--flat", *POTRACE, "-o", str(svg), str(pgm)], check=True)
    texte = svg.read_text()
    m = re.search(r'<path d="([^"]*)"', texte)
    if not m:
        return Chemin()
    chemin = lire_d(m.group(1))
    # Repère potrace : origine en bas à gauche, unités de 1/10 de pixel agrandi.
    H = h * ECHELLE
    return chemin.transformer(0.1 / ECHELLE, -0.1 / ECHELLE, 0, H / ECHELLE)


def fond_relie_au_bord(a: np.ndarray, seuil: int) -> np.ndarray:
    cand = a.min(2) >= seuil
    lab, _ = ndi.label(cand)
    bord = np.unique(np.r_[lab[0], lab[-1], lab[:, 0], lab[:, -1]])
    bord = bord[bord > 0]
    return np.isin(lab, bord)


def distance_interieure(m: np.ndarray) -> np.ndarray:
    return ndi.distance_transform_edt(m)


# --------------------------------------------------------------------------- couleurs

def hexa(c) -> str:
    return "#%02X%02X%02X" % tuple(int(round(v)) for v in c)


def ecart_pct(c1, c2) -> float:
    return float(np.linalg.norm(np.subtract(c1, c2, dtype=float)) / np.linalg.norm([255.0] * 3) * 100)


def delta_e(c1, c2) -> float:
    l1 = rgb2lab(np.array([[c1]], float) / 255)
    l2 = rgb2lab(np.array([[c2]], float) / 255)
    return float(deltaE_ciede2000(l1, l2)[0, 0])


def mesurer_couleurs(a: np.ndarray, hors_u: np.ndarray) -> dict:
    R, V, B = a[..., 0], a[..., 1], a[..., 2]
    yy = np.arange(a.shape[0])[:, None]
    zones = {
        "jaune": (R > 200) & (V > 150) & (B < 90) & hors_u,
        "noir": (a.max(2) < 60) & (yy < LIGNE_SLOGAN) & hors_u,
        "noir du slogan": (a.max(2) < 60) & (yy >= LIGNE_SLOGAN),
        "vert": (V > R + 30) & (V > B + 20) & (R < 120),
    }
    mesures = {}
    for nom, m in zones.items():
        coeur = distance_interieure(m) >= 4
        px = a[coeur]
        mesures[nom] = {"pixels": int(coeur.sum()), "mediane": [int(v) for v in np.median(px, 0)]}
    fond = fond_relie_au_bord(a, SEUIL_FOND)
    coeur = distance_interieure(fond) >= 10
    mesures["fond"] = {"pixels": int(coeur.sum()), "mediane": [int(v) for v in np.median(a[coeur], 0)]}
    return mesures


def choisir_couleurs(mesures: dict) -> dict:
    """Couleurs du logo : toujours les couleurs mesurées (décision du product owner du 31 octobre
    2026). L'écart à la couleur d'écran correspondante de la charte est donné pour information."""
    choix = {}
    for nom in ("jaune", "noir", "noir du slogan", "vert"):
        m = mesures[nom]["mediane"]
        ref = CHARTE[nom.split()[0]]
        choix[nom] = {
            "retenue": hexa(m), "charte_ecrans": hexa(ref), "ecart_pct": round(ecart_pct(m, ref), 1),
            "delta_e2000": round(delta_e(m, ref), 1),
        }
    return choix


# --------------------------------------------------------------------------- couvertures

def couvertures(a: np.ndarray, blanc, jaune, noir, vert) -> dict:
    """Cartes de couverture (0 à 1) du jaune, du noir et du vert, voir la méthode, point 2."""
    h, w, _ = a.shape
    W = np.array(blanc, float)
    d = a.reshape(-1, 3) - W
    couples = {("jaune", "noir"): (jaune, noir), ("vert", "noir"): (vert, noir), ("jaune", "vert"): (jaune, vert)}
    resultats = []
    for (n1, n2), (c1, c2) in couples.items():
        A = np.stack([np.subtract(c1, W), np.subtract(c2, W)], 1)
        st = np.clip(d @ np.linalg.pinv(A).T, 0, 1)
        s = st.sum(1, keepdims=True)
        st = np.where(s > 1, st / np.maximum(s, 1e-9), st)
        res = np.linalg.norm(d - st @ A.T, axis=1)
        resultats.append((n1, n2, st, res))
    meilleur = np.stack([r[3] for r in resultats], 1).argmin(1)
    cov = {n: np.zeros(h * w) for n in ("jaune", "noir", "vert")}
    for i, (n1, n2, st, _) in enumerate(resultats):
        m = meilleur == i
        cov[n1][m] += st[m, 0]
        cov[n2][m] += st[m, 1]
    cov = {n: v.reshape(h, w) for n, v in cov.items()}
    # Le JPEG stocke la chrominance à demi-résolution (par blocs) et la luminance à pleine
    # résolution. La décomposition ci-dessus, lissée sur 2 px, dit seulement quelle couleur occupe
    # chaque endroit ; la luminance dit où passe le bord entre cette couleur et le blanc du fond.
    def luma(c):
        return np.tensordot(np.asarray(c, float), [0.299, 0.587, 0.114], axes=([-1], [0]))
    L = luma(a)
    couleurs = {"jaune": jaune, "noir": noir, "vert": vert}
    lissee = np.stack([ndi.gaussian_filter(cov[n], 2.0) for n in couleurs])
    principale = lissee.argmax(0)
    for i, (n, c) in enumerate(couleurs.items()):
        part = np.clip((luma(blanc) - L) / (luma(blanc) - luma(c)), 0, 1)
        if n == "jaune":
            # Entre le jaune et le blanc, la luminance ne varie que de 63 niveaux : on la moyenne avec
            # le canal bleu (245 niveaux d'écart), moins net mais bien moins bruité.
            bleu = np.clip((blanc[2] - a[..., 2]) / (blanc[2] - c[2]), 0, 1)
            part = (part + bleu) / 2
        cov[n] = np.where(principale == i, part, 0.0)
    # Jonction directe du jaune et du noir (lettre J) : la part de jaune se lit sur la luminance.
    # Zone de jonction : près du jaune et du noir à la fois, loin du blanc (luminance lissée, pour ne
    # pas prendre pour du blanc les dépassements ponctuels du JPEG au bord du jaune).
    clair = ndi.gaussian_filter(L, 1.0) > (luma(jaune) + luma(blanc)) / 2
    jonction = (ndi.binary_dilation(cov["jaune"] >= 0.5, disque(3)) & ndi.binary_dilation(cov["noir"] >= 0.5, disque(3))
                & ~ndi.binary_dilation(clair, disque(3)))
    part = np.clip((L - luma(noir)) / (luma(jaune) - luma(noir)), 0, 1)
    # Ce bord est un arc régulier ; un flou plus large y efface les marches des blocs JPEG 8 × 8.
    part = ndi.gaussian_filter(part, 1.5)
    cov["jaune"] = np.where(jonction, part, cov["jaune"])
    cov["noir"] = np.where(jonction, 1 - part, cov["noir"])
    return cov


# --------------------------------------------------------------------------- lettre U et tricycle

def zone_tricycle(a: np.ndarray, cov_noir: np.ndarray, noir) -> dict:
    """Silhouette du U et du tricycle, noir uni de la lettre U, forme blanche du tricycle.

    Le tricycle est posé devant le U : sa roue avant et son rétroviseur droit mordent sur les
    jambages. La lettre U est donc reconnue à son noir uni (couleur du noir des lettres à 10 niveaux
    près, sans texture), et non à sa seule couleur sombre : le pneu, le rétroviseur et les ombres du
    tricycle, qui ont des reflets, restent au tricycle.
    """
    h, w, _ = a.shape
    # Fond relié au bord, après fermeture (2 px) du dessin dans la bande du toit : le contour gris du
    # toit, très pâle, est pointillé dans le JPEG ; sans cette fermeture, le fond entrerait dans le
    # toit par ses trous. Ailleurs, la fermeture souderait au U le bruit clair du JPEG qui le borde.
    dessin = a.min(2) < SEUIL_FOND
    dessin[:Y_TOIT] = ndi.binary_closing(dessin, disque(2))[:Y_TOIT]
    lab, _ = ndi.label(~dessin)
    bord = np.unique(np.r_[lab[0], lab[-1], lab[:, 0], lab[:, -1]])
    fond = np.isin(lab, bord[bord > 0])
    x0, y0, x1, y1 = ZONE_U
    boite = np.zeros((h, w), bool)
    boite[y0:y1, x0:x1] = True
    lab, _ = ndi.label(~fond & boite)
    silhouette = lab == lab[POINT_U[1], POINT_U[0]]
    silhouette = ndi.binary_fill_holes(ndi.binary_closing(silhouette, disque(3)))
    # Les grains isolés du JPEG au-dessus du toit ne font pas partie du dessin.
    silhouette = ndi.binary_opening(silhouette, disque(2)) & boite
    lab, _ = ndi.label(silhouette)
    silhouette = lab == lab[POINT_U[1], POINT_U[0]]

    g = a.mean(2)
    ecart_type = np.sqrt(np.maximum(ndi.uniform_filter(g * g, 5) - ndi.uniform_filter(g, 5) ** 2, 0))
    uni = (np.abs(a - np.asarray(noir, float)).max(2) <= 14) & (ecart_type <= 6) & silhouette
    uni = ndi.binary_opening(uni, disque(2))
    lab, n = ndi.label(uni)
    tailles = ndi.sum(uni, lab, range(1, n + 1))
    uni = np.isin(lab, 1 + np.flatnonzero(tailles >= 2000))   # jambages et panse du U
    uni = ndi.binary_opening(ndi.binary_closing(uni, disque(5)), disque(3))

    # Bord supérieur du toit. Sur sa partie droite, le toit est d'un blanc pur, comme le fond : le
    # JPEG n'y garde aucun contour, et le remplissage depuis le bord prend ce morceau de toit pour
    # du fond. Dans chaque colonne, le haut de la silhouette est fiable s'il tombe sur le contour
    # gris du toit ou sur un jambage du U ; s'il tombe sur le cadre noir de la cabine, le toit
    # manque au-dessus : son bord est alors prolongé en ligne droite entre les colonnes fiables.
    L = a @ np.array([0.299, 0.587, 0.114])
    pres_du_u = ndi.binary_dilation(uni, disque(6))
    colonnes = np.flatnonzero(silhouette[:Y_TOIT].any(0))
    hauts = np.array([np.argmax(silhouette[:, c]) for c in colonnes])
    def fiable_en(r, c):
        if pres_du_u[r, c]:
            return True
        sombres = np.flatnonzero(L[r:r + 20, c] < 100)
        return not (len(sombres) and sombres[0] < 5)   # le toit a de l'épaisseur au-dessus de la cabine
    fiable = np.array([fiable_en(r, c) for r, c in zip(hauts, colonnes)])
    avant = silhouette.copy()
    if fiable.any() and not fiable.all():
        prolonge = np.interp(colonnes, colonnes[fiable], hauts[fiable])
        for c, r, ok, p in zip(colonnes, hauts, fiable, prolonge):
            if not ok:
                silhouette[int(np.ceil(p)):r, c] = True
    toit_prolonge = silhouette & ~avant
    fond = fond & ~silhouette

    # Le contour extérieur de l'ensemble appartient au U partout, sauf le long du toit, où le
    # tricycle touche le fond : en haut, entre les deux jambages.
    yy = np.arange(h)[:, None]
    distance_au_fond = ndi.distance_transform_edt(~fond)
    large = ndi.binary_dilation(silhouette, disque(2))
    # Un pixel du pourtour est au toit s'il est clair, ainsi que son voisinage (le bord des jambages,
    # adouci, est clair lui aussi, mais son voisinage est noir), et loin du noir uni des jambages.
    sombre_autour = ndi.gaussian_filter(cov_noir, 2.0) >= 0.2
    loin_du_u = ndi.distance_transform_edt(~uni) > 8
    # Et entre les deux jambages : le toit ne déborde pas sur leur face extérieure.
    xs_uni = np.flatnonzero(uni[y0:Y_TOIT].any(0))
    milieu = (x0 + x1) // 2
    entre = np.zeros((h, w), bool)
    entre[:, xs_uni[xs_uni < milieu].max() + 1:xs_uni[xs_uni >= milieu].min()] = True
    bord_du_toit = (distance_au_fond <= 3) & large & (yy < Y_TOIT) & ~sombre_autour & loin_du_u & entre
    zone_du_toit = ndi.binary_dilation(bord_du_toit, disque(3)) & ~sombre_autour
    # Zone où le noir est celui du U : autour de son noir uni, et sur 10 px le long du contour
    # extérieur (hors toit), où le pneu, quand il l'atteint, se confond avec le U.
    zone_u = (ndi.binary_dilation(uni, disque(4)) | ((distance_au_fond <= 10) & ~zone_du_toit)) & large
    # La roue avant, posée sur la panse du U, a le même noir que lui : son contour (ellipse mesurée
    # sur l'original) la rend au tricycle, pneu compris.
    cx, cy, rx, ry = ROUE
    xx = np.arange(w)[None, :]
    roue = ((xx - cx) / rx) ** 2 + ((yy - cy) / ry) ** 2 <= 1
    zone_u &= ~roue

    # Forme blanche du tricycle (couverture 0 à 1), posée sur le U. Contre le U, le bord suit la
    # couverture du noir ; le long du toit, la silhouette adoucie ; elle s'arrête à 3 px du contour
    # extérieur ailleurs, pour que ce contour reste celui du U, d'un seul aplat.
    douce = ndi.gaussian_filter(silhouette.astype(float), 0.7)
    base = np.where(zone_u, 1.0 - cov_noir, douce)
    base = np.where((distance_au_fond <= 3) & ~zone_du_toit, 0.0, base)
    base = np.where(large, base, 0.0)
    # Seul compte le grand ensemble d'un seul tenant (tricycle, liseré, toit) : les éclats clairs du
    # JPEG le long du contour extérieur du U n'en font pas partie.
    lab, n = ndi.label(base >= 0.5)
    tailles = ndi.sum(base >= 0.5, lab, range(1, n + 1))
    garde = ndi.binary_dilation(np.isin(lab, 1 + np.flatnonzero(tailles >= 500)), disque(2))
    base = np.where(garde, base, 0.0)
    interieur = base >= 0.5
    # Lettre U (couverture), posée sous le tricycle : la couverture du noir (bord au demi-pixel), hors
    # du toit et hors du cœur de la forme blanche, prolongée de 2 px sous le bord de celle-ci pour
    # qu'aucun liseré n'apparaisse entre eux.
    lettre_u = cov_noir * (large & ~zone_du_toit & ~ndi.binary_erosion(interieur, disque(3)))
    sous = ndi.binary_dilation(lettre_u >= 0.5, disque(2)) & interieur
    lettre_u = np.maximum(lettre_u, sous.astype(float))
    return {"fond": fond, "silhouette": silhouette, "uni": uni, "interieur": interieur, "base": base,
            "lettre_u": lettre_u, "toit_prolonge": toit_prolonge}


def tracer_tricycle(a: np.ndarray, zt: dict, dossier: Path) -> tuple[list[tuple[str, Chemin]], dict]:
    """Aplats du tricycle : palette CIELAB par k-moyennes, puis vtracer en couches empilées."""
    ys, xs = np.where(zt["interieur"])
    x0, y0, x1, y1 = xs.min() - 2, ys.min() - 2, xs.max() + 3, ys.max() + 3
    crop = a[y0:y1, x0:x1].copy()
    interieur = zt["interieur"][y0:y1, x0:x1]
    # Hors de l'intérieur (sous la lettre U, autour du toit) : couleur du pixel intérieur le plus proche.
    _, (iy, ix) = ndi.distance_transform_edt(~interieur, return_indices=True)
    crop = crop[iy, ix]
    im = Image.fromarray(crop.astype(np.uint8)).resize(
        ((x1 - x0) * TRICYCLE_ECHELLE, (y1 - y0) * TRICYCLE_ECHELLE), Image.LANCZOS)
    rgb = np.asarray(im).astype(float) / 255
    lab = rgb2lab(rgb).reshape(-1, 3)
    # Palette apprise sur les seuls pixels intérieurs.
    masque = np.asarray(Image.fromarray(interieur).resize(im.size, Image.NEAREST)).reshape(-1)
    centres, _ = kmeans2(lab[masque], TRICYCLE_COULEURS, seed=20261031, minit="++", iter=30)
    dist = ((lab[:, None, :] - centres[None]) ** 2).sum(-1)
    etiquette = dist.argmin(1)
    palette = np.clip(lab2rgb(centres[None])[0] * 255, 0, 255).round().astype(np.uint8)
    quant = palette[etiquette].reshape(rgb.shape)
    pixels = [tuple(int(v) for v in p) + (255,) for p in quant.reshape(-1, 3)]
    svg = vtracer.convert_pixels_to_svg(pixels, size=im.size, **VTRACER)
    (dossier / "tricycle-vtracer.svg").write_text(svg)
    couches = []
    pal_lab = rgb2lab(palette[None].astype(float) / 255)[0]
    for m in re.finditer(r'<path d="([^"]*)" fill="(#[0-9A-Fa-f]{6})" transform="translate\(([-\d.]+),([-\d.]+)\)"/>', svg):
        ch = lire_d(m.group(1))
        tx, ty = float(m.group(3)), float(m.group(4))
        f = 1 / TRICYCLE_ECHELLE
        ch = ch.transformer(f, f, tx * f + x0, ty * f + y0)
        # vtracer moyenne les couleurs d'une couche : on revient à l'aplat de palette le plus proche.
        c = np.array([[int(m.group(2)[i:i + 2], 16) for i in (1, 3, 5)]], float) / 255
        couleur = hexa(palette[((pal_lab - rgb2lab(c[None])[0]) ** 2).sum(1).argmin()])
        couches.append((couleur, ch))
    # Couches consécutives de même couleur : un seul chemin (l'ordre d'empilement est inchangé).
    fusion: list[tuple[str, Chemin]] = []
    for c, ch in couches:
        if fusion and fusion[-1][0] == c:
            fusion[-1] = (c, fusion[-1][1] + ch)
        else:
            fusion.append((c, ch))
    infos = {"couleurs_palette": int(len(np.unique(etiquette))), "chemins": len(fusion),
             "couleurs_svg": len({c for c, _ in fusion})}
    return fusion, infos


# --------------------------------------------------------------------------- assemblage

def svg_document(largeur, hauteur, titre, corps) -> str:
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {largeur} {hauteur}" role="img">'
            f"<title>{titre}</title>{corps}</svg>\n")


def calques(couches: dict, tricycle, clip_id: str, tx: float, ty: float, slogan: bool) -> str:
    def p(nom, couleur, dec=2):
        ch = couches[nom].transformer(1, 1, -tx, -ty)
        return f'<path fill="{couleur}" d="{ch.d(dec)}"/>' if ch.sous else ""

    c = couches["couleurs"]
    base = couches["base"].transformer(1, 1, -tx, -ty)
    # Ordre d'empilement : lettre U, forme blanche du tricycle, tricycle, puis les autres aplats.
    morceaux = [f'<defs><clipPath id="{clip_id}"><path d="{base.d(2)}"/></clipPath></defs>',
                p("lettre U", c["noir"]), p("blanc", "#FFFFFF"), f'<g clip-path="url(#{clip_id})">']
    for couleur, ch in tricycle:
        morceaux.append(f'<path fill="{couleur}" d="{ch.transformer(1, 1, -tx, -ty).d(1)}"/>')
    morceaux.append("</g>")
    morceaux.append(p("noir", c["noir"]))
    morceaux.append(p("jaune", c["jaune"]))
    if slogan:
        morceaux.append(p("noir du slogan", c["noir du slogan"]))
        morceaux.append(p("vert", c["vert"]))
        morceaux.append(p("vague", c["jaune"]))
    return "".join(morceaux)


def icone(couches: dict) -> str:
    x0, y0, x1, y1 = CADRE_F
    cote, marge = 512, round(512 * 0.12)
    # Même placement que generer_declinaisons.py : Image.thumbnail ne fait que réduire, la lettre
    # (235 × 237) garde donc sa taille d'origine, centrée au pixel entier près.
    s = min(1.0, (cote - 2 * marge) / max(x1 - x0, y1 - y0))
    lw, lh = round((x1 - x0) * s), round((y1 - y0) * s)
    ox, oy = (cote - lw) // 2, (cote - lh) // 2
    c = couches["couleurs"]

    def lettre_f(ch: Chemin) -> Chemin:
        return ch.filtrer(lambda b: b[0] < 150 and b[3] < LIGNE_SLOGAN)

    def p(nom, couleur):
        ch = lettre_f(couches[nom]).transformer(s, s, ox - x0 * s, oy - y0 * s)
        return f'<path fill="{couleur}" d="{ch.d(2)}"/>'

    cw, ch_ = round((x1 - x0) * s, 2), round((y1 - y0) * s, 2)
    corps = (f'<defs><clipPath id="fidju-icone-cadre"><rect x="{ox}" y="{oy}" width="{cw:g}" height="{ch_:g}"/></clipPath></defs>'
             f'<rect width="512" height="512" fill="#FFFFFF"/>'
             f'<g clip-path="url(#fidju-icone-cadre)">{p("noir", c["noir"])}{p("jaune", c["jaune"])}</g>')
    return svg_document(512, 512, "FIDJU", corps)


def generer(dossier_travail: Path) -> dict:
    original = Image.open(ORIGINAL).convert("RGB")
    assert original.size == (1080, 540), original.size
    a = np.asarray(original).astype(float)
    h, w, _ = a.shape

    hors_u = np.ones((h, w), bool)
    hors_u[ZONE_U[1]:ZONE_U[3], ZONE_U[0]:ZONE_U[2]] = False
    mesures = mesurer_couleurs(a, hors_u)
    choix = choisir_couleurs(mesures)
    m = {k: v["mediane"] for k, v in mesures.items()}
    cov = couvertures(a, m["fond"], m["jaune"], m["noir"], m["vert"])
    zt = zone_tricycle(a, cov["noir"], m["noir"])

    # Hors du U : aplats. Dans le U : la lettre U garde son noir, le reste va au tricycle.
    silhouette_large = ndi.binary_dilation(zt["silhouette"], disque(2))
    noir = np.where(silhouette_large, 0, cov["noir"])
    jaune = np.where(silhouette_large, 0, cov["jaune"])
    vert = np.where(silhouette_large, 0, cov["vert"])

    yy = np.arange(h)[:, None]
    # Le noir passe sous le jaune qui le touche (lettre J) : pas de liseré entre les deux.
    pres_du_noir = ndi.binary_dilation(noir >= 0.5, disque(3))
    noir_lettres = np.where(yy < LIGNE_SLOGAN, np.maximum(noir, jaune * pres_du_noir), 0)
    noir_slogan = np.where(yy >= LIGNE_SLOGAN, noir, 0)
    jaune_lettres = np.where(yy < LIGNE_SLOGAN, jaune, 0)
    vague = np.where(yy >= LIGNE_SLOGAN, jaune, 0)
    vert = np.where(yy >= LIGNE_SLOGAN, vert, 0)

    couches = {
        "noir": potrace(noir_lettres, dossier_travail, "noir"),
        "lettre U": potrace(zt["lettre_u"], dossier_travail, "lettre-u"),
        "jaune": potrace(jaune_lettres, dossier_travail, "jaune"),
        "noir du slogan": potrace(noir_slogan, dossier_travail, "noir-slogan", LISSAGE_SLOGAN),
        "vert": potrace(vert, dossier_travail, "vert", LISSAGE_SLOGAN),
        "vague": potrace(vague, dossier_travail, "vague", LISSAGE_SLOGAN),
        "base": potrace(zt["base"], dossier_travail, "base"),
        # La forme blanche est tracée 1 px en retrait du masque de découpe : au bord, ce sont les
        # couches du tricycle qui se posent sur le U, sans liseré blanc entre eux.
        "blanc": potrace(ndi.grey_erosion(zt["base"], footprint=disque(1)), dossier_travail, "blanc"),
        "couleurs": {k: v["retenue"] for k, v in choix.items()},
    }
    tricycle, infos = tracer_tricycle(a, zt, dossier_travail)
    ys, xs = np.nonzero(zt["toit_prolonge"])
    infos["toit_prolonge"] = ({"pixels": int(len(xs)), "colonnes": [int(xs.min()), int(xs.max())],
                               "lignes": [int(ys.min()), int(ys.max())]} if len(xs) else None)

    fichiers = {}
    x0, y0, x1, y1 = CADRE_COMPLET
    fichiers["logo-fidju-complet.svg"] = svg_document(
        x1 - x0, y1 - y0, "FIDJU. Petit prix, grand confort !",
        calques(couches, tricycle, "fidju-complet-tricycle", x0, y0, True))
    x0, y0, x1, y1 = CADRE_SANS_SLOGAN
    fichiers["logo-fidju-sans-slogan.svg"] = svg_document(
        x1 - x0, y1 - y0, "FIDJU", calques(couches, tricycle, "fidju-sans-slogan-tricycle", x0, y0, False))
    fichiers["logo-fidju-icone.svg"] = icone(couches)
    for nom, texte in fichiers.items():
        (ICI / nom).write_text(texte, encoding="utf-8")
        print(f"{(ICI / nom).relative_to(RACINE)} : {len(texte.encode())} octets")
    print(json.dumps(choix, ensure_ascii=False, indent=1))
    print(json.dumps(infos))
    return {"mesures": mesures, "couleurs": choix, "tricycle": infos, "zt": zt, "cov": cov, "a": a}


# --------------------------------------------------------------------------- contrôle de fidélité

def rendre(svg: Path, sortie: Path, largeur: int | None = None, hauteur: int | None = None, fond: str | None = None):
    cmd = ["rsvg-convert", "-f", "png", "-o", str(sortie)]
    if largeur:
        cmd += ["-w", str(largeur)]
    if hauteur:
        cmd += ["-h", str(hauteur)]
    if fond:
        cmd += ["-b", fond]
    subprocess.run(cmd + [str(svg)], check=True)
    return Image.open(sortie)


def sur_fond(im: Image.Image, couleur) -> Image.Image:
    fond = Image.new("RGBA", im.size, tuple(couleur) + (255,))
    fond.alpha_composite(im.convert("RGBA"))
    return fond.convert("RGB")


def police(taille: int):
    for chemin in (RACINE / "site" / "fonts" / "outfit-latin-wght.woff2",
                   Path("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf")):
        try:
            return ImageFont.truetype(str(chemin), taille)
        except OSError:
            continue
    return ImageFont.load_default()


def planche(panneaux: list[tuple[str, Image.Image]], sortie: Path, zoom: int = 1):
    marge, titre = 16, 34
    ims = [im.resize((im.width * zoom, im.height * zoom), Image.NEAREST) for _, im in panneaux]
    lw = sum(i.width for i in ims) + marge * (len(ims) + 1)
    lh = max(i.height for i in ims) + titre + marge * 2
    p = Image.new("RGB", (lw, lh), (226, 228, 219))
    d = ImageDraw.Draw(p)
    x = marge
    f = police(20)
    for (nom, _), im in zip(panneaux, ims):
        d.text((x, marge), nom, fill=(20, 20, 20), font=f)
        p.paste(im, (x, marge + titre))
        x += im.width + marge
    p.save(sortie, optimize=True)


CLASSES = {"blanc": (254, 254, 254), "jaune": (254, 194, 9), "noir": (14, 14, 12), "vert": (10, 90, 38),
           "gris": (128, 128, 128)}


def classer(px: np.ndarray) -> np.ndarray:
    c = np.array(list(CLASSES.values()), float)
    lab_c = rgb2lab(c[None] / 255)[0]
    lab = rgb2lab(px / 255)
    return ((lab[..., None, :] - lab_c) ** 2).sum(-1).argmin(-1)


def ecarts_contour(ref: np.ndarray, vec: np.ndarray) -> tuple[float, float, list]:
    """Écart entre deux contours (masques binaires) : maximum, 99e centile et lieu du maximum."""
    def nettoyer(m):
        # Taches de moins de 4 px² de l'original (bruit JPEG classé dans une couleur) : ignorées.
        lab, n = ndi.label(m)
        tailles = ndi.sum(m, lab, range(1, n + 1))
        return np.isin(lab, 1 + np.flatnonzero(tailles >= 64))

    def bord(m):
        return m & ~ndi.binary_erosion(m)
    br, bv = bord(nettoyer(ref)), bord(nettoyer(vec))
    if not br.any() or not bv.any():
        return 0.0, 0.0, []
    c1 = ndi.distance_transform_edt(~bv)
    c2 = ndi.distance_transform_edt(~br)
    d = np.r_[c1[br], c2[bv]]
    carte = np.maximum(np.where(br, c1, 0), np.where(bv, c2, 0))
    y, x = np.unravel_index(carte.argmax(), carte.shape)
    return float(d.max()), float(np.percentile(d, 99)), [int(x), int(y)]


def controler(res: dict, dossier: Path):
    dossier.mkdir(parents=True, exist_ok=True)
    a = res["a"]
    zt = res["zt"]
    versions = {
        "complet": (ICI / "logo-fidju-complet.svg", CADRE_COMPLET),
        "sans-slogan": (ICI / "logo-fidju-sans-slogan.svg", CADRE_SANS_SLOGAN),
    }
    outils = {
        "potrace": subprocess.run(["potrace", "--version"], capture_output=True, text=True).stdout.split("\n")[0],
        "rsvg-convert": subprocess.run(["rsvg-convert", "--version"], capture_output=True, text=True).stdout.strip(),
        "vtracer": importlib.metadata.version("vtracer"),
        "numpy": np.__version__, "scipy": importlib.metadata.version("scipy"),
        "pillow": importlib.metadata.version("pillow"), "scikit-image": importlib.metadata.version("scikit-image"),
    }
    bilan = {"outils": outils, "couleurs": res["couleurs"], "mesures": res["mesures"], "tricycle": res["tricycle"],
             "tailles_octets": {p.name: p.stat().st_size for p in sorted(ICI.glob("*.svg"))}, "versions": {}}
    m = res["mesures"]
    for nom, (svg, cadre) in versions.items():
        x0, y0, x1, y1 = cadre
        lw, lh = x1 - x0, y1 - y0
        ref = a[y0:y1, x0:x1]
        rendu = rendre(svg, dossier / f"{nom}-rendu-1x.png", lw, lh)
        vec = np.asarray(sur_fond(rendu, (254, 254, 254))).astype(float)
        bilan["versions"][nom] = mesurer(ref, vec, zt["silhouette"][y0:y1, x0:x1], m, svg, dossier, nom)
        diff = carte_difference(ref, vec)
        planche([("original (JPEG)", Image.fromarray(ref.astype(np.uint8))),
                 ("vectoriel (SVG rendu)", Image.fromarray(vec.astype(np.uint8))),
                 ("différence", diff)], dossier / f"planche-{nom}.png")
        # Détails agrandis 4 fois : tricycle, jonction du J, slogan.
        details = {"tricycle": (785, 100, 1056, 352), "lettre-J": (640, 100, 800, 345),
                   "slogan": (430, 350, 760, 430), "lettre-F": (26, 101, 270, 338)}
        for dn, (dx0, dy0, dx1, dy1) in details.items():
            if dy0 >= y1 - 5:
                continue
            bx = (max(dx0, x0) - x0, max(dy0, y0) - y0, min(dx1, x1) - x0, min(dy1, y1) - y0)
            planche([("original", Image.fromarray(ref.astype(np.uint8)).crop(bx)),
                     ("vectoriel", Image.fromarray(vec.astype(np.uint8)).crop(bx)),
                     ("différence", diff.crop(bx))], dossier / f"detail-{nom}-{dn}.png", zoom=3)
        # Netteté : 32, 64, 512 et 2048 px de haut.
        for hauteur in (32, 64, 512, 2048):
            rendre(svg, dossier / f"{nom}-{hauteur}px.png", hauteur=hauteur)
    # Fonds : logo complet sur blanc, jaune et noir.
    svg = ICI / "logo-fidju-complet.svg"
    rendu = rendre(svg, dossier / "complet-rendu-2x.png", 2088, 748)
    fonds = []
    for nom, c in (("fond blanc", (255, 255, 255)), ("fond jaune #F6C21C", CHARTE["jaune"]), ("fond noir #141414", CHARTE["noir"])):
        im = sur_fond(rendu, c)
        im.save(dossier / f"complet-{nom.split()[1]}.png", optimize=True)
        fonds.append((nom, im.resize((1044, 374), Image.LANCZOS)))
    planche(fonds[:1] + fonds[1:2], dossier / "fonds-blanc-jaune.png")
    planche(fonds[2:], dossier / "fonds-noir.png")
    planche(fonds, dossier / "fonds.png")
    # Toit : détail agrandi sur jaune et noir.
    tx0, ty0, tx1, ty1 = (785 - 14) * 2, (100 - 93) * 2, (1056 - 14) * 2, (352 - 93) * 2
    planche([(n, im.crop((tx0 // 2, ty0 // 2, tx1 // 2, ty1 // 2))) for n, im in fonds], dossier / "fonds-tricycle.png", zoom=2)
    planche([(n, sur_fond(rendu, c).crop((tx0, ty0, tx1, ty1)))
             for n, c in (("fond jaune", CHARTE["jaune"]), ("fond noir", CHARTE["noir"]))], dossier / "fonds-tricycle-2x.png")
    # Icône : comparaison avec logo-fidju-icone.png.
    ref = np.asarray(Image.open(ICONE_PNG).convert("RGB")).astype(float)
    rendu = rendre(ICI / "logo-fidju-icone.svg", dossier / "icone-rendu-512.png", 512, 512)
    vec = np.asarray(sur_fond(rendu, (255, 255, 255))).astype(float)
    bilan["versions"]["icone"] = mesurer(ref, vec, np.zeros(ref.shape[:2], bool), m, ICI / "logo-fidju-icone.svg", dossier, "icone")
    planche([("icône PNG actuelle", Image.fromarray(ref.astype(np.uint8))),
             ("icône SVG rendue", Image.fromarray(vec.astype(np.uint8))),
             ("différence", carte_difference(ref, vec))], dossier / "planche-icone.png")
    for hauteur in (32, 64, 512, 2048):
        rendre(ICI / "logo-fidju-icone.svg", dossier / f"icone-{hauteur}px.png", hauteur=hauteur)
    nettete = []
    for nom in ("complet", "sans-slogan", "icone"):
        nettete.append([(f"{nom} {hh} px", Image.open(dossier / f"{nom}-{hh}px.png").convert("RGBA")) for hh in (32, 64, 512)])
    planche([(n, sur_fond(i, (255, 255, 255))) for n, i in nettete[0] + nettete[2]], dossier / "nettete-petites-tailles.png")
    (dossier / "controle.json").write_text(json.dumps(bilan, ensure_ascii=False, indent=1))
    print(json.dumps(bilan["versions"], ensure_ascii=False, indent=1))


def carte_difference(ref: np.ndarray, vec: np.ndarray) -> Image.Image:
    """Blanc : identique ; gris : écart léger ; rouge : la couleur dominante diffère."""
    de = deltaE_ciede2000(rgb2lab(ref / 255), rgb2lab(vec / 255))
    g = np.clip(255 - de * 12, 0, 255)
    img = np.stack([g, g, g], -1)
    autre = classer(ref) != classer(vec)
    img[autre] = (200, 30, 30)
    return Image.fromarray(img.astype(np.uint8))


def mesurer(ref, vec, zone_tricycle, mesures, svg: Path, dossier: Path, nom: str) -> dict:
    cr, cv = classer(ref), classer(vec)
    differe = cr != cv
    # Bande de bord : pixels à 1 px ou moins d'un changement de classe dans l'original.
    bord = np.zeros_like(differe)
    for axe in (0, 1):
        dd = np.diff(cr, axis=axe) != 0
        if axe == 0:
            bord[1:] |= dd
            bord[:-1] |= dd
        else:
            bord[:, 1:] |= dd
            bord[:, :-1] |= dd
    bord = ndi.binary_dilation(bord)
    de = deltaE_ciede2000(rgb2lab(ref / 255), rgb2lab(vec / 255))
    tri = ndi.binary_dilation(zone_tricycle, disque(2))
    aplats = ~tri
    out = {
        "pixels": int(differe.size),
        "classe_differe_pct": round(float(differe.mean() * 100), 2),
        "classe_differe_hors_bords_pct": round(float((differe & ~bord).mean() * 100), 3),
        "aplats_classe_differe_pct": round(float(differe[aplats].mean() * 100), 2),
        "aplats_classe_differe_hors_bords_pct": round(float((differe & ~bord)[aplats].mean() * 100), 3),
        "aplats_deltaE_moyen": round(float(de[aplats].mean()), 2),
        "aplats_deltaE_p99_hors_bords": round(float(np.percentile(de[aplats & ~bord], 99)), 2),
    }
    if tri.any():
        out.update({
            "tricycle_classe_differe_pct": round(float(differe[tri].mean() * 100), 2),
            "tricycle_classe_differe_hors_bords_pct": round(float((differe & ~bord)[tri].mean() * 100), 2),
            "tricycle_deltaE_moyen": round(float(de[tri].mean()), 2),
            "tricycle_deltaE_median": round(float(np.median(de[tri])), 2),
            "tricycle_deltaE_p95": round(float(np.percentile(de[tri], 95)), 2),
            "tricycle_pct_deltaE_sup_10": round(float((de[tri] > 10).mean() * 100), 2),
        })
    # Contours des aplats, mesurés à 4 fois la résolution : couvertures de l'original agrandies
    # (seuil 0,5) contre le SVG rendu à 4 fois (seuil 0,5 sur la même décomposition).
    h, w, _ = ref.shape
    grand = rendre(svg, dossier / f"{nom}-rendu-4x.png", w * 4, h * 4)
    vec4 = np.asarray(sur_fond(grand, (254, 254, 254))).astype(float)
    m = {k: v["mediane"] for k, v in mesures.items()}
    cref = couvertures(ref, m["fond"], m["jaune"], m["noir"], m["vert"])
    cvec = couvertures(vec4, m["fond"], m["jaune"], m["noir"], m["vert"])
    tri4 = np.asarray(Image.fromarray(tri).resize((w * 4, h * 4), Image.NEAREST))
    contours = {}
    for c in ("jaune", "noir", "vert"):
        r4 = (agrandir(cref[c], 4) >= 0.5) & ~tri4
        v4 = (cvec[c] >= 0.5) & ~tri4
        mx, p99, lieu = ecarts_contour(r4, v4)
        contours[c] = {"max_px": round(mx / 4, 2), "p99_px": round(p99 / 4, 2),
                       "lieu_du_max": [round(v / 4) for v in lieu]}
    if tri.any():
        # Contour extérieur de la lettre U : bande de 6 px de part et d'autre du bord de la silhouette.
        sil = zone_tricycle
        bande = ndi.binary_dilation(sil, disque(6)) & ~ndi.binary_erosion(sil, disque(6))
        bande4 = np.asarray(Image.fromarray(bande).resize((w * 4, h * 4), Image.NEAREST))
        r4 = (agrandir(cref["noir"], 4) >= 0.5) & bande4
        v4 = (cvec["noir"] >= 0.5) & bande4
        mx, p99, lieu = ecarts_contour(r4, v4)
        contours["noir, contour extérieur du U"] = {"max_px": round(mx / 4, 2), "p99_px": round(p99 / 4, 2),
                                                     "lieu_du_max": [round(v / 4) for v in lieu]}
    out["ecart_contour"] = contours
    return out


def verifier_svg(chemin: Path):
    """Refuse un SVG qui contiendrait un script, une image, une référence externe ou une métadonnée."""
    texte = chemin.read_text().replace('xmlns="http://www.w3.org/2000/svg"', "", 1)
    interdits = ["<script", "<image", "<foreignObject", "<style", "href=", "http:", "https:", "data:",
                 "<metadata", "<!--", "<?xml", "<!DOCTYPE", "potrace", "vtracer", "inkscape", "sodipodi",
                 "/home/", "/tmp/"]
    trouves = [i for i in interdits if i in texte]
    if re.search(r"\son\w+=", texte):
        trouves.append("attribut d'événement")
    if re.search(r"<svg[^>]*\b(width|height)=", texte):
        trouves.append("dimensions fixes sur <svg>")
    if re.search(r"url\((?!#)", texte):
        trouves.append("référence externe")
    if trouves:
        raise SystemExit(f"{chemin.name} : contenu interdit {trouves}")


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("--controle", type=Path, help="dossier des rendus et mesures de fidélité")
    args = parser.parse_args()
    for outil in ("potrace",) + (("rsvg-convert",) if args.controle else ()):
        if not shutil.which(outil):
            raise SystemExit(f"outil manquant : {outil}")
    with tempfile.TemporaryDirectory() as tmp:
        res = generer(Path(tmp))
    for nom in ("logo-fidju-complet.svg", "logo-fidju-sans-slogan.svg", "logo-fidju-icone.svg"):
        verifier_svg(ICI / nom)
    if args.controle:
        controler(res, args.controle)


if __name__ == "__main__":
    main()
