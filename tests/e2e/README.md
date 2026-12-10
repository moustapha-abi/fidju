# Scénarios de bout en bout — critères de sortie G2 (L1-QA-01)

- Établi le 4 décembre 2026 par l'agent `qa`, partie 1 de L1-QA-01 (issue #510) : **catalogue des scénarios**, sans code de test.
- État relevé sur `main` au commit `0a15dff2` (contrat d'API 3.19.3).
- Partie 2, tranche 1 (5 décembre 2026) : premiers scénarios automatisés du critère 3, par l'API et STOMP. Voir la section 6, « Exécution automatisée ». Le catalogue des sections 1 à 5 est inchangé, à l'exception de l'état du critère 3 dans la synthèse.
- Partie 2, tranche suivante (10 décembre 2026) : scénarios automatisés des critères 7 (remise de caisse) et 4 (course hélée), par l'API et STOMP. Voir la section 6.5 (tableau, lignes G2-4 et G2-7) et la section 6.11. Même règle : le catalogue des sections 1 à 5 est inchangé, à l'exception de l'état des critères 4 et 7 dans la synthèse.
- Partie 2, tranche suivante (10 décembre 2026) : scénarios automatisés du critère 5 (positions des tricycles), partie API et STOMP, avec un seul tricycle. Voir la section 6.5 (lignes G2-5) et la section 6.12. Même règle : catalogue inchangé, à l'exception de l'état du critère 5 dans la synthèse.
- Sources : dossier de conception, section 11 (les 8 critères de sortie du lot 1) ; `docs/backlog/lot-1.md` ; `docs/backlog/planning-lot-1.md` (sections 1 à 3) ; ADR 0009, 0011, 0012, 0039, 0049, 0052, 0056, 0061, 0062, 0063, 0064, 0065, 0066, 0069, 0070, 0071, 0072, 0074, 0075 ; `docs/api/websocket.md` ; `infra/README.md`, `infra/recette/README.md`, `infra/runbooks/sauvegarde-restauration.md` ; `backend/README.md`.
- Ce catalogue ne fixe aucune règle métier. Une valeur que le titulaire n'a pas arrêtée s'écrit « à saisir par le titulaire », avec sa source.

## 1. Synthèse

Légende des états (au 4 décembre 2026) :

- **DEV** : exécutable sur la pile de développement avec les faux fournisseurs (`infra/docker-compose.yml`, cœur en profil `dev`), sous réserve des préalables de la section 3.
- **RECETTE** : exécutable en recette seulement (`https://recette.fidju.sn`, ou matériel et fournisseur réels).
- **DÉPEND** : dépend de l'issue ou de la pull request citée.

Chaque scénario distingue, quand il y a lieu, la **partie API** (cœur, back-office, STOMP : jouée par script sur le contrat) et la **partie appareil** (app passager, app chauffeur sur le téléphone du tricycle).

| Critère G2 | Scénarios | État | Blocage |
| --- | --- | --- | --- |
| 1. App passager installable en test (Google Play, TestFlight) | G2-1.1 à G2-1.5 | 1.4 et 1.5 : DEV (simulateur ou appareil, sans serveur). 1.1 : DÉPEND (diffusion des APK de recette). 1.2 et 1.3 : DÉPEND | Comptes des stores, D-U-N-S (#11) ; APK de recette (#433, PR #441 et #450) ; réserve iOS de l'ADR 0070 |
| 2. Course de l'app attribuée, suivie, encaissée, notée (Android et iOS) | G2-2.1 à G2-2.13 | Partie API : DEV (préalable P2). Partie appareil : DÉPEND | Routes `requestOtp` et `verifyOtp` absentes du cœur ; suivi côté passager (#502, #506) ; app chauffeur absente (#402, #484, #396, #286) ; Wave (#268, L0-H3 #12) ; FCM (#372) ; SMS réel (L0-H9) |
| 3. Course saisie par l'opérateur, même cycle | G2-3.1 à G2-3.4 | Back-office et cœur : DEV. SMS réels : RECETTE. Cycle côté chauffeur par l'API : DEV (P2 par script) ; sur l'app chauffeur : DÉPEND. **Automatisés (API et STOMP, partie 2)** : G2-3.1 étapes 1 à 5, G2-3.3 étape 3, G2-3.4 étapes 1 à 4 (section 6) | App chauffeur (#402, #484) ; SMS réels : écrit de Kanuuren SUARL (L0-H9), secrets LAfricaMobile (fiche de la PR #75) |
| 4. Course hélée démarrée et encaissée depuis la tablette | G2-4.1 à G2-4.4 | Partie API : DEV. Partie téléphone : DÉPEND. **Automatisés (API et STOMP)** : G2-4.1 (nominal et variante destination à la fin), G2-4.2 (sans service ouvert) (section 6.5) ; G2-4.3 (partie API) et G2-4.4 non joués | Bouton unique et file locale de l'app chauffeur (#396) ; téléphone d'essai (ADR 0056) |
| 5. Les 8 tricycles remontent leur position pendant tout le service | G2-5.1 à G2-5.6 | Partie API et carte : DEV. Envoi réel : DÉPEND. Terrain : RECETTE (humain). **Automatisés (API et STOMP, un seul tricycle)** : G2-5.1, G2-5.3 (coupure simulée par le renvoi d'un lot en file), G2-5.4 (étapes 1 à 4 côté API), G2-5.5 (base neuve seulement) (section 6.5) ; G2-5.2 et G2-5.6 non joués | Envoi des positions de l'app chauffeur (issue #123, partie 4) ; 8 téléphones posés (L0-H4, L0-H5) ; fermeture du service oublié (#24) |
| 6. Tablette éteinte ou déconnectée : alerte au gestionnaire | G2-6.1 à G2-6.5 | Partie API : DEV, après saisie du délai. Téléphone réel : DÉPEND. **Automatisés (API et STOMP, un seul tricycle)** : G2-6.1, G2-6.2, G2-6.3 et G2-6.4 (base neuve seulement) (sections 6.5 et 6.13) ; G2-6.5 non joué | Délai « tablette silencieuse » à saisir par le titulaire (issue #202, question 1) ; envoi des positions de l'app chauffeur |
| 7. Remise de caisse saisie, rapprochée, validée | G2-7.1 à G2-7.8 | Partie API et back-office : DEV. 7.4 : DÉPEND. Partie téléphone : DÉPEND. **Automatisés (API)** : G2-7.1 (et variante montant nul), 7.2, 7.5, 7.6 (sans le comptage des lignes de trace), 7.7 (section 6.5) ; 7.3, 7.4, 7.8 non joués | Fermeture de service et encaissement de l'app chauffeur (#396) ; Wave (#268) pour 7.4 |
| 8. Sauvegarde et restauration testées en recette | G2-8.1 à G2-8.4 | 8.1 : DEV (script et job CI existants). 8.2 à 8.4 : RECETTE | Activation de l'extension de sauvegarde en recette, geste humain (#469, ADR 0074) ; suivi #508 |

**Pull requests ouvertes citées.** #396, #402, #484, #502, #506 et #508 sont des pull requests ouvertes au 4 décembre 2026, non fusionnées dans `main` : un scénario qui en dépend reste « dépend de » jusqu'à leur fusion.

## 2. Conventions

- **Données fictives seulement.** Numéros de test au format du contrat (`+221` suivi de 9 chiffres, motif `^\+221[0-9]{9}$`), jamais le numéro d'une personne réelle. Ils viendront d'une liste unique tenue dans `tests/e2e/` (partie 2), à faire valider par le titulaire comme n'appartenant à personne. En recette avec SMS réel, seuls les numéros de la liste fermée de l'équipe, tenue hors du dépôt, reçoivent un SMS ; le crédit d'essai est de 80 SMS (ADR 0062) : chaque scénario qui provoque un envoi réel le dit. Aucun compte Wave ni Orange Money réel : paiement Wave sur bouchon, ou environnement de test du fournisseur (ADR 0009, L1-PAY-02).
- **Comptes de la pile de développement.** `passager-test`, `fdj-0001` (chauffeur), `operateur-test`, `gestionnaire-test`, `support-test`, `admin-test` et les clients de tablette `fidju-tablette-dev-1` à `-3` : voir `infra/README.md`, section « Comptes de test ». Aucun mot de passe ni secret n'est recopié ici ni dans les preuves. En recette, les comptes sont ceux de `infra/recette/README.md`, saisis par le titulaire.
- **Heure.** Les heures s'écrivent et s'affichent en `Africa/Dakar` ; le serveur garde l'UTC, et une preuve donne les deux quand elles diffèrent (ici elles coïncident, mais la preuve le précise).
- **Montants.** Francs CFA entiers (XOF), jamais de décimale. Tarif unique : 500 FCFA (ADR 0007), lu par `getCurrentFare` et non codé dans le scénario.
- **Langue.** Français seul (ADR 0057). Expéditeur des SMS « Fidju », sans préfixe, textes sans accent (ADR 0062).
- **Preuves.** Une étape n'est « passée » que si sa preuve est jointe au rapport de recette (`docs/rapports/recette/modele-rapport-recette.md`). Types : **JRN-API** (échanges HTTP, en-têtes `Idempotency-Key` et `Idempotent-Replayed`, sans jeton) ; **TRAMES** (trames STOMP reçues : `type`, `messageId`, `revision`) ; **CAP** (capture d'écran avec l'heure de Dakar visible) ; **VID** (vidéo courte d'un appareil) ; **SQL** (lecture d'un témoin sur base jetable de dev ou de recette, jamais de données réelles) ; **JRN-CŒUR** (extrait du journal du cœur : numéros masqués, jamais de code ni de jeton).
- **Identifiants.** `G2-<critère>.<n>`, stables : on ajoute à la suite, on ne renumérote pas. Un scénario retiré garde son numéro, marqué « retiré ».
- **Clés d'idempotence.** Tout appel d'écriture porte `Idempotency-Key` (UUID). Un rejeu avec la même clé et le même corps rend la même réponse avec `Idempotent-Replayed: true` ; la même clé avec un autre corps rend `422 IDEMPOTENCY_KEY_REUSED`. Exceptions du contrat (section « Idempotence » de `docs/api/openapi.yaml`) : `verifyOtp` ne porte pas l'en-tête et ne mémorise jamais sa réponse (jetons) ; une vérification rejouée après un succès reçoit `422 OTP_EXPIRED`, sans nouveaux jetons ni second compte. Un appel anonyme de `createPriceEstimate` ignore la clé et ne mémorise rien. Les réponses 5xx et `429` ne sont jamais mémorisées : un renvoi avec la même clé est traité de nouveau. Pour `openShift`, `submitPositions`, `acceptDispatchOffer` et `declineDispatchOffer`, la même clé rejouée depuis une autre tablette rend `422 IDEMPOTENCY_KEY_REUSED` ; le rejeu d'une acceptation réussie rend la course dans son état actuel.
- **Sujets STOMP** (`/ws`, `docs/api/websocket.md`) : `/topic/fleet/positions` (`VEHICLE_POSITION`), `/topic/fleet/rides` (`RIDE_STATUS_CHANGED`, `RIDE_UPDATED`, `PAYMENT_TIMEOUT` ; l'administrateur n'y est pas admis), `/topic/alerts` (`ALERT_RAISED`, `ALERT_UPDATED`), `/topic/rides/{rideId}/status`, `/topic/rides/{rideId}/driver-position` (`DRIVER_POSITION`), `/user/queue/dispatch/offers`.

## 3. Préalables communs

- **P1 — Pile.** `docker compose -f infra/docker-compose.yml up -d`, `infra/scripts/check-stack.sh`, puis le cœur depuis `backend/` en profil `dev` (`backend/README.md`, « Construire, tester, lancer »). Faux fournisseurs : SMS (`fake`, rien n'est envoyé), push (`fake` ou aucun envoi), itinéraires (`fake` par défaut, `osrm` possible avec le service OSRM de la pile).
- **P2 — Identités.** Passager, opérateur, gestionnaire, support, administrateur : jeton par le client de développement `fidju-dev-cli` (`infra/README.md`). **Chauffeur : fait par script** (`tests/e2e/outils/chauffeur.ts`, section 6.10). Le cœur refuse un jeton `DRIVER` qui ne vient pas d'un client `fidju-tablette-<tabletId>` (`403 TABLET_IDENTITY_REQUIRED`, `backend/README.md`, « Tablette appelante ») ; le royaume de développement ne contient que `fidju-tablette-dev-1` à `-3` (flux client, rôle `TABLET`) et `fidju-dev-cli`. La préparation, rejouable, crée ou retrouve par les routes publiques du cœur une tablette fictive (`createTablet`), un véhicule (`createVehicle`), leur association (`assignTabletToVehicle`) et un compte chauffeur (`createUser`) ; puis, par l'API d'administration du Keycloak de développement, le client public `fidju-tablette-<tabletId>` à connexion directe par mot de passe et un utilisateur dont l'identifiant est celui de l'annuaire du cœur (le fournisseur d'administration par défaut est `fake`, `FIDJU_KC_ADMIN_PROVIDER` : il n'écrit rien dans Keycloak et invente l'identifiant). Rien n'est écrit dans `infra/keycloak/realm-fidju.json` ni dans la recette. La connexion réelle du chauffeur sur le téléphone (code d'autorisation avec PKCE) relève de #402 et #484 et n'est pas jouée ici.
- **P3 — Paramètres à saisir.** Aucune valeur par défaut n'existe dans le cœur. Sur la pile de développement, le testeur saisit des valeurs d'essai, consignées dans le rapport et sans valeur de référence. En recette, elles sont saisies par le titulaire :

| Paramètre | Route | Valeur | Source |
| --- | --- | --- | --- |
| Heures d'ouverture, cadences en service, délai « tablette silencieuse » (`silentTabletThresholdSeconds`), taille de lot (`maxBatchSize`) | `updateTrackingSettings` | à saisir par le titulaire | L1-TRK-01, L1-TRK-02 ; issue #202, question 1 ; `docs/api/README.md`, questions 70 à 72 |
| Rayon, délai de proposition, nombre de tentatives | `updateDispatchSettings` | à saisir par le titulaire ; jamais saisis : bascule immédiate chez l'opérateur | L1-DSP-01 ; ADR 0063, décision 5 |
| Délai d'attente du paiement Wave | `updatePaymentSettings` | à saisir par le titulaire | L1-PAY-02, question ouverte |
| Expiration de session, tentatives et blocage du chauffeur | (`getDriverSettings`, absent du cœur) | à saisir par le titulaire | L1-ACC-02, questions ouvertes |
| Liste fermée de numéros de test, plafond quotidien d'envois réels | variables du cœur de recette, hors dépôt | à saisir par le titulaire | ADR 0062 ; `backend/README.md`, « Politique d'envoi des SMS réels » |
| Liste fermée des motifs de levée du blocage d'une course impayée | (opération non encore au contrat) | à saisir par le titulaire | ADR 0075, « Reste à fixer » |

- **P4 — Zone et repères.** Une zone de service et des repères existent (`listZones`, `listLandmarks`) ; la zone du département et son contour sont ceux de L1-TRK-04 (fait). Les points « hors zone » des scénarios se calculent à partir de la zone lue, pas de coordonnées écrites en dur.
- **P5 — Écarts de sources à connaître avant d'exécuter** (aucun n'est tranché ici) :
  1. `infra/recette/README.md` dit que la recette n'a que de faux fournisseurs SMS et paiement ; L1-ACC-01, L1-NOT-01 et l'ADR 0062 (point 4) disent que le faux fournisseur SMS n'existe qu'en développement. `backend/README.md` renvoie à l'issue #353. Les scénarios à SMS réel sont donc classés RECETTE.
  2. `infra/runbooks/sauvegarde-restauration.md` (sections 9 et 10) donne encore comme ouverts le dépôt de la recette, le rythme, la durée de conservation et la perte maximale ; l'ADR 0074 (29 novembre 2026) les a fixés et #508 met le runbook à jour. G2-8.2 suit l'ADR, sous réserve de l'arbitrage de #469 sur la durée de conservation.
  3. `backend/README.md`, section « Module Attribution », écrit que les routes `getCurrentDispatchOffer`, `acceptDispatchOffer` et `declineDispatchOffer` n'existent pas ; `DispatchOfferController` les sert. Le message `/user/queue/dispatch/offers` n'est, lui, pas publié.

## 4. Catalogue

### Critère 1 — App passager installable en test (Android, iOS)

**G2-1.1 — Installation Android par l'APK de recette.** État : DÉPEND (#433 ; page `/apk/` prévue par `infra/recette/README.md`, déploiement à confirmer).
- Rôles et appareils : testeur, un téléphone Android 8 ou plus (`minSdk` 26).
- Étapes : 1) ouvrir `https://recette.fidju.sn/apk/` avec le compte `testeur` (mot de passe remis par le titulaire) ; 2) comparer l'empreinte du fichier à `SHA256SUMS` ; 3) installer, lancer ; 4) observer le premier écran.
- Attendu : page protégée (401 sans mot de passe), empreinte identique, app lancée, textes en français (ADR 0072, décision 4 ; `infra/docs/diffusion-apk-recette.md`).
- Preuve : CAP de la page et de l'écran, sortie de la comparaison d'empreinte. Routes : aucune.

**G2-1.2 — Installation par la piste de test fermée Google Play.** État : DÉPEND (#11 : Play Console, D-U-N-S ; ADR 0070 pour le repli par APK direct).
- Étapes : invitation du testeur, installation depuis Google Play, lancement. Attendu : app installée par le magasin. Preuve : CAP de la fiche et de l'écran de lancement.

**G2-1.3 — Installation iOS par TestFlight.** État : DÉPEND (#11, compte Apple ; réserve activée par l'ADR 0070). Tant que la réserve court, le parcours se joue sur simulateur et la compilation iOS en CI (`mobile.yml`).
- Étapes : invitation TestFlight, installation sur un iPhone (iOS 15 ou plus), lancement. Attendu : app installée, textes en français. Preuve : CAP ; levée de la réserve consignée dans #11 (ADR 0070, décision 3).

**G2-1.4 — Session effacée à la réinstallation (iOS).** État : DEV côté app (PR #509 fusionnée) ; contrôle sur appareil ou simulateur.
- Étapes : 1) installer, se connecter (G2-2.1) ; 2) fermer, relancer : la session est gardée ; 3) désinstaller, réinstaller, lancer : l'écran de numéro s'affiche.
- Attendu : jetons `fidju.session.tokens` et dernier utilisateur effacés au premier lancement, session gardée aux lancements suivants (L1-ACC-04, ADR 0066). À jouer avant toute diffusion externe iOS.
- Preuve : VID du parcours. Source : L1-ACC-04.

**G2-1.5 — Écran du numéro : information et lien de confidentialité.** État : DEV côté app (app passager, PR #398).
- Étapes : ouvrir l'app non connectée, toucher « Commander », lire l'écran du numéro, toucher « Politique de confidentialité ». Attendu : texte d'information de l'ADR 0067, lien ouvert dans le navigateur du téléphone sur `https://fidju.sn/confidentialite` (page servie en HTTPS, `infra/site/verifier-en-ligne.sh`). Preuve : CAP des deux écrans.

### Critère 2 — Course de l'app : attribuée, suivie, encaissée, notée

Préalables communs : P1 à P4 ; au moins un tricycle fictif en service (voir G2-5.1) ; paramètres d'attribution jamais saisis, sauf G2-2.3 et G2-2.4.

**G2-2.1 — Nominal, paiement en espèces, Android.** État : partie API DEV ; partie appareil DÉPEND (connexion par SMS : routes `requestOtp` et `verifyOtp` absentes du cœur, app #398 fusionnée ; suivi passager #502, #506 ; app chauffeur #402, #484, #396).
- Rôles et appareils : passager (téléphone Android, `passager-test` en API), opérateur (back-office), chauffeur (téléphone du tricycle).
- Étapes : 1) connexion par numéro et code ; 2) départ à la position, destination par repère, prix affiché, mode « espèces » ; 3) « Commander » ; 4) la course passe `DEMANDEE`, `RECHERCHE`, puis `DISPATCH_OPERATEUR` ; 5) l'opérateur l'attribue à la main ; 6) chauffeur : arrivée, démarrage, fin ; 7) le montant dû s'affiche aux deux ; 8) le chauffeur encaisse en espèces : `PAYEE` ; 9) le passager note la course (G2-2.12).
- Attendu : prix égal au tarif unique en vigueur, rien débité à la commande (ADR 0009) ; chaque transition journalisée et poussée sur `/topic/fleet/rides` ; `TERMINEE` puis `PAYEE` à l'encaissement (L1-RID-04) ; ni `passenger.id` ni `actor.userId` dans aucune vue ni trame du chauffeur (ADR 0069, décision 3).
- Preuve : JRN-API de bout en bout (statuts successifs, `revision` croissante), TRAMES de `/topic/fleet/rides`, CAP des écrans passager, chauffeur et back-office, SQL du journal des transitions.
- Routes : `requestOtp`, `verifyOtp`, `getCurrentFare`, `createPriceEstimate`, `createPassengerRide`, `listUnassignedRides`, `assignRideManually`, `markRideArrived`, `startRide`, `completeRide`, `recordCashPayment`, `getRide`, `listRideEvents`.
- Sujets : `/topic/fleet/rides` ; côté passager `/topic/rides/{rideId}/status` (non servi au passager à ce jour, #506) et `/topic/rides/{rideId}/driver-position`.

**G2-2.2 — Même cycle sur iOS.** État : DÉPEND (#11 ; simulateur et compilation CI en attendant, ADR 0070).
- Étapes et attendus : ceux de G2-2.1, côté passager sur iPhone ou simulateur. Preuve : VID et CAP propres à iOS, marquées « simulateur » ou « iPhone » : la réserve de l'ADR 0070 se lit sur cette mention.

**G2-2.3 — Attribution automatique au chauffeur le plus proche.** État : partie API DEV ; partie appareil DÉPEND (proposition sur le téléphone, app chauffeur ; `/user/queue/dispatch/offers` non publié).
- Préalables : paramètres d'attribution saisis (P3) ; deux chauffeurs en service à des distances différentes du départ.
- Étapes : 1) le passager commande ; 2) le cœur propose la course au premier du classement OSRM ; 3) ce chauffeur lit la proposition puis l'accepte ; 4) suite du cycle comme G2-2.1.
- Attendu : classement par temps d'arrivée, une seule proposition en attente par course et par chauffeur ; course `ACCEPTEE` au nom du chauffeur qui accepte (L1-DSP-01). Preuve : JRN-API, SQL de `dispatch_offers` (identifiants et rangs, aucune coordonnée), TRAMES. Routes : `getDispatchSettings`, `updateDispatchSettings`, `getCurrentDispatchOffer`, `acceptDispatchOffer`.

