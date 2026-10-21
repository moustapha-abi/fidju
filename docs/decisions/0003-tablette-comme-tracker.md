# 0003 — La tablette du tricycle sert de tracker GPS

- Statut : acceptée
- Date : 21 octobre 2026
- Décideur : Moustapha, product owner

## Contexte

L'offre initiale prévoyait des boîtiers GPS dédiés (Teltonika FMB920, Concox GT06N, Coban TK303) avec immobilisation à distance.

## Décision

Chaque tricycle porte une tablette Android fixe, avec sa propre carte SIM. Elle fait tourner l'app chauffeur et fournit la position GPS. Pas de boîtier dédié au pilote.

## Conséquences

- Pas de passerelle IoT ni de décodage de protocole constructeur : la tablette envoie ses positions par l'API du cœur.
- Pas d'immobilisation à distance au pilote. Si le besoin apparaît, un boîtier à relais sera ajouté par une passerelle séparée ; la colonne `source` des positions le prévoit.
- La tablette devient critique : mode kiosque (MDM), alimentation câblée, fixation antivol, alerte « tablette silencieuse », tablette de rechange.
