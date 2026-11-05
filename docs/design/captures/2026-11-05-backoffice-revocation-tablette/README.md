# Captures de la révocation d'une tablette

Story L1-TRK-01 (issue #123), ADR 0041 points 1 à 4, contrat 3.3.0 (`revokeTablet`, `Tablet.revokedAt`, `409 TABLET_REVOKED_NOT_ASSIGNABLE`). Branche `lot1/backoffice-revocation-tablette`. Bouton « Révoquer » sur la ligne d'une tablette, réservé au gestionnaire de flotte et à l'administrateur, confirmation dans un volet, aucune levée. Captures à 1280 × 800 (largeur minimale du back-office) et 1440 × 900, rendues en densité 2, dans la mise en page réelle (menu latéral, logo, en-tête).

| Fichier | État |
| --- | --- |
| `01-tablettes-bouton-revoquer-*.png` | Liste des tablettes, compte gestionnaire de flotte : « Révoquer » (lien, zone de 48 px) sur chaque tablette non révoquée, focus clavier sur celui de la tablette du DEMO-ZG-02 |
| `02-confirmation-revocation-*.png` | Volet « Révoquer la tablette » : rappel de la tablette ; effet (définitive, le serveur FIDJU refuse aussitôt les connexions de la tablette, plus d'association) ; dissociation à faire ensuite, appareil et données accessibles jusqu'à l'effacement, technicien d'ABI à prévenir ; « Ne pas révoquer » et « Révoquer définitivement » |
| `03-tablette-revoquee-annonce-*.png` | Révocation enregistrée (réponse 200 simulée) : annonce en haut de page (connexions refusées, effacement à demander au technicien d'ABI), badge « Révoquée » sous l'IMEI dans la liste des véhicules |
| `04-tablette-revoquee-liste-*.png` | Même état, liste des tablettes : badge « Révoquée » puis heure de la révocation (Africa/Dakar) en dessous, sous l'IMEI ; plus de « Révoquer » ; « Dissocier » reste ; focus sur « Modifier » de la ligne |
| `05-association-refusee-tablette-revoquee-*.png` | Association d'une tablette révoquée entre-temps sur un autre poste : réponse 409 `TABLET_REVOKED_NOT_ASSIGNABLE` simulée, message en clair qui prend le focus, choix du véhicule retiré, liste relue |

## Largeurs mesurées

Mesures dans Chromium avec les données des captures (une tablette libre, deux associées dont une révoquée) :

| Fenêtre | Tableau des tablettes (contenu / zone visible) | Tableau des véhicules |
| --- | --- | --- |
| 1280 px | 1202 px / 896 px : le tableau défile dans sa zone, la colonne d'actions fixée cache « Véhicule associé » sans défilement | 896 px / 896 px, badge « Révoquée » lisible en entier |
| 1440 px | 1202 px / 1056 px : la plaque du « Véhicule associé » se lit en entier à gauche de la colonne d'actions | 1056 px / 1056 px, badge lisible en entier |

Référence avant la révocation (branche `main`, sans lien « Révoquer ») : 1107 px de contenu pour 896 px visibles à 1280 px. Les 95 px d'écart viennent du lien « Révoquer » de la colonne d'actions ; le badge et l'heure, empilés sous l'IMEI, n'élargissent plus la colonne.

## Méthode

- Back-office construit en local (`ng build --configuration development`) avec une session simulée (rôle `FLEET_MANAGER`, « Gestionnaire Démo ») à la place de Keycloak, dans une copie hors du dépôt. Cette substitution n'est pas versionnée.
- API simulée par le navigateur de capture (Playwright, Chromium) avec des données fictives : véhicules `DEMO-ZG-01` à `DEMO-ZG-03`, tablettes d'IMEI `000000000000011`, `…22`, `…44`, numéros SIM de forme fictive (`+221 70 000 00 0x`), non vérifiés comme non attribués.
- Contrôle à 1280 et 1440 px : aucun défilement horizontal de la page (le tableau des tablettes défile dans sa propre zone, colonne d'actions fixée à droite).
