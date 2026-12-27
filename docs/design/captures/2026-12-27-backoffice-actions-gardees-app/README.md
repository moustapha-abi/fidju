# Captures de « Flotte en direct » : actions gardées sur un téléphone

Story L1-DRV-01, issue #783, partie 2, proposition 68 de `docs/design/README.md` (choix A). Branche `lot1/backoffice-actions-gardees`.

Back-office Angular (build de production), 1280 × 800 en densité 2, Chromium, fuseau `Africa/Dakar`. Keycloak, l'API et le direct (`/ws`) sont simulés par le navigateur de capture (Playwright), avec des données fictives (noms « DÉMO », plaques `DEMO-ZG-01` à `08`). Horloge réglée au 27 décembre 2026, 10:24. Le cœur n'est pas sollicité. Le script de capture n'est pas versionné.

| Fichier | État |
| --- | --- |
| `01-alerte-ouverte-1280x800.png` | Gestionnaire : une alerte à traiter |
| `02-volet-prendre-en-charge-1280x800.png` | Volet de prise en charge, avec le rappel des nombres |
| `03-prise-en-charge-defilee-1280x800.png` | Alerte prise en charge (page défilée pour voir la carte entière) |
| `04-close-d-elle-meme-1280x800.png` | Plus rien n'est gardé : ligne verte et panneau vide |
| `05-actions-supprimees-1280x800.png` | Actions supprimées, réception à accuser |
| `06-volet-accuser-reception-1280x800.png` | Volet d'accusé de réception |
| `07-supprimees-plus-rien-garde-1280x800.png` | Actions supprimées, plus rien de gardé |
| `08-close-par-l-accuse-1280x800.png` | Alerte close par l'accusé |
| `09-echeance-depassee-vehicule-inconnu-1280x800.png` | Échéance de 72 h dépassée, véhicule inconnu |
| `10-panneau-vide-1280x800.png` | Aucune action gardée signalée |
| `11-operateur-sans-panneau-1280x800.png` | Opérateur : ni panneau, ni place vide |
| `12-reception-accusee-actions-gardees-1280x800.png` | Réception accusée, des actions encore gardées (page défilée) |

## Limites de ces captures

- Le fond de carte (`/carte/ziguinchor.pmtiles`) est remplacé par un fichier PMTiles vide : fond uni, sans les rues.
