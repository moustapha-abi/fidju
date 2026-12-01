# Captures : nom du chauffeur dans la liste des services

Story L1-DRV-01 (issue #107), branche `lot1/backoffice-nom-chauffeur-services`. Écran « Chauffeurs et services », rôle opérateur d'exploitation, page entière à 1280 px de large (échelle 2). Données fictives.

| Fichier | État |
| --- | --- |
| `01-nom-du-chauffeur-1280.png` | `listDrivers` répond : la colonne « Chauffeur » montre le nom ; le dernier service, dont le chauffeur est absent de la liste, garde son identifiant |
| `02-echec-listDrivers-identifiants-1280.png` | `listDrivers` répond 500 : la liste des services reste affichée avec les identifiants, message et « Réessayer » au-dessus du tableau (la liste « Chauffeurs » du bas montre aussi son propre échec, car la simulation refuse toute lecture de `listDrivers`) |
| `03-echec-listDrivers-401-se-reconnecter-1280.png` | `listDrivers` répond 401 : la liste des services reste affichée avec les identifiants, message et « Se reconnecter » au-dessus du tableau (la liste « Chauffeurs » du bas montre aussi son message de session expirée, car la simulation refuse toute lecture de `listDrivers`) |

## Méthode

Back-office servi en local (`ng serve`) avec une session simulée à la place de Keycloak (substitution temporaire, non versionnée) et une API simulée par Playwright (Chromium).
