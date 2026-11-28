# 0046 — Arbitrages du 2 au 6 novembre 2026 : entretien réalisé, motif d'annulation, motif d'écart et trace d'accès à la caisse

- Statut : acceptée
- Date : 7 novembre 2026 (consignation de décisions écrites des 2, 3 et 6 novembre 2026, déjà appliquées)
- Décideur : Moustapha, product owner titulaire. Réponses écrites, publiées dans les issues par l'agent `product-owner` :
  - issue #112 (L1-FLT-02), 2 novembre 2026 : un seul champ « Description » pour l'entretien réalisé ;
  - issue #151 (L1-RID-04), 2 novembre 2026 : motif d'une course annulée affiché au back-office dès le lot 1 ;
  - issue #151, 3 novembre 2026 : « option A » sur le constat 3 de la conformité (PR #179) ;
  - issue #208 (L1-DRV-02), 6 novembre 2026 : arbitrage de la question 40 (« restreindre ») et classement « mineure » de la version 3.5.0 du contrat (PR #220) ;
  - issue #208, 6 novembre 2026 : « Oui » (trace d'accès) puis « 3 mois » (conservation de la trace).
- Complète : ADR 0012 (remise de caisse créée par le système), ADR 0013 (L1-FLT-02). Aucune décision existante n'est remplacée.

## Contexte

### Entretien réalisé, L1-FLT-02 (issue #112)

La PR #159 (historique et saisie des entretiens réalisés au back-office) a relevé un écart : le backlog demandait d'enregistrer un entretien réalisé avec une « nature » et un « commentaire » séparés, alors que le contrat (`MaintenanceRecord`, `MaintenanceRecordCreate`) n'a qu'un champ `description`. L'écran suit le contrat ; deux champs auraient demandé d'abord une évolution du contrat. Le dossier de conception (section 5, « Entretien réalisé ») cite déjà une « description ».

### Motif d'une course annulée, L1-RID-04 (issue #151)

Le motif d'annulation est saisi à l'annulation (`cancelRide`) et rendu dans la course (`Ride.cancellation.reason`), mais aucune vue du back-office ne l'affichait. La PR #179 a livré une vue de détail de la course au back-office, avec le motif d'une course annulée. L'avis de l'agent `conformite` sur cette PR demandait, dans son constat 3, si le gestionnaire de flotte devait voir le motif.

### Motif d'écart et trace d'accès, L1-DRV-02 (issue #208)

Le chauffeur saisit un motif quand le montant encaissé en espèces diffère du montant dû (`CashPaymentCreate.discrepancyReason`, L1-PAY-01). Le gestionnaire de flotte le lit dans le détail d'une remise de caisse (`listCashHandoverPayments`, contrat 3.4.0, PR #213). La question 40, posée dans la PR #213, relevait que le même motif était encore rendu au passager, à l'opérateur et au support (`Payment.discrepancyReason`). L'avis de conformité sur la PR #219 (constat 4) demandait si la lecture des motifs par le gestionnaire devait laisser une trace d'accès.

## Décision

### Entretien réalisé (issue #112, 2 novembre 2026)

1. **Un seul champ « Description »** pour l'entretien réalisé, comme le contrat et l'écran de la PR #159. Le backlog (L1-FLT-02) est aligné sur le contrat : « nature » et « commentaire » sont remplacés par « description ». La nature d'un entretien planifié (`MaintenancePlan.label`) n'est pas concernée.

### Motif d'une course annulée (issue #151)

