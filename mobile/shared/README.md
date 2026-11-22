# fidju_shared

Paquet Dart commun aux apps passager et chauffeur, utilisé par dépendance de chemin (`path: ../shared`) :

- `FidjuColors` et `FidjuTheme` : charte graphique (jaune `#F6C21C`, noir `#141414`, vert `#1B7A2E`, police Outfit avec repli) ;
- `WolofFallbackLocalizations` : textes du framework Flutter repris en français quand l'app est en wolof.

Le socle de l'issue #281 expose aussi `FidjuSpacing`, `FidjuRadii`,
`FidjuTypography`, `FidjuLogo`, `FidjuButton`, `FidjuTextField`, `OfflineBanner`,
`StatusBanner` et `LoadingState`. Il ne porte aucun écran d'app, état ni traduction.
Tous les libellés viennent de l'appelant, y compris le texte accessible du logo
(`FIDJU` ou `FIDJU. Petit prix, grand confort !`). Un bouton désactivé exige
une raison visible fournie par l'appelant.

Les composants utilisent les dimensions « tablette » (zones tactiles de 64 dp,
boutons de 72 dp, champs de 64 dp) quand le thème impose le profil `large`
(`FidjuTheme.light(tablet: true)`, `FidjuLayoutProfile`) : c'est le cas de l'app
chauffeur, sur téléphone en portrait (ADR 0056 et 0058). Sans profil imposé, elles
se règlent sur l'écran : dès que le petit côté fait 600 dp. Pour le reste des textes d'un écran, utiliser
`FidjuTheme.light(tablet: true)` ou `FidjuTypography.of(context)` ; les rôles
`displayLarge`, `headlineLarge`, `titleLarge`, `labelLarge`, `bodyLarge`,
`bodyMedium` et `bodySmall` correspondent respectivement au montant, titre,
bandeau, bouton, texte courant, texte courant compact et texte secondaire.
Les hauteurs de boutons (60/72 dp) et de champs (56/64 dp) sont des minimums :
les libellés peuvent prendre plusieurs lignes et agrandir le composant à 130 %.

Le bouton `link` est un texte souligné sans fond, sur une zone tactile de 48 dp
(64 dp en tablette) : à poser sur un fond clair. Les composants sont destinés aux
surfaces claires du thème. Les bandeaux et les
boutons définissent leurs propres fonds. Le chargement pose son anneau jaune sur
un disque noir pour conserver un contraste graphique AA sur fond clair.

`FidjuLogo.width` désigne la largeur du PNG, hors zone de protection ; une valeur
inférieure à la taille minimale de la charte est relevée à cette taille. Réserver
aussi cette marge autour de l'image : un quart de la hauteur des lettres sans
slogan (pour le complet : hauteur de référence 247/1044 de sa largeur).
Le logo sans slogan fait au moins 32 dp de haut, le complet au moins 240 dp de
large et l'icône au moins 32 dp de côté. Choisir l'icône si l'espace disponible
ne suffit pas. Chaque variante repose sur une plaque blanche, de rayon 14 dp
(sans slogan et icône) ou 24 dp (complet), également invisible sur fond blanc.
Source des logos : `docs/design/logo/`. Les trois PNG de `assets/logo/` en sont une
copie à l'identique : ne pas les modifier ici.

**Raison d'un bouton désactivé : affichage provisoire, à reprendre.** La charte
(sections 4 et 5) place cette ligne juste au-dessus du bouton, en 16,5 px à 600,
avec une icône, et la passe au vert avec une coche quand la condition est remplie.
Le composant l'affiche encore sous le bouton, en 12,5 px : c'est provisoire. La
variante de la charte viendra avec le contrôle avant service.

Voir [fonts/README.md](fonts/README.md) pour la conversion reproductible, la
licence et la couverture des lettres : **ë, ñ, à, é, ó présents ; ŋ et Ŋ absents**
(sans objet en français seul, ADR 0057), avec le repli existant conservé.

Le dossier `lib/src/session/` porte la session et les jetons (stockage sécurisé, renouvellement, garde de session) : voir `../README.md`, section « Session et jetons ».

La galerie est exclusivement dans `test/`. Pour régénérer les captures de revue
(passager 390 × 844 et chauffeur 360 × 800 avec le profil `large`, à 100 % et 130 %, sans dépendance de production) :

```sh
flutter test --update-goldens --dart-define=FIDJU_CAPTURE=true test/fidju_gallery_test.dart
```

Les captures sont rangées dans
`docs/design/captures/2026-11-22-mobile-socle-charte/`. Les libellés de démonstration
sont français ; cette galerie de composants ne modifie aucun écran d'app.

Vérifications : `flutter pub get`, `flutter analyze`, `flutter test`. Voir `../README.md`.
