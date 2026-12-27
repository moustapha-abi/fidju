# Captures de « Flotte en direct » : bandeau compact des alertes de sécurité

Story L1-SAF-01, issue #771, partie 2, proposition 67 de `docs/design/README.md`. Branche `lot1/backoffice-alertes-bandeau-compact`.

Back-office Angular servi par `ng serve`, 1280 × 800 en densité 2, Chromium, fuseau `Africa/Dakar`. Keycloak, l'API et le direct (`/ws`) sont simulés par le navigateur de capture (Playwright), avec des données fictives (noms « DÉMO », plaques `DEMO-ZG-01` à `08`). Horloge réglée au 27 décembre 2026, 10:33:52. Le cœur n'est pas sollicité. Le script de capture n'est pas versionné.

| Fichier | État | Carte |
| --- | --- | --- |
| `01-une-alerte-repliee-1280x800.png` | Une alerte à accuser, repliée | entière à l'écran, 382 px |
| `02-une-alerte-depliee-1280x800.png` | La même, dépliée | 382 px, bas sous le pli |
| `03-quatre-alertes-repliees-1280x800.png` | Deux à accuser, deux accusées qui défilent | entière à l'écran, 242 px |
| `04-quatre-alertes-depliee-1280x800.png` | Alerte accusée dépliée : accusé et commentaire | 242 px, sous le pli |
| `05-quatre-alertes-voir-sur-la-carte-1280x800.png` | « Voir sur la carte » sur l'alerte accusée | entière à l'écran, 242 px |
| `06-quatre-alertes-zoom-200.png` | Zoom 200 % (fenêtre CSS de 640 × 400) | 240 px |
| `07-quatre-alertes-focus-clavier-ligne-1280x800.png` | Focus clavier sur la ligne de DEMO-ZG-07 (focus posé par le script après une frappe de tabulation ; la ligne n'est pas un arrêt de tabulation, elle reçoit le focus après un accusé ou un changement de la liste) | entière à l'écran, 242 px |
| `08-avant-arrivee-carte-ailleurs-1280x800.png` | Aucune alerte : l'opératrice a zoomé et déplacé la carte | 560 px |
| `09-apres-arrivee-carte-recentree-1280x800.png` | Arrivée d'une alerte dont le repère était hors de la vue : carte recentrée sur lui, même zoom (option B) | 382 px |

Les captures 08 et 09 suivent la même méthode (autre position de test) ; une seconde alerte arrivée dans la vue n'a pas déplacé la carte (contrôlé par le script, non capturé).

## Limites de ces captures

- Le fond de carte (`/carte/ziguinchor.pmtiles`) est remplacé par un fichier PMTiles vide : fond uni, sans les rues. La zone de service est un rectangle de démonstration.
- Au zoom 200 %, la page garde sa largeur minimale de 1280 px et défile horizontalement ; la capture montre la partie gauche du bandeau.