**G2-2.4 — Refus, délai écoulé, aucune réponse : bascule chez l'opérateur.** État : partie API DEV ; partie appareil DÉPEND.
- Étapes : 1) paramètres saisis ; 2) le premier chauffeur refuse (`declineDispatchOffer`) : proposition au suivant ; 3) le suivant ne répond pas : la proposition expire, la course passe au candidat suivant ; 4) plus de candidat ou nombre de tentatives atteint : `DISPATCH_OPERATEUR` ; 5) la course apparaît dans « Demandes sans chauffeur » ; 6) le passager voit un message d'attente ; 7) l'opérateur attribue ou annule en informant le passager.
- Attendu : bascule avec l'auteur `SYSTEM`, transition journalisée (L1-DSP-02) ; répondre à une proposition échue : `OFFER_EXPIRED` ; répondre deux fois : `OFFER_ALREADY_ANSWERED` ; panne d'OSRM : bascule chez l'opérateur, sans repli à vol d'oiseau (`backend/README.md`, « Attribution automatique »). Preuve : JRN-API, TRAMES `/topic/fleet/rides`, CAP de la file des demandes. Routes : `declineDispatchOffer`, `listUnassignedRides`, `assignRideManually`, `cancelRide`.

**G2-2.5 — Paramètres d'attribution jamais saisis.** État : DEV.
- Étapes : commander avec un chauffeur disponible et aucun paramètre saisi. Attendu : la course passe aussitôt en `DISPATCH_OPERATEUR`, auteur `SYSTEM`, visible dans « Demandes sans chauffeur » ; `getDispatchSettings` répond `404 DISPATCH_SETTINGS_NOT_SET` (ADR 0039, point 2 ; ADR 0063, décision 5). Preuve : JRN-API, SQL du journal des transitions.

**G2-2.6 — Paiement Wave après la course.** État : DÉPEND (L1-PAY-02, #268 : adaptateur Wave, `initiateMobileMoneyPayment` et `receiveWaveWebhook` absents du cœur ; Wave réel : L0-H3, #12).
- Étapes : 1) commander avec « Wave » ; 2) fin de course : le passager voit le montant dû et valide le paiement, la tablette affiche « Paiement Wave en attente » ; 3) notification signée de Wave pour le montant dû ; 4) `PAYEE`, mode Wave, affiché en direct aux deux.
- Attendu : rien débité à la commande ; notification vérifiée par signature et traitée une fois même reçue plusieurs fois ; montant différent : course non payée, anomalie journalisée ; aucune donnée de compte Wave stockée (L1-PAY-02). Preuve : JRN-API, TRAMES `PAYMENT_AWAITED` puis `PAYMENT_RECEIVED`, SQL de la référence de transaction seule. Routes : `initiateMobileMoneyPayment`, `receiveWaveWebhook`, `getPayment`, `listRidePayments`.

**G2-2.7 — Wave : refus, abandon ou délai écoulé, repli en espèces.** État : partie « délai écoulé puis espèces » DEV (`PAYMENT_TIMEOUT` : PR #490 ; `PAYMENT_AWAITED` : PR #499) ; partie « Wave refusé ou abandonné » DÉPEND (#268).
- Préalables : délai d'attente saisi par `updatePaymentSettings` (P3).
- Étapes : 1) course payable par Wave, terminée ; 2) laisser le délai courir ; 3) `PAYMENT_TIMEOUT` ; 4) la course est dans « Courses non payées » ; 5) le chauffeur encaisse en espèces : `PAYEE`.
- Attendu : le message part une seule fois sur `/topic/fleet/rides` ; l'app invite à payer en espèces ; la fermeture du service est refusée tant que le paiement est en attente (`409 WAVE_PAYMENT_PENDING`, G2-7.4) ; la course sort de la liste à `PAYEE` (L1-PAY-02, ADR 0009). Preuve : TRAMES, JRN-API, CAP de la liste. Routes : `updatePaymentSettings`, `listUnpaidRides`, `recordCashPayment`.

**G2-2.8 — Commande sans compte : connexion à « Commander », reprise sans ressaisie.** État : DÉPEND (routes `requestOtp` et `verifyOtp` absentes du cœur ; app #398 et #498 fusionnées).
- Étapes : 1) ouvrir l'app sans compte, choisir destination et voir le prix : aucune connexion demandée ; 2) toucher « Commander » : la connexion s'ouvre ; 3) valider le code ; 4) la commande part avec destination, départ et paiement déjà choisis ; 5) abandonner la connexion lors d'un second essai.
- Attendu : une seule course (même `Idempotency-Key`) ; prix recalculé pour le compte, estimation anonyme non reprise ; abandon : aucune course, retour à l'écran du prix avec les choix gardés (L1-ACC-01, ADR 0061 point 3, ADR 0063 décision 10). Preuve : CAP, JRN-API. Routes : `createPriceEstimate` sans compte, `listLandmarks` sans compte, `createPassengerRide`.

