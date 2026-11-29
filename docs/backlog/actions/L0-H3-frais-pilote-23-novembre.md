# L0-H3 · Wave : frais de l'essai réel et du pilote (23 novembre 2026)

Action humaine L0-H3, issue [#12](https://github.com/moustapha-abi/fidju/issues/12). Suite de la section 12 de `L0-H3-gestes-wave-13-novembre.md` (essai réel, décision 8 du point quotidien).

## 1. Données utilisées

| Donnée | Valeur | Source |
| --- | --- | --- |
| Tarif d'une course | 500 FCFA, paramètre d'administration | ADR 0007 |
| Frais Wave sur les paiements reçus | 20 000 FCFA par jour gratuits, puis 1 % | [wave.com/fr/business](https://www.wave.com/fr/business/), relevé le 10 novembre 2026 (`L0-H3-formulaire-wave-business-10-novembre.md`) ; relecture du 23 novembre impossible, page non chargée |
| Tricycles du pilote | 8 | ADR 0061 |

Aucun volume de courses n'est fixé dans le dépôt. Les volumes ci-dessous sont des hypothèses de calcul, pas des objectifs.

## 2. Essai réel de l'option A (3 courses de 100 FCFA)

300 FCFA reçus dans la journée, sous le seuil de 20 000 FCFA : **0 FCFA de frais** si le barème du 10 novembre s'applique. Le coût de l'essai se limite aux 300 FCFA payés puis remboursés (`/refund`, section 11). Frais d'un remboursement : non documentés ; question 3 ci-dessous.

## 3. Pilote : seuil gratuit et frais par jour

Seuil gratuit : 20 000 / 500 = **40 courses payées par Wave par jour**, tous tricycles confondus (un seul compte marchand Kanuuren).

| Courses payées par Wave et par jour (hypothèse) | Par tricycle (8) | Reçu par jour | Frais par jour | Frais sur 30 jours |
| --- | --- | --- | --- | --- |
| 40 | 5 | 20 000 F | 0 F | 0 F |
| 80 | 10 | 40 000 F | 200 F | 6 000 F |
| 160 | 20 | 80 000 F | 600 F | 18 000 F |
| 240 | 30 | 120 000 F | 1 000 F | 30 000 F |

Au-delà du seuil, chaque course de 500 F payée par Wave coûte 5 F (1 %), soit un entier : aucun arrondi à gérer côté `payment` si Wave débite à la transaction.

## 4. Effet sur le lot 1

- Le montant dû par le passager reste le prix annoncé (ADR 0007, ADR 0023) ; les frais Wave sont une charge de Kanuuren, sans effet sur le reçu ni sur l'API.
- Le rapprochement de caisse (L1-PAY-01) compare des montants encaissés : si Wave verse le net (montant moins frais), l'écart attendu n'est pas un écart de caisse. Question 2 ci-dessous, à remonter à l'agent `backend` avant L1-PAY-02 partie 3b.

## 5. Questions à ajouter à l'appel au service entreprises (geste 3)

1. Le seuil de 20 000 FCFA gratuits s'applique-t-il par jour calendaire et par compte marchand ?
2. Les frais sont-ils retenus sur chaque paiement (session `succeeded` au montant net) ou facturés à part ?
3. Un remboursement (`/refund`) entraîne-t-il des frais, et les frais du paiement initial sont-ils rendus ?

## Cases pour #12

- [x] Frais de l'essai réel et du pilote calculés sur le barème public (23 novembre)
- [ ] Barème confirmé par Wave (questions 1 à 3, geste 3)
