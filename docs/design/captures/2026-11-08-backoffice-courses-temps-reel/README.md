# Captures : liste « Courses » en mises à jour en direct

Story L1-RID-04 (issue #151), critère « Back-office, liste Courses » : mises à jour poussées par `/topic/fleet/rides` (PR #241 côté cœur), relecture toutes les 30 secondes en repli. Branche `lot1/backoffice-courses-temps-reel`. Captures dans la mise en page réelle (menu latéral, logo, en-tête), à 1280 px (largeur minimale du back-office, fenêtre 1280 × 900), en densité 2, Chromium en français (`fr-FR`), fuseau `Africa/Dakar`.

| Fichier | État |
| --- | --- |
| `01-courses-en-direct-1280.png` | Session STOMP ouverte : badge « En direct » (blanc sur vert) dans l'introduction, avec la phrase qui explique le mode. Deux messages `RIDE_STATUS_CHANGED` viennent d'être appliqués sans relecture : la course de 10:38 est passée de « Recherche d'un chauffeur » à « Acceptée » (chauffeur et véhicule affichés), et une course hélée de 10:41 est apparue en tête. Pas de note de suspension sous le résumé |
| `02-courses-repli-relecture-30s-1280.png` | Connexion coupée et nouvelles tentatives refusées, depuis plus de 5 s : badge « Relecture toutes les 30 s » (#6E5200 sur jaune clair) et phrase de la relecture périodique avec ses suspensions. La liste reste affichée ; le changement de mode est annoncé une fois par la zone polie (« Mises à jour en direct interrompues : la liste est relue toutes les 30 secondes. ») |

## Mesures dans Chromium

Aucun défilement horizontal de la page à 1280 px (`scrollWidth` 1280). Police Outfit sur les badges. Trame `CONNECT` reçue par le faux serveur avec l'en-tête `Authorization: Bearer` (jeton fictif), adresse `ws://localhost:4200/ws` sans paramètre. Console du navigateur : seulement le message du mode de développement d'Angular.

## Méthode

- Back-office construit en local (`ng build --configuration development`) avec une session simulée (« Opérateur Démo », rôle `OPERATOR`) à la place de Keycloak, dans une copie hors du dépôt. Cette substitution n'est pas versionnée.
- API et WebSocket simulés par le navigateur de capture (Playwright, Chromium, `routeWebSocket`) : le vrai client `@stomp/stompjs` du back-office parle à un faux serveur STOMP qui répond `CONNECTED` et pousse deux trames `MESSAGE` au format de `docs/api/websocket.md` (section 3.2). Pour le repli, le faux serveur ferme la connexion puis refuse les suivantes.
- Données fictives : lieux et clients suffixés « (démo) » ou « DÉMO », chauffeurs « Aliou Démo », « Fatou Démo » et « Modou Démo », plaques `DEMO-ZG-01` à `DEMO-ZG-03`, numéros `+221 77 000 00 0x`.
- Horloge du navigateur fixée au 8 novembre 2026, 10:42:05 (Dakar).
