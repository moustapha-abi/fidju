# FIDJU — Script d'appel de l'opérateur : information du client d'une course saisie

Équipe FIDJU, conformité et sécurité · brouillon du 28 novembre 2026 · mesure R11 du registre des traitements (fiches T2 et T6) · stories L1-RID-02 et L1-NOT-01, issue #443, PR #444

## Historique des versions

| Date | Changement |
| --- | --- |
| 28 novembre 2026 | Premier brouillon, demandé par le product owner titulaire le 28 novembre 2026. |
| 28 novembre 2026 | Corrections après l'avis de conformité : étape S6 avant le premier SMS réel, prénom ou nom, envoi des SMS non garanti, prestataire d'envoi et hébergement, recours à la CDP, réattribution tranchée, question 11 (course annulée). |

## À l'attention de l'équipe (ne fait pas partie du texte lu au client)

- **Statut** : brouillon. À valider par le product owner titulaire, puis à remettre aux opérateurs de Kanuuren SUARL **avant le premier SMS réel à un client** d'une course saisie par l'opérateur. Il ne vaut pas avis juridique. L'envoi d'un SMS réel attend aussi l'écrit de Kanuuren SUARL (ADR 0061, décision 2 ; ADR 0062, décision 1). Il attend aussi l'étape S6 : registre et politique corrigés (ADR 0062, décision 1), dont la correction des mentions du reçu (question 8).
- **Pourquoi** : le client qui commande par téléphone n'a pas l'application et ne lit pas la politique de confidentialité avant de donner son numéro. L'opérateur l'informe de vive voix (registre, T2 et T6, « Information des personnes » ; section 6).
- **Sources** :
  - données saisies : schéma `OperatorRideCreate` du contrat (`customerPhone` obligatoire, `customerName` facultatif, `pickup`, `dropoff`) et formulaire « Nouvelle course » du back-office, qui envoie le numéro, le nom s'il est donné, le départ et la destination, avec leur repère éventuel. Le formulaire n'envoie ni la langue, ni le mode de paiement, ni l'indication pour le chauffeur (`note`) ;
  - nom vu par le chauffeur, numéro donné au chauffeur aux étapes Acceptée et Sur place seulement (`RideViews.PassengerSummary.of`, ADR 0019) ;
  - SMS aux étapes Acceptée et Sur place, expéditeur « Fidju » (L1-RID-02, L1-NOT-01, ADR 0062, décision 1) ; aucun reçu par SMS (ADR 0064) ;
  - 12 mois, puis effacement du nom, du numéro, du départ et de la destination (ADR 0061, décision 8 ; L1-RID-05, point de départ : création de la course) ;
  - politique publiée sur `https://fidju.sn/confidentialite` ; droits auprès de `contact@fidju.sn` ou par courrier à Kanuuren SUARL (politique, sections 9 et 13) ;
  - français seul (ADR 0057).
- **Ce que le script ne dit pas** : aucun prix, délai, zone ni durée qui ne soit pas décidé. Le tarif est celui que le back-office affiche (L1-RID-02) : l'opérateur le lit à l'écran.
- **Ce que l'équipe ne fait pas** : elle ne forme pas les opérateurs, ne valide pas le texte et n'en fait pas une condition contractuelle. Le product owner titulaire, puis un juriste, valident.

---

# Commande par téléphone : ce que l'opérateur dit au client

**Texte remis aux opérateurs de Kanuuren SUARL, exploitant de FIDJU**

Lisez le texte entre guillemets tel qu'il est écrit, à chaque appel, avant de créer la course. Parlez lentement. Les passages entre crochets ne se lisent pas : ce sont des indications pour vous.

## 1. Prendre la commande

> « FIDJU, bonjour. Je vais noter votre course. »
>
> « Quel est votre numéro de téléphone ? »
>
> « D'où partez-vous ? »
>
> « Où allez-vous ? »
>
> « Vous pouvez me donner votre prénom, si vous voulez. Ce n'est pas obligatoire. Le chauffeur le verra. »
>
> [Notez-le dans le champ « Nom du client ».]
>
> [Annoncez le tarif affiché à l'écran, sans l'arrondir ni le changer.]

