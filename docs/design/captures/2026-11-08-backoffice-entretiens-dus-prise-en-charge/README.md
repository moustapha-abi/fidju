# Captures : prise en charge d'un entretien dû

Story L1-TRK-02 (issue #202) : bouton « Prendre en charge » de la section « Entretiens dus » de « Véhicules et tablettes » (`acknowledgeAlert` sur les alertes `MAINTENANCE_DUE`), avec le volet partagé livré par la PR #245 pour les tablettes silencieuses. Branche `lot1/backoffice-entretiens-dus-prise-en-charge`. Captures dans la mise en page réelle (menu latéral, logo, en-tête), à 1280 px (largeur minimale du back-office, fenêtre 1280 × 900), en densité 2, Chromium en français (`fr-FR`), fuseau `Africa/Dakar`.

| Fichier | État |
| --- | --- |
| `01-entretiens-dus-bouton-1280.png` | Gestionnaire de flotte : deux entretiens « À traiter » (`DEMO-ZG-01`, `DEMO-ZG-02`), chacun avec « Prendre en charge » (bouton sombre de 48 px) au-dessus de « Voir le plan d'entretien » ; `DEMO-ZG-03` déjà « Prise en charge » (rôle, date et heure, commentaire), sans bouton. Focus clavier sur le bouton de `DEMO-ZG-01` |
| `02-volet-prise-en-charge-1280.png` | Volet « Prendre en charge l'alerte » ouvert au clavier : véhicule, nature et date de l'alerte en sous-titre ; texte d'introduction propre à l'entretien dû (fermeture automatique à l'enregistrement de l'entretien ou à la désactivation du plan d'entretien) ; commentaire facultatif saisi, consigne sur les données personnelles, compteur « 63 / 1 000 caractères », « Annuler » et « Prendre en charge » |
| `03-entretien-pris-en-charge-1280.png` | Après succès : volet fermé, `DEMO-ZG-01` « Prise en charge », « Prise en charge le 07/11/2026 · 10:42 · Gestionnaire de flotte » (rôle seul, heure de Dakar), commentaire en texte ; plus de bouton « Prendre en charge » sur cette carte ; focus sur la carte |
| `04-support-sans-bouton-1280.png` | Support client (session fictive « Support Démo ») : aucune action « Prendre en charge » ; la prise en charge de `DEMO-ZG-03` est visible (rôle, date et heure, commentaire) |

## Mesures dans Chromium

Aucun défilement horizontal de la page à 1280 px (écart mesuré : 0 px). Bouton « Prendre en charge » : 146 × 48 px. Aucune clé de traduction brute ni numéro de téléphone visible. Console du navigateur sans erreur.

Requêtes de la section : `GET /api/v1/alerts?limit=100&status=OPEN&status=ACKNOWLEDGED&type=MAINTENANCE_DUE` à l'ouverture, `POST /api/v1/alerts/{alertId}/acknowledge` avec `Idempotency-Key`, puis une seule relecture de la même liste après la prise en charge. Aucune requête par alerte. Pour le support, aucune requête d'écriture.

## Méthode

- Back-office construit en local (`ng build --configuration development`) avec une session simulée (rôle choisi par capture : « Gestionnaire Démo », ou « Support Démo » pour la capture 04) à la place de Keycloak, dans une copie hors du dépôt, servie depuis `http://localhost:4200` par le navigateur de capture. Cette substitution n'est pas versionnée.
- API simulée par le navigateur de capture (Playwright, Chromium) avec des données fictives : plaques `DEMO-ZG-01` à `DEMO-ZG-03`, natures d'entretien et commentaires suffixés « (démo) », échéances et kilométrages inventés.
- Horloge du navigateur fixée au 7 novembre 2026, 10:42:05 (Dakar).
