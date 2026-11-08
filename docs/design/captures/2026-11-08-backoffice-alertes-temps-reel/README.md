# Captures : alertes en direct par `/topic/alerts`

Story L1-TRK-02 (issue #202), dernière partie back-office : le panneau « Tablettes silencieuses » de « Flotte en direct » et la section « Entretiens dus » de « Véhicules et tablettes » appliquent les messages `ALERT_RAISED` et `ALERT_UPDATED` de `/topic/alerts` (`docs/api/websocket.md`, section 3.3 ; publiés par le cœur depuis la PR #259). Branche `lot1/backoffice-alertes-temps-reel`. Captures dans la mise en page réelle (menu latéral, logo, en-tête), à 1280 px (fenêtre 1280 × 900), densité 2, Chromium en français (`fr-FR`), fuseau `Africa/Dakar`.

| Fichier | État |
| --- | --- |
| `01-flotte-alertes-en-direct-1280.png` | Opérateur, session STOMP ouverte : ligne du mode « En direct » avec la phrase qui cite les tablettes silencieuses. Deux messages viennent d'être appliqués sans relecture : `ALERT_RAISED` (DEMO-ZG-03, « À traiter », en tête de liste, cercle en pointillé sur la carte) et `ALERT_UPDATED` (DEMO-ZG-02 « Prise en charge » depuis un autre poste : heure, rôle de l'auteur, commentaire). Sous le titre du panneau : « 2 alertes · à jour en direct » |
| `02-flotte-alertes-repli-1280.png` | Connexion coupée puis refusée depuis plus de 5 s : badge « Relecture toutes les 5 s » et phrase du repli, qui dit que les tablettes silencieuses sont relues toutes les 5 secondes ; sous le titre du panneau, « 2 alertes · liste lue à 10:42:05 » |
| `03-entretiens-dus-en-direct-1280.png` | Gestionnaire de flotte, session ouverte : l'introduction de « Entretiens dus » dit que chaque alerte ouverte, prise en charge ou fermée s'affiche dès qu'elle change, puis finit par le fuseau de Dakar ; près d'« Actualiser », « Liste à jour en direct · relue le 08/11/2026 · 10:42 ». `ALERT_RAISED` (DEMO-ZG-03, « Pneus arrière (démo) », en tête) et `ALERT_UPDATED` (DEMO-ZG-01 prise en charge par un opérateur sur un autre poste) appliqués sans relecture ; compteur à 3 |
| `04-entretiens-dus-repli-1280.png` | Même écran, connexion coupée : l'introduction revient à la lecture à l'ouverture de la page, après un changement et avec « Actualiser », toujours suivie du fuseau de Dakar ; près d'« Actualiser », « Liste lue le 08/11/2026 · 10:42 » |

Captures 03 et 04 refaites après la relecture design (mention près d'« Actualiser » selon le mode, fuseau en fin d'introduction, « fermée »). Les captures 01 et 02 sont inchangées : le texte visible de « Flotte en direct » n'a pas changé (seules les annonces de changement de mode, non visibles, ont été réécrites).

Le bandeau « fond de carte non chargé » est celui de l'application hors recette : le fond de carte n'est servi qu'en recette.

## Mesures dans Chromium

Aucun défilement horizontal de la page à 1280 px (`scrollWidth` 1280 sur les quatre captures). Aucune clé de traduction brute. Console du navigateur sans erreur. Abonnements reçus par le faux serveur sur « Flotte en direct » : `/topic/alerts` et `/topic/fleet/positions`.

## Méthode

- Back-office construit en local (`ng build --configuration development`) avec une session simulée (« Opérateur Démo », rôle `OPERATOR`, ou « Gestionnaire Démo », rôle `FLEET_MANAGER`) à la place de Keycloak, dans une copie hors du dépôt. Cette substitution n'est pas versionnée.
- API et WebSocket simulés par le navigateur de capture (Playwright, Chromium, `routeWebSocket`) : le vrai client `@stomp/stompjs` du back-office parle à un faux serveur STOMP qui répond `CONNECTED`, enregistre les abonnements et pousse des trames `MESSAGE` au format du contrat (`data.alert`, objet `Alert`). Pour le repli, le faux serveur ferme la connexion puis refuse les suivantes.
- Données fictives : plaques `DEMO-ZG-01` à `DEMO-ZG-03`, chauffeurs « Démo », natures d'entretien et commentaires suffixés « (démo) », positions de test dans Ziguinchor.
- Horloge du navigateur fixée au 8 novembre 2026, 10:42:05 (Dakar).
