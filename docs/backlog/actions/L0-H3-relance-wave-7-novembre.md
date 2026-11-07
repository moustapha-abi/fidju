# L0-H3 · Wave : relance et ouverture du profil marchand, semaine du 9 novembre 2026

Issue : [#12](https://github.com/moustapha-abi/fidju/issues/12). Préparé le 7 novembre 2026 par l'agent `product-owner`. Fait suite à `L0-H3-appel-wave-5-novembre.md`. Aucun agent n'appelle, n'envoie de message ni ne crée de compte (consigne du 24 octobre).

## 1. État au 7 novembre

- Messages 1 (ABI) et 2 (M. THIAM) partis la semaine du 2 novembre ; aucune réponse de Wave consignée.
- Appel au 200 600 : pas encore fait (date laissée au titulaire le 5 novembre).
- Critère de sortie du lot 1 concerné : paiement Wave. Sans clés, le lot 1 ne peut être recetté qu'avec un bouchon local.

## 2. Ce que dit la documentation officielle (relue le 7 novembre)

Source : [docs.wave.com/checkout](https://docs.wave.com/checkout).

- Aucun environnement de test, aucune clé de test, aucune adresse électronique de contact.
- Les clés API se gèrent dans le portail Wave Business, section développeur (`business.wave.com/dev-portal`).
- Les contacts cités sont « API support », le « Wave account manager » du marchand et un « Wave partner representative » (accès refusé à un portefeuille non autorisé). Un marchand n'a donc un interlocuteur API qu'une fois son compte Wave Business ouvert.

## 3. Ce que disent des sources non officielles (à confirmer)

Source : [simiz.io, 21 août 2026](https://simiz.io/blog/ouvrir-compte-marchand-wave-senegal) (orchestrateur de paiement, pas Wave).

- Ouverture sans agence : compte Wave sur un numéro sénégalais dédié, vérification d'identité (pièce et selfie vidéo), demande de passage en profil « Business », dépôt des pièces de la société sur le portail web Wave Business, vérification sous 24 à 72 heures (jusqu'à deux semaines en cas de rejet).
- Pièces d'une société : pièce d'identité du représentant légal, extrait RCCM de moins de 3 mois, NINEA, statuts, justificatif du siège, RIB pour le règlement ; délégation de pouvoirs si le gérant n'est pas associé.
- Accès API rouvert en mars 2025 ; « sandbox publique » annoncée, mais non retrouvée dans la documentation officielle : ne pas s'y fier.

## 4. Options

| Option | Geste | Délai attendu | Limite |
| --- | --- | --- | --- |
| A. Attendre la réponse aux messages | aucun | inconnu, déjà 5 jours sans réponse | ne débloque rien de façon prévisible |
| B. Appel au 200 600 | titulaire, 5 minutes, fiche du 5 novembre | lundi 9 novembre | le service grand public peut ne pas traiter les marchands |
| C. Ouverture en libre-service par M. THIAM, plus appel B | M. THIAM : compte Wave sur le numéro de Kanuuren, passage en profil Business, dépôt des pièces ; titulaire : appel B | vérification en 24 à 72 heures ; accès au portail développeur ensuite | demande un numéro dédié à Kanuuren (le mobile personnel de M. THIAM reste exclu, réponse du 1er novembre) |

**Recommandation : C.** Le portail Wave Business est le seul canal officiel vers les clés et vers un gestionnaire de compte. L'appel B sert à obtenir le contact marchand en parallèle. Le numéro dédié de Kanuuren sert aussi aux stores (L0-H2) et à Orange Money.

## 5. Message à M. THIAM (prêt, à envoyer par le titulaire)

> Bonjour Monsieur THIAM,
>
> Wave n'a pas encore répondu à nos deux messages. Pour avancer, nous vous proposons d'ouvrir vous-même le compte marchand de Kanuuren SUARL depuis l'application Wave, la semaine prochaine :
>
> 1. une ligne téléphonique au nom de Kanuuren SUARL, distincte de votre numéro personnel, avec l'application Wave ;
> 2. dans l'application : vérification de votre identité, puis demande de passage en profil « Business » ;
> 3. sur le portail Wave Business : dépôt de l'extrait RCCM de moins de 3 mois, du NINEA, des statuts, de votre pièce d'identité, d'un justificatif du siège et du RIB de la société.
>
> Ne communiquez aucun code ni mot de passe, ni à nous ni par téléphone. Une fois le compte validé, nous vous guiderons pour donner à l'équipe technique l'accès à la section développeur, sans partager vos identifiants.
>
> Bien cordialement,
> Moustapha — Africa Blue Interaction

## 6. Après l'ouverture

- Compte validé : le titulaire demande à Wave, depuis le portail, le contact API ou le gestionnaire de compte, puis renvoie les questions du message 1 (environnement de test, webhooks, signature, liste blanche d'adresses IP).
- Clés API : créées par M. THIAM ou un administrateur désigné, remises hors dépôt ; aucune clé de production n'est utilisée avant la décision du titulaire (CLAUDE.md).
- Toujours pas d'environnement de test : l'agent `architecte` prépare la proposition d'ADR (bouchon local au lot 1, essai réel de faible montant par le titulaire avant le pilote).

## 7. Cases pour #12

- [x] Documentation officielle relue, options et message à M. THIAM préparés (7 novembre)
- [ ] Option choisie par le titulaire
- [ ] Ligne dédiée de Kanuuren SUARL
- [ ] Profil Business demandé dans l'application Wave
- [ ] Pièces déposées sur le portail Wave Business
- [ ] Appel au 200 600 fait

— Équipe FIDJU (agent product-owner)