**G2-2.9 — Réseau coupé pendant la commande, aucune course en double.** État : partie API DEV (rejeu de `createPassengerRide`) ; partie appareil DÉPEND (file locale #396, #284 ; chiffrement #286).
- Étapes : 1) couper le réseau de l'app après le choix d'un repère déjà chargé ; 2) toucher « Commander » : la commande attend le réseau ; 3) rétablir le réseau ; 4) rejouer la même requête avec la même clé.
- Attendu : repères en cache utilisables hors réseau ; une seule course créée ; le rejeu rend la réponse d'origine avec `Idempotent-Replayed: true`, sans 409 (L1-RID-01, ADR 0069). Preuve : JRN-API (deux appels, un seul `rideId`), SQL du nombre de courses du compte, VID. Route : `createPassengerRide`.

**G2-2.10 — Coupure pendant la course et reprise sans doublon.** État : partie API DEV ; partie appareil DÉPEND (file locale de l'app chauffeur #396, #284 ; chiffrement #286 ; app chauffeur #402, #484).
- Étapes : 1) course `EN_COURSE`, couper le réseau du téléphone du tricycle ; 2) le chauffeur termine la course et encaisse : les deux actions sont mises en file ; 3) la position continue d'être mesurée ; 4) rétablir le réseau : la file se rejoue dans l'ordre.
- Attendu : course `TERMINEE` puis `PAYEE` une seule fois ; un encaissement rejoué rend la même réponse (`Idempotent-Replayed: true`), un second encaissement avec une autre clé rend `409 PAYMENT_ALREADY_COMPLETED` ; points de position rejoués comptés dans `duplicateCount`, sans doublon en base (L1-PAY-01, L1-TRK-01). Preuve : JRN-API, SQL (un paiement, positions uniques), TRAMES. Routes : `completeRide`, `recordCashPayment`, `submitPositions`.

**G2-2.11 — Refus : destination hors zone, course déjà ouverte.** État : partie API DEV ; partie appareil : l'app affiche le refus `422 OUTSIDE_SERVICE_AREA` de l'estimation (PR #482) ; le contrôle sur la zone en cache avant tout envoi n'est pas constaté dans `mobile/passager/` : à vérifier à l'exécution.
- Étapes : 1) poser l'épingle hors de la zone lue (P4) : refus attendu avant tout envoi (L1-RID-01) ; 2) forcer l'appel : refus du cœur ; 3) avec une course ouverte, commander avec une autre clé ; 4) avec une course `TERMINEE` non payée, commander.
- Attendu : `OUTSIDE_SERVICE_AREA`, aucune course créée (ADR 0061, point 4) ; `409 PASSENGER_RIDE_ALREADY_OPEN` dans les deux cas 3 et 4, `TERMINEE` comprise, sans limite de durée (ADR 0069, ADR 0071 A) ; une course `PAYEE` ou `ANNULEE` ne bloque pas. La levée par l'opérateur ou l'administrateur (ADR 0075) n'est pas rejouable : DÉPEND de la liste des motifs et du contrat. Preuve : JRN-API, CAP du message. Route : `createPassengerRide`.

**G2-2.12 — Notation de la course.** État : partie API DEV (`rateRide`) ; écran de note absent de l'app passager : DÉPEND (L1-SAF-02, partie mobile).
- Étapes : 1) course terminée ; 2) le passager note de 1 à 5, commentaire facultatif ; 3) rejouer avec la même clé ; 4) noter deux fois avec une autre clé ; 5) chauffeur à moins de 5 notes, puis à 5 notes : lire la note vue au passager.
- Attendu : note comptée une fois au rejeu ; deuxième note : `409 RATING_ALREADY_SUBMITTED` ; la carte du chauffeur affiche « Nouveau chauffeur » sous 5 notes, la moyenne au format « 4,8 ★ » à partir de 5 (ADR 0033) ; ni nombre de notes ni commentaire envoyés au passager ; note absente pour l'opérateur et le support. Preuve : JRN-API par rôle, CAP. Routes : `rateRide`, `getRide`, `listDrivers`.

**G2-2.13 — Notifications des étapes.** État : push DÉPEND (L1-NOT-01 #372 : côté cœur fait, projet Firebase et clé APNs : gestes humains) ; SMS de secours : DEV pour la logique (faux fournisseur), RECETTE pour l'envoi réel.
- Étapes : 1) enregistrer l'installation (`registerPushDevice`) ; 2) faire passer la course `ACCEPTEE`, `SUR_PLACE`, `TERMINEE` ; 3) sans installation joignable, vérifier le SMS de secours pour `ACCEPTEE` et `SUR_PLACE` seulement.
- Attendu : un envoi par course et par étape même si l'événement est rejoué ; SMS sans accent, 160 caractères au plus, expéditeur « Fidju » ; hors liste fermée de numéros : refus journalisé, numéro masqué (ADR 0062). Preuve : JRN-CŒUR, CAP de la notification reçue (recette). Envois réels : 2 SMS au plus par course, à déduire des 80.

### Critère 3 — Course saisie par l'opérateur

Préalables : P1 à P4 ; un tricycle fictif en service ; numéro du client : numéro fictif de la liste (section 2).

**G2-3.1 — Nominal : saisie, attribution, cycle, encaissement.** État : back-office et cœur DEV ; cycle côté chauffeur DÉPEND (#402, #484, #396).
- Rôles : opérateur (back-office, page « Courses », nouvelle course), chauffeur, client (SMS).
- Étapes : 1) saisir le numéro du client, le départ et la destination ; le tarif unique s'affiche avant validation ; 2) valider : `RECHERCHE` puis `DISPATCH_OPERATEUR` ; 3) attribuer à un chauffeur ; 4) arrivée, démarrage, fin, encaissement en espèces ; 5) lire les étapes sur `/topic/fleet/rides`.
- Attendu : la course suit le même cycle que celle de l'app ; le client reçoit un SMS aux étapes « Acceptée » et « Sur place » seulement (ADR 0071, décision 14) ; `PAYEE` en espèces. Preuve : JRN-API, TRAMES, CAP du back-office, JRN-CŒUR (envois masqués). Routes : `createPriceEstimate`, `createOperatorRide`, `listUnassignedRides`, `assignRideManually`, `markRideArrived`, `startRide`, `completeRide`, `recordCashPayment`, `listRides`.

**G2-3.2 — SMS réels vers un numéro de la liste fermée.** État : RECETTE (écrit de Kanuuren SUARL, L0-H9 ; secrets LAfricaMobile, fiche de la PR #75 ; S4 du planning).
- Étapes : G2-3.1 en recette avec le numéro d'un testeur de la liste fermée. Attendu : SMS reçu de l'expéditeur « Fidju », sans préfixe ni accent. Preuve : CAP du téléphone récepteur, JRN-CŒUR. Consommation : au plus 2 SMS.

**G2-3.3 — Refus : numéro hors liste, plafond atteint, double validation.** État : politique d'envoi RECETTE (elle ne s'applique qu'avec un fournisseur autre que `fake`) ; double validation DEV.
- Étapes : 1) demander une course pour un numéro hors liste fermée ; 2) atteindre le plafond quotidien ; 3) valider deux fois la saisie (double clic) avec la même clé.
- Attendu : aucun SMS réel, refus journalisé avec numéro masqué à deux chiffres au plus (ADR 0062, point 4) ; effet du refus sur la création de la course : à relever, sans attendu fixé ; une seule course au rejeu. Preuve : JRN-CŒUR, SQL du nombre de courses. Route : `createOperatorRide`.

**G2-3.4 — Annulation par l'opérateur et accès par rôle.** État : DEV.
- Étapes : 1) annuler une course en `DISPATCH_OPERATEUR` avec un motif ; 2) la relire au détail ; 3) annuler une course déjà en cours ; 4) ouvrir `/topic/fleet/rides` avec l'administrateur et avec le support.
- Attendu : course `ANNULEE`, motif, rôle de l'auteur et statut d'origine au détail (ADR 0046) ; après la prise en charge : `RIDE_NOT_CANCELLABLE` ; l'administrateur reçoit `ERROR FORBIDDEN` sur `/topic/fleet/rides`, le support y est admis (`websocket.md`, section 3.2). Preuve : JRN-API, TRAMES. Routes : `cancelRide`, `getRide`.

### Critère 4 — Course hélée

Préalables : P1 à P4 ; un chauffeur en service sur un téléphone associé à un véhicule (P2).

**G2-4.1 — Nominal : un geste, course, encaissement.** État : partie API DEV ; partie téléphone DÉPEND (bouton unique : story L1-RID-03, partie téléphone ; #402, #484, #396 ; téléphone d'essai, ADR 0056).
- Étapes : 1) le chauffeur touche le bouton : course créée `EN_COURSE`, origine « hélée », départ à la position actuelle ; 2) la course apparaît en direct au back-office ; 3) il saisit la destination en cours de course ou à la fin ; 4) fin de course ; 5) encaissement en espèces.
- Attendu : prix annoncé égal au tarif unique en vigueur à la création, la destination sans effet sur le prix ; course `PAYEE` en espèces ; une course hélée n'a pas de compte passager, seul le back-office la suit (`backend/README.md`, « Position du chauffeur pour le passager »). Preuve : JRN-API, TRAMES `/topic/fleet/rides`, CAP du back-office et du téléphone. Routes : `createHailedRide`, `setRideDropoff`, `completeRide`, `recordCashPayment`.

**G2-4.2 — Refus : aucun service ouvert, véhicule d'une autre tablette.** État : DEV.
- Étapes : créer une course hélée sans service ouvert, puis depuis une tablette dont le service est sur un autre véhicule. Attendu : `409 NO_OPEN_SHIFT` ; aucune course créée. Preuve : JRN-API. Source : `backend/README.md`, « Tablette appelante ».

**G2-4.3 — Réseau coupé : création et encaissement en file, sans doublon.** État : partie API DEV ; partie téléphone DÉPEND (#396, #284, #286).
- Étapes : 1) couper le réseau ; 2) toucher le bouton, terminer, encaisser ; 3) rétablir le réseau ; 4) rejouer chaque appel avec sa clé d'origine.
- Attendu : une course, un paiement, `Idempotent-Replayed: true` aux rejeux ; départ pris à la position mesurée au geste, pas à celle de la réception. Preuve : JRN-API, SQL. Source : L1-RID-03, L1-PAY-01.

**G2-4.4 — Points non tranchés (aucun attendu fixé).** État : DÉPEND d'une décision du titulaire.
- Destination hors zone sur une course hélée (règle du chauffeur : question ouverte de L1-RID-01) ; paiement Wave d'une course hélée (ADR 0035 : Wave dès le lot 1, moyen de paiement du passager sans course dans l'app « à définir dans le contrat », L1-PAY-02). Le scénario ne s'écrit qu'après la décision ; la recette note le comportement observé, sans verdict.

### Critère 5 — Les 8 tricycles remontent leur position

Préalables : P1 à P4 ; paramètres de suivi saisis (P3) ; 8 véhicules, 8 tablettes et 8 chauffeurs fictifs (ADR 0061, qui remplace les 3 tricycles de l'ADR 0002). Le planning prévoit, avant les 8 téléphones posés, la tablette d'essai et 7 positions simulées (`planning-lot-1.md`, section 1.3).

**G2-5.1 — Un tricycle : position affichée en moins de 10 secondes.** État : partie API DEV ; envoi réel DÉPEND (app chauffeur, issue #123, partie 4).
- Étapes : 1) ouvrir le service (`openShift`) ; 2) envoyer des positions (`submitPositions`) ; 3) lire `/topic/fleet/positions` et la carte « Flotte en direct ».
- Attendu : repère mis à jour avec moins de 10 s de retard réseau disponible (L1-TRK-01) ; `VEHICLE_POSITION` portant le véhicule et l'identifiant du chauffeur (`driverId` seul : plaque, prénom et nom n'y figurent pas, minimisation de `docs/api/websocket.md` section 3.1 ; le nom du chauffeur se lit par `getLatestVehiclePosition`) ; rôles admis : opérateur, gestionnaire, support, administrateur (ADR 0043 et 0044) ; passager et chauffeur refusés. Preuve : TRAMES horodatées, CAP de la carte, mesure de l'écart entre `recordedAt` et réception. Routes : `openShift`, `submitPositions`, `listLatestVehiclePositions`, `getLatestVehiclePosition`.

**G2-5.2 — Huit tricycles ensemble, pendant tout le service.** État : partie API DEV ; RECETTE avec la tablette d'essai et les positions simulées ; terrain : G2-5.6.
- Étapes : 1) ouvrir 8 services ; 2) envoyer des positions de chaque tricycle à la cadence en service, plus souvent en course qu'au repos, pendant toute la durée d'un service d'essai (durée choisie par le testeur, consignée) ; 3) compter les repères et leurs mises à jour.
- Attendu : 8 repères, tous mis à jour, aucun grisé en service ; aucune alerte `TABLET_SILENT` parasite. Preuve : TRAMES (comptage par véhicule), CAP de la carte au début, au milieu et à la fin.

**G2-5.3 — Coupure réseau : positions gardées et renvoyées sans doublon.** État : partie API DEV ; partie téléphone DÉPEND (#396, #284, #286).
- Étapes : 1) interrompre l'envoi pendant plusieurs mesures ; 2) rétablir ; 3) renvoyer le lot en file, deux fois (même clé, puis clé différente).
- Attendu : points acceptés une seule fois (`acceptedCount`, `duplicateCount`) ; rejeu à clé identique : `Idempotent-Replayed: true` ; points rejetés avec leur motif (`OUTSIDE_SHIFT_PERIOD`, `TIMESTAMP_IN_FUTURE`) ; lot trop grand : `422 POSITION_BATCH_TOO_LARGE`. Preuve : JRN-API, SQL (unicité par véhicule, source et heure de mesure). Route : `submitPositions`.

