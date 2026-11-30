# L0-H2 · Réception du D-U-N-S et ouverture des comptes des stores

Issue : [#11](https://github.com/moustapha-abi/fidju/issues/11). Préparé le 2 novembre 2026 par l'agent `product-owner`. Aucun agent ne remplit de formulaire Apple ou Google, ne crée de compte, ne paie ni n'accepte de conditions (consigne du 24 octobre, ADR 0036).

## 1. Où en est l'action

| Élément | État au 2 novembre |
| --- | --- |
| Demande de D-U-N-S (outil d'Apple) | faite le 30 octobre par le product owner titulaire |
| Numéro D-U-N-S | attendu au plus tard le vendredi 6 novembre (5 jours ouvrés), puis jusqu'à 2 jours ouvrés avant qu'Apple le reconnaisse |
| Relance de Dun & Bradstreet si rien n'arrive | vendredi 13 novembre (2 semaines après la demande) |
| Compte Google `contact@fidju.sn`, `fidju.sn` vérifié dans Search Console | faits le 31 octobre ; contrôle à remettre à M. THIAM avant la Play Console (ADR 0036) |
| Nouveau mandat Kanuuren SUARL → ABI | rédigé le 31 octobre ; non signé par M. THIAM ni par ABI |
| Message au juriste | texte validé le 29 octobre ; non envoyé ; pièce jointe à remplacer par le nouveau mandat |

## 2. À la réception du numéro (geste de Moustapha, 10 minutes)

1. Noter la date de réception dans l'issue #11 (le numéro lui-même n'est pas secret ; il peut y être noté).
2. Dans l'outil d'Apple ([developer.apple.com/enroll/duns-lookup](https://developer.apple.com/enroll/duns-lookup/)), rechercher « KANUUREN SUARL », Sénégal. Vérifier que le nom et l'adresse affichés sont **exactement** ceux du RCCM : « KANUUREN SUARL », « Quartier Santhiaba, Lot N°51, Ziguinchor ».
3. Si le nom ou l'adresse diffère, ou si le statut n'est pas celui d'une société : demander la correction à Dun & Bradstreet **avant** toute inscription (Apple et Google refusent ou restreignent un compte dont le nom ne correspond pas), puis attendre 2 jours ouvrés.
4. Si l'outil d'Apple ne trouve pas encore le numéro : attendre 2 jours ouvrés, sans refaire de demande.

Source : [Apple, D-U-N-S](https://developer.apple.com/support/d-u-n-s/) : nom de l'entité juridique seulement, pas de nom commercial ; jusqu'à 2 jours ouvrés de transmission à Apple ; contacter D&B après 2 semaines sans numéro.

## 3. Séance avec M. THIAM (une heure, sur son téléphone et son ordinateur)

À caler dès que le numéro est reconnu par Apple. Ordre conseillé, chaque étape faite par M. THIAM lui-même, depuis sa connexion habituelle, sans VPN :

| # | Geste | Prérequis | Coût |
| --- | --- | --- | --- |
| 0 | Signer le nouveau mandat (M. THIAM et ABI), daté du jour | mandat imprimé en deux exemplaires | — |
| 1 | Reprendre le compte Google `contact@fidju.sn` : nouveau mot de passe, son téléphone en validation en deux étapes, nouveaux codes de secours | présence de Moustapha | — |
| 2 | Créer la Play Console, type « Organisation », avec ce compte : nom, adresse et téléphone identiques au profil D-U-N-S ; site `https://fidju.sn` (déjà vérifié) ; e-mail public `contact@fidju.sn` ; téléphone public +221 77 205 61 35 | D-U-N-S reconnu ; pièce d'identité de M. THIAM | 25 USD, une fois |
| 3 | Créer son identifiant Apple personnel, double authentification sur son téléphone | — | — |
| 4 | S'inscrire au programme Apple Developer comme organisation « KANUUREN SUARL », avec le D-U-N-S ; répondre à l'appel de vérification d'Apple | D-U-N-S reconnu par Apple ; site `fidju.sn` en ligne ; e-mail sur le domaine | 99 USD par an |
| 5 | Inviter ABI : utilisateur nominatif dans la Play Console, membre de l'équipe Apple (rôle Admin ou App Manager) | comptes validés | — |

Précautions (consigne du 24 octobre) : un seul essai par store ; en cas de refus, passer par le support, jamais par un second compte. Le paiement est pris en charge par ABI pour le compte de M. THIAM (précision du 24 octobre) : prévoir la carte au moment des étapes 2 et 4.

Délais annoncés après dépôt : examen Google de 24 à 48 heures en général, parfois plusieurs jours ; validation Apple non chiffrée par Apple. Un compte organisation Google n'est pas soumis au test fermé de 12 testeurs pendant 14 jours imposé aux comptes personnels récents.

## 4. Message à M. THIAM, prêt à envoyer (tutoiement)

> Bonjour Christian,
>
> Le numéro D-U-N-S de Kanuuren SUARL doit arriver d'ici vendredi 6 novembre. Dès qu'Apple le reconnaît, il nous faut une séance d'une heure ensemble pour ouvrir les comptes Google Play et Apple au nom de Kanuuren. C'est toi qui fais les gestes : les plateformes l'exigent du gérant.
>
> Ce qu'il faut avoir ce jour-là :
> - ta pièce d'identité (CNI ou passeport) ;
> - ton téléphone (codes de vérification et appel d'Apple) ;
> - le nouveau mandat, que nous signerons tous les deux en début de séance.
>
> Quel jour te convient entre le lundi 9 et le vendredi 13 novembre ?
>
> Moustapha

## 5. Relance à Dun & Bradstreet, prête pour le 13 novembre (seulement si aucun numéro n'est arrivé)

À envoyer par Moustapha, en réponse à l'e-mail de confirmation de Dun & Bradstreet (même fil), depuis l'adresse ABI déclarée comme contact :

> Subject: D-U-N-S request for KANUUREN SUARL (Senegal), submitted on 30 October 2026 via Apple
>
> Hello,
>
> On 30 October 2026 we requested a D-U-N-S Number for KANUUREN SUARL through Apple's D-U-N-S lookup tool, for enrolment in the Apple Developer Program. Two weeks later we have not received the number.
>
> Legal name: KANUUREN SUARL
> Address: Quartier Santhiaba, Lot N°51, Ziguinchor, Senegal
> Company phone: +221 77 205 61 35
> Registration: RCCM SN.ZGR.2026.B.2253 (16 September 2026), NINEA 013380093
>
> Could you tell us the status of this request and whether any document is needed? We can provide the trade register extract on request.
>
> Kind regards,
> Moustapha Mbodj, Africa Blue Interaction, on behalf of KANUUREN SUARL

Le RCCM n'est joint que si D&B le demande, par son canal officiel ; il n'est jamais versé au dépôt.

## 6. Cases de l'issue #11 concernées

- [ ] Nouveau mandat signé par M. THIAM et par ABI
- [ ] Message envoyé au juriste (avec le nouveau mandat)
- [ ] Numéro D-U-N-S reçu, nom et adresse vérifiés dans l'outil d'Apple
- [ ] Compte `contact@fidju.sn` remis sous le contrôle de M. THIAM
- [ ] Play Console (organisation) créée par M. THIAM
- [ ] Inscription Apple (organisation) faite par M. THIAM
- [ ] ABI invitée dans les deux consoles

## 7. Point du 6 novembre 2026 : échéance des 5 jours ouvrés

Aujourd'hui, vendredi 6 novembre, est le dernier des 5 jours ouvrés annoncés par Dun & Bradstreet pour la demande du 30 octobre. Aucune date de réception n'est consignée dans l'issue #11.

### Contrôle du jour (Moustapha, 5 minutes)

1. Chercher dans la boîte de l'adresse ABI déclarée comme contact un e-mail de Dun & Bradstreet (expéditeur `dnb.com`) contenant le numéro.
2. Numéro reçu : appliquer la section 2 ci-dessus et vérifier en plus, dans l'outil d'Apple, que la forme juridique affichée est une société (« corporation », « limited liability company » ou équivalent) et **non** « sole proprietorship ». Raison : Apple renvoie une entreprise individuelle ou « single-person business » vers l'inscription en nom propre ; Kanuuren SUARL est une société à associé unique, donc une personne morale, mais le mot « unipersonnelle » peut être mal classé par D&B. Si la forme est erronée, demander la correction par le canal ci-dessous, avant toute inscription.
3. Numéro non reçu : ne rien refaire ; attendre jusqu'au vendredi 13 novembre, puis envoyer la relance de la section 5.

### Canal de Dun & Bradstreet pour les demandes faites depuis Apple

Apple renvoie vers un formulaire dédié de D&B : [support.dnb.com/?CUST=APPLEDEV](https://support.dnb.com/?CUST=APPLEDEV), à utiliser pour la relance du 13 novembre (section 5, même texte) si le fil de l'e-mail de confirmation n'existe pas, ainsi que pour toute correction du nom, de l'adresse ou de la forme juridique. Le message « Your organization is not listed as a legal entity » à l'inscription appelle le même canal, avec l'extrait du RCCM prêt (jamais versé au dépôt).

### Délais confirmés le 6 novembre

| Étape | Délai annoncé | Source |
| --- | --- | --- |
| Attribution du numéro par D&B | jusqu'à 5 jours ouvrés, sans accélération possible | [Apple, D-U-N-S](https://developer.apple.com/support/D-U-N-S/) |
| Transmission à Apple après réception | jusqu'à 2 jours ouvrés | idem |
| Correction du profil D&B transmise à Apple | jusqu'à 2 jours ouvrés | idem |
| Relance de D&B | après 2 semaines sans numéro, soit le 13 novembre | idem |
| Play Console, compte organisation | numéro D-U-N-S obligatoire ; demande gratuite chez D&B | [Google Play, aide Play Console](https://support.google.com/googleplay/android-developer/answer/13634885) |

Conséquence pour le calendrier : avec un numéro reçu aujourd'hui, Apple le reconnaît au plus tard le mardi 10 novembre ; la séance avec M. THIAM (section 3) peut se tenir à partir du mercredi 11 novembre. Le message de la section 4 reste valable en remplaçant « entre le lundi 9 et le vendredi 13 novembre » par « entre le mercredi 11 et le vendredi 13 novembre ».

## 8. Point du 12 novembre 2026 : veille de la relance

Aucune date de réception du D-U-N-S n'est consignée dans l'issue #11 au 12 novembre, 07 h 40 (heure de Dakar). Demain, vendredi 13 novembre, la demande du 30 octobre atteint deux semaines : c'est le seuil fixé par Apple pour écrire à Dun & Bradstreet. Date limite inscrite au planning de référence (section 7.1, ADR 0052) : 13 novembre.

### Règle d'Apple, relue le 12 novembre

Source : [Apple, D-U-N-S](https://developer.apple.com/support/D-U-N-S/) :

- « please allow up to 5 business days to receive your number from D&B » ; aucune accélération possible ;
- « If your application has taken longer than two weeks to process, please email D&B » : lien [support.dnb.com/?CUST=APPLEDEV](https://support.dnb.com/?CUST=APPLEDEV) ;
- « please allow up to 2 business days for Apple to receive your information from D&B ».

Inchangé par rapport à la section 7.

### Geste du titulaire demain, vendredi 13 novembre (10 minutes)

1. Chercher dans la boîte de l'adresse ABI déclarée un e-mail de `dnb.com`.
2. **Numéro reçu** : appliquer la section 2 (nom, adresse, forme juridique dans l'outil d'Apple) et noter la date dans #11. Ne pas envoyer la relance.
3. **Rien reçu** : envoyer le texte de la section 5, en réponse à l'e-mail de confirmation de D&B s'il existe, sinon par le formulaire [support.dnb.com/?CUST=APPLEDEV](https://support.dnb.com/?CUST=APPLEDEV). Noter la date d'envoi dans #11.

### Conséquence pour la séance avec M. THIAM

Planning de référence : séance au plus tard le vendredi 20 novembre (dès le D-U-N-S reconnu par Apple). Avec un numéro reçu le 13 novembre, Apple le reconnaît au plus tard le mardi 17 novembre. Le message de la section 4 devient :

> Bonjour Christian,
>
> Le numéro D-U-N-S de Kanuuren SUARL est en cours chez Dun & Bradstreet. Dès qu'Apple le reconnaît, il nous faut une séance d'une heure ensemble pour ouvrir les comptes Google Play et Apple au nom de Kanuuren. C'est toi qui fais les gestes : les plateformes l'exigent du gérant.
>
> Ce qu'il faut avoir ce jour-là :
> - ta pièce d'identité (CNI ou passeport) ;
> - ton téléphone (codes de vérification et appel d'Apple) ;
> - le nouveau mandat, que nous signerons tous les deux en début de séance.
>
> Peux-tu bloquer une heure entre le mardi 17 et le vendredi 20 novembre ? Je te confirme le jour dès que le numéro est reconnu.
>
> Moustapha

À envoyer dès demain, avec ou sans numéro : réserver le créneau ne coûte rien et évite de perdre la semaine du 16 novembre.

### Si aucun numéro n'arrive au 20 novembre

Le compte Apple ne peut plus être ouvert avant la fin de novembre ; le critère 1 de G2 (TestFlight) passe sur la réserve « compte Apple » du planning (section 1.1). La Play Console exige aussi le D-U-N-S pour un compte organisation : l'Android reste démontrable en recette par APK direct, sans la piste de test.

### Cases de l'issue #11 concernées

- [x] Règle d'Apple relue et geste du 13 novembre décrit (12 novembre)
- [ ] Relance envoyée à D&B, ou numéro reçu (13 novembre)
- [ ] Créneau de la séance réservé avec M. THIAM (17 au 20 novembre)

— Équipe FIDJU (agent product-owner)

## 9. Point du 13 novembre 2026 : jour de la relance

État à 07 h 40 (heure de Dakar) : aucune réception du D-U-N-S consignée dans #11. La demande du 30 octobre a deux semaines aujourd'hui.

### Ordre des gestes du titulaire (15 minutes)

1. **Boîte de l'adresse ABI déclarée** : chercher un e-mail de `dnb.com` (dossiers « Promotions » et « Spam » compris).
2. **Nouvelle recherche dans l'outil d'Apple** ([developer.apple.com/enroll/duns-lookup](https://developer.apple.com/enroll/duns-lookup/)) avec « KANUUREN SUARL », Sénégal, avant toute relance. Si un numéro est affiché, « Continue » le fait envoyer par e-mail par Apple Developer : la relance devient inutile. Ce cas arrive quand D&B attribue le numéro sans que son e-mail soit reçu.
3. **Ni e-mail ni résultat** : envoyer la relance de la section 5 par [support.dnb.com/?CUST=APPLEDEV](https://support.dnb.com/?CUST=APPLEDEV), en citant la date de la demande (30 octobre) et l'adresse du RCCM.
4. **Dans tous les cas** : envoyer à M. THIAM le message de la section 8 pour bloquer une heure entre le 17 et le 20 novembre.
5. Noter dans #11 la date et l'issue (numéro reçu, relance envoyée, créneau réservé).

Source de l'étape 2 : guide de l'outil d'Apple repris par [Prompt Engage](https://prompt-engage.helpscoutdocs.com/article/2287-apple-developer-enrollment-how-to-get-a-d-u-n-s-number-using-apples-d-u-n-s-number-look-up-tool) (« If you have a DUNS number, it will be displayed as a result »), consulté le 13 novembre 2026.

### Échéances suivantes

- Relance envoyée le 13 novembre : D&B n'annonce aucun délai de réponse ; contrôle suivant dans le point du 17 novembre.
- Numéro reconnu par Apple au plus tard le 20 novembre : séance des comptes des stores tenue dans la semaine. Sinon, réserve « compte Apple » du planning (section 1.1) sur le critère 1 de G2.

### Cases de l'issue #11 concernées

- [x] Ordre des gestes du 13 novembre fixé, recherche dans l'outil d'Apple ajoutée avant la relance (13 novembre)
- [ ] Numéro trouvé ou relance envoyée à D&B (13 novembre)
- [ ] Message de réservation envoyé à M. THIAM (13 novembre)

— Équipe FIDJU (agent product-owner)

## 10. Point du 14 novembre 2026 : échéance réaliste du D-U-N-S et condition de Google

État à 07 h 40 (heure de Dakar) : rien de consigné dans #11 depuis le 2 novembre (ni réception, ni relance, ni créneau avec M. THIAM). Les gestes de la section 9 restent à faire ; aucun ne demande d'être en semaine sauf l'envoi à D&B, qui peut partir aujourd'hui.

### Fait relevé : Google annonce jusqu'à 30 jours

Source officielle : [Google, « Required information to create a Play Console developer account »](https://support.google.com/googleplay/android-developer/answer/13628312), consultée le 14 novembre 2026.

| Point | Ce que dit Google | Effet pour FIDJU |
| --- | --- | --- |
| D-U-N-S obligatoire | « You can't create an organization developer account without a valid D-U-N-S number. » | La Play Console de Kanuuren SUARL attend le numéro, comme Apple |
| Délai de D&B | demande gratuite, « This process can take up to 30 days » | Demande du 30 octobre : échéance réaliste **29 novembre**, et non 6 novembre (délai d'Apple, section 2) |
| Concordance | nom légal et adresse du profil de paiement Google identiques au profil D&B | À l'étape 2 de la section 3, recopier le nom et l'adresse affichés par l'outil d'Apple, mot pour mot |
| Sans numéro | autre méthode de vérification seulement pour une organisation qui ne peut pas en obtenir un, à demander au support **avant** de créer le compte ; ni dérogation ni prolongation | Ne pas l'invoquer : D&B couvre le Sénégal (fiches d'entreprises sénégalaises sur dnb.com) |

### Conséquences

- La date du 20 novembre (section 9) reste celle du planning, mais elle n'est plus probable : sans numéro le 20 novembre, la séance des comptes glisse au plus tôt à la semaine du 30 novembre. Le critère 1 de G2 (TestFlight) passe alors par la réserve « compte Apple » du planning (section 1.1). Le titulaire décide s'il l'active dès le 20 novembre.
- La relance de la section 5 garde tout son intérêt : D&B peut attribuer le numéro sans l'avoir notifié ; la recherche dans l'outil d'Apple (section 9, geste 2) reste le premier geste.

### Gestes du titulaire (inchangés, 15 minutes, ordre de la section 9)

1. Boîte de l'adresse ABI déclarée, recherche d'un e-mail de `dnb.com`.
2. Recherche « KANUUREN SUARL », Sénégal, dans l'outil d'Apple.
3. Sans résultat : relance de la section 5 par [support.dnb.com/?CUST=APPLEDEV](https://support.dnb.com/?CUST=APPLEDEV).
4. Message de la section 8 à M. THIAM, créneau à poser entre le 17 et le 20 novembre, avec un second créneau de repli entre le 30 novembre et le 4 décembre.
5. Noter dans #11 la date et le résultat.

### Cases de l'issue #11 concernées

- [x] Délai de D&B annoncé par Google (30 jours) relevé, échéance réaliste fixée au 29 novembre (14 novembre)
- [ ] Numéro trouvé ou relance envoyée à D&B
- [ ] Message de réservation envoyé à M. THIAM (créneau principal et créneau de repli)

— Équipe FIDJU (agent product-owner)

## 11. Point du 16 novembre 2026 : semaine de la séance, D&B peut appeler

État à 07 h 40 (heure de Dakar) : rien de consigné dans #11 depuis le 2 novembre. La demande du 30 octobre a 17 jours ; la semaine prévue pour la séance (17 au 20 novembre) commence demain.

### Faits relevés (page D-U-N-S d'Apple, consultée le 16 novembre 2026)

Source : [Apple, D-U-N-S Number](https://developer.apple.com/support/D-U-N-S/).

| Point | Ce que dit Apple | Effet pour FIDJU |
| --- | --- | --- |
| Appel de D&B | « a D&B representative may contact you directly for more information (such as your business type or number of employees). Please have your business registration documents ready. » | Un appel manqué peut bloquer la demande sans retour écrit. Le téléphone déclaré (+221 77 205 61 35) doit être joignable et la personne qui répond doit connaître : forme SUARL, activité (transport de passagers), effectif, date d'immatriculation |
| Accélération | « Expediting your D-U-N-S Number creation process will not shorten this waiting period. » | Ne payer aucune option d'accélération proposée par D&B ou un tiers |
| Seul canal | courriel par [support.dnb.com/?CUST=APPLEDEV](https://support.dnb.com/?CUST=APPLEDEV), au-delà de deux semaines | Le seuil est dépassé depuis le 13 novembre : la relance de la section 5 peut partir aujourd'hui |

### Fiche pour un appel de D&B (à remettre à la personne qui répond au +221 77 205 61 35)

| Question probable | Réponse |
| --- | --- |
| Nom légal | KANUUREN SUARL |
| Forme | SUARL (société unipersonnelle à responsabilité limitée) |
| Activité | transport de passagers en tricycle, Ziguinchor |
| Adresse | Quartier Santhiaba, Lot N°51, Ziguinchor, Sénégal |
| Immatriculation | RCCM SN.ZGR.2026.B.2253, 16 septembre 2026 ; NINEA 013380093 |
| Gérant | M. THIAM Christian |
| Effectif | à confirmer par M. THIAM avant l'envoi (chauffeurs salariés du pilote compris ou non) |

### Gestes du titulaire aujourd'hui (15 minutes, ordre de la section 9)

1. Boîte ABI déclarée : e-mail de `dnb.com` (dossiers « Promotions » et « Spam » compris).
2. Recherche « KANUUREN SUARL », Sénégal, dans l'outil d'Apple.
3. Sans résultat : relance de la section 5 par le canal ci-dessus.
4. Fiche ci-dessus transmise à la personne qui répond au numéro déclaré.
5. Message à M. THIAM (section 8) : la date proposée devient le **vendredi 20 novembre**, avec le repli du 30 novembre au 4 décembre.
6. Noter dans #11 la date et le résultat.

### Décision à prendre au 20 novembre

Sans numéro reconnu par Apple le vendredi 20 novembre : A, activer dès ce jour la réserve « compte Apple » sur le critère 1 de G2 (TestFlight), Android démontré par APK direct ; B, attendre le numéro jusqu'au 29 novembre (délai annoncé par Google) avant de trancher. Recommandation : A, qui ne coûte rien et se lève dès le numéro reçu.

### Cases de l'issue #11 concernées

- [x] Appel possible de D&B relevé, fiche de réponse prête (16 novembre)
- [ ] Numéro trouvé ou relance envoyée à D&B
- [ ] Message de réservation envoyé à M. THIAM (20 novembre, repli 30 novembre au 4 décembre)

— Équipe FIDJU (agent product-owner)

## 12. Point du 18 novembre 2026 : la réserve « compte Apple » et la vérification des développeurs Android

État à 07 h 40 (heure de Dakar) : rien de consigné dans #11 depuis le 2 novembre. La demande du 30 octobre a 19 jours ; la séance prévue le vendredi 20 novembre n'est pas réservée avec M. THIAM.

### Fait relevé : Google impose la vérification des développeurs hors Play, par pays

Source officielle : [Google, « Understanding Android developer verification »](https://support.google.com/android-developer-console/answer/16561738?hl=en), consultée le 18 novembre 2026.

| Point | Ce que dit Google | Effet pour FIDJU |
| --- | --- | --- |
| Pays concernés depuis le 30 septembre 2026 | Indonésie, Singapour, Thaïlande | Sénégal non concerné en 2026 |
| Extension | « expanded globally for all apps on certified Android devices in 2027 » | Le pilote, s'il démarre en 2027, tombera sous la règle : une APK installée hors Play devra venir d'un développeur vérifié |
| Installation par ADB | toujours permise pour développer et tester sur ses propres appareils | La démonstration Android du jalon G2 par APK direct (option A de la décision du 20 novembre) reste possible |
| Appareils gérés | une app distribuée par le magasin d'une organisation sur des appareils gérés n'a pas à être vérifiée ; Google conseille de l'enregistrer quand même | L'app chauffeur, poussée par la console de gestion sur les téléphones en mode kiosque (ADR 0056), n'est pas bloquée ; à confirmer avec l'agent `devops` (#303) |
| Compte de distribution limitée | gratuit, jusqu'à 20 appareils, sans pièce d'identité | Repli possible pour la recette si la Play Console de Kanuuren tarde, sans remplacer le compte organisation |

### Conséquence pour la décision du 20 novembre

L'option A (réserve « compte Apple » activée le 20 novembre, Android démontré par APK direct) ne se heurte à aucune règle de Google en 2026. Elle ne dispense pas de la Play Console de Kanuuren SUARL : l'app passager reste publiée sur Google Play, et toute APK distribuée hors Play en 2027 devra être signée par le compte vérifié de Kanuuren. Recommandation inchangée : A.

### Gestes du titulaire (inchangés, 15 minutes, ordre de la section 11)

1. Boîte ABI déclarée : e-mail de `dnb.com` (dossiers « Promotions » et « Spam » compris).
2. Recherche « KANUUREN SUARL », Sénégal, dans l'outil d'Apple.
3. Sans résultat : relance de la section 5 par [support.dnb.com/?CUST=APPLEDEV](https://support.dnb.com/?CUST=APPLEDEV).
4. Message à M. THIAM aujourd'hui au plus tard : séance le vendredi 20 novembre si le numéro est reconnu, sinon repli du 30 novembre au 4 décembre.
5. Noter dans #11 la date et le résultat.

### Cases de l'issue #11 concernées

- [x] Règle de vérification des développeurs Android relevée : Sénégal non concerné en 2026, APK direct et appareils gérés possibles (18 novembre)
- [ ] Numéro trouvé ou relance envoyée à D&B
- [ ] Message de réservation envoyé à M. THIAM (20 novembre, repli 30 novembre au 4 décembre)

— Équipe FIDJU (agent product-owner)

## 13. Point du 20 novembre 2026 : jour de la décision sur la réserve « compte Apple »

État à 07 h 40 (heure de Dakar) : rien de consigné dans #11 depuis le 2 novembre (ni numéro, ni relance de D&B, ni créneau avec M. THIAM). La demande du 30 octobre a 21 jours. Aujourd'hui est la date fixée par le planning pour la séance des comptes et pour trancher la réserve.

### Fait relevé : la validation d'Apple peut elle-même durer plusieurs semaines

Source : forum Apple Developer, [« Organization enrollment pending since September 28, 2026 »](https://developer.apple.com/forums/thread/852815), consulté le 20 novembre 2026. Une inscription d'organisation, D-U-N-S en main, déposée le 28 septembre, était encore « Pending » plus de trois semaines après, sans demande de pièce ni appel. Aucune réponse d'Apple dans le fil ; source non officielle, un cas isolé. Le seul conseil donné (par un autre développeur) : écrire au support Apple Developer avec l'identifiant d'inscription, après avoir vérifié que le nom et l'adresse sont ceux du profil D&B.

Effet pour FIDJU : même avec un numéro reçu le 29 novembre (délai annoncé par Google, section 10), la chaîne « reconnaissance par Apple (2 jours ouvrés) → séance → validation d'Apple (durée non annoncée) → TestFlight » n'a aucune marge garantie avant le 22 décembre. L'option A (réserve activée aujourd'hui) ne retarde rien et se lève dès le compte validé.

### Si le titulaire répond A (recommandé)

1. Noter dans #11 : « Réserve "compte Apple" activée le 20 novembre ; Android démontré par APK direct au jalon G2 ».
2. Gestes inchangés de la section 11 (boîte `dnb.com`, outil d'Apple, relance par [support.dnb.com/?CUST=APPLEDEV](https://support.dnb.com/?CUST=APPLEDEV)) : la réserve ne dispense pas du numéro.
3. Envoyer à M. THIAM le message ci-dessous, pour le créneau de repli.
4. Au dépôt de l'inscription Apple : noter l'identifiant d'inscription (Enrollment ID) dans #11 ; sans nouvelle après 10 jours ouvrés, écrire au support Apple Developer avec cet identifiant.

### Message à M. THIAM, prêt à envoyer (tutoiement)

> Bonjour Christian,
>
> Le numéro D-U-N-S de Kanuuren SUARL n'est pas encore arrivé ; Google annonce jusqu'à 30 jours, donc vers le 29 novembre. La séance prévue aujourd'hui pour ouvrir les comptes Google Play et Apple est reportée.
>
> Peux-tu bloquer une heure entre le lundi 30 novembre et le vendredi 4 décembre ? Je te confirme le jour dès que le numéro est reconnu par Apple.
>
> Ce qu'il faudra ce jour-là : ta pièce d'identité, ton téléphone, et le nouveau mandat que nous signerons tous les deux.
>
> Moustapha

### Cases de l'issue #11 concernées

- [x] Délai de validation d'Apple après dépôt relevé (cas du forum, non officiel), message de report prêt (20 novembre)
- [ ] Décision sur la réserve « compte Apple » notée dans #11
- [ ] Numéro trouvé ou relance envoyée à D&B
- [ ] Créneau de repli réservé avec M. THIAM (30 novembre au 4 décembre)

— Équipe FIDJU (agent product-owner)

## 14. Point du 22 novembre 2026 : réserve toujours sans décision, délais d'Apple relevés

État à 07 h 40 (heure de Dakar) : rien de consigné dans #11 depuis le 2 novembre. La demande de D-U-N-S du 30 octobre a 23 jours. La décision sur la réserve « compte Apple », attendue le 20 novembre, n'est pas prise.

### Faits relevés (forum Apple Developer, consulté le 22 novembre 2026, sources non officielles)

| Fil | Délai rapporté après dépôt de l'inscription d'organisation |
| --- | --- |
| [« Enrollment Pending 40+ Days, No Response from Support »](https://developer.apple.com/forums/thread/853765) | plus de 40 jours, sans réponse du support |
| [« stuck for 7+ weeks, phone support unreachable (Poland/EU) »](https://developer.apple.com/forums/thread/844104) | plus de 7 semaines |
| [« Stuck in Document Review for 2+ Months »](https://developer.apple.com/forums/thread/841476) | plus de 2 mois, en revue des pièces |
| [« Pending for Over 3 Weeks (D-U-N-S Verified) »](https://developer.apple.com/forums/thread/815009) | plus de 3 semaines, D-U-N-S déjà reconnu |

Page officielle relue : [developer.apple.com/support/d-u-n-s](https://developer.apple.com/support/d-u-n-s/) (aucun délai garanti pour la validation de l'inscription).

### Conséquence

Avec un numéro reçu vers le 29 novembre et une séance du 30 novembre au 4 décembre, la validation d'Apple peut dépasser le 22 décembre d'après ces cas. L'option A (réserve activée, Android démontré par APK direct au jalon G2) reste la seule qui ne dépend pas de ce délai. Recommandation inchangée : A, à décider avant le mercredi 25 novembre pour réserver le créneau de M. THIAM (message de la section 13).

### Gestes du titulaire (15 minutes, inchangés)

1. Boîte ABI : e-mail de `dnb.com` (dossiers « Promotions » et « Spam » compris).
2. Recherche « KANUUREN SUARL », Sénégal, dans l'outil d'Apple.
3. Sans résultat : relance de la section 5 par [support.dnb.com/?CUST=APPLEDEV](https://support.dnb.com/?CUST=APPLEDEV).
4. Répondre « A » ou « B » sur la réserve ; si A, envoyer le message de la section 13 à M. THIAM.
5. Noter dans #11 la date et le résultat.

### Cases de l'issue #11 concernées

- [x] Délais de validation d'Apple relevés sur quatre cas (22 novembre)
- [ ] Décision sur la réserve « compte Apple » notée dans #11
- [ ] Numéro trouvé ou relance envoyée à D&B
- [ ] Créneau de repli réservé avec M. THIAM (30 novembre au 4 décembre)

— Équipe FIDJU (agent product-owner)

## 15. Point du 25 novembre 2026 : échéance de la réserve « compte Apple »

État à 07 h 40 (heure de Dakar) : rien de consigné dans #11 depuis le 2 novembre. La demande de D-U-N-S du 30 octobre a 26 jours ; le délai de 30 jours annoncé par Google (section 10) tombe le 29 novembre. La décision sur la réserve, attendue avant aujourd'hui, n'est pas prise.

### Faits relevés

- Boîte de courriel reliée à l'équipe, recherche du 25 novembre (`dnb`, « D-U-N-S », « Dun & Bradstreet », « Apple Developer », Kanuuren, tous dossiers, 40 derniers jours) : aucun message. Si cette boîte n'est pas celle déclarée à D&B, le geste 1 reste à faire.
- Conditions d'Apple pour une organisation, relues sur [developer.apple.com/help/account/membership/program-enrollment](https://developer.apple.com/help/account/membership/program-enrollment/) le 25 novembre 2026 :

| Condition d'Apple (citation) | État pour Kanuuren SUARL |
| --- | --- |
| « We don't accept DBAs, fictitious businesses, trade names, or branches » : la raison sociale devient le nom du vendeur | inscrire « KANUUREN SUARL », pas « FIDJU » ; FIDJU reste le nom de l'app |
| D-U-N-S obligatoire | attendu (section 10) |
| Titulaire : « owner/founder, executive team member… » | M. THIAM, gérant (ADR 0036) : aucune attestation de tiers à prévoir |
| « Your work email address needs to be associated with your organization's domain name » | `contact@fidju.sn` (section 1) |
| Site « publicly available and functional », domaine associé à l'organisation ; page minimale refusée | `https://fidju.sn` : vérifier le jour de la séance que la page cite Kanuuren SUARL (mentions de l'issue #11) |
| Compte Apple avec double authentification, noms légaux (« an alias, nickname, or company name in the name fields will cause a delay ») | compte Apple de M. THIAM, prénom et nom de sa pièce d'identité |
| Pièces notariées possibles selon la région ; aucun délai de traitement annoncé | prévoir statuts et RCCM en copie le jour de la séance |
| 99 USD par an | inchangé |

### Conséquence

Le créneau du 30 novembre au 4 décembre n'est pas réservé. Le message de la section 13 reste valable s'il part au plus tard le vendredi 27 novembre ; au-delà, le repli suivant est la semaine du 7 au 11 décembre, ce qui exclut TestFlight avant le 22 décembre au vu des délais relevés en section 14. Recommandation inchangée : A.

### Gestes du titulaire (15 minutes)

1. Boîte ABI déclarée à D&B : courriel de `dnb.com` (« Promotions » et « Spam » compris).
2. Recherche « KANUUREN SUARL », Sénégal, dans l'outil d'Apple ; sans résultat, relance par [support.dnb.com/?CUST=APPLEDEV](https://support.dnb.com/?CUST=APPLEDEV).
3. Répondre « A » ou « B » sur la réserve ; si A, envoyer le message de la section 13 à M. THIAM avant le 27 novembre.
4. Noter dans #11 la date et le résultat.

### Cases de l'issue #11 concernées

- [x] Conditions d'Apple pour une organisation relues et rapprochées de Kanuuren SUARL (25 novembre)
- [ ] Décision sur la réserve « compte Apple » notée dans #11
- [ ] Numéro trouvé ou relance envoyée à D&B
- [ ] Créneau réservé avec M. THIAM (30 novembre au 4 décembre, sinon 7 au 11 décembre)

— Équipe FIDJU (agent product-owner)

## 16. Point du 28 novembre 2026 : créneau du 30 novembre perdu, 30 jours du D-U-N-S demain

État à 07 h 40 (heure de Dakar) : la réserve « compte Apple » est décidée (option A, 26 novembre, ADR 0070). Rien n'est noté dans #11 depuis : ni envoi du message à M. THIAM, ni numéro, ni relance de D&B. La demande de D-U-N-S du 30 octobre a 29 jours ; le délai de 30 jours annoncé par Google (section 10) tombe le dimanche 29 novembre.

### Faits relevés

- Boîte de courriel reliée à l'équipe, recherche du 28 novembre (`dnb`, « D-U-N-S », « Dun & Bradstreet », Kanuuren, « Apple Developer », 30 derniers jours) : aucun message. Si la boîte déclarée à D&B est une autre, le geste 1 ci-dessous reste à faire.
- Le message de la section 13 devait partir au plus tard le 27 novembre pour le créneau du 30 novembre au 4 décembre. Sans trace d'envoi, le créneau retenu devient le repli de la section 15 : **lundi 7 au vendredi 11 décembre**.
- Page officielle relue le 28 novembre : [developer.apple.com/support/d-u-n-s](https://developer.apple.com/support/d-u-n-s/) ; elle renvoie à D&B pour toute demande sans réponse. Aucun nouveau délai officiel publié.

### Conséquence

- **Android (jalon G2)** : inchangé. Démonstration par APK direct (ADR 0070) ; la diffusion des APK de recette est préparée dans #441 et #433. La piste interne Google Play attend la Play Console, donc le D-U-N-S et la séance.
- **iOS** : avec une séance du 7 au 11 décembre et les délais de validation relevés en section 14 (3 semaines à plus de 2 mois), TestFlight avant le 22 décembre n'est plus réaliste. La réserve « compte Apple » de l'ADR 0070 couvre ce cas : iOS en CI et sur simulateur.
- Chaque semaine sans numéro repousse la séance d'autant.

### Message à M. THIAM, prêt à envoyer (tutoiement)

> Bonjour Christian,
>
> Le numéro D-U-N-S de Kanuuren SUARL n'est toujours pas arrivé. Je relance Dun & Bradstreet lundi.
>
> Pour ouvrir les comptes Google Play et Apple au nom de Kanuuren, il nous faut une heure ensemble : c'est toi qui fais les gestes, les plateformes l'exigent du gérant. Peux-tu bloquer une heure entre le lundi 7 et le vendredi 11 décembre ? Je te confirme le jour dès que le numéro est reconnu par Apple.
>
> Ce qu'il faudra ce jour-là : ta pièce d'identité, ton téléphone, un compte Apple à tes nom et prénom exacts, les copies des statuts et du RCCM, et le nouveau mandat que nous signerons tous les deux.
>
> Moustapha

### Relance à D&B, prête pour le lundi 30 novembre (seulement si aucun numéro n'est arrivé)

Par le formulaire [support.dnb.com/?CUST=APPLEDEV](https://support.dnb.com/?CUST=APPLEDEV), ou en réponse au fil de D&B du 2 novembre (questionnaire) si la boîte déclarée le contient :

> Subject: D-U-N-S request for KANUUREN SUARL (Senegal), submitted on 30 October 2026 via Apple — 30 days without a number
>
> Hello,
>
> On 30 October 2026 we requested a D-U-N-S Number for KANUUREN SUARL through Apple's D-U-N-S lookup tool. On 2 November we returned your questionnaire with the trade register extract and the full address. Thirty days later, we have not received the number and Apple's lookup tool does not find the company.
>
> Legal name: KANUUREN SUARL
> Address: Quartier Santhiaba, Lot No 51, Ziguinchor, Ziguinchor Region, Senegal
> Company phone: +221 77 205 61 35
> Registration: RCCM SN.ZGR.2026.B.2253 (16 September 2026), NINEA 013380093
>
> Could you give us the status of the request, its reference number, and tell us whether anything is missing on our side?
>
> Kind regards,
> Moustapha Mbodj, Africa Blue Interaction, on behalf of KANUUREN SUARL

L'adresse reprend celle validée le 2 novembre et envoyée à D&B (« Lot No 51 »). Aucune pièce n'est jointe d'office ; le RCCM n'est envoyé que si D&B le redemande, et jamais versé au dépôt.

### Gestes du titulaire (15 minutes)

1. Aujourd'hui : envoyer le message à M. THIAM ci-dessus (créneau du 7 au 11 décembre).
2. Lundi 30 novembre : boîte ABI déclarée à D&B (« Promotions » et « Spam » compris), puis recherche « KANUUREN SUARL », Sénégal, dans l'[outil d'Apple](https://developer.apple.com/enroll/duns-lookup/).
3. Sans résultat : envoyer la relance ci-dessus et noter dans #11 la référence de dossier donnée par D&B.
4. Noter dans #11 la date de chaque geste.

### Cases de l'issue #11 concernées

- [x] Décision sur la réserve « compte Apple » notée dans #11 (26 novembre)
- [x] Message de créneau du 7 au 11 décembre et relance de D&B à 30 jours prêts (28 novembre)
- [ ] Créneau réservé avec M. THIAM (7 au 11 décembre)
- [ ] Numéro trouvé ou relance envoyée à D&B

— Équipe FIDJU (agent product-owner)

## 17. Point du 30 novembre 2026 : D-U-N-S reçu

Le product owner titulaire a reçu le 30 novembre au matin le courriel de clôture de l'équipe D&B iResearch.

### Faits relevés

| Élément | Valeur |
| --- | --- |
| Dossier D&B | 11216207 (identifiant de suivi 11157422), clos le 29 novembre 2026 à 09 h 54 UTC |
| Résultat | « D-U-N-S Number created », vérifié auprès du registre national (« Verified through national registry ») |
| Numéro D-U-N-S | **387993996** |
| Profil D&B | « KANUUREN SUARL », « Quartier Santhiaba, Lot No 51, Ziguinchor » |
| Consultation du numéro | « Kindly check after 2-4 business days » : du **mercredi 2 au vendredi 4 décembre** |
| Transmission à Apple | jusqu'à 2 jours ouvrés de plus (section 7) |

Le numéro n'est pas secret (section 2) ; il est aussi noté dans #11. Le délai réel, 30 jours, correspond à celui annoncé par Google (section 10).

### Conséquences

- La relance de D&B prévue le 30 novembre (section 16) est **sans objet** : elle ne part pas.
- Le nom et l'adresse du profil correspondent à ceux envoyés le 2 novembre. Pour la Play Console comme pour l'inscription Apple, recopier le profil D&B mot pour mot, « Lot No 51 » compris (section 10).
- La séance avec M. THIAM reste fixée **du 7 au 11 décembre** (section 16). Elle se confirme dès que l'outil d'Apple trouve le numéro.
- iOS : la réserve « compte Apple » de l'ADR 0070 reste en vigueur pour le jalon du 22 décembre, faute de délai de validation garanti par Apple (section 14). Android : la Play Console devient possible dès la séance.

### Message à M. THIAM, prêt à envoyer (tutoiement)

> Bonjour Christian,
>
> Bonne nouvelle : Kanuuren SUARL a reçu son numéro D-U-N-S. Il nous faut maintenant une heure ensemble pour ouvrir les comptes Google Play et Apple au nom de Kanuuren. C'est toi qui fais les gestes, les plateformes l'exigent du gérant.
>
> Peux-tu bloquer une heure entre le lundi 7 et le vendredi 11 décembre ?
>
> Ce qu'il faudra ce jour-là : ta pièce d'identité, ton téléphone, un compte Apple à tes nom et prénom exacts, les copies des statuts et du RCCM, et le nouveau mandat que nous signerons tous les deux.
>
> Moustapha

### Gestes du titulaire

1. Dès maintenant : envoyer le message ci-dessus à M. THIAM.
2. À partir du mercredi 2 décembre : rechercher « KANUUREN SUARL », Sénégal, dans l'[outil d'Apple](https://developer.apple.com/enroll/duns-lookup/). Vérifier le nom, l'adresse et une forme juridique de société, et non « sole proprietorship » (section 7). Sans résultat le 4 décembre, attendre 2 jours ouvrés de plus avant toute démarche auprès de D&B.
3. Noter dans #11 la date de chaque geste.

### Cases de l'issue #11 concernées

- [x] Numéro D-U-N-S reçu (387993996, dossier D&B clos le 29 novembre)
- [ ] Nom, adresse et forme juridique vérifiés dans l'outil d'Apple (à partir du 2 décembre)
- [ ] Créneau réservé avec M. THIAM (7 au 11 décembre)

— Équipe FIDJU (agent product-owner)
