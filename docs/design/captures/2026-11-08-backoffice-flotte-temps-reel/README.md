# Captures : « Flotte en direct » en mises à jour en direct

Story L1-TRK-01 (issue #123), partie back-office : positions poussées par `/topic/fleet/positions` (`docs/api/websocket.md`, section 3.1), relecture toutes les 5 secondes en repli. Branche `lot1/backoffice-flotte-direct-temps-reel`. Captures dans la mise en page réelle (menu latéral, logo, en-tête), à 1280 px (fenêtre 1280 × 900), densité 2, Chromium en français (`fr-FR`), fuseau `Africa/Dakar`.

| Fichier | État |
| --- | --- |
| `01-flotte-en-direct-1280.png` | Session STOMP ouverte : badge « En direct » (blanc sur vert) et sa phrase. Deux messages `VEHICLE_POSITION` viennent d'être appliqués sans relecture : DEMO-ZG-01 s'est déplacé, DEMO-ZG-02 est passé « En course ». DEMO-ZG-03, hors service, reste grisé à sa dernière position de service (ADR 0043) |
| `02-flotte-repli-relecture-5s-1280.png` | Connexion coupée et nouvelles tentatives refusées : badge « Relecture toutes les 5 s » (#6E5200 sur jaune clair) et phrase du repli ; la carte et la liste restent affichées |

Le bandeau « fond de carte non chargé » est celui de l'application hors recette : le fond de carte n'est servi qu'en recette.

## Méthode

Même méthode que `2026-11-08-backoffice-courses-temps-reel` : build de développement avec une session simulée (« Opérateur Démo », rôle `OPERATOR`) dans une copie hors du dépôt ; API et WebSocket simulés par Playwright (`routeWebSocket`), faux serveur STOMP qui pousse des trames `VEHICLE_POSITION` au format du contrat. Données fictives : plaques `DEMO-ZG-01` à `DEMO-ZG-03`, chauffeurs « Démo ». Horloge fixée au 8 novembre 2026, 10:42:05 (Dakar). Aucun défilement horizontal à 1280 px, police Outfit sur les badges, aucune clé de traduction brute.
