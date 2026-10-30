# 0031 — Paramètres du code SMS de connexion du passager

- Statut : acceptée
- Date : 29 octobre 2026
- Décideur : Moustapha, product owner (réponse au point du 29 octobre 2026, décision 4, issue #90)

## Contexte

La story L1-ACC-01 (#90) connecte le passager par son numéro de téléphone et un code reçu par SMS. Le contrat de la partie 1 (PR #91) prévoit un code sans jeton mémorisé et un blocage par numéro, sans en fixer les valeurs. L'agent `conformite` a proposé des valeurs.

Options présentées : valeurs proposées par la conformité, ou d'autres valeurs. Recommandation de l'agent : valeurs proposées.

## Décision

- Code de **6 chiffres**, valable **5 minutes**.
- **5 essais** erronés au plus, puis **blocage de 15 minutes** du numéro.
- **3 demandes de code** au plus par numéro et par heure.
- Le compteur d'essais est remis à zéro à la fin du blocage.

## Conséquences

- La partie 2 de L1-ACC-01 (agent `backend`) applique ces valeurs ; elles sont paramétrables, avec ces valeurs par défaut, et testées.
- Volume de SMS : 3 demandes par heure au plus limitent le coût d'un abus par numéro ; le choix du fournisseur (L0-H9, #18) n'en dépend pas.
- Les messages d'erreur de l'app passager (code expiré, essais épuisés, trop de demandes) sont à prévoir dans les fichiers de traduction `fr` et `wo`.
