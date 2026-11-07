# Captures : nature de l'entretien dû pour tous les rôles

L1-FLT-02 (issue #112) : la section « Entretiens dus » de « Véhicules et tablettes » lit la nature de l'entretien dans l'alerte (`Alert.maintenancePlanLabel`, contrat 3.6.0, rendu par le cœur depuis la PR #232) au lieu de relire les plans d'entretien. Branche `lot1/backoffice-nature-entretien-alerte`. Captures dans la mise en page réelle (menu latéral, logo, en-tête), à 1280 px (largeur minimale du back-office, fenêtre 1280 × 900), en densité 2, Chromium en français (`fr-FR`), fuseau `Africa/Dakar`.

| Fichier | État |
| --- | --- |
| `01-operateur-nature-entretien-1280.png` | Opérateur d'exploitation : deux alertes, chacune avec la nature de l'entretien en gras (« Vidange moteur (démo) » pour `DEMO-ZG-01`, « À traiter » ; « Plaquettes de frein avant (démo) » pour `DEMO-ZG-03`, « Prise en charge »). Pas de « Voir le plan d'entretien » (plans réservés au gestionnaire de flotte et à l'administrateur) ; aucune requête vers `/api/v1/maintenance-plans` |
| `02-gestionnaire-nature-entretien-1280.png` | Gestionnaire de flotte : mêmes cartes, même nature, avec « Voir le plan d'entretien » en bas de chaque carte |
| `03-support-nature-non-indiquee-1280.png` | Support client : `DEMO-ZG-01` avec sa nature (« Vidange moteur (démo) ») ; `DEMO-ZG-03` reçue avec `maintenancePlanLabel: null` (hors contrat pour ce type) : l'alerte reste affichée, avec la ligne « Nature de l'entretien non indiquée », sans graisse, en #6E5200 sur #FEF3CD (6,59:1). Pas de « Voir le plan d'entretien » ; aucune requête vers `/api/v1/maintenance-plans` |

## Mesures dans Chromium

Aucun défilement horizontal de la page à 1280 px. Aucune clé de traduction brute ni numéro de téléphone visible. Console du navigateur sans erreur.

Requêtes de la section : une seule `GET /api/v1/alerts?limit=100&status=OPEN&status=ACKNOWLEDGED&type=MAINTENANCE_DUE` par lecture, quel que soit le rôle. Pour le gestionnaire de flotte, les lectures de `/api/v1/maintenance-plans` qui restent viennent des sections « Plans d'entretien » et « Entretiens réalisés », pas des entretiens dus.

## Méthode

- Back-office construit en local (`ng build --configuration development`) avec une session simulée (rôle choisi par capture, « Fatou DÉMO ») à la place de Keycloak, dans une copie hors du dépôt. Cette substitution n'est pas versionnée.
- API simulée par le navigateur de capture (Playwright, Chromium) avec des données fictives : plaques `DEMO-ZG-01` à `DEMO-ZG-03`, natures d'entretien suffixées « (démo) », échéances et kilométrages inventés.
- Horloge du navigateur fixée au 7 novembre 2026, 10:42:05 (Dakar).
