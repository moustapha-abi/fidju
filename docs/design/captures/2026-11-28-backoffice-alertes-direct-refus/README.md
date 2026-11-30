# Captures : alertes de « Flotte en direct » et « Véhicules et tablettes », direct fermé après un refus 401 ou 403 (issue #465)

Captures à 1280 px de large, densité 2, page entière, dans la mise en page réelle, avec le logo FIDJU.

| Fichier | État |
| --- | --- |
| `01-flotte-alertes-avant-1280.png` | « Flotte en direct » : lecture des alertes réussie (une tablette silencieuse fictive) |
| `02-flotte-alertes-refus-403-1280.png` | Lecture des alertes refusée (403) : panneaux « Tablettes silencieuses » et « Sorties de zone » en état de refus, « Retour à l'accueil » |
| `03-flotte-alertes-refus-401-1280.png` | Même état pour un 401 : « Se reconnecter » |
| `04-vehicules-entretiens-avant-1280.png` | « Véhicules et tablettes » : 2 entretiens dus fictifs |
| `05-vehicules-entretiens-refus-403-1280.png` | « Entretiens dus » refusé (403) : message de refus, sans « Réessayer » |
| `06-vehicules-entretiens-refus-401-1280.png` | Même état pour un 401 : « Se reconnecter » |

Le rendu de refus est inchangé par rapport à avant la correction ; ce que la correction ajoute n'est pas visible : l'abonnement à `/topic/alerts` (messages et suivi des sessions) est fermé et la mémoire des alertes reçues est vidée. Cela est prouvé par les tests (`fleet-alerts-store.spec.ts` et `maintenance-due-alerts.spec.ts`, « direct fermé à tout refus 401 ou 403 (#465) »), pas par les captures.

## Limites

- Données fictives (plaques `DEMO-ZG-0x`, « Chauffeur DÉMO n », session « Opérateur DÉMO »). Horloge du poste.
- Le fond de carte (fichier PMTiles de Ziguinchor) n'est pas servi dans la méthode de capture : l'avertissement « Le fond de carte… n'a pas pu être chargé » est attendu.
- La connexion temps réel est bloquée : la ligne du mode affiche « Connexion au direct… ».
- Sur « Flotte en direct », le refus est celui de la lecture des alertes seule (les positions sont lues) ; le magasin d'alertes sert aussi les panneaux « Sorties de zone » et « Alertes de sécurité », d'où leur état de refus.

## Méthode

Navigateur en locale `fr-FR`, fuseau `Africa/Dakar`. Back-office construit en local (`ng build --configuration development`) dans une copie hors du dépôt, avec une session simulée à la place de Keycloak (substitution non versionnée). API simulée par interception des routes (Playwright) : lecture des alertes 200, ou 401 ou 403 selon la capture. Police Outfit chargée.