**G2-5.4 — Hors service : repère grisé, aucune collecte.** État : DEV pour la carte ; téléphone DÉPEND.
- Étapes : 1) fermer un service ; 2) lire la carte ; 3) renvoyer, après la fermeture, des points mesurés pendant le service ; 4) tenter d'envoyer un point mesuré hors service.
- Attendu : repère grisé à la dernière position de son dernier service, aucune position hors service affichée (ADR 0043) ; points de service restés en file acceptés après la fermeture, point hors service refusé ; l'app ne mesure rien sans service ouvert (ADR 0065, décision 1 ; L1-TRK-01). Preuve : CAP, JRN-API.

**G2-5.5 — Paramètres de suivi jamais saisis.** État : DEV.
- Étapes : sur une base neuve, lire les paramètres, envoyer un lot. Attendu : `getTrackingSettings` répond `404 TRACKING_SETTINGS_NOT_SET`, l'envoi échoue en 5xx sans rien écrire, la tablette garde ses points ; après la saisie, le même lot passe (contrat 3.18.0). Preuve : JRN-API. Routes : `getTrackingSettings`, `updateTrackingSettings`, `submitPositions`.

**G2-5.6 — Terrain : 8 tricycles sur la carte à Ziguinchor.** État : RECETTE (humain, dans les tricycles).
- La fiche de test terrain (parcours, relevés, durée, critères de réussite) sera rédigée en partie 3. Elle reprend G2-5.2 avec 8 téléphones réels et vérifie la lisibilité de la carte et le délai de 10 secondes en circulation. Aucun attendu n'est fixé avant la fiche.

### Critère 6 — Tablette éteinte ou déconnectée : alerte

Préalables : P1 à P3 ; délai « tablette silencieuse » saisi (sans lui, aucune alerte n'est créée : G2-6.4) ; un gestionnaire connecté au back-office.

**G2-6.1 — Silence pendant un service : alerte avec la dernière position.** État : partie API DEV ; téléphone réel (éteint ou coupé) DÉPEND (envoi des positions de l'app chauffeur).
- Étapes : 1) ouvrir un service, envoyer quelques positions ; 2) cesser d'envoyer ; 3) attendre le délai saisi, plus la pause de détection (30 s par défaut, valeur technique) ; 4) observer le back-office.
- Attendu : alerte `TABLET_SILENT` ouverte, avec la dernière position connue, par `ALERT_RAISED` sur `/topic/alerts` ; la référence est la dernière réception, ou l'ouverture du service sans position ; repère signalé « silencieux » sur la carte (L1-TRK-02). Preuve : TRAMES, CAP de l'alerte et de la carte, JRN-API de `listAlerts`. Routes : `listAlerts`, `getAlert`.

**G2-6.2 — Retour des positions : fermeture automatique.** État : partie API DEV.
- Étapes : à la suite de G2-6.1, reprendre l'envoi. Attendu : l'alerte passe `RESOLVED` dans la transaction du lot (un doublon seul ne la ferme pas), `ALERT_UPDATED` diffusé ; la fermeture du service ne ferme pas l'alerte. Preuve : TRAMES, JRN-API.

**G2-6.3 — Accusé de réception par le gestionnaire ; refus des autres.** État : DEV.
- Étapes : accuser l'alerte avec un commentaire ; recommencer ; essayer avec le support. Attendu : `OPEN` puis `ACKNOWLEDGED` avec auteur et heure serveur ; second accusé : `409 ALERT_ALREADY_ACKNOWLEDGED` ; le support reçoit `403`. Le gestionnaire reçoit l'alerte sur `/topic/alerts` (admet opérateur, gestionnaire, support, administrateur). Preuve : JRN-API, TRAMES. Route : `acknowledgeAlert`.

**G2-6.4 — Délai jamais saisi : aucune alerte.** État : DEV.
- Étapes : base neuve, service ouvert, aucune position pendant plusieurs minutes. Attendu : aucune alerte créée, `VehicleLiveStatus.silent` à `false` ; après la saisie du délai, la détection s'applique à la vérification suivante. Preuve : JRN-API. Source : note de contrat 3.18.0 de L1-TRK-02 ; issue #202, question 1.

**G2-6.5 — Téléphone réel éteint, puis mode avion.** État : DÉPEND (app chauffeur avec envoi des positions ; téléphone d'essai).
- Étapes : service ouvert sur le téléphone d'essai avec envoi actif ; l'éteindre ; observer l'alerte ; le rallumer ; recommencer en mode avion. Attendu : comme G2-6.1 et G2-6.2 ; à la remise en route, la file renvoyée referme l'alerte sans doublon de position. Preuve : VID, CAP, TRAMES.

### Critère 7 — Remise de caisse saisie, rapprochée, validée

Préalables : P1 à P4 ; un chauffeur en service ; trois courses terminées et encaissées en espèces, dont une avec écart et motif (G2-7.2).

**G2-7.1 — Nominal : fermeture, remise créée, validation sans écart.** État : partie API et back-office DEV ; fermeture et encaissement depuis le téléphone DÉPEND (#396).
- Étapes : 1) trois courses en espèces au prix annoncé ; 2) fermeture du service ; 3) lire le récapitulatif et l'identifiant de la remise ; 4) le gestionnaire ouvre la remise : service, chauffeur, véhicule, courses en espèces, montant attendu, écarts déclarés avec motif ; 5) il saisit le montant remis égal à l'attendu ; 6) il valide.
- Attendu : remise créée automatiquement `PENDING_VALIDATION`, une par service, même à montant nul (ADR 0012) ; montant attendu = somme des montants dus des courses payées en espèces, les courses non payées exclues ; écart nul, validation sans commentaire ; journal de validation (qui, quand, attendu, remis, écart, commentaire). Preuve : JRN-API, CAP du back-office, SQL de `cash_handover_validations`. Routes : `closeShift`, `getShiftSummary`, `listCashHandovers`, `getCashHandover`, `listCashHandoverPayments`, `validateCashHandover`.

**G2-7.2 — Remise avec écart.** État : DEV côté cœur et back-office.
- Étapes : 1) un encaissement avec montant différent du montant dû et motif ; 2) sans motif : refus ; 3) à la validation, saisir un montant remis différent de l'attendu sans commentaire, puis avec.
- Attendu : écart à l'encaissement sans motif : `CASH_DISCREPANCY_REASON_REQUIRED` ; écart à la validation sans commentaire : `DISCREPANCY_COMMENT_REQUIRED` ; avec commentaire, validation et écart (remis moins attendu) calculé et journalisé (L1-PAY-01, L1-DRV-02). Preuve : JRN-API, CAP. Routes : `recordCashPayment`, `validateCashHandover`.

**G2-7.3 — Fermeture avec actions en file, rejouées dans l'ordre.** État : partie API DEV ; partie téléphone DÉPEND (#396, #284).
- Étapes : 1) sans réseau, terminer une course, encaisser, fermer le service ; 2) rétablir le réseau ; 3) lire la remise.
- Attendu : tant que le serveur n'a pas accepté la fermeture, le téléphone affiche seulement « enregistrée sur le téléphone », ni numéro de remise ni déconnexion ; la fermeture se rejoue après les encaissements, la remise les inclut (L1-DRV-01). Preuve : JRN-API, SQL, VID.

**G2-7.4 — Fermeture refusée tant qu'un paiement Wave est en attente.** État : DÉPEND (#268 : paiement Wave absent du cœur).
- Étapes : course Wave terminée, paiement en attente ; fermer ; encaisser en espèces ; fermer ; refaire avec un paiement refusé, abandonné ou au délai écoulé. Attendu : `409 WAVE_PAYMENT_PENDING` et chauffeur resté connecté ; la fermeture passe après l'encaissement en espèces ou à l'issue du paiement ; la course non payée reste `TERMINEE`, hors du montant attendu (ADR 0061, point 6). Preuve : JRN-API, CAP.

**G2-7.5 — Encaissement tardif après validation, double validation.** État : DEV.
- Étapes : valider la remise ; rejouer un encaissement en file ; valider de nouveau, avec la même clé puis sans. Attendu : encaissement tardif refusé, la course reste dans « Courses non payées » (ADR 0012) ; seconde validation : `409 CASH_HANDOVER_ALREADY_VALIDATED`, rejeu à clé identique : réponse d'origine. Preuve : JRN-API.

**G2-7.6 — Motif d'écart selon le rôle, et trace d'accès.** État : DEV.
- Étapes : lire le motif avec le chauffeur auteur, le gestionnaire, l'administrateur, puis l'opérateur, le support, le passager, par `listCashHandoverPayments`, `getPayment`, `listRidePayments`, `listUnpaidRides` ; compter les lignes de trace.
- Attendu : motif rendu au chauffeur auteur, au gestionnaire et à l'administrateur seulement ; une ligne de trace par lecture réussie du gestionnaire ou de l'administrateur, sans le motif ; le chauffeur auteur n'est pas tracé (ADR 0046, 0048, 0063 décision 18). L'échec d'écriture de la trace (lecture refusée en 5xx) se prouve par test du cœur, pas en bout en bout. Preuve : JRN-API par rôle, SQL (identifiants seuls).

**G2-7.7 — Fermeture refusée pendant une course, service déjà fermé.** État : DEV.
- Étapes : fermer pendant une course en cours ; fermer deux fois. Attendu : refus de la fermeture pendant une course en cours (L1-DRV-01 ; code à relever) ; seconde fermeture : `409 NO_OPEN_SHIFT` ; une seule remise (`cash_handovers_shift_uk`). Preuve : JRN-API, SQL.

**G2-7.8 — Fermeture sur le téléphone, sans réseau puis réseau revenu.** État : DÉPEND (app chauffeur : fermeture de service, issue #107, partie 3b ; #396).
- Étapes : sur le téléphone d'essai, fermer sans réseau, observer, rétablir. Attendu : voir G2-7.3 pour l'écran ; déconnexion du chauffeur seulement après acceptation par le serveur (L1-DRV-01, ADR 0010). Preuve : VID.

### Critère 8 — Sauvegarde et restauration de la base

**G2-8.1 — Test automatique de bout en bout sur la pile de développement.** État : DEV (`infra/scripts/tester-restauration-pgbackrest.sh`, job CI « Sauvegarde et restauration pgBackRest », PR #470).
- Étapes : lancer le script ; lire ses constats. Attendu : dépôt chiffré, restauration à un instant visé (témoins A et C présents, B absent), extensions `postgis` et `timescaledb` et `flyway_schema_history` présentes, restauration sur place à T. Code de retour nul. Preuve : sortie du script, lien du job CI (runbook, section 4).

**G2-8.2 — Première sauvegarde réelle et restauration d'essai en recette.** État : RECETTE (activation de `compose.sauvegarde.yaml` : geste humain, runbook section 9 ; ADR 0074 ; #469, suivi #508).
- Étapes : 1) la phrase de chiffrement, tirée du coffre hors serveur ; 2) `sauvegarde.sh info` : dernière complète de moins d'un jour, dernier WAL récent ; 3) écrire un témoin fictif dans la base de recette ; 4) restauration d'essai du dernier état, puis d'un instant antérieur (runbook, section 8) ; 5) comparer migrations et extensions à la base en service.
- Attendu : dépôt local de la recette (ADR 0074, décision 1) ; une sauvegarde complète chaque nuit, archivage continu, perte maximale de 5 minutes, conservation de 29 jours (durée en attente d'arbitrage dans #469 : la durée effective de pgBackRest dépasse la borne de 30 jours de l'ADR 0074, remarque P1 sur #508) ; restauration d'essai sans toucher la base en service ; même nombre de migrations. Preuve : JRN-CŒUR du script, SQL des requêtes du runbook, ligne ajoutée au tableau du test mensuel. Source : ADR 0074 ; `infra/runbooks/sauvegarde-restauration.md`.

**G2-8.3 — Restauration sur place, puis réouverture contrôlée.** État : RECETTE (mêmes conditions que G2-8.2 ; jamais de données réelles).
- Étapes : suivre les sections 7 (étapes 1 à 9) du runbook sur la recette : arrêt du cœur, restauration à T, démarrage de PostgreSQL seul, contrôles, rejeu des purges et de l'anonymisation avant réouverture, nouvelle sauvegarde complète. Attendu : une donnée purgée après T ne réapparaît pas à la réouverture ; le cœur redémarre sur la base restaurée (migrations cohérentes) et accepte une connexion du back-office. Preuve : JRN-CŒUR, CAP du back-office, SQL. Point ouvert : aucun journal des demandes d'effacement n'existe (runbook, étape 7) ; le scénario le note sans verdict.

**G2-8.4 — Échecs : phrase fausse, archivage en panne.** État : DEV pour la mécanique (la phrase de développement est publique) ; RECETTE pour la phrase du coffre.
- Étapes : 1) restaurer avec une phrase fausse ; 2) arrêter le dépôt et lire le journal PostgreSQL. Attendu : refus explicite (`unable to … decrypt`), aucune base écrasée ; échec d'archivage visible au journal (`archive command failed`) et par `sauvegarde.sh verifier` (runbook, section 11). Preuve : JRN-CŒUR.

## 5. Suite (proposition, à valider par le product owner délégué)

Cette section ne crée ni workflow ni script. Elle décrit ce que ferait la partie 2.

