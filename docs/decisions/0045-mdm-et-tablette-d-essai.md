# 0045 — Gestion des tablettes (MDM) et tablette d'essai

- Statut : acceptée
- Date : 5 novembre 2026
- Décideur : Moustapha, product owner titulaire. Deux séries de réponses :
  - message écrit du 5 novembre 2026, 23 h 33 (heure de Dakar), « Ok », en réponse à la présentation des comparatifs des agents `devops` (MDM gratuite) et `product-owner` (tablettes et cartes SIM), qui posait trois décisions : valider ManageEngine Free comme MDM du pilote sous réserve d'un essai ; comptes MDM au nom d'ABI pendant le pilote ; achat d'une seule tablette pour l'essai ;
  - réponses écrites du 7 novembre 2026, données au choix parmi les options proposées par l'agent `product-owner`, aux questions de l'avis de conformité sur la PR #223 : mode « appareil perdu » gardé avec des conditions ; compte de réactivation détenu par ABI pendant le pilote ; transfert des comptes à Kanuuren SUARL à la fin du pilote ; service de localisation de Google coupé si l'essai le permet ; édition Professional non retenue pour l'instant.
- Complète : ADR 0003 (tablette comme tracker, mode kiosque par MDM), ADR 0019 (appels par l'app), ADR 0040 (identité de la tablette, provisionnement par la MDM : « le choix de la MDM n'est pas encore fait »)
- Numérotation : le numéro 0042 est pris par un brouillon (branche `lot1/decisions-arbitrages-5-novembre-bis`), d'où 0045 après 0043 et 0044.

## Contexte

Les exigences de la gestion des tablettes (MDM) viennent de plusieurs sources :

- ADR 0003 : mode kiosque par MDM ;
- ADR 0019 : composeur, journal d'appels et SMS inaccessibles, appels lancés par l'app ;
- ADR 0040 : navigateur limité à la page de connexion Keycloak, configuration gérée de l'app, heure imposée, effacement en cas de vol ; « le choix de la MDM n'est pas encore fait » ;
- dossier de conception, §7 (ligne MDM) : Android Enterprise, mises à jour à distance, verrouillage et effacement à distance ;
- demandes du product owner titulaire (comparatif, exigences E8 et E10) : distribution d'une app privée, protection après réinitialisation d'usine.

Le 5 novembre 2026, le product owner titulaire a demandé une MDM gratuite, et indiqué que le pilote pourrait démarrer avec 8 tricycles au lieu de 3. La décision sur le nombre de tricycles n'est pas prise : l'ADR 0002 reste en vigueur jusqu'à confirmation. Les comparatifs portent sur les deux hypothèses : 4 ou 5 tablettes, ou 9 ou 10, rechange comprise.

Comparatifs versés au dépôt. Ils reprennent ceux présentés au product owner titulaire le 5 novembre 2026 ; leurs sources ont été revérifiées le 6 novembre 2026 :

- `docs/backlog/actions/comparatif-mdm-2026-11-06.md` (agent `devops`) ;
- `docs/backlog/actions/chiffrage-tablettes-sim-2026-11-06.md` (agent `product-owner`).

Constats principaux :

- **ManageEngine Mobile Device Manager Plus, édition Free**, est la seule offre gratuite qui couvre, d'après sa documentation, le kiosque Android Enterprise, la configuration gérée, l'app privée, le verrouillage, l'effacement et la protection après réinitialisation, jusqu'à 25 appareils, en cloud. Elle n'a qu'un compte d'administration et ne documente pas le retour d'état d'application. L'édition sur site exige Windows Server.
- L'**Android Management API de Google** utilisée directement est réservée aux éditeurs EMM commerciaux par ses conditions d'usage : elle n'est pas permise pour une solution interne.
- **Headwind MDM Community** (open source) n'a ni kiosque, ni verrouillage, ni effacement.
- Miradore, Fleet, TinyMDM, AirDroid Business et Intune : kiosque payant ou simple essai.
- Aucune fiche officielle ne confirme qu'une des tablettes étudiées passe un appel vocal avec sa carte SIM, ce que demande l'ADR 0019. La documentation de ManageEngine indique aussi que le composeur peut s'ouvrir par intention en mode kiosque.

## Décision

