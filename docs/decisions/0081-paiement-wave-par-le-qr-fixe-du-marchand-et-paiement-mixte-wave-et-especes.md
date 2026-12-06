# 0081 — Paiement Wave par le QR fixe du marchand et paiement mixte Wave et espèces

- Statut : acceptée
- Date : 6 décembre 2026
- Décideur : Moustapha, product owner titulaire. Réponses écrites du 6 décembre 2026, dans la session de pilotage. Message de départ : « Lors d'une course hélée le passager doit pouvoir payer aussi par Wave en scannant le Qr code Wave du compte marchand. Un passager doit aussi pouvoir payer une partie en Wave et le solde en espèces ». Puis deux questions :
  - Question « Course hélée payée par Wave : quel code QR le passager scanne-t-il ? ». Options : QR par course (créé pour la course et le montant, confirmation automatique par Wave, recommandé) / QR fixe du marchand (autocollant du compte Kanuuren, le chauffeur regarde l'écran du passager et déclare « payé par Wave », pas de confirmation automatique, rapprochement par le back-office avec le relevé Wave, risque de fausse capture d'écran) / les deux. **Réponse : « QR fixe du marchand ».** La recommandation de l'équipe était « QR par course » : elle n'est pas suivie.
  - Question « Paiement en partie Wave et le solde en espèces : à quelles courses s'applique-t-il ? ». Options : toutes les courses (app, opérateur, hélées ; le chauffeur saisit la part Wave, le passager la paie par Wave, puis le chauffeur encaisse le solde en espèces ; la remise de caisse ne compte que la part espèces ; recommandé) / courses hélées seulement. **Réponse : « Toutes les courses ».** La réponse suit la recommandation de l'équipe.
