# Lot 1 — MVP pilote

Objectif : faire rouler le pilote complet à Ziguinchor avec 8 tricycles (ADR 0061, qui remplace les 3 tricycles de l'ADR 0002). Les critères de sortie (G2) sont ceux de la section 11 du dossier de conception.

Arbitrages du 23 octobre 2026 intégrés : ADR 0009 à 0013.

Les stories P1 ajoutées par l'ADR 0013 (L1-PRC-02, L1-PAY-03, L1-PAY-04, L1-DRV-03, L1-DRV-04, L1-FLT-02) ne changent pas les critères de sortie G2 du lot 1.

Story ajoutée par décision du product owner titulaire du 30 octobre 2026 : L1-ACC-03, suppression du compte passager, exigée par l'App Store et par Google Play (constat B5 de la revue du contrat v1).

Décision du product owner titulaire du 31 octobre 2026 intégrée : ADR 0033, note du chauffeur montrée au passager à partir de 5 notes (critères ajoutés à L1-RID-04 et L1-SAF-02). Arbitrages du même jour (issue #58) intégrés, avec l'autorisation du product owner titulaire : note vue au back-office par le gestionnaire de flotte et l'administrateur seulement, sans usage pour l'attribution (L1-SAF-02, L1-DSP-02) ; note vue par le chauffeur, recalculée une fois par nuit ; conservation des notes et des signalements ; L1-SAF-02 passe en validation humaine.

Décisions du product owner titulaire du 1er novembre 2026 intégrées : ADR 0039. L1-DSP-02 passe en validation humaine ; tant que L1-DSP-01 n'est pas livrée, toute course qui entre en `RECHERCHE` bascule aussitôt chez l'opérateur (critère ajouté à L1-DSP-02) ; livraisons d'événements en échec : alerte à 5 minutes, réessais pendant 1 heure, conservation de 30 jours.

Story ajoutée par décision du product owner titulaire du 1er novembre 2026 : L1-TRK-04, zone de service à l'échelle du département et import d'un contour, en priorité P2 ; elle ne change pas les critères de sortie G2 du lot 1. Seuils de simplification fixés le 2 novembre 2026 : 300 sommets, 25 m.

Décision du product owner titulaire du 2 novembre 2026 intégrée : la liste « Courses » du back-office se relit toute seule toutes les 30 secondes, puis passera au temps réel (critère ajouté à L1-RID-04).

Décisions du product owner titulaire des 2, 3 et 6 novembre 2026 consignées : ADR 0046. Un seul champ « Description » pour l'entretien réalisé (L1-FLT-02) ; motif d'une course annulée affiché au back-office dans la vue de détail de la course, gestionnaire de flotte compris (critère ajouté à L1-RID-04) ; motif d'écart du chauffeur réservé au chauffeur auteur, au gestionnaire de flotte et à l'administrateur, trace d'accès aux encaissements d'une remise conservée 3 mois (critères ajoutés à L1-DRV-02).

Décisions du product owner titulaire du 5 novembre 2026 (soir) intégrées : ADR 0043. Sur « Flotte en direct », un tricycle hors service reste affiché, grisé, à la dernière position de son service ; `SUPPORT` et `ADMIN` gardent le suivi en direct (constat C5) (critère ajouté à L1-TRK-01). Suite du même soir intégrée : ADR 0044. Le nom du nouveau chauffeur affiché au dernier point du service précédent est accepté tel quel ; la réponse C5 vaut aussi pour les sujets WebSocket `/topic/fleet/positions` et `/topic/rides/{rideId}/driver-position`.

Décisions du product owner titulaire du 8 novembre 2026 (ADR 0052, planning `docs/backlog/planning-lot-1.md`) : le lot 1 est livré au 22 décembre 2026 et le pilote démarre au retour de congé du titulaire (D1, D7). **L1-PRC-02 (codes promotionnels) et L1-PAY-03 (remboursement) sont reportées après le 22 décembre, avant l'ouverture au public** (D2) ; elles ne sont pas codées avant cette date, et pendant le pilote un remboursement se fait hors plateforme, noté par le support. Les autres P1 (L1-DRV-03, fin de L1-TRK-03, fin de L1-DRV-04, L1-PAY-04) restent dans le lot, « au cas par cas ». D6 (destination par repères et épingle, sans géocodeur) précise L1-RID-01 ; D6 bis (courriel à `contact@fidju.sn`) précise L1-ACC-03 ; D5 (connexion par SMS réel, sans code fixe en recette) précise L1-ACC-01. Fournisseur SMS : LAfricaMobile, sous-compte de Kanuuren SUARL (message du titulaire du 11 novembre 2026).

Décisions du product owner titulaire du 13 novembre 2026 intégrées : ADR 0061. Pilote à 8 tricycles ; expéditeur « FIDJU » des SMS, sans préfixe ; connexion du passager au moment de commander ; destination hors zone refusée ; service ouvert qui envoie ses positions hors des heures d'ouverture ; fin de service refusée tant qu'un paiement Wave est en attente ; liste des courses non payées inchangée (départ et arrivée gardés). Critères ajoutés à L1-ACC-01, L1-RID-01, L1-TRK-01, L1-DRV-01, L1-PAY-02 et L1-NOT-01.

Décisions du product owner titulaire du 13 novembre 2026, 22 h 23, intégrées : ADR 0062. L'expéditeur des SMS est exactement « Fidju » (et non « FIDJU », ADR 0061 point 2), actif chez les opérateurs ; textes des SMS sans accents (7 bits) ; pas de liste d'adresses IP chez LAfricaMobile ; crédit de test de 80 SMS, envois réels limités en recette. Critères ajoutés à L1-ACC-01 et L1-NOT-01.

Décisions du product owner titulaire du 19 novembre 2026, 16 h 12, intégrées : ADR 0063. Alerte de sortie de zone : le premier point d'un service hors zone vaut sortie, une seule alerte `OUT_OF_ZONE` ouverte par service jusqu'à son accusé (L1-TRK-03). Attribution automatique : paramètres jamais saisis, bascule immédiate chez l'opérateur (L1-DSP-01). Refus 403 du back-office : bouton « Retour à l'accueil » (L1-ACC-02). Estimation et repères sans compte : `searchPlaces` réservée aux comptes, code promotionnel refusé sans compte, estimation anonyme non reprise à la commande (L1-RID-01, L1-ACC-01, L1-PRC-02). Anonymisation des courses à 12 mois après leur création : périmètre effacé selon `docs/conception/anonymisation-courses.md` §3.1, course restant pseudonymisée, `anonymizedAt` ajouté (L1-PAY-02, L1-ACC-03 ; story L1-RID-05 ajoutée, décision 20). Lecture du motif d'écart hors de la vue de caisse tracée (L1-PAY-01, L1-DRV-02).

Décision du product owner titulaire du 22 novembre 2026, 12 h 22 : ADR 0064. **L1-DRV-03 (dossier chauffeur), la fin de L1-DRV-04 (planning visible par le chauffeur et alerte de prise de service hors planning), L1-PAY-04 (reçu de paiement) et la fin de L1-TRK-03 (alerte de circulation hors service) sont reportées après le 22 décembre** ; elles ne sont pas codées avant cette date, leurs critères restent inchangés et leur reprise est fixée par le titulaire après le 22 décembre. L'alerte de sortie de zone (L1-TRK-03) et les parties déjà faites de L1-DRV-04 restent en place.

Décisions du product owner titulaire du 22 novembre 2026 : ADR 0065. **Pendant le pilote, le téléphone n'envoie sa position que pendant un service ouvert** (critères hors service de L1-TRK-01 suspendus) ; nouveau texte du rappel « Hors service » de l'écran de connexion ; consigne écrite stricte pour les pièces des chauffeurs tenues hors plateforme tant que L1-DRV-03 est reportée.

Décision du product owner titulaire du 22 novembre 2026 : ADR 0066. **Story L1-ACC-04 ajoutée au lot 1 (P0)** : la session de l'app passager est effacée au premier lancement après une installation sur iOS, avant toute diffusion iOS à de vrais passagers.

Décision du product owner titulaire du 22 novembre 2026 : ADR 0067. Information du passager et lien vers la politique de confidentialité sur l'écran du numéro (critère ajouté à L1-ACC-01).

Décisions du product owner titulaire du 23 novembre 2026 : ADR 0069. Une seule course active par passager ; identifiant du compte passager masqué dans les vues du chauffeur (critères ajoutés à L1-RID-01, issue #413).

Décision du product owner titulaire du 27 décembre 2026 : ADR 0094, **lot 1 complet** (issue #805). Les reports de L1-PRC-02 et de L1-PAY-03 (ADR 0052, D2), de L1-DRV-03, de la fin de L1-DRV-04 et de L1-PAY-04 (ADR 0064) et du partage du trajet par lien SMS de L1-RID-04 (#745) sont levés, et la date du 22 décembre 2026 est remplacée (cibles : `planning-lot-1.md`, section 00). **Restent suspendus** : la collecte des positions hors service (L1-TRK-01, ADR 0065) et l'alerte de circulation hors service (fin de L1-TRK-03). Les mentions de report plus haut et dans les stories se lisent avec ce paragraphe ; aucun critère d'acceptation n'est modifié.

Décision du product owner titulaire du 2 janvier 2027, 18 h 02 UTC : « oui » à l'ajout au lot 1 de tests automatiques des refus. **Story L1-SEC-01 ajoutée au lot 1** (issue #923), priorité rang 2 (issue #805).

Ordre de réalisation conseillé : comptes, flotte et services, suivi des positions, commande et tarification, dispatch, cycle de course, paiement, caisse, sécurité, notifications.

## Comptes et identité

### L1-ACC-01 — Connexion par numéro de téléphone

- Module : account
- Agents : backend, mobile
- Priorité : P0
- Validation humaine : oui

En tant que passager, je veux me connecter avec mon numéro et un code reçu par SMS afin de commander sans mot de passe.

Critères d'acceptation
- Étant donné un numéro sénégalais valide, quand je le saisis, alors je reçois un code à usage unique valable quelques minutes.
- Étant donné un code correct, quand je le saisis, alors je suis connecté et mon compte est créé s'il n'existait pas.
- Étant donné trop de tentatives erronées, quand je saisis un nouveau code, alors la saisie est bloquée temporairement.
- Les codes ne figurent jamais dans les journaux.

Précisions du 8 novembre 2026 (D5) et du 11 novembre 2026
- Le code est envoyé par un fournisseur SMS réel : LAfricaMobile, compte d'ABI avec un nom d'expéditeur « Fidju » (pas de sous-compte Kanuuren : ADR 0061, point 2 ; valeur « Fidju » : ADR 0062, point 1). Aucun code fixe ni numéro de test n'est accepté en recette ; le code fixe n'existe pas en dehors du profil `dev`.
- Étant donné la recette, quand un numéro de l'équipe demande un code, alors le SMS arrive sur ce téléphone, avec l'expéditeur « Fidju » (nom actif chez les opérateurs, ADR 0062 ; sans code fixe, et le faux fournisseur reste réservé au profil `dev`), et le code ne figure dans aucun journal ni message d'erreur.
- Étant donné un fournisseur sans réponse ou en erreur, quand le passager demande un code, alors l'app affiche un message en français, ne dit pas si le numéro existe, et permet de redemander selon les plafonds de l'ADR 0031 ; la demande n'est jamais perdue en silence.
- Le nom de l'expéditeur et les identifiants du fournisseur sont des paramètres ; les identifiants du compte d'ABI sont saisis dans les secrets de recette par le titulaire ou ABI ; ils ne sont ni dans le dépôt ni dans les journaux.
- Le texte du SMS, en français seul (ADR 0057), ne porte pas de préfixe : le passager reconnaît le service à l'expéditeur « Fidju » (ADR 0061, point 2, valeur corrigée par l'ADR 0062, point 1).
- Le texte du code de connexion est écrit sans lettre accentuée et sans caractère hors de l'alphabet GSM 03.38 de base, pour rester en 7 bits (160 caractères) ; règle : alphabet GSM de base, sans lettres accentuées ; un test automatique échoue sur toute lettre accentuée (y compris é, è, à, ù, ì, ò, É, Ç) et sur tout caractère hors de l'alphabet GSM (ADR 0062, point 2).
- Étant donné la recette, quand un numéro qui n'est pas dans la liste fermée de numéros de test (tenue hors du dépôt) demande un code, alors aucun SMS réel ne part, aucun code n'est créé, et la réponse à l'app est la même que pour une erreur du fournisseur (elle ne révèle pas si le numéro est dans la liste) ; la demande est journalisée avec le numéro masqué (au plus les deux derniers chiffres) ou une empreinte HMAC à clé secrète, sans le code ; quand le plafond quotidien d'envois réels est atteint, alors tout envoi réel est refusé et journalisé de la même façon ; si la liste est absente ou vide, ou le plafond non paramétré, alors aucun envoi réel ne part (ADR 0062, point 4 ; réponse du titulaire : « Refuser et journaliser »). La liste ne contient que des numéros, sans nom ; elle est supprimée à la fin de la recette ; chaque testeur en est informé. Un numéro de la liste reçoit un vrai code par SMS réel : la liste filtre l'envoi, elle ne remplace pas le code.
- Le crédit d'essai est de 80 SMS : le plan de test liste les envois réels prévus (premier SMS, code de connexion, accusé de réception).
- Étant donné un passager qui n'est pas connecté, quand il ouvre l'app, choisit sa destination et voit le prix, alors aucune connexion n'est demandée ; la connexion s'ouvre quand il touche « Commander » (décision du 13 novembre 2026, ADR 0061, point 3).
- Étant donné une connexion ouverte depuis « Commander », quand le code est validé, alors la commande reprend avec la destination, le départ et le mode de paiement déjà choisis, sans ressaisie ; le parcours de commande garde 3 écrans au plus, l'écran de connexion s'intercalant sans compter comme l'un d'eux.
- Étant donné un passager qui abandonne la connexion, alors aucune course n'est créée et il revient à l'écran du prix avec ses choix gardés.
- Étant donné un prix vu sans compte, quand la connexion aboutit et que la commande reprend, alors le prix est recalculé pour le compte connecté ; l'estimation anonyme n'est pas reprise ; le cœur ne l'enregistre pas, ni ses points, ni l'adresse IP (celle-ci ne figure que dans le compteur en mémoire de la limite de débit et dans le journal d'accès du frontal, T9) (ADR 0063, décision 10).
- Étant donné l'écran où le passager saisit son numéro, alors il affiche sous le champ le texte « Votre numéro sert à vous connecter et à suivre vos courses. Kanuuren SUARL, exploitant de FIDJU, en est responsable. », suivi d'un lien « Politique de confidentialité » qui ouvre https://fidju.sn/confidentialite dans le navigateur du téléphone (ADR 0067).

Questions ouvertes
- Durée de validité du code et nombre de tentatives : à fixer avec la conformité (fixés par l'ADR 0031 : 6 chiffres, 5 minutes, 5 essais, blocage de 15 minutes, 3 demandes par heure).

### L1-ACC-02 — Comptes chauffeurs et back-office

- Module : account
- Agents : backend, backoffice, mobile
- Priorité : P0
- Validation humaine : oui

En tant qu'administrateur, je veux créer les comptes des chauffeurs et des utilisateurs du back-office avec leur rôle afin de contrôler les accès.

Critères d'acceptation
- Les rôles opérateur, gestionnaire, support et administrateur existent dans Keycloak et sont vérifiés par l'API.
- Le back-office exige mot de passe et double facteur.
- Étant donné un utilisateur du back-office connecté dont le rôle n'ouvre pas la page demandée (refus 403), alors l'écran de refus affiche un message en français et un bouton « Retour à l'accueil » (ADR 0063, décision 6, issue #337) ; test du bouton pour chaque rôle.
- Étant donné un chauffeur créé par l'administrateur dans Keycloak, avec son matricule comme identifiant et un mot de passe, quand il saisit identifiant et mot de passe sur la tablette, alors il est connecté. Aucun code SMS n'est demandé au chauffeur ; les passagers gardent la connexion par code SMS (L1-ACC-01) (ADR 0010).
- Étant donné un identifiant ou un mot de passe erroné, quand le chauffeur valide, alors un message en français indique l'échec sans préciser lequel des deux est faux ; au-delà du nombre de tentatives paramétré, la connexion est bloquée pendant la durée paramétrée.
- Étant donné un chauffeur désactivé par l'administrateur, quand il tente de se connecter, alors la connexion est refusée.
- Étant donné une tablette partagée entre les chauffeurs d'un même tricycle, quand le chauffeur ferme son service (L1-DRV-01), alors il est déconnecté et la tablette revient à l'écran de connexion : la session ne reste pas ouverte pour le chauffeur suivant.
- Étant donné une session laissée ouverte sur la tablette, quand le délai d'expiration paramétré est écoulé, alors la session expire et la tablette revient à l'écran de connexion.
- Étant donné une tablette sans réseau, quand le chauffeur tente de se connecter, alors un message clair indique l'absence de réseau.
- Le délai d'expiration de session, le nombre de tentatives et la durée de blocage sont des paramètres d'administration ; aucune valeur n'est fixée dans le code.
- Les mots de passe ne figurent jamais dans les journaux.

Questions ouvertes
- Délai d'expiration d'une session laissée ouverte, nombre de tentatives, durée du blocage, règles de mot de passe : à fixer avec la conformité.
- Expiration pendant un service ouvert : la session expire selon l'ADR 0010, même pendant un service, pour que la tablette partagée ne reste pas au nom d'un chauffeur absent ; l'envoi des positions continue sous l'identité de la tablette (rôle `TABLET`). Recommandation de la conformité (revue de la PR #22, issue #24) : verrouillage après une période d'inactivité hors course, durée maximale de session, fermeture automatique du service en fin de créneau. Valeurs à fixer par le product owner.
- Déconnexion en fin de service : automatique à la fermeture du service (proposition ci-dessus) ou geste explicite du chauffeur. À confirmer à la validation des maquettes (L0-05).
- Remise du mot de passe initial au chauffeur et changement obligatoire à la première connexion : à fixer avec l'architecte (question 23 du contrat d'API).

### L1-ACC-03 — Suppression du compte passager

- Module : account
- Agents : backend, mobile, backoffice, design, conformite
- Priorité : P0
- Validation humaine : oui (données personnelles, authentification)

En tant que passager, je veux supprimer mon compte depuis l'application, ou en faire la demande sans l'application, afin que FIDJU ne garde plus mes données au-delà de ce que la loi impose (décision du product owner titulaire du 30 octobre 2026).

Pourquoi P0 : sans cette fonction, l'app passager ne peut pas passer la revue de l'App Store ni être publiée sur Google Play, ce qui bloque le premier critère de sortie du lot 1 (app installable en test sur Google Play et sur TestFlight). Constat B5 de `docs/conformite/revue-contrat-api-v1.md`, fiche T1 et section 6 du registre des traitements, dossier de conception §8 « Droits ».

Exigences des stores (textes à revérifier sur les pages officielles avant chaque soumission ; pages non consultées en ligne le 30 octobre 2026)
- Apple, App Store Review Guidelines, règle 5.1.1(v) « Account Sign-In » : « If your app supports account creation, you must also offer account deletion within the app. » (https://developer.apple.com/app-store/review/guidelines/#data-collection-and-storage). La page « Offering account deletion in your app » (https://developer.apple.com/support/offering-account-deletion-in-your-app/) précise : l'option doit être facile à trouver ; proposer seulement une désactivation temporaire ne suffit pas ; si la suppression s'achève sur un site web, l'app donne un lien direct vers la page concernée ; des étapes de confirmation sont permises ; si la suppression n'est pas immédiate, l'utilisateur est informé du délai ; les données gardées par obligation légale sont annoncées.
- Google Play, règles relatives aux données utilisateur, exigence de suppression de compte (https://support.google.com/googleplay/android-developer/answer/10144311) : « If your app allows users to create an account from within your app, then it must also allow users to request for their account to be deleted. Users must have a readily discoverable option to initiate app account deletion from within your app and outside of your app (for example, by visiting your website). » et « Temporary account deactivation, disabling, or "freezing" the app account does not qualify as account deletion. » La page d'aide « Understanding Google Play's app account deletion requirements » (https://support.google.com/googleplay/android-developer/answer/13327111) demande une adresse web, déclarée dans la section « Sécurité des données » de la Play Console, qui : cite le nom de l'app ou du développeur tel qu'il figure sur la fiche du store ; présente en évidence les étapes de la demande ; précise les données supprimées et celles gardées, avec leur durée de conservation.

Critères d'acceptation

Dans l'app passager
- Étant donné un passager connecté, quand il ouvre l'onglet « Compte », alors il voit « Supprimer mon compte », avec un pictogramme, en français, à deux appuis au plus de l'accueil.
- Étant donné un passager qui appuie sur « Supprimer mon compte », alors un écran de confirmation dit, en phrases courtes avec pictogrammes : ce qui est supprimé, ce qui est gardé et pendant combien de temps (pièces comptables), le délai de traitement, et que la suppression est définitive. Il propose « Annuler » et « Supprimer définitivement », distincts par la couleur et la position, zones tactiles d'au moins 48 dp.
- Étant donné l'écran de confirmation, quand le passager appuie sur « Annuler », alors rien ne change et il revient à « Compte ».
- Étant donné un passager qui confirme, quand le serveur accepte la demande, alors l'app affiche « Compte supprimé » avec le délai d'effacement, efface du téléphone les jetons, l'historique en cache et la file locale du compte, et revient à l'écran de connexion. Le parcours tient en 3 écrans : « Compte », confirmation, résultat.
- Étant donné une course du passager dans un statut actif (`DEMANDEE`, `RECHERCHE`, `DISPATCH_OPERATEUR`, `ACCEPTEE`, `SUR_PLACE`, `EN_COURSE`) ou terminée non payée (`TERMINEE`), quand il demande la suppression, alors l'app applique la règle retenue à la question ouverte 2 et en affiche la raison en français.
- Les libellés sont dans le fichier de traduction `fr`, jamais en dur (ADR 0057).

Réseau dégradé et erreurs
- Étant donné une app sans réseau, quand le passager confirme la suppression, alors l'app l'indique clairement et applique la règle retenue à la question ouverte 3 ; elle n'affiche jamais « Compte supprimé » sans réponse du serveur.
- Étant donné une réponse perdue après la confirmation, quand l'app renvoie la demande avec la même clé `Idempotency-Key`, alors la demande est traitée une seule fois et l'app reçoit le même résultat.
- Étant donné une erreur du serveur, alors l'app affiche un message en français, le compte reste actif et le passager peut réessayer.
- Étant donné un compte supprimé, quand une autre installation de l'app (autre téléphone) appelle l'API avec un ancien jeton, alors l'appel est refusé et l'app revient à l'écran de connexion.

Effets sur le serveur
- Étant donné une demande acceptée, alors, immédiatement : le compte est désactivé dans Keycloak ; ses sessions et jetons de renouvellement sont révoqués ; ses jetons de notification sont supprimés ; ses liens de partage de trajet actifs cessent de fonctionner ; plus aucune notification ni SMS de course ne lui est envoyé.
- La désactivation n'est qu'une première étape : étant donné le délai de traitement écoulé (question ouverte 4), alors les données du compte sont effacées ou rendues anonymes selon les durées de conservation de la politique de confidentialité (§7) et du registre des traitements (T1, T2, T5, T6, T7, T8). Le compte et le profil (numéro, nom d'affichage, langue) sont supprimés, compte Keycloak compris ; les courses ne sont plus rattachées au passager.
- Les pièces comptables (reçus, paiements, remboursements, remises de caisse) sont gardées pendant la durée légale de conservation, sans départ ni arrivée au-delà de la durée retenue pour les courses, et sans numéro de téléphone ni nom du passager (question ouverte 8). Les montants des courses, les remises de caisse validées et leurs totaux ne changent pas.
- Les durées de conservation et le délai de traitement sont des paramètres ; aucune valeur n'est fixée dans le code.
- Étant donné un échec de l'effacement (traitement planifié interrompu), alors il est journalisé et repris automatiquement ; un compte dont l'effacement dépasse le délai retenu apparaît au back-office.
- Étant donné une restauration de sauvegarde, alors les suppressions intervenues depuis la sauvegarde sont rejouées (registre, T10) ; la liste qui le permet ne contient ni numéro ni nom.
- Étant donné le même numéro, quand il se reconnecte après l'effacement, alors un nouveau compte est créé sans historique (L1-ACC-01). Pendant le délai de traitement : règle de la question ouverte 4.
- Les courses saisies par l'opérateur et les courses hélées liées au même numéro sans compte ne sont pas concernées : elles suivent leurs propres durées (registre, T2).
- Un test automatique couvre la désactivation immédiate, l'effacement à l'échéance, la conservation des pièces comptables, l'absence du numéro et du nom dans les données restantes, et le traitement unique d'une demande renvoyée.

Demande sans l'application (fidju.sn), précisée par D6 bis (8 novembre 2026)
- Étant donné un visiteur de la page, quand il veut faire sa demande, alors la page lui donne l'adresse `contact@fidju.sn`, les informations à fournir (numéro de téléphone du compte, nom de l'app « FIDJU ») et le délai de réponse retenu à la question ouverte 4 ; la page ne contient ni formulaire, ni champ de saisie, ni lien de suivi.
- Étant donné un courriel de demande reçu à `contact@fidju.sn`, quand le support le traite au back-office, alors il applique la vérification du titulaire (question ouverte 6) avant de lancer la suppression, indique le canal « courriel » et la référence de la demande, et répond par courriel dans le délai retenu.
- Le courriel de la demande et la réponse ne sont jamais copiés dans le journal d'audit ni dans le back-office (seuls le canal, la date et la référence le sont).
- La page ne dépend pas de l'app : une demande par courriel reste possible app désinstallée.
- Étant donné un visiteur de `https://fidju.sn`, quand il cherche comment supprimer son compte, alors une page dédiée, liée depuis l'accueil et depuis la politique de confidentialité, présente : le nom « FIDJU » tel qu'il figure sur les fiches des stores et l'exploitant Kanuuren SUARL ; les étapes pour supprimer le compte depuis l'app ; la façon d'en faire la demande sans l'app (option retenue à la question ouverte 1) ; les données supprimées, celles gardées et leurs durées ; le délai de traitement.
- La page ne dépose aucun cookie, n'utilise aucun traceur et ne charge ni police, ni script, ni image d'un autre site (politique §11, ADR 0029, L0-08).
- Étant donné une demande reçue hors de l'app, quand un utilisateur du rôle support ou administrateur la traite au back-office, alors il retrouve le compte par son numéro, vérifie que la demande vient du titulaire selon la procédure retenue (question ouverte 6), lance la suppression en indiquant le canal et la référence de la demande ; les effets sont ceux d'une suppression depuis l'app ; tout autre rôle reçoit un refus.
- Étant donné une demande traitée, alors le demandeur reçoit une réponse dans le délai retenu (question ouverte 4).
- Le back-office suit chaque demande et son état (reçue, compte désactivé, données effacées) avec ses dates ; le numéro complet n'y est plus affiché une fois la demande traitée.

Journalisation
- Chaque demande et chaque étape (demande, désactivation, effacement, échec, reprise) entrent au journal d'audit : quand, canal (app ou demande hors de l'app), auteur (le passager ou l'utilisateur du back-office), identifiant interne du compte, résultat.
- Le journal d'audit et les journaux techniques ne contiennent ni numéro de téléphone complet, ni nom, ni contenu du message du demandeur.

Documents à mettre à jour
- Politique de confidentialité (§7 et §9, passage entre crochets sur la suppression depuis l'app) et registre des traitements (T1, section 6) : libellé du menu, adresse de la page, délai, données gardées (agent `conformite`).
- Contrat d'API : route de suppression du compte passager et route du back-office pour les demandes reçues hors de l'app (agent `architecte`), avant le codage.
- Adresse de la page déclarée dans la Play Console, section « Sécurité des données », au moment de la soumission (action humaine L0-H2, issue #11).

Questions ouvertes
1. Demande sans l'application : **tranchée le 8 novembre 2026 (D6 bis, ADR 0052) : option B, courriel à `contact@fidju.sn`.** Page statique sur `fidju.sn`, aucune donnée collectée par le site, aucun formulaire ; la page donne l'adresse et les informations à indiquer dans la demande (jamais le code ni un mot de passe). Texte d'origine de la question :
   - Option A, formulaire sans traceur. Le site est statique sur GitHub Pages (ADR 0029) : le formulaire doit envoyer la demande à une route publique du cœur FIDJU (nouvelle route sans authentification, à protéger contre l'envoi massif, avec vérification du numéro par code SMS payant) ou à un service tiers (nouveau sous-traitant à déclarer). La politique (§11) dit aujourd'hui « pas de formulaire » : elle et le registre (T12) seraient à modifier. Travail en plus pour le back-end, le site et la conformité.
   - Option B, procédure par e-mail à `contact@fidju.sn`. Page statique seule, aucune donnée collectée par le site ; le support traite la demande au back-office. Dépend de la messagerie de fidju.sn (hébergeur à préciser, politique §11) et de la procédure de vérification du titulaire (question 6).
   - Recommandation : option B pour le pilote (3 tricycles, faible volume attendu, aucune surface d'attaque nouvelle) ; option A à reconsidérer au lot 2 si le volume le justifie. À trancher par le product owner.
2. Course active ou terminée non payée au moment de la demande : suppression refusée jusqu'à la fin de la course et son paiement ou son annulation (proposition), ou suppression enregistrée et appliquée après la course.
3. Demande confirmée sans réseau : mise en file locale et envoi au retour du réseau, comme le veut la règle générale du `CLAUDE.md` (« file locale et renvoi »), ou refus avec message, au motif qu'une action définitive doit être confirmée en ligne (proposition). L'écart avec la règle générale est à trancher par le product owner.
4. Délai de traitement entre la désactivation et l'effacement, et délai de réponse à une demande hors de l'app : délai légal de la loi n° 2008-12 à vérifier par le juriste (politique §9). Délai pendant lequel le passager peut revenir sur sa demande : oui ou non, et comment (par exemple en se reconnectant).
5. Nouvelle vérification par code SMS avant la confirmation dans l'app (téléphone prêté ou volé) : oui ou non. Coût d'un SMS par demande.
6. Vérification du titulaire pour une demande hors de l'app : code SMS envoyé par le support, rappel au numéro du compte, autre. Réponse identique au demandeur, qu'un compte existe ou non pour ce numéro : à confirmer avec la conformité.
7. Durées de conservation du compte, des courses, des notes, des alertes, des journaux et des sauvegardes : non fixées (politique §7, registre §8). L'effacement ne peut pas être paramétré en production avant ces décisions.
8. Pièces comptables gardées : ce qui reste rattaché à la pièce (aucun identifiant, référence interne, numéro masqué) ; durée légale à confirmer par le comptable (10 ans selon l'Acte uniforme OHADA relatif au droit comptable, à confirmer).
9. Notes données et reçues par le passager, signalements, alertes de sécurité en cours de traitement : supprimées, rendues anonymes ou gardées pour leur propre durée (T7, T8). Note moyenne du chauffeur recalculée ou non.
10. Limite d'usage par passager des codes promotionnels (L1-PRC-02) : un passager qui supprime son compte puis en recrée un retrouve ses usages. Garder une empreinte du numéro pour cette seule limite, ou accepter ce risque.
11. SMS de confirmation après la suppression : oui ou non.
12. Langue de la page web : tranchée par l'ADR 0057 : français seul, comme le reste du site (L0-08).
13. Suppression d'une partie des données sans supprimer le compte : permise mais non exigée par Google Play ; hors périmètre du lot 1, sauf avis contraire.
14. Libellés, pictogrammes et emplacement dans l'onglet « Compte » : à faire figurer dans les maquettes et le prototype (agent `design`) ; l'écran « Compte » n'est pas encore décrit dans `docs/conception/maquettes.md`.

### L1-ACC-04 — Session effacée à la réinstallation de l'app passager sur iOS

- Module : account
- Agents : mobile, architecte, conformite
- Priorité : P0
- Validation humaine : oui (authentification)

En tant que passager, je veux qu'une réinstallation de l'app sur mon iPhone me demande de me reconnecter, afin qu'une personne qui récupère mon téléphone ou mon compte iCloud ne retrouve pas ma session (ADR 0066).

Critères d'acceptation
- Étant donné l'app passager installée pour la première fois ou réinstallée, quand elle démarre, alors elle efface les jetons de session (`fidju.session.tokens`) et le dernier utilisateur connu (`fidju.session.last_user`) avant toute lecture de session, puis pose un marqueur de premier lancement.
- Étant donné le marqueur présent, quand l'app redémarre, alors la session enregistrée est conservée.
- Le marqueur est rangé hors du trousseau iOS (emplacement choisi par l'architecte avec l'agent mobile) et ne contient aucune donnée personnelle.
- Tests automatiques des trois cas (premier lancement, redémarrage, réinstallation simulée).
- Fusionnée avant toute diffusion de l'app passager iOS à de vrais passagers (TestFlight externe ou App Store).

## Flotte et services

### L1-FLT-01 — Véhicules et tablettes

- Module : fleet
- Agents : backend, backoffice
- Priorité : P0
- Validation humaine : non

En tant que gestionnaire, je veux enregistrer les 3 tricycles et leur tablette afin de suivre la flotte.

Critères d'acceptation
- Un véhicule a une immatriculation, un modèle, une capacité et un statut ; une tablette a un IMEI, un numéro de SIM et un véhicule associé.
- Une tablette ne peut être associée qu'à un seul véhicule à la fois.

### L1-FLT-02 — Entretien des véhicules

- Module : fleet
- Agents : backend, backoffice, mobile
- Priorité : P1
- Validation humaine : non

En tant que gestionnaire, je veux suivre le kilométrage et planifier les entretiens des tricycles afin de ne pas faire rouler un véhicule qui doit être entretenu (ADR 0013).

Critères d'acceptation
- Étant donné un chauffeur qui ouvre ou ferme son service (L1-DRV-01), quand il saisit le kilométrage sur la tablette, alors le relevé est enregistré sur le service et sur le véhicule.
- Étant donné un kilométrage saisi inférieur au dernier relevé du véhicule, quand le chauffeur valide, alors la saisie est refusée avec un message qui invite à vérifier le compteur et ajoute : « Si le compteur est juste, prévenez le gestionnaire. » ; seul le gestionnaire peut corriger un relevé au back-office, et la correction est journalisée (qui, quand, ancienne et nouvelle valeur).
- Étant donné un véhicule, quand le gestionnaire planifie un entretien, alors il en fixe la nature et l'échéance, par seuil de kilométrage ou par date.
- Étant donné un entretien planifié, quand le kilométrage du véhicule atteint le seuil ou que la date est atteinte, alors une alerte « entretien dû » apparaît au back-office avec le véhicule, la nature de l'entretien et l'échéance.
- Étant donné un véhicule à entretenir, quand le gestionnaire le passe au statut `MAINTENANCE`, alors il n'est plus proposé au dispatch (L1-DSP-01) ni à l'attribution manuelle (L1-DSP-02).
- Étant donné un véhicule avec une course en cours, quand le gestionnaire tente de le passer en `MAINTENANCE`, alors le changement est refusé jusqu'à la fin de la course.
- Étant donné un entretien réalisé, quand le gestionnaire l'enregistre (date, kilométrage, description, en un seul champ, ADR 0046) et remet le véhicule au statut `ACTIVE`, alors l'entretien rejoint l'historique du véhicule, consultable au back-office.
- Chaque changement de statut de véhicule est journalisé (qui, quand, ancien et nouveau statut).
- Étant donné une tablette sans réseau, quand le chauffeur saisit le kilométrage, alors le relevé est mis en file avec l'ouverture ou la fermeture du service et renvoyé au retour du réseau, sans doublon.
- Étant donné un kilométrage saisi supérieur de plus de 300 km au dernier relevé du véhicule, à l'ouverture comme à la fermeture du service, quand le chauffeur valide, alors le téléphone affiche le dernier relevé, le relevé saisi et l'écart, et propose « Corriger » ou « C'est bien ça » ; le relevé n'est pas refusé (ADR 0060, point 2). Le refus d'un relevé inférieur au dernier ne change pas.

Questions ouvertes
- Statuts de véhicule : `ACTIVE`, `MAINTENANCE`, `RETIRED` retenus de fait, sauf avis contraire du product owner.
- Liste des entretiens types, seuils de kilométrage et intervalles de date : à fournir par le client.
- Alerte anticipée avant l'échéance (en kilomètres ou en jours) : souhaitée ou non, et valeur à paramétrer.
- Prise de service sur un véhicule au statut `MAINTENANCE` : refusée ou seulement signalée.
- Coût de l'entretien à enregistrer : oui ou non.
- Seuil de 300 km de l'avertissement : valeur de départ (ADR 0060), à remplacer si le titulaire retient l'estimation des kilomètres parcourus par les positions du téléphone, comparée au relevé saisi. Non tranché.
- Contrôle côté cœur : le cœur doit-il savoir que le chauffeur a confirmé un relevé élevé, et revérifier le relevé à sa réception ? À proposer par l'architecte (ADR 0060) ; sans changement du contrat, l'avertissement reste un contrôle de l'app seule.

### L1-DRV-01 — Prise et fin de service

- Module : driver
- Agents : backend, mobile
- Priorité : P0
- Validation humaine : oui (décision du 31 octobre 2026, ADR 0035 : horaires, véhicule et kilométrages rattachés au compte de chaque chauffeur)

En tant que chauffeur, je veux ouvrir et fermer mon service sur la tablette afin d'être disponible pour les courses.

Critères d'acceptation
- Étant donné un chauffeur connecté, quand il ouvre son service, alors l'heure, le véhicule et le kilométrage sont enregistrés et il passe « Disponible ».
- Étant donné un service ouvert, quand il le ferme, alors l'heure et le kilométrage de fin sont enregistrés et le récapitulatif des courses et des espèces encaissées s'affiche.
- Étant donné un service ouvert, quand le chauffeur le ferme, alors le système crée automatiquement la remise de caisse du service avec son montant attendu (L1-DRV-02, ADR 0012) ; le chauffeur ne saisit aucun montant de remise.
- Étant donné un service fermé, quand la fermeture est confirmée, alors le chauffeur est déconnecté de la tablette (L1-ACC-02, ADR 0010).
- Un service ne peut pas être fermé pendant une course en cours.
- Étant donné un chauffeur qui ouvre son service, quand il arrive au contrôle avant service, alors le bouton « Tout est en ordre » reste inactif tant que le chauffeur n'a pas touché chacun des points de contrôle, et la raison est écrite au-dessus du bouton ; le téléphone ne coche jamais un point à la place du chauffeur ; « Signaler un problème » reste possible à tout moment (ADR 0060, point 1).
- Étant donné un relevé kilométrique supérieur de plus de 300 km au dernier relevé, à l'ouverture comme à la fermeture du service, quand le chauffeur valide, alors le téléphone avertit (dernier relevé, relevé saisi, écart) et propose « Corriger » ou « C'est bien ça » ; le relevé n'est pas refusé (ADR 0060, point 2 ; critère détaillé en L1-FLT-02).
- Étant donné un téléphone sans réseau, quand le chauffeur ferme son service, alors le téléphone affiche seulement que la fermeture est « enregistrée sur le téléphone » et mise en file : ni numéro de remise, ni message « Service fermé », ni déconnexion tant que le serveur n'a pas accepté la fermeture ; le service reste ouvert et le montant de la remise est indicatif.
- Étant donné une course du service dont le paiement Wave est en attente (ni `PAYEE` ni encaissée en espèces), quand le chauffeur ferme son service, alors la fermeture est refusée avec un message en clair et le chauffeur reste connecté. Un paiement est « en attente » quand la course est terminée avec le paiement Wave choisi, le délai d'attente court depuis la fin de la course (contrat d'API, section paiement, point 2) et n'est pas écoulé, et le paiement n'est ni confirmé, ni refusé, ni abandonné, ni remplacé par un encaissement en espèces. Le chauffeur peut encaisser en espèces à tout moment pendant l'attente (L1-PAY-01) puis fermer, sans attendre la fin du délai (décision du 13 novembre 2026, ADR 0061, point 6).
- Étant donné un paiement Wave refusé, abandonné ou dont le délai est écoulé, quand le chauffeur ferme son service, alors la fermeture est permise ; la course reste `TERMINEE` et entre dans « Courses non payées » (L1-PAY-02) ; aucun encaissement n'est déclaré à la place du chauffeur et la remise de caisse ne compte que les espèces réellement encaissées (ADR 0012).
- Étant donné une fermeture mise en file pendant une coupure, quand elle est rejouée et refusée pour un paiement Wave en attente, alors la tablette garde le service ouvert et affiche le refus ; aucune fermeture n'est simulée.
- Code d'erreur du refus : à ajouter au contrat par l'architecte (ADR 0061, conséquences).
- Étant donné des actions en file sur la tablette (encaissements, fin de course) pendant une coupure réseau, quand le chauffeur ferme son service, alors la fermeture est mise en file derrière elles et rejouée dans l'ordre au retour du réseau, de sorte que la remise de caisse inclut ces encaissements.

Questions ouvertes
- Tranchée le 13 novembre 2026 (ADR 0061, point 6) : fermeture refusée tant qu'un paiement Wave est en attente (critère ajouté ci-dessus). Le chauffeur peut encaisser en espèces à tout moment pendant l'attente, puis fermer, sans attendre la fin du délai Wave. Reste à fixer : le délai d'attente du paiement Wave (L1-PAY-02).
- Liste des points du contrôle avant service (aujourd'hui : pneus et freins, feux et klaxon, cabine propre, téléphone fixé et alimenté) : à valider par le titulaire (ADR 0060). Non tranché.
- Trace du contrôle avant service : aucune, simple (qui, quand, résultat) ou point par point. Une trace est une donnée personnelle du chauffeur : registre et note d'information à mettre à jour avant le premier service réel (ADR 0060). Non tranché.
- Seuil de 300 km et contrôle côté cœur du relevé élevé : voir les questions ouvertes de L1-FLT-02 (ADR 0060). Non tranchés.
- Signalement au gestionnaire des actions gardées sur le téléphone d'un chauffeur déconnecté (ADR 0014, arbitrage 3 ; issue #64) : contrat 3.28.0, `reportHeldDriverActions` et alerte `HELD_DRIVER_ACTIONS` ; ADR 0092 acceptée ; questions 100 et 101 de `docs/api/README.md` tranchées le 27 décembre 2026 par le product owner titulaire (option A, rôle `TABLET` ; option B, fermeture automatique si tout a été renvoyé, accusé de réception du gestionnaire après une suppression à 72 heures).

## Suivi des positions

### L1-TRK-01 — Envoi des positions depuis la tablette

- Module : tracking
- Agents : mobile, backend
- Priorité : P0
- Validation humaine : oui

En tant que gestionnaire, je veux recevoir la position de chaque tricycle pendant le service, et une position espacée hors service pendant les heures d'ouverture, afin de voir la flotte en direct et de repérer un usage hors service (ADR 0011).

Pendant le pilote, seule la position en service est envoyée : la position hors service est suspendue avec l'alerte de circulation hors service (ADR 0064 et 0065).

Critères d'acceptation
- Étant donné un service ouvert, quand la tablette a une position, alors elle l'envoie à la cadence en service, plus souvent en course qu'au repos.
- **Suspendu pendant le pilote (ADR 0065)** : étant donné un tricycle hors service pendant les heures d'ouverture de FIDJU, quand la tablette a une position, alors elle l'envoie à la cadence hors service paramétrée, plus espacée qu'en service.
- Étant donné un tricycle sans service ouvert, quelle que soit l'heure, alors la tablette ne mesure et n'envoie aucune nouvelle position, tant que l'alerte de circulation hors service n'est pas reprise (ADR 0065, décision 1). Les positions mesurées pendant un service et restées en file à sa fermeture sont toujours renvoyées et acceptées après la fermeture (rattrapage de `submitPositions`, renvoi après coupure ci-dessous) : ce n'est pas une collecte hors service. Tests automatiques des deux côtés : l'app chauffeur ne mesure rien sans service ouvert mais vide sa file après la fermeture ; le cœur refuse toute position qui n'est pas rattachée à un service ouvert **à l'heure de sa mesure** (rôle `TABLET` refusé) et accepte un point différé mesuré pendant le service.
- Étant donné un tricycle hors service en dehors des heures d'ouverture, alors la tablette n'envoie aucune position.
- Étant donné un service ouvert en dehors des heures d'ouverture, quand la tablette a une position, alors elle l'envoie à la cadence en service ; les heures d'ouverture ne limitent que l'envoi hors service (ADR 0061, point 5, qui précise l'ADR 0011). Un test automatique couvre ce cas. Condition avant toute donnée réelle : fermeture automatique ou forcée d'un service oublié (issue #24), car la seule borne de la collecte est alors la fermeture du service.
- Les heures d'ouverture, les cadences en service (au repos, en course) et la cadence hors service (suspendue, ADR 0065) sont des paramètres d'administration ; une modification s'applique aux tablettes sans réinstallation.
- Chaque position est stockée dans l'hypertable TimescaleDB avec sa source et l'indication « en service » ou « hors service », pour permettre une durée de conservation distincte (L0-H8).
- Pendant une coupure réseau, les positions sont gardées et renvoyées au retour, sans doublon.
- La position affichée au back-office a moins de 10 s de retard quand le réseau est disponible et que le tricycle est en service.
- **Suspendu pendant le pilote (ADR 0065)** : la collecte hors service n'est activée en production qu'après l'information écrite des chauffeurs (note d'information du dossier CDP, L0-07).
- Les positions sont purgées automatiquement par catégorie, selon l'ADR 0022 :
  - en service : points bruts gardés 3 mois, puis remplacés par des agrégats sans identifiant de chauffeur ni de véhicule ;
  - liées à une course : gardées avec la course ;
  - hors service : gardées 7 jours, ou 30 jours après la fermeture de l'alerte `OFF_DUTY_MOVEMENT` qu'elles fondent (aucune collecte pendant le pilote, ADR 0065 ; la purge à 7 jours est livrée quand même, avec son test, comme garde-fou).
- Un test automatique couvre cette purge pour chaque catégorie.
- Étant donné un tricycle sans service ouvert, quand la « Flotte en direct » s'affiche, alors son repère est grisé à la dernière position de son dernier service ; aucune position hors service n'est affichée (ADR 0043, ADR 0011).
- Le suivi en direct (`listLatestVehiclePositions`, `getLatestVehiclePosition`) est ouvert à `OPERATOR`, `FLEET_MANAGER`, `SUPPORT` et `ADMIN` (ADR 0043, constat C5).

Questions ouvertes
- Tranchée : nom du nouveau chauffeur affiché au dernier point du service précédent tant que sa première position n'est pas arrivée : accepté tel quel, aucune correction (ADR 0044, qui complète l'ADR 0043).
- Heures d'ouverture de FIDJU, cadences en service et cadence hors service : valeurs à fixer par le product owner.
- Tranchée le 13 novembre 2026 (ADR 0061, point 5) : service ouvert en dehors des heures d'ouverture : la tablette envoie ses positions de service ; le service ouvert prime (critère ajouté ci-dessus).
- Authentification de la tablette pour l'envoi hors service, quand aucun chauffeur n'est connecté : suspendue avec la collecte hors service (ADR 0065) ; le compte de service des téléphones n'est pas activé.

Note de contrat (3.18.0, issue #123) : tant que les paramètres de suivi n'ont jamais été saisis, `getTrackingSettings` répond `404 TRACKING_SETTINGS_NOT_SET`, et `getTabletReportingConfig` rend cadences, heures d'ouverture et taille maximale absents ou `null` ; sans cadence, l'app chauffeur ne mesure ni n'envoie de position, même en service (question ouverte 71 de `docs/api/README.md`). Heures d'ouverture, cadence hors service et seuil de déplacement hors service sont saisis mais sans effet pendant le pilote (question 70) ; classement de la version : question 72.

### L1-TRK-02 — Alerte tablette silencieuse

- Module : tracking
- Agents : backend, backoffice
- Priorité : P0
- Validation humaine : non

En tant que gestionnaire, je veux être alerté quand une tablette n'émet plus pendant un service afin de réagir vite.

Critères d'acceptation
- Étant donné un service ouvert, quand aucune position n'arrive pendant le délai paramétré, alors une alerte apparaît au back-office avec la dernière position connue.
- L'alerte se ferme automatiquement au retour des positions.

Note de contrat (3.18.0, issue #123) : tant que le délai n'a jamais été saisi (`getTrackingSettings` à `404 TRACKING_SETTINGS_NOT_SET`), aucune alerte « tablette silencieuse » n'est créée ; valeur à fixer par le product owner (issue #202, question 1).

### L1-TRK-03 — Géofence et circulation hors service

- Module : tracking
- Agents : backend, backoffice
- Priorité : P1
- Validation humaine : oui

En tant que gestionnaire, je veux être alerté quand un tricycle sort de la zone de service ou se déplace hors service afin de vérifier la situation et d'appeler le chauffeur (ADR 0011).

Critères d'acceptation
- La zone de service est un polygone éditable au back-office.
- Une sortie de zone pendant un service crée une alerte `OUT_OF_ZONE`.
- Étant donné le premier point d'un service, quand il est hors de la zone de service, alors il vaut sortie et l'alerte `OUT_OF_ZONE` est créée (ADR 0063, décision 1). La note d'information des chauffeurs le mentionne.
- Étant donné une alerte `OUT_OF_ZONE` ouverte pour un service, quand de nouveaux points de ce service sont hors zone, y compris un lot de positions renvoyé après une coupure réseau, alors aucune nouvelle alerte n'est créée pour ce service tant que l'alerte n'est pas accusée (ADR 0063, décision 2) ; test automatique avec points successifs le long de la limite et lot renvoyé.
- Étant donné une alerte `OUT_OF_ZONE` accusée, alors une nouvelle alerte n'est créée qu'à une nouvelle sortie (un point dans la zone, puis un point hors zone), jamais pour les points suivants d'une même excursion ; test de la sortie après accusé et de l'excursion continue après accusé (aucune nouvelle alerte).
- L'alerte `OUT_OF_ZONE` ouverte n'est pas complétée par les points suivants : elle ne garde que le premier point de sortie (minimisation). Un filtre de précision sur la position a été proposé et n'est pas retenu (ADR 0063, décision 1).
- Étant donné aucune zone de service tracée, alors aucune alerte `OUT_OF_ZONE` n'est créée (ADR 0063, décision 3).
- Une alerte `OUT_OF_ZONE` ne se ferme que par l'accusé de réception (`acknowledgeAlert`) ; aucune fermeture automatique au retour dans la zone (ADR 0063, décision 4).
- L'alerte `OUT_OF_ZONE` vise un service ouvert : elle peut partir en dehors des heures d'ouverture (ADR 0061, point 5) ; la phrase « aucune position n'est reçue » ci-dessous ne vise que le hors service.
- Reportée après le 22 décembre (ADR 0064), avec pour préalable la reprise de la collecte hors service (ADR 0065) : étant donné un tricycle hors service pendant les heures d'ouverture, quand ses positions hors service (L1-TRK-01) montrent un déplacement supérieur au seuil paramétré, alors une alerte « circulation hors service » apparaît au gestionnaire avec le véhicule, la dernière position et le dernier service connu.
- Reporté avec l'alerte (ADR 0064) : le seuil de déplacement est un paramètre d'administration ; aucune valeur n'est fixée dans le code.
- Reporté avec l'alerte (ADR 0064) : en dehors des heures d'ouverture, aucune position n'est reçue et aucune alerte de circulation hors service n'est créée.
- Reporté avec l'alerte (ADR 0064) : étant donné des positions hors service renvoyées en lot après une coupure réseau, quand elles sont traitées, alors l'alerte est créée avec l'heure réelle du déplacement, sans doublon.

Questions ouvertes
- Nature et valeur du seuil de déplacement (distance seule, ou distance sur une durée) : à fixer par le product owner.
- Déplacements successifs d'un même véhicule hors service (`OFF_DUTY_MOVEMENT`) : une alerte par déplacement, ou une seule alerte ouverte complétée jusqu'à son traitement. Non tranché ; l'ADR 0063 (décision 2) ne tranche que `OUT_OF_ZONE`.

### L1-TRK-04 — Zone de service à l'échelle du département et import d'un contour

- Module : tracking
- Agents : backoffice, devops, design
- Priorité : P2
- Validation humaine : non

En tant que gestionnaire, je veux tracer ou importer une zone jusqu'aux limites du département de Ziguinchor afin de préparer une extension du service au-delà de la commune sans retracer à la main une limite officielle.

Contexte : la zone de service « Commune de Ziguinchor » (37 sommets) a été enregistrée en recette le 1er novembre 2026 d'après la limite OpenStreetMap de la commune (relation 13009661). Le département (relation 5568936 : 12,36 à 12,65 N, −16,54 à −15,89 E, environ 70 km d'ouest en est) ne tient pas dans la carte actuelle, limitée à 12,50 à 12,64 N et −16,35 à −16,19 E (`MAP_VIEW`, fond de carte `ziguinchor.pmtiles`). Le tracé au clic montre aussi ses limites pour une frontière officielle : les poignées de 48 px se chevauchent dès que deux sommets sont proches, et un clic sur une poignée la sélectionne au lieu de poser un sommet.

Critères d'acceptation
- Étant donné le fond de carte de la recette, quand il est produit, alors son emprise couvre le département de Ziguinchor avec la même marge de 0,02° que l'emprise actuelle ; les contrôles de `carte/extraire.py`, `source.json` et le README de la recette sont mis à jour, et la taille réelle du fichier est inscrite dans le résumé du job.
- Étant donné la carte « Tarifs et zones » (et toute carte du back-office qui partage `MAP_VIEW`), quand le gestionnaire dézoome, alors le département entier tient dans la carte à partir de 1280 px de large et il peut la déplacer sur toute cette emprise ; à l'ouverture, la vue reste centrée sur Ziguinchor ville au zoom actuel.
- Étant donné le volet « Nouvelle zone » ou « Modifier », quand le gestionnaire choisit « Importer un contour » et un fichier GeoJSON (`.geojson` ou `.json`) qui contient un `Polygon`, ou une `Feature` ou une `FeatureCollection` avec exactement un `Polygon`, alors ses sommets remplacent le tracé en cours, la carte se cadre sur le contour et la liste des sommets se met à jour ; « Annuler la dernière action » rétablit le tracé précédent ; rien n'est enregistré avant « Enregistrer la zone ».
- Étant donné un contour importé de plus de 300 sommets, quand l'import s'achève, alors le volet propose de le simplifier avec un écart de 25 m au plus avec le contour d'origine, et affiche le nombre de sommets obtenu et l'écart maximal réel, en mètres ; le gestionnaire accepte ou renonce à l'import. Un contour de 300 sommets ou moins est importé tel quel. Le seuil de 300 sommets et l'écart de 25 m sont des constantes nommées du back-office, chacune avec son test.
- Étant donné un fichier illisible, qui n'est pas du GeoJSON, qui contient un `MultiPolygon` ou plusieurs polygones, dont un sommet sort de l'emprise de la carte, ou dont l'anneau est refusé par les contrôles du tracé à la main (moins de 3 sommets distincts, aire nulle, anneau dégénéré), quand l'import est tenté, alors un message en français dit pourquoi et le tracé en cours reste inchangé.
- Le fichier est lu dans le navigateur ; il n'est ni envoyé au serveur ni conservé. Seul le polygone enregistré passe par l'API existante (`GeoJsonPolygon`), sans changement du contrat.
- Les sommets importés se déplacent, s'ajoutent et se retirent comme ceux d'un tracé à la main.
- Le bouton d'import et ses messages sont utilisables au clavier et annoncés aux lecteurs d'écran ; textes dans le fichier de traduction `fr`.
- Captures jointes à la pull request (import réussi, simplification, refus) et relecture de l'agent `design`.

Hors périmètre
- Étendre la zone de service réellement utilisée au-delà de la commune : décision du product owner titulaire (pilote « Ziguinchor ville », tarif unique de l'ADR 0007). Cette story ne fournit que l'outil.

Décisions du product owner titulaire du 2 novembre 2026
- Simplification proposée au-delà de 300 sommets, avec un écart de 25 m au plus : de l'ordre de la précision du GPS d'une tablette (5 à 15 m), sans effet sur les alertes de sortie de zone. Repères mesurés sur les contours OpenStreetMap : le département (1 850 points) passe à 341 sommets à 25 m (221 à 50 m) ; la commune (58 points) est importée telle quelle.
- La zone « Commune de Ziguinchor » tracée en recette le 1er novembre 2026 (37 sommets) s'écarte de 47 m au plus de la limite OpenStreetMap, pour une surface identique à 0,2 % près. Une fois l'import livré, elle pourra être remplacée par l'import exact du contour de la commune.

## Commande et tarification

### L1-PRC-01 — Tarif unique de la course

- Module : pricing
- Agents : backend, backoffice
- Priorité : P0
- Validation humaine : non

En tant que passager, je veux connaître le prix avant de commander afin de décider en confiance.

Critères d'acceptation
- Étant donné un départ et une arrivée dans la zone de service, quand je demande le prix, alors j'obtiens le tarif unique en vigueur (500 FCFA à l'ouverture), en FCFA entiers, quels que soient la distance et le nombre de passagers (jusqu'à 3) (ADR 0007).
- L'administrateur peut modifier le tarif au back-office ; la modification est journalisée (qui, quand, ancien et nouveau montant) et ne s'applique qu'aux courses créées ensuite.
- La course garde le prix annoncé au moment de sa création, même si le tarif change ensuite.

### L1-PRC-02 — Codes promotionnels

- Module : pricing
- Agents : backend, backoffice, mobile
- Priorité : P1
- Validation humaine : oui
- Report : **après le 22 décembre, avant l'ouverture au public** (D2, 8 novembre 2026, ADR 0052)

En tant que passager, je veux saisir un code promotionnel à la commande afin de payer moins ma course (ADR 0013).

Critères d'acceptation
- Étant donné un administrateur, quand il crée un code promotionnel, alors il en fixe le code, le type de réduction (montant en FCFA entiers ou pourcentage), la valeur, la période de validité, le nombre d'usages total et le nombre d'usages par passager ; la création et chaque modification sont journalisées (qui, quand, avant, après).
- Étant donné un visiteur sans compte, quand il saisit un code promotionnel, alors le code est refusé avec un message en français invitant à se connecter ; le moment où l'app propose le champ est à voir avec `design` (ADR 0063, décision 9).
- Étant donné un code valide, quand le passager le saisit sur l'écran prix et paiement, alors la réduction et le montant dû s'affichent avant qu'il commande.
- Le prix annoncé reste le tarif en vigueur ; la réduction est portée à part sur la course (`discountXof`) ; le montant dû est le prix annoncé moins la réduction, en FCFA entiers, et n'est jamais négatif.
- La réduction est figée sur la course à sa création, même si le code est modifié ou expire ensuite.
- Étant donné un code inconnu, expiré, hors période, épuisé ou déjà utilisé le nombre de fois permis par ce passager, quand le passager le saisit, alors un message en français en donne la raison et la commande reste possible sans réduction.
- Étant donné deux passagers qui utilisent en même temps le dernier usage disponible d'un code, alors un seul obtient la réduction.
- Chaque usage est journalisé (code, passager, course, réduction accordée).
- Le montant dû sert au paiement en espèces (L1-PAY-01), au paiement Wave (L1-PAY-02), au reçu (L1-PAY-04) et au montant attendu de la remise de caisse (L1-DRV-02).
- Étant donné une app sans réseau, quand le passager saisit un code, alors l'app indique que le code ne peut pas être vérifié et n'affiche aucune réduction.

Questions ouvertes
- Codes à créer pour le lancement, valeurs de réduction, périodes et nombres d'usages : à fournir par le client.
- Règle d'arrondi d'une réduction en pourcentage en FCFA entiers : à fixer par le product owner.
- Réduction égale au prix (course gratuite) : autorisée ou non ; si oui, traitement du paiement et de la caisse à préciser.
- Un seul code par course, ou cumul possible.
- Usage décompté à la commande ou au paiement ; usage rendu ou non si la course est annulée.
- Code saisissable par l'opérateur (L1-RID-02) et sur une course hélée (L1-RID-03) : oui ou non.
- Format du code (longueur, majuscules et minuscules).

### L1-RID-01 — Commande depuis l'app passager

- Module : ride
- Agents : mobile, backend
- Priorité : P0
- Validation humaine : non

En tant que passager, je veux choisir ma destination, voir le prix et commander afin d'être pris en charge.

Critères d'acceptation
- Le départ est ma position, modifiable sur la carte ; la destination se choisit par repère, par épingle sur la carte ou par recherche dans les repères validés (D6, 8 novembre 2026 : pas de géocodeur au lot 1).
- Étant donné une saisie dans la recherche, quand le passager tape quelques lettres, alors l'app propose seulement des repères de la liste validée, avec pictogramme, sans adresse postale ni service tiers de recherche ; sans correspondance, elle propose l'épingle sur la carte.
- Étant donné une app sans réseau, quand le passager choisit un repère déjà chargé ou pose l'épingle, alors la liste des repères en cache reste utilisable ; la commande attend le réseau et n'est jamais envoyée en double (`Idempotency-Key`).
- Le parcours compte au plus 3 écrans (destination, prix et paiement, suivi).
- Le mode de paiement choisi sur l'écran prix et paiement est une intention : rien n'est débité à la commande (ADR 0009).
- La commande crée une course au statut `DEMANDEE`, puis `RECHERCHE`.
- Étant donné une épingle posée hors de la zone de service, quand le passager la valide, alors l'app refuse avant tout envoi, avec un message en clair, et propose de déplacer l'épingle ou de choisir un repère ; le cœur refuse aussi la création d'une course dont la destination est hors zone, avec une erreur en clair ; aucune course n'est créée avec un tarif hors zone (ADR 0061, point 4).
- Étant donné une app sans réseau, quand le passager pose une épingle, alors le contrôle de zone se fait sur la zone gardée en cache ; sans zone en cache, la commande attend le réseau.
- Estimation et repères sans compte (ADR 0063, décisions 7 à 10 ; contrat à faire évoluer par l'architecte) : étant donné un visiteur sans compte, alors il voit les repères et le prix d'une estimation ; la recherche de lieu (`searchPlaces`) lui est refusée et l'app lui propose un repère ou l'épingle ; l'estimation anonyme n'est pas enregistrée par le cœur (ni l'estimation, ni ses points, ni l'adresse IP, sauf compteur en mémoire de la limite de débit et journal d'accès du frontal, T9) et n'est pas reprise à la commande ; la limite de débit des routes ouvertes est un paramètre (valeurs proposées par l'équipe, soumises au titulaire, question 51) ; un visiteur qui dépasse la limite reçoit un message en français et peut réessayer plus tard.
- Étant donné un passager non connecté, quand il touche « Commander » après avoir vu le prix, alors la connexion s'ouvre (L1-ACC-01, ADR 0061, point 3), puis la commande part avec la même `Idempotency-Key`, une seule fois.
- Une seule course active par passager (ADR 0069, issue #413) : étant donné un passager qui a une course active (`DEMANDEE`, `RECHERCHE`, `DISPATCH_OPERATEUR`, `ACCEPTEE`, `SUR_PLACE`, `EN_COURSE` ou `TERMINEE` ; `TERMINEE` comprise par la réponse B du titulaire du 27 novembre 2026), quand il commande de nouveau avec une autre `Idempotency-Key`, alors `createPassengerRide` répond 409 et aucune course n'est créée (contrat d'API 3.15.0 : code `PASSENGER_RIDE_ALREADY_OPEN`, « course ouverte » ; garantie en base : dossier de conception, section 5).
- Étant donné une commande déjà créée, quand l'app la renvoie avec la même `Idempotency-Key`, alors la réponse d'origine est rejouée, sans 409 (ADR 0069).
- Étant donné un passager qui n'a aucune course active (ses courses sont `PAYEE` ou `ANNULEE`), quand il commande, alors la course est créée. Étant donné un passager dont la dernière course est `TERMINEE`, pas encore payée (espèces non encore saisies par le chauffeur, ou paiement mobile non réglé), quand il commande, alors `createPassengerRide` répond 409 et aucune course n'est créée, sans limite de durée tant que la course n'est pas payée ; une course à montant dû nul passe `PAYEE` dès la fin et ne bloque pas (réponse B du titulaire, 27 novembre 2026, qui remplace le critère de l'issue #413 sur ce point).
- Étant donné une course attribuée à un chauffeur, quand le chauffeur lit la course, reçoit une réponse de transition, une réponse rejouée ou un message WebSocket de la course, ou lit son journal (`listRideEvents`), alors ni `passenger.id` ni l'identifiant du compte passager (`actor.userId`) n'apparaissent ; le prénom reste visible comme le prévoit le registre T2 (ADR 0069 ; contrat d'API 3.15.0, section « Vue du chauffeur : identifiant du compte passager masqué », et `websocket.md`, section 3.4).

Questions ouvertes
- Une course `TERMINEE` non encore payée bloque-t-elle une nouvelle commande ? Réponse du titulaire, 27 novembre 2026 : B, oui ; elle compte comme course ouverte (ADR 0069 ; contrat d'API 3.15.0, question 62). Levée du blocage d'une course restée impayée : ADR 0072 (décision 3) et ADR 0075 (réponses 73 à 78 du 30 novembre 2026) : levée par `OPERATOR` ou `ADMIN`, course toujours `TERMINEE` avec une marque de levée, dette gardée, passager non informé pendant le pilote. Reste ouverte : la liste fermée des motifs, à fixer par le titulaire avant le contrat.
- Tranchée le 13 novembre 2026 (ADR 0061, point 4) : épingle posée hors de la zone de service : refus (voir les critères ci-dessus). Reste ouvert : la règle de l'opérateur (L1-RID-02) et du chauffeur (course hélée, L1-RID-03) pour une destination hors zone.

### L1-RID-02 — Commande saisie par l'opérateur

- Module : ride
- Agents : backoffice, backend
- Priorité : P0
- Validation humaine : non

En tant qu'opérateur, je veux créer une course pour un client qui appelle afin de servir les passagers sans smartphone.

Critères d'acceptation
- L'opérateur saisit le téléphone du client, le départ et la destination ; le tarif unique en vigueur s'affiche avant validation.
- La course suit le même cycle que depuis l'app ; le client reçoit les étapes clés par SMS.

### L1-RID-03 — Course hélée

- Module : ride
- Agents : mobile, backend
- Priorité : P0
- Validation humaine : oui (déclaration d'un paiement Wave par le chauffeur, ADR 0081 : la règle de la section « Points de contrôle humains » de `CLAUDE.md` classe tout paiement en `validation-humaine`)

En tant que chauffeur, je veux démarrer en un geste une course pour un passager qui m'arrête dans la rue afin qu'elle soit tracée et encaissée.

Critères d'acceptation
- Un bouton unique sur la tablette crée une course au statut `EN_COURSE`, origine « hélée », départ à la position actuelle.
- Le prix annoncé est le tarif unique en vigueur à la création de la course ; la destination est saisie pendant ou à la fin de la course, sans effet sur le prix.
- La course apparaît en direct au back-office.
- Paiement Wave par le QR fixe du marchand (ADR 0081, décision 1, qui complète l'ADR 0035, point 4) : étant donné une course hélée terminée dont le passager veut payer par Wave, quand il scanne le code QR Wave du compte marchand de Kanuuren et que le chauffeur voit le paiement à l'écran du passager, alors le chauffeur déclare « payé par Wave » sur la tablette ; la course passe à `PAYEE`, mode Wave, sur cette déclaration. Wave ne confirme pas ce paiement au cœur : ni notification ni signature pour ce mode.
- Étant donné une déclaration « payé par Wave » d'une course hélée, alors elle est journalisée (chauffeur auteur, véhicule, heure de la déclaration sur la tablette, heure de réception au serveur (toujours enregistrée ; elle diffère de l'heure de la tablette en cas de rejeu après coupure), montant, course, identifiant client unique) et apparaît au back-office pour le rapprochement avec le relevé Wave (L1-PAY-02).
- Étant donné une déclaration « payé par Wave », alors elle n'est acceptée que du chauffeur affecté à la course (rôle `DRIVER`, sa propre course) ; test d'API par rôle, tous les autres rôles sont refusés tant que la question des rôles n'est pas tranchée (ADR 0081, question 13).
- Étant donné une tablette sans réseau, quand le chauffeur déclare « payé par Wave », alors la déclaration est mise en file et rejouée au retour du réseau, sans doublon grâce à son identifiant client unique.
- Paiement d'une course hélée en deux parts, Wave et espèces : voir L1-PAY-01 (ADR 0081, décision 2).

Réglage « paiement Wave par QR fixe actif » (ADR 0089, toutes les courses ; contrat 3.26.0)
- Cœur : étant donné un déploiement qui ne configure pas le réglage, alors il est inactif. Il se change par la configuration du déploiement, sans écran.
- Cœur : étant donné le réglage inactif, quand le chauffeur déclare « payé par Wave » une course `TERMINEE`, alors la déclaration est refusée (`422 PAYMENT_PROVIDER_NOT_AVAILABLE`) et rien n'est enregistré : la course reste `TERMINEE`, un paiement Wave en ligne en attente n'est pas annulé, l'encaissement en espèces est accepté.
- Cœur : étant donné une déclaration enregistrée avant que le réglage devienne inactif, quand elle est rejouée avec la même clé, alors la réponse d'origine est rendue, sans second paiement. Les déclarations passées restent lisibles et inchangées.
- Cœur : le réglage, actif ou inactif, ne change rien au paiement Wave en ligne (L1-PAY-02).
- App chauffeur : étant donné un service dont le champ `waveQrPaymentEnabled` est absent ou `false`, quand une course est terminée, alors le bouton de paiement par Wave (QR fixe) n'est affiché sur aucun écran ; « Encaisser en espèces » reste affiché. Avec `true`, le bouton est affiché.
- App chauffeur : étant donné un bouton encore affiché alors que le réglage est devenu inactif, ou une déclaration gardée sur le téléphone et envoyée ensuite, quand le cœur la refuse, alors l'app dit que le paiement par Wave n'est pas disponible, ne présente pas la course comme payée et laisse l'encaissement en espèces possible. Elle n'invite pas à faire payer de nouveau un passager qui a déjà payé par Wave.

Questions ouvertes
- Ce que le chauffeur doit voir à l'écran du passager avant de déclarer (montant, heure, nom du marchand, référence), et saisie ou non d'une référence de transaction (ADR 0081, question 2).
- Correction d'une déclaration « payé par Wave » faite par erreur : possible ou non, jusqu'à quand, avec quelle trace (ADR 0081, question 10).
- Rôles autorisés à déclarer « payé par Wave » : seul le chauffeur de la course pendant son service, déclaration rejouée après la fermeture du service, opérateur ou administrateur si la tablette est en panne (ADR 0081, question 13).
- Reçu d'une course hélée sans compte passager (voir L1-PAY-04).
- Numéro, nom affiché et code QR du compte marchand : dépendent du compte Wave de Kanuuren (#12, action humaine en cours ; ADR 0081, question 12).
- Activation du réglage « paiement Wave par QR fixe actif » (ADR 0089) : qui la décide, et à quelles conditions au-delà de l'ouverture du compte marchand (ADR 0081, question 22). D'ici la réponse, le réglage reste à sa valeur par défaut, inactif, en production.
- Argent versé par le QR puis déclaration refusée parce que le réglage est inactif (ADR 0089) : sort de l'argent déjà versé, à trancher avant la première activation du réglage. D'ici la réponse, le réglage reste inactif en production.

## Dispatch et cycle de course

### L1-DSP-01 — Attribution automatique

- Module : dispatch
- Agents : backend, mobile
- Priorité : P0
- Validation humaine : non

En tant que passager, je veux qu'un chauffeur proche accepte ma course rapidement afin d'attendre peu.

Critères d'acceptation
- Les chauffeurs disponibles dans le rayon paramétré sont classés par temps d'arrivée OSRM.
- La course est proposée au premier ; sans réponse dans le délai paramétré, au suivant.
- Rayon, délai et nombre de tentatives sont des paramètres d'administration.
- Étant donné des paramètres d'attribution jamais saisis, quand une course entre en `RECHERCHE`, alors elle passe aussitôt en `DISPATCH_OPERATEUR` et apparaît dans « Demandes sans chauffeur », jusqu'à la première saisie des paramètres ; aucune course n'est invisible de l'opérateur (ADR 0063, décision 5, qui étend l'ADR 0039, point 2). La transition est journalisée avec l'auteur `SYSTEM`. Test automatique du cas ; après la première saisie, l'attribution automatique s'applique.

### L1-DSP-02 — Bascule en dispatch opérateur

- Module : dispatch
- Agents : backend, backoffice
- Priorité : P0
- Validation humaine : oui (décision du 1er novembre 2026, ADR 0039 : nom et lieux du client transmis au chauffeur, contrôle d'accès)

En tant qu'opérateur, je veux recevoir les courses sans chauffeur afin de les attribuer à la main ou de rappeler le client.

Critères d'acceptation
- Faute de candidat, la course passe au statut `DISPATCH_OPERATEUR` et apparaît dans « Demandes sans chauffeur ».
- Tant que L1-DSP-01 n'est pas livrée (ADR 0039) : étant donné un chauffeur disponible, quand une course entre en `RECHERCHE`, alors elle passe aussitôt en `DISPATCH_OPERATEUR` et apparaît dans « Demandes sans chauffeur ». La transition est journalisée avec l'auteur `SYSTEM`. La règle « faute de candidat » s'applique de nouveau avec L1-DSP-01.
- L'opérateur attribue la course à un chauffeur, ou l'annule en informant le passager.
- Le passager voit un message clair pendant l'attente.
- La note moyenne des chauffeurs n'est pas montrée à l'opérateur ni au support (ADR 0033, arbitrage du 31 octobre 2026) : la liste des chauffeurs proposée pour l'attribution n'affiche ni note ni classement par note, et la réponse de `listDrivers` ne contient pas `averageRating` pour les rôles `OPERATOR` et `SUPPORT` (test d'API pour chacun des deux rôles). La note n'entre pas dans l'attribution.

### L1-RID-04 — Suivi et cycle de vie de la course

- Module : ride
- Agents : backend, mobile, backoffice
- Priorité : P0
- Validation humaine : oui

En tant que passager, je veux suivre l'approche du chauffeur et les étapes de la course afin de savoir où j'en suis.

Critères d'acceptation
- Les statuts suivent le cycle du dossier (section 6) ; chaque transition est journalisée et poussée par WebSocket.
- Le passager voit la position du chauffeur, le temps d'arrivée estimé et les étapes Acceptée, Sur place, En course.
- L'annulation est possible jusqu'à la prise en charge, par le passager, le chauffeur ou l'opérateur.
- Le passager peut partager son trajet par lien SMS.
- Note du chauffeur (ADR 0033) : étant donné un chauffeur qui a reçu au moins 5 notes de passagers sur les 12 derniers mois glissants, quand le passager est sur un écran de suivi (Acceptée, Sur place, En course), alors la carte du chauffeur affiche sa note moyenne au format « 4,8 ★ » : une décimale, virgule, étoile ; une moyenne entière s'affiche « 5,0 ★ ».
- Étant donné un chauffeur qui a moins de 5 notes sur les 12 derniers mois glissants (notes plus anciennes non comptées), alors la carte du chauffeur affiche « Nouveau chauffeur » sur les trois écrans de suivi, sans moyenne.
- La moyenne, la fenêtre de 12 mois, le seuil et l'arrondi sont calculés par le serveur (`DriverSummary.averageRating`, `null` sous le seuil) ; l'app affiche la valeur reçue sans la recalculer ni l'arrondir. Ni le nombre de notes ni les commentaires ne sont envoyés au passager ; la note n'est renseignée ni dans les autres statuts, ni dans la vue du chauffeur, ni dans les vues du back-office (test d'API sur chaque vue).
- Libellé accessible : le lecteur d'écran annonce « Note moyenne 4,8 sur 5 » (l'étoile seule n'est pas lue), ou « Nouveau chauffeur » ; textes dans le fichier de traduction `fr` (ADR 0057).
- Étant donné une course qui passe à `TERMINEE`, alors le passager et le chauffeur voient le montant dû (prix annoncé moins la réduction éventuelle, L1-PRC-02) ; la course passe à `PAYEE` à l'encaissement en espèces (L1-PAY-01) ou à la confirmation du paiement mobile (L1-PAY-02).
- Une course terminée et non payée reste au statut `TERMINEE` (ADR 0009).
- Masquage de l'identifiant du compte passager dans les vues du chauffeur : voir L1-RID-01 et l'ADR 0069.
- Back-office, liste « Courses » (décision du product owner titulaire du 2 novembre 2026) : étant donné la liste ouverte, alors elle est relue automatiquement toutes les 30 secondes, comme « Demandes sans chauffeur », et à tout moment avec « Actualiser » ; la relecture est suspendue tant qu'un volet est ouvert, qu'une lecture est en cours ou que plusieurs pages sont affichées, et l'introduction de la page le dit. Quand le cœur publiera `/topic/fleet/rides` (`docs/api/websocket.md`, section 3.2), la liste passera aux mises à jour poussées, la relecture toutes les 30 secondes restant le repli pendant une coupure.
- Back-office, motif d'annulation (ADR 0046, décisions du product owner titulaire des 2 et 3 novembre 2026) : étant donné une course `ANNULEE`, quand l'opérateur, le gestionnaire de flotte ou le support ouvre sa vue de détail, alors le motif d'annulation (`Ride.cancellation.reason`) y est affiché. Comme sur l'écran de la PR #179 (`backoffice/README.md`), il est accompagné du rôle de l'auteur, du statut au moment de l'annulation (`fromStatus`, s'il est servi, ce champ n'étant pas requis au contrat) et de l'heure. Le motif est lu par `getRide`, dont les rôles au back-office sont l'opérateur (`OPERATOR`), le gestionnaire de flotte (`FLEET_MANAGER`) et le support (`SUPPORT`) ; le gestionnaire de flotte voit le motif (option A du 3 novembre 2026).

### L1-RID-05 — Anonymisation des courses à 12 mois

- Module : ride
- Agents : backend, backoffice, mobile, architecte, conformite, devops
- Priorité : P0 (avant toute donnée réelle, ADR 0061, décision 8)
- Validation humaine : oui (données personnelles)
- Issue : #322 ; PR #333 ; décisions 11 à 17, 19 et 20 de l'ADR 0063 ; modèle `docs/conception/anonymisation-courses.md`

En tant que titulaire de FIDJU, je veux que les données personnelles d'une course soient effacées 12 mois après sa création afin de tenir la promesse de la politique de confidentialité (§7) et de ne pas garder de trajets précis de clients (ADR 0061, décision 8).

Critères d'acceptation
- Étant donné une course créée depuis plus de 12 mois (durée `fidju.ride.anonymization.retention`, valeur `P12M`, point de départ : création de la course), quel que soit son statut, y compris non terminée ou `TERMINEE` impayée, quand la passe planifiée s'exécute, alors sont effacés : nom, numéro et langue du client, indication pour le chauffeur, libellés et repères de départ et d'arrivée, départ, arrivée, motif d'annulation (modèle §3.1 ; ADR 0063, décisions 11, 12, 15 et 16) ; `anonymizedAt` est renseigné ; `revision` augmente de 1, une seule fois.
- Les montants, statuts, paiements, service, chauffeur et véhicule ne changent pas : le montant attendu d'une remise de caisse et le nombre de courses en espèces restent les mêmes avant et après (modèle §3.3).
- L'anonymisation n'est pas une transition : aucune ligne n'est ajoutée à `ride_events`, aucun événement `RideStatusChanged` ni message STOMP n'est publié.
- Étant donné une course anonymisée, quand elle est relue (`getRide`, `listRides`, historique du passager, back-office), alors `Ride.pickup` et l'arrivée sont absents, `anonymizedAt` est présent (décisions 12 et 14), et aucun écran ne tombe en erreur ; aucune statistique de lieu n'est produite sur ces courses (décision 13).
- La course anonymisée reste pseudonymisée : les identifiants du chauffeur, du compte passager et des auteurs d'annulation et de transition subsistent ; elle reste une donnée personnelle jusqu'à sa suppression, et aucun texte ne la dit « anonyme » sans cette réserve.
- Étant donné une passe relancée après un arrêt, ou deux passes consécutives, alors une course n'est traitée qu'une fois et la seconde passe ne change ni la course ni sa révision ; une course verrouillée par une autre transaction (confirmation tardive d'un paiement) est reprise à la passe suivante, sans attente.
- L'anonymisation est irréversible : `anonymizedAt` ne revient jamais à nul et les colonnes effacées ne sont plus réécrites (garde en base).
- Étant donné une course anonymisée dont le paiement Wave est confirmé tardivement, alors elle peut passer de `TERMINEE` à `PAYEE` ; `sendRideReceiptSms` répond `422 RECEIPT_RECIPIENT_UNKNOWN` et l'envoi automatique du reçu se termine sans erreur ni rejeu (modèle §5.8).
- Le cœur refuse de démarrer si la durée dépasse 12 mois ou ne dépasse pas le maximum de `unpaidRideListingDays` (modèle §5.2).
- Contraintes adaptées par la migration (modèle §3.2 et §4) : `rides_operator_ck` (V11) est remplacée pour admettre l'anonymisation ; `pickup_point NOT NULL` (V10) est levée, faute de quoi l'effacement du départ échoue ; `rides_cancellation_ck` (V13), qui exige un motif pour une course `ANNULEE`, est adaptée pour que le motif d'annulation puisse être effacé (décisions 12 et 15).
- Activation unique (modèle §7) : la tâche planifiée n'est activée que lorsque tout le périmètre du §3.1 est couvert ; nom, numéro et lieux sont effacés par la même instruction. Aucune course n'est jamais marquée anonymisée avec un départ ou une arrivée précis (test) : l'anonymisation étant irréversible, une course marquée trop tôt garderait ses lieux pour toujours.
- Garde des réponses mémorisées (modèle §5.6) : le cœur refuse de démarrer si la durée de conservation d'une table de réponses mémorisées (`fidju.<module>.idempotent-responses.retention`) atteint celle de l'anonymisation ; un test au démarrage énumère toutes ces tables (`ride_idempotent_requests`, `payment_idempotent_requests`, `pricing_idempotent_requests`, `safety_idempotent_requests`, et toute table ajoutée ensuite).
- Journal : un message par passe, seulement si des courses ont été traitées (nombre et limite appliquée) ; jamais d'identifiant de course, de numéro, de nom, de point, de libellé ni de motif.
- Étant donné un échec d'un lot, alors il est journalisé sous une forme réduite (nom de la contrainte seulement), la passe suivante reprend ce lot, et un échec répété apparaît dans la supervision (`devops`).
- Étant donné la course anonymisée, quand la durée légale de conservation des pièces comptables est écoulée (paramètre ; valeur à préciser par un juriste, ADR 0063, décision 17), alors elle est supprimée, avec ses événements, ses paiements et ses remboursements, dans un même mouvement ; aucune valeur n'est fixée dans le code. La remise de caisse appartient au service entier (une remise par `shift_id`, ADR 0012, migration V23) : elle et son journal de validation ont leur propre échéance et ne sont supprimés qu'une fois la conservation de toutes les courses du service achevée (dernière échéance), non à celle de chaque course.
- Motif d'écart et commentaire de validation d'une remise (ADR 0063, décision 19) : ils ne sont pas effacés à 12 mois ; ils sont gardés avec les pièces comptables et supprimés avec elles (le commentaire de validation, porté par la remise du service, à la dernière échéance des courses du service). Les écrans de saisie (app chauffeur pour le motif d'écart, back-office pour le commentaire de validation) affichent : « N'écrivez ni le nom ni le numéro du client. »
- Étant donné une restauration de sauvegarde, alors les anonymisations intervenues depuis la sauvegarde sont rejouées (comme les suppressions de comptes, L1-ACC-03).
- Tests automatiques avec horloge simulée aux bornes (juste avant et juste après l'échéance), course hélée sans destination, course avec et sans repère, course non terminée, course `TERMINEE` impayée, lecture par rôle (opérateur, gestionnaire, support, passager), reprise après arrêt.

Réseau dégradé et erreurs
- Étant donné une app passager ou chauffeur qui garde en cache une course ensuite anonymisée, quand elle la relit au retour du réseau, alors elle affiche la course sans départ ni arrivée, sans erreur ni écran vide.
- Étant donné un lot qui échoue, alors aucune course du lot n'est à moitié anonymisée (une transaction par lot) et la lecture des courses continue de fonctionner.

Conditions préalables, avant toute donnée réelle (modèle §5.7)
- Purge des positions à 3 mois (ADR 0022, module `tracking`) et purge des estimations de prix (ADR 0035, module `pricing`) : pull requests séparées, fusionnées avant toute donnée réelle. Sans elles, les décisions 12 et 13 sont contournées.
- Réglage du journal du serveur PostgreSQL (`devops`, modèle §2.4).

Questions ouvertes
- Durée légale de conservation des pièces comptables (repère indicatif de la conformité : dix ans, à confirmer par un juriste) : décision 17 de l'ADR 0063.

## Paiement

### L1-PAY-01 — Paiement en espèces

- Module : payment
- Agents : backend, mobile
- Priorité : P0
- Validation humaine : oui

En tant que chauffeur, je veux enregistrer l'encaissement en espèces afin que la course passe au statut payé.

Critères d'acceptation
- Étant donné une course au statut `TERMINEE`, quand le chauffeur encaisse en espèces, alors la tablette lui propose le montant dû (prix annoncé moins la réduction éventuelle, L1-PRC-02) ; il confirme le montant encaissé et un écart avec le montant dû exige un motif.
- Étant donné un encaissement confirmé, alors la course passe au statut `PAYEE`, mode espèces, et compte dans le montant attendu de la remise de caisse du service (L1-DRV-02).
- Étant donné une course dont le paiement Wave a échoué, a été abandonné ou n'a pas abouti dans le délai paramétré, quand le chauffeur appuie sur « Encaisser en espèces », alors l'encaissement suit les mêmes règles (L1-PAY-02, ADR 0009).
- Étant donné une tablette sans réseau, quand le chauffeur confirme l'encaissement, alors il est mis en file et rejoué au retour du réseau, sans doublon grâce à son identifiant client unique.
- Lecture du motif d'écart hors de la vue de caisse (réserve R1 de la conformité, ADR 0063, décision 18) : étant donné un gestionnaire de flotte ou un administrateur qui lit un motif d'écart ailleurs que dans les encaissements d'une remise (`getPayment`, `listRidePayments`, `lastPayment` de `listUnpaidRides`, ouvertes au gestionnaire de flotte et à l'administrateur ; `getRide` ne rend pas le motif d'écart), alors une trace d'accès est enregistrée comme pour la vue de caisse : identifiants seuls (qui, quelle course ou remise, quand), jamais le motif ; une ligne par lecture réussie ; lecture refusée en 5xx si la trace ne peut pas s'écrire ; conservation 3 mois, puis purge (ADR 0046 et 0048). Test automatique de chacune de ces trois routes. Le chauffeur auteur qui lit son propre motif n'est pas tracé. Une réponse de liste est tracée par une ligne si elle rend au moins un motif non nul, avec les identifiants des paiements concernés (grain à confirmer par l'architecte).

Paiement en deux parts, Wave et espèces (ADR 0081, décisions 2 à 4, toutes les courses : app, opérateur, hélées)
- Étant donné une course `TERMINEE` dont le passager veut payer une part en Wave et le solde en espèces, quand le chauffeur saisit la part Wave, que le passager la paie par Wave, puis que le chauffeur encaisse le solde en espèces, alors la course a deux paiements réussis (la part Wave, puis le solde en espèces). Le passage à `PAYEE`, notamment avec un solde en espèces inférieur au solde dû et un motif, est la question 14 de l'ADR 0081 : à trancher.
- Étant donné une course avec un paiement Wave réussi pour une part, quand le chauffeur appuie sur « Encaisser en espèces », alors la tablette propose le solde (montant dû moins les parts déjà payées) ; l'écart et son motif (premier critère) s'apprécient sur le total des paiements de la course. Un paiement réussi pour une part n'est pas un double paiement (`PAYMENT_ALREADY_COMPLETED` ne s'applique qu'à une course `PAYEE`) ; le contrat est à adapter par l'architecte.
- Étant donné une course payée en deux parts, alors seule la part espèces compte dans le montant attendu de la remise de caisse (L1-DRV-02). La part Wave n'y entre pas.
- Étant donné une tablette sans réseau, quand le chauffeur confirme le solde en espèces ou la part Wave, alors l'opération est mise en file et rejouée sans doublon, comme pour un encaissement en espèces seul.

Questions ouvertes
- Trop-perçu en espèces (montant encaissé supérieur au montant dû) : accepté ou refusé, et affichage sur la tablette et sur le reçu (ADR 0023). À trancher par le product owner. Avec le paiement en deux parts, la question porte sur la somme des paiements de la course (ADR 0081, question 6).
- Paiement en deux parts (ADR 0081, questions 1, 3 et 5) : moment de la saisie de la part Wave par le chauffeur ; solde en espèces inférieur au solde dû avec motif (question 14) ; bornes de la part Wave (question 15) ; solde en espèces avant la confirmation d'une part Wave en ligne (question 16) ; ce qui se passe si le passager ne paie pas la part Wave déclarée ; sort de la course si la part Wave déclarée n'apparaît pas au relevé Wave ; part Wave d'une course de l'app payée par le paiement en ligne puis solde en espèces (qui fixe le montant de la session Wave). À trancher par le product owner.

### L1-PAY-02 — Paiement Wave après la course

- Module : payment
- Agents : backend, mobile, backoffice, conformite
- Priorité : P0
- Validation humaine : oui

En tant que passager, je veux payer ma course avec Wave depuis l'application une fois arrivé afin de ne pas manipuler d'espèces (ADR 0009).

Critères d'acceptation
- Étant donné un passager qui commande, quand il choisit Wave, alors c'est une intention de paiement : rien n'est débité à la commande.
- Étant donné une course avec Wave choisi, quand elle passe au statut `TERMINEE`, alors l'app passager affiche le montant dû (prix annoncé moins la réduction éventuelle) et propose de valider le paiement Wave ; la tablette affiche « Paiement Wave en attente » avec le bouton « Encaisser en espèces ».
- Étant donné un paiement validé par le passager, quand la notification serveur de Wave confirme le paiement du montant dû, alors la course passe au statut `PAYEE`, mode Wave ; l'app et la tablette l'affichent en direct.
- La notification serveur de Wave est vérifiée (signature) et traitée une seule fois, même reçue plusieurs fois ; une notification dont le montant diffère du montant dû ne fait pas passer la course à `PAYEE` et est journalisée.
- Étant donné un paiement refusé, abandonné par le passager ou sans confirmation dans le délai paramétré, alors l'app invite le passager à payer en espèces au chauffeur et la tablette propose l'encaissement en espèces (L1-PAY-01).
- Étant donné une course terminée et non payée, alors elle reste au statut `TERMINEE` et apparaît au back-office dans la liste « Courses non payées » (date, véhicule, chauffeur, montant dû, mode choisi, état du dernier paiement) ; elle en sort quand elle passe à `PAYEE`.
- Le départ et l'arrivée de la course restent dans la liste (décision du 13 novembre 2026, ADR 0061, point 7 : option A, état actuel de `listUnpaidRides` ; l'option B de la conformité, retirer les positions précises, n'est pas retenue). Contenu : date, véhicule, chauffeur, nom et numéro du client d'une course opérateur, départ et arrivée précis, montant dû, mode, dernier paiement. Les rôles qui voient la liste restent l'opérateur, le gestionnaire de flotte, le support et l'administrateur (réponse du 12 novembre 2026 sur la PR #269, consignée par l'ADR 0061) ; risque d'exposition accepté par le titulaire.
- Étant donné une course toujours impayée 90 jours après sa fin, alors elle sort de la liste « Courses non payées » et n'est plus relancée ; elle reste dans l'historique des courses jusqu'à l'anonymisation à 12 mois après la création de la course (#322, ADR 0063, décisions 11 à 17 : effacement du nom, du numéro et de la langue du client, de l'indication pour le chauffeur, des libellés et repères, du départ, de l'arrivée et du motif d'annulation selon `docs/conception/anonymisation-courses.md` §3.1 ; la course reste pseudonymisée, donc une donnée personnelle ; `anonymizedAt` renseigné ; conditions préalables : purge des positions à 3 mois, ADR 0022, et des estimations, ADR 0035). La durée est un paramètre d'administration, valeur 90 jours (décision du 13 novembre 2026, ADR 0061, point 9).
- Étant donné un service dont une course a un paiement Wave en attente (de la fin de la course jusqu'à l'échéance du délai, non réglé), alors ce service ne peut pas être fermé (L1-DRV-01) ; une fois le paiement refusé, abandonné ou le délai écoulé, la course entre dans « Courses non payées » et le service peut être fermé.
- Étant donné une course déjà payée en espèces, quand une notification Wave de paiement réussi arrive ensuite, alors le paiement Wave est enregistré et la course est signalée au back-office pour remboursement (L1-PAY-03) ; elle n'est jamais ignorée.
- Étant donné une tablette sans réseau pendant l'attente, alors elle garde l'affichage « Paiement Wave en attente » et l'encaissement en espèces reste possible, mis en file (L1-PAY-01).
- Le délai d'attente du paiement est un paramètre d'administration ; aucune valeur n'est fixée dans le code.
- Le paiement se fait en environnement de test Wave jusqu'à validation humaine du passage en production.
- Aucune donnée de compte Wave n'est stockée ; seule la référence de transaction.
- Paiement d'une part en Wave (ADR 0081, décision 2 ; toutes les courses) : étant donné une course dont le passager paie une part en Wave et le solde en espèces (L1-PAY-01), quand la part Wave est payée, alors elle est enregistrée comme un paiement de la course ; la course reste `TERMINEE` tant que le solde en espèces n'est pas encaissé (règle de passage à `PAYEE` avec un solde inférieur au solde dû : question 14 de l'ADR 0081). La vérification du montant par la notification serveur porte sur la part Wave attendue, non sur le montant dû entier ; le contrat est à adapter par l'architecte.
- Rapprochement des déclarations « payé par Wave » (ADR 0081, décision 1 ; course hélée, L1-RID-03) : le back-office liste les courses payées par déclaration du chauffeur (date, véhicule, chauffeur, montant, course) pour les comparer au relevé Wave du compte marchand ; la liste distingue une déclaration d'un paiement confirmé par Wave. Les courses payées en deux parts y figurent pour leur part Wave. Test d'API par rôle ; les rôles autorisés sont à fixer (voir questions ouvertes).
- Une course hélée passe à `PAYEE` sur la déclaration du chauffeur, sans attendre de confirmation de Wave ; le sort d'une déclaration absente du relevé est la question 3 de l'ADR 0081. Risques connus : voir l'ADR 0081, « Risques relevés ».
- « Courses non payées » : une course dont seule la part Wave est payée reste `TERMINEE` et y figure, avec le montant déjà payé.

Questions ouvertes
- Délai d'attente du paiement Wave avant repli en espèces : valeur à fixer par le product owner.
- Courses hélées : tranché le 31 octobre 2026 (ADR 0035), espèces et Wave dès le lot 1 ; moyen tranché le 6 décembre 2026 (ADR 0081, décision 1) : le QR fixe du marchand, avec déclaration du chauffeur (L1-RID-03). Le paiement Wave en ligne de cette story reste celui des courses de l'app.
- QR fixe aussi pour les courses de l'app et de l'opérateur, ou seulement pour les courses hélées (ADR 0081, question 4). Le titulaire a répondu pour la course hélée seulement.
- Rapprochement avec le relevé Wave (ADR 0081, question 3) : qui le fait, à quelle fréquence, et ce que devient une course dont la part Wave déclarée n'apparaît pas au relevé.
- Lien avec la question du double paiement notée dans #268 : un paiement Wave après un encaissement en espèces est-il un double paiement ou une part d'un paiement en deux parts (ADR 0081, question 8) ? Le critère « course déjà payée en espèces » ci-dessus vaut pour une course `PAYEE`.
- Fin de service avec une part Wave en ligne en attente (ADR 0061, décision 6, ADR 0081, question 11) : même règle ou non.
- Rôles qui voient la liste de rapprochement des déclarations « payé par Wave » : à fixer par le product owner.
- Autres questions de l'ADR 0081 qui touchent cette story : données du payeur au rapprochement (question 17), durée de conservation de la trace et du résultat du rapprochement (18, lien #322), contrôle de l'autocollant QR (19), rapprochement automatique si l'API marchande le permet (20, L0-H3, #12), course de l'app payée en partie qui reste `TERMINEE` et bloque une nouvelle commande (21, ADR 0071 décision 1, ADR 0075 décision 3), rapprochement comme condition de mise en service du mode (22), imputation d'un manque au chauffeur salarié, avis d'un juriste avant toute retenue (23).
- Courses saisies par l'opérateur : paiement Wave possible ou espèces seulement. Proposition : espèces seulement au lot 1. À confirmer.
- Passager sans réseau à l'arrivée : peut-il payer plus tard depuis « Mes courses », ou le repli en espèces est-il systématique.
- Annulation de la demande de paiement Wave quand le chauffeur encaisse en espèces : possible ou non selon l'API marchande Wave (L0-H3).

### L1-PAY-03 — Remboursement d'une course

- Module : payment
- Agents : backend, backoffice, conformite
- Priorité : P1
- Validation humaine : oui
- Report : **après le 22 décembre, avant l'ouverture au public** (D2, 8 novembre 2026, ADR 0052) ; pendant le pilote, remboursement hors plateforme noté par le support

En tant qu'agent du support ou administrateur, je veux rembourser une course payée afin de corriger une erreur d'encaissement ou de régler une réclamation (ADR 0013).

Critères d'acceptation
- Étant donné une course au statut `PAYEE`, quand un utilisateur du rôle support ou administrateur la rembourse, alors un motif est obligatoire et le montant remboursé ne dépasse pas le montant payé ; tout autre rôle reçoit un refus.
- Étant donné une course payée par Wave, quand l'API marchande Wave permet le remboursement, alors le remboursement lui est demandé et il est marqué effectué à la confirmation de Wave, avec la référence de transaction.
- Étant donné un remboursement Wave refusé, alors il est marqué en échec avec la cause ; sans réponse : à vérifier, avec la cause, réservation gardée ; une nouvelle tentative ne rembourse jamais deux fois (identifiant unique de la demande).
- Étant donné une course payée par Wave, quand l'API marchande ne permet pas le remboursement, alors le remboursement est fait hors plateforme et tracé à la main (qui, quand, moyen, référence ou commentaire).
- Étant donné une course payée en espèces, alors le remboursement est manuel et tracé (qui, quand, montant, commentaire).
- La course garde son statut `PAYEE` ; le remboursement apparaît dans son historique et sur son reçu (L1-PAY-04).
- Chaque remboursement entre au journal d'audit (qui, quand, course, montant, motif, mode, résultat).
- Les remboursements Wave se font en environnement de test jusqu'à validation humaine du passage en production.

Questions ouvertes
- Remboursement par l'API marchande Wave : possible ou non, à confirmer avec la documentation Wave (L0-H3).
- Remboursement partiel autorisé ou remboursement total seulement.
- Plafond ou double validation au-delà d'un montant : souhaité ou non.
- Information du passager (SMS ou notification) au remboursement.
- Remboursement en espèces : qui remet l'argent au passager, et effet sur la caisse du service (L1-DRV-02).
- Délai maximal après la course pour rembourser.

Décision du product owner titulaire du 29 décembre 2026 (choix 143 A, PR #860) : le critère « refusé ou sans réponse » suit le contrat d'API ; un remboursement Wave sans réponse n'est pas marqué en échec mais « à vérifier », avec la cause, et garde sa réservation. Il en sort par une notification de Wave ou par la réponse de Wave à la même demande, renvoyée par le cœur sur la même session (choix 139 B, même PR).

### L1-PAY-04 — Reçu de paiement

- Module : payment
- Agents : backend, mobile, backoffice
- Priorité : P1
- Validation humaine : oui

En tant que passager, je veux retrouver le reçu de ma course afin de garder une preuve de paiement (ADR 0013).

Critères d'acceptation
- Étant donné une course passée au statut `PAYEE`, quand le passager ouvre « Mes courses », alors il retrouve son reçu : date et heure (fuseau `Africa/Dakar`), départ, arrivée, prix annoncé, réduction, montant payé, mode de paiement, référence de transaction pour un paiement mobile.
- Étant donné un reçu affiché, quand le passager demande l'envoi par SMS, alors le reçu part par SMS à son numéro, en français.
- Étant donné une course saisie par l'opérateur (L1-RID-02), quand elle passe à `PAYEE`, alors le reçu part par SMS au numéro saisi par l'opérateur.
- Étant donné une course remboursée (L1-PAY-03), alors le reçu indique le remboursement (date, montant).
- Étant donné un paiement en espèces dont le montant payé diffère du montant dû, alors le reçu ajoute une ligne « Montant dû ». Aucun libellé n'y suggère un solde à payer, et le motif de l'écart n'est pas montré au passager. Sans écart, le reçu n'a pas de ligne « Montant dû » (ADR 0023).
- Le reçu ne contient aucune donnée de compte Wave ; seule la référence de transaction.
- Étant donné une course payée en deux parts, Wave et espèces (ADR 0081, décisions 2 et 5), alors le reçu présente les deux parts : lecture de l'équipe (une ligne par part avec son mode et le montant payé au total), à confirmer par le titulaire (ADR 0081, question 7). Aucun libellé ne suggère un solde à payer (ADR 0023). Une part Wave déclarée par le chauffeur (QR fixe, L1-RID-03) n'a pas de référence de transaction de Wave : le reçu n'en affiche pas.
- Étant donné une app sans réseau, quand le passager demande le reçu par SMS, alors la demande est mise en file et envoyée au retour du réseau, sans doublon ; un reçu déjà chargé reste consultable.
- Le faux fournisseur n'existe qu'en développement ; en recette, les SMS passent par le fournisseur réel, limités à la liste fermée de numéros de test (ADR 0062, point 4).

Questions ouvertes
- Mentions obligatoires du reçu (raison sociale, NINEA de l'exploitant) et numérotation des reçus : à fixer avec le client.
- Course hélée sans compte passager : reçu par SMS sur un numéro saisi par le chauffeur, ou pas de reçu. Question rouverte par le paiement par QR fixe (ADR 0081, question 7) : le passager qui a payé par Wave n'a aucune preuve de Wave du côté de Kanuuren.
- Présentation exacte du reçu à deux parts (ordre des lignes, libellés) : à fixer avec l'agent `design` après le contrat.
- Limite de renvois du reçu par SMS pour une même course.

## Chauffeurs et caisse

### L1-DRV-02 — Remise de caisse

- Module : driver
- Agents : backend, backoffice
- Priorité : P0
- Validation humaine : oui

En tant que gestionnaire, je veux valider la remise des espèces en fin de service afin de contrôler les recettes (ADR 0012).

Critères d'acceptation
- Étant donné un service qui se ferme (L1-DRV-01), alors le système crée automatiquement sa remise de caisse, à valider ; ni le chauffeur ni le gestionnaire ne créent une remise à la main.
- Le montant attendu est la somme des courses du service payées en espèces, chacune à son prix annoncé moins la réduction éventuelle (L1-PRC-02). Les courses terminées et non payées n'y entrent pas ; elles restent dans « Courses non payées » (L1-PAY-02).
- Course payée en deux parts, Wave et espèces (ADR 0081, décision 4) : seule la part espèces entre dans le montant attendu ; la part Wave, qu'elle soit payée en ligne ou déclarée par le chauffeur (QR fixe, L1-RID-03), n'y entre pas. Étant donné une course de 500 FCFA payée 200 FCFA en Wave et 300 FCFA en espèces, alors la remise attend 300 FCFA pour cette course. Test automatique du cas. La remise liste les courses du service payées en espèces, y compris en partie, avec la part espèces de chacune.
- Une course payée entièrement en Wave, en ligne ou par déclaration du chauffeur, n'entre pas dans la remise.
- Étant donné une remise à valider, quand le gestionnaire l'ouvre, alors il voit le service, le chauffeur, le véhicule, les courses payées en espèces, le montant attendu et les écarts déclarés à l'encaissement avec leur motif (L1-PAY-01).
- Étant donné une remise à valider, quand le gestionnaire saisit le montant remis en FCFA entiers, alors l'écart (montant remis moins montant attendu) est calculé ; un écart non nul exige un commentaire avant validation.
- La validation est journalisée (qui, quand, montant attendu, montant remis, écart, commentaire).
- Le back-office liste les remises à valider.
- Motif d'écart (ADR 0046, arbitrage de la question 40 du 6 novembre 2026) : le motif d'écart saisi par le chauffeur à l'encaissement (`Payment.discrepancyReason`, 500 caractères au plus) n'est rendu qu'au chauffeur auteur de l'encaissement, au gestionnaire de flotte et à l'administrateur. Il est absent pour le passager, l'opérateur et le support, ainsi que des messages du sujet de la course (test d'API par rôle et test des messages).
- Trace d'accès (ADR 0046, décision du 6 novembre 2026) : étant donné un gestionnaire de flotte ou un administrateur, quand il consulte les encaissements et les motifs d'écart d'une remise (`listCashHandoverPayments`), alors une trace d'accès est enregistrée avec les seuls identifiants (qui a consulté, quelle remise, quand) ; elle ne recopie jamais le motif.
- La trace d'accès est conservée 3 mois, puis purgée (ADR 0046).
- Échec d'écriture de la trace (ADR 0048, Q42 = A) : la lecture est refusée par une erreur 5xx ; aucun encaissement ni motif n'est servi sans trace.
- Granularité de la trace (ADR 0048, Q43 = A) : une ligne de trace par page lue (réponse 200).
- Extension (ADR 0063, décision 18) : ces règles s'appliquent aussi aux lectures du motif d'écart hors de `listCashHandoverPayments` (voir L1-PAY-01).

Questions ouvertes
- Remise et part Wave déclarée par le chauffeur (ADR 0081, question 3) : si une part Wave déclarée n'apparaît pas au relevé Wave, le manque est-il porté sur la remise de caisse ou traité à part. Aucune règle n'est fixée ; la remise ne compte que la part espèces.
- ~~Durée de conservation des corps de réponse mémorisés (`payment_idempotent_requests.response_body`)~~ : levée par l'ADR 0047, point 6 (30 jours, puis suppression).
- Correction d'une remise après validation : interdite, ou possible par l'administrateur avec journalisation.
- Remboursement en espèces (L1-PAY-03) d'une course déjà comptée dans une remise validée : effet sur la caisse à préciser.

### L1-DRV-03 — Dossier chauffeur

- Module : driver
- Agents : backend, backoffice, conformite
- Priorité : P1
- Validation humaine : oui

En tant que gestionnaire, je veux enregistrer les pièces de chaque chauffeur afin de vérifier qu'il est en règle pour conduire (ADR 0013).

Critères d'acceptation
- Étant donné un chauffeur, quand le gestionnaire complète son dossier, alors il enregistre la pièce d'identité, le permis avec sa date d'expiration et une photo.
- Étant donné un permis dont l'expiration approche, quand le délai d'anticipation paramétré est atteint, alors une alerte apparaît au back-office avec le chauffeur et la date d'expiration.
- L'accès au dossier est limité aux rôles autorisés ; tout autre rôle reçoit un refus.
- Chaque consultation, ajout, remplacement ou suppression d'une pièce est journalisé (qui, quand, quelle pièce).
- Les fichiers sont stockés chiffrés et ne sont jamais accessibles par un lien public.
- Étant donné un envoi de fichier interrompu par le réseau, alors aucune pièce partielle n'est enregistrée et le gestionnaire est invité à recommencer.

Questions ouvertes
- Rôles autorisés à consulter le dossier : proposition, gestionnaire et administrateur. À confirmer avec la conformité.
- Délai d'anticipation de l'alerte d'expiration du permis : valeur à fixer.
- Permis expiré : prise de service bloquée ou seulement signalée.
- Formats et taille maximale des fichiers.
- Durée de conservation du dossier après le départ d'un chauffeur : à fixer avec la conformité (registre des traitements, L0-07).
- Photo du chauffeur montrée au passager pendant la course : oui ou non.

### L1-DRV-04 — Planning des services

- Module : driver
- Agents : backend, backoffice, mobile
- Priorité : P1
- Validation humaine : non

En tant que gestionnaire, je veux planifier les services des chauffeurs afin d'organiser la présence des tricycles (ADR 0013).

Critères d'acceptation
- Étant donné un gestionnaire, quand il crée un créneau, alors il choisit le chauffeur, le véhicule, le début et la fin ; il peut modifier ou supprimer un créneau à venir.
- Étant donné un créneau qui chevauche un autre créneau du même chauffeur ou du même véhicule, quand le gestionnaire l'enregistre, alors l'enregistrement est refusé avec un message.
- Étant donné un chauffeur connecté sur la tablette, alors il voit son planning ; sans réseau, la tablette affiche la dernière version reçue avec sa date de mise à jour.
- Étant donné un chauffeur qui ouvre un service sans créneau correspondant (autre véhicule, autre horaire au-delà de la tolérance paramétrée, ou aucun créneau), quand il valide, alors le service s'ouvre et le gestionnaire est averti au back-office de la prise de service hors planning.
- Chaque création, modification ou suppression de créneau est journalisée (qui, quand, avant, après).

Questions ouvertes
- Tolérance entre l'heure prévue et l'heure réelle de prise de service : valeur à fixer.
- Horizon du planning visible sur la tablette.
- Information du chauffeur quand son planning change.
- Créneau planifié en dehors des heures d'ouverture (ADR 0011) ou sur un véhicule au statut `MAINTENANCE` (L1-FLT-02) : refusé ou signalé.

## Sécurité

### L1-SAF-01 — Bouton d'alerte

- Module : safety
- Agents : mobile, backend, backoffice
- Priorité : P0
- Validation humaine : oui (positions GPS du passager et du chauffeur transmises avec l'alerte ; arbitrage du product owner du 25 octobre 2026)

En tant que passager ou chauffeur, je veux déclencher une alerte pendant une course afin d'obtenir de l'aide.

Critères d'acceptation
- Le passager peut déclencher l'alerte dans les états `ACCEPTEE`, `SUR_PLACE` et `EN_COURSE` (ADR 0024). Le chauffeur peut la déclencher pendant la course.
- L'alerte demande une confirmation pour éviter les déclenchements accidentels.
- L'opérateur la reçoit immédiatement avec la course, les personnes et la position ; un SMS part si le back-office n'accuse pas réception.

Note de contrat (3.16.0, issue #291) : tant que les paramètres d'escalade n'ont jamais été saisis, `getSafetySettings` répond `404 SAFETY_SETTINGS_NOT_SET` ; la règle d'envoi du SMS dans ce cas reste à décider par le product owner titulaire (question ouverte 65 de `docs/api/README.md`), comme le plafond du nombre de numéros (question 66) et le sort d'une alerte en attente quand les paramètres changent (question 67).

### L1-SAF-02 — Notation mutuelle

- Module : safety
- Agents : mobile, backend
- Priorité : P1
- Validation humaine : oui (évaluation d'un salarié, commentaires libres sur des personnes, note montrée aux passagers ; règle de `CLAUDE.md` sur les données personnelles, réserve R106 de l'avis de conformité sur l'ADR 0033)

En tant que passager, je veux noter la course afin de signaler un problème ou une bonne expérience.

Critères d'acceptation
- Note de 1 à 5 et commentaire facultatif après la course ; le chauffeur peut aussi signaler un passager.
- Note moyenne montrée au passager (ADR 0033, affichage dans L1-RID-04) : le serveur ne compte que les notes données au chauffeur par les passagers et enregistrées pendant les 12 mois glissants qui précèdent la lecture. Tests aux bornes : 4 notes dans la fenêtre donnent `null` ; 5 notes donnent la moyenne ; une note enregistrée il y a plus de 12 mois n'est pas comptée.
- Arrondi côté serveur au dixième le plus proche, la moitié vers le haut, en nombres entiers : avec `n` notes de somme `s`, la note vaut ⌊(20 × s + n) / (2 × n)⌋ dixièmes, sans aucun calcul en virgule flottante. Tests unitaires : 20 notes de total 87 (moyenne 4,35) donnent 4,4 ; 20 notes de total 93 (4,65) donnent 4,7 ; 8 notes de total 38 (4,75) donnent 4,8 ; 5 notes de total 25 donnent 5,0. La valeur renvoyée par l'API est exactement `4.4`, `4.7`, `4.8` ou `5.0`.
- `DriverRatingProvider` (`safety`) renvoie, pour un chauffeur et une fenêtre donnée, le nombre de notes et leur somme, deux entiers ; `driver` applique la fenêtre, le seuil et l'arrondi (`docs/conception/evenements-modules.md`). Aucune note individuelle ni aucun commentaire ne sort du module `safety` par ce chemin.
- Note vue par le chauffeur (arbitrage du 31 octobre 2026, `UserProfile.averageRating`) : même règle que celle du passager, recalculée une fois par nuit. Étant donné un chauffeur dont la note du jour est calculée, quand il reçoit une nouvelle note dans la journée, alors sa note sur la tablette ne change pas avant le passage de minuit (`Africa/Dakar`), et elle en tient compte après (test avec horloge simulée). Rien n'est enregistré par course.
- Note vue au back-office (arbitrage du 31 octobre 2026, `Driver.averageRating` de `listDrivers`) : même calcul que celle du passager, renvoyée au gestionnaire de flotte et à l'administrateur seulement ; absente pour l'opérateur et le support (test d'API pour chacun des quatre rôles). Elle ne sert pas à l'attribution des courses.
- Une note, un commentaire ou un signalement est horodaté par le serveur à sa réception, jamais par l'appareil ; une note rejouée avec la même clé d'idempotence n'est comptée qu'une fois par le cœur. L'app passager ne met pas la note en file hors ligne (ADR 0088, décision 2).
- Conservation : notes et commentaires 12 mois après leur enregistrement (politique de confidentialité publiée, PR #92) ; signalements 12 mois après leur dépôt (arbitrage du 31 octobre 2026). Test de purge avec horloge simulée : au passage de minuit, une note enregistrée plus de 12 mois avant est supprimée avec son commentaire, une note enregistrée moins de 12 mois avant est gardée et reste comptée dans la moyenne ; un signalement déposé plus de 12 mois avant est supprimé, un signalement plus récent est gardé.
- Le cœur refuse de démarrer si le seuil est inférieur à 1 ou si la fenêtre de calcul dépasse la durée de conservation des notes (test de démarrage).

### L1-SEC-01 — Tests automatiques des refus

- Module : transverse (cœur : rôles, données d'autrui, connexion et paiement)
- Agents : securite, backend, qa, conformite
- Priorité : rang 2 (issue #805), avec ce qui bloque la recette
- Validation humaine : oui

En tant que product owner, je veux que des tests automatiques prouvent que FIDJU refuse les accès et les actions interdits, afin de ne pas découvrir ces défauts pendant le pilote.

Décision écrite du product owner titulaire, 2 janvier 2027, 18 h 02 UTC : « oui », à l'ajout de ces tests au lot 1. Le test d'intrusion par un professionnel reste une étape séparée, avant l'ouverture au public (#921).

Déjà en place (relevé sur `main`, à ne pas refaire)
- `ApiRoutesDeclareRolesTests` et les annotations de rôle des contrôleurs ; tests de jeton, d'émetteur et de limites anonymes dans `account/security` ; accès WebSocket (`StompAccessInterceptor*Tests`) ; `WaveSignatureVerifierTests` ; limite du lien de partage ; nombreux refus `401` et `403` dans les tests de chaque module ; masquages dans `tests/e2e` (G2-9.2, G2-9.4).

À livrer, en trois petites parties
1. **Inventaire et matrice** (`securite`, `backend`) : pour chaque route du contrat, rôles admis et refusés, et règle de propriété (« sa course », « son service »), avec le test qui la prouve ou « manquant ». Un test générique appelle chaque route avec chaque rôle et sans jeton, et compare au contrat : une route ajoutée sans règle fait échouer la CI.
2. **Données d'autrui** (`backend`) : pour chaque route qui prend un identifiant, un passager ou un chauffeur vise l'objet d'un autre ; réponse attendue du contrat (`403` ou `404`), sans donnée dans le corps ni dans les journaux. Mêmes contrôles pour les abonnements WebSocket.
3. **Connexion et paiement** (`backend`, `qa`) : codes de connexion essayés en série, code déjà utilisé ou expiré ; notification Wave sans signature, mal signée, trop ancienne, rejouée, ou d'un autre montant ; jeton expiré, d'un autre émetteur ou d'un compte désactivé ; téléphone révoqué ; une même clé d'idempotence reprise par un autre compte.

Critères d'acceptation
- Chaque route du contrat servie par le cœur a au moins un refus prouvé, ou une ligne « publique par décision » avec sa référence.
- Les tests tournent sur la base et la pile jetables de la CI, avec des comptes fictifs : jamais contre la recette ni contre un tiers.
- Ils sont rejoués à chaque modification du cœur.
- La story est ajoutée à `docs/backlog/lot-1.md` par `product-owner`, dans la PR de la partie 1.

Règles
- **Dépôt public (ADR 0098)** : si un test révèle une faille réelle, ne pas publier le test ni la décrire. La remettre à `product-owner`, qui prévient le titulaire par un canal privé ; correctif d'abord, test ensuite.
- Aucune règle métier nouvelle : si le contrat et le code se contredisent sur un rôle, s'arrêter et poser la question.
- Label `validation-humaine` : avis `conformite` sur chaque PR, et avis `securite` sur la partie 1.

Références : issue #923 ; priorité : issue #805 ; ADR 0098 ; test d'intrusion : #921.

## Notifications

### L1-NOT-01 — Push et SMS de secours

- Module : notification
- Agents : backend, mobile
- Priorité : P0
- Validation humaine : non

En tant que passager, je veux être prévenu des étapes clés même si l'application est fermée afin de ne pas rater mon tricycle.

Critères d'acceptation
- Les étapes Acceptée, Sur place et Terminée envoient une notification push.
- Si l'appareil n'est pas joignable, un SMS part pour Acceptée et Sur place.
- Les gabarits existent en français seul (ADR 0057) ; l'expéditeur est « Fidju », sans préfixe dans le texte (ADR 0061, point 2 ; ADR 0062, point 1).
- Le faux fournisseur n'existe qu'en développement (profil `dev`) ; en recette, les envois passent par le fournisseur réel, limités à la liste fermée de numéros de test et au plafond quotidien, tout envoi hors liste étant refusé et journalisé (D5, ADR 0052 ; ADR 0061, décision 2 ; ADR 0062, point 4).
- Les gabarits de SMS sont écrits sans lettre accentuée et sans caractère hors de l'alphabet GSM 03.38 de base (7 bits, 160 caractères) ; un test automatique échoue sur toute lettre accentuée (y compris é, è, à, ù, ì, ò, É, Ç) et sur tout caractère hors de l'alphabet GSM (ADR 0062, point 2). Les textes des apps gardent leurs accents.
- En recette, l'envoi réel est limité à la liste fermée de numéros de test et au plafond quotidien (voir L1-ACC-01) ; l'adresse de l'API (`https://lamsms.lafricamobile.com/api`, d'après la documentation, non confirmée) est un paramètre (ADR 0062, point 5).
- Adresse de rappel des accusés : HTTPS seulement ; jeton d'au moins 128 bits, comparé en temps constant, jamais journalisé ; journal d'accès masqué ou coupé pour cette route ; `to` et `text` ignorés et jamais stockés ; `ret_id` aléatoire et opaque ; réponse neutre ; idempotence ; limite de débit (ADR 0062, conséquences). Appels sortants : HTTPS vérifié sans repli, aucune journalisation des corps ni des en-têtes même en `DEBUG`, mot de passe masqué dans erreurs et traces, `/credits` en `POST` seulement.