## 2. Informer le client, avant de créer la course

> « Je note votre numéro, votre départ et votre destination. Et votre prénom ou votre nom, si vous me l'avez donné. »
>
> « C'est pour organiser votre course et pour vous prévenir. »
>
> « Vous recevrez normalement des SMS à ce numéro. Ils arrivent sous le nom Fidju. »
>
> « Un SMS quand un chauffeur est trouvé. »
>
> « Et un SMS quand le chauffeur est arrivé. »
>
> « Le chauffeur peut vous appeler pour vous trouver. »
>
> « L'équipe FIDJU voit aussi ces informations, pour suivre la course et le paiement. »
>
> « Votre numéro est transmis à notre prestataire d'envoi de SMS. Vos informations sont hébergées en Europe. »
>
> « Elles sont gardées 12 mois. Ensuite, votre prénom ou votre nom, votre numéro, votre départ et votre destination sont effacés. »
>
> « FIDJU est un service de la société Kanuuren SUARL. Tout est expliqué sur le site fidju.sn, à la page confidentialité. »
>
> « Pour voir, corriger ou effacer vos informations, écrivez à contact@fidju.sn. » [Dites : « contact, arobase, fidju, point, s, n ».]
>
> « Vous pouvez aussi vous adresser à la Commission de protection des données personnelles. Tout est expliqué sur fidju.sn. »
>
> « Avez-vous une question ? »
>
> [Répondez, puis créez la course.]

## 3. Variante courte pour un client habitué

Pas encore autorisée : lisez toujours le texte complet (question 3).

## 4. Consignes pour l'opérateur

**Ce que vous ne notez jamais**, ni dans le back-office, ni sur un cahier, ni sur votre téléphone :

- un code reçu par SMS, un mot de passe, un code secret Wave ou Orange Money, un numéro de carte bancaire. FIDJU ne demande jamais ces informations : ne les demandez pas, et si le client commence à les dire, arrêtez-le ;
- l'état de santé du client, sa religion, sa situation de famille, sa pièce d'identité ;
- le nom complet, si le client ne donne que son prénom. N'insistez jamais pour avoir un nom.

**Le repère de départ ou d'arrivée** : notez un lieu public ou visible, par exemple une boutique, un carrefour ou une école. Ne notez jamais un détail sur une personne (« chez la malade », « la maison du policier »).

**Ce que vous ne promettez pas** :

- pas de reçu par SMS : il n'existe pas aujourd'hui (ADR 0064). Ne l'annoncez pas, même si l'écran du back-office le mentionne (question 8) ;
- pas d'heure d'arrivée ni de délai que l'écran ne donne pas.

**Si le client refuse de recevoir des SMS** :

- ne lui dites pas qu'aucun SMS ne partira : la plateforme envoie les SMS à chaque course saisie avec un numéro ;
- expliquez que ces SMS servent seulement à suivre sa course : ce ne sont pas des publicités ;
- s'il maintient son refus : [règle à décider par le product owner titulaire, question 2]. En attendant, ne créez pas la course sans l'accord de votre responsable.

