# Captures des tablettes silencieuses sur « Flotte en direct »

Story L1-TRK-02, partie 2 (issue #202) : affichage au back-office des alertes `TABLET_SILENT` ouvertes ou prises en charge (`listAlerts`). Branche `lot1/backoffice-alertes-tablette-silencieuse`. Captures pleine page dans la mise en page réelle (menu latéral, logo, en-tête), à 1280 px (largeur minimale du back-office, fenêtre 1280 × 800) et 1440 px (fenêtre 1440 × 900), en densité 2, Chromium en français (`fr-FR`), fuseau `Africa/Dakar`. Compte opérateur.

**État : fond de carte indisponible (non servi hors recette) ; captures nominales à refaire sur la recette.**

| Fichier | État |
| --- | --- |
| `01-alerte-avec-position-choisie-*.png` | Une tablette silencieuse (DEMO-ZG-02, « À traiter ») : véhicule, chauffeur, « Alerte depuis 10:38:12 · il y a 3 min », « Dernière position connue : 10:36:40 ». Alerte choisie au clavier (Entrée) : ligne mise en avant, carte centrée sur la dernière position connue, cercle de l'alerte en contour noir plein sous le repère grisé du tricycle |
| `02-alerte-sans-position-*.png` | Deux alertes : DEMO-ZG-03 sans position (« Dernière position inconnue », focus clavier, rien sur la carte) et DEMO-ZG-02 avec sa dernière position connue, dessinée par un cercle en pointillé et l'étiquette « Dernière position connue » |
| `03-aucune-tablette-silencieuse-*.png` | Aucune alerte : état vide « Aucune tablette silencieuse » |

## Mesures dans Chromium

| Capture | Panneau (largeur) | Hauteur d'une ligne d'alerte | Défilement horizontal |
| --- | --- | --- | --- |
| 01, 1280 et 1440 | 336 px | 135 px | aucun |
| 02, 1280 et 1440 | 336 px | 135 px | aucun |
| 03, 1280 et 1440 | 336 px | sans objet | aucun |

Une seule requête `GET /api/v1/alerts?limit=100&status=OPEN&status=ACKNOWLEDGED&type=TABLET_SILENT` par lecture, aucune requête par alerte. Le script vérifie qu'aucun numéro de téléphone n'apparaît dans la page.

## Fond de carte absent du poste de capture

Les tuiles et les glyphes de Ziguinchor (`/carte/`) ne sont servis que par la recette. La carte s'affiche donc sans les rues, sur la couleur de fond de la charte, avec le vrai bandeau de l'écran ; le nom de la zone est rendu avec la police de secours du navigateur. Ce n'est pas l'aspect définitif de la carte.

## Méthode

- Back-office construit en local (`ng build --configuration development`) avec une session simulée (rôle `OPERATOR`, « Opérateur Démo ») à la place de Keycloak, dans une copie hors du dépôt, servie par un serveur local. Cette substitution n'est pas versionnée.
- API simulée par le navigateur de capture (Playwright, Chromium) avec des données fictives : plaques `DEMO-ZG-01` à `DEMO-ZG-03`, chauffeurs « Aliou DÉMO », « Fatou DÉMO », « Moussa DÉMO », positions de démonstration dans Ziguinchor, zone « Zone de service (démo) » tracée grossièrement autour de la ville. `silent` et les alertes sont simulés dans les réponses.
- Horloge du navigateur fixée au 6 novembre 2026, 10:42:05 (Dakar).
- Console du navigateur : seulement les 404 du fond de carte absent (tuiles et glyphes) et les messages de rendu logiciel de WebGL.