1. **Premiers scénarios automatisés** sur la pile `infra/docker-compose.yml` plus le cœur en profil `dev`, par l'API et STOMP, dans l'ordre de la valeur de preuve : G2-2.5, G2-4.1, G2-6.1 à G2-6.4, G2-7.1, G2-7.2, G2-7.5, G2-5.1, G2-5.3, G2-2.9 (partie API), G2-8.1 (appel du script existant), puis G2-2.3 et G2-2.4.
2. **Préalable P2.** Fait par la partie 2 (section 6.10) : un utilitaire de préparation, entièrement dans `tests/e2e/`, crée tablette, véhicule, client Keycloak `fidju-tablette-<tabletId>` et compte chauffeur aligné. Aucun fichier hors de `tests/e2e/` n'a été nécessaire ; la validation par l'agent `backend` et l'agent `devops` reste à donner (ADR 0079, « Ce qui reste ouvert ») ; le réglage « connexion directe » n'existe que sur la pile de développement, au titre de l'exception de l'ADR 0079.
3. **Outil proposé :** Playwright Test en TypeScript (client HTTP pour les appels, bibliothèque STOMP pour `/ws`, navigateur pour quelques parcours du back-office). Raisons : une seule pile pour l'API, STOMP et l'interface Angular ; traces et captures intégrées comme preuves ; exécution en conteneur. Les apps Flutter se contrôlent par leurs tests de widget, leurs captures de CI et les scénarios joués à la main sur appareil ; une automatisation sur émulateur n'est pas proposée avant G2.
4. **Exécution en CI** par l'agent `devops` (workflow à créer par lui) : pile de développement démarrée dans le job, cœur lancé, scénarios DEV joués à chaque pull request qui touche `backend/`, `backoffice/`, `docs/api/` ou `infra/`, traces gardées comme artefacts. Les scénarios RECETTE et appareil restent manuels, avec le modèle de rapport.
5. **Partie 3 (hors présent catalogue)** : fiche de recette terrain (G2-5.6), puis exécution et rapport de recette du lot, une fois les blocages des scénarios DÉPEND levés. Chaque anomalie ouvre une issue au format de `.github/ISSUE_TEMPLATE/anomalie.md`, affectée à l'agent du dossier concerné.
6. **Points à demander au product owner délégué :** exposer ou capturer les SMS du faux fournisseur pour les prouver en DEV ; valider la liste de numéros fictifs ; confirmer les numéros #396, #402, #484, #502, #506 et #508.

## 6. Exécution automatisée

Ajoutée par la partie 2 de L1-QA-01 (tranche 1). La section 5 est validée par le product owner délégué avec un ajustement d'ordre : la première tranche ne jouait que des scénarios sans chauffeur, en commençant par la commande saisie par l'opérateur (critère 3) ; la tranche suivante ajoute le préalable P2 (identité du chauffeur par script, section 6.10) et les étapes qui en dépendent.

### 6.1 Outils

Playwright Test en TypeScript, sans navigateur (appels HTTP par `fetch`, WebSocket par `@stomp/stompjs` et `ws`). Versions épinglées dans `package.json` et `package-lock.json`.

| Fichier | Rôle |
| --- | --- |
| `playwright.config.ts` | Deux projets : `unitaires` (utilitaires, sans pile) et `scenarios` (pile de développement). Un seul processus. Rapports : `playwright-report/` (HTML), `test-results/junit.xml`, `test-results/rapport.json`. |
| `outils/config.ts` | Adresses et variables d'environnement. |
| `outils/jetons.ts` | Jeton de `operateur-test`, `support-test`, `admin-test`, `gestionnaire-test`, `passager-test` par le client `fidju-dev-cli`. |
| `outils/api.ts` | Client REST : `Idempotency-Key` UUID sur toute écriture, journal des échanges sans jeton. |
| `outils/stomp.ts` | Session STOMP sur `/ws` : jeton dans le `CONNECT`, abonnements, messages décodés, trames `ERROR`. |
| `outils/chauffeur.ts` | Préalable P2 : prépare, de façon rejouable, tablette, véhicule, compte chauffeur, client Keycloak `fidju-tablette-<tabletId>` et utilisateur aligné ; jeton du chauffeur ; client HTTP au nom de sa tablette (section 6.10). |
| `outils/keycloak-admin.ts` | API d'administration du Keycloak de développement (client et utilisateur du chauffeur de test) ; refuse tout hôte autre que `localhost`, `127.0.0.1`, `[::1]` ou `keycloak`. |
| `outils/zone.ts` | Lit la zone de service et deux lieux dans la zone ; crée une zone d'essai si la base n'en a aucune. |
| `outils/fixtures.ts` | Cadre commun : nettoyage (courses annulées, service du chauffeur fermé en fin de test), preuves jointes ; `scene.chauffeur()` ouvre le service du chauffeur de test. |
| `unitaires/chauffeur.spec.ts` | Contrôle de la préparation P2 contre un faux cœur et un faux Keycloak en mémoire : création, idempotence, réalignement des identifiants, garde-fou sur l'hôte. |
| `donnees/numeros-fictifs.ts` | Numéros fictifs (clients et comptes chauffeurs) au format `^\+221[0-9]{9}$`, à faire valider par le titulaire (section 5, point 6). |
| `outils/caisse.ts` | Aides des scénarios de caisse : course hélée menée jusqu'à `TERMINEE` puis encaissée (ou non), fermeture du service au kilométrage de début. |
| `scenarios/g2-3-operateur.spec.ts` | Scénarios du critère 3, un test par identifiant G2 et par groupe d'étapes. |
| `scenarios/g2-4-helee.spec.ts` | Scénarios du critère 4 (course hélée), partie API. |
| `scenarios/g2-7-remise-de-caisse.spec.ts` | Scénarios du critère 7 (remise de caisse), partie API. |
| `scenarios/g2-5-positions.spec.ts` | Scénarios du critère 5 (positions des tricycles), partie API et STOMP, un seul tricycle. |
| `scenarios/00-base-neuve.spec.ts` | Scénarios qui ne se jouent que sur une base neuve et ne saisissent aucun paramètre de suivi (G2-6.4). Joué en premier : ordre alphabétique des fichiers (section 6.13). |
| `scenarios/g2-6-tablette-silencieuse.spec.ts` | Scénarios du critère 6 (alerte de tablette silencieuse), partie API et STOMP, un seul tricycle. |
| `outils/tablette-silencieuse.ts` | Délai d'essai de la tablette silencieuse (saisi puis remis), attentes de détection, lecture des trames d'alerte. |
| `unitaires/tablette-silencieuse.spec.ts` | Contrôle de ces aides contre un faux cœur local. |
| `outils/positions.ts` | Valeurs d'essai des paramètres de suivi, construction des points et des instants de mesure, saisie des paramètres si la base n'en a jamais reçu. |
| `unitaires/positions.spec.ts` | Contrôle de ces aides contre un faux cœur local. |
| `unitaires/outils.spec.ts` | Contrôle des utilitaires contre un faux serveur HTTP et un faux serveur STOMP locaux. |

### 6.2 Prérequis

1. Pile de développement : `docker compose -f infra/docker-compose.yml up -d`, puis `infra/scripts/check-stack.sh` (préalable P1).
2. Cœur lancé en profil `dev` depuis `backend/` : `./mvnw spring-boot:run -Dspring-boot.run.profiles=dev` (`backend/README.md`). Il écoute sur `http://localhost:8080` ; le point STOMP est `ws://localhost:8080/ws`. Faux fournisseurs : SMS `fake` (aucun envoi), push `fake`.
3. Keycloak de développement sur `http://localhost:8180`, royaume `fidju`, comptes de test et client `fidju-dev-cli` (`infra/README.md`, « Comptes de test »). Les scénarios du chauffeur ont en plus besoin de l'accès administrateur au royaume `master` (compte `admin`, valeur de développement publique) : voir `FIDJU_E2E_KC_ADMIN_PASSWORD`.
4. Node 20 ou plus (essayé avec Node 22).
5. Aucune zone de service n'est créée par les migrations : sur une base neuve, le cœur refuse toute estimation (`422 OUTSIDE_SERVICE_AREA`). Les scénarios créent alors, par `createZone` avec `gestionnaire-test`, une zone d'essai « Zone d'essai e2e (pile de développement) » (rectangle sur la ville de Ziguinchor). Elle reste en base de développement. Désactivable par `FIDJU_E2E_CREATE_SERVICE_AREA=false` (le scénario échoue alors avec un message qui le dit).
6. Paramètres d'attribution jamais saisis (P3) : les scénarios supposent la bascule immédiate chez l'opérateur (ADR 0039, point 2). Si une autre session a saisi ces paramètres sur la base, G2-3.1 et G2-3.4 peuvent échouer : repartir d'une base neuve.

### 6.3 Variables d'environnement

| Variable | Défaut | Rôle |
| --- | --- | --- |
| `FIDJU_KC_TEST_USERS_PASSWORD` | aucun, obligatoire | Mot de passe commun des comptes de test (valeur de développement publique de `infra/.env.example`). Jamais écrit dans le dépôt ni dans une preuve. |
| `FIDJU_E2E_API_URL` | `http://localhost:8080` | Adresse du cœur. |
| `FIDJU_E2E_WS_URL` | adresse du cœur avec `ws` et `/ws` | Point STOMP (WebSocket natif, sans SockJS). |
| `FIDJU_E2E_KEYCLOAK_URL` | `http://localhost:8180` | Keycloak, sans chemin de royaume. |
| `FIDJU_E2E_REALM` | `fidju` | Royaume. |
| `FIDJU_E2E_CLIENT_ID` | `fidju-dev-cli` | Client de connexion directe (développement uniquement). |
| `FIDJU_E2E_CREATE_SERVICE_AREA` | `true` | Crée une zone d'essai si la base n'en a aucune. |
| `FIDJU_E2E_SILENT_CHECK_SECONDS` | `30` | Pause de détection de la tablette silencieuse du cœur (`fidju.tracking.silent-tablet-check-interval`, 30 s par défaut), en secondes : durée d'attente des scénarios G2-6 (section 6.13). À régler si la pile de développement règle une autre valeur. |
| `FIDJU_E2E_KC_ADMIN_USER` | `admin` | Compte administrateur du royaume `master` du Keycloak de développement (préparation du chauffeur, section 6.10). |
| `FIDJU_E2E_KC_ADMIN_PASSWORD` | `KC_BOOTSTRAP_ADMIN_PASSWORD` de `infra/.env.example`, sinon la valeur publique de `infra/README.md` | Mot de passe de ce compte (valeur de développement publique). La variable d'environnement `KC_BOOTSTRAP_ADMIN_PASSWORD` n'est jamais reprise (ce nom porte aussi le secret de la recette). Jamais écrit dans une preuve. |

### 6.4 Lancement

```sh
cd tests/e2e
export FIDJU_KC_TEST_USERS_PASSWORD=<valeur de développement de infra/.env.example>
npm ci && npx playwright test
```

Sans pile : `npx playwright test --project=unitaires`. Contrôle de types : `npx tsc --noEmit`. Liste : `npx playwright test --list`. Chaque test de scénario joint à son rapport **JRN-API** (échanges HTTP sans jeton, avec `Idempotency-Key` et `Idempotent-Replayed`) et **TRAMES** (trames STOMP reçues, trames `ERROR`) ; ce sont les preuves du catalogue (section 2).

### 6.5 Scénarios automatisés et scénarios laissés

