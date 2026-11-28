# 0052 — Planning de référence du lot 1 et arbitrages du 8 novembre

- Statut : acceptée
- Date : 12 novembre 2026
- Décideur : Moustapha, product owner titulaire. Trois séries de messages écrits :
  - réponses du 8 novembre 2026 aux questions D1 à D8 de la proposition de planning, données au choix parmi les options proposées par l'agent `product-owner` ;
  - réponse à la question sur la contradiction entre D1 et D7 (voir ci-dessous) ;
  - messages du 11 novembre 2026, 23 h 10, 23 h 12 et 23 h 13 (heure de Dakar) sur le fournisseur SMS.
- Complète : ADR 0002, 0008, 0013, 0025, 0031, 0049, 0050. Modifie, pour deux stories, le périmètre du lot 1 fixé par l'ADR 0013 (point 2).
- Numérotation : 0052 était libre sur `main` et sur les branches distantes le 12 novembre 2026. Le numéro 0042 reste pris par un brouillon (branche `lot1/decisions-arbitrages-5-novembre-bis`) ; 0053 est pris par l'ADR sur la gestion des tablettes (branche `lot0/decisions-mdm-0048-prevaut`).

## Contexte

Le 7 novembre 2026, 22 h 57, le product owner titulaire a demandé « une date engageante » : il s'est engagé à finir l'application avant fin décembre et est en congé à partir du 23 décembre 2026. L'agent `product-owner` a produit le planning `docs/backlog/planning-lot-1.md` (proposition du 8 novembre, mise à jour le 12 novembre). Sa section 10 posait les décisions D1 à D9.

## Décision

Le planning `docs/backlog/planning-lot-1.md` est le planning de référence du lot 1, avec les décisions suivantes.

1. **D1 : lot 1 livré au 22 décembre 2026, pilote à son retour de congé.** « Lot 1 livré » veut dire que chaque critère de sortie G2 est démontré en recette, prêt à être confirmé sur le terrain (planning, section 1.1) ; G2 lui-même, « pilote validé sur le terrain », ne peut pas être prononcé avant le pilote.
2. **D2 : au cas par cas.** Sont reportés après le 22 décembre, et avant l'ouverture au public, **L1-PRC-02 (codes promotionnels) et L1-PAY-03 (remboursement)** seulement. Restent dans le 22 décembre : L1-DRV-03 (dossier chauffeur), la fin de L1-TRK-03 (géofence), la fin de L1-DRV-04 (planning) et L1-PAY-04 (reçu). Ce report modifie, pour L1-PRC-02 et L1-PAY-03, l'ADR 0013, qui avait ajouté ces P1 au lot 1 ; il ne change aucun critère G2.
3. **D3 : oui**, deux flux back-end et deux flux mobile en parallèle.
4. **D4 : à chaque fois.** Les coupes de l'option C (planning, 6.2) sont posées au product owner titulaire le jour où le point hebdomadaire passe au rouge ; aucune n'est appliquée sans son accord écrit.
5. **D5 : attendre le fournisseur SMS**, pas de code fixe en recette. La connexion du passager n'est donc démontrable en recette qu'avec un fournisseur réel (voir le point 10). Le code fixe du profil `dev` (option a de l'issue #90) n'est pas visé par cette réponse, qui porte sur la recette et la revue des stores.
6. **D6 : repères et épingle.** La destination se choisit par la recherche dans les repères validés ou par une épingle sur la carte ; pas de géocodeur au lot 1.
7. **D6 bis : courriel à `contact@fidju.sn`** pour demander la suppression du compte sans l'application (L1-ACC-03, question ouverte 1, option B). La question 6 (vérification du titulaire de la demande) reste ouverte.
8. **D7 : le pilote démarre après le retour de congé** du product owner titulaire.
9. **D8 : profil marchand Wave ouvert par M. THIAM, plus l'appel au service entreprises** de Wave (issue #12).
10. **Fournisseur SMS : LAfricaMobile.** Message du 11 novembre 2026, 23 h 10 : « j'ai un fournisseur sms c'est LAM et le sous compte kanuuren est deja crée » (LAM : LAfricaMobile). Le sous-compte est au nom de Kanuuren SUARL ; l'issue #18 (L0-H9) est donc tranchée. Le nom d'expéditeur déjà pris sur le sous-compte est « Kanuuren » (message de 23 h 12) ; l'envoi démarre avec ce nom. Le titulaire crée lui-même le nom « FIDJU » sur le sous-compte (message de 23 h 13) ; la bascule se fait une fois le nom validé. Le nom de l'expéditeur est un paramètre. Les offres d'Orange (abonnement en attente depuis le 31 octobre) et de Yas ne sont plus nécessaires ; Orange reste le repli (issue #18).

## Contradiction entre D1 et D7, et sa résolution

Pour D1, le titulaire avait d'abord coché l'option B (« lot 1 livré, plus le pilote démarré » avant le 22 décembre). À D7 (« démarrage du pilote »), il a répondu : après le retour de congé. Les deux réponses se contredisaient, puisque B demande des passagers réels avant le 22 décembre. Interrogé sur cette contradiction, le titulaire a choisi : « Lot 1 livré, pilote à mon retour ». D1 vaut donc l'option A, et D7 est confirmée. Aucune option B n'est engagée.

## Ce qui reste ouvert (non décidé par la présente ADR)

- **D9** : nombre de tricycles du pilote (3 selon l'ADR 0002, ou 8 selon le message du 5 novembre) ; décision du titulaire et du client, avant le 27 novembre.
- **Préfixe « FIDJU : »** en tête de chaque SMS, pour que le passager reconnaisse le service quel que soit le nom d'expéditeur : recommandation de l'agent `product-owner`, à confirmer par le titulaire s'il doit devenir une règle.
- **Contractant du sous-compte** : le sous-compte dépend-il d'un compte parent d'ABI, et qui détient les identifiants et paie au regard des ADR 0017 et 0036 (comptes au nom de l'exploitant) ? LAfricaMobile devient un sous-traitant ultérieur pour le compte de Kanuuren SUARL : le registre des traitements et la politique de confidentialité sont à mettre à jour par l'agent `conformite` avant tout SMS vers un numéro de passager réel.
- **Revue des stores sans code fixe** (conséquence de D5) : à reposer avant la soumission publique ; sans effet au 22 décembre.

## Conséquences

- `docs/backlog/lot-1.md` : mention des reports (L1-PRC-02, L1-PAY-03) ; D6 dans L1-RID-01 ; D6 bis dans L1-ACC-03 ; D5 dans L1-ACC-01.
- `docs/backlog/planning-lot-1.md` : marge recalculée au 12 novembre, dates des gestes humains, point du 20 novembre ajouté.
- Les gestes humains du planning (tablette, SIM, Wave, D-U-N-S, identifiants LAfricaMobile dans les secrets de recette) gardent leurs dates limites ; aucun agent ne les fait.
- Aucune décision de `docs/decisions/` n'est remplacée.
