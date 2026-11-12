# Captures : alertes de sécurité dans « Flotte en direct »

Story L1-SAF-01 (issue #291), partie 3a : bandeau « Alertes de sécurité » de « Flotte en direct » (réception par `/topic/alerts` et `listAlerts`, présentation, accusé de réception par `acknowledgeAlert`). Branche `lot1/backoffice-alerte-securite`. Captures dans la mise en page réelle (menu latéral, logo, en-tête), fenêtre 1280 × 800, densité 2, Chromium en français (`fr-FR`), fuseau `Africa/Dakar`.

| Fichier | État |
| --- | --- |
| `01-alerte-recue-en-direct-1280.png` | Opérateur : `ALERT_RAISED` d'une alerte `SAFETY` reçu par la session STOMP (déclenchée par la passagère « Aminata »), carte rouge « À accuser » en tête de l'écran avec auteur, passager, chauffeur, heure de déclenchement, position relevée et ses trois actions ; focus clavier (liseré blanc) sur « Accuser réception ». Le panneau « Tablettes silencieuses » reste dessous, en jaune |
| `02-accuse-de-reception-saisie-1280.png` | Volet « Accuser réception de l'alerte de sécurité » : effet de l'accusé (arrête l'escalade par SMS), commentaire facultatif saisi, consigne sous le champ « Ne notez aucun détail médical. », compteur, « Accuser réception » |
| `03-alerte-accusee-1280.png` | Après l'accusé : carte blanche cerclée de rouge, « Réception accusée », heure et rôle de l'auteur, commentaire ; focus sur la carte |
| `04-sms-escalade-envoye-1280.png` | Gestionnaire de flotte (session « Gestionnaire Démo ») : `ALERT_UPDATED` d'escalade (statut inchangé) reçu : « SMS d'escalade envoyé à 10:41:00 » sur l'alerte à accuser ; les deux cartes gardent leur hauteur propre ; à droite, une alerte déclenchée par un chauffeur, escaladée puis accusée. L'alerte choisie (« Voir sur la carte ») a le contour noir |
| `06-repere-rouge-sur-la-carte-1280x1400.png` | Fenêtre 1280 × 1400 : « Voir sur la carte » activé, alerte choisie. Repère rouge (cercle plein, point central, anneau blanc puis noir de sélection) avec l'étiquette « Alerte de sécurité » en rouge `#B42318` sur blanc, lisible, à côté du repère du tricycle « 02 » (position du tricycle différente de celle de l'alerte) |
| `05-support-sans-bouton-1280.png` | Support client : les alertes sont visibles, sans « Accuser réception » (le contrat le réserve à l'opérateur, au gestionnaire et à l'administrateur) |

## Mesures dans Chromium

Aucun défilement horizontal de la page à 1280 px (`scrollWidth` 1280). Aucune clé de traduction brute. Aucun numéro de téléphone dans la page, bien que le faux serveur en pousse un dans `passenger.phoneNumber` (exemple de `websocket.md`). Zone d'annonce `aria-live="assertive"` : « Alertes de sécurité : alerte de sécurité de DEMO-ZG-02, déclenchée par le passager. » Requêtes : `GET /api/v1/alerts?limit=100&status=OPEN&status=ACKNOWLEDGED&type=TABLET_SILENT&type=SAFETY` (lecture, resynchronisation, relecture après l'accusé), `POST /api/v1/alerts/{alertId}/acknowledge` avec le commentaire. Console : seulement le 404 du fond de carte et des messages de rendu logiciel de WebGL.

## Points à noter pour la relecture design

- À 1280 × 800, avec une alerte, la carte commence sous la ligne de 800 px : le bandeau prend la place de sa priorité. Le repère rouge est montré par la capture 06 (fenêtre 1280 × 1400) ; « Voir sur la carte » centre la carte.
- Le fond de carte (`/carte/`, tuiles PMTiles) n'est servi qu'en recette et n'a pas été simulé : la carte s'affiche sans les rues, avec le bandeau « fond de carte non chargé » de l'écran réel.

## Méthode

- Back-office construit en local (`ng build --configuration development`) avec une session simulée à la place de Keycloak, dans une copie hors du dépôt. Cette substitution n'est pas versionnée.
- API et WebSocket simulés par le navigateur de capture (Playwright, Chromium, `routeWebSocket`) : le vrai client `@stomp/stompjs` parle à un faux serveur STOMP. Données fictives : plaques `DEMO-ZG-01` à `DEMO-ZG-03`, personnes « Démo », positions de test dans Ziguinchor, commentaires suffixés « (démo) ».
- Horloge du navigateur fixée au 12 novembre 2026, 10:42:05 (Dakar).
