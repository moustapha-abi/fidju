# Captures : « Courses », direct fermé après un refus 401 ou 403 (issue #461)

Captures à 1280 px de large, densité 2, page entière, dans la mise en page réelle.

| Fichier | État |
| --- | --- |
| `01-courses-avant-afficher-plus-1280.png` | « Courses » : première page affichée (3 courses fictives), « Afficher plus » présent |
| `02-courses-afficher-plus-refuse-403-liste-videe-1280.png` | Après « Afficher plus » refusé (403) : liste vidée, état de refus avec « Retour à l'accueil », ni « Réessayer » ni « Afficher plus », indication « Relecture automatique suspendue ». L'abonnement à `/topic/fleet/rides` est fermé (vérifié par les tests : `listeners = 0`) |

## Limites

- Données fictives (plaques `DEMO-ZG-0x`, clients « Client DÉMO », session « (démo) », rôle opérateur). Horloge du poste.
- La connexion temps réel est bloquée dans la méthode de capture : la capture 01 affiche donc « Connexion au direct… » ; la fermeture de l'abonnement est prouvée par les tests unitaires, pas par la capture.
- Un 401 donne le même état avec « Se reconnecter » à la place de « Retour à l'accueil » (couvert par les tests).

## Méthode

Navigateur en locale `fr-FR`, fuseau `Africa/Dakar`. Back-office construit en local (`ng build --configuration development`) dans une copie hors du dépôt, avec une session simulée à la place de Keycloak (substitution non versionnée). API simulée par interception des routes (Playwright) : première page 200 avec curseur, page suivante 403. Police Outfit chargée.