2. **Motif affiché au back-office dès le lot 1** (2 novembre 2026). Le motif d'une course annulée est affiché au back-office dès le lot 1, dans une vue de détail de la course. Cette vue est livrée et fusionnée (PR #179).
3. **Gestionnaire de flotte** (3 novembre 2026, constat 3 de la conformité sur la PR #179). **Réponse : option A.** Le gestionnaire de flotte voit le motif d'annulation, comme le contrat le permet déjà. Cette lecture sera mentionnée dans le registre des traitements et dans la note d'information des chauffeurs (à faire par l'agent `conformite`).

### Motif d'écart et trace d'accès (issue #208, 6 novembre 2026)

4. **Motif d'écart du chauffeur** (question 40). **Réponse : restreindre.** Le motif d'écart du chauffeur (`Payment.discrepancyReason`) est réservé au chauffeur auteur, au gestionnaire de flotte et à l'administrateur. Il est retiré pour le passager, l'opérateur et le support, ainsi que des messages du sujet de la course. `maxLength: 500`. Le classement « mineure » de la version 3.5.0 du contrat, qui applique cette règle, est accepté (PR #220, fusionnée le 6 novembre 2026).
5. **Trace d'accès** (« Oui »). La consultation des encaissements et des motifs d'écart d'une remise de caisse (`listCashHandoverPayments`) par le gestionnaire de flotte ou l'administrateur laisse une trace d'accès. La trace se limite aux identifiants (qui a consulté, quelle remise, quand) et ne recopie jamais le motif.
6. **Conservation de la trace** (« 3 mois »). La trace d'accès aux encaissements et aux motifs d'écart d'une remise de caisse est conservée 3 mois, puis purgée.

## Questions au product owner titulaire et réponses

| N° | Date | Question | Options | Recommandation | Réponse |
| --- | --- | --- | --- | --- | --- |
| #112 | 2 novembre 2026 | Champs de l'entretien réalisé | un seul champ « Description », comme le contrat ; « nature » et « commentaire » séparés, après évolution du contrat | — | **un seul champ « Description »** |
| #151-1 | 2 novembre 2026 | Motif d'une course annulée au back-office | — | — | **affiché dès le lot 1**, dans une vue de détail de la course |
| #151-2 | 3 novembre 2026 | Le gestionnaire de flotte voit-il le motif d'annulation ? (constat 3) | A, oui, comme le contrat le permet déjà, avec mention dans le registre et la note d'information des chauffeurs ; B, non, motif retiré de sa vue côté serveur | A | **A** |
| 40 | 6 novembre 2026 | Motif d'écart (`Payment.discrepancyReason`) encore rendu au passager, à l'opérateur et au support | — | — | **restreindre** au chauffeur auteur, au gestionnaire de flotte et à l'administrateur |
| 3.5.0 | 6 novembre 2026 | Classement de la version 3.5.0 | — | mineure (classement proposé) | **mineure** |
| #208-1 | 6 novembre 2026 | Trace d'accès à la lecture des motifs d'écart par le gestionnaire | oui, trace limitée aux identifiants ; non | — | **Oui** |
| #208-2 | 6 novembre 2026 | Durée de conservation de la trace d'accès | — | — | **3 mois**, puis purge |

### Questions ouvertes

Rien n'est décidé sur les points suivants.

- **Q42**, échec d'écriture de la trace d'accès : refuser la lecture par une erreur 5xx (proposé) ou servir la lecture et alerter. Posée dans la PR #226, en attente de réponse.
- **Q43**, granularité de la trace : une ligne par page lue (proposé) ou une ligne par consultation. Posée dans la PR #226, en attente de réponse.
- **Durée de conservation des corps de réponse mémorisés** (`payment_idempotent_requests.response_body`) : non fixée.
- Réserves hors PR notées dans la PR #179, non tranchées par cette ADR : journal d'audit de `getRide` par le support, minimisation de `cancelledBy` et du motif d'annulation par vue dans le contrat.
- `getRide` n'a pas `ADMIN` dans ses rôles : l'administrateur ne voit pas le motif d'annulation au back-office. Non tranché, à soumettre au product owner titulaire.

## Conséquences

### Architecte

- Rien à faire pour les points 1 à 4 : le contrat 3.5.0 sur `main` a un seul champ `description` pour l'entretien réalisé, rend `Ride.cancellation` par `getRide` et applique la restriction de `Payment.discrepancyReason`, avec `maxLength: 500`.
- Points 5 et 6 : le contrat 3.5.0 décrit encore `listCashHandoverPayments` comme « Consultation non journalisée ». Le contrat 3.5.1 (trace d'accès limitée à qui, quelle remise, quand ; conservation 3 mois puis purge) est en cours, PR #226.

### Back-end

- Restriction du motif d'écart (point 4) dans `getPayment`, `listRidePayments`, `lastPayment` de `listUnpaidRides` et les messages du sujet de la course, selon le contrat 3.5.0. La PR #225 l'applique à `recordCashPayment`.
- Trace d'accès de `listCashHandoverPayments` (point 5) et sa purge après 3 mois (point 6), après le contrat 3.5.1, avec tests.

### Back-office

- Rien de neuf : la vue de détail de la course avec le motif d'annulation est livrée (PR #179), l'écran de saisie d'un entretien réalisé suit déjà le contrat (PR #159), et le détail d'une remise avec ses encaissements et motifs d'écart est en cours (PR #221).
- Réserve de la conformité (constat 8 de son avis sur la PR #221) : tant que la trace d'accès n'existe pas côté serveur, le détail d'une remise (PR #221) ne sert pas sur des données réelles de chauffeurs.

### Conformité

- Registre des traitements, T2 : motif d'annulation, destinataires (dont le gestionnaire de flotte, point 3), conservation.
- Registre des traitements, T5 : motif d'écart réservé (point 4), trace d'accès aux encaissements d'une remise et sa conservation de 3 mois (points 5 et 6).
- Note d'information des chauffeurs : motifs lus au back-office (point 3), trace d'accès aux motifs d'écart (point 5).

### Product owner

- Backlog `docs/backlog/lot-1.md` aligné : L1-FLT-02 (point 1), L1-RID-04 (points 2 et 3), L1-DRV-02 (points 4 à 6).
- Questions ouvertes ci-dessus rappelées au point quotidien jusqu'à leur réponse.
