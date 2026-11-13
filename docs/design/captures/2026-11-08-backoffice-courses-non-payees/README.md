# Captures : « Courses » › « Non payées »

Story L1-PAY-02, partie 2 de l'issue #268 : liste « Courses non payées » du back-office sur `listUnpaidRides` (cœur en PR #269). Branche `lot1/backoffice-courses-non-payees`. Captures dans la mise en page réelle (menu latéral, logo FIDJU, en-tête), fenêtre 1280 × 800 (largeur minimale du back-office), densité 2, Chromium en français (`fr-FR`), fuseau `Africa/Dakar`, rôle « Gestionnaire de flotte ».

| Fichier | État |
| --- | --- |
| `01-courses-non-payees-liste-1280.png` | Onglet « Non payées » actif (jaune), compteur 3 à côté du titre, résumé de lecture et « Actualiser ». Filtres « Délai » et « Mode choisi ». Trois courses terminées, de la plus ancienne fin de course à la plus récente : espèces sans tentative, délai dépassé (service fermé) ; Wave refusé ; Wave en attente, montant dû après réduction (400 FCFA). Colonne « Chauffeur » en tiret : le cœur sert aujourd'hui `ride.driver` à `null` |
| `02-courses-non-payees-vide-1280.png` | Liste vide : « Aucune course terminée non payée. » (vert clair), compteur 0 |
| `03-courses-non-payees-erreur-reseau-1280.png` | Serveur injoignable : message d'erreur et bouton « Réessayer » |

## Mesures dans Chromium

Aucun défilement horizontal de la page à 1280 px (`scrollWidth` 1280). Police Outfit. Le client (nom, numéro) et le motif d'écart, présents dans la réponse simulée, n'apparaissent pas dans le texte de la page. Console du navigateur : message du mode de développement d'Angular, et l'échec réseau volontaire de la capture 03.

## Méthode

- Back-office construit en local (`ng build --configuration development`) avec une session simulée (« Gestionnaire Démo », rôle `FLEET_MANAGER`) à la place de Keycloak, dans une copie hors du dépôt. Cette substitution n'est pas versionnée.
- Réponses de `GET /api/v1/payments/unpaid-rides` simulées par le navigateur de capture (Playwright, Chromium), au format `UnpaidRidePage` du contrat ; refus de connexion pour la capture 03.
- Données fictives : plaques `DEMO-ZG-01` à `DEMO-ZG-03`, client « Client DÉMO » (non affiché), numéros `+221 77 000 00 0x` (non affichés).
- Horloge du navigateur fixée au 8 novembre 2026, 10:42:05 (Dakar).
