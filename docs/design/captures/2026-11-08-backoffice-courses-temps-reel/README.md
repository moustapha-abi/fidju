# Captures : liste « Courses » en mises à jour en direct

Story L1-RID-04 (issue #151), critère « Back-office, liste Courses » : mises à jour poussées par `/topic/fleet/rides` (PR #241 côté cœur, fusionnée), relecture toutes les 30 secondes en repli. Branche `lot1/backoffice-courses-temps-reel`. Captures dans la mise en page réelle (menu latéral, logo, en-tête), à 1280 px (largeur minimale du back-office, fenêtre 1280 × 900), en densité 2, Chromium en français (`fr-FR`), fuseau `Africa/Dakar`.

| Fichier | État |
| --- | --- |
| `01-courses-en-direct-1280.png` | Session STOMP ouverte : sous l'introduction, ligne du mode avec le badge « En direct » (blanc sur vert) et sa phrase. Deux messages `RIDE_STATUS_CHANGED` viennent d'être appliqués sans relecture : la course de 10:38 est passée de « Recherche d'un chauffeur » à « Acceptée » (chauffeur et véhicule affichés), et une course hélée de 10:41 est apparue en tête. Pas de note de suspension sous le résumé |
| `02-courses-repli-relecture-30s-1280.png` | Connexion coupée et nouvelles tentatives refusées, depuis plus de 5 s : badge « Relecture toutes les 30 s » (#6E5200 sur jaune clair) et phrase « Le direct est indisponible : … » avec les suspensions de la relecture. La liste reste affichée ; le changement de mode est annoncé une fois par la zone polie (« Mises à jour en direct interrompues : la liste est relue toutes les 30 secondes. ») |
| `03-courses-connexion-au-direct-1280.png` | Ouverture de la page, première connexion en cours (le faux serveur retient sa réponse `CONNECTED`) : badge neutre « Connexion au direct… » (noir sur blanc, contour noir), suivi de la phrase du repli, la relecture restant active en attendant. Liste lue par REST, course de 10:38 encore « Recherche d'un chauffeur » |

Captures 01 et 02 refaites après les relectures design et conformité de la branche : badge sorti du paragraphe d'introduction (ligne du mode `p.page-mode`), nouveaux textes du mode en direct et du repli. Capture 03 ajoutée pour l'état d'attente.

## Mesures dans Chromium

Aucun défilement horizontal de la page à 1280 px (`scrollWidth` 1280). Police Outfit sur les badges. Trame `CONNECT` reçue par le faux serveur avec l'en-tête `Authorization: Bearer` (jeton fictif), adresse `ws://localhost:4200/ws` sans paramètre. Console du navigateur : seulement le message du mode de développement d'Angular.

## Méthode

- Back-office construit en local (`ng build --configuration development`) avec une session simulée (« Opérateur Démo », rôle `OPERATOR`) à la place de Keycloak, dans une copie hors du dépôt. Cette substitution n'est pas versionnée.
- API et WebSocket simulés par le navigateur de capture (Playwright, Chromium, `routeWebSocket`) : le vrai client `@stomp/stompjs` du back-office parle à un faux serveur STOMP qui répond `CONNECTED` (retenu pour la capture 03) et pousse deux trames `MESSAGE` au format de `docs/api/websocket.md` (section 3.2). Pour le repli, le faux serveur ferme la connexion puis refuse les suivantes.
- Données fictives : lieux et clients suffixés « (démo) » ou « DÉMO », chauffeurs « Aliou Démo », « Fatou Démo » et « Modou Démo », plaques `DEMO-ZG-01` à `DEMO-ZG-03`, numéros `+221 77 000 00 0x`.
- Horloge du navigateur fixée au 8 novembre 2026, 10:42:05 (Dakar).
