# 0053 — Gestion des tablettes : l'ADR 0048 prévaut sur l'ADR 0045

- Statut : acceptée
- Date : 12 novembre 2026
- Décideur : Moustapha, product owner titulaire. Réponse écrite du 12 novembre 2026, donnée en direct dans la session de l'agent `product-owner`, à la question ci-dessous : « ADR 0048 (plus prudente) ».
- Remplace en partie : ADR 0045 (voir « Ce qui est remplacé »). Le texte de l'ADR 0045 n'est pas modifié.
- Complète : ADR 0048 (point 5), ADR 0003, 0019, 0040, 0041
- Numérotation : le numéro 0052 est réservé à l'ADR « Planning de référence du lot 1 et arbitrages du 8 novembre » (branche `lot1/planning-reference`) ; la présente ADR prend 0053.

## Contexte

Le 7 novembre 2026, le product owner titulaire a répondu deux fois, différemment, aux cinq questions de l'avis de conformité sur la PR #223 :

- le matin, par « Ok pour le 6 points » : réponses consignées au point 5 de l'ADR 0048 ;
- le soir, par les réponses au choix parmi les options proposées, reprises dans l'ADR 0045, fusionnée par la PR #223 après l'ADR 0048.

| Question de l'avis de conformité | ADR 0048, point 5 (matin) | ADR 0045 (soir) |
| --- | --- | --- |
| Mode « appareil perdu » | exclu du pilote | gardé, avec conditions |
| Compte Google de réactivation | au nom de Kanuuren SUARL | détenu par ABI pendant le pilote |
| Transfert des comptes MDM à Kanuuren SUARL | à la commande en série | à la fin du pilote |
| Édition Professional de la MDM | décidée à la commande en série | non retenue pour l'instant |
| Service de localisation de Google | coupé si l'essai montre qu'il ne dégrade pas le premier point | identique |

