# Captures de « Flotte en direct »

Story L1-TRK-01, partie 2b (issue #123), maquette 5, contrat 3.3.0 (`listLatestVehiclePositions`, `listZones`). Branche `lot1/backoffice-flotte-en-direct`. Page d'accueil du back-office : légende, carte de Ziguinchor avec la zone de service et un repère par tricycle qui a une position, liste des véhicules à côté. Captures à 1280 × 800 (largeur minimale du back-office) et 1440 × 900, rendues en densité 2, dans la mise en page réelle (menu latéral, logo, en-tête). Reprises après la relecture design (bandeau du fond de carte dans le cadre de la carte, légende au-dessus de la carte, introduction raccourcie, pastille grise du repère grisé, espaces insécables).

**État : fond de carte indisponible (non servi hors recette) ; captures nominales à refaire sur la recette.**

| Fichier | État |
| --- | --- |
| `01-flotte-en-direct-fond-de-carte-indisponible-*.png` | Ouverture de la page (compte opérateur) : légende (En course, Disponible, Grisé, Zone de service) au-dessus de la carte ; bandeau « Le fond de carte de Ziguinchor n'a pas pu être chargé » en haut du cadre de la carte ; carte cadrée sur la zone de service (contour vert en pointillé), tricycle 01 « En course » (pastille noire) et 02 « Disponible » (pastille verte), état écrit en clair à côté de chaque disque ; liste des trois véhicules (immatriculation, numéro, chauffeur, état, heure de la dernière position à Dakar et ancienneté) ; DEMO-ZG-03 hors service, « Aucun chauffeur en service », « Aucune position reçue », absent de la carte |
| `02-vehicule-choisi-tablette-silencieuse-fond-de-carte-indisponible-*.png` | DEMO-ZG-02 avec `silent` vrai (dernière position il y a 3 min), choisi au clavier dans la liste (Entrée) : ligne mise en avant et focus visible, carte centrée sur lui (zoom 15), repère grisé à pastille grise avec « Disponible » et « Tablette silencieuse » écrits en clair ; légende et bandeau visibles |

`silent` vrai est **simulé** dans la réponse de l'API : le cœur ne le produit pas encore (alerte « tablette silencieuse », L1-TRK-02).

## Mesures dans Chromium

| Fenêtre | Carte | Liste | Bas de la légende | Bas du bandeau | Bas de la carte | Défilement horizontal |
| --- | --- | --- | --- | --- | --- | --- |
| 1280 × 800 | 580 px | 336 px | 307 px | 407 px | 797 px | aucun |
| 1440 × 900 | 740 px | 336 px | 307 px | 387 px | 897 px | aucun |

Légende, bandeau du fond de carte et carte entière (attribution comprise) sont visibles sans défiler aux deux tailles.

## Fond de carte absent du poste de capture

Les tuiles et les glyphes de Ziguinchor (`/carte/`) ne sont servis que par la recette, qui n'est pas joignable depuis le poste de capture. La carte s'affiche donc sans les rues, sur la couleur de fond de la charte, avec le vrai bandeau de l'écran. Le nom de la zone est rendu avec la police de secours du navigateur (glyphes absents). Ce n'est pas l'aspect définitif de la carte.

## Méthode

- Back-office construit en local (`ng build --configuration development`) avec une session simulée (rôle `OPERATOR`, « Opérateur Démo ») à la place de Keycloak, dans une copie hors du dépôt. Cette substitution n'est pas versionnée.
- API simulée par le navigateur de capture (Playwright, Chromium) avec des données fictives : plaques `DEMO-ZG-01` à `DEMO-ZG-03`, chauffeurs « Aliou Démo » et « Fatou Démo », positions de démonstration dans Ziguinchor, zone de service « Zone de service (démo) » tracée grossièrement autour de la ville (pas la zone réelle de la recette).
- Horloge du navigateur fixée au 5 novembre 2026, 10:42:05 (Dakar), pour des anciennetés stables.
- Console du navigateur : seulement les 404 du fond de carte absent (tuiles et glyphes).
