# Captures de « Flotte en direct »

Story L1-TRK-01, partie 2b (issue #123), maquette 5, contrat 3.3.0 (`listLatestVehiclePositions`, `listZones`). Branche `lot1/backoffice-flotte-en-direct`. Page d'accueil du back-office : carte de Ziguinchor avec la zone de service et un repère par tricycle qui a une position, liste des véhicules à côté. Captures à 1280 × 800 (largeur minimale du back-office) et 1440 × 900, rendues en densité 2, dans la mise en page réelle (menu latéral, logo, en-tête).

| Fichier | État |
| --- | --- |
| `01-flotte-en-direct-*.png` | Ouverture de la page (compte opérateur) : carte cadrée sur la zone de service (contour vert en pointillé), tricycle 01 « En course » (pastille noire) et 02 « Disponible » (pastille verte), état écrit en clair à côté de chaque disque ; liste des trois véhicules (immatriculation, numéro, chauffeur, état, heure de la dernière position à Dakar et ancienneté) ; DEMO-ZG-03 hors service, « Aucun chauffeur en service », « Aucune position reçue », absent de la carte |
| `02-vehicule-choisi-tablette-silencieuse-*.png` | DEMO-ZG-02 avec une alerte « tablette silencieuse » ouverte (`silent` vrai, dernière position il y a 3 min), choisi au clavier dans la liste (Entrée) : ligne mise en avant et focus visible, carte centrée sur lui (zoom 15), repère grisé avec « Disponible » et « Tablette silencieuse » écrits en clair |

## Largeurs mesurées

| Fenêtre | Carte | Liste | Défilement horizontal de la page |
| --- | --- | --- | --- |
| 1280 px | 580 px | 336 px | aucun |
| 1440 px | 740 px | 336 px | aucun |

## Fond de carte absent du poste de capture

Les tuiles et les glyphes de Ziguinchor (`/carte/`, servis par la recette) ne sont pas disponibles sur le poste de capture, et la recette n'y est pas joignable. La carte s'affiche donc sans les rues, sur la couleur de fond de la charte, et l'écran montre son vrai message « Le fond de carte de Ziguinchor n'a pas pu être chargé » sous la carte (visible en bas des captures). Le nom de la zone est rendu avec la police de secours du navigateur (glyphes absents). Ce n'est pas l'aspect définitif de la carte : à reprendre sur la recette une fois la partie cœur des routes livrée.

## Méthode

- Back-office construit en local (`ng build --configuration development`) avec une session simulée (rôle `OPERATOR`, « Opérateur Démo ») à la place de Keycloak, dans une copie hors du dépôt. Cette substitution n'est pas versionnée.
- API simulée par le navigateur de capture (Playwright, Chromium) avec des données fictives : plaques `DEMO-ZG-01` à `DEMO-ZG-03`, chauffeurs « Aliou Démo » et « Fatou Démo », positions de démonstration dans Ziguinchor, zone de service « Zone de service (démo) » tracée grossièrement autour de la ville (pas la zone réelle de la recette).
- Horloge du navigateur fixée au 5 novembre 2026, 10:42:05 (Dakar), pour des anciennetés stables.
- Console du navigateur : seulement les 404 du fond de carte absent (tuiles et glyphes).
