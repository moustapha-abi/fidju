# 0061 — Arbitrages du 13 novembre : 8 tricycles, expéditeur des SMS, connexion, épingle, positions, fin de service, courses non payées, numéro du client

- Statut : acceptée
- Date : 13 novembre 2026
- Décideur : Moustapha, product owner titulaire. Message écrit du 13 novembre 2026, 21 h 52 (heure de Dakar), dans la conversation de travail avec l'agent `product-owner`, en réponse à huit questions numérotées : « 1-8, 2 FIDJU, 3-au moment de commander, 4-refus, 5-OUI, 6-OUI, 7-garder les points depart et arrivée, 8-corrige la politique ». Messages complémentaires du même soir :
  - 21 h 52, question 1, confirmée à 21 h 55 : « 1- pilote test sera evc 8 tricycles » ;
  - 21 h 53, sur le fournisseur SMS : « pour lafricamobile, c'est pas un sous compte un sender id au nom de fidju puis ABI fera le suivi, » ;
  - le même soir, réponse au choix sur le texte des SMS : « Expéditeur FIDJU, sans préfixe (Recommandé) ».
  - 22 h 00, sur la durée de séjour d'une course impayée dans la liste des courses non payées : « une course impayée est gardée 90 jours ».
  Les neuf questions et la lecture retenue de chaque réponse sont dans « Décision » ci-dessous.
