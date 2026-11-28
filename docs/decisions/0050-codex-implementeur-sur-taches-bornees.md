# 0050 — Codex implémente des tâches bornées, sous la revue de l'équipe

- Statut : acceptée
- Date : 8 novembre 2026 (acceptée le même jour par le product owner titulaire : « oui ADR 0050 »)
- Décideur : Moustapha, product owner titulaire

## Contexte

Codex relit aujourd'hui les pull requests (ADR 0008, `AGENTS.md`). `CLAUDE.md` lui interdit de les modifier (« `@codex address that feedback` ») et ne lui confie aucune écriture de code. Le quota de l'abonnement qui fait tourner les agents est presque épuisé (88 % le 8 novembre 2026), alors que le dépôt contient du travail mécanique que Codex, sur un abonnement séparé, peut exécuter : traductions et typographie, fichiers de configuration d'exemple, tests, code répétitif à partir du contrat d'API.

## Décision

1. **Codex peut ouvrir des pull requests** de mise en œuvre, uniquement sur une issue qui lui est confiée par une mission écrite (modèle dans `docs/codex/missions.md`) : une issue, une branche `lot<N>/<module>-<sujet-court>`, une pull request, comme pour les agents.
2. **Périmètre autorisé** : tests, traductions et typographie, fichiers `.env.example`, refactorings mécaniques sans changement de comportement, écrans et services répétitifs dont le contrat est déjà dans `docs/api/openapi.yaml`, corrections de lint et de dépendances.
3. **Périmètre exclu** : toute pull request qui porte le label `validation-humaine` (paiement, authentification, données personnelles, positions GPS), toute modification de `docs/decisions/`, du contrat d'API ou du modèle de données, toute décision d'architecture ou d'UX. Ces travaux restent aux agents.
4. **Mêmes règles que les agents** : petites pull requests, grille du modèle cochée, CI verte, tests pour le code métier, messages de commit en français au format Conventional Commits.
5. **Fusion inchangée** : seul l'agent `product-owner` fusionne, selon l'ADR 0008. La revue `@codex review` d'une pull request écrite par Codex est faite par une session Codex distincte de celle qui l'a écrite ; l'agent du dossier concerné relit le diff avant fusion.
6. **Corrections de revue** : pour une pull request ouverte par Codex, l'agent qui porte la boucle de revue peut demander à Codex de corriger ses propres remarques. Pour une pull request d'un agent, l'interdiction de `CLAUDE.md` reste en vigueur.
7. **Lecture du contrat d'API** : `docs/api/openapi.yaml` (340 Ko) n'est jamais lu en entier par un agent ; recherche ciblée (`grep`) ou lecture par plage de lignes.
8. **Modèle par agent** : champ `model` dans chaque fichier de `.claude/agents/` ; `opus` pour `architecte` et `conformite`, `sonnet` pour les autres.

## Ce qui ne change pas

- Les points de contrôle humains de `CLAUDE.md` (secrets, paiements réels, production, stores, contrats) s'appliquent à Codex comme aux agents.
- La revue de l'agent `conformite` et l'accord du product owner titulaire restent requis pour toute pull request `validation-humaine` (ADR 0008 et 0049).

## Conséquences

- Complète l'ADR 0008, point 1 : une pull request peut désormais être écrite par Codex.
- Modifie `CLAUDE.md` (section « Boucle de revue avec Codex ») et `AGENTS.md`.
- Risque accepté : du code produit par un seul outil est relu par le même outil. Il est couvert par la CI, par la relecture du diff par l'agent du dossier et par le périmètre limité du point 3.
- À réévaluer après les trois premières pull requests de Codex : qualité, nombre de tours de revue, économie de quota constatée.
