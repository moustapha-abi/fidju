# Captures : textes du mode en direct

Suites 6 et 7 de la relecture de la PR #480 (L1-RID-04, issue #151). Le badge du mode porte l'état et la cadence ; la phrase qui le suit ne répète plus la cadence. En direct, la phrase ne parle pas de relecture ; la relecture n'est expliquée qu'en mode relecture.

Captures à 1280 px (fenêtre 1280 × 900, densité 2, Chromium en `fr-FR`, fuseau `Africa/Dakar`), dans la mise en page réelle (menu latéral, logo FIDJU, en-tête). « Flotte en direct » est rognée au-dessus de la carte (fonds de carte non disponibles hors serveur).

| Fichier | État |
| --- | --- |
| `courses-direct-1280.png`, `courses-relecture-1280.png` | « Courses » |
| `detail-course-direct-1280.png`, `detail-course-relecture-1280.png` | Volet « Détail de la course » |
| `demandes-sans-chauffeur-direct-1280.png`, `demandes-sans-chauffeur-relecture-1280.png` | « Demandes sans chauffeur » |
| `flotte-en-direct-direct-1280.png`, `flotte-en-direct-relecture-1280.png` | « Flotte en direct » |

## Méthode

Back-office construit en local avec une session simulée (« Opérateur Démo », rôle `OPERATOR`) dans une copie hors du dépôt, API simulée par interception des routes, serveur STOMP simulé (`routeWebSocket`) pour le direct, connexion refusée pour la relecture. Données fictives (clients « DÉMO », lieux « (démo) », numéros `+221 77 000 00 0x`). Aucun défilement horizontal (`scrollWidth` 1280).