**Question posée au product owner titulaire** (point quotidien du 8 novembre, décision 2, reprise le 10 novembre ; issue #240) : « Contradiction entre l'ADR 0048 (point 5) et l'ADR 0045 sur la MDM. A : l'ADR 0045 fait foi. B : l'ADR 0048 fait foi. Recommandation de l'agent : A, consignée par une nouvelle ADR. »

**Réponse du 12 novembre 2026 :** « ADR 0048 (plus prudente) ». La recommandation de l'agent n'est pas suivie.

## Décision

L'ADR 0048 (point 5) fait foi sur les quatre points où elle diffère de l'ADR 0045. Le cinquième point (localisation de Google) est identique dans les deux.

1. **Mode « appareil perdu » : exclu du pilote.** Il n'est ni activé ni utilisé, ni sur une tablette volée, ni pendant l'essai. Une tablette volée ou perdue reste traitée par les moyens déjà décidés : révocation de la tablette (ADR 0040, point 9 ; ADR 0041, point 1), verrouillage et effacement à distance, protection après réinitialisation.
2. **Compte Google de réactivation (protection après réinitialisation) : au nom de Kanuuren SUARL**, créé par M. THIAM ou par la personne qu'il désigne, avec les exigences minimales des comptes de l'ADR 0045 inchangées (second facteur sans SMS, codes de secours gardés par le product owner titulaire hors du dépôt, récupération par une adresse professionnelle de Kanuuren SUARL dès la création, aucun partage, journal d'audit à J+30, procédure au départ du technicien).

   **Garde du compte de réactivation jusqu'à la commande en série** (réponse écrite du product owner titulaire du 12 novembre 2026, au choix parmi deux options : « Toi (ABI) pour le compte de Kanuuren ») : le compte est créé par M. THIAM ou la personne qu'il désigne, en présence du product owner titulaire, qui change aussitôt le mot de passe, inscrit son application d'authentification comme second facteur et génère les codes de secours ; le créateur ne connaît plus le mot de passe. Le product owner titulaire garde le mot de passe, le second facteur et les codes de secours pour le compte de Kanuuren SUARL ; l'écrit côté Kanuuren SUARL (clause M12 ou mandat) couvre cette garde. À la commande en série, la garde passe à une personne nommée de Kanuuren SUARL, avec nouveau mot de passe, nouveau second facteur et codes régénérés, comme pour les deux autres comptes. La création par M. THIAM ou la personne qu'il désigne n'est pas une décision du titulaire : c'est la conséquence de l'ADR 0048 (seul Kanuuren SUARL peut accepter les conditions de Google en son nom).
3. **Transfert des comptes MDM à Kanuuren SUARL : à la commande en série** des tablettes, et non à la fin du pilote.
4. **Édition Professional : décidée à la commande en série**, à partir du résultat de l'essai et du contrôle à J+30. Le budget de repli de l'ADR 0045 (de l'ordre de 120 à 240 USD par an, sans réenrôlement) reste la référence chiffrée, sans être accordé.
5. **Service « Précision de la localisation Google » : coupé si l'essai montre que le premier point GPS ne s'en dégrade pas** ; sinon, inscrit au registre et dans la note d'information des chauffeurs (identique dans les ADR 0045 et 0048).

## Ce qui est remplacé et ce qui est gardé de l'ADR 0045

**Remplacé :**

- point 2 de la décision, pour le compte de réactivation (décision 2 ci-dessus) et pour la date du transfert des trois comptes (décision 3) ; la clause d'écrit côté Kanuuren SUARL (tenue des comptes par ABI, restitution à la première demande, accès de Kanuuren à la console sans partage d'identifiants) est gardée pour la période allant de l'essai à la commande en série, avec « commande en série » à la place de « fin du pilote » comme événement déclencheur ;
- dans ce même point, la phrase « L'édition Professional (plusieurs administrateurs) n'est pas retenue pour l'instant » (décision 4) ;
- section « Données personnelles », puce sur le mode « appareil perdu » (décision 1) ;
- section « Conséquences », question ouverte sur « l'ajout éventuel d'un second compte de réactivation détenu par le gérant de Kanuuren » : sans objet, le compte de réactivation étant déjà au nom de Kanuuren SUARL ; la modalité de transfert des deux autres comptes reste à établir pendant l'essai ;
- geste humain « création du compte Google de réactivation » : fait par M. THIAM ou la personne qu'il désigne, sous le nom de Kanuuren SUARL.

**Gardé tel quel :**

- MDM ManageEngine Mobile Device Manager Plus, édition Free, cloud, centre de données européen, appareil entièrement géré, kiosque à une seule app, sous réserve de l'essai (point 1) ;
- tablette d'essai : une seule Samsung Galaxy Tab Active5 SM-X306B, avant toute commande en série ; commande en série seulement après un essai réussi, notamment l'appel vocal lancé par l'app avec la SIM (point 3) ;
- exigences minimales des trois comptes (point 2, deuxième alinéa) ;
- géolocalisation propre à la MDM désactivée au niveau du compte (mesure M10 du dossier CDP) ;
- Zoho et Google, sous-traitants ultérieurs d'ABI pour le compte de Kanuuren SUARL ; qualification des transferts par le juriste ;
- aucune tablette mise en service auprès des chauffeurs avant les mises à jour de l'agent `conformite` (registre des traitements, dossier CDP M10 et M12, lignes X13, X16 et X21 de la politique, note d'information des chauffeurs). L'essai, sans chauffeur ni passager, peut se faire avant ;
- tâches des agents `devops` et `mobile`, cartes SIM, issues #13 et #14.

## À confirmer

L'ADR 0048 ne dit rien du titulaire du compte ManageEngine et de l'entreprise Android Enterprise avant la commande en série. Par défaut, l'ADR 0045 s'applique : **ABI pendant l'essai**, avec le compte nominatif du technicien. Deux points sont à confirmer par le product owner titulaire :

1. que ces deux comptes restent bien à ABI jusqu'à la commande en série, puis passent à Kanuuren SUARL ;
2. que le transfert se fait **avant** l'enrôlement des tablettes de série, de sorte que seule la tablette d'essai risque d'être réenrôlée (l'essai ne porte aucune donnée de chauffeur). La procédure de transfert sans réenrôlement reste à vérifier avec le support de ManageEngine pendant l'essai (fiche d'essai, section 7, point 1).

## Conséquences

- **Agent `devops`** : fiche d'essai `docs/backlog/actions/essai-tablette-mdm.md` mise à jour (H3, C9, test 12b sans objet, transfert, critères de la commande en série) ; comparatif du 6 novembre complété d'une ligne de décision.
- **Agent `conformite`** (issue #240) : le mode « appareil perdu » n'étant pas utilisé, il n'est plus décrit comme un traitement du registre et du dossier CDP (M10) ; la note d'information des chauffeurs dit que la tablette n'est pas localisable par la MDM. Le titulaire du compte pendant l'essai et à la commande en série est à reporter dans la clause M12.
- **Gestes humains** : création du compte de réactivation au nom de Kanuuren SUARL ; création des comptes ManageEngine et Android Enterprise au nom d'ABI pour l'essai ; décision sur l'édition Professional et transfert des comptes à la commande en série.
- Aucune autre décision n'est modifiée.
