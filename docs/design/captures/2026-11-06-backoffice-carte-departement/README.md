# Captures de la carte étendue au département

**État : fond de carte indisponible (non servi hors recette) ; captures nominales à refaire sur la recette après déploiement.**

Story L1-TRK-04, partie 2 (issue #164). Branche `lot1/backoffice-carte-departement`. Vue commune des cartes du back-office (`MAP_VIEW`, `backoffice/src/app/pages/pricing-zones/zones/map-view.ts`) : ouverture inchangée sur Ziguinchor ville, déplacement dans l'emprise du fond de carte (12,34 à 12,67 N, −16,56 à −15,87 E), dézoom jusqu'au département entier. Captures à 1280 × 800 (largeur minimale du back-office), densité 2, locale `fr-FR`. Mise en page réelle (menu latéral avec logo) ; page défilée jusqu'à la carte, en-tête hors champ sur 01 et 02 ; volet ouvert sur l'écran « Courses », en-tête sous le voile sur 05.

| Fichier | État |
| --- | --- |
| `01-tarifs-et-zones-ouverture-1280x800.png` | « Tarifs et zones », compte gestionnaire de flotte, à l'ouverture : centre 12,57 N, −16,27 E, zoom 13. La vue tient dans la zone de démonstration : on n'en voit que les libellés. |
| `02-tarifs-et-zones-dezoom-maximal-1280x800.png` | Même écran, dézoomé au bouton « Dézoomer » jusqu'à ce qu'il se désactive : la zone de démonstration (la ville) n'est plus qu'un petit contour à l'ouest du centre ; la carte couvre le département. |
| `03-flotte-en-direct-ouverture-1280x800.png` | « Flotte en direct », compte opérateur, à l'ouverture : la carte se cadre sur la zone de service (comportement de L1-TRK-01, inchangé), zoom 11,98. |
| `04-flotte-en-direct-dezoom-maximal-1280x800.png` | Même écran, dézoomé au maximum de la même façon. |
| `05-nouvelle-course-dezoom-maximal-1280x800.png` | Volet « Nouvelle course » (écran « Courses »), carte dézoomée au maximum. Cette carte ne dessine pas les zones : elle n'affiche que la couleur de fond, et ce sont les mesures qui font la preuve. |

## Mesures dans Chromium (`getBounds` de MapLibre)

Département de Ziguinchor (relation OSM 5568936) : −16,54 à −15,89 E ; 12,36 à 12,65 N.

| Capture | Carte | Zoom effectif (= zoom minimal, bouton désactivé) | Longitudes visibles | Latitudes visibles | Département entier visible |
| --- | --- | --- | --- | --- | --- |
| 02, Tarifs et zones | 496 × 560 px | 8,981 | −16,560 à −15,870 E | 12,124 à 12,885 N | oui : 0,02° de marge à l'ouest et à l'est, 0,24° au nord et au sud |
| 04, Flotte en direct | 580 × 480 px | 9,207 | −16,560 à −15,870 E | 12,226 à 12,784 N | oui : 0,02° à l'ouest et à l'est, 0,13° au nord et au sud |
| 05, Nouvelle course | 416 × 280 px | 8,728 | −16,560 à −15,870 E | 12,278 à 12,732 N | oui : 0,02° à l'ouest et à l'est, 0,08° au nord et au sud |

Au dézoom maximal, une bande est visible au nord et au sud de l'emprise. Elle est couverte par les tuiles entières des zooms 8 à 10, qui couvrent 11,18 à 13,92 N au zoom 8, 11,87 à 13,24 N au zoom 9 et 12,21 à 12,90 N au zoom 10 (calcul des rangées de tuiles qui couvrent 12,34 à 12,67 N). En recette, elle affichera donc les rues. On ne peut pas s'y déplacer : la vue reste centrée verticalement sur l'emprise.

Sur les trois cartes, la largeur visible est exactement l'emprise du fond de carte : le dézoom s'arrête là, sans bande hors des tuiles servies. À l'ouverture, « Tarifs et zones » montre −16,291 à −16,249 E et 12,547 à 12,593 N (zoom 13, centre 12,57 N, −16,27 E).

## Fond de carte absent du poste de capture

Les tuiles et les glyphes (`/carte/`) ne sont servis que par la recette. Le poste de capture ne peut joindre ni la recette, ni la source Protomaps, ni l'image `fidju-carte` (accès refusés par le réseau du poste). Les cartes s'affichent donc sans les rues, sur la couleur de fond de la charte, avec le vrai bandeau « Le fond de carte de Ziguinchor n'a pas pu être chargé » de chaque écran. Les libellés sont rendus avec la police de secours du navigateur (glyphes absents). Ce n'est pas l'aspect définitif des cartes.

## Méthode

- Back-office construit en local (`ng build --configuration development`) avec une session simulée (« Gestionnaire Démo » pour « Tarifs et zones », « Opérateur Démo » pour les deux autres écrans) à la place de Keycloak, dans une copie hors du dépôt. Toujours dans cette copie, les cartes sont exposées à la page pour lire les mesures. Rien de cela n'est versionné.
- API simulée par le navigateur de capture (Playwright, Chromium) avec des données fictives :
  - zone « Zone de service (démo) », tracée grossièrement autour de la ville (pas la zone réelle de la recette) ;
  - plaques `DEMO-ZG-01` à `DEMO-ZG-03` ;
  - chauffeurs « Aliou Démo » et « Fatou Démo » ;
  - positions de démonstration dans Ziguinchor.

  Aucun contour du département n'est dessiné.
- Horloge du navigateur fixée au 6 novembre 2026, 10:00:05 (Dakar).
- Dézoom par clics sur le bouton « Dézoomer », jusqu'à sa désactivation.
- Console du navigateur : seulement les 404 du fond de carte absent (tuiles et glyphes) et les messages de rendu logiciel de WebGL.
