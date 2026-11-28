# Essai de la MDM sur une tablette : fiche pas à pas

- Objet : vérifier sur une tablette réelle, avant toute commande en série, que ManageEngine Mobile Device Manager Plus, édition Free, en cloud sur le centre de données européen, tient les exigences E1 à E12 du comparatif du 6 novembre 2026 (`comparatif-mdm-2026-11-06.md`).
- Décision : choix du product owner titulaire du 5 novembre 2026 (ADR 0045). ManageEngine Free est retenu sous réserve de cet essai. Les comptes ManageEngine et Android Enterprise sont au nom d'ABI pendant l'essai, avec un compte nominatif du technicien (à confirmer, ADR 0053). Une seule tablette est achetée pour l'essai.
- Arbitrages du product owner titulaire du 7 novembre 2026 (ADR 0048, point 5), confirmés le 12 novembre 2026 comme prévalant sur l'ADR 0045 (**ADR 0053**) :
  - mode « appareil perdu » **exclu du pilote** : il n'est pas activé, même pour un test (le test 12b est sans objet) ; la fiche vérifie seulement qu'il n'est pas activé (C9) ;
  - compte Google de réactivation (eFRP) : compte dédié **au nom de Kanuuren SUARL**, créé par M. THIAM ou la personne qu'il désigne, jamais personnel, avec second facteur (H3) ;
  - comptes MDM (H1, H2) transférés à Kanuuren SUARL **à la commande en série** ;
  - service « Précision de la localisation Google » : coupé si l'essai montre que le premier point GPS reste bon sans lui (test 10) ;
  - édition Professional : **décidée à la commande en série**, selon le résultat de l'essai et du contrôle à J+30 ; l'essai reste en édition Free.
