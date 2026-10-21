# Back-end FIDJU

Cœur applicatif Spring Boot 3, monolithe modulaire (Spring Modulith). Squelette à créer par la story L0-04.

## Modules prévus (`sn.fidju`)

| Module | Rôle |
| --- | --- |
| `account` | Comptes, connexion par SMS, rôles |
| `pricing` | Zones, tarifs, estimation du prix |
| `ride` | Courses, cycle de statuts, événements de course |
| `dispatch` | Recherche et proposition aux chauffeurs, bascule opérateur |
| `tracking` | Positions GPS, géofences, alerte tablette silencieuse |
| `payment` | Espèces, Wave, Orange Money, webhooks |
| `driver` | Services, pointage, remises de caisse |
| `fleet` | Véhicules, tablettes |
| `safety` | Bouton d'alerte, notation, signalements |
| `notification` | Push FCM, SMS, gabarits FR et WO |

Règles : voir `CLAUDE.md` à la racine et `.claude/agents/backend.md`.
