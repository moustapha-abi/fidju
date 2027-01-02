# 0098 — Un agent `securite` dédié, avec un contrôle hebdomadaire

- Statut : acceptée
- Date : 2 janvier 2027
- Décideur : Moustapha, product owner titulaire. Question posée le 2 janvier 2027 : « on ne devrait pas avoir agent expert cybersécurité aussi ? » ; réponse écrite aux options A, B et C, 17 h 55 UTC, texte exact : « A ».

## Contexte

L'agent `conformite` porte à la fois la conformité et la sécurité, surtout à l'occasion des pull requests `validation-humaine`. Aucun contrôle régulier ne couvre les dépendances, les images, la CI, le serveur de recette et les accès pris ensemble. Le 2 janvier 2027, la faille critique d'un outil de construction (`vite`, issue #919) a été relevée par hasard, en marge d'une autre pull request.

## Décision

1. Un agent `securite` (`.claude/agents/securite.md`) rejoint l'équipe.
2. Il fait un **contrôle chaque semaine** et un **audit complet avant le pilote**.
3. L'agent `conformite` garde l'avis obligatoire sur les pull requests `validation-humaine`, les données personnelles, la CDP et les stores. Les conditions de fusion (ADR 0008, ADR 0049) ne changent pas.
4. Le dépôt étant public, une faille exploitable non corrigée n'y est jamais décrite : elle est remise au product owner titulaire par un canal privé.
5. Aucun test intrusif sans accord écrit du titulaire pour ce test précis.

## Options écartées

- **B**, agent appelé à la demande : plus économe, mais une faille peut passer inaperçue entre deux appels.
- **C**, organisation inchangée : personne ne surveille l'ensemble.

## Conséquences

- `CLAUDE.md` : ligne de l'agent, modèle utilisé, dossier `docs/securite/`.
- Cet agent ne remplace pas un test d'intrusion par un professionnel, recommandé avant l'ouverture au public.