**Si le client veut exercer ses droits au téléphone** (voir, corriger, effacer ses informations) : donnez l'adresse `contact@fidju.sn` ou l'adresse postale de Kanuuren SUARL, quartier Santhiaba, lot n° 51, Ziguinchor. [Traitement d'une demande reçue par téléphone : question 4.]

**Si le client ne comprend pas le français** : [question 5].

**Si le client commande pour une autre personne** : [question 6].

---

## Questions ouvertes pour le product owner titulaire

1. **Réattribution (pour mémoire, tranché le 28 novembre 2026).** Aucune transition ne ramène une course acceptée vers la recherche : un chauffeur qui annule fait passer la course à « Annulée ». Le script n'annonce donc aucun nouveau SMS. Une phrase ne sera ajoutée que si une story crée un jour la réattribution, avec son SMS.
2. **Client qui refuse les SMS.** Aucune règle n'existe. Le numéro est obligatoire (`OperatorRideCreate`) et le cœur envoie les SMS à toute course saisie. Options possibles, sans recommandation à ce stade : (a) les SMS font partie du service, le client qui refuse ne peut pas commander par téléphone ; (b) la course est créée et les SMS partent quand même, l'opérateur l'ayant dit ; (c) une option « sans SMS » à la création de la course, qui change le contrat d'API et le cœur (architecte, backend). L'option (b) pose une question de loyauté envers le client, à soumettre au juriste.
3. **Variante courte pour un client habitué.** Le registre ne la prévoit pas, et la plateforme ne garde pas trace de l'information déjà donnée à un numéro : l'opérateur ne peut pas vérifier qu'un client a déjà entendu le texte complet. Proposition, à valider ou à écarter, utilisable seulement si le client dit lui-même qu'il connaît le service : « Comme d'habitude : je note votre numéro, votre départ et votre destination. Vous recevez les SMS de Fidju. Tout est sur fidju.sn, page confidentialité. Vous voulez que je vous redise le détail ? »
4. **Droits exercés par téléphone.** La politique publiée prévoit l'écrit seul (`contact@fidju.sn`, courrier). Un client sans smartphone n'a souvent pas d'adresse électronique. Faut-il accepter une demande dite à l'opérateur, et qui la reçoit, la vérifie (sans collecter de pièce supplémentaire) et y répond ? La procédure interne du registre (section 6) reste à rédiger. Contact pour les données personnelles « à désigner » au registre (section 1) : la politique publiée donne `contact@fidju.sn`, le script la suit.
5. **Langue.** Les SMS et les interfaces sont en français seul (ADR 0057). L'ADR ne dit rien de la parole de l'opérateur. Peut-il dire le texte en wolof, en diola ou dans une autre langue ? Si oui, une traduction relue par un locuteur natif est à faire valider, pour que le sens reste le même.
6. **Course commandée pour une autre personne.** Le numéro saisi est-il celui de l'appelant ou celui du passager ? Si c'est celui du passager, il reçoit des SMS sans avoir été informé par l'opérateur. Règle à fixer, et phrase à ajouter au script.
7. **Preuve de paiement.** Le reçu est reporté (ADR 0064) ; pour l'app, une preuve de paiement se demande au support. Que répond l'opérateur au client par téléphone qui la demande ?
8. **Mentions du reçu à corriger, hors du périmètre de la conformité.** Elles contredisent l'ADR 0064 :
   - politique publiée (`site/confidentialite.html`, section 3.2 : « Vous recevez par SMS le suivi de la course et le reçu » ; tableau des prestataires : « des reçus ») : à corriger dans une pull request séparée `validation-humaine`, avant le premier SMS réel à un client (étape S6) ;
   - texte d'introduction du formulaire « Nouvelle course » du back-office (`backoffice/src/app/i18n/fr.json`, « son numéro sert à lui envoyer par SMS les étapes de la course et son reçu ») : issue à ouvrir pour l'agent `backoffice`.
9. **Formulation de l'anonymisation.** La politique publiée dit que le départ et l'arrivée sont « supprimés ou arrondis au quartier » ; L1-RID-05 et le cœur les effacent. Le script dit « effacés », ce que fait le cœur. À aligner dans la politique au prochain passage.
10. **Journal des SMS.** La politique publiée annonce 3 mois, numéro masqué ; le registre écrit encore « à décider » (T6, section 8). Le script n'en parle pas. Confirmer la durée, pour aligner le registre et, si vous le souhaitez, l'ajouter au script.
11. **Course annulée.** Aucun SMS ne part au statut `ANNULEE`. Le client prévenu qu'un chauffeur arrive n'apprend donc pas l'annulation. L'opérateur doit-il le rappeler ? Si oui, qui le fait et que dit-il ? Règle à fixer, puis phrase à ajouter aux consignes.
