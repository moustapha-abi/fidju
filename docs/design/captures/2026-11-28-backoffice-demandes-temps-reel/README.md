# Captures : « Demandes sans chauffeur » en mises à jour en direct

Stories L1-DSP-02 (issue #154) et L1-RID-04 (issue #151) : la file passe aux mises à jour poussées par `/topic/fleet/rides`, la relecture toutes les 30 secondes restant le repli. Branche `lot1/backoffice-demandes-temps-reel`. Captures dans la mise en page réelle (menu latéral, vrai logo, en-tête), à 1280 px, fenêtre 1280 × 900, densité 2, Chromium en `fr-FR`, fuseau `Africa/Dakar`.

| Fichier | État |
| --- | --- |
| `01-demandes-en-direct-1280.png` | Badge « En direct » (blanc sur vert) et sa phrase. Trois messages `RIDE_STATUS_CHANGED` viennent d'être appliqués sans relecture : deux demandes sont entrées à leur place par heure de création (10:27 puis 10:35), et celle de 09:58 est sortie (attribuée depuis un autre poste) |
| `02-demandes-repli-relecture-30s-1280.png` | Connexion coupée puis refusée depuis plus de 5 s : badge « Relecture toutes les 30 s » et phrase du repli ; le changement de mode est annoncé une fois par la zone polie |
| `03-demandes-volet-course-attribuee-ailleurs-1280.png` | Volet « Attribuer la course » ouvert sur la demande de 10:21, qui vient d'être attribuée ailleurs : message clair, plus de choix de chauffeur ni de « Attribuer la course », seul « Fermer » ; le focus est sur le message. La ligne reste derrière le volet, la liste est relue à sa fermeture |
| `04-demandes-volet-annulation-course-attribuee-ailleurs-1280.png` | Volet « Annuler la course » ouvert sur la demande de 10:21, passée à « Acceptée » (attribuée) depuis un autre poste : note « Cette course n'attend plus d'attribution : son statut est maintenant « Acceptée ». Vérifiez le récapitulatif avant d'annuler. », récapitulatif au nouveau statut avec le chauffeur ; le serveur décide si la course est encore annulable |
| `05-demandes-afficher-plus-refuse-403-1280.png` | Rôle opérateur. « Afficher plus » refusé (403) : liste effacée, message de refus et « Retour à l'accueil » dans l'état d'erreur de la page, ligne du mode « Relecture automatique suspendue », abonnement au direct fermé. Remplace, pour cette page, la capture `02-demandes-sans-chauffeur-afficher-plus-refuse-403-1280x1100.png` du dossier `2026-11-28-backoffice-refus-403-retour-accueil` (qui montrait la liste gardée) |

## Méthode

- Back-office construit en local (`ng build --configuration development`) avec une session simulée (« Opérateur Démo », rôle `OPERATOR`) à la place de Keycloak, dans une copie hors du dépôt (substitution non versionnée).
- API simulée par interception des routes (Playwright) ; WebSocket simulé par `routeWebSocket` : le vrai client `@stomp/stompjs` parle à un faux serveur STOMP (`CONNECTED`, trames `MESSAGE` au format de `docs/api/websocket.md`, section 3.2). Pour le repli, le faux serveur ferme la connexion puis refuse les suivantes.
- Données fictives : clients « DÉMO », lieux « (démo) », numéros `+221 77 000 00 0x`, chauffeurs « Démo ». Horloge fixée au 28 novembre 2026, 10:42:05 (Dakar).
- Aucun défilement horizontal (`scrollWidth` 1280).
