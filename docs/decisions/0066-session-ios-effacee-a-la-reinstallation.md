# 0066 — Session de l'app passager effacée à la réinstallation sur iOS (story L1-ACC-04)

- Statut : acceptée
- Date : 22 novembre 2026
- Décideur : Moustapha, product owner titulaire. Réponse écrite du 22 novembre 2026 (heure de Dakar), dans la conversation de travail avec l'agent `product-owner` : « Petite story au lot 1 (Recommandé) », à la question « Sur iPhone, la connexion d'un passager peut survivre à la désinstallation de l'app : s'il la réinstalle, il peut se retrouver connecté sans ressaisir de code (Android n'est pas concerné). Sans risque tant qu'aucun vrai passager n'utilise l'app iOS. Que fait-on ? » (option écartée : « Accepter le risque au pilote »).
- Complète : ADR 0013 (périmètre du lot 1), en y ajoutant une story ; ADR 0052 (planning du lot 1).
- Numérotation : 0066 était libre sur `main` le 22 novembre 2026 (dernière ADR : 0065).
- Source : avis de l'agent `conformite` sur la PR #392 (session et jetons), réserve R1 : https://github.com/moustapha-abi/fidju/pull/392#issuecomment-7082936517

## Contexte

La PR #392 range les jetons de session dans le stockage sécurisé du système. Sur iOS, une entrée du trousseau (Keychain) survit à la désinstallation de l'app : une réinstallation peut retrouver la session tant que le jeton de renouvellement est valable. Sur Android, la désinstallation efface tout. L'app chauffeur ne tourne que sur Android (ADR 0056) : seule l'app passager sur iPhone est concernée. Le correctif demande un marqueur de premier lancement, hors du périmètre de la mission 5.

## Décision

1. **Nouvelle story L1-ACC-04, au lot 1, priorité P0** : au premier lancement de l'app passager après installation, l'app efface les jetons de session et le dernier utilisateur connu, puis pose un marqueur de premier lancement.
2. **Elle est fusionnée avant toute diffusion de l'app passager iOS à de vrais passagers** (TestFlight externe ou App Store).

Option écartée : accepter le risque pendant tout le pilote.

## Conséquences

- `docs/backlog/lot-1.md` : story L1-ACC-04 ajoutée ; mention en tête.
- L'emplacement du marqueur (préférences ou fichier, hors du trousseau) est choisi par l'agent `architecte` avec l'agent `mobile`. La PR porte le label `validation-humaine` (authentification).
- La durée de session du client Keycloak `fidju-passenger-app` n'est fixée ni dans le royaume ni dans les décisions ; elle borne ce risque et sera proposée par l'agent `architecte`, puis soumise au titulaire.
