# 0067 — Information du passager et lien vers la politique de confidentialité sur l'écran du numéro

- Statut : acceptée
- Date : 22 novembre 2026
- Décideur : Moustapha, product owner titulaire. Réponse écrite du 22 novembre 2026 (heure de Dakar), dans la conversation de travail avec l'agent `product-owner` : « Oui, ce texte, tout de suite (Recommandé) », à la question de l'ajout, sous le champ du numéro, du texte « Votre numéro sert à vous connecter et à suivre vos courses. Kanuuren SUARL, exploitant de FIDJU, en est responsable. », suivi d'un lien « Politique de confidentialité » (options écartées : « Oui, mais je change le texte » ; « Plus tard, avant les vrais passagers »).
- Complète : L1-ACC-01 (connexion par numéro de téléphone), ADR 0061 (connexion au moment de commander).
- Numérotation : 0067 était libre sur `main` le 22 novembre 2026 (dernière ADR : 0066).
- Source : avis de l'agent `conformite` sur la PR #398, réserve R1 : https://github.com/moustapha-abi/fidju/pull/398#issuecomment-7084062913

## Contexte

L'écran de l'app passager où le passager saisit son numéro ne disait ni qui traite ce numéro ni pour quoi faire, et ne donnait pas accès à la politique de confidentialité. La loi n° 2008-12 sur la protection des données personnelles demande cette information au moment de la collecte ; Google Play et l'App Store exigent un lien vers la politique dans l'app.

## Décision

1. Sous le champ du numéro, l'app passager affiche exactement : « Votre numéro sert à vous connecter et à suivre vos courses. Kanuuren SUARL, exploitant de FIDJU, en est responsable. »
2. Ce texte est suivi d'un lien « Politique de confidentialité » qui ouvre https://fidju.sn/confidentialite dans le navigateur du téléphone.
3. Le changement est fait dans la PR #398 (connexion du passager), déjà en correction.

La formulation peut être ajustée plus tard après l'avis du juriste, par une nouvelle décision.

## Conséquences

- `docs/backlog/lot-1.md` : critère ajouté à L1-ACC-01.
- Agent `mobile` : texte dans `app_fr.arb`, lien d'au moins 48 dp, test du texte et de l'adresse.
