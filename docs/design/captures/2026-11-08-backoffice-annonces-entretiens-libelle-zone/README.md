# Captures : annonce des entretiens dus poussés et nom de la zone de service hors de la carte

Issue #263 (constats 5 et 6 de la relecture design de la PR #261). Branche `lot1/backoffice-annonces-entretiens-libelle-zone`. Captures dans la mise en page réelle (menu latéral, logo, en-tête), à 1280 px (fenêtre 1280 × 900), densité 2, Chromium en français (`fr-FR`), fuseau `Africa/Dakar`.

| Fichier | État |
| --- | --- |
| `01-flotte-zone-en-legende-1280.png` | Opérateur, session STOMP ouverte. La carte n'écrit plus « Zone de service (démo) » au centre de la zone : le tricycle 01 y est placé exprès, et aucun texte ne le chevauche. La légende nomme la zone : « Zone de service : Zone de service (démo) ». |
| `02-entretiens-dus-ajout-pousse-1280.png` | Gestionnaire de flotte, session ouverte. Un `ALERT_RAISED` (DEMO-ZG-03, « Pneus arrière (démo) ») vient d'être appliqué sans relecture ; compteur à 3. Zone polie de la section (invisible) : « Entretiens dus mis à jour : DEMO-ZG-03 : entretien dû. » |
| `03-entretiens-dus-fermeture-poussee-1280.png` | Même écran, puis un `ALERT_UPDATED` ferme l'entretien dû de DEMO-ZG-02 (`RESOLVED`) : la carte et le badge « Entretien dû » du véhicule disparaissent ; compteur à 2. Zone polie : « Entretiens dus mis à jour : DEMO-ZG-02 : entretien dû fermé. » |

Le bandeau « fond de carte non chargé » est celui de l'application hors recette : le fond de carte n'est servi qu'en recette.

## Mesures dans Chromium

- Zone d'annonce de « Entretiens dus » relevée dans le DOM : « 2 entretiens dus. » après la première lecture, puis les deux phrases ci-dessus, une par message. Immatriculation seule : ni nature de l'entretien, ni nom, ni coordonnée, ni commentaire.
- Aucun défilement horizontal de la page à 1280 px (`scrollWidth` 1280 sur les deux écrans). Aucune clé de traduction brute.
- Console : aucune erreur sur « Véhicules et tablettes » ; sur « Flotte en direct », seulement le 404 attendu du fond de carte `/carte/`.
- Abonnements reçus par le faux serveur : `/topic/alerts` et `/topic/fleet/positions` (« Flotte en direct ») ; `/topic/alerts` (« Véhicules et tablettes »).

## Méthode

- Back-office construit en local (`ng build --configuration development`) avec une session simulée (« Opérateur Démo », rôle `OPERATOR`, ou « Gestionnaire Démo », rôle `FLEET_MANAGER`) à la place de Keycloak, dans une copie hors du dépôt. Cette substitution n'est pas versionnée.
- API et WebSocket simulés par le navigateur de capture (Playwright, Chromium, `routeWebSocket`) : le vrai client STOMP du back-office parle à un faux serveur qui répond `CONNECTED`, enregistre les abonnements et pousse des trames `MESSAGE` au format du contrat (`data.alert`, objet `Alert`).
- Données fictives : plaques `DEMO-ZG-01` à `DEMO-ZG-03`, chauffeurs « Démo », natures d'entretien suffixées « (démo) », zone carrée de test et positions de test dans Ziguinchor.
- Horloge du navigateur fixée au 8 novembre 2026, 10:42:05 (Dakar).
