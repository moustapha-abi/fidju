# Captures : « Retour à l'accueil » après un refus 403 d'une liste ouverte

Issue #452 (ADR 0063, décision 6), partie 1. Branche `lot1/backoffice-refus-403-retour-accueil`. Captures à 1280 x 800, densité 2, dans la mise en page réelle, rôle opérateur.

| Fichier | État |
| --- | --- |
| `01-courses-afficher-plus-refuse-403-1280x800.png` | « Courses » : liste affichée, « Afficher plus » refusé (403) : message de refus, puis bouton « Retour à l'accueil » (pas de « Réessayer ») |
| `02-demandes-sans-chauffeur-afficher-plus-refuse-403-1280x800.png` | « Demandes sans chauffeur » : même état |

Le bouton mène à `/flotte`, accueil du rôle (même cible que « Accès refusé »). Hauteur mesurée : 48 px. Police Outfit chargée.

## Limites

- Données fictives (plaques `DEMO-ZG-0x`, clients « (démo) »). Horloge du poste.
- La relecture d'une liste vide de page (premier chargement refusé) avait déjà le bouton (#337) ; ces captures montrent le cas ajouté ici.

## Méthode

Back-office construit en local (`ng build --configuration development`) dans une copie hors du dépôt, avec une session simulée (rôle opérateur) à la place de Keycloak (substitution non versionnée). API simulée par interception des routes (Playwright) : première page 200 avec curseur, page suivante 403.