- Complète : ADR 0035, point 4 (paiement d'une course hélée au lot 1 : « espèces et Wave »). Le moyen Wave d'une course hélée, laissé à l'architecte par la conséquence du point 4, est fixé par la décision 1 ci-dessous.
- Remplace en partie (le texte des ADR citées n'est pas modifié) : ADR 0009, ligne « le paiement mobile est déclenché après la course [...] la notification serveur du fournisseur fait passer la course à `PAYEE` » : elle ne vaut plus pour la course hélée payée par le QR fixe (décision 1), où la déclaration du chauffeur remplace la notification. ADR 0012, ligne « le montant attendu est la somme des courses du service payées en espèces, chacune comptée à son prix annoncé moins l'éventuelle réduction promotionnelle » : pour une course payée en partie par Wave, seule la part espèces compte (décision 4). ADR 0023 : le cas « montant payé inférieur au montant dû » s'apprécie sur le total des paiements de la course, pas sur le seul encaissement en espèces (décision 5).
- Complète aussi : ADR 0061, décision 6 (fin de service refusée tant qu'un paiement Wave est en attente) : elle porte sur le paiement Wave en ligne ; le QR fixe n'a pas d'attente (décision 1).
- Numérotation : 0081 était libre sur `main` et sur les branches distantes le 6 décembre 2026 (dernière ADR : 0080).
- Issues : L1-RID-03, L1-PAY-01, L1-PAY-02, L1-PAY-04, L1-DRV-02 ; #268 (échéance Wave, ADR 0071) ; #12 (compte Wave de Kanuuren, action humaine).

## Contexte

L'ADR 0035 (point 4) a fixé « espèces et Wave » pour la course hélée, et laissé à l'architecte le moyen par lequel un passager sans course dans l'app paie par Wave (par exemple une page de paiement ouverte depuis la tablette). Le titulaire demande que ce passager paie en scannant le code QR Wave du compte marchand. Il demande aussi qu'un passager puisse payer une part en Wave et le solde en espèces. Aujourd'hui, le contrat d'API a un seul paiement abouti par course : `recordCashPayment` refuse un paiement déjà réussi (`409 PAYMENT_ALREADY_COMPLETED`), et `initiateMobileMoneyPayment` demande toujours le montant dû entier.

## Décision

1. **Course hélée : paiement Wave par le QR fixe du marchand.** Le passager d'une course hélée qui veut payer par Wave scanne le code QR Wave du compte marchand de Kanuuren (autocollant fixe). Le chauffeur regarde l'écran de Wave du passager et déclare « payé par Wave » sur la tablette. Wave ne confirme pas ce paiement au cœur : il n'y a pas de notification serveur ni de signature à vérifier pour ce mode. Le rapprochement avec le relevé Wave du compte marchand est fait par le back-office. Le moyen de paiement Wave en ligne (session de paiement, L1-PAY-02) reste celui des courses de l'app.
2. **Paiement mixte pour toutes les courses.** Pour toute course (commandée dans l'app, saisie par l'opérateur, hélée), un passager peut payer une part en Wave et le solde en espèces. Le chauffeur saisit la part Wave ; le passager la paie par Wave ; le chauffeur encaisse ensuite le solde en espèces.
3. **Une course peut avoir plusieurs paiements.** La somme des paiements réussis de la course est égale au montant dû (`amountDueXof`). La course passe à `PAYEE` quand cette somme atteint le montant dû, et pas avant.
4. **Remise de caisse.** Le montant attendu de la remise (ADR 0012) ne compte que la part espèces de chaque course ; la part Wave n'y entre pas.
5. **Écart et reçu.** La règle de l'écart (ADR 0023, L1-PAY-01) s'apprécie sur le total des paiements de la course : un reçu d'une course payée en deux parts montre chaque part et son mode, et aucun libellé ne suggère un solde à payer.
6. **Ce que cette décision ne tranche pas** figure dans la section « Questions ouvertes ». Aucune règle n'y est supposée.

## Options écartées

- **QR par course** (recommandation de l'équipe). QR créé pour la course et le montant, confirmation automatique par Wave. Motif de l'écart : choix du titulaire, « QR fixe du marchand ». Il évite la session de paiement par course et ne dépend pas d'une API de création de QR.
- **Les deux QR.** Non retenu par le titulaire.
- **Paiement mixte pour les courses hélées seulement.** Non retenu par le titulaire : toutes les courses.

## Risques relevés

- **Pas de confirmation automatique.** Avec le QR fixe, la course passe à `PAYEE` sur la déclaration du chauffeur. Wave n'a rien confirmé au moment du passage.
- **Fraude possible.** Une fausse capture d'écran du passager, ou une déclaration inexacte du chauffeur, fait passer la course à `PAYEE` sans que l'argent soit arrivé sur le compte marchand.- **Rapprochement manuel.** Le back-office compare les déclarations au relevé Wave. Qui le fait et à quelle fréquence reste à fixer (question 3).
- **Dépendance au compte marchand.** Le QR et le numéro du marchand dépendent du compte Wave de Kanuuren (#12, action humaine en cours). Tant qu'il n'existe pas, le mode ne peut être essayé qu'avec un compte de test ou à blanc.

## Questions ouvertes

Elles restent à trancher par le titulaire. Aucune n'est tranchée par cette ADR.

1. **Qui saisit la part Wave, et quand.** L'option choisie décrit « le chauffeur saisit la part Wave » ; reste à fixer : à quel moment (avant ou après que le passager a payé la part Wave, pendant ou après la course), qui d'autre peut la saisir pour une course de l'app (question 5), et ce qui se passe si le passager ne paie finalement pas la part déclarée.
2. **Vérification par le chauffeur.** Qu'est-ce que le chauffeur doit voir à l'écran du passager avant de déclarer (montant, heure, nom du marchand, référence), et la référence de transaction est-elle saisie ou non.
3. **Part Wave déclarée absente du relevé.** Que devient la course (reste `PAYEE`, repasse en « Courses non payées », signalée), qui en répond (chauffeur, Kanuuren), et quel délai de rapprochement.
4. **QR fixe pour les courses de l'app et de l'opérateur.** La réponse ne vise que la course hélée pour le QR fixe. Le paiement Wave en ligne (L1-PAY-02) reste pour les courses de l'app. Reste à dire si une course de l'app ou de l'opérateur peut aussi être payée par le QR fixe (par exemple pour la part Wave d'un paiement mixte).
5. **Part Wave d'une course de l'app.** Quand le passager paie une part par le paiement en ligne puis le solde en espèces : montant de la session Wave inférieur au montant dû ; ordre des deux paiements ; la part Wave est-elle saisie par le chauffeur ou choisie par le passager dans l'app.
6. **Trop-perçu (ADR 0023).** Somme des paiements supérieure au montant dû : acceptée ou refusée, et affichage. La question reste ouverte dans L1-PAY-01.
7. **Reçu (L1-PAY-04).** Présentation des deux parts, référence de transaction du paiement par QR fixe (absente de Wave), et reçu SMS d'une course hélée sans compte (question déjà ouverte).
8. **Double paiement (#268).** La question du double paiement notée dans #268 (paiement Wave puis espèces sur la même course) doit être relue avec le paiement mixte : un paiement Wave après un encaissement en espèces est un double paiement ou une part de paiement mixte, et à quelles conditions.
9. **Remboursement (L1-PAY-03).** Remboursement d'une part déclarée par QR fixe : pas d'API, donc hors plateforme ; reste à fixer l'ordre de remboursement des parts.
10. **Annulation d'une déclaration.** Le chauffeur peut-il corriger une déclaration « payé par Wave » faite par erreur, avant ou après la fin de service, et quelle trace.
11. **Fin de service (ADR 0061, décision 6).** Une part Wave en ligne en attente bloque-t-elle la fermeture du service comme aujourd'hui.
12. **Compte Wave de Kanuuren (#12).** Numéro, nom affiché au passager et QR fixe : à fournir quand le compte marchand est ouvert (action humaine). Le QR ou le numéro n'est pas stocké dans le dépôt tant qu'il n'a pas été fourni par le titulaire.

## Conséquences

- **Agent `architecte`** : contrat d'API à faire évoluer (version mineure, ou majeure s'il casse un client) : un mode ou une déclaration « Wave par QR fixe » faite par le chauffeur, distincte du paiement en ligne ; plusieurs paiements par course, avec la règle « somme des paiements réussis = montant dû » ; part Wave et solde en espèces ; `recordCashPayment` et `initiateMobileMoneyPayment` à relire (montant partiel, `PAYMENT_ALREADY_COMPLETED`) ; modèle de données (paiements multiples, déclaration sans référence Wave). L'architecte signale les contradictions entre cette ADR et le contrat, sans les trancher.
- **Agent `backend`** : après la mise à jour du contrat seulement. Passage à `PAYEE` quand la somme des paiements atteint le montant dû ; montant attendu de la remise égal à la part espèces ; journal de chaque déclaration (qui, quand, montant, course).
- **Agent `mobile`** (chauffeur et passager) : après le contrat et les écrans. Tablette : déclaration « payé par Wave » d'une course hélée, saisie de la part Wave, encaissement du solde en espèces, mise en file sans réseau et sans doublon. App passager : montant de la part Wave d'une course de l'app, selon la question 5.
- **Agent `backoffice`** : rapprochement des déclarations « payé par Wave » avec le relevé Wave ; « Courses non payées » avec plusieurs paiements ; remise de caisse limitée à la part espèces ; détail de course et de paiements à deux parts.
- **Agent `conformite`** : revue de la déclaration par le chauffeur (risque de fraude, traçabilité, conservation du relevé), sans donnée de compte Wave stockée.
- **Agent `design`** : écrans de la tablette (déclaration par QR fixe, saisie de la part Wave, solde en espèces) et du reçu à deux parts ; texte et pictogramme du QR.
- **Agent `product-owner`** : les critères de L1-RID-03, L1-PAY-01, L1-PAY-02, L1-PAY-04 et L1-DRV-02 citent cette ADR et portent les questions ouvertes ; l'action humaine #12 reçoit le besoin du QR fixe du marchand.
- **Agent `qa`** : scénarios de bout en bout du paiement mixte et du QR fixe après le contrat.
- Aucun autre ADR n'est modifié.
