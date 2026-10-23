# 0008 — Paiement mobile après la course

- Statut : acceptée
- Date : 23 octobre 2026
- Décideur : Moustapha, product owner (arbitrage écrit du product owner du 23 octobre 2026)

## Contexte

La story L1-PAY-02 laissait ouvert le moment du paiement Wave : avant la course, à la commande, ou après la course. Le contrat d'API v1 rendait les statuts de course autorisant l'initiation d'un paiement mobile configurables, en attendant l'arbitrage. Un paiement avant la course oblige à rembourser chaque annulation ; un paiement après la course demande une solution de repli si le passager ne paie pas.

## Décision

- Le passager choisit son mode de paiement (Wave, Orange Money au lot 2, ou espèces) au moment de commander. C'est une intention : rien n'est débité à la commande.
- Le paiement mobile est déclenché après la course, quand elle passe au statut `TERMINEE`. Le passager valide le paiement depuis l'app ; la notification serveur du fournisseur fait passer la course à `PAYEE`.
- Si le paiement mobile échoue, est abandonné ou n'aboutit pas dans un délai paramétrable, le chauffeur encaisse en espèces depuis la tablette. Pendant l'attente, la tablette affiche « Paiement Wave en attente » avec le bouton « Encaisser en espèces ».
- Une course terminée et non payée reste `TERMINEE`. Elle apparaît au back-office dans une liste « Courses non payées » pour suivi.
- Le délai d'attente du paiement est un paramètre d'administration. Sa valeur reste à fixer.

## Conséquences

- L'initiation d'un paiement mobile n'est acceptée que pour une course `TERMINEE`. Les autres statuts renvoient `409 PAYMENT_NOT_ALLOWED_IN_STATUS`.
- Le montant demandé est le montant dû de la course : prix annoncé moins l'éventuelle réduction d'un code promotionnel (ADR 0012).
- Une annulation avant la prise en charge n'entraîne aucun remboursement, puisque rien n'a été débité.
- Le délai d'attente court à partir du passage de la course à `TERMINEE`. Son échéance est portée par la course et poussée en temps réel à la tablette et à l'app passager.
- Un encaissement en espèces annule le paiement mobile encore en attente. Si le fournisseur confirme plus tard ce paiement annulé, l'opération est signalée pour rapprochement et remboursée selon L1-PAY-03.
- Le cycle des statuts de course ne change pas (`TERMINEE` → `PAYEE`). Le paiement a son propre statut, distinct de celui de la course.
- Nouveaux éléments du contrat d'API : paramètres de paiement (`getPaymentSettings`, `updatePaymentSettings`), liste des courses non payées (`listUnpaidRides`), messages temps réel de paiement en attente, de délai dépassé et de paiement reçu.
