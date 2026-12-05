# 0080 — Code créé, jamais envoyé, pour un numéro hors de la liste fermée de la recette

- Statut : acceptée
- Date : 5 décembre 2026
- Décideur : Moustapha, product owner titulaire. Réponse écrite du 5 décembre 2026, dans la session de pilotage : « Accord pour les 4 PR » (PR #522, #520, #515 et #508). La PR #515 met en œuvre l'option A de la question H1 ; son accord vaut donc choix de l'option A. Options et recommandation : commentaire « Question ouverte pour le product owner titulaire (H1 de l'avis ci-dessus) » de la PR #515 et avis de l'agent `conformite` sur la même PR, point H1. La réponse suit la recommandation de l'équipe (A).
- Remplace en partie (le texte de l'ADR citée n'est pas modifié) : ADR 0062, décision 4, quatrième tiret, membre de phrase « et aucun code n'est créé pour une demande refusée ». Le reste de la décision 4 (liste fermée, plafond quotidien, refus par défaut, journal sans code ni numéro en clair, réponse qui ne révèle pas l'appartenance à la liste) reste en vigueur.
- Complète : ADR 0076, décision 1 (envoi asynchrone, `202` « envoi demandé ») ; ADR 0010 (numéros du personnel indiscernables).
- Numérotation : 0080 était libre sur `main` et sur les branches distantes le 5 décembre 2026 (dernière ADR : 0079).
- Issues et pull requests : #512, PR #515.

## Contexte

Depuis l'ADR 0076 (décision 1), le SMS du code de connexion part de façon asynchrone, après la validation de la transaction de la demande. Le filtre de la liste fermée de la recette (ADR 0062, décision 4) s'applique au moment de l'envoi. Une demande pour un numéro hors de la liste crée donc un code, haché, que le filtre refuse ensuite d'envoyer. L'agent `conformite` a relevé l'écart avec l'ADR 0062 (point H1 de son avis sur la PR #515).

## Décision

1. **Option A retenue.** Pour un numéro hors de la liste fermée de la recette, la demande de code est traitée comme pour un numéro de la liste : le code est créé et stocké haché, la demande compte dans le délai de renvoi et dans la limite par numéro, la réponse est la même (`202`, `Retry-After`). Le SMS n'est jamais envoyé : le code est inutilisable.
2. Le refus d'envoi reste journalisé selon l'ADR 0062, décision 4 : ni le code ni le numéro en clair.
3. Rien ne distingue, dans la réponse ou dans le comportement des demandes suivantes, un numéro hors de la liste d'un numéro de la liste, comme pour les numéros du personnel (ADR 0010).
4. **Option écartée : B.** Consulter la liste avant de créer le code et ne rien créer en cas de refus. Motif : avec un `202` identique, un numéro refusé échapperait au délai de renvoi et à la limite par numéro, et deux demandes rapprochées révéleraient s'il est dans la liste ; avec une réponse d'erreur, on reviendrait au `503` écarté par l'ADR 0076.

## Conséquences

- Agent `backend` : aucun changement ; la PR #515 applique déjà l'option A.
- Agent `conformite` : la ligne créée dans `otp_requests` pour un numéro refusé (une empreinte, jamais le code en clair) est couverte par la purge prévue (suite S2 de son avis sur la PR #515).
- Aucune autre ADR n'est modifiée.
