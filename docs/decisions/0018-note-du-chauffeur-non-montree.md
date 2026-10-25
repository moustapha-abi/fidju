# 0018 — Note du chauffeur non montrée au passager

- Statut : acceptée
- Date : 24 octobre 2026
- Décideur : Moustapha, product owner (arbitrage écrit du 24 octobre 2026, issue #58)

## Contexte

Le prototype affichait au passager la note moyenne du chauffeur. Il montrait aussi des initiales qui supposent le nom de famille, alors que le contrat ne le fournit pas au passager.

La revue de conformité de la PR #54 (constat C24) fait deux remarques :

- la note ne sert pas au passager, puisque le dispatch est automatique ;
- la note est l'évaluation d'un salarié.

## Décision

La note moyenne du chauffeur n'est pas montrée au passager, conformément à l'avis de la conformité.

## Conséquences

- Les écrans du passager (prototype, maquettes, app) retirent la note moyenne du chauffeur.
- L'avatar du chauffeur s'affiche avec la seule initiale de son prénom, ou avec sa photo si L1-DRV-03 la retient. Ce point est suivi dans #58.
- La notation et les commentaires restent couverts par la note d'information des chauffeurs et par le registre des traitements (#23) : finalité, usage par l'employeur, conservation.