- Tablette d'essai : Samsung Galaxy Tab Active5, référence SM-X306B (version avec carte SIM), avec une carte SIM de l'opérateur pressenti pour les tricycles (L0-H5, #14).
- Références : ADR 0003, 0019, 0040 (points 7, 8, 9 et 12) et 0041 ; registre des traitements (ligne MDM) ; dossier CDP (M10) ; `infra/recette/README.md` (adresses de la recette).
- Durée estimée : une journée de technicien pour la configuration et les tests 1 à 12, une demi-journée pour les tests 13 et 14, puis un contrôle à J+30 (section 6).

## 0. Règles de l'essai

- **Gestes humains.** Aucun agent ne crée de compte, n'accepte de conditions, ne se connecte à la console ManageEngine, à un compte Google ou à Keycloak, et ne manipule de clé de signature ou de mot de passe. Les gestes marqués **[H]** sont faits par le product owner titulaire ou par la personne qu'il désigne, en principe le technicien d'ABI, titulaire du compte nominatif. Exception : H3 (compte de réactivation) est créé par M. THIAM ou la personne qu'il désigne, au nom de Kanuuren SUARL, en présence du product owner titulaire (ADR 0053). Les autres étapes dans la console sont aussi faites par le technicien, en suivant cette fiche.
- **Aucun secret dans le dépôt ni dans cette fiche.** Mots de passe, codes de verrouillage, identifiants des comptes Google : ils sont notés hors du dépôt, à l'endroit choisi par le product owner titulaire.
- **Aucun client Keycloak de tablette en recette** tant que l'app chauffeur ne sait pas signer avec la clé du Keystore (ADR 0040, point 12). L'essai vérifie donc que la page de Keycloak s'ouvre et que le reste est bloqué, mais pas une connexion complète (test 5b, reporté).
- **Données fictives uniquement.** Aucun compte de chauffeur réel et aucun numéro de passager réel. Les appels d'essai visent un téléphone de l'équipe.
- **Preuves.** Pour chaque test, une photo de l'écran de la tablette ou une capture de la console. Les preuves sont rangées avec la fiche remplie, dans l'issue #13. Avant de joindre une preuve, **masquer** (bande opaque, pas de flou) :
  - l'IMEI et le numéro de série de la tablette ;
  - l'ICCID et le numéro d'appel de la carte SIM ;
  - le numéro du téléphone d'essai ;
  - l'adresse du technicien et toute adresse de compte ;
  - l'identifiant de l'entreprise Android Enterprise ;
  - l'adresse et l'identifiant numérique du compte de réactivation ;
  - tout mot de passe, code ou identifiant de compte.
- **Code QR d'enrôlement.** Il contient un jeton d'enrôlement, et parfois le mot de passe du Wi-Fi. Il n'est **jamais photographié ni joint** à une issue, un message ou une preuve (section 4).
- **Pendant l'essai de 30 jours, le compte ManageEngine est en version d'essai complète, avec les fonctions Professional.** Un test réussi pendant cette période ne prouve donc pas que l'édition Free le permet. Le contrôle de la section 6 rejoue les tests clés une fois le compte passé en édition Free.

## 1. Prérequis

| N° | Prérequis | Qui | Fait |
| --- | --- | --- | --- |
| P1 | Tablette SM-X306B neuve, chargée, avec son câble ; version d'Android et date du correctif de sécurité relevées sur la boîte ou au premier démarrage | Technicien d'ABI | - [ ] |
| P2 | Carte SIM active avec voix, données et SMS, **au nom de Kanuuren SUARL ou d'ABI**, jamais au nom personnel d'un membre de l'équipe ; numéro connu du testeur ; code PIN désactivé ou noté hors du dépôt | [H] product owner titulaire ou personne désignée | - [ ] |
| P3 | Un téléphone de l'équipe pour recevoir et passer les appels et les SMS d'essai | Technicien d'ABI | - [ ] |
| P4 | Wi-Fi disponible pour l'enrôlement (nom et mot de passe connus du technicien, hors du dépôt) | Technicien d'ABI | - [ ] |
| P5 | **App d'essai** `sn.fidju.essaimdm`, version 1 puis version 2 (section 1.1) | Agent `mobile`, sur issue | - [ ] |
| P6 | **Clé de signature d'essai** propre à l'app d'essai, créée et gardée par une personne, jamais dans le dépôt ni dans la CI. Ce n'est pas la clé de l'app chauffeur (question 4 du comparatif, encore ouverte). Les deux APK signés sont produits par cette personne. | [H] personne désignée par le product owner titulaire | - [ ] |
| P7 | Recette en ligne : `https://recette.fidju.sn/actuator/health` répond `UP` | Agent `devops` | - [ ] |

### 1.1 App d'essai demandée à l'agent `mobile`

Une app à part, et non l'app chauffeur, pour deux raisons :

- La publier comme app privée réserve son identifiant de paquet sur Google Play au compte développeur créé par la console. Utiliser `sn.fidju.chauffeur` pour l'essai pourrait bloquer sa publication future depuis la Play Console de Kanuuren SUARL (ADR 0036). Le point est à vérifier, mais le risque est inutile.
- L'app chauffeur n'a encore ni configuration gérée, ni appel, ni signature par la clé du Keystore.

Contenu de l'app d'essai, en un seul écran, en paysage, avec des textes de test non publiés :

1. **Configuration gérée.** Un fichier `res/xml/app_restrictions.xml` déclaré dans le manifeste, avec les clés proposées `keycloak_issuer`, `keycloak_client_id` et `api_base_url`. Les noms définitifs seront fixés par l'agent `mobile` et l'architecte pour l'app chauffeur. L'écran affiche les valeurs lues.
2. **Appel.** Un bouton « Appeler le numéro d'essai » : appel direct (`ACTION_CALL`, permission `CALL_PHONE`) vers un numéro saisi à l'écran, que l'écran n'affiche pas après la saisie.
3. **Contrôle du composeur.** Un bouton « Ouvrir le composeur » qui envoie une intention `ACTION_DIAL`. Le test 7 vérifie qu'elle ne mène nulle part.
4. **Navigateur.** Un bouton « Ouvrir la page de connexion », qui ouvre `https://recette.fidju.sn/auth/realms/fidju/.well-known/openid-configuration` dans un onglet de navigateur (Custom Tab, comme le fera la connexion). Un bouton « Ouvrir une adresse interdite », qui ouvre `https://www.google.com` de la même façon.
5. **Heure.** L'heure de la tablette, l'état du réglage « heure automatique » (`Settings.Global.AUTO_TIME`) et l'écart avec l'en-tête `Date` d'une réponse de `https://recette.fidju.sn/actuator/health`.
6. **Position.** L'obtention d'une position GPS par l'app, avec sa précision. La position est seulement affichée, ni envoyée ni gardée.
7. **Version.** Le nom et le code de version affichés en gros caractères : version 1 (code 1), puis version 2 (code 2) pour le test 9.

## 2. Gestes humains de mise en place

À faire dans cet ordre, avant de toucher à la tablette. Chaque geste est fait par le product owner titulaire ou par la personne qu'il désigne. Aucun agent ne le fait, même en brouillon.

### Exigences minimales des trois comptes (H1, H2, H3)

Le compte ManageEngine peut verrouiller, effacer ou installer une app en silence sur toutes les tablettes. Le compte Google de liaison tient l'entreprise Android Enterprise. Le compte de réactivation débloque une tablette réinitialisée. Ils sont traités comme un accès d'administration de production :

1. **Second facteur par application d'authentification ou par clé de sécurité.** Jamais par SMS. Aucun numéro de téléphone n'est déclaré comme second facteur.
2. **Codes de secours** imprimés ou notés à la création, remis au **product owner titulaire**, qui les garde hors du dépôt, hors des issues et hors de toute messagerie.
3. **Récupération** : par les codes de secours et une adresse professionnelle (boîte d'ABI, ou de Kanuuren SUARL après transfert ; pour H3, adresse professionnelle de Kanuuren SUARL dès la création), jamais personnelle. **Aucun téléphone de récupération ni numéro de connexion** : un code envoyé par SMS rouvrirait la voie exclue au point 1. Si un service impose un numéro, une ligne professionnelle dédiée, jamais la SIM d'une tablette ni un numéro publié.
4. **Aucun partage des identifiants**, et chaque action est imputable à une seule personne. Le compte ManageEngine est nominatif au technicien : une personne qui a besoin d'une action dans la console la demande au technicien. En urgence seulement, le product owner titulaire peut reprendre le compte avec les codes de secours. Il note cet usage dans #13 (date, auteur, motif), puis applique le point 6 (changement du mot de passe et du second facteur).
5. **Journal d'audit.** Au contrôle J+30 (section 6), relire le journal des actions de la console ManageEngine et l'activité de sécurité des deux comptes Google. Exporter et conserver le journal de la console, si l'édition Free le permet, à l'endroit choisi par le product owner titulaire, hors du dépôt.
6. **Départ du technicien.** Le jour même, le product owner titulaire, avec les codes de secours :
   - change le mot de passe et remplace le second facteur des comptes que le technicien utilisait ;
   - fait passer le compte ManageEngine à l'adresse professionnelle du technicien suivant, si Zoho le permet (à vérifier pendant l'essai), sinon le garde sous son contrôle jusqu'à la désignation du suivant ;
   - vérifie dans le journal d'audit les dernières actions du technicien sortant ;
   - régénère les codes de secours et le code QR d'enrôlement.
7. **Titulaire et transfert** (ADR 0048, point 5 ; ADR 0053) : le compte de réactivation (H3) est **au nom de Kanuuren SUARL dès sa création**. Les comptes ManageEngine (H1) et Android Enterprise (H2) sont à ABI pendant l'essai (à confirmer, ADR 0053) et **transférés à Kanuuren SUARL à la commande en série**, avant l'enrôlement des tablettes de série. La procédure de transfert sans réenrôlement est à établir pendant l'essai (section 7, point 1).

- [ ] Les trois comptes respectent les points 1 à 4, vérifiés le jour de leur création

### H1. Compte Zoho et ManageEngine MDM sur le centre de données européen

1. Ouvrir l'inscription à ManageEngine MDM Plus Cloud depuis le site européen (console attendue : `mdm.manageengine.eu`).
2. Créer le compte avec l'**adresse professionnelle nominative du technicien d'ABI** (compte d'ABI pendant l'essai, transféré à Kanuuren SUARL à la commande en série), et non une adresse personnelle ni une adresse partagée.
3. **Pays et centre de données.** Le pays est présélectionné d'après l'adresse IP, et il détermine le centre de données. Avant de valider, vérifier que le compte sera créé sur le centre **Europe** (Amsterdam et Dublin). En cas de doute, s'arrêter et demander au support de ManageEngine plutôt que de créer un second compte.
4. Lire et accepter les conditions de Zoho et de ManageEngine. Garder leur version datée ou une capture pour le dossier CDP (M10).
5. Activer la validation en deux étapes sur le compte Zoho, par application d'authentification ou clé de sécurité. Déclarer une adresse de récupération professionnelle, sans téléphone de récupération (point 3). Remettre les codes de secours au product owner titulaire.
6. Relever pour l'issue #13 :
   - l'adresse de la console après connexion ;
   - le centre de données indiqué dans les réglages du compte ;
   - l'édition affichée (« Trial » puis « Free ») et la date de fin de l'essai.

- [ ] Compte créé sur le centre Europe, preuve jointe (capture sans identifiant)
- [ ] Validation en deux étapes active, sans SMS ; codes de secours remis au product owner titulaire
- [ ] Conditions acceptées et conservées pour le dossier CDP

### H2. Liaison Android Enterprise (Managed Google Play)

1. Dans la console : Enrollment, puis Android, puis Android Enterprise, et « Configure ».
2. Se connecter avec un **compte Google dédié à cette liaison**, au nom d'ABI pendant l'essai, qui respecte les exigences minimales ci-dessus (second facteur par application ou clé de sécurité, codes de secours au product owner titulaire, récupération professionnelle). Ce ne doit être ni un compte personnel ni le compte du titulaire des stores (`contact@fidju.sn`, ADR 0036).
3. Accepter le contrat de Managed Google Play.
4. Relever le nom de l'entreprise Android Enterprise créée.

Le transfert à Kanuuren SUARL est fixé à la commande en série (ADR 0048, point 5 ; ADR 0053). Reste à établir avant la mise en série (section 7) : comment le faire. Si le compte Google de liaison ne peut pas être transmis, un changement de liaison obligerait sans doute à réenrôler toutes les tablettes.

- [ ] Liaison faite, nom de l'entreprise relevé
- [ ] Compte Google de liaison noté hors du dépôt, avec sa méthode de récupération

### H3. Compte Google de réactivation (eFRP)

1. [H] Créer un **compte Google dédié à la réactivation des tablettes, au nom de Kanuuren SUARL** (ADR 0048, point 5 ; ADR 0053), par M. THIAM ou la personne qu'il désigne, en présence du product owner titulaire, jamais un compte personnel ni un compte déjà utilisé à autre chose. Il respecte les exigences minimales ci-dessus (inchangées), avec une adresse de récupération professionnelle de Kanuuren SUARL. À la création, le product owner titulaire change aussitôt le mot de passe, inscrit son application d'authentification comme second facteur et génère les codes de secours : le créateur ne connaît plus le mot de passe. Le product owner titulaire garde ensuite le mot de passe, le second facteur et les codes de secours pour le compte de Kanuuren SUARL jusqu'à la commande en série (ADR 0053), où la garde passe à une personne nommée de Kanuuren SUARL avec nouveau mot de passe, nouveau second facteur et codes régénérés. Pour une réactivation, il donne au technicien le mot de passe seulement pour cette réactivation, et le code du second facteur au moment de la connexion ; il change le mot de passe le jour même. La remise, sa date et son motif sont notés dans #13.
2. Relever son identifiant numérique de compte (21 chiffres), selon la marche décrite par ManageEngine : page de l'API Google People, `userId` égal à `me`, connexion avec ce compte.
3. Remettre au technicien l'adresse et l'identifiant numérique pour le profil eFRP (étape C8). Le mot de passe n'est pas dans la console.

- [ ] Compte de réactivation dédié, au nom de Kanuuren SUARL, prêt ; identifiant numérique relevé
- [ ] Second facteur sans SMS, codes de secours remis au product owner titulaire
- [ ] Identifiants disponibles le jour du test 14 (sans eux, la tablette d'essai reste bloquée)

### H4. Publication de l'app d'essai comme app privée

1. Dans la console : App Repository, puis Managed Google Play, puis « Add Google hosted app ».
2. Titre « FIDJU essai MDM ». Téléverser l'APK version 1 signé (P6), puis Create, et Save & Sync. Google valide en « up to 10 minutes ».
3. À la première publication, la console crée le compte développeur lié et demande une adresse pour les avis de la Play Console : donner l'adresse du technicien.
4. Pour Chrome : dans Managed Google Play, approuver l'app publique Google Chrome.

- [ ] App d'essai version 1 publiée et visible dans le dépôt d'apps de la console
- [ ] Chrome approuvé

### H5. Compte Google de test pour le test 14

1. Créer un **compte Google de test dédié à l'essai**, sans aucune donnée, au nom d'ABI, avec une adresse de récupération professionnelle. Il sert seulement à vérifier qu'un compte autre que celui de réactivation est refusé au test 14.
2. Ce n'est le compte personnel de personne, ni l'un des comptes H2 ou H3.
3. Il est supprimé à la fin de l'essai (section 6 bis).

- [ ] Compte de test dédié créé, noté hors du dépôt

## 3. Configuration cible dans la console

Faite par le technicien, avant l'enrôlement. Les intitulés suivent la documentation de ManageEngine et peuvent varier légèrement dans la console. Chaque profil est associé à un groupe « Essai FIDJU » qui contient la tablette.

### C1. Nom de l'appareil

- La tablette est nommée `essai-01` dans la console. Pour la série, ce sera l'identifiant FIDJU de la fiche `Tablet`.
- La configuration gérée reprend ce nom par la variable `%devicename%`.

### C2. Applications

| App | Paquet | Mode | Motif |
| --- | --- | --- | --- |
| FIDJU essai MDM | `sn.fidju.essaimdm` | Installée d'office, app du kiosque | App testée (en série : `sn.fidju.chauffeur`) |
| Google Chrome | `com.android.chrome` | Installée d'office, autorisée en arrière-plan, sans icône | Onglet de connexion Keycloak (E2) |
| Téléphonie système | à relever sur la tablette ; candidats sur Samsung : `com.android.server.telecom`, `com.android.phone`, `com.samsung.android.incallui` | Autorisée, masquée | Écran d'appel système, nécessaire à l'appel lancé par l'app (E3) |
| Composeur Samsung | `com.samsung.android.dialer` | **Non autorisé** au premier passage. S'il est requis pour que l'appel passe, l'ajouter en « masqué » et le noter au test 7. | E3 |
| Messages, Contacts, Paramètres, Play Store, autres navigateurs, Galaxy Store | — | Non autorisés | E3, sortie du kiosque |

La liste exacte des paquets de téléphonie Samsung est relevée dans la console (Default/System Apps) le jour de l'essai, puis reportée dans cette fiche.

### C3. Profil kiosque

- Type : **Single App Kiosk**, app `sn.fidju.essaimdm`.
- Barre d'état et son volet : bloqués. Notifications en en-tête : bloquées. Boutons Accueil et Applications récentes : bloqués.
- Boutons de volume : autorisés (volume des appels). Bouton marche : autorisé, pour pouvoir redémarrer.
- Sortie du kiosque : aucune pour l'utilisateur. Le code d'administration éventuel est fixé par le technicien et gardé hors du dépôt.

### C4. Restrictions

- Options pour les développeurs : **interdites**, ce qui empêche le déverrouillage OEM, condition de l'eFRP sous Android 14 et avant.
- Débogage USB : interdit. Installation depuis des sources inconnues : interdite. Transfert de fichiers par USB : interdit.
- Réinitialisation d'usine depuis les paramètres : interdite.
- Ajout d'utilisateurs ou de comptes : interdit. Démarrage en mode sans échec : interdit, si la console le propose.
- **SMS** : envoi et réception désactivés, si la console le propose. Voir le point 4 de la section 7 sur les SMS de secours.
- Appels sortants : **autorisés**. Les bloquer empêcherait l'appel lancé par l'app.
- Capture d'écran : autorisée pendant l'essai pour les preuves, **interdite en série**.
- Localisation de l'appareil : **activée** pour l'app, avec autorisation de position accordée d'office à `sn.fidju.essaimdm` (permissions d'exécution). Le service « Précision de la localisation Google » est mesuré avec et sans au test 10, puis coupé si le premier point reste bon sans lui (arbitrage du 7 novembre 2026).
- « Localiser mon appareil » de Google, et son équivalent Samsung s'il est présent : **inactifs**. Vérifiés au test 10.
- **Minimisation** (constat 11 de l'avis de conformité de la PR #223), pendant l'essai comme en série :
  - vue et prise en main à distance de l'écran (Remote View, Remote Control) : **désactivées** pour le groupe, si la console le permet ; à défaut, jamais utilisées et relevées au test 11 ;
  - apprentissage du clavier (texte prédictif personnalisé, mots appris, envoi de données de saisie) : **désactivé**, par la console ou par la configuration gérée du clavier Samsung si elle le permet. Sinon, relevé comme écart au test 11 ;
  - règles de Chrome de minimisation : voir C7.
- Mises à jour du système : fenêtre nocturne, par exemple de 2 h à 4 h, si l'édition Free le permet.

### C5. Date et heure (E6)

- Profil « Time and Date » : **date, heure et fuseau automatiques imposés**, selon le réseau. Fuseau attendu : `Africa/Dakar`, UTC+0.
- L'utilisateur ne peut pas modifier ce réglage.

### C6. Configuration gérée de l'app d'essai (E4)

Dans l'onglet « Configurations » de l'app, qui n'apparaît que si l'APK déclare ses paramètres :

| Clé proposée | Valeur d'essai |
| --- | --- |
| `keycloak_issuer` | `https://recette.fidju.sn/auth/realms/fidju` |
| `keycloak_client_id` | `fidju-tablette-%devicename%`, attendu `fidju-tablette-essai-01` |
| `api_base_url` | `https://recette.fidju.sn/api/v1` |

`fidju-tablette-essai-01` n'est qu'une valeur lue et affichée. **Aucun client de ce nom n'est créé dans Keycloak** (ADR 0040, point 12).

### C7. Configuration gérée de Chrome (E2)

Configuration gérée de l'app Chrome dans la console :

| Règle Chrome | Valeur | Motif |
| --- | --- | --- |
| `URLBlocklist` | `["*"]` | Tout est interdit par défaut |
| `URLAllowlist` | `["https://recette.fidju.sn/auth/realms/fidju/", "https://recette.fidju.sn/auth/resources/"]` | Pages de connexion du royaume `fidju` et ressources de leur thème, rien d'autre |
| `IncognitoModeAvailability` | `1` (désactivé) | — |
| `PasswordManagerEnabled` | `false` | Tablette partagée entre chauffeurs : aucun mot de passe mémorisé |
| `AutofillAddressEnabled`, `AutofillCreditCardEnabled` | `false` | — |
| `BrowserSignin` | `0` | Aucune connexion à un compte Google dans Chrome |
| `SyncDisabled` | `true` | — |
| `DeveloperToolsAvailability` | `2` | — |
| `DownloadRestrictions` | `3` (tout téléchargement bloqué) | — |
| `SearchSuggestEnabled` | `false` | — |
| `MetricsReportingEnabled` | `false` | Aucune statistique d'usage envoyée à Google |
| `UrlKeyedAnonymizedDataCollectionEnabled` | `false` | Aucune adresse visitée envoyée à Google |
| `SpellCheckServiceEnabled` | `false` | Aucune saisie envoyée au correcteur en ligne |
| `TranslateEnabled` | `false` | Aucune page envoyée au service de traduction |

En série, la liste autorisée prendra l'adresse de Keycloak de production.

### C8. Protection après réinitialisation (eFRP, E10)

- Profil « Factory Reset Protection » : adresse et identifiant numérique du compte de réactivation (H3).
- Vérifier dans la console que le profil est **appliqué** à la tablette avant le test 14. Sans lui, une tablette bloquée par la protection ne peut plus être réenrôlée, selon ManageEngine.

### C9. Localisation propre à la MDM (E11)

- Geo-tracking et historique des positions : **désactivés au niveau du compte**, dans les réglages généraux de la console, et pas seulement pour le groupe « Essai FIDJU ». À faire **avant l'enrôlement** (section 4).
- **Capture du réglage** jointe à #13, avec les champs de la section 0 masqués.
- Revérifiés au contrôle J+30 (section 6).
- Vérifier que le mode « appareil perdu » **n'est pas activé** : réglage de la console et profil, capture jointe à #13. Relever aussi, sans l'activer, si ce mode **exige d'activer la géolocalisation de tout le parc** : l'information sert à la conformité.

**Mode « appareil perdu »** : **exclu du pilote** (ADR 0048, point 5 ; ADR 0053). Il n'est pas utilisé, même pendant l'essai. Une tablette volée ou perdue est traitée par la révocation (ADR 0040, point 9 ; ADR 0041, point 1), le verrouillage et l'effacement à distance, et la protection après réinitialisation.

## 4. Enrôlement

0. Vérifier que la géolocalisation est coupée au niveau du compte et que sa capture est jointe à #13 (C9). Sinon, ne pas enrôler.
1. Dans la console : Enrollment, Android, Android Enterprise, puis afficher le **code QR d'enrôlement** du groupe « Essai FIDJU ». Y inclure le Wi-Fi si la console le propose.
   - Le code QR est affiché à l'écran de la console et lu directement par la tablette. Il n'est **jamais photographié, imprimé, joint ni envoyé** par messagerie.
   - S'il a circulé (photo, envoi, impression oubliée), le **régénérer** dans la console avant tout nouvel enrôlement, ce qui invalide l'ancien.
2. Tablette neuve allumée : sur le premier écran d'accueil, **toucher six fois** au même endroit. Le lecteur de code QR s'ouvre.
3. Se connecter au Wi-Fi si la tablette le demande, puis lire le code QR.
4. Accepter les écrans d'Android Enterprise. La tablette télécharge l'agent ManageEngine et devient appareil entièrement géré.
5. Dans la console, renommer l'appareil `essai-01` si ce n'est pas déjà fait.
6. Attendre l'application des profils : le kiosque s'ouvre sur l'app d'essai.

## 5. Tests

Pour chaque test : cocher la case, noter le résultat observé, joindre la preuve. **Un test « bloquant » en échec suspend la commande en série** (section 8).

| N° | Test | Bloquant |
| --- | --- | --- |
| 1 | Enrôlement par code QR | oui |
| 2 | Kiosque et sortie impossible | oui |
| 3 | Redémarrage et perte de réseau | oui |
| 4 | Configuration gérée lue | oui |
| 5a | Navigateur limité à Keycloak | oui |
| 5b | Connexion Keycloak complète (reportée) | oui, au moment de son passage |
| 6 | Appel lancé par l'app | oui |
| 7 | Composeur, journal d'appels et SMS inaccessibles | oui |
| 8 | Heure imposée | oui |
| 9 | Mise à jour de l'app à distance | oui |
| 10 | Position GPS de l'app, localisation MDM coupée | oui |
| 11 | Données visibles dans la console | non (relevé pour la conformité) |
| 12 | Verrouillage à distance | oui |
| 12b | Mode « appareil perdu » : **sans objet** (exclu du pilote, ADR 0053) ; seule vérification : il n'est pas activé (C9) | sans objet |
| 13 | Effacement à distance | oui |
| 14 | Réinitialisation hors console, réactivation bloquée par l'eFRP | oui |

Les tests 13 et 14 effacent la tablette. Ils se font **en dernier**, dans cet ordre, avec un réenrôlement entre les deux (section 4).

### Test 1. Enrôlement par code QR

- Attendu : la tablette s'enrôle sans saisie de compte Google par l'utilisateur. La console la montre « Managed », en mode appareil entièrement géré (Fully Managed, Device Owner), dans le groupe « Essai FIDJU ». L'app d'essai et Chrome s'installent sans geste. Le kiosque s'ouvre.
- À relever : durée de l'enrôlement, version d'Android, date du correctif de sécurité.
- [ ] Réussi — Résultat observé : ______

### Test 2. Kiosque et sortie impossible

Essayer, l'un après l'autre :

- les boutons ou gestes Accueil, Retour et Applications récentes ;
- le glissement depuis le haut de l'écran (volet) ;
- un appui long sur le bouton marche, puis chaque option proposée ;
- le bouton latéral programmable de la Tab Active5 (touche Active), si présent ;
- le branchement d'un câble USB à un ordinateur ;
- une notification ou un SMS reçus (envoyer un SMS au numéro de la tablette) ;
- le bouton « Ouvrir une adresse interdite » (Chrome ne doit pas devenir un moyen de sortie).

- Attendu : aucun de ces gestes ne fait quitter l'app d'essai, n'ouvre les paramètres ni ne fait apparaître une autre app. L'appui sur le bouton marche peut proposer Éteindre et Redémarrer, rien d'autre.
- [ ] Réussi — Résultat observé : ______

### Test 3. Redémarrage et perte de réseau

1. Redémarrer la tablette.
2. Passer en mode sans réseau (retirer la SIM et couper le Wi-Fi depuis le routeur), attendre 5 minutes, puis rétablir.

- Attendu : après le redémarrage, l'app d'essai s'ouvre seule, en kiosque, sans écran intermédiaire exploitable. Sans réseau, le kiosque tient. Au retour du réseau, la console revoit la tablette.
- [ ] Réussi — Résultat observé : ______

### Test 4. Configuration gérée lue (E4)

- Attendu : l'écran de l'app d'essai affiche exactement les trois valeurs de C6, avec `keycloak_client_id` égal à `fidju-tablette-essai-01`, ce qui prouve la substitution de `%devicename%`.
- Puis : changer la valeur de `api_base_url` dans la console (par exemple ajouter `/essai`), et noter le délai avant que l'app affiche la nouvelle valeur. Remettre la valeur initiale.
- [ ] Réussi — Résultat observé (et délai) : ______

### Test 5a. Navigateur limité à la page de Keycloak (E2)

1. Bouton « Ouvrir la page de connexion ».
   - Attendu : la page de découverte OIDC du royaume `fidju` de la recette s'affiche dans un onglet, puis on revient à l'app par Retour, toujours en kiosque.
2. Bouton « Ouvrir une adresse interdite ».
   - Attendu : Chrome affiche une page de blocage par l'administrateur.
3. Dans l'onglet ouvert : essayer de taper une autre adresse, d'ouvrir un nouvel onglet ou la navigation privée, ou de se connecter à un compte Google.
   - Attendu : impossible, ou bloqué.

- [ ] Réussi — Résultat observé : ______

### Test 5b. Connexion Keycloak complète (reporté)

À faire sur cette même tablette quand l'app chauffeur saura signer avec la clé du Keystore, et que le client `fidju-tablette-<tabletId>` aura été créé par le technicien selon l'ADR 0040 (points 8 et 12).

- Attendu : le formulaire de connexion s'affiche avec son thème, la saisie d'un compte de chauffeur fictif de recette ramène dans l'app (adresse de retour vers l'app non bloquée par Chrome), et aucun mot de passe n'est proposé à l'enregistrement.
- [ ] Réussi — Date et résultat observé : ______

### Test 6. Appel lancé par l'app (E3, ADR 0019)

1. Saisir le numéro du téléphone d'essai (P3), puis « Appeler le numéro d'essai ».
   - Attendu : **la tablette passe des appels vocaux sur la carte SIM**. C'est à confirmer pour ce modèle et cet opérateur, et c'est éliminatoire sinon. L'écran d'appel système s'affiche et l'appel aboutit, avec un son correct dans les deux sens au haut-parleur. Raccrocher ramène à l'app, en kiosque.
2. Pendant l'appel, essayer d'ouvrir le clavier numérique, les contacts ou l'ajout d'un appel depuis l'écran d'appel.
   - Attendu : rien n'ouvre le composeur complet ni les contacts. Noter ce que l'écran d'appel permet.
3. Appeler la tablette depuis le téléphone d'essai.
   - Attendu : l'appel entrant peut être décroché. Noter si le numéro de l'appelant est affiché. L'ADR 0019 demande qu'il ne le soit pas : si l'écran d'appel l'affiche, le noter comme écart, à traiter par l'agent `mobile` et l'architecte.

- [ ] Réussi — Résultat observé : ______

### Test 7. Composeur, journal d'appels et SMS inaccessibles (E3)

1. Bouton « Ouvrir le composeur » (intention `ACTION_DIAL`).
   - Attendu : rien ne s'ouvre, ou un refus. **ManageEngine signale que le composeur peut s'ouvrir par intention même exclu du kiosque** : c'est le point à trancher par cet essai.
2. Chercher tout chemin vers le journal d'appels : écran d'appel, notification d'appel manqué, volet.
   - Attendu : aucun.
3. Envoyer un SMS au numéro de la tablette.
   - Attendu : aucune notification ni aucune app de messages accessible. Noter si le SMS est reçu par le système (vérification dans la console ou après la fin de l'essai).
4. Si le composeur a dû être autorisé en « masqué » pour que le test 6 passe, refaire les points 1 et 2 et noter le résultat.

- [ ] Réussi — Résultat observé : ______

L'effacement du journal d'appels par l'app à la fin de chaque course (ADR 0019) n'est pas testé ici : il dépend du chiffrage de l'agent `mobile` sur la permission d'écriture du journal d'appels pour une app privée.

### Test 8. Heure imposée (E6, ADR 0040 point 7)

- Attendu : l'app affiche « heure automatique : activée », le fuseau `Africa/Dakar` et un écart de moins de 5 secondes avec l'en-tête `Date` de la recette. Aucun chemin ne permet de changer l'heure (test 2).
- Après le test 3 (redémarrage sans réseau, puis retour du réseau) : l'écart redevient inférieur à 5 secondes.
- [ ] Réussi — Résultat observé (écart) : ______

### Test 9. Mise à jour de l'app à distance (E7, E8)

1. [H] Dans la console : modifier l'app privée « FIDJU essai MDM », téléverser l'APK version 2 signé avec la même clé (code de version 2), puis Save & Sync.
2. Ne rien toucher sur la tablette.

- Attendu : la version 2 s'installe sans aucun geste sur la tablette. L'app se rouvre en kiosque. La configuration gérée est conservée.
- À relever : délai entre la publication et l'affichage de « version 2 » sur la tablette.
- [ ] Réussi — Résultat observé (délai) : ______

### Test 10. Position GPS de l'app, localisation MDM coupée (E11)

Mesures à l'extérieur, au même endroit, tablette redémarrée avant chaque série pour partir sans position en mémoire. Trois essais par série.

1. **Avec** « Précision de la localisation Google » activé : ouvrir l'app d'essai et noter le délai de première position et la précision.
   - Attendu : une position est obtenue, sans demande d'autorisation à l'écran.
2. **Sans** ce service (coupé par la console si elle le propose ; sinon, noter comment le réglage a été changé) : mêmes mesures.
3. Comparer. Critère proposé de « premier point bon » : moins de 60 secondes à l'extérieur et une précision de 20 m ou mieux.
   - Si le premier point reste bon sans le service : **le laisser coupé** dans la configuration cible (C4), comme l'a décidé le product owner titulaire le 7 novembre 2026.
   - Sinon : le **signaler à l'agent `conformite`** avec les mesures. Ce flux vers Google (relevés Wi-Fi et d'antennes) devra alors entrer au registre et dans la note d'information des chauffeurs. Aucune décision n'est prise seul.
4. Vérifier que « Localiser mon appareil » de Google, et son équivalent Samsung s'il existe, est **inactif** (état relevé dans la console ou dans le volet des applications de la console).
5. Dans la console, page de l'appareil, et dans tout écran de carte ou d'historique.
   - Attendu : **aucune position** ni aucun historique de position de la tablette dans la console.

| Série | Délai de première position (3 essais) | Précision |
| --- | --- | --- |
| Avec « Précision de la localisation Google » | ______ | ______ |
| Sans | ______ | ______ |

- [ ] Réussi — Résultat observé, et choix retenu pour le service : ______

### Test 11. Données visibles dans la console (E12, relevé pour la conformité)

Relever, sans les recopier dans la fiche, la **liste des types de données** que la console affiche ou garde pour la tablette. Cocher chaque type vu :

- [ ] modèle, numéro de série, IMEI
- [ ] **ICCID** de la carte SIM (numéro gravé sur la carte)
- [ ] **numéro d'appel** de la carte SIM. C'est le numéro que voit le passager quand la tablette l'appelle (ADR 0019).
- [ ] **IMSI** (identifiant de l'abonné)
- [ ] opérateur, réseau, itinérance
- [ ] adresse IP, réseau Wi-Fi (nom, adresse matérielle)
- [ ] version d'Android, correctif de sécurité, versions des apps, applications installées
- [ ] état de conformité, dernière connexion
- [ ] journal des actions faites depuis la console (verrouillage, effacement)
- [ ] autres : ______

Relever aussi :

- [ ] si la console active ou exige **Samsung Knox** (enrôlement Knox, licence Knox, agent Knox installé) : dans ce cas, Samsung devient un destinataire possible de données de la tablette ;
- [ ] si la vue ou la prise en main à distance de l'écran, et l'apprentissage du clavier, ont pu être désactivés (C4). Sinon, l'écart est noté ici.

- Attendu : la liste est remise à l'agent `conformite` pour le registre des traitements et le dossier CDP (M10).
- [ ] Liste remise — Remarques : ______

### Test 12. Verrouillage à distance (E9)

1. Depuis la console : commande de verrouillage (Remote Lock). Si un code est demandé, il est fixé par le technicien et gardé hors du dépôt.
   - Attendu : la tablette se verrouille en moins d'une minute, avec réseau mobile seul (Wi-Fi coupé).
2. Déverrouiller avec le code.
   - Attendu : retour au kiosque.

- [ ] Réussi — Résultat observé (délai) : ______

### Test 12b. Mode « appareil perdu » : sans objet

Le mode « appareil perdu » est exclu du pilote (ADR 0048, point 5 ; ADR 0053). Ce test n'est pas fait, y compris à titre facultatif. Il reste à vérifier, au test 12 et au contrôle J+30, que le mode n'est pas activé et qu'aucune position n'apparaît dans la console (C9).

- [ ] Mode « appareil perdu » non activé, capture jointe à #13

### Test 13. Effacement à distance (E9, ADR 0040 point 9)

1. Wi-Fi coupé, réseau mobile seul. Depuis la console : effacement complet (Complete Wipe). Relever les options proposées, notamment toute option liée à la protection après réinitialisation.
   - Attendu : la tablette s'efface et redémarre sur l'écran d'accueil d'un appareil neuf. L'app d'essai et ses données ont disparu.
2. Noter si, au redémarrage, la tablette demande le compte de réactivation (eFRP). Selon l'option choisie, ce n'est pas forcément le cas après un effacement lancé par la console. C'est à noter, sans échec.
3. Réenrôler la tablette (section 4) et vérifier que le profil eFRP est de nouveau appliqué (C8).

- [ ] Réussi — Résultat observé : ______

### Test 14. Réinitialisation hors console, réactivation bloquée par l'eFRP (E10)

Ce test simule un voleur qui réinitialise la tablette par ses boutons. **Ne le lancer que si le profil eFRP est appliqué (C8) et que les identifiants du compte de réactivation sont disponibles (H3).**

1. Tablette éteinte : démarrer en mode de récupération par la combinaison de boutons de Samsung, puis « Wipe data / factory reset ».
2. Au redémarrage, à l'étape de vérification du compte, essayer le **compte Google de test dédié** (H5). N'utiliser aucun compte personnel.
   - Attendu : **refusé**.
3. Essayer sans compte (passer l'étape).
   - Attendu : impossible.
4. [H] Saisir le compte de réactivation (H3).
   - Attendu : accepté, la tablette poursuit sa mise en route.
5. Réinitialiser une dernière fois et réenrôler par code QR, pour rendre la tablette prête à l'usage ou à de nouveaux tests.

- [ ] Réussi — Résultat observé : ______

## 6. Contrôle à J+30, une fois le compte passé en édition Free

À faire à la fin de la période d'essai de ManageEngine, quand la console affiche l'édition « Free ».

- [ ] Console : édition « Free » affichée, tablette toujours gérée, centre de données toujours Europe
- [ ] Profils toujours présents et modifiables : kiosque, restrictions, date et heure, eFRP, configuration gérée de l'app et de Chrome
- [ ] Test 4 rejoué (changement d'une valeur de configuration gérée)
- [ ] Test 9 rejoué avec une version 3 de l'app d'essai
- [ ] Test 12 rejoué (verrouillage)
- [ ] Commande d'effacement toujours proposée par la console (sans la lancer, sauf si l'on veut rejouer le test 13)
- [ ] Profil eFRP toujours appliqué
- [ ] Géolocalisation toujours **coupée au niveau du compte** (C9) : nouvelle capture du réglage jointe à #13
- [ ] **Aucune position** ni aucun historique de position de la tablette dans la console (page de l'appareil, cartes, rapports)
- [ ] « Précision de la localisation Google » dans l'état retenu au test 10 ; « Localiser mon appareil » toujours inactif
- [ ] **Journal d'audit** de la console relu (aucune action inattendue) et exporté, s'il est exportable, à l'endroit choisi par le product owner titulaire, hors du dépôt
- [ ] Mode « appareil perdu » toujours non activé
- [ ] Activité de sécurité des comptes Google de liaison (H2) et de réactivation (H3) relue
- [ ] Second facteur sans SMS toujours en place sur les trois comptes (H1, H2, H3)

Si une fonction disparaît en édition Free, le noter et le signaler au product owner titulaire. L'édition Professional est **décidée à la commande en série** (ADR 0048, point 5 ; ADR 0053) : la suite (passage à Professional, ou repli sur AppTec360, comparatif, section 9) revient au product owner titulaire à ce moment.

## 6 bis. Fin de l'essai

À faire après le contrôle J+30, ou plus tôt si l'essai est arrêté.

1. **Tablette.**
   - Si elle rejoint un tricycle : la réinitialiser, créer sa fiche `Tablet` au back-office, puis la réenrôler par un **nouveau** code QR sous son **identifiant de série**, c'est-à-dire l'identifiant FIDJU de sa fiche (C1). Son client Keycloak est créé ensuite par le technicien (ADR 0040, point 8).
   - Sinon : la réinitialiser et la ranger, désenrôlée, avec la protection eFRP en place.
2. **Console.** Supprimer la fiche de l'appareil `essai-01`. Retirer l'app d'essai `sn.fidju.essaimdm` des groupes. Relever si une app privée peut être retirée de Managed Google Play, sinon la laisser indisponible.
3. **Comptes.** Supprimer le compte Google de test (H5). Garder les comptes H1, H2 et H3, qui servent au pilote ; H1 et H2 passent à Kanuuren SUARL à la commande en série (section 7, point 1).
4. **Issue #13.** Retirer les preuves devenues inutiles (photos d'écrans intermédiaires, doublons). Ne garder que la fiche remplie, les captures des réglages C9, et les preuves des tests bloquants, toutes masquées selon la section 0.
5. **Carte SIM d'essai.** La réaffecter à un tricycle ou la suspendre, selon la décision du product owner titulaire.

- [ ] Fin d'essai faite — Date : ______

## 7. Points à suivre pendant l'essai

1. **Transfert à Kanuuren SUARL à la commande en série** (ADR 0048, point 5 ; ADR 0053), des comptes ManageEngine (H1) et Android Enterprise (H2) ; le compte de réactivation (H3) est déjà au nom de Kanuuren SUARL. Vérifier avec le support de ManageEngine comment transférer le compte (H1) et l'entreprise Android Enterprise (H2) sans réenrôler les tablettes, et que le profil eFRP reste valide après le transfert (il pointe vers le compte H3, qui ne change pas). Le transfert se fait avant l'enrôlement des tablettes de série : seule la tablette d'essai risque d'être réenrôlée. Si le transfert est impossible, créer les comptes au nom de Kanuuren SUARL avant la mise en série et réenrôler la tablette d'essai.
2. **Identifiant de paquet de l'app chauffeur.** Vérifier si la publication de `sn.fidju.chauffeur` comme app privée depuis la console empêcherait sa publication future depuis la Play Console de Kanuuren SUARL (question 4 du comparatif).
3. **Permission d'écriture du journal d'appels** pour une app privée distribuée par la MDM : chiffrage par l'agent `mobile` (ADR 0019).
4. **SMS de secours.** Le dossier de conception prévoit des SMS de secours (§7). S'ils doivent atteindre la tablette, la désactivation des SMS (C4) est à revoir : le choix revient au product owner titulaire.
5. **Masquage du numéro entrant** (test 6, point 3) : écart éventuel à l'ADR 0019, à porter par l'agent `mobile` et l'architecte.

## 8. Critères pour la commande en série

La commande en série de Galaxy Tab Active5 SM-X306B est proposée au product owner titulaire si, et seulement si :

1. Les tests 1, 2, 3, 4, 5a, 6, 7, 8, 9, 10, 12, 13 et 14 sont réussis, preuves jointes.
2. La tablette passe des appels vocaux sur la carte SIM de l'opérateur retenu, avec un son correct (test 6).
3. Aucun chemin ne mène au composeur complet, au journal d'appels ni aux SMS (test 7). Une autorisation du composeur en « masqué » est acceptable seulement si le test 7 reste réussi.
4. Le contrôle à J+30 confirme que l'édition Free garde ces fonctions. L'édition Professional se décide **à cette commande** (ADR 0048, point 5 ; ADR 0053) : tout manque relevé en édition Free, avec le budget de repli, est posé au product owner titulaire avec la demande de commande.
5. Le centre de données Europe est confirmé. La localisation propre à la MDM est coupée au niveau du compte, captures jointes avant l'enrôlement et à J+30 (C9, section 6). Le choix sur « Précision de la localisation Google » est fait, ou signalé à l'agent `conformite` (test 10). La liste des données du test 11 est remise à l'agent `conformite`.
6. Les exigences minimales des trois comptes sont en place, et le journal d'audit a été relu à J+30 (section 2, section 6).
7. La version d'Android et la date du correctif de sécurité relevées sont récentes, et le constructeur assure encore des mises à jour pour ce modèle. Ce point est à vérifier sur la page de Samsung au moment de la commande.
8. Les points 1 et 2 de la section 7 ont une réponse : transfert à Kanuuren (au plus tard à cette commande) et identifiant de paquet de l'app chauffeur.
9. Le mode « appareil perdu » est vérifié non activé (C9, test 12b sans objet), et la décision sur l'édition Professional est prise (point 4).

Les critères physiques (fixation antivol, alimentation câblée, lisibilité au soleil, tenue à la chaleur et à la poussière) relèvent du technicien terrain et de l'issue #13. Ils ne sont pas couverts par cette fiche.

Le test 5b ne bloque pas la commande. Il bloque la mise en service auprès des chauffeurs.

## 9. Fiche remplie

| Élément | Valeur |
| --- | --- |
| Date de l'essai | ______ |
| Technicien | ______ |
| Version d'Android, correctif de sécurité | ______ |
| Opérateur de la carte SIM | ______ |
| Paquets de téléphonie autorisés (C2) | ______ |
| Tests réussis / en échec | ______ |
| Date du contrôle à J+30 | ______ |
| Avis de l'agent `devops` | ______ |
| Décision du product owner titulaire sur la commande en série | ______ |

— Équipe FIDJU (agent devops)