| Identifiant | Étapes | État | Ce qui est vérifié |
| --- | --- | --- | --- |
| G2-3.1 | 1 et 2 | Automatisé | Tarif lu par `getCurrentFare`, estimation égale au tarif lu (`createPriceEstimate`), `createOperatorRide` avec numéro fictif : réponse `RECHERCHE`, puis `DISPATCH_OPERATEUR` après validation de la création, présence dans `listUnassignedRides`, trames `RIDE_STATUS_CHANGED` sur `/topic/fleet/rides` (type, `rideId`, `revision` croissante, `fromStatus`, auteur `SYSTEM` de la bascule). |
| G2-3.1 | 3 à 5 | Automatisé (préalable P2) | Attribution par `assignRideManually` au chauffeur en service (`ACCEPTEE`, chauffeur, véhicule et service de la course, rejeu à clé identique), course absente de `listUnassignedRides`, relue par le chauffeur depuis sa tablette ; `markRideArrived` (`SUR_PLACE`), `startRide` (`EN_COURSE`), `completeRide` (`TERMINEE`, montant dû inchangé), `recordCashPayment` (paiement `SUCCEEDED`, rejeu à clé identique sans second paiement), `getRide` : `PAYEE` et prix final égal au montant dû ; trames `RIDE_STATUS_CHANGED` vers `ACCEPTEE`, `SUR_PLACE`, `EN_COURSE`, `TERMINEE`, `PAYEE` (statut d'origine, `revision` croissante, auteur `OPERATOR` de l'attribution). Non joués : SMS « Acceptée » et « Sur place » (section 5, point 6 du catalogue), captures du back-office. |
| G2-3.3 | 3 | Automatisé | Même `Idempotency-Key`, même corps : une seule course, `Idempotent-Replayed: true` ; même clé, autre corps : `422 IDEMPOTENCY_KEY_REUSED`, aucune seconde course. |
| G2-3.3 | 1 et 2 | Manuel (RECETTE) | Politique d'envoi des SMS réels : elle ne s'applique qu'avec un fournisseur autre que `fake`. |
| G2-3.4 | 1 et 2 | Automatisé | Annulation par l'opérateur d'une course `DISPATCH_OPERATEUR` avec motif ; `getRide` : `ANNULEE`, motif, rôle de l'auteur `OPERATOR`, statut d'origine `DISPATCH_OPERATEUR` ; rejeu de l'annulation à clé identique ; trame vers `ANNULEE` ; seconde annulation : `409 RIDE_NOT_CANCELLABLE`. |
| G2-3.4 | 3 | Automatisé (préalable P2) | Annulation par l'opérateur d'une course `EN_COURSE` : `409 RIDE_NOT_CANCELLABLE`, la course reste `EN_COURSE` sans trace d'annulation ; la course est ensuite terminée et encaissée pour que le service puisse se fermer. |
| G2-3.4 | 4 | Automatisé | `/topic/fleet/rides` : trame `ERROR` `FORBIDDEN` pour l'administrateur, aucune erreur pour le support, qui reçoit les trames d'une course créée. |
| G2-3.2 | toutes | Manuel (RECETTE) | SMS réels, hors pile de développement. |
| G2-4.1 | 1 à 5 | Automatisé (partie API, préalable P2) | `getCurrentFare` lu avant le geste ; `createHailedRide` : `201`, `EN_COURSE`, origine `HELEE`, mode `CASH`, prix annoncé = tarif lu, aucune réduction, chauffeur, véhicule et service du chauffeur de test ; rejeu à clé identique : même course, `Idempotent-Replayed: true` ; second geste pendant la course : `409 RIDE_IN_PROGRESS` ; trame `RIDE_STATUS_CHANGED` (`fromStatus` nul, auteur `DRIVER`, origine `HELEE`) sur `/topic/fleet/rides` ; `setRideDropoff` en cours de course : prix inchangé, trame `RIDE_UPDATED` (`dropoff`) ; `completeRide` : `TERMINEE`, prix inchangé ; `recordCashPayment` : `PAYEE`, prix final = tarif ; trames `EN_COURSE`, `TERMINEE`, `PAYEE` à révisions croissantes. Source : L1-RID-03, ADR 0007, contrat `createHailedRide`. |
| G2-4.1 | variante | Automatisé | Destination donnée à la fin seulement, sur un trajet inversé : `completeRide` sans destination `422 DROPOFF_REQUIRED` (la course reste `EN_COURSE`), puis avec destination : `TERMINEE` au même prix ; `setRideDropoff` après la fin : `409 DROPOFF_NOT_EDITABLE` ; encaissement : `PAYEE`. Source : contrat `completeRide` et `setRideDropoff`. |
| G2-4.2 | sans service ouvert | Automatisé | Aucun service ouvert : `createHailedRide` répond `409 NO_OPEN_SHIFT` et le nombre de courses du chauffeur ne change pas. Source : contrat `createHailedRide`. |
| G2-4.2 | tablette d'un autre véhicule | Non joué | Demande un second véhicule, une seconde tablette et un second chauffeur avec leur client Keycloak : hors de cette tranche (préalable P2 prévu pour un seul chauffeur). |
| G2-4.3, G2-4.4 | toutes | Non joués | 4.3 : la partie API se jouera avec la file locale du téléphone ; 4.4 : aucun attendu fixé (catalogue). |
| G2-5.1 | 2 et 3 | Automatisé (préalable P2) | Chauffeur en service, paramètres de suivi saisis (valeurs d'essai, section 6.12) : lot de trois points accepté (`acceptedCount` 3, aucun hors service, aucun doublon, aucun rejet), `reportingIntervals` égal aux cadences saisies ; une seule trame `VEHICLE_POSITION` par lot, avec le point le plus récent, reçue par l'opérateur, le gestionnaire, le support et l'administrateur : `driverId`, `shiftId` du service, `availability` `AVAILABLE`, source `TABLET`, vitesse, cap et précision, `receivedAt`, écart entre la mesure et la réception inférieur à 10 s (valeur mesurée jointe en annotation) ; plaque, prénom et nom absents du message (`expect.soft`) ; `getLatestVehiclePosition` et `listLatestVehiclePositions` (quatre rôles admis) rendent ce dernier point, le chauffeur et le service, `silent` faux ; un second lot plus récent met la position à jour ; chauffeur et passager : `ERROR FORBIDDEN` à l'abonnement, `403` aux deux routes de flotte. Source : L1-TRK-01, ADR 0043 et 0044, `websocket.md` 3.1, contrat. Non joué : la carte (CAP). |
| G2-5.1 | refus de l'envoi | Automatisé | `submitPositions` : opérateur `403` ; chauffeur avec un service inconnu `404 RESOURCE_NOT_FOUND` ; chauffeur sans `shiftId` : refus du client (4xx, le contrat ne fixe pas le code dans la description de l'opération). Source : contrat `submitPositions`. |
| G2-5.2 | toutes | Non joué | Huit services, huit tablettes, huit chauffeurs et leurs clients Keycloak : le préalable P2 ne prépare qu'un seul chauffeur ; durée du service d'essai à choisir par le testeur (catalogue). À jouer en recette avec la tablette d'essai et les positions simulées. |
| G2-5.3 | 1 à 3 | Automatisé (préalable P2) | Un lot de quatre points mesurés plus tôt dans le service, envoyé après des points plus récents : accepté, non diffusé comme position en direct (`websocket.md` 3.1), position en direct inchangée ; rejeu à clé identique : réponse d'origine, `Idempotent-Replayed: true` ; même lot sous une autre clé : `acceptedCount` 0, `duplicateCount` 4 ; même clé et lot différent : `422 IDEMPOTENCY_KEY_REUSED` ; lot mêlé (un doublon, un nouveau, un point daté du futur) : `acceptedCount` 1, `duplicateCount` 1, rejet `TIMESTAMP_IN_FUTURE` au bon rang. La coupure elle-même est simulée par le renvoi tardif du lot : la file du téléphone n'est pas jouée. |
| G2-5.3 | lot trop grand | Automatisé | Lot d'un point de plus que `maxBatchSize` : `422 POSITION_BATCH_TOO_LARGE`, et rejeu à clé identique : même refus (`Idempotent-Replayed` en `expect.soft`) ; puis un lot de la taille maximale exactement et un lot du point restant, sous de nouvelles clés : tous acceptés, aucun doublon (le refus n'avait rien enregistré). Non prouvé ici : l'unicité par véhicule, source et heure de mesure en base (SQL). |
| G2-5.4 | 1 à 4 (API) | Automatisé (préalable P2) | Fermeture du service : véhicule `OFF_DUTY`, sans service ni chauffeur, dernière position de son dernier service conservée ; points mesurés pendant le service et envoyés après la fermeture : acceptés, aucun hors service, trame `OFF_DUTY` (`driverId`, `shiftId`, `currentRideId` nuls) ; point mesuré après la fermeture : `200`, `acceptedCount` 0, rejet `OUTSIDE_SHIFT_PERIOD`, ni conservé ni diffusé, position inchangée. Source : ADR 0043, 0065 décision 1, contrat. Non joués : la carte (CAP) ; « l'app ne mesure rien sans service ouvert » (téléphone, DÉPEND) ; le rôle `TABLET` hors service (refusé au cœur pendant le pilote, aucun jeton `TABLET` disponible). |
| G2-5.5 | toutes | Automatisé, base neuve seulement | `getTrackingSettings` : `404 TRACKING_SETTINGS_NOT_SET` ; `submitPositions` : 5xx, dernière position du véhicule inchangée ; après `updateTrackingSettings` (valeurs d'essai), lecture identique à la saisie, et le même lot sous la même clé passe (`200`, pas de rejeu : rien n'avait été mémorisé), cadences rappelées. Sur une base où les paramètres existent déjà, le test se saute avec son motif (ils ne s'effacent pas). Source : contrat 3.18.0 et 3.19.0. |
| G2-5.6 | toutes | Non joué | Terrain, humain : fiche de test à rédiger en partie 3 (catalogue). |
| G2-6.1 | 1 à 4 (API) | Automatisé (préalable P2) | Chauffeur en service, délai d'essai de 5 s saisi (section 6.13), trois positions envoyées, puis silence réel : trame `ALERT_RAISED` d'une alerte `TABLET_SILENT` `OPEN` reçue sur `/topic/alerts` par l'opérateur, le gestionnaire, le support et l'administrateur (une seule trame chacun) ; véhicule, chauffeur et service du chauffeur de test, `rideId` et `raisedBy` nuls, position et heure de mesure égales à celles du dernier point envoyé, écart entre la dernière réception (lue à `getLatestVehiclePosition`) et la création de l'alerte au moins égal au délai saisi ; `getAlert` et `listAlerts` (filtres type, statut, véhicule) pour les quatre rôles ; `VehicleLiveStatus.silent` vrai (route du véhicule et liste de la flotte). Source : L1-TRK-02, contrat 3.18.0, `websocket.md` 3.3. Non joués : la carte et le bandeau du back-office (CAP). |
| G2-6.2 | retour des positions | Automatisé (préalable P2) | Un lot qui ne contient que des doublons (`acceptedCount` 0) ne ferme pas l'alerte et ne produit aucune trame `ALERT_UPDATED` ; un point nouveau la ferme : `RESOLVED`, `resolvedAt` renseigné, `ALERT_UPDATED` reçu par les quatre rôles, `silent` faux, alerte absente de `status=OPEN`. |
| G2-6.2 | fermeture du service | Automatisé (préalable P2) | `closeShift` alors que l'alerte est `OPEN` : l'alerte reste `OPEN`, sans `resolvedAt`. Un nouveau service du même véhicule ferme l'alerte accusée (`RESOLVED`) dès sa première position nouvelle, l'accusé et son commentaire restant lisibles. Source : contrat `acknowledgeAlert` (fermetures automatiques), `PositionService`. |
| G2-6.3 | accusé de réception | Automatisé (préalable P2) | Support et chauffeur : `403`, alerte inchangée ; gestionnaire avec commentaire : `200`, `ACKNOWLEDGED`, `acknowledgedBy.role` `FLEET_MANAGER` et identifiant renseigné, `acknowledgedAt` à l'heure du serveur (tolérance de 5 s sur l'horloge de la machine d'essai), commentaire rendu, `ALERT_UPDATED` reçu par le gestionnaire et l'opérateur ; second accusé (gestionnaire, puis opérateur) : `409 ALERT_ALREADY_ACKNOWLEDGED`, alerte et heure d'accusé inchangées ; `listAlerts` par statut. `getAlert` refusé (`403`) au chauffeur et au passager, `acknowledgeAlert` refusé (`403`) au passager ; `passenger` nul dans la trame `ALERT_RAISED`, à la relecture `getAlert` et dans les trames `ALERT_UPDATED` (champ réservé aux alertes `SAFETY`). |
| G2-6.3 | abonnement | Automatisé | `/topic/alerts` : aucune trame `ERROR` pour l'opérateur, le gestionnaire, le support et l'administrateur ; `ERROR FORBIDDEN` pour le chauffeur et le passager ; `listAlerts` : `200` pour les quatre rôles, `403` au chauffeur et au passager. Source : `websocket.md` 3.3 et 4, contrat `listAlerts`. |
| G2-6.4 | toutes | Automatisé, base neuve seulement | Délai jamais saisi (`getTrackingSettings` : `404 TRACKING_SETTINGS_NOT_SET`), service ouvert sans aucune position pendant une pause de détection entière plus 10 s (40 s par défaut) : aucune alerte `TABLET_SILENT` du service pour l'opérateur et le gestionnaire, `silent` faux, paramètres toujours non saisis à la fin (G2-5.5 reste jouable). Sur une base où les paramètres existent déjà, le test se saute avec son motif. Non joué : « après la saisie du délai, la détection s'applique à la vérification suivante » sur cette base neuve (saisir le délai consommerait la base neuve de G2-5.5) ; G2-6.1 prouve l'effet d'un délai modifié (valeur d'essai de 5 s, saisie avant le silence). Source : note de contrat 3.18.0 de L1-TRK-02 ; issue #202, question 1. |
| G2-6.5 | toutes | Non joué | Téléphone réel éteint, puis mode avion : demande l'app chauffeur avec envoi des positions et un téléphone d'essai (DÉPEND). La partie cœur (alerte, fermeture au retour des positions) est jouée par G2-6.1 et G2-6.2 ; la file renvoyée sans doublon n'est pas jouée (voir G2-5.3 pour le renvoi d'un lot). |
| G2-7.1 | 1 à 6 | Automatisé | Trois courses en espèces au prix annoncé et une quatrième `TERMINEE` non payée ; `getShiftSummary` avant fermeture (`cashHandoverId` nul) ; `closeShift` rend `cashHandoverId` ; remise `PENDING_VALIDATION` : service, chauffeur, véhicule, `cashRideCount` 3, montant attendu = somme des `amountDueXof` des trois courses payées (la non payée exclue), `listCashHandoverPayments` cohérente avec la remise ; lecture par le chauffeur (200) et par l'opérateur (403) ; validation du montant remis égal à l'attendu sans commentaire : `VALIDATED`, écart nul, auteur `FLEET_MANAGER`, rejeu à clé identique : réponse d'origine. Source : ADR 0012, L1-DRV-01, L1-DRV-02, contrat. Non prouvé ici : le journal de validation en base (`cash_handover_validations`, SQL). |
| G2-7.1 | variante | Automatisé | Service fermé sans course : remise créée `PENDING_VALIDATION` à montant nul, liste d'encaissements vide, validation à 0 sans commentaire. Source : ADR 0012, contrat `closeShift` (« même si aucune course n'a été payée en espèces »). |
| G2-7.2 | 1 à 3 | Automatisé | Encaissement d'un montant autre que le dû sans motif : `422 CASH_DISCREPANCY_REASON_REQUIRED`, course restée `TERMINEE` ; avec motif : `201`, motif rendu au chauffeur auteur, course `PAYEE` au prix final encaissé ; la remise compte le montant dû (attendu) et le montant déclaré à part, écart par encaissement dans `listCashHandoverPayments` ; validation avec un montant différent de l'attendu sans commentaire : `422 DISCREPANCY_COMMENT_REQUIRED` (remise restée en attente), avec commentaire : `200`, écart = remis moins attendu (négatif). Source : L1-PAY-01, L1-DRV-02, contrat. |
| G2-7.5 | toutes | Automatisé | Encaissement après validation : `409 CASH_HANDOVER_ALREADY_VALIDATED`, course restée `TERMINEE` et dans `listUnpaidRides`, remise inchangée ; seconde validation avec une autre clé : `409 CASH_HANDOVER_ALREADY_VALIDATED` ; rejeu de la première à clé identique : `200`, `Idempotent-Replayed: true`, même `validatedAt`. Source : ADR 0012, contrat `recordCashPayment` et `validateCashHandover`. |
| G2-7.6 | motif selon le rôle | Automatisé | `getPayment` et `listRidePayments` : motif rendu au chauffeur auteur, au gestionnaire et à l'administrateur ; jamais dans le corps rendu à l'opérateur ni au support (vérification stricte sur le texte du motif ; l'absence de la clé elle-même est vérifiée en `expect.soft`) ; `listCashHandoverPayments` : motif rendu au gestionnaire et à l'administrateur, `403` à l'opérateur, au support et au chauffeur, élément sans donnée du passager. Source : contrat (question 40, ADR 0046, ADR 0048, ADR 0063 décision 18). |
| G2-7.6 | trace d'accès | Non joué | Le contrat ne rend la trace par aucune route au lot 1 (`listCashHandoverPayments`, « Lecture ») : le comptage d'une ligne par lecture se prouve par SQL (identifiants seuls, catalogue) ou par test du cœur (`CashHandoverAccessTraceIntegrationTests`, `PaymentDiscrepancyReadTraceIntegrationTests`), pas par l'API. Passager et `listUnpaidRides` : non joués (aucun jeton de passager ; une course payée n'est jamais dans « non payées », donc aucun motif à y lire sans paiement Wave). |
| G2-7.7 | 1 et 2 | Automatisé | Fermeture pendant une course `EN_COURSE` : `409 RIDE_IN_PROGRESS`, service resté ouvert, aucune remise ; après fin de course et encaissement, fermeture `200` ; seconde fermeture : `409 NO_OPEN_SHIFT` ; rejeu de la première à clé identique : `200`, `Idempotent-Replayed: true`, même remise ; une seule remise pour le service. Source : contrat `closeShift` (ordre des refus). Non prouvé ici : la contrainte `cash_handovers_shift_uk` en base (SQL). |
| G2-7.3, G2-7.4, G2-7.8 | toutes | Non joués | 7.3 et 7.8 : partie téléphone (file locale, #396, #284) ; 7.4 : paiement Wave absent du cœur (#268). |

Avant de s'appuyer sur ces scénarios, deux limites : (1) le courtier STOMP simple n'accuse pas réception d'un abonnement accepté, les scénarios laissent donc 750 ms au serveur avant d'agir ; (2) ces scénarios n'ont pas encore tourné contre le cœur (pile non joignable depuis l'environnement de rédaction) : leur première exécution en CI peut révéler des écarts d'outil, à corriger ici, ou des anomalies du produit, à ouvrir en issue.

