# Captures : « Retour à l'accueil » après un refus 403 d'une liste ouverte

Issue #452 (ADR 0063, décision 6), partie 1. Branche `lot1/backoffice-refus-403-retour-accueil`. Captures à 1280 x 1100, densité 2, dans la mise en page réelle, rôle opérateur.

| Fichier | État |
| --- | --- |
| `01-courses-afficher-plus-refuse-403-1280x1100.png` | « Courses » : liste affichée, « Afficher plus » refusé (403) : message de refus, puis bouton « Retour à l'accueil »; ni « Réessayer » ni « Afficher plus » (il rejouerait la requête refusée) |
| `02-demandes-sans-chauffeur-afficher-plus-refuse-403-1280x1100.png` | « Demandes sans chauffeur » : même état, sans « Afficher plus » |

Le bouton mène à `/flotte`, accueil du rôle (même cible que « Accès refusé »). « Afficher plus » est masqué après un 403 (comme « Réessayer »), sur « Courses », « Demandes sans chauffeur » et « Non payées » ; 401 et 5xx inchangés. Hauteur mesurée du bouton : 48 px. Police Outfit chargée.

## Limites

- Données fictives (plaques `DEMO-ZG-0x`, clients « (démo) »). Horloge du poste.
- La relecture d'une liste vide de page (premier chargement refusé) avait déjà le bouton (#337) ; ces captures montrent le cas ajouté ici.

## Méthode

Back-office construit en local (`ng build --configuration development`) dans une copie hors du dépôt, avec une session simulée (rôle opérateur) à la place de Keycloak (substitution non versionnée). API simulée par interception des routes (Playwright) : première page 200 avec curseur, page suivante 403.
