# 0047 — Arbitrages du 6 novembre 2026 : fusions sensibles, réponses mémorisées et D-U-N-S

- Statut : acceptée
- Date : 7 novembre 2026 (consignation de réponses écrites du 6 novembre 2026, déjà appliquées pour les fusions)
- Décideur : Moustapha, product owner titulaire. Réponses données le 6 novembre 2026 vers 8 h (heure de Dakar), en direct dans la session de l'agent `product-owner`, aux sept décisions du point quotidien du jour (`docs/rapports/2026-11-06.md`, branche `rapports`, section « Mise à jour du 6 novembre »).
- Complète : ADR 0008 (fusion des PR `validation-humaine`), ADR 0035 (purge des estimations de prix). Aucune décision existante n'est remplacée.

## Contexte

Le point du 6 novembre posait sept décisions : la fusion de quatre PR `validation-humaine` (#200, #201, #203, #207) avec, pour trois d'entre elles, une question de comportement ; la confirmation d'accords de fusion non consignés (#189 à #194 et #197, fusionnées le 5 novembre au soir) ; la durée de conservation des réponses mémorisées des routes idempotentes (#115) ; la réception du numéro D-U-N-S (L0-H2, #11).

## Décision

1. **PR #200** (encaissement en espèces, L1-PAY-01 partie 1) : accord de fusion. Fusionnée le 6 novembre 2026 (`951962b`).
2. **PR #203** (alerte tablette silencieuse, L1-TRK-02 partie 1) : accord de fusion, **option B** : l'alerte ne porte que la position du service en cours, jamais celle d'un service précédent. Fusionnée le 6 novembre 2026 (`df324a0`).
3. **PR #207** (arrivée et démarrage de la course, L1-RID-04 partie 3a) : accord de fusion ; **oui**, le rejeu d'une requête idempotente suit les droits actuels du chauffeur (numéro du passager retiré après `SUR_PLACE`). Fusionnée le 6 novembre 2026 (`4a99a75`).
4. **PR #201** (liste des chauffeurs au back-office, L1-DSP-02 partie 2c) : accord de fusion, **option B** : l'opérateur voit l'état de tous les comptes, comme la PR. Fusionnée le 6 novembre 2026 (`445f0a6`).
5. **Accords de fusion des PR #189, #190, #191, #192, #193, #194 et #197** (fusionnées le 5 novembre au soir) : **oui**, accords donnés hors GitHub, confirmés.
6. **Conservation des réponses mémorisées** des routes idempotentes (issue #115) : **30 jours**, puis suppression. La réponse portait sur les réponses mémorisées de tous les modules ; elle vaut donc aussi pour `payment_idempotent_requests.response_body`, qui garde une copie du motif d'écart (avis de conformité sur #225, constat 3).
7. **D-U-N-S** (L0-H2, #11) : numéro pas encore reçu le 6 novembre ; attente jusqu'au 13 novembre, puis relance de Dun & Bradstreet.

## Questions ouvertes

- **`pricing_idempotent_requests`** : l'ADR 0035 fixe sa suppression à 24 heures après `created_at`. Le point 6 (« tous modules ») ne dit pas s'il remplace cette durée. Tant que le product owner titulaire n'a pas répondu, l'ADR 0035 s'applique à cette table et le point 6 aux autres.
- Avis du juriste sur la durée de 30 jours : recommandé avant toute donnée réelle (réserve du point du 6 novembre).

## Conséquences

- **Architecte** : écrire la durée de 30 jours dans la section « Idempotence » du contrat et dans le dossier de conception (#115).
- **Back-end** : tâche planifiée de purge des tables de réponses mémorisées (`driver_idempotent_requests`, `payment_idempotent_requests`, et la table commune de #115 quand elle existe), avec test, avant toute donnée réelle.
- **Conformité** : durée reportée au registre des traitements (T5 pour le paiement, et traitements concernés).
- **Product owner** : les PR `validation-humaine` dont l'accord a été donné en session portent désormais un commentaire d'accord avant la fusion (déjà fait pour #203, #207, #209 à #213, #219 et #220).
