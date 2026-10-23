# 0011 — La remise de caisse est créée par le système

- Statut : acceptée
- Date : 23 octobre 2026
- Décideur : Moustapha, product owner (arbitrage écrit du product owner du 23 octobre 2026)

## Contexte

La story L1-DRV-02 ne disait pas qui crée la remise de caisse d'un service : le chauffeur depuis la tablette, le gestionnaire au back-office, ou le système à la fermeture du service. Le contrat d'API v1 autorisait le chauffeur et le gestionnaire à la créer, en attendant l'arbitrage.

## Décision

- À la fermeture d'un service, le système crée automatiquement la remise de caisse. Le montant attendu est la somme des courses du service payées en espèces, chacune comptée à son prix annoncé moins l'éventuelle réduction promotionnelle.
- Le gestionnaire saisit le montant effectivement remis et valide. Un écart non nul exige un commentaire. La validation est journalisée.
- Ni le chauffeur ni le gestionnaire ne créent une remise à la main.

## Conséquences

- La route de création manuelle d'une remise de caisse disparaît du contrat d'API. La lecture reste ouverte au chauffeur pour ses propres remises, au gestionnaire et à l'administrateur ; la validation reste réservée au gestionnaire.
- Chaque service fermé a exactement une remise, même quand aucune course n'a été payée en espèces (montant attendu nul).
- Le récapitulatif renvoyé à la fermeture du service donne l'identifiant de la remise créée.
- La remise affiche aussi la somme des montants déclarés par le chauffeur à chaque encaissement : les écarts déclarés avec un motif restent visibles du gestionnaire.
- Un encaissement en espèces rejoué après une coupure réseau, alors que la remise attend encore sa validation, recalcule le montant attendu. Une fois la remise validée, un encaissement tardif est refusé et la course reste dans la liste des courses non payées pour traitement.
- Cette décision précise la conséquence de l'ADR 0007 sur le calcul de la caisse attendue, en y ajoutant la réduction promotionnelle (ADR 0012).
