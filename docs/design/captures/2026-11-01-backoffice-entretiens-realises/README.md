# Captures de la section « Entretiens réalisés » du back-office

Story L1-FLT-02, partie 4 (issue #112), branche `lot1/backoffice-entretiens-realises`. Captures à 1280 × 800, largeur minimale du back-office, page « Véhicules et tablettes » défilée jusqu'à la section.

| Fichier | État |
| --- | --- |
| `01-historique-1280x800.png` | Historique de toute la flotte, du plus récent au plus ancien : date et heure de Dakar, véhicule, kilométrage, description sur plusieurs lignes, plan lié ou « Non planifié », rôle de l'auteur (sans nom) et heure d'enregistrement |
| `02-historique-vide-1280x800.png` | Filtre sur un véhicule sans entretien : état vide et aide |
| `03-volet-enregistrement-haut-1280x800.png` | Volet « Enregistrer un entretien réalisé » rempli, haut : véhicule (statut actuel affiché), date et heure de Dakar, kilométrage avec le dernier relevé connu, description et consigne de ne pas y inscrire d'information sur une personne |
| `04-volet-enregistrement-bas-1280x800.png` | Même volet, bas : plan d'entretien facultatif (plans actifs du véhicule), rappel que le statut du véhicule ne change pas, boutons |
| `05-erreur-kilometrage-1280x800.png` | Refus du serveur `422 ODOMETER_INVALID` : message sous le champ « Kilométrage », focus sur le champ refusé |
| `06-entretien-enregistre-1280x800.png` | Entretien enregistré : message de la section, véhicule resté « En entretien » avec le bouton « Modifier le véhicule », nouvelle ligne en tête de l'historique, plan recalculé au-dessus |

## Méthode

- Back-office servi en local (`ng serve`) avec une session simulée (rôle `FLEET_MANAGER`, nom « Gestionnaire Démo ») à la place de Keycloak, le temps des captures. Cette substitution n'est pas versionnée.
- API simulée par le navigateur de capture (Playwright, Chrome, langue française, fuseau `Africa/Dakar`) : véhicules, tablettes, plans d'entretien, historique et enregistrement des entretiens répondent avec des données fictives ; après l'enregistrement, le kilométrage du véhicule et l'échéance du plan lié sont recalculés comme le fait le cœur. Horloge fixée au 31 octobre 2026, 17 h 40, heure de Dakar.
- Données fictives : plaques `DEMO-ZG-01` à `DEMO-ZG-03`, natures et descriptions suffixées « (démo) ».
- Auteurs : comme le cœur fusionné (`MaintenanceRecord.Actor`), `recordedBy.displayName` vaut `null` pour tous les entretiens. La colonne « Enregistré par » montre donc le rôle seul (« Gestionnaire de flotte », « Administrateur »), en gras, avec l'heure d'enregistrement, exactement comme en recette. Aucune capture ne montre de nom d'auteur ni d'identifiant de compte.
- Captures 01, 03, 04, 05 et 06 refaites le 1er novembre 2026 après la revue de conformité (auteur sans nom, nouvelle aide du champ « Description ») ; capture 02 inchangée.
- Console du navigateur : aucune erreur de l'application ; seule la réponse 422 simulée de la capture 05 y est signalée par le navigateur.
