# 0006 — Monolithe modulaire Spring Boot

- Statut : acceptée
- Date : 21 octobre 2026
- Décideur : Moustapha, product owner, sur proposition de l'architecture

## Décision

Le cœur applicatif est un monolithe modulaire Spring Boot 3 avec Spring Modulith, une seule base PostgreSQL (PostGIS, TimescaleDB), Keycloak pour l'identité, dans un dépôt unique.

## Conséquences

- Un seul déploiement à opérer pour une équipe en montée en compétence.
- Frontières de modules vérifiées par les tests (`ApplicationModules.verify()`), pour pouvoir extraire un module en service plus tard.
- Pas de Redis ni de file de messages tant que la flotte reste sous quelques dizaines de véhicules.