### 6.6 Écarts relevés entre le contrat et le code

Aucun écart n'est tranché ici ; chacun est à confirmer par l'architecte ou l'agent du dossier.

1. **Statut de la réponse de `createOperatorRide`.** Le contrat décrit la course créée sans dire son statut ; le code répond `RECHERCHE` (la bascule en `DISPATCH_OPERATEUR` suit après validation de la transaction, par un écouteur asynchrone du module `dispatch`). Un client qui lit `DISPATCH_OPERATEUR` dans la réponse de création ne le verra jamais ; il lit `getRide` ou la trame. Les scénarios attendent donc `RECHERCHE` à la création, puis `DISPATCH_OPERATEUR`.
2. **SMS au client d'une course saisie par l'opérateur.** Le contrat (`createOperatorRide`) dit que le client reçoit les étapes clés par SMS ; la documentation du code (`RideService`) dit que les SMS au client ne sont pas réalisés. Non vérifiable en développement (le faux fournisseur n'expose rien, section 5, point 6) : G2-3.1, partie SMS, reste non jouée.
3. **Zone de service absente d'une base neuve.** Le préalable P4 du catalogue suppose qu'une zone existe ; aucune migration n'en crée (la zone « Commune de Ziguinchor » de L1-TRK-04 a été saisie en recette à la main). Sur la pile de développement neuve, toute estimation répond `422 OUTSIDE_SERVICE_AREA`. Contournement des scénarios : section 6.2, point 5. À décider : un amorçage de la zone dans le script de la pile de développement, par l'agent `devops`.
4. **`backend/README.md` sur l'estimation.** Il écrit que `promoCode`, `distanceMeters`, `durationSeconds` et `route` valent `null` et qu'aucun appel à OSRM n'est fait ; le contrat dit que distance, durée et tracé sont fournis quand ils sont calculables. Sans effet sur les scénarios, qui ne lisent pas ces champs.

### 6.7 Points à vérifier à la première exécution en CI

- Adresse STOMP : `ws://localhost:8080/ws`, WebSocket natif, sous-protocole `v12.stomp` (lu dans `RealtimeConfiguration` : pas de SockJS). Le jeton est dans l'en-tête `Authorization` du `CONNECT`, comme `StompAccessInterceptor` le lit.
- Abonnement refusé : le cœur répond par une trame `ERROR` (`message:FORBIDDEN`) puis ferme la session ; le scénario de l'administrateur compte sur cette trame.
- Statut initial : `RECHERCHE` en réponse, `DISPATCH_OPERATEUR` ensuite (écart 1). Le délai d'attente de la bascule est de 10 secondes.
- Zone et repères : repères choisis dans la zone lue ; repli sur deux points calculés depuis le contour si moins de deux repères y sont.
- Le comptage des courses d'un client (`listRides` filtré par `customerPhone`) suppose que le filtre accepte le `+` encodé en `%2B`.

### 6.8 Exécution en CI (agent `devops`)

Workflow `.github/workflows/e2e.yml`, lancé sur les pull requests qui touchent `backend/`, `backoffice/`, `docs/api/`, `infra/`, `tests/e2e/` ou le workflow lui-même, et à la demande (`workflow_dispatch`). Deux jobs : « Utilitaires » (`--project=unitaires`, sans pile) et « Scénarios sur la pile de développement » (base neuve : PostgreSQL, rôles du cœur et Keycloak de `infra/docker-compose.yml`, sans OSRM ; cœur construit puis lancé en profil `dev` ; `--project=scenarios`). Aucun secret GitHub : le mot de passe des comptes de test est lu dans `infra/.env.example`. Artefacts, gardés 7 jours : `rapports-e2e-utilitaires` et `rapports-e2e-scenarios` (`playwright-report/`, `test-results/`, toujours), `journaux-e2e` (journal du cœur et `docker compose logs`, en cas d'échec).

### 6.9 Ce dont le workflow de CI avait besoin (besoins exprimés par `qa`)

- Variables : `FIDJU_KC_TEST_USERS_PASSWORD` (valeur de développement publique de `infra/.env.example`) ; les autres ont des valeurs par défaut qui conviennent à la pile de développement.
- Ordre de démarrage : service `postgres` et `postgres-roles`, Keycloak (import du royaume `fidju`, `infra/scripts/check-stack.sh`), puis le cœur en profil `dev` ; attendre `GET /actuator/health` du cœur avant de lancer les scénarios.
- Lancement : `cd tests/e2e && npm ci && npx playwright test`. Code de retour non nul si un test échoue.
- Artefacts à garder : `tests/e2e/playwright-report/`, `tests/e2e/test-results/` (JUnit, JSON, pièces jointes).

### 6.10 Préalable P2 : chauffeur identifié par script

Issue #521. Tout est dans `tests/e2e/` (`outils/chauffeur.ts`, `outils/keycloak-admin.ts`) ; rien n'est modifié dans `infra/`, `backend/` ni le workflow. Le test qui a besoin du chauffeur appelle `scene.chauffeur()` : la préparation tourne une fois par processus, au premier appel.

**Ce que fait la préparation (rejouable, chaque geste cherche d'abord ce qui existe).**

| Étape | Qui | Route ou API | Clé de recherche |
| --- | --- | --- | --- |
| Véhicule fictif `E2E-0001-ZG` (`ACTIVE`, 1000 km) | `gestionnaire-test` | `listVehicles`, `createVehicle` | immatriculation |
| Tablette fictive (IMEI `000000000000101`) | `gestionnaire-test` | `listTablets`, `createTablet` | IMEI |
| Association tablette-véhicule | `gestionnaire-test` | `assignTabletToVehicle` (dissociation préalable si la tablette ou le véhicule tient une autre association) | identifiants |
| Compte chauffeur, matricule `FDJ-E2E-01` | `admin-test` | `listUsers`, `createUser` (`activateUser` s'il est désactivé) | matricule |
| Client `fidju-tablette-<tabletId>` : public, connexion directe par mot de passe, mappeur d'audience `fidju-backend`, sans flux navigateur, portée des rôles restreinte (`fullScopeAllowed` faux) avec le seul rôle `DRIVER` mappé au client | `admin` de `master` | API d'administration Keycloak (`/admin/realms/fidju/clients`) | `clientId` |
| Utilisateur `fdj-e2e-01`, **identifiant égal à celui de l'annuaire du cœur**, rôle `DRIVER`, mot de passe commun des comptes de test | `admin` de `master` | `partialImport`, `reset-password`, `role-mappings` | nom d'utilisateur |

**Pourquoi l'identifiant de l'annuaire est imposé à Keycloak.** Avec le fournisseur d'administration `fake` (défaut du profil `dev`, `FIDJU_KC_ADMIN_PROVIDER`), `createUser` invente un identifiant et ne crée rien dans Keycloak. Le jeton du chauffeur porte le `sub` de Keycloak, que le cœur cherche dans son annuaire : on crée donc l'utilisateur Keycloak avec l'identifiant rendu par `createUser` (import partiel, qui conserve l'identifiant). Un utilisateur du même nom sous un autre identifiant (base précédente) est supprimé puis recréé. Avec le fournisseur `keycloak`, le compte existe déjà côté Keycloak sous le bon identifiant : la préparation le reconnaît et ne fait que le remettre en état.

**Contrôle de la préparation.** Elle obtient un jeton par le client `fidju-tablette-<tabletId>` et vérifie ses revendications : `azp` égal au client, `sub` égal au compte de l'annuaire, rôle `DRIVER`, audience `fidju-backend`. Un écart arrête le test avec le détail. Ensuite `openShift` (corps `startOdometerKm` seul : le véhicule vient de la tablette du jeton) doit rendre `201`, sans `403 TABLET_IDENTITY_REQUIRED`.

**Preuves jointes** (par test qui utilise le chauffeur) : `JRN-API` (opérateur), `JRN-API (chauffeur)` (échanges du chauffeur, sans jeton), `PREPARATION-P2` (identité, ce qui a été créé ou retrouvé, échanges de la préparation avec le cœur) et `TRAMES`. Aucun mot de passe ni jeton n'y figure.

**Garde-fous, contrôlés avant toute écriture (cœur ou Keycloak).** (1) Les adresses du cœur (`FIDJU_E2E_API_URL`) et de Keycloak doivent être sur `localhost`, `127.0.0.1`, `[::1]` ou `keycloak` et ne porter aucun chemin : `http://localhost:8180/auth` est le tunnel vers la console Keycloak de la recette (`infra/recette/README.md`) et est refusé. (2) Le royaume doit être `fidju`. (3) La découverte OIDC du royaume doit annoncer l'émetteur exact de la pile de développement : `http://<hôte autorisé>:8180/realms/fidju`, sans `/auth`. Un refus arrête le test avant tout appel d'écriture. Ces contrôles réduisent fortement le risque de viser la recette sans l'exclure absolument : ils reposent sur les adresses et sur ce que le serveur annonce. Le client créé n'existe que dans la base Keycloak de la pile de développement (pas dans `realm-fidju.json`) et disparaît avec elle (`docker compose down -v`). **Exception à l'ADR 0055, validée par l'ADR 0079.** Ce client public à connexion directe par mot de passe est une exception de développement à l'ADR 0055 (connexion du chauffeur par code d'autorisation avec PKCE), admise par l'ADR 0079 (`docs/decisions/0079-exception-de-developpement-a-l-adr-0055-pour-les-tests-de-bout-en-bout.md`) aux conditions qu'elle fixe : pile de développement seulement, client créé à l'exécution par `tests/e2e/`, jamais repris en recette ni en production. Retirer ou affaiblir un des garde-fous ci-dessus demande une nouvelle ADR. Il garde au moins la portée restreinte : seul `DRIVER` est mappé. Données fictives seulement : numéros de `donnees/numeros-fictifs.ts` (liste des comptes chauffeurs distincte de celle des clients, car le numéro d'un compte est unique), courriel en `.invalid`, IMEI et immatriculation fictifs.

**À vérifier à la première exécution en CI (pile réelle non disponible à la rédaction).**
- `partialImport` de Keycloak 26.7 conserve bien l'`id` de l'utilisateur, ses `credentials` et ses `realmRoles` (la préparation relit l'utilisateur et échoue avec un message précis si l'identifiant n'est pas conservé ; mot de passe et rôles sont de toute façon réappliqués par `reset-password` et `role-mappings`).
- Le compte `admin` de `master` obtient un jeton par `admin-cli` avec la valeur de `KC_BOOTSTRAP_ADMIN_PASSWORD` de `infra/.env.example` (le message d'erreur nomme `FIDJU_E2E_KC_ADMIN_PASSWORD` sinon).
- Le client créé par l'API reçoit bien les portées par défaut du royaume (dont `roles`, qui porte `realm_access`) : le contrôle des revendications le vérifie.
- Rejeu à clé identique de `assignRideManually` et de `recordCashPayment` : réponse d'origine avec `Idempotent-Replayed: true` (contrat, section « Idempotence »). Un écart serait une anomalie du produit ou du contrat, à ouvrir en issue.
- `completeRide` sans corps pour une course saisie par l'opérateur (la destination reste celle de la commande) et `recordCashPayment` au montant dû, sans motif d'écart.
- Encaissement : trame `RIDE_STATUS_CHANGED` vers `PAYEE` sur `/topic/fleet/rides` (`RideRealtimeMessages`).

### 6.11 Remise de caisse et course hélée (tranche du 10 décembre 2026)

- Les courses en espèces des scénarios de caisse sont des courses hélées créées par le chauffeur de test sur son service (`outils/caisse.ts`) : l'origine n'entre pas dans la remise de caisse. Chaque test ouvre et ferme son propre service, donc sa propre remise ; les montants attendus se calculent sur les courses du test, jamais sur la base entière.
- Chaque test de caisse valide sa remise avant de finir, pour laisser la base de développement propre. Les courses `TERMINEE` non payées de G2-7.1 et G2-7.5 restent par construction dans « Courses non payées » (une course terminée ne s'annule pas, et l'encaissement tardif est refusé une fois la remise validée) : deux de plus à chaque exécution sur une base qui n'est pas neuve.
- Les attendus de montant sont lus aux réponses (prix de la course, montant dû) ; aucune valeur de tarif n'est écrite en dur. L'écart de G2-7.2 est la moitié du montant dû, arrondie à l'entier inférieur : une valeur d'essai, sans règle métier.
- Comptes utilisés : `operateur-test`, `gestionnaire-test` (valide), `admin-test` (consulte), `support-test`, plus le chauffeur de test du préalable P2.
- À vérifier à la première exécution en CI : (1) l'opérateur et le support reçoivent `200` sans motif à `getPayment` et `listRidePayments` ; (2) `RIDE_UPDATED` porte `dropoff` dans `changes` après `setRideDropoff` (`websocket.md`, section 3.2) ; (3) la réponse du rejeu de `closeShift` à clé identique porte `Idempotent-Replayed: true` ; (4) `getShiftSummary` rend `cashHandoverId` nul sur un service ouvert ; (5) une course `TERMINEE` non payée ne bloque pas la fermeture du service.
- Levé (10 décembre 2026, CI de la PR #604) : le chauffeur d'une course n'est pas servi dans la vue du chauffeur (`driver` nul, `RideViews`, ADR 0033 décisions ouvertes). G2-4.1 vérifie `driver` nul ou absent côté chauffeur, et `driver.id` sur la vue du back-office ; `vehicle` et `shiftId` restent vérifiés côté chauffeur (servis, `shiftId` masqué au seul passager).
- Aucune règle n'est inventée : un attendu sans source écrite n'est pas affirmé (trace d'accès comptée, passager, tablette d'un autre véhicule : voir les lignes « Non joué » du tableau de la section 6.5).

### 6.12 Positions des tricycles (tranche du 10 décembre 2026)

- **Un seul tricycle.** Le préalable P2 ne prépare qu'un véhicule, une tablette et un chauffeur. Les scénarios prouvent la chaîne pour ce tricycle (envoi, trame, dernier relevé, hors service) ; ils ne prouvent ni la tenue à huit, ni la cadence dans la durée (G2-5.2), ni la lisibilité de la carte (G2-5.6). Le rejeu d'une clé depuis une autre tablette demande une seconde tablette : non joué.
- **Valeurs d'essai des paramètres de suivi** (`outils/positions.ts`, `PARAMETRES_DE_SUIVI_D_ESSAI`), saisies par `admin-test` **seulement si `getTrackingSettings` répond `404 TRACKING_SETTINGS_NOT_SET`**. Aucune n'est une règle : le contrat n'en fixe aucune (question ouverte 12 du README du contrat, issue #202). À saisir par le titulaire en recette. Cadence en service 30 s, en course 10 s, hors service 300 s (sans effet au pilote) ; heures d'ouverture tous les jours de 06:00 à 22:00 (sans effet au pilote) ; seuil de déplacement hors service 200 m (sans effet au pilote) ; délai de la tablette silencieuse 3600 s (long, pour qu'aucune alerte `TABLET_SILENT` ne naisse pendant un essai) ; taille maximale d'un lot 20 (petite, pour jouer le lot trop grand). **Ces valeurs restent en base de développement** : un paramètre saisi ne s'efface pas.
- **Ordre.** G2-5.5 s'exécute en premier dans son fichier et se saute si les paramètres existent déjà : sur la pile neuve de la CI il passe, sur une base de développement déjà utilisée il se saute avec son motif. Les autres tests de la tranche saisissent les valeurs d'essai si elles manquent. Les fichiers `g2-3`, `g2-4` et `g2-7` ne touchent pas aux paramètres de suivi.
- **Horloge.** Les instants de mesure viennent de l'horloge de la machine d'essai, supposée celle du cœur (pile locale ou CI). Chaque test attend 1,7 s d'âge du service avant d'envoyer, pour que les points mesurés « plus tôt » restent dans la période du service. Une horloge d'essai en avance sur celle du cœur ferait rejeter des points (`TIMESTAMP_IN_FUTURE`), en retard avant le début du service (`OUTSIDE_SHIFT_PERIOD`).
- **Remise de caisse.** Le test hors service (G2-5.4) ferme un service sans course : la remise de montant nul est validée à la fin, comme dans les scénarios de caisse. Les autres tests laissent le service se fermer au nettoyage, comme G2-3 et G2-4.
- **Passager.** `passager-test` obtient son jeton par `fidju-dev-cli` (mot de passe, `infra/README.md`) : il sert à prouver le refus du passager (STOMP et routes de flotte).
- **À vérifier à la première exécution en CI** (pile non disponible à la rédaction) : (1) `passager-test` obtient un jeton par mot de passe ; (2) le chauffeur reçoit `ERROR FORBIDDEN` à l'abonnement à `/topic/fleet/positions` avec le jeton du client de sa tablette ; (3) `getLatestVehiclePosition` rend `driver` avec le prénom ; (4) le rejeu d'un refus `POSITION_BATCH_TOO_LARGE` porte `Idempotent-Replayed: true` (assertion souple) ; (5) `IDEMPOTENCY_KEY_REUSED` pour un lot différent sous la même clé sur `submitPositions` ; (6) la trame `OFF_DUTY` après la fermeture (`websocket.md` 3.1) ; (7) aucune clé `plateNumber`, `firstName`, `lastName` dans la trame (assertions souples).
- **Écart catalogue / contrat (levé le 10 décembre 2026, section 6.13 : le catalogue suit désormais `websocket.md`).** G2-5.1 (catalogue) attendait que `VEHICLE_POSITION` porte « le véhicule et le nom du chauffeur » ; `websocket.md` 3.1 ne met dans le message que `vehicleId`, `fleetNumber` et `driverId` (plaque, prénom et nom absents, minimisation). Les scénarios suivent `websocket.md` : le nom du chauffeur se lit par `getLatestVehiclePosition` (`driver.firstName`).

### 6.13 Tablette silencieuse (tranche du 10 décembre 2026)

- **Un seul tricycle.** Comme en 6.12, le préalable P2 ne prépare qu'un véhicule, une tablette et un chauffeur : les scénarios prouvent la chaîne pour ce tricycle (détection, trame, lecture, accusé, fermeture). Ni l'alerte de plusieurs tricycles à la fois, ni le téléphone réel éteint ou en mode avion (G2-6.5), ni la carte (repère « silencieux ») ne sont jouées.
- **Délai d'essai.** Le contrat fixe un minimum de 1 s (`silentTabletThresholdSeconds`, `TrackingSettingsRules`) et aucune valeur. Les scénarios G2-6.1 à G2-6.3 saisissent **5 s** (`DELAI_D_ESSAI_SECONDES`, valeur d'essai sans règle métier : 1 s laisserait trop peu de marge aux étapes qui suivent l'envoi) et **remettent le délai d'avant** en fin d'essai (`outils/tablette-silencieuse.ts`, `fixerDelaiDeTabletteSilencieuse` : seule cette valeur change, les quatre autres restent celles en vigueur ; si rien n'avait jamais été saisi, les valeurs d'essai de la section 6.12 le sont d'abord, délai de 3600 s). Un délai court ne reste en base que si le processus d'essai est tué avant la fin du test, ou si la remise elle-même échoue : un échec de remise (statut autre que 200, ou erreur) n'est jamais ignoré, il est signalé par un avertissement dans la sortie du test (sans corps de réponse) et retenté dans le `finally` du test.
- **Attente réelle.** La détection est une tâche planifiée à délai fixe : `SilentTabletAlerts.CHECK_INTERVAL`, propriété `fidju.tracking.silent-tablet-check-interval`, **30 s par défaut** (aucun réglage dans `backend/src/main/resources` ni dans le workflow `e2e.yml`). Une alerte apparaît au plus « délai saisi + pause » après la dernière réception : 5 s + 30 s = 35 s au pire. Les tests attendent la trame au plus 5 + 30 + 15 s (marge) = 50 s ; G2-6.4 attend 30 + 10 = 40 s sans rien voir venir.
- **Durée ajoutée à la CI** (valeurs par défaut) : G2-6.4 40 s ; G2-6.1/6.2 et G2-6.2/6.3 chacun 5 s à 35 s d'attente (en moyenne une vingtaine de secondes) plus une dizaine de secondes d'étapes ; l'abonnement seul quelques secondes. Au total, **environ 1 min 40 s en moyenne, 2 min 30 au pire**, à comparer au délai de 15 minutes de l'étape « Jouer les scénarios » de `e2e.yml`. Besoin exprimé à l'agent `devops` (hors du dossier de `qa`) : si cette durée gêne, régler la pause du cœur de la pile de développement par la variable d'environnement `FIDJU_TRACKING_SILENT_TABLET_CHECK_INTERVAL` (liaison souple de Spring, durée ISO 8601, par exemple `PT2S`) au lancement du cœur dans `e2e.yml` et dans la pile de développement, et donner la même valeur en secondes à `FIDJU_E2E_SILENT_CHECK_SECONDS`. Sans cela, les scénarios restent corrects avec les valeurs par défaut.
- **Ordre et bases neuves.** Playwright joue les fichiers d'un projet dans l'ordre alphabétique, un processus à la fois. `scenarios/00-base-neuve.spec.ts` (G2-6.4) passe donc avant `g2-3-…` à `g2-7-…`, et ne saisit aucun paramètre de suivi ; G2-5.5 (premier test de `g2-5-positions.spec.ts`) trouve la base encore neuve, puis la consomme. Dans la même exécution sur la pile neuve de la CI, **les deux tests « base neuve » passent**. Sur une base de développement déjà utilisée (paramètres saisis, ils ne s'effacent pas), **les deux se sautent** avec leur motif ; G2-6.4 se rejoue alors sur une base recréée (`docker compose down -v`). G2-6.1 à G2-6.3 saisissent les valeurs d'essai si elles manquent (`garantirParametresDeSuivi`) et ne dépendent pas de l'état de la base.
- **Alertes laissées en base.** La fermeture d'un service ne ferme pas l'alerte (G2-6.2) et une seule alerte non résolue existe par véhicule : un test qui laisserait une alerte ouverte empêcherait la suivante. G2-6.1 laisse l'alerte `RESOLVED` ; G2-6.2/6.3 la ferme par un nouveau service du même véhicule. Une alerte restée ouverte par un test interrompu est fermée par la première position nouvelle de ce véhicule (tout test de positions, ou le prochain passage de G2-6).
- **Remises de caisse.** G2-6.2/6.3 ferme deux services sans course : leurs remises de montant nul sont validées en fin de test, comme dans les scénarios de caisse.
- **Horloge.** Comme en 6.12 : l'horloge de la machine d'essai est supposée celle du cœur (pile locale ou CI), pour l'heure de mesure des points et la tolérance de 5 s sur `acknowledgedAt`.
- **À vérifier à la première exécution en CI** (pile non disponible à la rédaction) : (1) la pause de détection est bien de 30 s (sinon régler `FIDJU_E2E_SILENT_CHECK_SECONDS`) ; (2) `updateTrackingSettings` accepte une modification du seul délai quand les paramètres existent ; (3) `getLatestVehiclePosition` rend `200` avec `lastPosition` nul pour un véhicule qui n'a jamais reçu de position (G2-6.4 lit `silent` avant tout envoi) ; (4) `acknowledgeAlert` accepte une alerte dont le service est déjà fermé, et un second accusé d'un autre rôle (opérateur) répond bien `409` ; (5) `ALERT_UPDATED` n'est pas émis pour un lot de doublons ; (6) les quatre rôles reçoivent `ALERT_UPDATED` à la fermeture ; (7) l'administrateur reçoit `/topic/alerts` (`websocket.md` 4) et `acknowledgedBy.userId` est renseigné pour le gestionnaire.
- **Écarts contrat / code.** Aucun relevé à la lecture de `SilentTabletAlerts`, `PositionService`, `AlertController` et du contrat pour les points joués. Un point de catalogue est aligné sur le contrat dans cette tranche : G2-5.1 attendait « le nom du chauffeur » dans `VEHICLE_POSITION` ; `websocket.md` 3.1 n'y met que `driverId` (minimisation). Le texte du catalogue suit désormais `websocket.md` ; l'écart signalé en section 6.12 est levé.
- Aucune règle n'est inventée : le délai d'essai, les commentaires d'accusé et les durées d'attente sont des valeurs d'essai, sans règle métier ; le délai réel est à saisir par le titulaire (issue #202, question 1).
