# Contrat d'API FIDJU

Ce dossier contient le contrat d'API v1, qui couvre les stories du lot 1 (`docs/backlog/lot-1.md`) et elles seules. Le code suit le contrat, pas l'inverse : aucune route n'est codée côté back-end, mobile ou back-office avant d'y figurer.

| Fichier | Contenu |
| --- | --- |
| `openapi.yaml` | Routes REST sous `/api/v1` (OpenAPI 3.1) |
| `websocket.md` | Temps réel : point de connexion `/ws` (STOMP), destinations, messages, autorisations, reconnexion |

## Comment lire le contrat

- **Ouvrir le fichier** dans un afficheur OpenAPI, par exemple `npx @redocly/cli preview-docs docs/api/openapi.yaml`, ou l'importer dans Swagger Editor. La description générale (`info.description`) pose les conventions communes : montants, dates, points, rôles, idempotence, erreurs, pagination.
- **Un tag par module** Spring Modulith : `account`, `fleet`, `driver`, `tracking`, `pricing`, `ride`, `dispatch`, `payment`, `safety`, `notification`. La description du tag `ride` contient le tableau des transitions de statut et l'opération qui porte chacune.
- **Rôles** : l'extension `x-roles` de chaque opération liste les rôles autorisés. Une liste vide signale une route publique (connexion par SMS, lien de partage, notifications des fournisseurs de paiement). Le rôle `TABLET` n'est pas un utilisateur : c'est l'identité propre de la tablette, qui envoie les positions hors service quand aucun chauffeur n'est connecté (ADR 0011).
- **Idempotence** : les opérations appelées depuis les apps mobiles et la tablette exigent l'en-tête `Idempotency-Key` (paramètre `IdempotencyKeyRequired`) ; les autres l'acceptent (`IdempotencyKeyOptional`). Une réponse qui contient des jetons ou un autre secret d'authentification n'est jamais mémorisée ni réémise : `verifyOtp`, qui renvoie les jetons, ne porte donc pas l'en-tête, et son rejeu est neutralisé par le code à usage unique (`OTP_EXPIRED`). Les erreurs 5xx et les réponses `429` ne sont jamais mémorisées.
- **Erreurs** : format `Problem` (RFC 9457) avec un `code` métier ; la liste des codes et leur statut HTTP est dans la description du schéma `ErrorCode`.
- **Génération de clients** : les identifiants (`operationId`, schémas, champs) sont en anglais et stables ; ils servent de noms aux méthodes et classes générées.

### Correspondance avec les parcours clés (section 2 du dossier)

| Parcours | Opérations principales |
| --- | --- |
| 1. Commande par le passager | `requestOtp`, `verifyOtp`, `searchPlaces`, `createPriceEstimate` (avec code promotionnel), `createPassengerRide`, `getRide`, puis après la course `initiateMobileMoneyPayment` (ADR 0009), `getRideReceipt`, `rateRide` ; WebSocket `/topic/rides/{rideId}/…` |
| 2. Commande par l'opérateur | `createPriceEstimate`, `createOperatorRide`, `listUnassignedRides`, `assignRideManually`, `cancelRide` |
| 3. Course hélée | `createHailedRide`, `setRideDropoff`, `completeRide`, `recordCashPayment` |
| 4. Prise de service | Connexion Keycloak par identifiant et mot de passe (ADR 0010), `listMyPlannedShifts`, `getCurrentShift`, `openShift`, `getTabletReportingConfig`, `submitPositions` |
| 5. Fin de service | `closeShift` (crée la remise de caisse, ADR 0012), `getShiftSummary`, `getCashHandover`, `validateCashHandover`, `listUnpaidRides` |
| 6. Incident | `triggerSafetyAlert`, `acknowledgeAlert` ; WebSocket `/topic/alerts` |
| 7. Usage hors service | `submitPositions` sous l'identité `TABLET`, `updateTrackingSettings` (heures d'ouverture, cadence et seuil), `listAlerts` (`OFF_DUTY_MOVEMENT`, réservée au gestionnaire de flotte ; `OUT_OF_ZONE`), `acknowledgeAlert`, `createZone` (ADR 0011) ; WebSocket `/topic/alerts/driver-activity` |

