# Outfit embarquée

Source unique : `site/fonts/outfit-latin-wght.woff2`, sous-ensemble latin variable
(axe `wght` de 100 à 900). Licence SIL Open Font License jointe dans `OFL.txt`,
copiée sans modification depuis `site/fonts/OFL.txt`.

Conversion effectuée avec Python 3, fonttools 4.61.1 et Brotli 1.2.1. Depuis la
racine du dépôt, dans un environnement Python disposant de ces outils :

```sh
python3 -m pip install 'fonttools[woff]==4.61.1' 'brotli==1.2.1'
python3 - <<'PY'
from fontTools.ttLib import TTFont
from fontTools.varLib.instancer import instantiateVariableFont

source = TTFont('site/fonts/outfit-latin-wght.woff2')
source.flavor = None  # Retire le conteneur WOFF2, conserve les contours TrueType.
for weight in (400, 500, 600, 700, 800):
    font = instantiateVariableFont(source, {'wght': weight}, inplace=False)
    path = f'mobile/shared/fonts/Outfit-{weight}.ttf'
    font.save(path)
    assert TTFont(path).getBestCmap() == source.getBestCmap()
print({c: ord(c) in source.getBestCmap() for c in 'ëñàéóŋ'})
PY
```

Les instances gardent les noms de l'instance par défaut du fichier variable
(« Outfit Thin », poids 100). Les noms sont donc corrigés, sans toucher aux
contours, par le script ci-dessous, lancé juste après la conversion : famille
`Outfit` pour 400 (Regular) et 700 (Bold), `Outfit Medium`, `Outfit SemiBold` et
`Outfit ExtraBold` pour les autres, famille typographique `Outfit`, noms
PostScript `Outfit-Regular`, `Outfit-Medium`, `Outfit-SemiBold`, `Outfit-Bold` et
`Outfit-ExtraBold`, bits gras et régulier de `OS/2` et `head` alignés. Contrôle
après coup : table `cmap`, glyphes et largeurs identiques aux fichiers d'avant la
correction.

```sh
python3 - <<'PY'
"""Renomme les cinq instances statiques d'Outfit (voir mobile/shared/fonts/README.md)."""
import sys
from fontTools.ttLib import TTFont

STYLES = {400: 'Regular', 500: 'Medium', 600: 'SemiBold', 700: 'Bold', 800: 'ExtraBold'}
VERSION = None

def renommer(path, weight):
    font = TTFont(path)
    style = STYLES[weight]
    ribbi = weight in (400, 700)  # Regular et Bold partagent la famille « Outfit »
    family = 'Outfit' if ribbi else f'Outfit {style}'
    legacy_style = style if ribbi else 'Regular'
    full = 'Outfit' if weight == 400 else f'Outfit {style}'
    postscript = f'Outfit-{style}'
    name = font['name']
    version = next(str(r) for r in name.names if r.nameID == 5)
    for record in list(name.names):
        if record.nameID in (1, 2, 3, 4, 6, 16, 17, 21, 22, 25):
            name.removeNames(nameID=record.nameID, platformID=record.platformID,
                             platEncID=record.platEncID, langID=record.langID)
    for platform, enc, lang in ((3, 1, 0x409), (1, 0, 0)):
        name.setName(family, 1, platform, enc, lang)
        name.setName(legacy_style, 2, platform, enc, lang)
        name.setName(f'{version};{postscript}', 3, platform, enc, lang)
        name.setName(full, 4, platform, enc, lang)
        name.setName(postscript, 6, platform, enc, lang)
        name.setName('Outfit', 16, platform, enc, lang)
        name.setName(style, 17, platform, enc, lang)
    os2, head = font['OS/2'], font['head']
    os2.usWeightClass = weight
    selection = os2.fsSelection & ~(1 | 32 | 64)  # italique, gras, régulier
    selection |= 32 if weight == 700 else (64 if weight == 400 else 0)
    os2.fsSelection = selection
    head.macStyle = 1 if weight == 700 else 0
    font.save(path)

for w in STYLES:
    renommer(f'mobile/shared/fonts/Outfit-{w}.ttf', w)
PY
```

Les cinq TTF sont des instances statiques du même dessin, pour que Flutter
sélectionne exactement les graisses 400, 500, 600, 700 et 800 déclarées dans
`pubspec.yaml`. Aucun glyphe n'a été ajouté ni remplacé. Le préfixe de famille
`packages/fidju_shared/Outfit` permet aux deux apps de charger ces assets du paquet.

Contrôle de la table Unicode (`cmap`), identique dans la source et les cinq TTF :

| Lettre wolof demandée | Point Unicode | Présente |
| --- | --- | --- |
| ë | U+00EB | oui |
| ñ | U+00F1 | oui |
| à | U+00E0 | oui |
| é | U+00E9 | oui |
| ó | U+00F3 | oui |
| ŋ | U+014B | **non** |

Lettres manquantes parmi celles demandées : **ŋ** (U+014B) et sa majuscule **Ŋ**
(U+014A), absentes aussi de la source. Elles ne servent qu'à écrire le wolof :
depuis l'ADR 0057 (français seul), aucun texte d'interface n'en a besoin, et
`docs/design/textes-wolof.md` (qui contient « kuuraŋ ») n'est plus tenu. Si une
nouvelle langue ou un nom propre en avait besoin, le glyphe de repli serait à
choisir avec l'agent `design`. Aucun glyphe n'est remplacé.

Repli : `Roboto` puis `sans-serif`. `Roboto` existe sur Android et pas sur iOS :
sur l'app passager sous iOS, un glyphe absent d'Outfit retombe donc sur la police
système (SF Pro). Aucun texte français n'est concerné (les lettres accentuées du
français sont dans Outfit).
