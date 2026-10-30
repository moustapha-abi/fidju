# 0032 — Orange Money par contrat direct avec Sonatel

- Statut : acceptée
- Date : 30 octobre 2026
- Décideur : Moustapha, product owner (réponse au point du 30 octobre 2026, décision 2, issue #12)

## Contexte

Le paiement par Orange Money est prévu au lot 2 (action humaine L0-H3). Selon une source non officielle, l'ouverture d'un compte marchand avec accès aux API prend de 2 à 4 semaines. Les frais annoncés sont de 2 % sous 1 million de FCFA encaissés par mois. Sonatel ne publie en ligne ni sa procédure ni ses frais.

Options présentées :
- **(A) contrat direct avec Sonatel** ;
- **(B) agrégateur local**, un seul contrat pour Wave et Orange Money ;
- **(C) attendre le début du lot 2.**

Recommandation de l'agent : A.

## Décision

- **Option A.** Kanuuren SUARL ouvre un compte marchand Orange Money directement chez Sonatel, avec accès aux API de paiement.
- La demande est envoyée dès maintenant, sans attendre le lot 2, pour couvrir le délai d'activation. Elle part la semaine du 2 novembre 2026, avec le message 2 à Wave, signée par le gérant.

## Conséquences

- **Aucun intermédiaire** : les données de paiement ne passent que par Wave et Sonatel. Le registre des traitements et le dossier CDP ne gagnent pas de sous-traitant.
- **Intégration** : le module `payment` porte deux intégrations directes (Wave au lot 1, Orange Money au lot 2), derrière la même interface interne. En attendant les accès de test, un bouchon local tient lieu d'API, comme pour Wave.
- **À confirmer par Sonatel** : frais, délai de reversement, plafonds, environnement de test, documentation technique. Si la réponse rend l'option A impossible ou trop lente, l'option B fera l'objet d'une nouvelle ADR.
- **Dernier geste humain** : envoi du message, ouverture du compte et signature du contrat par le gérant (ou ABI sous mandat), à la main.
