# Captures de l'import d'un contour

**État : fond de carte indisponible (non servi hors recette) ; contours fictifs.**

Story L1-TRK-04, partie 3 (issue #164). Branche `lot1/backoffice-import-contour`. Volet « Nouvelle zone » de l'écran « Tarifs et zones », compte gestionnaire de flotte. Captures à 1280 × 800 (largeur minimale du back-office), densité 2, locale `fr-FR`. Mise en page réelle (menu latéral avec logo) ; page défilée jusqu'au bloc d'import, la carte restant fixée en haut.

| Fichier | État |
| --- | --- |
| `01-import-reussi-1280x800.png` | Import de `contour-ville-fictif.geojson` (58 sommets, sous le seuil de 300) : le contour remplace le tracé, la carte se cadre sur lui, la liste compte 58 sommets, message de succès en vert. |
| `02-proposition-simplification-1280x800.png` | Import de `contour-departement-fictif.geojson` (1 850 sommets) : proposition de simplification, focus sur la proposition. Contour simplifié à 456 sommets, écart maximal réel 25,0 m. Le tracé précédent (58 sommets) reste affiché tant que le gestionnaire n'a pas répondu. |
| `03-simplification-acceptee-1280x800.png` | « Importer le contour simplifié » : 456 sommets, carte cadrée sur le contour. Les poignées de 48 px se chevauchent à cette échelle (limite déjà notée dans le contexte de L1-TRK-04). |
| `04-refus-multipolygone-1280x800.png` | Import de `contour-multipolygone-fictif.geojson` : refus en rouge, tracé inchangé (456 sommets). |

Le contour de 1 850 points est une forme générée avec des ondulations fines : il se simplifie moins que le contour OpenStreetMap du département (341 sommets à 25 m d'après le backlog). Les chiffres affichés sont ceux calculés par le back-office pour ce fichier fictif.

## Fond de carte absent du poste de capture

Comme pour les captures de la partie 2 (`2026-11-06-backoffice-carte-departement/`), les tuiles et les glyphes (`/carte/`) ne sont servis que par la recette, injoignable depuis le poste de capture. La carte s'affiche sans les rues, sur la couleur de fond de la charte, avec le vrai bandeau « Le fond de carte de Ziguinchor n'a pas pu être chargé ».

## Méthode

- Back-office construit en local (`ng build --configuration development`) avec une session simulée (« Gestionnaire Démo ») à la place de Keycloak, dans une copie hors du dépôt. Rien de cela n'est versionné.
- API simulée par le navigateur de capture (Playwright, Chromium) : une zone « Zone de service (démo) » (carré grossier autour de la ville), tarif de 500 FCFA. Aucune requête autre que `GET` n'a été émise pendant les quatre imports : rien n'est envoyé avant « Enregistrer la zone ».
- Fichiers choisis par le sélecteur de fichiers ouvert par « Importer un contour ». Contours fictifs générés (formes étoilées autour de Ziguinchor), aucune limite réelle.
- Horloge du navigateur fixée au 6 novembre 2026, 10:00:05 (Dakar).
