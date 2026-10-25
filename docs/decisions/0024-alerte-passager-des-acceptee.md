# 0024 — Alerte du passager disponible dès l'acceptation de la course

- Statut : acceptée
- Date : 25 octobre 2026
- Décideur : Moustapha, product owner (accord écrit du 25 octobre 2026 en réponse au point quotidien, décision 4 ; PR #67, question 4)

## Contexte

L1-SAF-01 prévoit une alerte « pendant une course ». Le prototype de la PR #67, d'après la maquette 3, propose l'alerte au passager dès l'état `ACCEPTEE`. Le passager attend alors le tricycle au point de départ.

La revue de conformité de la PR #67 recommande d'accepter ce choix et de l'inscrire dans L1-SAF-01.

## Décision

Le passager peut déclencher l'alerte dans les états `ACCEPTEE`, `SUR_PLACE` et `EN_COURSE`.

## Conséquences

- L1-SAF-01 reçoit ces états. Les autres critères s'appliquent tels quels : confirmation avant l'envoi, réception immédiate par l'opérateur, SMS si le back-office n'accuse pas réception.
- Côté chauffeur, l'alerte reste disponible pendant la course, comme dans le prototype. Cette décision ne modifie pas ce cas.
- La promesse « Il vous rappelle tout de suite » reste à trancher avec #59.
