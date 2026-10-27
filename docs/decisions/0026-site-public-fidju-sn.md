# 0026 — Site public sur fidju.sn réalisé par l'équipe

- Statut : acceptée
- Date : 26 octobre 2026
- Décideur : Moustapha, product owner (réponse écrite au point du 26 octobre 2026, décision 2, issue #11)

## Contexte

Apple exige, pour inscrire une organisation, un site web public et fonctionnel sur le domaine de l'organisation ; une page quasi vide ou une page du bureau d'enregistrement est refusée. Google Play demande un site déclaré dans le profil et vérifié dans Google Search Console. Les deux stores demandent aussi l'adresse d'une politique de confidentialité (point M20 du dossier CDP). Aucun site n'existe sur `fidju.sn` et aucune story n'en prévoyait.

Options présentées : (A) l'équipe réalise une page de présentation et la politique de confidentialité, en story du lot 0 ; (B) le client fait faire le site par un autre prestataire.

## Décision

- **Option A.** L'équipe réalise le site public sur `fidju.sn` : une page de présentation et la politique de confidentialité.
- Le site fait l'objet d'une story du lot 0, **L0-08** (#81), à livrer avant le 5 novembre 2026.

## Conséquences

- Le périmètre du lot 0 reçoit la story L0-08, après la sortie G1 (ADR 0025).
- La politique de confidentialité reprend le registre des traitements et le dossier CDP. La story porte `validation-humaine` : revue de l'agent `conformite` et accord du product owner titulaire avant la mise en ligne.
- Le lieu d'hébergement du site reste à choisir (question ouverte de #81).
- Le site sert de référence pour Apple, Google Play (Search Console) et Wave.