1. **MDM du pilote : ManageEngine Mobile Device Manager Plus, édition Free, en cloud, sur le centre de données européen de Zoho**, en appareil entièrement géré avec kiosque à une seule app, **sous réserve de l'essai du point 3**.
2. **Titulaire des comptes MDM** (compte ManageEngine, entreprise Android Enterprise et compte Google de réactivation) : **ABI pendant le pilote**, avec un compte nominatif du technicien d'ABI, et un **transfert à Kanuuren SUARL à la fin du pilote**. C'est un écart au principe des ADR 0017 et 0036 (comptes au nom de l'exploitant, ABI par habilitations nominatives), qui ne visent pas la MDM à la lettre ; il est dû au compte d'administration unique de l'édition Free. Il demande un écrit côté Kanuuren SUARL (clause du contrat de sous-traitance, M12, ou mandat) : tenue des comptes par ABI, sous-traitants ultérieurs, accès de Kanuuren à la console sur demande, restitution des comptes et de leurs codes de secours à la première demande écrite de Kanuuren SUARL, à la fin du contrat entre ABI et Kanuuren et à la fin du pilote, dont la date ou l'événement déclencheur est fixé par cet écrit ; accès de Kanuuren à la console sans partage d'identifiants (présentation par le technicien ou export du journal).

   Exigences minimales des trois comptes : second facteur par application d'authentification ou clé de sécurité, jamais par SMS ; codes de secours gardés par le product owner titulaire, hors du dépôt ; récupération par les codes de secours et une adresse professionnelle, sans téléphone de récupération ni numéro de connexion ; si un service impose un numéro, une ligne professionnelle dédiée, jamais la SIM d'une tablette ni un numéro publié ; aucun partage des identifiants, chaque action étant imputable à une seule personne ; journal d'audit de la console vérifié à J+30 et conservé si l'édition le permet ; procédure écrite au départ du technicien. L'édition Professional (plusieurs administrateurs) n'est pas retenue pour l'instant.
3. **Tablette d'essai** : achat d'**une seule Samsung Galaxy Tab Active5, référence SM-X306B** (version 5G, compatible 4G, avec emplacement SIM), avant toute commande en série. L'essai suit la fiche `docs/backlog/actions/essai-tablette-mdm.md`. La commande en série n'est passée qu'après un essai réussi, notamment l'appel vocal lancé par l'app avec la SIM.

## Conséquences

- **Gestes humains** (product owner titulaire, ou la personne qu'il désigne ; aucun agent ne les fait) : création du compte Zoho et ManageEngine sur le centre européen et acceptation des conditions ; liaison d'Android Enterprise et acceptation du contrat Managed Google Play ; création du compte Google de réactivation (protection après réinitialisation) ; achat de la tablette d'essai ; publication des versions de l'app privée avec l'APK signé.
- **Questions encore ouvertes**, à trancher avant la commande en série :
  - modalité de transfert des trois comptes à Kanuuren SUARL sans réenrôlement, dont l'ajout éventuel d'un second compte de réactivation détenu par le gérant de Kanuuren (fiche d'essai, section 7, point 1) ;
  - clé de signature de l'app chauffeur et voie de distribution (app privée créée depuis la console, ou publication ciblée depuis la Play Console de Kanuuren, ADR 0036) ;
  - budget de repli si la gratuité disparaît ou si l'essai révèle un manque : édition Professional, de l'ordre de 120 à 240 USD par an, sans réenrôlement.
- **Données personnelles** : la MDM voit au moins le modèle, le numéro de série, l'IMEI, les identifiants de la carte SIM et les apps installées ; la liste exacte est relevée par le test 11 de la fiche d'essai. Ce sont des données personnelles indirectes des chauffeurs.
  - La géolocalisation propre à la MDM est **désactivée** au niveau du compte (point M10 du dossier CDP). Le service « Précision de la localisation Google » est coupé si l'essai montre que le premier point GPS reste bon sans lui ; sinon, il est inscrit au registre et dans la note des chauffeurs.
  - Le mode « appareil perdu » est gardé, seulement pour une tablette déclarée volée ou perdue et déjà révoquée (ADR 0040, point 9 ; ADR 0041, point 1), sur décision écrite du gestionnaire de flotte ou du gérant de Kanuuren SUARL, jamais du seul technicien ; jamais pendant un service ouvert ni pour contrôler un chauffeur ; auteur, motif, début et fin consignés ; position vue par le technicien d'ABI qui exécute la commande, et communiquée seulement au gérant et, le cas échéant, aux forces de l'ordre ; historique supprimé à la clôture. Il est exclu si la console exige la géolocalisation de tout le parc.
  - Zoho (stockage dans l'Union européenne, accès hors de l'Union à vérifier) et Google (Android Enterprise, Managed Google Play) deviennent destinataires, sous-traitants ultérieurs d'ABI pour le compte de Kanuuren SUARL. Qualification des transferts : juriste.
  - L'agent `conformite` met à jour, par une issue `validation-humaine`, le registre des traitements, le dossier CDP (M10, M12), les lignes X13, X16 et X21 de la politique de confidentialité et la note d'information des chauffeurs. **Aucune tablette n'est mise en service auprès des chauffeurs avant ces mises à jour.** L'essai, sans chauffeur ni passager, peut se faire avant.
- **Agent `devops`** : configuration cible, procédure d'enrôlement articulée avec l'enrôlement Keycloak de l'ADR 0040, runbooks (vol, panne, rechange, mise à jour de l'app, perte du compte d'administration).
- **Agent `mobile`** : déclaration des paramètres gérés dans l'APK, écran d'enrôlement par code QR (ADR 0040), compatibilité avec le kiosque (onglet de connexion, appel), chiffrage de l'effacement du journal d'appels (ADR 0019).
- **Cartes SIM** (issue #14) : les forfaits doivent inclure de la voix (ADR 0019). L'offre recommandée par le chiffrage, sous réserve du test terrain, est Orange Illimix 2 500 F par mois, avec des lignes au nom de Kanuuren SUARL.
- **Suivi** : issues #13 (tablette) et #14 (cartes SIM).
