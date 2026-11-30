# 0072 — Arbitrages du 28 novembre : numéro de flotte dans le SMS d'escalade, script d'appel de l'opérateur, levée du blocage d'une course impayée, diffusion des APK de recette

- Statut : acceptée
- Date : 28 novembre 2026
- Décideur : Moustapha, product owner titulaire. Réponse écrite du 28 novembre 2026, vers 07 h 55 (heure de Dakar), dans la session du point quotidien, aux quatre décisions attendues en tête du point du 28 novembre : « 1-A, 2-A, 3-B, 4-A ». Les options et la recommandation de chaque décision sont celles du point (`docs/rapports/2026-11-28.md`, branche `rapports`). Chaque réponse suit la recommandation de l'agent `product-owner`.
- Complète : ADR 0071 (décision 6, texte du SMS d'escalade avec le numéro de flotte ; décision 1, course `TERMINEE` non payée comptée comme ouverte), ADR 0070 (réserve « compte Apple » ; Android démontré par APK direct).
- Numérotation : 0072 était libre sur `main` et sur les branches distantes le 28 novembre 2026 (dernière ADR : 0071).
- Issues et pull requests : #291 et PR #440 ; #443 et PR #445 ; #413 et PR #418 (question 68) ; #433 et PR #441.

## Décision

1. **Numéro de flotte de plus de 4 caractères dans le SMS d'escalade (PR #440) : A.** Le SMS part sans le numéro de flotte quand celui-ci ferait dépasser 160 caractères (au-delà de 4 caractères), comme le fait le code de la PR ; l'écart est journalisé avec l'identifiant de l'alerte seulement. Option écartée : B, raccourcir le texte validé pour accepter des numéros jusqu'à 10 caractères.
2. **Script d'appel de l'opérateur (PR #445) : A.** Le brouillon est fusionné ; ses questions 2 à 7, 10 et 11 restent ouvertes. Les questions 2 (client qui refuse les SMS) et 11 (rappel du client après une annulation) sont à trancher avant le premier appel réel. Option écartée : B, attendre les réponses avant la fusion.
3. **Question 68, levée du blocage d'une course restée impayée sans chemin de paiement : B.** Le blocage se lève par une action du back-office, avec un motif journalisé. Options écartées : A, aucune levée (seul le paiement débloque) ; C, levée au bout d'une durée.
4. **Canal de diffusion des APK de recette (PR #441, issue #433) : A.** Une page protégée sur `recette.fidju.sn`. La piste interne Google Play viendra quand la Play Console existera (L0-H2). Options écartées : B, Firebase App Distribution ; C, piste interne Google Play dès maintenant.

## Ce qui reste ouvert

- **Décision 3** : rôle qui peut lever le blocage (opérateur, administrateur ou les deux), effet sur la course (statut, montant dû, lien avec la remise de caisse), forme du motif. Ces points sont posés au titulaire par l'agent `architecte` avec le contrat ; rien n'est appliqué avant leur réponse.
- **Décision 2** : questions 2 à 7, 10 et 11 du script ; validation du script par un juriste avant sa remise aux opérateurs.
- **Décision 4** : questions 2 à 5 de #441 (testeurs, ordre avec #353, téléphones de la flotte, clé de signature de recette).

## Conséquences

- Agent `architecte` : nouvelle opération du contrat pour la levée du blocage (décision 3), après les réponses aux points ouverts ; migration par l'agent `backend` ensuite. Jusqu'à sa livraison, le contrat applique de fait l'option A.
- Agent `conformite` : la décision 3 introduit un recours humain contre le refus de commande ; registres T2 et T5 à compléter ; l'avis du juriste sur la loi n° 2008-12 reste à demander avant les données réelles.
- Agent `devops` : mise en place du canal A dans la partie suivante de #433.
- Gestion de la flotte : la numérotation des 8 tricycles sur 4 caractères au plus garde le numéro dans le SMS d'escalade (décision 1). Recommandation, pas une règle.
- Aucune autre ADR n'est modifiée.