- Remplace en partie (le texte des ADR citées n'est pas modifié) : ADR 0002, décision « Le pilote couvre Ziguinchor ville avec 3 tricycles » (désormais 8). Tranche les questions laissées ouvertes par l'ADR 0052 (section « Ce qui reste ouvert ») : le nombre de tricycles (D9, rappelé par l'ADR 0056), le « Préfixe « FIDJU : » » (numéroté D10 dans le planning, non numéroté dans l'ADR 0052) et l'entrée « Contractant du sous-compte » (décision 2). Corrige, sans modifier l'ADR 0052, son point 10 : il n'y a pas de sous-compte Kanuuren chez LAfricaMobile ni d'expéditeur « Kanuuren » (décision 2).
- Complète : ADR 0009 (paiement après la course), ADR 0011 (précise sa troisième puce, lue comme visant le hors service, sans la modifier : décision 5), ADR 0035 (courses hélées), ADR 0052 (fournisseur SMS, expéditeur), ADR 0057 (français seul).
- Numérotation : 0061 était libre sur `main` et sur les branches distantes le 13 novembre 2026.
- Issues : #107 (fin de service), #123 (positions), #29 et #268 (courses non payées), #287 (commande), #90 (connexion).

## Contexte

Huit questions étaient ouvertes dans le backlog, le planning et les missions de Codex. Quatre bloquaient des missions (7, 8, 11 et 12 de `docs/codex/missions.md`), une bloquait le chiffrage du matériel et la commande en série (nombre de tricycles), deux touchaient la conformité (liste des courses non payées, numéro du client). Le titulaire a répondu aux huit le 13 novembre 2026.

## Décision

1. **Le pilote compte 8 tricycles** (question 1, D9 de l'ADR 0052). Réponse : « 8 », confirmée à 21 h 55 : « pilote test sera evc 8 tricycles ». La réponse du 13 novembre l'emporte sur l'ADR 0002, qui disait 3 ; le message du 5 novembre qui évoquait 8 tricycles en était la source. Le périmètre reste Ziguinchor ville, chauffeurs salariés (ADR 0001). Chiffres de matériel : voir « Conséquences ».
2. **Les SMS partent avec l'expéditeur « FIDJU », sans préfixe dans le texte** (question 2, D10). Réponse : « Expéditeur FIDJU, sans préfixe (Recommandé) ». Le préfixe « FIDJU : » proposé par l'agent `product-owner` n'est pas retenu : le passager voit « FIDJU » comme expéditeur. Le texte est en français seul (ADR 0057). Aucun SMS de test réel n'est envoyé avant la validation du nom « FIDJU » par l'opérateur. Le nom d'expéditeur reste un paramètre. L'envoi réel attend la validation. Tant que le nom n'est pas validé, la connexion par SMS réel n'est pas démontrable en recette ; il n'y a ni code fixe ni numéro de test en recette (D5, ADR 0052) ; le faux fournisseur n'existe que dans le profil `dev` (voir « Ce qui reste ouvert »).
   **Le fournisseur n'est pas un sous-compte Kanuuren.** Message du 13 novembre 2026, 21 h 53 : il n'y a pas de sous-compte ; il y a un nom d'expéditeur (sender ID) « FIDJU » sur le compte LAfricaMobile d'ABI, dont ABI assure le suivi (demande, validation, crédit). Cela corrige l'ADR 0052, point 10, et l'issue #18 (« sous-compte Kanuuren déjà créé », expéditeur « Kanuuren »). Les identifiants d'API du compte d'ABI sont saisis dans les secrets de recette par le product owner titulaire ou par ABI, jamais par un agent. **ABI est le contractant** : elle contracte avec LAfricaMobile, détient les identifiants et paie le crédit. Cela tranche l'entrée « Contractant du sous-compte » de l'ADR 0052 (voir aussi ADR 0017 et 0036 : comptes au nom de l'exploitant, ici l'exception décidée par le titulaire). LAfricaMobile devient sous-traitant ultérieur d'ABI pour le compte de Kanuuren SUARL ; la facturation du service par ABI à Kanuuren SUARL est à qualifier hors dépôt. Un écrit de Kanuuren SUARL (clause M12 du contrat de sous-traitance ABI–Kanuuren, ou mandat) est nécessaire avant tout SMS vers un numéro réel, comme pour la MDM (ADR 0045, 0053) ; il couvre l'autorisation de LAfricaMobile comme sous-traitant ultérieur, la tenue du nom « FIDJU » par ABI, et sa restitution ou son transfert à Kanuuren SUARL à la fin du contrat. Si le compte d'ABI sert à d'autres produits (Samardv, Medicis), FIDJU a une clé d'API propre et l'accès au journal des envois est limité au besoin.
3. **La connexion du passager est demandée au moment de commander, après avoir vu le prix** (question 3). Réponse : « au moment de commander ». Le passager ouvre l'app, choisit sa destination et voit le prix sans compte ; la connexion par numéro et code SMS s'ouvre quand il touche « Commander ». Sa destination, son départ et son choix de paiement sont gardés pendant la connexion, et la commande part ensuite sans qu'il ressaisisse rien. Le parcours reste de trois écrans au plus ; l'écran de connexion (numéro, code) s'intercale et ne compte pas comme un quatrième écran du parcours de commande (lecture de l'agent `product-owner`, à corriger par le titulaire si elle est fausse).
4. **Une destination posée sur la carte hors de la zone de service est refusée** (question 4). Réponse : « refus ». Le refus a lieu avant l'envoi, avec un message en clair et la possibilité de déplacer l'épingle ou de choisir un repère. Aucune course n'est créée avec un tarif hors zone.
5. **Un service ouvert envoie ses positions même en dehors des heures d'ouverture** (question 5). Réponse : « OUI ». Le service ouvert prime sur les heures d'ouverture. Les heures d'ouverture ne limitent que l'envoi hors service. Le sens de « OUI » est celui de la question : positions envoyées hors des heures d'ouverture tant que le service du chauffeur est ouvert. **Conséquence reconnue :** la seule borne de la géolocalisation d'un salarié devient la fermeture de son service ; un service oublié enverrait ses positions toute la nuit, à la cadence de service, en direct et rattachées au chauffeur. C'est le constat de l'issue #24 (B7, bloquant avant mise en production), qui citait « le service ouvert prime ». **La fermeture automatique ou forcée d'un service oublié (#24) est une condition avant toute donnée réelle.**
6. **La fin de service est refusée tant qu'un paiement Wave est en attente** (question 6, question ouverte de #107). Réponse : « OUI ». Un paiement Wave est **en attente** quand il est lancé et ni confirmé, ni refusé, ni abandonné, et que le délai d'attente n'est pas écoulé. Pendant cette attente :
   - la fermeture du service est refusée ;
   - le chauffeur peut encaisser en espèces à tout moment, sans attendre la fin du délai (contrat d'API, section paiement, point 4) ; la course est alors `PAYEE` en espèces et la fermeture est permise.
   Une fois le paiement refusé, abandonné par le passager ou le délai écoulé, il n'est plus en attente : la course reste `TERMINEE`, entre dans « Courses non payées » (L1-PAY-02) et la fermeture du service est permise. Aucun encaissement n'est jamais déclaré à la place du chauffeur : la remise de caisse (ADR 0012) ne compte que les espèces réellement encaissées. Ce refus s'ajoute au refus pendant une course en cours.
7. **La liste des courses non payées garde les points de départ et d'arrivée** (question 7, question Q3 de #268, issue #29). Réponse : « garder les points depart et arrivée ». C'est l'option A, l'état actuel de `listUnpaidRides` : l'option B, recommandée par la conformité (retirer les positions précises, garder le numéro), n'est pas retenue. #29 est fermée sur ce point. Contenu exact de la liste : date, véhicule, chauffeur, nom et numéro du client d'une course opérateur, départ et arrivée précis, montant dû, mode choisi, état du dernier paiement. Destinataires : opérateur, gestionnaire de flotte, support et administrateur ; l'accès du support est le seul journalisé. L'administrateur y figure par la réponse du titulaire du 12 novembre 2026 sur la PR #269 (« B : même vue que le back-office »), consignée ici ; elle lui donne une donnée que l'ADR 0048 (point 4) ne lui donne pas sur `getRide`. **Risque accepté par le titulaire :** exposition de trajets précis de clients à quatre rôles (OWASP API3). La durée de séjour dans la liste est fixée par la décision 9.
8. **La politique de confidentialité est corrigée, le comportement du cœur ne change pas** (question 8). Réponse : « corrige la politique ». Le numéro du client reste affiché au back-office après la course ; le texte public qui dit le contraire est corrigé. La durée de conservation du nom et du numéro est celle de la course, 12 mois, puis anonymisation (issue #322) : la politique ne doit annoncer que ce que le cœur fait. **Cette anonymisation à 12 mois n'existe pas aujourd'hui** (aucune purge des courses ; la contrainte `rides_operator_ck`, migration V11, l'empêche) : elle est à faire par l'architecte et `backend` avant toute donnée réelle. La correction est confiée à l'agent `conformite`, dans une pull request séparée qui cite la présente ADR.
9. **Une course impayée reste 90 jours dans la liste des courses non payées** (question posée le 13 novembre 2026 sur la durée de séjour dans `listUnpaidRides`, demandée par #29). Réponse écrite du 13 novembre 2026, 22 h 00 : « une course impayée est gardée 90 jours ». Lecture retenue : passé 90 jours après la fin de la course, une course toujours impayée sort de la liste et n'est plus relancée ; elle reste dans l'historique des courses jusqu'à l'anonymisation à 12 mois (issue #322). Cette durée est un paramètre d'administration, valeur 90 jours.

## Ce que cette ADR ne décide pas

- Le prix du matériel au Sénégal, le modèle retenu après l'essai, le choix entre Galaxy A07 et repli (ADR 0056).
- Les rôles de la liste des courses non payées (inchangés : opérateur, gestionnaire de flotte, support, administrateur) ; la durée de séjour est fixée par la décision 9.
- Le délai de validation du nom « FIDJU » par LAfricaMobile et l'opérateur : inconnu ; à relever par ABI.

## Ce qui reste ouvert

- **Recette de la connexion avant la validation du nom « FIDJU »** : elle n'est pas démontrable par SMS réel avant cette validation ; ni code fixe ni numéro de test en recette (D5) ; le faux fournisseur reste réservé au profil `dev`. Le planning (étape S5, critères 2 et 3 de G2) en tient compte : la date de S4 dépend de la validation du nom, dont le délai est inconnu.
- **Fermeture automatique ou forcée d'un service oublié** (#24) : story à écrire, avant le pilote et avant toute donnée réelle (décision 5).
- **Anonymisation à 12 mois** (#322) du nom, du numéro et des positions de départ et d'arrivée d'une course, et fin de la contrainte `rides_operator_ck` : architecte et `backend`, avant toute donnée réelle (décisions 8 et 9).
- **Numéro du client au back-office après la course** : la politique corrigée décrit le comportement actuel (rôles, durée de 12 mois) ; l'agent `conformite` écrit le texte et le soumet (PR #321, qui ne doit pas être fusionnée avant celle-ci).
- **Course dont la destination est hors zone** (décision 4) : si un passager veut aller hors zone, il appelle l'opérateur. La règle de l'opérateur (L1-RID-02) n'est pas tranchée ici.
- **Course hélée** (L1-RID-03) : le chauffeur ne passe pas par l'épingle de l'app passager ; la règle de la destination hors zone pour une course hélée n'est pas tranchée ici.
- **Valeur du délai d'attente du paiement Wave** (décision 6) : paramètre d'administration (L1-PAY-02), valeur à fixer par le titulaire.

## Conséquences

### Par agent

- **Agent `architecte`**
  - Contrat d'API : `closeShift` doit pouvoir refuser une fermeture avec un paiement Wave en attente (au sens de la décision 6 : lancé, non réglé, délai non écoulé). Le code d'erreur n'est pas contrôlé ici (le contrat n'a pas été lu en entier, il n'est pas modifié par cette ADR) : dire si `409` avec un code nouveau (par exemple `PAYMENT_PENDING`) est ajouté, et le comportement quand la fermeture est déjà en file sur la tablette (L1-DRV-01, dernier critère).
  - Contrat d'API : une destination hors zone doit être refusée par le cœur aussi, pas seulement par l'app (la création de course ne doit pas dépendre du contrôle de l'écran). Dire si l'erreur existe.
  - Contrat d'API : un lot de positions envoyé hors des heures d'ouverture par un service ouvert doit être accepté ; vérifier que `submitPositions` et `getTabletReportingConfig` ne rejettent ni ne suppriment un point sur le critère des heures d'ouverture.
  - Dossier de conception : les mentions « 3 tricycles » (sections 1, 5, 7, 8, 10, 11, dernier tableau) sont désormais fausses pour le pilote. L'agent `architecte` les met à jour ; le dimensionnement (« moins d'une position par seconde au total ») est à revérifier : huit tricycles en course à une position toutes les 5 s donnent 1,6 position par seconde au plus.
  - Dossier de conception, sections 1 (parcours 7), 5, 8 et tableau des décisions : « aucune position en dehors des heures d'ouverture » devient faux pour un service ouvert (décision 5) ; à mettre à jour avec les mentions « 3 tricycles ».
  - Anonymisation à 12 mois et fermeture du service oublié (voir « Ce qui reste ouvert »), avec `backend`.
  - ADR 0002 : le texte n'est pas modifié ; les conséquences qui dépendent de « 3 » (pas de Redis, dispatch opérateur fréquent) sont à relire. Avec 8 tricycles, la décision de ne pas utiliser Redis tient ; le dispatch opérateur sera moins fréquent sans disparaître.
- **Agent `backend`**
  - Décision 2 : nom d'expéditeur « FIDJU » en paramètre, gabarits de SMS en français seul sans préfixe ; adaptateur LAfricaMobile sur les identifiants du compte d'ABI ; aucun envoi réel tant que le nom n'est pas validé.
  - Décision 4 : la création d'une course refuse une destination hors de la zone de service, avec une erreur en clair.
  - Décision 5 : un service ouvert envoie ses positions quelles que soient les heures d'ouverture ; test automatique du cas.
  - Décision 6 : `closeShift` refuse la fermeture tant qu'une course du service a un paiement Wave en attente (lancé, ni confirmé, ni refusé, ni abandonné, délai non écoulé). Elle l'accepte après un encaissement en espèces, un paiement refusé ou abandonné, ou le délai écoulé ; la course reste alors `TERMINEE` et entre dans « Courses non payées ». Aucun encaissement fictif. Tests de chaque cas, dont la course dont le paiement vient d'être confirmé juste avant la fermeture.
  - Décision 9 : séjour de 90 jours dans `listUnpaidRides`, paramètre d'administration ; anonymisation à 12 mois (#322).
- **Agent `mobile`**
  - Décision 3 : l'app passager montre le prix sans connexion et ouvre la connexion au moment de « Commander ». Il faut une route de commande accessible sans session jusqu'au prix, un état de commande gardé pendant la connexion, et la reprise sans ressaisie. La garde de session provisoire de la mission 7 (toute route redirige vers la connexion) est remplacée.
  - Décision 4 : l'épingle hors zone est refusée avant l'envoi, avec message et retour à la carte.
  - Décision 6 : l'app chauffeur affiche le refus de fermeture quand un paiement Wave est en attente, propose « Encaisser en espèces », et ne déconnecte pas le chauffeur.
- **Agent `design`** : écran de refus de fin de service avec paiement Wave en attente (`c_fin_refusee` du prototype, variante) ; écran de refus de l'épingle hors zone ; passage du prix sans connexion puis connexion à la commande dans le prototype passager ; exemples de SMS sans préfixe.
- **Agent `conformite`**
  - Décision 8 : corriger la politique de confidentialité du site (`site/confidentialite.html`, ligne sur la commande par téléphone : « Votre numéro n'est plus affiché à l'opérateur une fois la course payée ou annulée ») et `docs/conformite/politique-confidentialite-site.md`, dans une pull request séparée qui cite l'ADR 0061, label `validation-humaine`. Le texte dit à qui le numéro est affiché après la course et pendant combien de temps ; il ne promet rien que le cœur ne fasse pas.
  - Décisions 7 et 8 : le registre des traitements (`docs/conformite/registre-traitements.md`) dit encore « masqué après `PAYEE` ou `ANNULEE` » pour l'opérateur et « vue minimale des courses non payées, sans numéro » pour le gestionnaire. Ces deux lignes contredisent les décisions 7 et 8 : à mettre à jour avec la ligne « 3 tricycles » du périmètre (ligne 16) et celle des SIM des tablettes.
  - Décisions 7 et 9 : registre et dossier CDP alignés sur le contenu exact de la liste, ses quatre rôles et le séjour de 90 jours ; la PR #321 s'aligne sur la décision 8 ci-dessus.
  - Décision 1 : registre, ligne 16 (8 tricycles) et ligne des cartes SIM (10 lignes au nom de Kanuuren SUARL) ; nombre de chauffeurs du dossier CDP ; note d'information remise contre accusé de réception à chaque chauffeur ; localisation propre à la MDM désactivée sur les 10 appareils (M10).
  - Décision 2 : écrit de Kanuuren SUARL sur la sous-traitance ultérieure et le nom « FIDJU » ; pays de traitement, durée de conservation et absence de réutilisation des messages à obtenir de LAfricaMobile ; registre (§3, §4, T1, T2, T5, T6), dossier CDP (M9, transferts, sous-traitants) et tableau des prestataires de la politique : LAfricaMobile, sous-traitant ultérieur d'ABI pour le compte de Kanuuren SUARL (et non d'un sous-compte de Kanuuren SUARL), avant tout SMS vers un numéro de passager réel (S6 du planning).
  - Décision 5 : note d'information des chauffeurs (`docs/conformite/information-chauffeurs.md`, §4), description du dossier CDP (§4) et registre T3 (« service resté ouvert après les heures d'ouverture ») : la règle est que le service ouvert prime, et la fermeture du service oublié (#24) est annoncée.
- **Agent `devops`** : MDM Free (ManageEngine) jusqu'à 25 appareils : 8 tricycles plus 2 rechanges font 10 appareils, la gratuité suffit (ADR 0045, l'ADR 0053 prévaut ; comparatif du 6 novembre). La commande en série des 10 appareils déclenche le transfert des comptes MDM à Kanuuren SUARL et la décision sur l'édition Professional (ADR 0053) ; capacité du serveur de recette et de production revue avec l'architecte pour 8 tablettes.
- **Agent `qa`** : critère 5 de G2 démontré avec huit tablettes ou huit appareils simulés ; scénarios pour les décisions 3, 4, 5 et 6.

### Matériel, SIM et supports pour 8 tricycles (D9)

Le chiffrage du 6 novembre (tablettes) et celui du 12 novembre (téléphones) contiennent chacun les deux hypothèses. Extraits, en FCFA, sans nouvelle recherche de prix.

| Poste | 3 tricycles | 8 tricycles | Source |
| --- | --- | --- | --- |
| Appareils : Galaxy A07, à 75 000 F (estimation) | 1 rechange : 300 000 | 2 rechanges (10 appareils) : 750 000 | chiffrage du 12 novembre, 4.2 |
| Appareils : Blackview BV4800 SE (repli), à 59 000 F hors port | 236 000 | 590 000 | chiffrage du 12 novembre, 4.2 |
| Abonnements : Orange Illimix 2 500 F | 4 lignes : 10 000 par mois (3 actives : 7 500) | 10 lignes : 25 000 par mois (8 actives : 20 000) | chiffrage du 6 novembre, sections 4 |
| Support verrouillable, boîtier étanche, alimentation 12 V | à chiffrer | à chiffrer, par tricycle | chiffrage du 12 novembre, 4.2 |
| Gestion du parc (MDM) | 0 | 0 jusqu'à 25 appareils | comparatif du 6 novembre |
| Rappel : Tab Active5, à 340 000 F l'unité, en import | 1 360 000 | 3 400 000 | chiffrage du 12 novembre, 4.2 |

Le support, le boîtier et l'alimentation sont à rechiffrer pour un téléphone : le chiffrage du 6 novembre (environ 195 000 F par tricycle) visait une tablette de 8 pouces et ne s'applique pas. Avec 8 tricycles, tout écart de prix par appareil est multiplié par 10 au lieu de 4 : le prix du Galaxy A07 au Sénégal et celui des supports sont les deux chiffres à relever avant la commande en série. Le nombre de cartes SIM dépasse 3 par opérateur : les lignes sont au nom de Kanuuren SUARL (chiffrage du 6 novembre, « Lignes au nom de Kanuuren SUARL »).

- **Agent `product-owner`** : `CLAUDE.md` et `README.md` passent à 8 tricycles ; stories L1-ACC-01, L1-RID-01, L1-TRK-01, L1-DRV-01, L1-PAY-02 et L1-NOT-01 mises à jour dans `docs/backlog/lot-1.md` ; missions 7, 8, 11 et 12 de `docs/codex/missions.md` ; planning (D9 et D10 tranchées, critère 5 de G2) ; point quotidien. Le chiffrage du matériel pour 8 tricycles et le rechiffrage du support sont préparés comme action humaine (L0-H4 et L0-H5) ; la commande en série reste un geste du titulaire, après un essai réussi (planning, section 7.1). Gestes d'ABI pour le fournisseur SMS : demande et suivi du nom « FIDJU », identifiants d'API et crédit dans les secrets de recette ; l'étape « premier SMS réel » du planning attend la validation du nom.

### Missions de Codex (`docs/codex/missions.md`)

- **Mission 7** (connexion du passager) : le texte du SMS est hors mission ; la question « quand demander la connexion » est tranchée (décision 3). La garde de session provisoire est remplacée : la mission livre l'écran de connexion ; la reprise de la commande après la connexion appartient à la mission de commande.
- **Mission 8** (destination par repères) : l'épingle hors zone est tranchée (décision 4), hors mission.
- **Mission 11** (fin de service) : le refus avec paiement Wave en attente est tranché (décision 6) ; le code d'erreur manque au contrat tant que l'architecte ne l'a pas ajouté : la mission n'écrit que le cas de la course en cours, et une mission séparée traite le refus Wave après la mise à jour du contrat.
- **Mission 12** (positions) : le service ouvert envoie hors des heures d'ouverture (décision 5) ; le choix à confirmer avant la fusion est levé.

### Registre

Le registre des traitements, le dossier CDP, la note d'information des chauffeurs et la politique de confidentialité sont mis à jour par `conformite` (voir ci-dessus ; avis de conformité sur la PR #320, réserves R1 à R7 levées dans cette ADR). Aucune de ces mises à jour n'est faite par la présente ADR.

## Contradictions relevées pendant la rédaction

1. Le registre des traitements (lignes 108 et 109) dit que le numéro est masqué après `PAYEE` ou `ANNULEE` et que la liste des courses non payées n'a pas de numéro ; les décisions 7 et 8 gardent l'état actuel du cœur.
2. Le dossier de conception, la section 11 (critère « Les 3 tricycles remontent leur position »), et le planning (critère 5) disent 3 tricycles.
3. Les missions 7 et 8 de Codex parlent encore de textes en français et en wolof ; l'ADR 0057 les remplace par le français seul. La présente ADR ne corrige que les questions qu'elle tranche ; la mise en conformité du reste est suivie par #306.
