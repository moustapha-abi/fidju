# Captures de « Flotte en direct » : résumé des demandes sans chauffeur

Story L1-DSP-02 (issue #154), maquette 5 : le résumé « Demandes sans chauffeur » en tête de la colonne de droite de « Flotte en direct », pour l'opérateur seul. Branche `lot1/backoffice-flotte-demandes-sans-chauffeur`. Captures à 1280 × 800, densité 2, dans la mise en page réelle.

| Fichier | État |
| --- | --- |
| `01-operateur-3-demandes-1280x800.png` | Opérateur, 3 demandes : « 3 demandes en attente », « La plus ancienne attend depuis 1 h 15 min », bouton « Ouvrir les demandes sans chauffeur » |
| `02-operateur-aucune-demande-1280x800.png` | Opérateur, file vide : « Aucune demande en attente » |
| `03-operateur-acces-refuse-403-1280x800.png` | Opérateur, refus 403 : pastille « Relecture automatique suspendue », message d'erreur, relecture arrêtée |
| `04-gestionnaire-de-flotte-sans-panneau-1280x800.png` | Gestionnaire de flotte : pas de résumé, aucun appel à l'API des demandes |

## Limites de ces captures

- Le fond de carte (`/carte/`) et le direct (`/ws`) ne sont pas servis sur le poste de capture : la carte reste sur « Chargement de la carte… » avec le bandeau du fond de carte indisponible (WebGL absent du navigateur de capture), et la page est en relecture toutes les 5 s. Ce n'est pas l'aspect définitif de la carte.
- Les données sont fictives (plaques `DEMO-ZG-0x`, aucune donnée de client dans le résumé). Horloge fixée au 27 novembre 2026, 10:30 (Dakar).

## Méthode

Back-office construit en local (`ng build --configuration development`) dans une copie hors du dépôt, avec une session simulée (rôle choisi) à la place de Keycloak (substitution non versionnée). API simulée par interception des routes (Playwright, Chromium).
