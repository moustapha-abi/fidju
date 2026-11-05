# Captures de la révocation d'une tablette

Story L1-TRK-01 (issue #123), ADR 0041 points 1 à 4, contrat 3.3.0 (`revokeTablet`, `Tablet.revokedAt`, `409 TABLET_REVOKED_NOT_ASSIGNABLE`). Branche `lot1/backoffice-revocation-tablette`. Bouton « Révoquer » sur la ligne d'une tablette, réservé au gestionnaire de flotte et à l'administrateur, confirmation dans un volet, aucune levée. Captures à 1280 × 800 (largeur minimale du back-office) et 1440 × 900, rendues en densité 2, dans la mise en page réelle (menu latéral, logo, en-tête).

| Fichier | État |
| --- | --- |
| `01-tablettes-bouton-revoquer-*.png` | Liste des tablettes, compte gestionnaire de flotte : « Révoquer » (lien, zone de 48 px) sur chaque tablette non révoquée, focus clavier sur celui de la tablette du DEMO-ZG-02 |
| `02-confirmation-revocation-*.png` | Volet « Révoquer la tablette » : rappel de la tablette, effet en une phrase (définitive, blocage immédiat, plus d'association, aucune levée), rappel de la dissociation et des gestes du technicien d'ABI ; « Ne pas révoquer » et « Révoquer définitivement » |
| `03-tablette-revoquee-annonce-*.png` | Révocation enregistrée (réponse 200 simulée) : annonce en haut de page, badge « Révoquée » à côté de l'IMEI dans la liste des véhicules |
| `04-tablette-revoquee-liste-*.png` | Même état, liste des tablettes : badge « Révoquée » sur une ligne et heure de la révocation (Africa/Dakar) sous l'IMEI ; plus de « Révoquer » ; « Dissocier » reste ; focus sur « Modifier » de la ligne |
| `05-association-refusee-tablette-revoquee-*.png` | Association d'une tablette révoquée entre-temps sur un autre poste : réponse 409 `TABLET_REVOKED_NOT_ASSIGNABLE` simulée, message en clair qui prend le focus, choix du véhicule retiré, liste relue |

## Méthode

- Back-office construit en local (`ng build --configuration development`) avec une session simulée (rôle `FLEET_MANAGER`, « Gestionnaire Démo ») à la place de Keycloak, dans une copie hors du dépôt. Cette substitution n'est pas versionnée.
- API simulée par le navigateur de capture (Playwright, Chromium) avec des données fictives : véhicules `DEMO-ZG-01` à `DEMO-ZG-03`, tablettes d'IMEI `000000000000011`, `…22`, `…44`, numéros SIM de la plage fictive `+221 70 000 00 0x`.
- Contrôle à 1280 et 1440 px : aucun défilement horizontal de la page (le tableau des tablettes défile dans sa propre zone, colonne d'actions fixée à droite).
