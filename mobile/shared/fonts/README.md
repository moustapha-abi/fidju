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

Lettre manquante parmi celles demandées : **ŋ**. Le repli existant `Roboto`, puis
`sans-serif` et le système est conservé ; aucun remplacement de lettre n'est fait.
La couverture de `ŋ` dans Outfit reste à traiter avec l'agent design.