### Fonctions ajoutées au lot 1 (ADR 0013)

| Story | Opérations principales |
| --- | --- |
| L1-PRC-02 — Codes promotionnels | `listPromoCodes`, `createPromoCode`, `getPromoCode`, `updatePromoCode`, `listPromoCodeRedemptions` ; `promoCode` dans `createPriceEstimate` ; `discountXof` et `amountDueXof` sur la course |
| L1-PAY-03 — Remboursement | `createRefund` (remboursement total seulement, en attendant l'arbitrage de la question 30), `listRefunds`, `getRefund` |
| L1-PAY-04 — Reçu | `getRideReceipt`, `sendRideReceiptSms` |
| L1-DRV-03 — Dossier chauffeur | `listDriverDocuments`, `uploadDriverDocument`, `getDriverDocument`, `updateDriverDocument`, `deleteDriverDocument`, `downloadDriverDocumentFile`, `getDriverSettings`, `updateDriverSettings` ; alerte `DRIVER_LICENSE_EXPIRING` |
| L1-DRV-04 — Planning des services | `listPlannedShifts`, `createPlannedShift`, `getPlannedShift`, `updatePlannedShift`, `cancelPlannedShift`, `listMyPlannedShifts` ; alerte `OFF_SCHEDULE_SHIFT` (gestionnaire de flotte seulement, `/topic/alerts/driver-activity`) |
| L1-FLT-02 — Entretien des véhicules | `listOdometerReadings`, `recordOdometerReading`, `correctOdometerReading`, `listMaintenancePlans`, `createMaintenancePlan`, `getMaintenancePlan`, `updateMaintenancePlan`, `listMaintenanceRecords`, `recordMaintenance` ; statut `MAINTENANCE` ; alerte `MAINTENANCE_DUE` |

## Vérifier le contrat

```
pip install openapi-spec-validator
openapi-spec-validator docs/api/openapi.yaml

npx @redocly/cli@1.34.3 lint docs/api/openapi.yaml
```

Les deux commandes doivent passer sans erreur avant toute fusion.

## Règles d'évolution

1. **Pull request dédiée.** Toute modification du contrat (`openapi.yaml` ou `websocket.md`) passe par une pull request qui ne contient que cette modification, relue par l'architecte. Le code qui l'implémente suit dans des pull requests séparées.
2. **Versionnement.** Le numéro `info.version` suit le versionnement sémantique.
   - Correctif (`1.0.x`) : description, exemple, faute, sans effet sur les échanges.
   - Mineure (`1.x.0`) : ajout compatible — nouvelle route, nouveau champ facultatif en entrée, nouveau champ en sortie (y compris toujours présent et déclaré dans `required` d'un schéma de réponse, comme `Ride.revision` en 1.1.0), nouvelle valeur d'énumération en sortie, nouveau code d'erreur, nouveau type de message WebSocket. Les clients ignorent les champs, valeurs et types inconnus.
   - Majeure : suppression ou renommage d'une route, d'un champ ou d'une valeur, champ d'entrée rendu obligatoire, champ de sortie existant rendu facultatif ou nullable, changement de type ou de sens. Elle crée un nouveau préfixe (`/api/v2`) ; l'ancienne version reste servie le temps que les apps installées soient mises à jour.
   - Avant la première mise en service : tant qu'aucun serveur n'expose le contrat et qu'aucune app n'est installée chez un utilisateur, une version majeure garde le préfixe `/api/v1`, car il n'existe aucune ancienne version à servir. Le numéro `info.version` change quand même, pour signaler la rupture aux équipes qui génèrent des clients. Cette tolérance prend fin à la première mise en recette ; « contrat v1 » désigne le préfixe `/api/v1`, pas le numéro `info.version`.
3. **Identifiants figés.** Un `operationId`, un nom de schéma ou de champ publié ne change pas sans version majeure.
4. **Pas de route spéculative.** Une route n'entre dans le contrat que si une story du lot en cours la demande. Les éléments du lot 2 déjà modélisés (Orange Money) sont signalés comme tels dans leur description.
5. **Questions ouvertes.** Un paramètre métier non arbitré n'est jamais figé dans le contrat : il devient un paramètre d'administration ou de configuration, et il est listé ci-dessous jusqu'à sa décision.
6. **Sujets sensibles.** Une pull request qui touche à l'authentification, au paiement, aux données personnelles ou aux positions porte le label `validation-humaine`.

## Historique des versions

| Version | Pull request | Changements |
| --- | --- | --- |
| 1.0.0 | #2 | Contrat initial du lot 1 |
| 1.1.0 | #9 | Ajout de `Ride.revision`, règle de fusion unique et ordre de reconnexion du WebSocket |
| 2.0.0 | Arbitrages du 23 octobre | Version majeure, sous le préfixe `/api/v1` (aucune version encore servie) : retrait de `createCashHandover` et du schéma `CashHandoverCreate`, retrait des codes d'erreur `SHIFT_NOT_CLOSED` et `CASH_HANDOVER_ALREADY_EXISTS` (ADR 0012) ; `operatingHours`, `offDutyMovementThresholdMeters` et `reportingIntervals.offDutySeconds` obligatoires en entrée de `updateTrackingSettings` (ADR 0011). Ajouts compatibles : routes et champs des ADR 0009 à 0013, rôle `TABLET`, messages `PAYMENT_AWAITED`, `PAYMENT_TIMEOUT`, `PAYMENT_RECEIVED`, destination `/topic/alerts/driver-records`. Corrections de la revue (même PR) : correction journalisée d'un relevé de kilométrage par le gestionnaire (`correctOdometerReading`, statut `OdometerReadingStatus`, origine `CORRECTION`, code `ODOMETER_READING_ALREADY_INVALIDATED`), contrôle des relevés par rapport au dernier relevé valide ; `Payment.revision` (ordre propre à chaque paiement) et règle de fusion des paiements réécrite dans `websocket.md` ; alertes `OFF_DUTY_MOVEMENT` et `OFF_SCHEDULE_SHIFT` réservées à `FLEET_MANAGER` (destination `/topic/alerts/driver-activity`, filtrage de `listAlerts` et `getAlert`, ADR 0011) ; remboursement total seulement en attendant l'arbitrage du remboursement partiel (code `REFUND_PARTIAL_NOT_ALLOWED`) ; réservation du montant par les remboursements en attente (`Payment.pendingRefundAmountXof`, code `REFUND_PENDING`, montant encore remboursable = montant payé − remboursés − en attente) ; remboursements réussis sur le reçu avec leur montant et leur date (`Receipt.refunds`, schéma `ReceiptRefund`) |
| 2.1.0 | #90 | Corrections B2 et B3 de la revue de conformité, avant le codage de L1-ACC-01. B2 : règle générale « aucun secret mémorisé » dans la section « Idempotence » (une réponse qui contient des jetons ou un secret d'authentification n'est jamais mémorisée ni réémise) ; retrait de l'en-tête `Idempotency-Key` de `verifyOtp` (ignoré s'il est envoyé) et de sa réponse `409`, le rejeu d'un code consommé donnant `422 OTP_EXPIRED`. B3 : compteur d'essais erronés et blocage `OTP_LOCKED` rattachés au numéro de téléphone, pas à `otpRequestId` ; `requestOtp` refusé pendant le blocage (`429 OTP_LOCKED`), sans révéler l'existence ni le rôle d'un compte ; limites par adresse IP et limite globale de SMS (`429 RATE_LIMITED`, `Retry-After`) en plus des limites par numéro ; paramètres sans valeur, listés à la question 10. Précisions de la revue de conformité (même PR) : C49, au plus un code actif par numéro (une nouvelle demande servie rend la précédente `OTP_EXPIRED`), consommation atomique du code (deux vérifications concurrentes pour le même numéro, une seule réussit) et création du compte passager idempotente par numéro ; C50, `otpRequestId` inconnu, expiré, consommé, remplacé ou émis pour un autre numéro : `422 OTP_EXPIRED` sans comparer le code ni compter d'essai, essai erroné compté seulement sur le numéro de la demande valide, demande pour un numéro de chauffeur ou de back-office traitée exactement comme une vraie (sans SMS), blocage de durée fixe non progressive et journalisé avec le numéro masqué ; C51, réponses `429` jamais mémorisées avec la clé d'idempotence (règle générale, toutes routes, comme les 5xx), rejeu de `requestOtp` compté dans la limite par adresse IP mais ni dans la limite par numéro ni dans la limite globale de SMS. Version mineure : aucune requête valide jusque-là n'est refusée (l'en-tête retiré devient facultatif et ignoré), aucun champ n'est retiré, et `OTP_EXPIRED`, `OTP_LOCKED` et `RATE_LIMITED` étaient déjà des réponses déclarées de ces opérations ; aucun serveur n'expose encore le contrat |
| 2.2.0 | Décision du 31 octobre (ADR 0033) | Note moyenne du chauffeur montrée au passager : champ facultatif et nullable `DriverSummary.averageRating` (nombre, une décimale, de 1 à 5), calculé par le serveur sur les notes des 12 derniers mois glissants, `null` sous 5 notes (« Nouveau chauffeur »), nombre de notes non exposé. Renseigné seulement dans la vue du passager d'une course `ACCEPTEE`, `SUR_PLACE` ou `EN_COURSE` ; `null` ou absent ailleurs (chauffeur, back-office). Description de `DriverSummary` et de `getRide`, exemple et règle de minimisation de `websocket.md` (section 3.4) mis à jour. Arbitrages du 31 octobre (issue #58) et avis de conformité sur cette décision (même PR) : C82, arrondi en nombres entiers à partir du nombre et de la somme des notes, ⌊(20 × somme + n) / (2 × n)⌋ dixièmes, jamais sur une moyenne en virgule flottante ; C84, `Driver.averageRating` (`listDrivers`) défini avec la même règle et renvoyé au seul `FLEET_MANAGER` et à `ADMIN`, absent pour `OPERATOR` et `SUPPORT`, sans usage pour l'attribution (description de `listDrivers` réécrite) ; C83, `UserProfile.averageRating` défini pour le rôle `DRIVER` : même valeur que celle du passager, recalculée une fois par nuit (fenêtre de 12 mois close au dernier passage de minuit, `Africa/Dakar`), rôle `PASSENGER` inchangé. Version mineure : nouveau champ en sortie ; `Driver.averageRating` n'a jamais été dans `required`, son absence pour deux rôles est donc compatible |
| 3.0.0 | Issue #123 (ADR 0034 point 4, ADR 0035 point 1) | Correction du constat C2 de la revue de conformité (`docs/conformite/revue-contrat-api-v1.md`) : service et positions rattachés à la tablette et au chauffeur appelants, identifiés par le jeton, et non à des identifiants déclarés par le client. Règle « Tablette appelante » dans la section « Sécurité et rôles » (`info.description`). `openShift` : le service s'ouvre sur le véhicule de la tablette appelante ; `ShiftOpen.vehicleId` est retiré (ignoré s'il est encore envoyé) ; `409 TABLET_NOT_ASSOCIATED` si la tablette n'a pas de véhicule. `submitPositions` : véhicule des points déduit de la tablette appelante, source enregistrée toujours `TABLET` ; `PositionPoint.source` devient facultatif et déprécié (une autre valeur que `TABLET` reste rejetée, `SOURCE_NOT_ALLOWED`) ; avec `DRIVER`, `shiftId` doit désigner un service du chauffeur appelant sur le véhicule de la tablette appelante, avec `TABLET`, un service de ce véhicule (`404 RESOURCE_NOT_FOUND` sinon). Nouveau code `403 TABLET_IDENTITY_REQUIRED` sur ces deux opérations : jeton qui n'identifie aucune tablette, ou une tablette inconnue de la flotte ; contrôle d'accès fait avant la clé d'idempotence, jamais mémorisé. Réserves de la revue de conformité (même PR) : constat 5, l'identifiant de la tablette appelante entre dans l'empreinte d'idempotence de ces deux opérations (même clé rejouée depuis une autre tablette : `422 IDEMPOTENCY_KEY_REUSED`, réponse mémorisée jamais réémise) ; constat 6, point mesuré avant `Tablet.associatedAt` de l'association en cours rejeté individuellement et non conservé (nouvelle valeur `BEFORE_TABLET_ASSOCIATION` de `PositionBatchResult.rejected[].reason`), jamais rattaché au véhicule actuel, en attendant l'ADR ; constat 7, `submitPositions` précise que `409 TABLET_NOT_ASSOCIATED`, `422 POSITION_BATCH_TOO_LARGE` et `404` sur `shiftId` sont des erreurs métier mémorisées avec la clé, et que `403 TABLET_IDENTITY_REQUIRED` ne l'est jamais. Version majeure : un champ d'entrée obligatoire est retiré (`ShiftOpen.vehicleId`) et deux règles d'entrée sont durcies (jeton `DRIVER` sans tablette refusé, `shiftId` contrôlé contre le véhicule de la tablette). Préfixe `/api/v1` gardé : le cœur est servi en recette, mais aucun jeton `DRIVER` ni `TABLET` n'y est délivré (clients de l'app chauffeur et des tablettes encore absents du royaume de recette, `infra/recette/README.md`) et aucune app chauffeur n'est installée ; il n'existe donc aucun appelant de ces deux opérations à servir en 2.x. Cet écart à la règle 2 (tolérance close à la première mise en recette) est accepté pour la version 3.0.0 seulement par l'ADR 0037 |
| 3.1.0 | Issue #147 (ADR 0038, points 1 à 3) | Planning des services (L1-DRV-04, partie 2) : créneaux à venir seulement et journal sans le texte de la note. `createPlannedShift` : début postérieur à l'heure du cœur, sinon nouveau code `422 PLANNED_SHIFT_START_IN_PAST`. `updatePlannedShift` et `cancelPlannedShift` : seul un créneau `PLANNED` dont le début n'est pas atteint se modifie ou s'annule ; créneau commencé, passé (`MISSED`), rattaché à un service (`STARTED`) ou annulé : `409 PLANNED_SHIFT_NOT_EDITABLE` ; nouveau début qui n'est pas dans le futur : `422 PLANNED_SHIFT_START_IN_PAST`. Deuxième annulation d'un créneau annulé écrite explicitement : `409 PLANNED_SHIFT_NOT_EDITABLE` (ADR 0038, point 2). Journal des créneaux (« Action journalisée » de ces trois opérations) : qui, quand, avant, après ; jamais le texte de la note, seulement l'indicateur « note modifiée » ; chaque ligne conservée 12 mois ; aucune route nouvelle. Signification de `PLANNED_SHIFT_NOT_EDITABLE` élargie dans la table des codes ; réponse `422` déclarée sur `createPlannedShift` et `updatePlannedShift`. Version mineure proposée : la 3.0.0 s'écartait du backlog (L1-DRV-04 : « modifier ou supprimer un créneau à venir »), source de rang supérieur au contrat selon `CLAUDE.md`, et l'ADR 0038 confirme ce sens ; la 3.1.0 corrige un écart du contrat sans changer le sens voulu de l'API, et aucun client n'appelle encore ces opérations (aucun écran du back-office, aucune app). Écart reconnu avec le critère des versions 2.1.0 (« aucune requête valide jusque-là n'est refusée ») et 3.0.0 (règles d'entrée durcies comptées comme rupture) : des requêtes acceptées en 3.0.0 sont désormais refusées (création dans le passé, modification d'un créneau en cours, annulation d'un créneau `MISSED`). Le classement, 3.1.0 sous `/api/v1` ou 4.0.0 qui demanderait une nouvelle décision sur le préfixe (ADR 0037), est soumis au product owner dans la pull request |

## Questions ouvertes du contrat

Valeurs et règles absentes des documents de référence. Le contrat les rend configurables ou les laisse ouvertes ; aucune valeur par défaut n'y est fixée.

**Questions tranchées**

| Question | Décision |
| --- | --- |
| Règle de tarif (L0-H1) | ADR 0007 : tarif unique de 500 FCFA par course, paramètre d'administration (`updateFare`, historique par `listFareHistory`) |
| Moment du paiement mobile (L1-PAY-02) | ADR 0009 : paiement après la course, seulement sur une course `TERMINEE` ; repli en espèces après échec ou délai ; liste des courses non payées |
| Connexion du chauffeur sur la tablette | ADR 0010 : identifiant (matricule) et mot de passe dans Keycloak, pas de code SMS ; déconnexion en fin de service, expiration de session |
| Circulation hors service | ADR 0011 : position espacée hors service pendant les heures d'ouverture, rien en dehors ; alerte `OFF_DUTY_MOVEMENT` détectée sur seuil de déplacement |
| Création de la remise de caisse | ADR 0012 : créée par le système à la fermeture du service ; validation par le gestionnaire |
| Fonctions du dossier (section 3) sans story au lot 1 | ADR 0013 : codes promotionnels, remboursement, reçu, dossier chauffeur, planning, entretien ajoutés en P1 ; traitement des signalements par le support au lot 2 |
| Note du chauffeur montrée au passager | ADR 0033 (remplace l'ADR 0018 pour la note) : moyenne sur 12 mois glissants, à partir de 5 notes, une décimale, sur les écrans de suivi ; « Nouveau chauffeur » en dessous (`DriverSummary.averageRating`). Arbitrages du 31 octobre (#58) : note vue au back-office par `FLEET_MANAGER` et `ADMIN` seulement (`Driver.averageRating`), sans usage pour l'attribution ; chauffeur qui voit sa note recalculée une fois par nuit (`UserProfile.averageRating`) ; signalements conservés 12 mois après leur dépôt |
| Préfixe du contrat 3.0.0 | ADR 0037 : la version 3.0.0 reste sous `/api/v1`, par exception propre à cette version ; la règle 2 s'applique aux ruptures suivantes |
| Créneaux planifiés passés ou commencés, journal des créneaux (L1-DRV-04) | ADR 0038, points 1 à 3 : création dans le futur seulement (`422 PLANNED_SHIFT_START_IN_PAST`) ; modification et annulation d'un créneau à venir seulement (`409 PLANNED_SHIFT_NOT_EDITABLE`, y compris pour une deuxième annulation) ; journal conservé 12 mois, avec l'indicateur « note modifiée » sans le texte de la note |

**Arbitrages produit**

1. **Statuts de véhicule** : `ACTIVE`, `MAINTENANCE`, `RETIRED` sont retenus de fait par L1-FLT-02 (ADR 0013), sauf avis contraire du product owner.
2. **Notation par le chauffeur** : le dossier prévoit une notation mutuelle, la story L1-SAF-02 parle d'un signalement du passager par le chauffeur. Le contrat permet les deux (`rateRide` et `reportRideIssue` pour le chauffeur).
3. **Langues** au-delà du français et du wolof (diola, mandinka) : l'énumération `Language` s'étendra par version mineure.
4. **Réduction promotionnelle** : une réduction égale au prix annoncé rend la course gratuite (le contrat la fait passer directement à `PAYEE`, sans paiement) ; une réduction en pourcentage est arrondie au franc inférieur. Les deux règles sont à confirmer.
5. **Suivi des courses non payées** : relance du passager, paiement Wave encore accepté après le délai d'attente (le contrat l'accepte tant que la course est `TERMINEE`), encaissement en espèces rejoué après la validation de la remise de caisse (le contrat le refuse et la course reste non payée).
6. **Paiement Wave d'une course commandée par l'opérateur** : un client sans app ne peut pas valider de paiement Wave au lot 1 ; il paie en espèces après le délai d'attente. Un lien de paiement envoyé par SMS serait une nouvelle story.
7. **Permis expiré** : le contrat crée une alerte mais ne bloque pas la prise de service. Bloquer l'ouverture d'un service avec un permis expiré reste à décider.
8. **Service resté ouvert** après une session expirée ou une déconnexion oubliée : aucune route ne permet au gestionnaire de fermer le service d'un chauffeur au lot 1.
9. **Chauffeur également passager** : le numéro d'un compte chauffeur ne peut pas servir à la connexion passager par code SMS ; un chauffeur qui veut utiliser l'app passager doit employer un autre numéro.

**Paramètres à fixer (configuration ou administration)**

10. **Code SMS** (L1-ACC-01) : paramètres de configuration serveur, sans valeur dans le contrat. Le blocage et le compteur d'essais erronés sont rattachés au numéro de téléphone, pas à la demande (description du tag `account`).
    - longueur du code ;
    - durée de validité du code ;
    - délai avant renvoi d'un nouveau code au même numéro (`OTP_RESEND_TOO_SOON`) ;
    - nombre d'essais erronés avant blocage du numéro ;
    - durée du blocage du numéro (`OTP_LOCKED`), fixe et non progressive, et remise à zéro ou non du compteur d'essais à la fin du blocage ;
    - limite de demandes et de vérifications par numéro (`RATE_LIMITED`) ;
    - limite de demandes et de vérifications par adresse IP (`RATE_LIMITED`) ;
    - limite globale de SMS de code envoyés par la plateforme, sur une période à fixer (`RATE_LIMITED`).

    Recommandation de départ de la conformité (`docs/conformite/revue-contrat-api-v1.md`, question 3), **à arbitrer par le product owner, non décidée** : code de 6 chiffres, validité de 5 minutes, 5 essais, blocage du numéro pendant 15 minutes, 3 demandes par numéro et par heure, plafonds par adresse IP et global (valeurs non proposées). Le délai avant renvoi, le sort du compteur à la fin du blocage et les valeurs des plafonds par adresse IP et global restent sans recommandation.
11. **Attribution** (L1-DSP-01) : valeurs de départ du rayon, du délai de réponse et du nombre de tentatives (`DispatchSettings`), calibrées pendant le pilote.
12. **Suivi** (L1-TRK-01 à L1-TRK-03, ADR 0011) : cadences d'envoi au repos, en course et hors service, heures d'ouverture de FIDJU, seuil de déplacement de l'alerte de circulation hors service, délai de la tablette silencieuse, taille maximale d'un lot (`TrackingSettings`).
13. **Alerte de sécurité** (L1-SAF-01) : délai sans accusé de réception avant le SMS d'escalade et numéros destinataires (`SafetySettings`).
14. **Paiement** (ADR 0009) : délai d'attente du paiement mobile après la fin de la course (`PaymentSettings.mobilePaymentTimeoutSeconds`).
15. **Chauffeurs** (L1-DRV-03, L1-DRV-04) : préavis de l'alerte d'expiration du permis et tolérance de prise de service par rapport au planning (`DriverSettings`) ; taille maximale des pièces du dossier (configuration serveur).
16. **Session de la tablette** (ADR 0010) : durée maximale et durée d'inactivité de la session Keycloak des chauffeurs.
17. **Durées de validité** : estimation de prix, lien de partage du trajet (et son expiration à la fin de la course), conservation des clés d'idempotence (fixée à 72 heures, ADR 0014), session de paiement Wave.
18. **Durées de conservation** : positions en service, positions hors service (qui peut être plus courte, ADR 0011), pièces du dossier chauffeur. À fixer avec la conformité et à reporter dans la déclaration CDP.
19. **WebSocket** : battements de cœur STOMP, délais de reconnexion des applications.

**Écarts et contradictions à trancher**

20. **Zones interdites** : le type de zone `FORBIDDEN` existe dans le modèle de données (section 5) mais aucune story n'en définit le traitement.

**Choix techniques à acter**

21. **Émission des jetons après le code SMS** : mécanisme Keycloak (échange de jeton ou authentificateur dédié), à fixer par ADR. Le cœur ne signe jamais de jeton.
22. **Identité de la tablette** (rôle `TABLET`, ADR 0011) : compte de service Keycloak propre à chaque tablette, provisionné par la gestion des tablettes (MDM). Mode d'authentification (secret ou clé signée), rotation et révocation en cas de vol, à fixer par ADR. **Proposition : ADR 0040 (`docs/decisions/0040-identite-de-la-tablette.md`, statut proposée)**, qui répond aux sous-points ci-dessous et pose les questions au product owner titulaire ; le contrat ne change qu'après son acceptation.
    Depuis 3.0.0 (C2, issue #123), le contrat exige aussi que le jeton `DRIVER` utilisé pour `openShift` et `submitPositions` identifie la tablette sur laquelle le chauffeur est connecté (règle « Tablette appelante »). Restent à fixer par ADR, avant la partie 2 de L1-TRK-01 :
    - **mécanisme** : comment le jeton identifie la tablette, pour le rôle `TABLET` comme pour le rôle `DRIVER` (par exemple client Keycloak confidentiel propre à chaque tablette, utilisé aussi pour la connexion du chauffeur, le serveur lisant le client émetteur du jeton, comme le propose C11 ; ou un attribut du jeton ajouté par Keycloak ; ou un second jeton de la tablette présenté avec celui du chauffeur), et authentification de l'appareil (secret distinct par tablette ou clé de l'Android Keystore, C11, issue #27) ;
    - **rattachement à la fiche `Tablet`** : lien entre l'identité Keycloak de l'appareil et la tablette enregistrée dans la flotte (champ de la fiche, provisionnement par la gestion des tablettes), et qui le crée ;
    - **portée** : tranchée par l'ADR 0038 (point 4) : la règle est étendue aux autres routes `DRIVER` (`closeShift` avec son kilométrage, courses, encaissements, WebSocket), avant tout usage par de vrais chauffeurs ; le texte du contrat suit l'ADR sur l'identité de la tablette ;
    - **changement de tablette** : en attendant l'ADR, le contrat pose une règle prudente : un point mesuré avant `Tablet.associatedAt` de l'association en cours est rejeté (`BEFORE_TABLET_ASSOCIATION`) et non conservé, jamais rattaché au véhicule actuel. L'ADR peut l'assouplir, par exemple en rattachant ces points au véhicule précédent d'après l'historique des associations ;
    - **préfixe** : tranché par l'ADR 0037, la version 3.0.0 reste sous `/api/v1` (exception propre à cette version).
23. **Remise des identifiants initiaux** : mot de passe initial des chauffeurs (mot de passe temporaire, changement à la première connexion sur la tablette) et des comptes back-office (courriel d'action Keycloak, mot de passe temporaire).
24. **Format des identifiants** : UUID v7 ou équivalent, décidé par l'ADR de la story L0-02 ; le contrat déclare seulement `format: uuid`.
25. **Signatures des fournisseurs de paiement** : format exact de l'en-tête `Wave-Signature` et mécanisme Orange Money (lot 2), à confirmer avec leur documentation marchande (L0-H3).
26. **Remboursement Wave par l'API marchande** (L1-PAY-03) : existence, format et notification du résultat à confirmer avec la documentation Wave (L0-H3). Sans confirmation, seul le remboursement manuel tracé (`mode: MANUAL`) est disponible.
27. **Stockage des pièces du dossier chauffeur** : volume chiffré du serveur ou base de données, et liste des formats acceptés (JPEG, PNG, PDF dans le contrat).
28. **Reçu** : format du numéro de reçu et mentions légales de l'émetteur (raison sociale, NINEA de l'exploitant FIDJU).
29. **Adresses des serveurs** de recette et de production, et adresse de base des liens de partage.

**Arbitrages produit ajoutés à la revue de la PR #22**

30. **Remboursement partiel** (question ouverte de L1-PAY-03) : autorisé ou remboursement total seulement. Le contrat garde le montant dans `RefundCreate.amountXof`, mais en attendant l'arbitrage du product owner `createRefund` n'accepte que le remboursement total du montant payé (`422 REFUND_PARTIAL_NOT_ALLOWED` sinon). Recommandation de la conformité : remboursement total seulement au lot 1.
31. **Destinataires des alertes de contrôle de l'activité** : le contrat suit l'ADR 0011, qui adresse l'alerte de circulation hors service au gestionnaire, et le parcours 4 du dossier, où la prise de service hors planning est signalée au gestionnaire ; `OFF_DUTY_MOVEMENT` et `OFF_SCHEDULE_SHIFT` ne sont donc visibles que de `FLEET_MANAGER`, ni de `ADMIN`, ni de `OPERATOR`, ni de `SUPPORT`. Les ouvrir à l'administrateur, comme le suggère la revue de conformité, demanderait une décision du product owner (nouvelle ADR pour la circulation hors service).
