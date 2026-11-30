# L0-H3 · Point du 29 novembre 2026 : calendrier à rebours du compte Wave et gestes regroupés

Action humaine L0-H3, issue [#12](https://github.com/moustapha-abi/fidju/issues/12). Préparé le 29 novembre 2026 par l'agent `product-owner`. Aucun agent n'appelle, n'envoie de message, ne remplit de formulaire ni ne crée de compte.

Cette pull request verse aussi dans `main` les sept fiches L0-H3 restées sur la branche `lot0/actions-l0-h3-appel-wave` depuis le 5 novembre (aucune pull request ouverte jusqu'ici) : `L0-H3-appel-wave-5-novembre.md`, `L0-H3-relance-wave-7-novembre.md`, `L0-H3-formulaire-wave-business-10-novembre.md`, `L0-H3-gestes-wave-13-novembre.md`, `L0-H3-orange-money-19-novembre.md`, `L0-H3-frais-pilote-23-novembre.md`, `L0-H3-verification-26-novembre.md`. Leur contenu est inchangé.

## 1. État au 29 novembre, 07 h 40 (heure de Dakar)

| Point | État | Source |
| --- | --- | --- |
| Messages 1 et 2 à Wave | partis début novembre (date exacte non consignée), sans réponse consignée | fiche du 5 novembre, section 1 |
| Appel au service entreprises de Wave (geste 3) | non consigné | #12 |
| Compte Wave de Kanuuren SUARL (gestes 4 et 5) | aucun dépôt consigné | #12 |
| Ligne dédiée de Kanuuren pour Wave | question sans réponse depuis le 12 novembre | fiche du 13 novembre, section 5 |
| Essai réel 3 × 100 F avant le pilote | décision sans réponse depuis le 21 novembre | fiche du 13 novembre, section 12 |
| Orange Money (lot 2) | message à M. THIAM pour la boutique non envoyé | fiche du 19 novembre, section 6 |

## 2. Documentation officielle relue ce matin

Source : [docs.wave.com/checkout](https://docs.wave.com/checkout), relue le 29 novembre 2026.

- Toujours aucun mode, aucune clé ni aucun environnement de test ; les exemples n'utilisent que des clés `wave_sn_prod_…`.
- Liste blanche d'adresses IP : « Enforcement turns on automatically when you add your first IP address. » et « Once enabled, it cannot be disabled through the portal. Contact your Wave account manager if you need to turn it off. » Le constat du 12 novembre tient ; seul le gestionnaire de compte Wave peut la désactiver.
- Fait nouveau : une signature facultative des **requêtes envoyées à Wave** (en-tête `Wave-Signature`, HMAC-SHA256, secret `wave_sn_AKS_…`) se choisit **à la création de la clé d'API**. À transmettre à l'agent `backend` (adaptateur Wave, L1-PAY-02) et à M. THIAM : la case se coche le jour où la clé est créée, pas après.
- Dernière entrée du journal des modifications de la page : 29 mars 2024.

## 3. Calendrier à rebours

La vérification du compte prend 3 à 10 jours ouvrés après un dossier complet (source non officielle, fiche du 13 novembre, section 8). L'essai réel (option A du 21 novembre) suppose un compte vérifié, une clé créée et la liste d'adresses de `devops`.

| Dépôt du dossier Wave | Compte vérifié au plus tard (10 jours ouvrés) | Essai réel possible avant le congé du 23 décembre |
| --- | --- | --- |
| lundi 30 novembre | lundi 14 décembre | oui, 6 jours ouvrés de marge jusqu'au 22 décembre |
| vendredi 4 décembre | vendredi 18 décembre | oui, 2 jours ouvrés de marge |
| vendredi 11 décembre (fin de la séance prévue pour Apple, L0-H2) | vendredi 25 décembre | non : après le départ en congé |

Jours ouvrés comptés du lundi au vendredi, à partir du lendemain du dépôt, sans jour férié.

Conséquence : le dossier Wave doit partir **au plus tard le vendredi 4 décembre** pour que l'essai réel puisse avoir lieu avant le 22 décembre, et de préférence lundi 30 novembre. Une séance en fin de semaine du 7 au 11 décembre (L0-H2) est trop tardive pour Wave.

## 4. Gestes regroupés en un seul message à M. THIAM

Un seul message remplace ceux des fiches du 13 novembre (section 4) et du 19 novembre (section 6). Il couvre Wave (dossier au plus tard le 4 décembre) et Orange Money. L'intégration Orange Money est au lot 2, mais la demande part dès maintenant pour couvrir le délai d'activation (ADR 0032, décision ; option A de la fiche du 19 novembre).

> Bonjour Christian,
>
> Deux démarches pour encaisser les courses, toutes deux au nom de Kanuuren SUARL.
>
> **1. Wave, avant vendredi 4 décembre.** Wave met jusqu'à deux semaines à vérifier un compte : si le dossier part après le 4, nous ne pourrons pas tester un vrai paiement avant les fêtes.
> - Dans l'application Wave, sur la ligne de Kanuuren (pas ton numéro personnel) : vérification de ton identité, puis demande de passage en profil « Business ».
> - Sur le portail Wave Business : extrait RCCM de moins de 3 mois, NINEA, statuts, ta pièce d'identité, justificatif du siège et RIB de la société. Scans en couleur, pages entières, même nom « KANUUREN SUARL » partout : Wave refuse surtout les dossiers illisibles.
> - Une fois le compte validé : n'ajoute aucune adresse IP dans la section développeur et ne crée aucune clé d'API sans nous. Wave ne permet pas de revenir en arrière sur ces deux réglages. Ne communique aucun code ni mot de passe, ni à nous ni par téléphone.
>
> **2. Orange Money, dès que possible, le même jour si tu peux.** L'abonnement se fait en boutique Orange : passe à la boutique de Ziguinchor avec les mêmes pièces et demande l'ouverture d'un compte marchand Orange Money au nom de Kanuuren SUARL, puis l'offre « Web Payment / M Payment ». L'activation prend plusieurs semaines : il faut la lancer maintenant pour que les accès soient prêts au début de l'intégration. Je t'envoie les questions à leur poser ; ne saisis aucun code ni mot de passe reçu ailleurs que dans le portail qu'ils t'indiqueront.
>
> Dis-moi simplement « dossier Wave déposé » avec la date quand c'est fait.
>
> Merci,
> Moustapha

Envoi : par le canal habituel du titulaire avec M. THIAM (messagerie, pas le dépôt). Le message ne cite aucun numéro personnel.

## 5. Questions au titulaire (réponse d'un mot chacune)

1. **Ligne de Kanuuren pour Wave** : A, une ligne dédiée existe et M. THIAM l'utilise / B, il faut l'ouvrir cette semaine (puce Orange ou Free, au nom de la société). Recommandation : B si aucune ligne n'existe, car le mobile personnel de M. THIAM est exclu (réponse du 1er novembre) et le dossier part au plus tard le 4 décembre.
2. **Essai réel avant le pilote** (posée le 21 novembre) : A, 3 × 100 F payés par toi puis remboursés, clé saisie par toi seul en recette / B, bouchon seul jusqu'au pilote / C, attendre une réponse de Wave. Recommandation : A. Sans réponse, rien ne change pour la recette du lot 1 (bouchon), mais le premier paiement réel aurait lieu devant un vrai passager.

## 6. Effet sur le lot 1

- Aucun critère de G2 démontré en recette n'attend le compte Wave : le paiement se recette sur bouchon (planning, ligne L1-PAY-02).
- Le compte réel conditionne l'essai réel puis le pilote. Un dépôt après le 4 décembre reporte l'essai réel à janvier.

## 7. Cases pour #12

- [x] Documentation officielle relue : toujours aucun mode de test ; liste blanche confirmée ; signature des requêtes à choisir à la création de la clé (29 novembre)
- [x] Calendrier à rebours : dossier Wave à déposer au plus tard le 4 décembre pour un essai réel avant le 22 décembre (29 novembre)
- [x] Message unique à M. THIAM (Wave et Orange Money) préparé (29 novembre)
- [x] Sept fiches L0-H3 de la branche `lot0/actions-l0-h3-appel-wave` versées par cette pull request
- [ ] Message envoyé à M. THIAM (date à consigner)
- [ ] Dossier Wave déposé (date à consigner)
- [ ] Décisions 1 et 2 de la section 5

— Équipe FIDJU (agent product-owner)
