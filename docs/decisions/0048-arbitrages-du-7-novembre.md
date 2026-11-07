# 0048 — Arbitrages du 7 novembre 2026 : fusions de la caisse, trace d'accès, MDM et réponses mémorisées du calcul de prix

- Statut : acceptée
- Date : 7 novembre 2026
- Décideur : Moustapha, product owner titulaire. Réponse écrite donnée le 7 novembre 2026 au matin, en direct dans la session de l'agent `product-owner`, au point quotidien du jour (`docs/rapports/2026-11-07.md`, branche `rapports`) : « Ok pour le 6 points », précisé dans la même session : décisions 1 à 6, selon les recommandations du point.
- Complète : ADR 0008, ADR 0035, ADR 0046, ADR 0047. Aucune décision existante n'est remplacée.

## Contexte

Le point du 7 novembre posait sept décisions. Les décisions 1 à 6 ont reçu la réponse ci-dessous ; la décision 7 (L0-H3, ouverture du compte marchand Wave) reste ouverte.

## Décision

1. **PR #225** (motif d'écart réservé dans le cœur, L1-DRV-02 partie 5) : accord de fusion. Fusionnée le 7 novembre 2026 (`5bb046e`).
2. **PR #221** (encaissements et véhicule dans le détail d'une remise, partie 4b) : accord de fusion. Fusionnée le 7 novembre 2026 (`40150d5`). L'écran ne sert pas sur des données réelles de chauffeurs tant que la trace d'accès n'est pas codée ; la purge de la trace est ajoutée à cette condition par la réserve 12 de l'avis de conformité sur la PR #228.
3. **PR #226** (contrat 3.5.1, trace d'accès de `listCashHandoverPayments`) : accord de fusion. Fusionnée le 7 novembre 2026 (`6788d22`).
   - **Q42 : A.** Si l'écriture de la trace échoue, la lecture est refusée (réponse 5xx) ; aucun encaissement ni motif n'est servi sans trace.
   - **Q43 : A.** Une ligne de trace par page lue (réponse 200).
4. **PR #227** (ADR 0046) : accord de fusion. Fusionnée le 7 novembre 2026 (`b86ab9e`). **`ADMIN` absent de `getRide` : A, voulu.** L'administrateur ne voit pas le motif d'annulation d'une course ; le contrat n'est pas modifié.
5. **MDM et tablette d'essai** (PR #223, ADR 0045 en relecture) : réponses aux cinq questions de l'avis de conformité.
   1. Mode « appareil perdu » : **exclu du pilote**.
   2. Compte de réactivation : **au nom de Kanuuren SUARL**.
   3. Transfert des comptes MDM à Kanuuren SUARL : **à la commande en série**.
   4. Édition Professional de la MDM : **décidée à la commande en série**.
   5. Service de localisation de Google : **coupé si l'essai montre qu'il ne dégrade pas le premier point**.

   La PR #223 reste soumise à la correction des réserves R1 à R7 de la conformité avant fusion.
6. **`pricing_idempotent_requests`** : **A**, la suppression 24 heures après `created_at` (ADR 0035) est maintenue. La durée de 30 jours (ADR 0047, point 6) s'applique aux autres tables de réponses mémorisées.

## Conséquences

- **Back-end** : trace d'accès de `listCashHandoverPayments` selon le contrat 3.5.1, Q42 et Q43, avec purge à 3 mois et `REVOKE` ; tests demandés par l'avis de conformité de #226.
- **Product owner** : PR #223 à mettre à jour (réserves R1 à R7 et réponses du point 5), puis nouvel avis de conformité et accord du titulaire avant fusion.
- **Conformité** : registre T5 et T9 (trace et conservation), note d'information des chauffeurs ; mode « appareil perdu » noté comme non utilisé au pilote.
- Les commentaires d'accord dans les PR #221, #225, #226 et #227 n'ont pas pu être publiés (navigateur non joignable) : la présente ADR en tient lieu.
