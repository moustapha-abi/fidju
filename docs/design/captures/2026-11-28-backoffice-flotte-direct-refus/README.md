# Captures : « Flotte en direct », direct fermé après un refus 401 ou 403 (issue #463)

Captures à 1280 px de large, densité 2, page entière, dans la mise en page réelle, avec le logo FIDJU.

| Fichier | État |
| --- | --- |
| `01-flotte-avant-liste-1280.png` | « Flotte en direct » : 3 tricycles fictifs affichés sur la carte et dans la liste |
| `02-flotte-refuse-403-retour-accueil-1280.png` | Relecture automatique refusée (403) : liste et repères effacés, message de refus, « Retour à l'accueil », sans « Réessayer », « Relecture automatique suspendue » |
| `03-flotte-refuse-401-se-reconnecter-1280.png` | Même état pour un 401 : « Se reconnecter » à la place de « Retour à l'accueil » |

Le rendu de refus est inchangé par rapport à avant la correction ; ce que la correction ajoute n'est pas visible : l'abonnement à `/topic/fleet/positions` (messages et suivi des sessions) est fermé et les positions gardées sont vidées. Cela est prouvé par les tests (`live-fleet.spec.ts`, « direct fermé à tout refus 401 ou 403 (#463) »), pas par les captures.

## Limites

- Données fictives (plaques `DEMO-ZG-0x`, « Chauffeur DÉMO n », session « Opérateur DÉMO », rôle opérateur). Horloge du poste.
- Le fond de carte (fichier PMTiles de Ziguinchor) n'est pas servi dans la méthode de capture : l'avertissement « Le fond de carte… n'a pas pu être chargé » est attendu, la zone de service et les repères restent dessinés.
- La connexion temps réel est bloquée : la ligne du mode affiche « Connexion au direct… » avant le refus.

## Méthode

Navigateur en locale `fr-FR`, fuseau `Africa/Dakar`. Back-office construit en local (`ng build --configuration development`) dans une copie hors du dépôt, avec une session simulée à la place de Keycloak (substitution non versionnée). API simulée par interception des routes (Playwright) : lecture des positions 200, puis 401 ou 403 à la relecture automatique suivante. Police Outfit chargée.
