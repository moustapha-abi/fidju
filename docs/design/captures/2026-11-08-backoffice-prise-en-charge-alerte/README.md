# Captures : prise en charge d'une tablette silencieuse

Story L1-TRK-02 (issue #202) : bouton « Prendre en charge » du panneau « Tablettes silencieuses » de « Flotte en direct » (`acknowledgeAlert`, servi par le cœur depuis la PR #244). Branche `lot1/backoffice-prise-en-charge-alerte`. Captures dans la mise en page réelle (menu latéral, logo, en-tête), à 1280 px (largeur minimale du back-office, fenêtre 1280 × 900), en densité 2, Chromium en français (`fr-FR`), fuseau `Africa/Dakar`.

| Fichier | État |
| --- | --- |
| `01-alertes-a-traiter-bouton-1280.png` | Opérateur d'exploitation : deux alertes « À traiter », chacune avec « Prendre en charge » (bouton sombre de 48 px, sous la ligne qui centre la carte). Focus clavier sur le bouton de `DEMO-ZG-02` |
| `02-saisie-commentaire-1280.png` | Volet « Prendre en charge l'alerte » ouvert au clavier : rappel du véhicule et de l'heure de l'alerte, effet de la prise en charge, commentaire facultatif saisi, consigne sur les données personnelles, compteur « 78 / 1 000 caractères », « Annuler » et « Prendre en charge » |
| `03-prise-en-charge-enregistree-1280.png` | Après succès : volet fermé, `DEMO-ZG-02` « Prise en charge », « Prise en charge à 10:42:05 · Opérateur d'exploitation » (rôle seul, heure de Dakar), commentaire en texte ; focus sur la ligne de l'alerte |
| `04-refus-409-deja-prise-en-charge-1280.png` | Refus `409 ALERT_ALREADY_ACKNOWLEDGED` sur `DEMO-ZG-03` (prise en charge entre-temps depuis un autre poste) : message en clair dans le volet, focus sur le message, seul « Fermer » reste ; la liste est relue derrière le volet |
| `05-support-sans-bouton-1280.png` | Support client (session fictive « Support Démo ») : aucune action « Prendre en charge » ; les deux prises en charge sont visibles (rôle, heure, commentaire) |

Captures 02, 04 et 05 refaites après la relecture design : nouveaux textes de l'effet de la prise en charge (enregistrée avec le compte et l'heure, rôle et heure visibles des autres comptes, fermeture au retour des positions de la tablette) et du refus `409`, et session fictive « Support Démo » pour la vue du support. Captures 01 et 03 inchangées.

## Mesures dans Chromium

Panneau de 336 px de large, aucun défilement horizontal de la page à 1280 px. Aucune clé de traduction brute ni numéro de téléphone visible.

Requêtes : `GET /api/v1/alerts?limit=100&status=OPEN&status=ACKNOWLEDGED&type=TABLET_SILENT` (lecture, puis relecture après la prise en charge et après le refus), `POST /api/v1/alerts/{alertId}/acknowledge` avec `Idempotency-Key`. Aucune requête par alerte.

## Fond de carte absent du poste de capture

Les tuiles et les glyphes de Ziguinchor (`/carte/`) ne sont servis que par la recette : la carte s'affiche sans les rues, avec le bandeau réel de l'écran. Console du navigateur : seulement ces 404, la réponse 409 voulue de la capture 04 et les messages de rendu logiciel de WebGL.

## Méthode

- Back-office construit en local (`ng build --configuration development`) avec une session simulée (rôle choisi par capture : « Opérateur Démo », ou « Support Démo » pour la capture 05) à la place de Keycloak, dans une copie hors du dépôt, servie depuis `http://localhost:4200` par le navigateur de capture. Cette substitution n'est pas versionnée.
- API simulée par le navigateur de capture (Playwright, Chromium) avec des données fictives : plaques `DEMO-ZG-01` à `DEMO-ZG-03`, chauffeurs suffixés « DÉMO », commentaire suffixé « (démo) », zone « Zone de service (démo) ».
- Horloge du navigateur fixée au 7 novembre 2026, 10:42:05 (Dakar).
