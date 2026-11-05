# L0-H3 · Appel au service client de Wave, jeudi 5 novembre 2026

Issue : [#12](https://github.com/moustapha-abi/fidju/issues/12). Préparé le 5 novembre 2026 par l'agent `product-owner`, en application du calendrier de `L0-H3-envoi-semaine-2-novembre.md` (section 3). Aucun agent n'appelle, n'envoie de message ni ne crée de compte (consigne du 24 octobre).

## 1. Condition de l'appel

L'appel n'a lieu que si les deux conditions sont vraies :

- le message 1 (questions techniques, signé ABI) ou le message 2 (ouverture du compte, signé par M. THIAM) est parti depuis le 2 novembre ;
- Wave n'a pas répondu ce matin.

Le 5 novembre, le product owner titulaire a confirmé que les messages sont partis (date exacte non consignée) et que Wave n'a pas encore répondu. Les deux conditions sont remplies ; l'appel sera passé par le product owner titulaire, à une date qu'il choisit.

## 2. Canal

| Canal | Valeur | Source |
| --- | --- | --- |
| Service client Wave Sénégal | **200 600**, gratuit depuis un numéro sénégalais ; du lundi au samedi de 8 h à 22 h, dimanche et jours fériés de 9 h à 21 h | [ibrahimkamara.com](https://ibrahimkamara.com/blog/wave-senegal) (non officielle) ; à confirmer dans l'application Wave, rubrique d'aide |
| Portail marchand | `business.wave.com` (portail Wave Business, section « Développeurs » pour les clés) | [docs.wave.com/checkout](https://docs.wave.com/checkout) (officielle) |

Le service client grand public ne traite pas forcément les comptes marchands : l'objectif de l'appel est d'obtenir **le bon interlocuteur**, pas de régler le dossier au téléphone.

## 3. Déroulé (5 minutes)

1. Se présenter : « Africa Blue Interaction, prestataire technique de Kanuuren SUARL, société de transport en tricycle à Ziguinchor (service FIDJU). Nous voulons ouvrir un compte Wave Business et intégrer l'API de paiement dans notre application. »
2. Si un message est parti : donner la date d'envoi et l'adresse d'expédition, demander s'il a été reçu et à quel service il a été transmis.
3. Demander, dans cet ordre :
   1. l'adresse électronique ou le contact du service marchand (Wave Business) ou d'un gestionnaire de compte pour Ziguinchor ;
   2. si l'ouverture du compte se fait entièrement en ligne sur `business.wave.com` ou en agence, et les pièces exigées ;
   3. s'il existe un environnement ou des clés de test pour l'API Checkout (question 1 du message 1).
4. Ne rien communiquer d'autre que le nom de la société, la ville et l'activité : ni NINEA, ni RCCM, ni pièce d'identité, ni code, au téléphone.

## 4. À noter pendant l'appel

| Élément | Réponse |
| --- | --- |
| Date, heure, durée | |
| Nom ou prénom de l'interlocuteur | |
| Message reçu par Wave (oui, non, inconnu) | |
| Contact du service marchand (adresse, téléphone, nom) | |
| Ouverture : en ligne ou en agence ; pièces | |
| Environnement de test : oui (comment), non, inconnu | |
| Numéro de ticket ou de dossier | |

## 5. Après l'appel

- Recopier le tableau ci-dessus en commentaire de #12 (ou le dicter au point quotidien) ; l'agent `product-owner` consigne et coche la case « Appel au 200 600 fait ».
- Contact marchand obtenu : renvoyer le message 1 (avec la question 5 sur la liste blanche d'adresses IP) et le message 2 à ce contact, sans pièce jointe ; les pièces ne partent que par le canal officiel que Wave indiquera par écrit.
- Réponse « pas d'environnement de test » : l'agent `architecte` prépare la proposition d'ADR (bouchon local pour le lot 1, essai réel de faible montant par le titulaire avant le pilote) ; aucune clé de production n'est utilisée avant la décision du product owner titulaire.
- Aucun portail tiers (`developer.wave.com` ou autre cité par un prestataire) n'est utilisé tant que Wave ne l'a pas confirmé par écrit.

## 6. Cases pour #12

- [x] Fiche d'appel au 200 600 préparée (5 novembre)
- [x] Messages envoyés, sans réponse de Wave (confirmé le 5 novembre ; date d'envoi à consigner)
- [ ] Appel au 200 600 fait
- [ ] Contact du service marchand Wave obtenu
- [ ] Réponse sur l'environnement de test

— Équipe FIDJU (agent product-owner)
