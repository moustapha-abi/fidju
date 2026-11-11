# MDM gratuite pour les tablettes de l'app chauffeur : comparatif et recommandation

Décision du product owner titulaire du 5 novembre 2026 : option principale retenue sous réserve d'essai (ADR 0045). **Mise à jour du 12 novembre 2026 (ADR 0053, l'ADR 0048 prévaut sur l'ADR 0045) :** mode « appareil perdu » exclu du pilote ; compte Google de réactivation au nom de Kanuuren SUARL ; comptes MDM d'ABI pendant l'essai (à confirmer), transférés à Kanuuren SUARL à la commande en série ; édition Professional décidée à la commande en série. Les questions 2, 3, 5 et 6 (budget de repli, décidé à la commande en série) de la section 10 ci-dessous gardent leur texte du 6 novembre et sont tranchées ainsi.

- Date : 6 novembre 2026. Les pages web ont été consultées ce jour-là, et la date de mise à jour de chacune est indiquée dans les Sources.
- Périmètre : 4 ou 5 appareils (3 tricycles et une ou deux rechanges) ou 9 ou 10 appareils (8 tricycles et rechanges). Modèle de tablette pas encore choisi (issue #13, L0-H4).
- Références du dépôt : ADR 0003, 0019, 0040 et 0041 ; dossier de conception §7 (ligne MDM) et §8 ; registre des traitements (ligne MDM, mesure M10) ; ADR 0017 et 0036 (comptes au nom de Kanuuren SUARL).

## En bref

1. **Une seule option gratuite couvre tout le besoin : ManageEngine Mobile Device Manager Plus, édition Free.** Elle gère jusqu'à 25 appareils sans frais, en cloud. Elle passe par Android Enterprise en appareil entièrement géré, avec kiosque à une seule app, configuration gérée, app privée, verrouillage, effacement et protection après réinitialisation.
   - Son édition sur site exige Windows Server : sur notre serveur OVHcloud, elle ne serait donc pas gratuite. Il faut prendre le cloud, dans son centre de données européen.
   - Ce qu'elle ne fait pas : elle ne documente pas le retour d'état d'application. La clé publique de la tablette remontera donc par le code QR prévu par l'ADR 0040.
2. **Utiliser directement l'Android Management API de Google n'est pas permis pour notre cas.** Les conditions de Google la réservent aux éditeurs EMM commerciaux et excluent les solutions développées pour un usage interne. Selon une source spécialisée, un nouveau projet a un quota de 0 appareil tant que Google ne l'a pas validé. Il faudrait en plus écrire toute la console.
3. **Headwind MDM Community (open source, sur notre serveur) n'a pas le mode kiosque.** Il lui manque aussi le blocage des apps et des réglages, le verrouillage et l'effacement : ces fonctions sont réservées aux éditions payantes.
4. **Miradore** garde une offre gratuite (50 appareils), mais son kiosque exige l'offre Premium. **Fleet Free** réserve l'appareil entièrement géré, le déploiement d'apps, le verrouillage et l'effacement à son offre Premium. **TinyMDM, AirDroid Business et Intune** ne proposent qu'un essai.
5. **Repli gratuit : AppTec360 EMM**, gratuit jusqu'à 25 appareils en version sur site. Beaucoup de points restent à vérifier, et il faudrait une machine virtuelle de plus chez OVHcloud. **Si l'édition gratuite de ManageEngine disparaît**, le passage à son édition Professional se fait sans réenrôler les tablettes (24 USD par appareil et par an en cloud).

---

## 1. Exigences retenues

| N° | Exigence | Source |
| --- | --- | --- |
| E1 | Mode kiosque Android Enterprise, appareil dédié, une seule app (l'app chauffeur) | ADR 0003 ; dossier §7 et §8 |
| E2 | Navigateur autorisé, limité à la page de connexion Keycloak | ADR 0040, conséquences « Mobile » |
| E3 | Composeur, journal d'appels et SMS inaccessibles ; appels lancés par l'app | ADR 0019 |
| E4 | Configuration gérée poussée à l'app : identifiant du client Keycloak `fidju-tablette-<tabletId>`, adresses | ADR 0040, points 1 et 8, conséquences « DevOps » |
| E5 | Remontée de la clé publique par retour d'état d'application, sinon par code QR | ADR 0040, « Provisionnement par la MDM » |
| E6 | Heure automatique imposée | ADR 0040, point 7 |
| E7 | Mises à jour de l'app à distance | Dossier §7 |
| E8 | Distribution d'une app privée, hors Google Play public | Demande du product owner titulaire |
| E9 | Verrouillage et effacement à distance | Dossier §7 ; ADR 0040, point 9 |
| E10 | Protection après réinitialisation d'usine | Demande du product owner titulaire |
| E11 | Localisation propre à la MDM désactivable | Registre des traitements, ligne MDM ; dossier CDP, M10 |
| E12 | Lieu des données connu (IMEI, numéro de SIM, position éventuelle) | Dossier CDP ; registre |

## 2. Offres écartées parce qu'elles ne sont pas gratuites dans la durée, ou pas assez

| Offre | Ce que dit la source | Verdict |
| --- | --- | --- |
| Miradore, offre Free | Gratuite jusqu'à 50 appareils, mais le profil kiosque exige « a Miradore Premium or Premium+ subscription, or an active trial ». Gratuité dégradée en 2023 et 2024 : paramètres retirés, actions groupées limitées. | Écartée : pas de kiosque gratuit (E1) |
| Fleet, offre Free | Code sous licence MIT. L'offre Free ne couvre que le profil professionnel sur les appareils personnels. L'enrôlement entièrement géré, le déploiement d'apps, le verrouillage et l'effacement sont réservés au Premium (7 USD par appareil et par mois). | Écartée (E1, E7, E8, E9) |
| TinyMDM | Essai de 30 jours sur 10 appareils, puis 24 USD par appareil et par an. | Essai seulement |
| AirDroid Business, Microsoft Intune | Essais de 14 et 30 jours, selon l'article d'AirDroid. | Essais seulement |
| Gestion des appareils de Google Workspace / Cloud Identity | La page de Google ne décrit ni appareil dédié ni kiosque. Elle se contredit même sur la gestion en propriétaire de l'appareil. | Écartée : pas de kiosque documenté |

## 3. Les options étudiées

### 3.1 Android Management API, utilisée directement

**Gratuité.** Google ne publie aucun tarif. Les échanges de la communauté Android Enterprise la disent gratuite (« completely free to use »). Aucune source officielle ne le confirme.

**Conditions d'usage (page « Permissible Usage », mise à jour le 30 mars 2026) : c'est le point bloquant.**

- L'accès est réservé « solely to commercial Enterprise Mobility Management (EMM) developers ». Il s'entend « through commercial sales to entities outside of their immediate company ».
- Parmi les usages interdits : les solutions « developed and used exclusively for first party in-house applications ». C'est exactement notre cas, qu'on gère la flotte pour FIDJU ou qu'ABI la gère pour Kanuuren SUARL.
- Pour obtenir un quota initial jusqu'à 500 appareils, il faut « a full business justification ».
- Selon bayton.org (29 mars 2026), un nouveau projet reçoit par défaut un quota de **0 appareil**. Le relèvement suit la validation d'éditeur EMM par Google, en 7 jours ouvrés ou plus. Un rapport d'août 2026 décrit le même blocage (« your organization reached its usage limits ») sur un projet neuf.
- Google « reserves the right to revoke access to the Service ».

**Couverture technique.** Elle est complète sur le papier, la meilleure des options :

- E1 : `installType: KIOSK` et `kioskCustomization` ;
- E4 : `managedConfiguration` ;
- E5 : retour d'état d'application (keyed app states), avec la bibliothèque Jetpack Enterprise et les notifications Pub/Sub ;
- E6 : `autoDateAndTimeZone: AUTO_DATE_AND_TIME_ZONE_ENFORCED` ;
- E10 : `frpAdminEmails` ;
- E3 : `smsDisabled` existe. `outgoingCallsDisabled` ne convient pas, car il bloquerait aussi les appels lancés par l'app ;
- E7 à E9 : commandes et apps privées.

**Outillage.** Il n'y a pas de console. Il faudrait écrire et maintenir :

- la création de l'entreprise (URL d'inscription) ;
- les politiques en JSON ;
- les jetons d'enrôlement par code QR ;
- la page qui intègre l'iframe de Managed Google Play pour publier l'app privée ;
- l'abonnement Pub/Sub pour les états ;
- les commandes de verrouillage et d'effacement ;
- les écrans d'exploitation pour le technicien.

C'est plusieurs semaines de développement hors de tout lot du backlog, et une technologie (Pub/Sub) hors de la stack du dossier.

**Données.** Chez Google, hors du Sénégal : identifiants matériels, IMEI, informations de téléphonie et rapports d'état.

**Verdict : écartée.** L'usage n'est pas conforme aux conditions de Google, le quota dépend d'une validation qui ne nous serait pas accordée, et l'outillage serait à construire. La seule voie conforme serait qu'ABI devienne éditeur EMM commercial validé par Google, ce qui est hors de proportion.

### 3.2 Headwind MDM Community, open source et auto-hébergée

**Gratuité.** Licence Apache, sans frais de licence (page tarifs du 26 octobre 2026). Le coût réel est celui du serveur. Headwind recommande 4 Go de mémoire, 2 vCPU et 20 Go de SSD, avec Ubuntu, Tomcat et PostgreSQL. On l'installerait sur une instance OVHcloud dédiée, de préférence séparée de la recette (d2-8 à Gravelines). Ce coût n'est pas chiffré ici.

**Ce que la Community n'a pas** (comparatif officiel du 19 octobre 2026 ; page kiosque du 29 juin 2026, qui réserve le kiosque aux offres « Cloud, Premium, and Enterprise ») :

- le mode kiosque ;
- le blocage des applications et des réglages indésirables ;
- la réinitialisation d'usine, le verrouillage et le redémarrage à distance ;
- la localisation (ce qui est un avantage pour E11) ;
- la configuration de masse.

**Ce qu'elle a :**

- enrôlement par code QR comme contrôleur de l'appareil ;
- installation, mise à jour et suppression silencieuses d'APK hébergés sur notre serveur (E7, E8) ;
- lanceur maison ;
- configuration des apps par la bibliothèque propre à Headwind, et non par la configuration gérée standard d'Android Enterprise ;
- informations détaillées sur l'appareil, IMEI compris.

**Autres limites :**

- Ce n'est pas Android Enterprise au sens de Managed Google Play : Headwind est son propre contrôleur de l'appareil.
- La page open source indique que, depuis 2026, l'enrôlement par des versions recompilées du lanceur Headwind est bloqué par Play Protect. Il faut donc s'en tenir à l'APK signé par l'éditeur.
- La remontée de la clé publique passerait par le code QR. L'API de journaux de Headwind est peut-être utilisable, à vérifier.

**Données.** Sur notre serveur OVHcloud, en France. C'est le seul cas sans éditeur tiers.

**Verdict : écartée en version gratuite.** E1, E3, E9 et E10 manquent, et ce sont les exigences de sécurité du dossier. Les offres payantes de Headwind couvrent ces points : Cloud à 19 USD par appareil et par an, ou Premium sur site à 2 990 USD en paiement unique, jusqu'à 300 appareils.

### 3.3 ManageEngine Mobile Device Manager Plus, édition Free

**Gratuité.**

- Gestion jusqu'à 25 appareils, « available both on cloud and on-premises ». Après l'essai de 30 jours, on choisit les appareils qui restent gérés, sans perdre leur configuration.
- Aucune limite de durée n'est annoncée pour l'édition Free, mais aucun engagement « pour toujours » non plus.
- Limite d'exploitation : « no additional technicians can be added ». Un seul compte d'administration.
- Contradiction relevée : un article d'AirDroid (20 mai 2026) présente l'offre comme un simple essai. Les pages officielles de ManageEngine prévalent, mais le statut « Free Edition » sera vérifié dans la console dès la création.

**Cloud ou sur site.**

- Sur site, il faut Windows Server 2016 à 2025 (pas de Linux), 4 Go de mémoire et PostgreSQL ou SQL Server. Une licence Windows chez OVHcloud est payante : l'édition sur site n'est donc pas gratuite pour nous.
- En cloud (SaaS opéré par Zoho), une console européenne existe (`mdm.manageengine.eu`) et Zoho a des centres de données en Europe (Amsterdam, Dublin). À l'inscription, le pays est présélectionné d'après l'adresse IP et détermine le centre de données. Depuis le Sénégal, il faudra donc s'assurer que le compte est créé sur le centre européen.

**Couverture.** Le comparatif des éditions du 3 avril 2025 coche pour l'édition Free :

- kiosque à une ou plusieurs apps ;
- Android Enterprise, appareil entièrement géré et appareils de l'entreprise ;
- apps d'entreprise et Managed Google Play ;
- verrouillage et effacement ;
- géolocalisation ;
- date et heure ;
- restrictions.

Le détail est dans le tableau de la section 4.

**Points d'attention relevés dans sa documentation :**

- **Kiosque** : la page du 14 août 2026 indique : « Excluding the Dialer and Contacts applications from the kiosk profile does not completely prevent access to them. The Dialer may still open through Android intents. » Pour que les appels fonctionnent, il faut autoriser les paquets de téléphonie et du composeur, autorisés ou masqués. C'est le cœur d'E3 et de l'ADR 0019 : à valider sur tablette réelle, essai déjà prévu par l'ADR 0019.
- **Configuration gérée d'une app interne** : elle est possible si l'APK déclare ses paramètres dans `res/xml`, sans quoi l'onglet « Configurations » n'apparaît pas (page du 13 août 2026). Des variables comme `%devicename%`, `%serialnumber%` ou `%imei%` sont disponibles. Nommer chaque appareil dans la console avec l'identifiant de sa fiche permet de pousser `fidju-tablette-%devicename%` avec une seule configuration. Repli simple : un groupe par tablette, soit 10 au plus.
- **App privée** : elle se publie depuis la console, par Managed Google Play, « with no developer registration fee ». Le compte développeur est créé automatiquement à la première publication. Google valide en « up to 10 minutes ». Chaque version doit augmenter le code de version et être signée avec la même clé.
- **Protection après réinitialisation (eFRP)** : il faut un appareil entièrement géré, Android 6 ou plus, et l'adresse et l'identifiant d'un compte Google autorisé à réactiver la tablette. Sous Android 14 et avant, il faut aussi désactiver les options pour les développeurs, sinon le déverrouillage OEM contourne la protection (page du 14 août 2026). L'eFRP ne figure pas dans le comparatif des éditions : sa présence dans l'édition Free est à vérifier.

**Verdict : retenue comme option principale**, sous réserve de l'essai sur tablette (section 10).

### 3.4 AppTec360 EMM, version gratuite sur site

**Gratuité.** « The on-premises version of AppTec EMM is as a full version, up to 25 devices free of charge! » (pages du 16 et du 22 septembre 2025). Aucune offre cloud gratuite.

**Hébergement.**

- C'est une appliance virtuelle au format OVA pour VMware, Hyper-V, VirtualBox ou XenServer, avec 4 Go de mémoire et 20 Go de disque (page du 8 mai 2025).
- Chez OVHcloud Public Cloud (OpenStack), il faudrait convertir et importer l'image. C'est faisable, mais aucune des deux documentations ne le décrit. Il faut compter une instance de plus.

**Couverture.**

- Le manuel liste des rubriques « Kiosk Mode », « Factory Reset Protection » et « Private Apps », ainsi que le verrouillage et l'effacement.
- La configuration gérée, l'heure automatique et le retour d'état ne sont pas vérifiés.
- AppTec360 est un éditeur EMM inscrit chez Google : il passe par Managed Google Play.

**Données.** Sur notre instance OVHcloud, avec Google pour Managed Google Play.

**Verdict : repli gratuit à qualifier.** Beaucoup de points sont « à vérifier », l'installation chez OVHcloud n'est pas standard, et l'éditeur est moins documenté.

## 4. Couverture des exigences

Légende : **oui** = documenté ; **non** = absent ou réservé à une offre payante ; **à vérifier** = non documenté ou à confirmer sur tablette réelle.

| Exigence | AMAPI directe | Headwind Community | ManageEngine Free (cloud) | AppTec360 Free (sur site) |
| --- | --- | --- | --- | --- |
| E1 Kiosque, une app | oui | **non** | oui | à vérifier (rubrique au manuel) |
| E2 Navigateur limité à Keycloak | oui (Chrome et sa liste d'URL autorisées) ; à vérifier sur tablette | non | à vérifier (Chrome autorisé, liste d'URL par sa configuration gérée) | à vérifier |
| E3 Composeur, journal, SMS inaccessibles ; appel par l'app | oui (`smsDisabled`, kiosque) ; appel en kiosque à vérifier | **non** | à vérifier : le composeur peut s'ouvrir par intention, selon l'éditeur | à vérifier |
| E4 Configuration gérée | oui | partiel (bibliothèque Headwind, hors standard) | oui (APK avec `res/xml`, variables par appareil) | à vérifier |
| E5 Clé publique : retour d'état, sinon code QR | oui (keyed app states) | non : code QR | non documenté : code QR | à vérifier, sinon code QR |
| E6 Heure automatique imposée | oui | à vérifier | oui (« Time and Date ») ; à vérifier qu'il impose l'heure du réseau | à vérifier |
| E7 Mises à jour à distance | oui | oui | oui | oui (annoncé) |
| E8 App privée | oui, iframe à intégrer | oui (APK sur notre serveur) | oui (Managed Google Play depuis la console) | oui (rubrique « Private Apps ») |
| E9 Verrouillage, effacement | oui | **non** | oui | oui (manuel) |
| E10 Protection après réinitialisation | oui (`frpAdminEmails`) | non | oui (eFRP) ; à vérifier dans l'édition Free | à vérifier (rubrique au manuel) |
| E11 Localisation désactivable | pas de suivi continu par défaut ; à vérifier | oui (pas de localisation en Community) | géolocalisation présente : **à désactiver** et vérifier | à vérifier |
| E12 Lieu des données | Google | notre serveur OVHcloud (France) | Zoho UE (Amsterdam, Dublin) et Google | notre serveur OVHcloud et Google |
| Usage permis | **non** (réservé aux éditeurs EMM commerciaux) | oui | oui | oui |

Points communs à toutes les options :

- **Lancer un appel en kiosque.** La documentation Android précise qu'une app en mode kiosque peut lancer de nouvelles activités « as long as the activity doesn't start a new task ». L'écran d'appel du système et l'onglet de navigateur de Keycloak doivent donc être testés sur la tablette retenue.
- **Effacer le journal d'appels (ADR 0019).** L'app a besoin de la permission d'écriture du journal d'appels. Depuis Android 10, cette permission fait partie des permissions restreintes. Il faut vérifier qu'elle peut être accordée à une app privée distribuée par la MDM, et sous quelles conditions de Google Play. La page de politique consultée ne traite pas des apps privées. C'est le chiffrage déjà demandé à l'agent `mobile` et à l'architecte par l'ADR 0019.

## 5. Coût réel

Montants en dollars US, tels que publiés. « Serveur » = instance OVHcloud à ajouter, non chiffrée ici.

| Option | 5 appareils | 10 appareils | Remarques |
| --- | --- | --- | --- |
| AMAPI directe | 0 de licence (aucun tarif publié) | idem | Non permise ; plusieurs semaines de développement |
| Headwind Community | 0 de licence + serveur | 0 + serveur | Ne couvre pas E1, E3, E9, E10 |
| Headwind Cloud (payant, pour mémoire) | 95 par an | 190 par an | Toutes fonctions ; lieu des données non vérifié |
| **ManageEngine Free, cloud** | **0** | **0** | Jusqu'à 25 appareils ; un seul compte d'administration |
| ManageEngine Free, sur site | 0 + serveur + licence Windows | idem | Windows Server obligatoire |
| ManageEngine Professional, cloud (si la gratuité cesse) | 120 par an | 240 par an | Sans réenrôlement |
| AppTec360 Free, sur site | 0 + serveur | 0 + serveur | Import OVA à prévoir |
| Miradore Premium (kiosque) | 165 par an | 330 par an | Conditions de paiement minimales sous 15 appareils |
| Fleet Premium | 420 par an | 840 par an | — |

Coûts cachés communs à toutes les options :

- **Temps du technicien d'ABI** : enrôlement d'une tablette, de l'ordre de 20 à 30 minutes. C'est une estimation, sans compter l'enrôlement Keycloak de l'ADR 0040.
- **Clé de signature de version de l'app chauffeur** : elle est gardée par un humain, aucun agent n'y touche. Les builds de CI restent non signés.

## 6. Données, hébergement et CDP

**Données vues par la MDM retenue :**

- modèle, numéro de série, IMEI, numéro de la carte SIM et opérateur quand le système les expose ;
- applications installées ;
- état de conformité.

Le rôle Support du back-office a déjà accès à l'IMEI et au numéro de SIM. La MDM en est un second détenteur, à inscrire au registre.

**Localisation.** ManageEngine propose le suivi de position et un historique. La mesure M10 du dossier CDP et la ligne MDM du registre exigent de **désactiver toute localisation propre à la MDM**, sinon elle devient un second traitement de géolocalisation. Le mode « appareil perdu », s'il localise la tablette, est à cadrer avec l'agent `conformite` : usage seulement en cas de vol, journalisé.

**Lieux.**

- ManageEngine cloud : Zoho, centre de données européen à choisir à l'inscription.
- Avec Android Enterprise, Google traite aussi des identifiants de l'appareil pour Managed Google Play et la gestion. C'est hors du Sénégal, sans doute aux États-Unis : à confirmer dans les conditions de Google.

**Transferts hors du Sénégal.** Le serveur de la plateforme est déjà en Europe (ADR 0004). La MDM ajoute deux destinataires, Zoho (Union européenne) et Google. Le contrat de traitement de Zoho et les conditions de Managed Google Play sont à verser au dossier CDP (M10). La qualification du transfert revient à l'agent `conformite`.

## 7. Effort et répartition des gestes pour l'option principale

**Gestes humains**, que le product owner titulaire fait ou fait faire par la personne qu'il désigne. Aucun agent ne crée de compte ni n'accepte de conditions.

1. Créer le compte Zoho et ManageEngine MDM sur le centre européen, accepter les conditions, activer la validation en deux étapes.
2. Lier Android Enterprise : se connecter avec un compte Google et accepter le contrat de Managed Google Play.
3. Désigner le compte Google de réactivation pour l'eFRP, contrôlé par l'exploitant.
4. Publier chaque version de l'app privée avec l'APK signé. Il faut d'abord choisir qui détient la clé de signature.

**Technicien d'ABI (terrain) :**

- réinitialiser chaque tablette et l'enrôler par code QR ;
- vérifier le kiosque ;
- enrôler la clé Keycloak avec le script de l'ADR 0040, à partir du code QR affiché par l'app ;
- en cas de vol, effacer la tablette (ADR 0040, point 9).

**Agent `devops` :**

- fiche de configuration cible pas à pas : profil kiosque, apps autorisées (app chauffeur, Chrome et sa liste d'URL, paquets de téléphonie), restrictions, configuration gérée, heure, eFRP, géolocalisation désactivée ;
- procédure d'enrôlement articulée avec le script `kcadm.sh` ;
- runbooks : vol, panne et rechange enrôlée au moment du besoin, mise à jour de l'app, perte du compte d'administration ;
- plan d'essai ;
- supervision des échecs d'authentification par client de tablette.

**Agent `mobile` :**

- déclaration des paramètres gérés dans l'APK et leur lecture ;
- écran d'enrôlement par code QR (ADR 0040) ;
- compatibilité avec le kiosque (onglet de connexion, appel) ;
- chiffrage de l'effacement du journal d'appels.

**Agent `conformite` :** registre, dossier CDP (M10), politique de confidentialité du site (ligne X13 : fournisseur MDM « à désigner »).

**Ordre de grandeur, à titre d'estimation :**

- mise en place : 2 à 3 jours de travail cumulés, hors développement de l'app ;
- exploitation : une mise à jour de l'app prend environ 15 minutes, plus la validation de Google ; un enrôlement prend environ 30 minutes par tablette.

## 8. Risques

| Risque | Option | Mesure |
| --- | --- | --- |
| La gratuité est retirée ou dégradée (précédent : Miradore en 2023 et 2024) | ManageEngine Free | Passage à Professional sans réenrôlement (120 ou 240 USD par an) ; configuration documentée dans le dépôt pour pouvoir en changer |
| Un seul compte d'administration : partage d'identifiants, dépendance à une personne | ManageEngine Free | Compte nominatif du technicien, validation en deux étapes, procédure de récupération écrite ; à arbitrer avec le titulaire des comptes (question 2) |
| Composeur accessible par intention ; écran d'appel bloqué ou trop ouvert en kiosque | Toutes | Essai sur tablette réelle avant le lot 1 (ADR 0019) |
| Permission du journal d'appels refusée à une app privée | Toutes | Chiffrage de l'agent `mobile` ; sinon nouvelle décision du product owner (ADR 0019) |
| Données chez Zoho et Google, hors du Sénégal | ManageEngine | Géolocalisation coupée, contrat de traitement versé au dossier CDP |
| Tablette sans services Google certifiés, ou marque mal supportée (Headwind déconseille Xiaomi ; défaut connu sur la Samsung Galaxy Tab A SM-T500) | Toutes | Critère « Android Enterprise, services Google certifiés, Android 10 ou plus » dans le choix du modèle (#13) |
| Tablette bloquée par la protection après réinitialisation sans compte de réactivation | ManageEngine | eFRP configuré avant le premier enrôlement de série |
| Blocage de l'enrôlement par Play Protect | Headwind | Écartée de toute façon |
| Usage non conforme, accès révocable | AMAPI directe | Écartée |

## 9. Recommandation

- **Option principale : ManageEngine MDM Plus, édition Free, en cloud, sur le centre de données européen**, en appareil entièrement géré avec kiosque à une seule app.
  - C'est la seule offre gratuite qui couvre, d'après sa documentation, le kiosque Android Enterprise, la configuration gérée, l'app privée, le verrouillage, l'effacement et la protection après réinitialisation, jusqu'à 25 appareils.
  - Elle tient donc les deux hypothèses de flotte (5 ou 10 appareils) sans frais ni serveur à maintenir.
  - Ses deux faiblesses sont maîtrisables. Pas de retour d'état : le code QR est déjà prévu par l'ADR 0040. Un seul administrateur : cela suffit pour un technicien, à encadrer.
  - Le passage à l'édition payante, sans réenrôlement, borne le risque de perte de la gratuité.
- **Repli : AppTec360 EMM, version gratuite sur site, sur une instance OVHcloud dédiée.** Il ne vaut qu'après vérification des points marqués « à vérifier » et de l'import de l'appliance chez OVHcloud.
- **Ce que je ne recommande pas :** l'Android Management API en direct, contraire aux conditions de Google, et Headwind Community, sans kiosque.

## 10. Questions à trancher par le product owner titulaire

1. **Valider ManageEngine Free (cloud, Europe) comme MDM du pilote**, sous réserve d'un essai sur une tablette.
2. **Titulaire des comptes MDM.** Qui détient le compte ManageEngine et l'entreprise Android Enterprise ?
   - A : Kanuuren SUARL, sur le modèle des ADR 0017 et 0036. Mais l'édition Free n'a qu'un seul compte d'administration, ce qui obligerait le technicien d'ABI à utiliser le compte du titulaire.
   - B : ABI, pour le compte de Kanuuren, avec transfert prévu.
   - Recommandation : **B pendant le pilote**, avec un compte nominatif du technicien. Si l'exigence de comptes au nom de Kanuuren prime, prévoir l'édition payante, qui permet plusieurs administrateurs.
3. **Compte Google de réactivation (eFRP)** : quel compte, détenu par qui ? Il doit rester accessible tant que les tablettes servent.
4. **Clé de signature de l'app chauffeur** et voie de distribution :
   - app privée créée depuis la console (compte développeur créé automatiquement et lié à l'entreprise) ;
   - ou publication ciblée depuis la Play Console de Kanuuren, ouverte par M. THIAM selon l'ADR 0036.
5. **Données** : accepter Zoho (Union européenne) et Google comme sous-traitants de la gestion des tablettes, avec la localisation propre à la MDM désactivée. Le mode « appareil perdu » ne servirait qu'en cas de vol, sur décision écrite. À faire qualifier par l'agent `conformite`.
6. **Budget de repli** : accepter le passage à une édition payante, de l'ordre de 120 à 240 USD par an, si la gratuité disparaît ou si l'essai révèle un manque.
7. **Modèle de tablette (#13)** : ajouter les critères « Android Enterprise, services Google certifiés, Android 10 ou plus, mise à jour de sécurité récente », et avoir une tablette d'essai disponible pour le test ci-dessous.

**Essai proposé** sur une tablette du modèle pressenti, avant toute commande en série. Fiche à rédiger par l'agent `devops` après l'accord sur la question 1 :

- enrôlement par code QR ;
- kiosque ;
- connexion Keycloak dans l'onglet de navigateur limité ;
- appel lancé par l'app, avec le composeur et les SMS inaccessibles ;
- lecture de la configuration gérée ;
- heure imposée ;
- mise à jour de l'app ;
- verrouillage, effacement, puis réactivation bloquée par l'eFRP.

## Sources

Pages consultées le 6 novembre 2026 ; la date entre parenthèses est la mise à jour indiquée par la page.

- Google, Android Management API, « Permissible Usage » (30 mars 2026) : https://developers.google.com/android/management/permissible-usage
- Google, Android Management API, « REST Resource: enterprises.policies » : https://developers.google.com/android/management/reference/rest/v1/enterprises.policies
- Google, Android Management API, « App feedback » (31 octobre 2024) : https://developers.google.com/android/management/app-feedback
- Android Developers, « Lock task mode » (23 octobre 2026) : https://developer.android.com/work/dpc/dedicated-devices/lock-task-mode
- Google Workspace, « About Android device management with Google endpoint management » (26 octobre 2026) : https://knowledge.workspace.google.com/admin/devices/about-android-device-management-with-google-endpoint-management
- Google Play Console, aide sur les permissions sensibles (SMS et journal d'appels) : https://support.google.com/googleplay/android-developer/answer/10208820
- Jason Bayton, « AMAPI device quota limits » (29 mars 2026, modifiée le 1er avril 2026) : https://bayton.org/android/android-enterprise-faq/amapi-device-quota-limits/
- Communauté Android Enterprise, « Android Management API for internal use » : https://androidenterprise.community/discussions/conversations/android-management-api-for-internal-use/10034
- Communauté Android Enterprise, « How to view and remove enrolled devices and how quotas are applied » : https://www.androidenterprise.community/discussions/conversations/how-to-view-and-remove-enrolled-devices-and-how-quotas-are-applied/13393/replies/13456
- Communauté Android Enterprise, « New AMAPI project blocked by organization reached its usage limits » (août 2026) : https://www.androidenterprise.community/android-enterprise-general-discussions-3/new-amapi-project-blocked-by-organization-reached-its-usage-limits-during-device-enrollment-2902
- Communauté Android Enterprise, « Google Play Protect's new policy for custom DPC » (décembre 2025 et janvier 2026) : https://www.androidenterprise.community/android-enterprise-general-discussions-3/google-play-protect-s-new-policy-for-custom-dpc-1550
- Headwind MDM, « Open source » (5 mars 2026) : https://h-mdm.com/open-source/
- Headwind MDM, « Version comparison » (19 octobre 2026) : https://h-mdm.com/headwind-mdm-version-comparison/
- Headwind MDM, « Pricing » (26 octobre 2026) : https://h-mdm.com/pricing
- Headwind MDM, « Kiosk mode » (29 juin 2026) : https://h-mdm.com/kiosk-mode/
- Headwind MDM, « Features of the Enterprise Package » (5 mars 2026) : https://h-mdm.com/?p=500
- Headwind MDM, « Quick start » (11 avril 2023) : https://h-mdm.com/quick-start/
- Headwind MDM, « Compatibility » (15 juillet 2021) : https://h-mdm.com/compatibility/
- ManageEngine, « Free MDM Software for Android & iOS devices » : https://manageengine.com/mobile-device-management/free-mobile-device-management-software.html
- ManageEngine, « Edition comparison matrix » (3 avril 2025) : https://www.manageengine.com/mobile-device-management/edition-comparison-matrix.html et version texte https://www.manageengine.com/mobile-device-management/edition-comparison-matrix.md
- ManageEngine, FAQ Mobile Device Manager Plus : https://www.manageengine.com/eu/mobile-device-management/faq.html
- ManageEngine, « System Requirements for Mobile Device Manager Plus » : https://www.manageengine.com/mobile-device-management/system-requirements.md
- ManageEngine, « Android Kiosk » (14 août 2026) : https://www.manageengine.com/au/mobile-device-management/help/profile_management/android/android_kiosk.html
- ManageEngine, « App configurations and permissions » (13 août 2026) : https://www.manageengine.com/eu/mobile-device-management/help/android_for_work/mdm_app_configurations_and_permissions.html
- ManageEngine, « Android Enterprise Factory Reset Protection » (14 août 2026) : https://www.manageengine.com/mobile-device-management/help/profile_management/android/android_enterprise_factory_reset_protection.html
- ManageEngine, « Publish enterprise apps as private apps directly from MDM » (24 juillet 2026) : https://www.manageengine.com/eu/mobile-device-management/how-to/mdm-publish-enterprise-apps-as-private-apps-directly-from-mdm.html
- ManageEngine, « Know Your Datacenter » : https://www.manageengine.com/in/know-your-datacenter.html
- Miradore, « Plans & pricing » (4 avril 2026) : https://www.miradore.com/plans-pricing/
- Miradore, « Miradore features and subscriptions » (20 avril 2026) : https://www.miradore.com/knowledge/account/miradore-features-and-subscriptions/
- Miradore, « Kiosk mode configuration profile for Android » (27 janvier 2026) : https://www.miradore.com/knowledge/android/kiosk-mode-configuration-profile-for-android/
- Jason Bayton, « GoTo Miradore » (24 septembre 2024) : https://bayton.org/blog/2024/09/goto-miradore/
- Fleet, « Pricing » : https://fleetdm.com/pricing
- Fleet, « Android MDM » : https://fleetdm.com/lp/android-mdm
- TinyMDM, page tarifs (27 octobre 2026) : https://www.tinymdm.net/?p=5765
- AirDroid, « 5 Android MDM Free Solutions » (20 mai 2026) : https://www.airdroid.com/mdm/android-mdm-free/
- AppTec360, « Resources » (16 septembre 2025) : https://www.apptec360.com/resources
- AppTec360, « What are the system requirements » (22 septembre 2026) : https://www.apptec360.com/faq/what-are-the-system-requirements
- AppTec360, « System Requirements » (8 mai 2025) : https://www.apptec360.com/systemrequirements/
- AppTec360, manuel d'administration, gestion des appareils Android : https://kb.apptec360.com/manual/?p=788

— Équipe FIDJU (agent devops)
