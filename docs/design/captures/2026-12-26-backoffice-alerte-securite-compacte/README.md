# Maquette : bandeau compact des alertes de sécurité

Story L1-SAF-01, issue #771, partie 1. Proposition 66 de `docs/design/README.md`, à valider par le product owner titulaire.

Prototype (parcours 6, « Alerte reçue au back-office »), Chromium, densité 2, police Outfit du site, données fictives. Menu, barre du compte, introduction et largeurs reprennent le back-office livré ; le plan et le fond de carte sont ceux du prototype. Refaire : `node docs/design/apercus/capturer-alerte-securite.js <dossier>`.

| Fichier | État | Carte à l'écran, sans défiler |
| --- | --- | --- |
| `01-une-alerte-a-accuser-1280x800.png` | Une alerte à accuser | entière, 381 px |
| `02-une-a-accuser-une-accusee-1280x800.png` | Une à accuser, une accusée | entière, 311 px |
| `03-trois-alertes-1280x800.png` | Trois alertes, dont une sans position | entière, 241 px |
| `04-quatre-alertes-liste-defilante-1280x800.png` | Quatre alertes : trois lignes, la liste défile | entière, 241 px |
| `05-alerte-depliee-1280x800.png` | Alerte à accuser dépliée | 317 px sur 381 |
| `06-accusee-depliee-avec-commentaire-1280x800.png` | Alerte accusée dépliée : accusé et commentaire | 203 px sur 311 |
| `07-trois-alertes-depliee-sms-1280x800.png` | Trois alertes, l'une dépliée avec le SMS d'escalade | 177 px sur 241 |
| `08-voir-sur-la-carte-1280x800.png` | « Voir sur la carte » sur l'alerte accusée : ligne cerclée de noir, carte centrée | entière, 311 px |
| `09-volet-accuse-reception-1280x800.png` | Volet « Accuser réception de l'alerte de sécurité » | couverte par le volet |
| `10-reception-accusee-1280x800.png` | Après l'accusé : ligne blanche cerclée de rouge | entière, 381 px |
| `11-une-alerte-a-accuser-1440x900.png` | Une alerte à accuser, grand écran | entière, 481 px |
| `12-trois-alertes-1440x900.png` | Trois alertes, grand écran | entière, 341 px |

## Limites

- Maquette, pas le back-office Angular : la carte est un plan schématique, non MapLibre.
- La légende reste sous la carte et demande un défilement pendant une alerte.
- Les panneaux « Tablettes silencieuses » et « Sorties de zone » de la colonne de droite ne sont pas dessinés.
