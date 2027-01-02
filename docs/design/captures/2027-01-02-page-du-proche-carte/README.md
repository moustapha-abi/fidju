# Page du proche avec la carte (L1-RID-04, issue #822, ADR 0097, partie 2)

Captures de `partage/` construite, sur son bouchon, 360 × 800 (`-360`) et 1280 × 800 (`-1280`),
densité 2, page entière. Données toutes fictives. Le fond de carte est un bouchon local
(`partage/bouchon/fond.js`) : une tuile schématique répétée, sans noms, **qui n'est pas
Ziguinchor** ; en recette, la page lira le fond de carte de FIDJU (`/carte/`). Maquette de
référence : `docs/design/captures/2026-12-28-partage-trajet/page-proche/`.

| Fichiers | État | Carte |
| --- | --- | --- |
| `01` à `03` | Acceptée, Sur place, En course | oui |
| `05`, `06` | actualisation en échec, sans réseau | oui, dernière position connue |
| `04`, `07` | position indisponible, en attente de chauffeur | non |
| `08` à `12` | terminée, annulée, lien indisponible, chargement, chargement impossible | non |

Régénérer : `cd partage && npm run captures`.
