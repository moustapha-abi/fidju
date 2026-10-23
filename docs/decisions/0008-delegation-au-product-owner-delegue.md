# 0008 — Délégation de la fusion et des actions humaines à l'agent product owner

- Statut : acceptée
- Date : 23 octobre 2026
- Décideur : Moustapha, product owner

## Contexte

Le product owner titulaire ne relit pas de code et ne veut pas porter lui-même la fusion des pull requests ni le suivi des actions humaines du backlog (L0-H1 à L0-H9). Il veut lire le point quotidien et n'intervenir que pour arbitrer. Jusqu'ici, `CLAUDE.md` réservait toute fusion dans `main` à un relecteur humain.

## Décision

1. **Fusion.** L'agent `product-owner` fusionne dans `main` une pull request quand toutes ces conditions sont remplies :
   - revue Codex faite sur le dernier commit, aucune remarque P0 ou P1 ouverte, chaque fil a une réponse ;
   - CI verte quand elle existe, aucun conflit ;
   - grille du modèle de pull request cochée, issue liée.
2. **Pull requests sensibles.** Une pull request `validation-humaine` (paiement, authentification, données personnelles, positions GPS) n'est fusionnée qu'après la revue de l'agent `conformite` et l'accord écrit du product owner titulaire, donné en réponse au point quotidien ou dans la pull request.
3. **Actions humaines.** L'agent `product-owner` pilote chaque action humaine du backlog : il prépare l'analyse, les options et sa recommandation, rédige les messages et dossiers prêts à envoyer, et suit l'avancement. Le product owner titulaire ne fait que choisir parmi des options ou réaliser l'étape qu'aucun agent ne peut faire.
4. **Arbitrages.** Chaque arbitrage remonte en tête du point quotidien, en une ligne, avec deux ou trois options et la recommandation de l'agent. Une réponse d'un mot suffit.

## Ce qui reste humain

- Payer, signer, accepter des conditions, prouver une identité : comptes Apple et Google Play, contrats Wave et Orange Money, commande du serveur OVHcloud, déclaration CDP, autorisations communales.
- Créer ou détenir des secrets réels, déployer en production, publier sur les stores, activer les paiements réels.
- Les arbitrages produit et le périmètre des lots.

Les agents préparent ces étapes jusqu'au dernier geste (brouillon de message, formulaire pré-rempli, liste de pièces), sans l'accomplir.

## Conséquences

- La relecture d'un développeur expérimenté n'est plus obligatoire avant fusion. Elle est remplacée par la revue Codex, la revue `conformite` et l'accord du product owner pour les pull requests sensibles. Risque accepté : aucun développeur humain ne relit le code de paiement ou d'authentification avant la mise en production. Une relecture humaine de ce code reste recommandée avant l'ouverture au public.
- Le point quotidien liste les fusions faites par l'agent, avec le lien de chaque pull request.
- Remplace, dans `CLAUDE.md`, `AGENTS.md` et `README.md`, la règle « seul un relecteur humain fusionne ».
