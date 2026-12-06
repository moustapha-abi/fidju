# 0082 — QR fixe du marchand pour toute course, et annulation du paiement Wave en ligne en attente par la déclaration

- Statut : acceptée
- Date : 6 décembre 2026
- Décideur : Moustapha, product owner titulaire. Réponses écrites du 6 décembre 2026, dans la session de pilotage, aux choix de la PR #555 (contrat 3.21.0, issue #553). Textes exacts : « 555 A, B oui, C le Qr code n'est pas dédié aux courses hélés c'est juste un moyen de paiement donc si le client veut il peut le scanner parce que parfois il arrive que le client ne soit pas connecté ou que la liaison vers Wave ne marche pas », puis « F oui, G A, 554 A ». La question G a été posée ainsi : « Course de l'app dont le paiement Wave en ligne est déjà en attente : a) la déclaration "payé par Wave" du chauffeur annule le paiement en ligne en attente, comme un encaissement en espèces le fait aujourd'hui (ADR 0009) ; si le paiement en ligne aboutit quand même, c'est un double paiement, à rembourser hors plateforme ; b) la déclaration est refusée tant que le paiement en ligne est en attente ». **Réponse : a.** La mention « 554 A » vise la PR #554 et n'est pas consignée ici.
- Complète l'ADR 0081 (le texte de l'ADR 0081 n'est pas modifié) : la question ouverte 4 (« QR fixe pour les courses de l'app et de l'opérateur ») est tranchée par la décision 1 ci-dessous ; la décision 1 de l'ADR 0081, qui vise la course hélée, est étendue à toute course. La phrase de l'ADR 0081, décision 1, « Le moyen de paiement Wave en ligne (session de paiement, L1-PAY-02) reste celui des courses de l'app » reste vraie : le paiement en ligne reste offert, le QR fixe s'y ajoute.
- Complète aussi : ADR 0009, ligne « Un encaissement en espèces annule le paiement mobile encore en attente. Si le fournisseur confirme plus tard ce paiement annulé, l'opération est signalée pour rapprochement et remboursée selon L1-PAY-03 » : la déclaration par le QR fixe a le même effet sur un paiement Wave en ligne en attente (décision 2). ADR 0035, point 4 : inchangé pour la course hélée.
- Numérotation : 0082 était libre sur `main` et sur les branches distantes le 6 décembre 2026 (dernière ADR : 0081).
- Issues et pull requests : #553 (L1-RID-03), PR #555 ; L1-PAY-01, L1-PAY-02, L1-PAY-03.

## Contexte

L'ADR 0081 (décision 1) a retenu le code QR Wave fixe du compte marchand pour la course hélée : le chauffeur regarde l'écran de Wave du passager et déclare « payé par Wave » sur la tablette. Elle laissait ouvert (question 4) l'usage de ce QR pour les courses commandées dans l'app ou saisies par l'opérateur. La PR #555 (contrat 3.21.0) a ouvert la déclaration aux seules courses hélées, avec un refus `409` pour les autres origines, et a soumis au titulaire plusieurs choix du contrat. Le titulaire y a répondu le 6 décembre 2026.

## Décision

1. **QR fixe pour toute course** (réponse C ; question 4 de l'ADR 0081). Le QR fixe du compte marchand n'est pas réservé à la course hélée : c'est un moyen de paiement offert à toute course, commandée dans l'app, saisie par l'opérateur ou hélée. Le passager peut le scanner s'il le veut, notamment quand il n'est pas connecté ou que le paiement Wave en ligne ne marche pas. La déclaration « payé par Wave » reste faite par le chauffeur sur la tablette, sans confirmation de Wave, comme dans l'ADR 0081, décision 1. Le paiement Wave en ligne (L1-PAY-02) reste offert aux courses de l'app.
2. **Paiement Wave en ligne en attente** (réponse G, option a). Sur une course dont un paiement Wave en ligne est en attente, la déclaration par le QR fixe annule ce paiement en attente, comme un encaissement en espèces le fait aujourd'hui (ADR 0009). Si le paiement en ligne aboutit quand même ensuite, c'est un double paiement, à rembourser hors plateforme.
3. **Choix du contrat 3.21.0 confirmés** (réponses A, B et F) :
   - A : un montant déclaré différent du montant dû est refusé (`422`), rien n'est enregistré ;
   - B : la déclaration ne modifie pas le mode de paiement prévu de la course ; une course hélée naît avec le mode prévu `CASH` ;
   - F : aucune référence de transaction n'est saisie par le chauffeur (réponse au volet « la référence de transaction est-elle saisie ou non » de la question 2 de l'ADR 0081).
