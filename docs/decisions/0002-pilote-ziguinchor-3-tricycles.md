# 0002 — Pilote à Ziguinchor avec 3 tricycles

- Statut : acceptée
- Date : 21 octobre 2026
- Décideur : Moustapha, product owner

## Décision

Le pilote couvre Ziguinchor ville avec 3 tricycles.

## Conséquences

- Pas de Redis ni de file de messages : PostgreSQL avec PostGIS suffit pour l'attribution et le suivi.
- Le dispatch opérateur sera fréquent (aucun tricycle libre) : l'opérateur doit pouvoir proposer une attente ou un rappel.
- La course hélée sera probablement le premier canal : elle est au lot 1.
- Couverture OpenStreetMap de Ziguinchor à vérifier et à enrichir avec des repères locaux.
- Langues : français et wolof au lot 1 ; besoin en diola ou en mandinka à vérifier sur le terrain.
- Autorisations de circulation des tricycles passagers à vérifier auprès de la commune avant le lancement.
