# Captures de « Flotte en direct » : résumé des demandes sans chauffeur

Story L1-DSP-02 (issue #154), maquette 5 : le résumé « Demandes sans chauffeur » en tête de la colonne de droite de « Flotte en direct », pour l'opérateur seul. Branche `lot1/backoffice-flotte-demandes-sans-chauffeur`. Captures à 1280 × 800, densité 2, dans la mise en page réelle.

| Fichier | État |
| --- | --- |
| `01-operateur-3-demandes-1280x800.png` | Opérateur, 3 demandes : « 3 demandes en attente », « La plus ancienne attend depuis 1 h 15 min », bouton « Ouvrir les demandes sans chauffeur » |
| `02-operateur-aucune-demande-1280x800.png` | Opérateur, file vide : « Aucune demande en attente » |
| `03-operateur-acces-refuse-403-1280x800.png` | Opérateur, refus 403 : pastille « Relecture automatique suspendue », message d'erreur, relecture arrêtée |
| `04-gestionnaire-de-flotte-sans-panneau-1280x800.png` | Gestionnaire de flotte : pas de résumé, aucun appel à l'API des demandes |

## Limites de ces captures

- Le fond de carte de la recette (`/carte/ziguinchor.pmtiles`) n'est pas joignable depuis le poste de capture : la carte est rendue (WebGL logiciel) sur un fichier PMTiles vide, c'est-à-dire sur le fond uni de la charte, sans les rues. La zone de service et les tricycles simulés sont dessinés ; aucun bandeau d'erreur ni indicateur de chargement. Les rues ne sont pas montrées.
- Les données sont fictives (plaques `DEMO-ZG-0x`, aucune donnée de client dans le résumé). Horloge fixée au 27 novembre 2026, 10:30 (Dakar). Le direct (`/ws`) est simulé par une connexion STOMP qui accepte la connexion, sans message poussé : la page est « En direct ».

## Méthode

Back-office construit en local (`ng build --configuration development`) dans une copie hors du dépôt, avec une session simulée (rôle choisi) à la place de Keycloak (substitution non versionnée). API simulée par interception des routes (Playwright, Chromium lancé avec le rendu logiciel `--use-angle=swiftshader`).
