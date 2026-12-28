# Captures de « Flotte en direct » : alerte de sécurité gardée sur le téléphone

Story L1-DRV-01, issue #783, proposition 69 de `docs/design/README.md` (option A pour les choix, PR #790). Branche `lot1/backoffice-alerte-securite-gardee`.

Back-office Angular (build de production), 1280 × 800 en densité 2, Chromium, fuseau `Africa/Dakar`. Keycloak, l'API et le direct (`/ws`) sont simulés par le navigateur de capture (Playwright), avec des données fictives (noms « DÉMO », plaques `DEMO-ZG-01` à `05`). Horloge réglée au 27 décembre 2026, 10:24. Le cœur n'est pas sollicité. Le script de capture n'est pas versionné.

| Fichier | État |
| --- | --- |
| `01-en-cours-1280x800.png` | Opérateur : alerte gardée en cours, à prendre en charge |
| `02-volet-prendre-en-charge-1280x800.png` | Volet de prise en charge |
| `03-prise-en-charge-1280x800.png` | Alerte gardée prise en charge |
| `04-alerte-reelle-arrivee-1280x800.png` | Alerte réelle arrivée : ligne verte |
| `05-supprimee-sur-le-telephone-1280x800.png` | Alerte perdue : supprimée sur le téléphone |
| `06-volet-accuser-reception-1280x800.png` | Volet d'accusé de réception |
| `07-renvoi-refuse-ou-plus-gardee-1280x800.png` | Renvoi refusé ou plus gardée, deux alertes |
| `08-avec-alertes-recues-1280x800.png` | Avec des alertes reçues |
| `09-au-dela-de-trois-lignes-1280x800.png` | Au-delà de trois lignes : les accusées et prises en charge défilent |
| `10-heure-et-vehicule-inconnus-1280x800.png` | Heure et véhicule inconnus |
| `11-role-support-sans-bouton-1280x800.png` | Support : lecture, sans bouton |
| `12-gestionnaire-haut-de-page-1280x800.png` | Gestionnaire : bandeau |
| `13-gestionnaire-mise-en-avant-1280x800.png` | Gestionnaire : alerte gardée mise en avant dans le panneau (page défilée) |
| `14-gestionnaire-alerte-supprimee-1280x800.png` | Gestionnaire : alerte de sécurité supprimée (page défilée) |

## Limites de ces captures

- Le fond de carte (`/carte/ziguinchor.pmtiles`) est remplacé par un fichier PMTiles vide : fond uni, sans les rues.
- Zoom à 200 %, lecteur d'écran et ordre du focus au clavier non vérifiés dans un vrai navigateur.
