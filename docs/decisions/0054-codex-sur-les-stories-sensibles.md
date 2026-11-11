# 0054 — Codex implémente aussi les stories sensibles, sous revues obligatoires

- Statut : acceptée
- Date : 12 novembre 2026
- Décideur : Moustapha, product owner titulaire. Messages écrits du 11 novembre 2026 : « il faut confier plus de choses à codex » (23 h 23, heure de Dakar), puis, à la question « Jusqu'où lui confier du travail ? » posée avec deux options (« Élargir, avec revues » ou « Garder le périmètre, plus de volume »), réponse : « Élargir, avec revues ».
- Remplace en partie : ADR 0050, point 3 (périmètre exclu), pour les stories `validation-humaine`. Le reste de l'ADR 0050 est inchangé.

## Contexte

L'ADR 0050 confie à Codex des tâches bornées et exclut toute pull request `validation-humaine` (paiement, authentification, données personnelles, positions GPS). Or l'essentiel du reste à faire du lot 1, et en particulier les deux apps mobiles, touche à ces sujets : connexion, commande, suivi, paiement, envoi des positions.

Depuis le 8 novembre 2026, le développement par les agents est presque à l'arrêt : la limite d'usage de l'abonnement qui les fait tourner est atteinte (point quotidien du 11 novembre en échec pour cette raison, aucun commit de code entre le 8 novembre 14 h 21 UTC et le 10 novembre). Le planning de référence (`docs/backlog/planning-lot-1.md`, ADR 0052) vise un lot 1 livré au 22 décembre 2026. Codex tourne sur un abonnement séparé.

## Décision

1. **Périmètre élargi.** Codex peut implémenter, sur mission écrite (`docs/codex/missions.md`), les stories et parties de stories qui portent le label `validation-humaine`, apps mobiles comprises.
2. **Toujours exclu** : `docs/decisions/`, toute décision d'architecture, de produit ou d'UX non écrite, la création ou la lecture de secrets réels, l'usage de clés de production, les workflows de CI et de déploiement. Le contrat d'API (`docs/api/openapi.yaml`) et le modèle de données (migrations Flyway) ne changent que par l'agent `architecte` ou l'agent du dossier ; une mission qui en aurait besoin s'arrête et l'écrit dans l'issue.
3. **Revues obligatoires avant fusion** pour une pull request `validation-humaine` écrite par Codex, sans exception :
   - relecture complète du diff par l'agent du dossier (`backend`, `mobile`, `backoffice` ou `devops`) contre les critères d'acceptation, le contrat et `CLAUDE.md` ;
   - avis de l'agent `conformite` sur le dernier état, et corrections qu'il demande faites ;
   - revue `@codex review` par une session Codex distincte de celle qui a écrit le code (ADR 0050, point 5) ;
   - relecture de l'agent `design` si un écran est touché ;
   - CI verte, grille cochée.
4. **Accord du product owner titulaire** : inchangé. L'accord permanent de l'ADR 0049 s'applique quand toutes ces conditions sont réunies ; un choix ouvert lui est posé.
5. **Missions plus grandes, découpées.** Une mission couvre une partie de story relisible en 30 minutes. La mission cite les critères d'acceptation, les fichiers de référence (contrat par plage de lignes, maquettes, charte, logo), les dossiers autorisés, et demande de s'arrêter et d'écrire dans l'issue en cas de contradiction ou de choix de produit.
6. **Priorité des missions** : le chemin critique du planning de référence d'abord, en particulier le socle et les parcours des deux apps mobiles.

## Conséquences

- `CLAUDE.md`, section « Codex implémente des tâches bornées » : alignée sur cette ADR.
- `docs/codex/missions.md` : la vague suivante de missions est préparée par l'agent `product-owner` selon le planning, avec les revues du point 3.
- La charge des revues `conformite` et des relectures d'agents demeure sur l'abonnement des agents : elle est plus faible que l'écriture du code, mais non nulle. Le point quotidien suit le nombre de pull requests Codex ouvertes, relues et fusionnées.
- Une relecture par un développeur expérimenté reste recommandée avant l'ouverture au public (`CLAUDE.md`).