4. **Rôles.** La règle par défaut de l'ADR 0081 (question 13) reste appliquée : seul le chauffeur affecté à la course déclare. Elle n'est pas tranchée par cette décision.

## Options écartées

- **C, QR fixe réservé à la course hélée** (règle de la PR #555 avant cette décision). Motif du titulaire : le QR « est juste un moyen de paiement », utile quand le passager n'est pas connecté ou que la liaison vers Wave ne marche pas.
- **G, option b : déclaration refusée tant que le paiement en ligne est en attente.** Non retenue par le titulaire ; aucun motif n'a été donné.

## Risques relevés

- **Double paiement.** Un passager qui a lancé le paiement en ligne puis scanne le QR peut payer deux fois si le paiement en ligne aboutit malgré l'annulation. Le remboursement se fait hors plateforme ; le contrat garde la trace du paiement confirmé tardivement (rapprochement par le support, ADR 0009).
- **Champ de la fraude élargi.** Les risques de l'ADR 0081 (« Risques relevés » : fausse capture d'écran, déclaration inexacte, détournement d'espèces, autocollant substitué) valent désormais pour toutes les courses, pas seulement les courses hélées. Le rapprochement avec le relevé Wave reste le contrôle principal ; sa forme n'est pas tranchée.

## Questions encore ouvertes de l'ADR 0081

Cette décision ne tranche que la question 4, le volet « référence saisie ou non » de la question 2, et confirme les choix A et B du contrat. Restent ouvertes, sans règle supposée :

- question 1 (moment de la saisie de la part Wave), questions 5, 14, 15 et 16 (paiement en deux parts, Wave et espèces, ADR 0081, décisions 2 à 5, dont le contrat n'est pas encore écrit) ;
- question 2, autre volet : ce que le chauffeur doit voir à l'écran du passager avant de déclarer ;
- question 3 (déclaration absente du relevé Wave : sort de la course, responsabilité, délai) ;
- question 6 (trop-perçu, hors de la déclaration à montant dû entier confirmée en A) ;
- question 7 (reçu) ;
- question 8 (double paiement de #268 relu avec le paiement mixte) et question 9 (remboursement, ordre des parts) ;
- question 10 (correction ou annulation d'une déclaration) ;
- question 11 (part Wave en ligne en attente et fin de service, pour le paiement mixte) ;
- question 12 (compte Wave de Kanuuren, #12) ;
- question 13 (rôles autorisés au-delà du chauffeur affecté, déclaration après la fermeture du service ou après la validation de la remise) ;
- questions 17 à 23 (données du payeur au rapprochement, conservation, contrôle de l'autocollant, rapprochement automatique, course de l'app payée en partie, rapprochement comme condition de mise en service, imputation d'un manque au chauffeur).

## Conséquences

- **Agent `architecte`** : contrat 3.21.0 (PR #555) : la déclaration `declareWaveQrPayment` vaut pour toute origine de course, sans refus propre à l'origine ; elle annule le paiement Wave en ligne `PENDING` de la course comme `recordCashPayment` ; la confirmation tardive d'un paiement annulé suit la règle existante (rapprochement par le support). Questions ouvertes du README du contrat mises à jour.
- **Agent `backend`** : après la fusion du contrat. Annulation, dans la même transaction que la déclaration, du paiement Wave `PENDING` de la course, comme pour l'encaissement en espèces.
- **Agent `mobile`** : la tablette offre la déclaration « payé par Wave » sur toute course `TERMINEE`, y compris pendant l'attente d'un paiement Wave en ligne (écran « Paiement Wave en attente »).
- **Agent `design`** : écran de paiement de la tablette pour toute course : espèces ou QR fixe, et pendant l'attente du paiement en ligne.
- **Agent `conformite`** : revue du risque de double paiement et de fraude étendu à toutes les courses.
- **Agent `product-owner`** : critères de L1-RID-03 et L1-PAY-02 à relire (le QR fixe n'est plus propre à la course hélée).
- Aucune autre ADR n'est modifiée.
