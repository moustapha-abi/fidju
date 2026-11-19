# L0-H3 · Orange Money : voie d'ouverture du compte marchand, 19 novembre 2026

Issue : [#12](https://github.com/moustapha-abi/fidju/issues/12). Préparé le 19 novembre 2026 par l'agent `product-owner`. Fait suite à l'ADR 0032 (contrat direct avec Sonatel) et à `L0-H3-envoi-semaine-2-novembre.md`. Aucun agent n'appelle, n'envoie de message, ne remplit de formulaire ni ne crée de compte.

## 1. État

- ADR 0032 : demande à Sonatel « envoyée dès maintenant », semaine du 2 novembre. Le message à Orange Money est prêt depuis le 30 octobre et n'est pas consigné comme envoyé (19 jours).
- Le contrat 3.8.1 (#331, fusionnée le 18 novembre) permet déjà au passager de relancer son paiement en Orange Money. L'intégration reste au lot 2, qui suit le procès-verbal de recette du lot 1 (18 décembre, planning de référence).
- Aucune adresse électronique de Sonatel pour les marchands n'est publiée : le message du 30 octobre n'a pas de destinataire officiel.

## 2. Ce que dit Orange (source officielle)

Source : [developer.orange.com, « Orange Money Web Payment / M Payment »](https://developer.orange.com/apis/om-webpay) et sa [FAQ](https://developer.orange.com/apis/om-webpay/faq), consultées le 19 novembre 2026.

| Point | Texte d'Orange |
| --- | --- |
| Sénégal couvert | oui, « Mali, Cameroon, Cote d'Ivoire, Senegal, Madagascar » |
| Qui peut s'abonner | « officially registered retailers (Orange Money merchants - fully KYA compliant) » |
| Où s'abonner | en boutique Orange du pays : « I am a Merchant, I subscribe to the Orange Money service and accept the Web Payment / M Payment offer conditions » |
| Tests | « APIs can be tested by merchants or their integrators prior to going live » ; les détails arrivent par courriel après l'abonnement |
| Frais, délais, remboursement, signature des notifications | non publiés ; « speak to your local Orange operator » |

Conséquence : la voie officielle passe par une **boutique Orange**, pas par un courriel. Le compte marchand Orange Money de Kanuuren SUARL est le prérequis ; l'offre « Web Payment » s'y ajoute.

## 3. Ce que dit un prestataire (non officiel, à faire confirmer)

Source : [Kolonell, « Orange Money Max It : intégration »](https://kolonell.com/fr/blog/orange-money-maxit-api-integration-paiement-senegal-2026), agence qui vend l'intégration.

- Web Payment renommé « Max It » ; portail marchand `maxitpay.orange.sn` (adresse non confirmée par Orange ou Sonatel : **aucun dépôt de pièce sur ce portail** sans confirmation écrite d'Orange, risque d'hameçonnage).
- Pièces : NINEA, extrait RCCM, pièce d'identité du gérant. Contact d'un conseiller sous 5 à 15 jours ouvrés.
- Frais annoncés : environ 1,5 % (l'ADR 0032 citait 2 %). Reversement sur compte bancaire UEMOA en 48 à 72 h.
- Remboursement : manuel, depuis le back-office marchand ; pas d'API de remboursement. Effet sur le double paiement Wave puis Orange Money : remboursement manuel par l'administrateur.

## 4. Options

| Option | Geste | Délai jusqu'aux accès de test | Recommandation |
| --- | --- | --- | --- |
| **A** | M. THIAM se rend à la boutique Orange de Ziguinchor avec les pièces de Kanuuren : compte marchand Orange Money, puis offre Web Payment / M Payment | 1 à 3 semaines (non officiel) : accès avant le début du lot 2 | **oui** |
| B | Envoyer le message du 30 octobre faute d'adresse officielle, à une adresse trouvée en boutique ou par le 1441 | inconnu | non |
| C | Attendre le début du lot 2 (après le 18 décembre) | 1 à 3 semaines après le début du lot 2 | non (contraire à l'ADR 0032) |

## 5. Pièces et questions pour la boutique (option A)

Pièces : extrait RCCM de moins de 3 mois, NINEA, statuts, pièce d'identité du gérant, justificatif du siège, RIB de Kanuuren SUARL, ligne Orange au nom de Kanuuren si la boutique l'exige.

Questions à poser, réponses à noter dans #12 :

1. Frais de l'offre Web Payment / M Payment pour un marchand de transport, et plafonds par opération.
2. Délai d'activation et de remise des identifiants de test.
3. Un environnement de test existe-t-il, avec des numéros fictifs ?
4. La notification de paiement envoyée au serveur est-elle signée ? Par quel moyen ?
5. Un remboursement est-il possible par API, ou seulement depuis le portail marchand ?
6. Adresse officielle du portail marchand et de la documentation technique.

## 6. Message à M. THIAM, prêt (tutoiement)

> Bonjour Christian,
>
> Pour Orange Money, Orange ne traite pas les demandes de paiement en ligne par courriel : l'abonnement se fait en boutique Orange. Peux-tu passer à la boutique Orange de Ziguinchor avec les pièces de Kanuuren (RCCM, NINEA, statuts, ta pièce d'identité, justificatif du siège, RIB) et demander :
>
> 1. l'ouverture d'un compte marchand Orange Money au nom de Kanuuren SUARL ;
> 2. l'abonnement à l'offre « Web Payment / M Payment » (paiement depuis une application).
>
> Je t'envoie six questions à leur poser ; note les réponses, et ne saisis aucun code ni mot de passe reçu ailleurs que dans le portail qu'ils t'indiqueront.
>
> Merci,
> Moustapha

## 7. Cases pour #12

- [x] Voie officielle d'abonnement Orange Money Web Payment relevée (boutique Orange, compte marchand préalable), 19 novembre
- [ ] Message de la section 6 envoyé à M. THIAM
- [ ] Passage en boutique Orange, réponses aux six questions consignées

— Équipe FIDJU (agent product-owner)
