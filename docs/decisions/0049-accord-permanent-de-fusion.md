# 0049 — Accord permanent du product owner titulaire sur les pull requests `validation-humaine`

- Statut : acceptée
- Date : 8 novembre 2026
- Décideur : Moustapha, product owner titulaire

## Contexte

L'ADR 0008 (point 2) subordonne la fusion d'une pull request `validation-humaine` à la revue de l'agent `conformite` et à l'accord écrit du product owner titulaire, donné pour chaque pull request. Le 8 novembre 2026, après les accords donnés sur les pull requests #245 et #246, le product owner titulaire a écrit : « Dorénavant je donne mon accord automatiquement dès que c'est ok Codex, ne me demander accord que si 2 choix à faire ou plusieurs. »

## Décision

1. **Accord permanent.** L'accord écrit du product owner titulaire est donné d'avance à toute pull request `validation-humaine` qui remplit toutes les conditions de fusion :
   - revue Codex faite sur le dernier commit, aucune remarque P0 ou P1 ouverte, chaque fil a une réponse ;
   - CI verte, aucun conflit, issue liée, grille cochée ;
   - avis de l'agent `conformite` joint sur le dernier état, et ce qu'il demande de corriger dans la pull request corrigé ;
   - relecture de l'agent `design` jointe si la pull request touche un écran ou un visuel.
2. **Exception : un choix ouvert.** L'agent `product-owner` ne fusionne pas et demande l'accord du product owner titulaire quand la pull request porte un choix non tranché entre deux options ou plus : une question de comportement que la pull request applique sans décision écrite (ADR, contrat, critère d'acceptation), ou une contradiction entre sources de vérité qu'elle tranche de fait. La demande donne les options et la recommandation ; une réponse d'un mot suffit.
3. **Questions qui ne bloquent pas.** Une question ouverte qui porte sur une suite hors de la pull request (contrat à mettre à jour, registre, autre écran) ne bloque pas la fusion. Elle reste ouverte dans l'issue et dans le point quotidien.
4. **Trace.** À chaque fusion faite sous cet accord, l'agent `product-owner` écrit dans la pull request qu'elle est fusionnée sous l'ADR 0049, et la liste dans le point quotidien.

## Ce qui ne change pas

- La revue de l'agent `conformite` reste obligatoire avant toute fusion `validation-humaine`.
- Les points de contrôle humains de `CLAUDE.md` autres que la fusion restent humains : payer, signer, secrets réels, déploiement en production, publication sur les stores, paiements réels.
- Modifier une décision ou le périmètre d'un lot reste réservé au product owner titulaire.

## Conséquences

- Complète l'ADR 0008, point 2 : l'accord écrit pour chaque pull request n'est plus demandé, sauf choix ouvert.
- `CLAUDE.md` et `.claude/agents/product-owner.md` sont mis à jour en conséquence.
- Risque accepté : une pull request sensible est fusionnée sans lecture humaine. Il reste couvert par la revue Codex, la revue `conformite`, la CI et la relecture humaine recommandée avant l'ouverture au public (ADR 0008, « Conséquences »).
