# 0001 — Chauffeurs salariés de FIDJU

- Statut : acceptée
- Date : 21 octobre 2026
- Décideur : Moustapha, product owner

## Contexte

L'offre initiale envisageait plusieurs modèles : location aux livreurs indépendants, versement journalier, location-vente.

## Décision

Les chauffeurs du pilote sont salariés de FIDJU.

## Conséquences

- Pas de versement journalier ni de commission par course : le module `driver` gère des services (pointage début et fin) et une remise de caisse des espèces en fin de service, validée par le gestionnaire.
- Les paiements Wave et Orange Money arrivent directement sur le compte de FIDJU ; aucun reversement vers les chauffeurs.
- Géolocalisation de salariés : limitée aux heures de service, information écrite préalable de chaque chauffeur (voir ADR 0004 et le dossier CDP).
