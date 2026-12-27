# Captures de « Flotte en direct » : résumé du bandeau et carte du gestionnaire quand seule une alerte de sécurité est gardée

Story L1-DRV-01, issue #783, proposition 70 de `docs/design/README.md` (option A, maquette #799). Branche `lot1/backoffice-alerte-gardee-suites`.

Back-office Angular (build de production), 1280 × 800 en densité 2, Chromium, fuseau `Africa/Dakar`. Keycloak, l'API et le direct (`/ws`) sont simulés par le navigateur de capture (Playwright), avec des données fictives (noms « DÉMO », plaques `DEMO-ZG-01` à `05`). Horloge réglée au 27 décembre 2026, 10:24. Le cœur n'est pas sollicité. Le script de capture n'est pas versionné.

| Fichier | État |
| --- | --- |
| `01-resume-accusees-seules-1280x800.png` | Alerte reçue accusée seule : phrase inchangée |
| `02-resume-gardee-prise-en-charge-1280x800.png` | Alerte gardée prise en charge seule |
| `03-resume-accusee-et-gardee-1280x800.png` | Une réception accusée et une gardée prise en charge |
| `04-resume-pluriels-1280x800.png` | Deux et deux |
| `05-carte-alerte-seule-1280x800.png` | Gestionnaire : alerte de sécurité seule gardée |
| `06-carte-deux-alertes-seules-1280x800.png` | Deux alertes seules gardées |
| `07-carte-alerte-seule-prise-en-charge-1280x800.png` | Carte prise en charge |
| `08-carte-alerte-seule-echeance-depassee-1280x800.png` | Échéance de 72 h dépassée |
| `09-carte-alerte-seule-supprimee-1280x800.png` | Seule suppression |
| `10-carte-supprimee-autres-gardees-1280x800.png` | Alerte supprimée, autres actions encore gardées |
| `11-zoom-200-resume-1280x800.png` | Zoom 200 % (fenêtre de 640 × 400) : résumé |
| `12-zoom-200-carte-alerte-seule-1280x800.png` | Zoom 200 % (fenêtre de 640 × 400) : carte (page défilée) |

## Limites de ces captures

- Le fond de carte (`/carte/ziguinchor.pmtiles`) est remplacé par un fichier PMTiles vide : fond uni, sans les rues.
- Zoom à 200 % reproduit par une fenêtre de 640 × 400 en densité 2, et non par le zoom du navigateur. Sous 1280 px de large, la page défile horizontalement (menu et colonnes inchangés par cette branche).
- Lecteur d'écran et ordre du focus au clavier non vérifiés dans un vrai navigateur.
