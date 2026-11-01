# L0-H3 · Envois de la semaine du 2 novembre 2026 : Wave et Orange Money

Issue : [#12](https://github.com/moustapha-abi/fidju/issues/12). Préparé le 1er novembre 2026 par l'agent `product-owner`. Aucun message n'est envoyé par un agent ; aucun compte n'est créé par un agent (consigne du 24 octobre).

## 1. Où en est l'action

| Élément | État au 1er novembre |
| --- | --- |
| Message 1 à Wave (question technique, signé ABI) | prêt depuis le 27 octobre, non envoyé |
| Message 2 à Wave (ouverture du compte, signé par M. THIAM) | prêt depuis le 29 octobre, envoi prévu cette semaine |
| Message à Orange Money (contrat direct, ADR 0032) | prêt depuis le 30 octobre, non envoyé |
| Compte Orange Developer | créé le 31 octobre par le product owner titulaire pour les SMS ([#18](https://github.com/moustapha-abi/fidju/issues/18)) |
| Intégration Wave au lot 1 | continue sur le bouchon local de l'API Checkout (arbitrage du 29 octobre) |

## 2. Constats nouveaux (recherche du 1er novembre)

| Point | Constat | Source |
| --- | --- | --- |
| Clés API Wave | gérées dans la section « Développeur » du portail Wave Business ; accessible aux seuls administrateurs ; clé affichée une seule fois à la création | [docs.wave.com/checkout](https://docs.wave.com/checkout) (officielle) |
| Environnement de test Wave | la documentation officielle n'en parle pas | même source |
| Liste blanche d'adresses IP | Wave propose de restreindre l'accès à l'API aux adresses IP déclarées : l'adresse du serveur OVHcloud devra être déclarée à la création de la clé | même source |
| Portail `developer.wave.com` et clés `wave_sandbox_…` | annoncés par un prestataire (accès « immédiat »), sans lien vers Wave | [Kolonell](https://kolonell.com/en/blog/wave-orange-money-payment-sandbox-developers-2026) (non officielle) |
| Délai de validation d'un compte Wave Business | 3 à 10 jours ouvrés ; pièces : RCCM, NINEA, pièce d'identité du gérant | [Kolonell](https://kolonell.com/fr/blog/wave-business-api-onboarding-kyc-delais-2026) (non officielle) |
| Bac à sable Orange Money | abonnement à l'API « Orange Money Web Payment » sur `developer.orange.com`, validation manuelle de 2 à 5 jours ouvrés | [Kolonell](https://kolonell.com/en/blog/wave-orange-money-payment-sandbox-developers-2026) (non officielle) |

Conséquence : la question 1 du message 1 reste nécessaire. La réponse de Wave tranche entre la source officielle (rien sur le test) et la source non officielle (portail développeur). Le compte Orange Developer existe déjà : demander l'abonnement au bac à sable Orange Money depuis ce compte ne coûte qu'un geste, mais Orange Money est au lot 2 (ADR 0032) ; ce n'est donc pas proposé ici.

## 3. Ordre d'envoi proposé

| Jour | Geste | Qui | Adresse |
| --- | --- | --- | --- |
| Lundi 2 novembre | Message 1 à Wave | Moustapha (ABI) | de l'adresse ABI, à `sales@wave.com`, `contact@fidju.sn` en copie |
| Lundi 2 novembre | Message 2 à Wave et message à Orange Money | M. THIAM | de `contact@fidju.sn` si l'envoi fonctionne, sinon de son adresse avec `contact@fidju.sn` en copie |
| Jeudi 5 novembre | Sans réponse de Wave : appel au 200600, demander l'adresse du support marchand ou d'un gestionnaire Wave Business | Moustapha | — |
| Dès la réponse | Ouverture du compte dans `business.wave.com`, à la main par le titulaire | M. THIAM | — |

Pièces à avoir sous la main pour Wave et Orange Money : RCCM, NINEA, statuts, pièce d'identité du gérant, justificatif d'adresse du siège.

Ces pièces ne sont pas jointes au premier message : elles ne partent que par le canal officiel indiqué par l'opérateur dans sa réponse, et ne sont jamais versées au dépôt. Aucun compte n'est créé et aucune pièce n'est déposée sur `developer.wave.com` ni sur un autre portail cité par un prestataire tant que Wave ne l'a pas confirmé par écrit (risque d'hameçonnage).

## 4. Ajout au message 1 (une ligne)

Ajouter une question 5 au message 1 du 27 octobre (texte complet dans [#12](https://github.com/moustapha-abi/fidju/issues/12#issuecomment-6436489270)) :

> 5. la liste blanche d'adresses IP s'applique-t-elle aussi aux clés de test, et peut-on déclarer plusieurs adresses (serveur de recette et serveur de production) ?

## 5. Après les envois

- Consigner dans #12 la date d'envoi de chaque message (cases « Message 1 envoyé », « Message 2 envoyé », « Message envoyé à Orange Money »).
- Réponse de Wave sur le test : l'agent `architecte` propose si le bouchon local reste la seule cible des tests du lot 1. S'il n'existe aucun environnement de test, tout usage d'une clé de production avant le pilote est une exception à `CLAUDE.md` : il demande une ADR validée par le product owner titulaire, pas le seul choix de l'architecte.
- Clés API, secret de signature des webhooks Wave et, au lot 2, identifiants Orange Money : créés par le titulaire dans le portail, jamais transmis à un agent ni versés au dépôt ; ils vivent hors du dépôt, dans le gestionnaire de secrets du serveur (seul `.env.example` est versionné).
- Signature des requêtes Wave : choix irréversible à la création de la clé ; l'architecte le confirme avant la création (consigne du 24 octobre).
- Liste blanche d'adresses IP : une adresse IP sortante fixe est nécessaire pour la recette comme pour la production (à voir avec l'agent `devops`) ; les adresses ne sont écrites que dans `infra/`.

— Équipe FIDJU (agent product-owner)
