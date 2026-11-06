# Captures des entretiens dus sur « Véhicules et tablettes »

L1-FLT-02 (issue #112), partie 6c : affichage au back-office des alertes `MAINTENANCE_DUE` ouvertes ou prises en charge (`listAlerts`), créées par le cœur (parties 6a, #218, et 6b, #222). Branche `lot1/backoffice-alerte-entretien-du`. Captures dans la mise en page réelle (menu latéral, logo, en-tête), à 1280 px (largeur minimale du back-office, fenêtre 1280 × 900) et 1440 px (fenêtre 1440 × 900), en densité 2, Chromium en français (`fr-FR`), fuseau `Africa/Dakar`. Compte gestionnaire de flotte, sauf la capture 04 (opérateur).

| Fichier | État |
| --- | --- |
| `01-entretiens-dus-gestionnaire-*.png` | Section « Entretiens dus » en tête de la page : deux alertes. `DEMO-ZG-01` (« À traiter ») : nature « Vidange moteur (démo) », échéance au compteur 12 500 km et à la date du 20/11/2026, alerte depuis le 06/11/2026 · 07:31. `DEMO-ZG-03` (« Prise en charge ») : échéance par date seule. Bouton « Voir le plan d'entretien » sur chaque carte, aligné en bas de la carte, « Actualiser » et heure de la dernière lecture. Dans le tableau des véhicules, badge « Entretien dû » (style des badges d'alerte : fond blanc, texte #6E5200, contour jaune) sous le statut des véhicules concernés |
| `02-plan-affiche-depuis-alerte-*.png` | Après « Voir le plan d'entretien » de `DEMO-ZG-03` (au clavier, Entrée) : la section « Plans d'entretien » est filtrée sur le véhicule, relue, et la ligne du plan reçoit le focus (contour noir sur toute la ligne) |
| `03-aucun-entretien-du-*.png` | Aucune alerte : état vide « Aucun entretien dû pour l'instant. », compteur à 0 |
| `04-operateur-sans-acces-aux-plans-*.png` | Opérateur d'exploitation : `listAlerts` lui sert `MAINTENANCE_DUE`, il voit les alertes et le badge des véhicules, mais ni la nature de l'entretien ni « Voir le plan d'entretien » (plans réservés au gestionnaire de flotte et à l'administrateur, `listMaintenancePlans` jamais appelée) |
| `06-vehicule-en-entretien-avec-alerte-*.png` | Tableau des véhicules : `DEMO-ZG-03` au statut « En entretien » (fond jaune clair) a aussi une alerte ouverte : badge « Entretien dû » (fond blanc, contour jaune) distinct du statut. Fenêtre ramenée à la hauteur de la section |
| `05-erreur-reseau-*.png` | Lecture des alertes impossible (réseau coupé) : message d'erreur et « Réessayer » ; le reste de la page s'affiche normalement |

## Mesures dans Chromium

| Capture | Largeur d'une carte | Hauteur des boutons | Défilement horizontal de la page |
| --- | --- | --- | --- |
| 01, 02, 04, 06 à 1280 px | 291 px | 48 px | aucun |
| 01, 02, 04, 06 à 1440 px | 344 px | 48 px | aucun |
| 03, 05 | sans objet | 48 px | aucun |

Une seule requête `GET /api/v1/alerts?limit=100&status=OPEN&status=ACKNOWLEDGED&type=MAINTENANCE_DUE` par lecture, et, pour le gestionnaire de flotte et l'administrateur seulement, une lecture de tous les plans (`GET /api/v1/maintenance-plans?limit=100`) pour la nature de l'entretien ; aucune requête par alerte. Le script vérifie qu'aucune clé de traduction brute n'apparaît et qu'aucun numéro de téléphone n'est visible dans les captures.

## Méthode

- Back-office construit en local (`ng build --configuration development`) avec une session simulée (rôle choisi par capture, « Fatou DÉMO ») à la place de Keycloak, dans une copie hors du dépôt, servie par un serveur local sur `http://127.0.0.1`. Cette substitution n'est pas versionnée.
- API simulée par le navigateur de capture (Playwright, Chromium) avec des données fictives : plaques `DEMO-ZG-01` à `DEMO-ZG-03`, natures d'entretien suffixées « (démo) », échéances et kilométrages inventés.
- Horloge du navigateur fixée au 6 novembre 2026, 10:42:05 (Dakar).
- Console du navigateur : aucune erreur, sauf l'échec réseau voulu de la capture 05.
