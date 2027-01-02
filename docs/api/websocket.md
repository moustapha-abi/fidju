# FIDJU — Messages temps réel (WebSocket STOMP) v1

Complément de `docs/api/openapi.yaml`. Le temps réel ne sert qu'à **pousser** des changements d'état : toute action d'un client (accepter une course, encaisser, accuser réception d'une alerte…) passe par l'API REST, qui porte l'idempotence et les contrôles. Les identifiants, schémas et conventions (montants `…Xof` entiers, dates UTC, points `{ lat, lng }` WGS84, statuts de course) sont ceux du contrat OpenAPI.

## 1. Connexion

| Élément | Valeur |
| --- | --- |
| Point de connexion | `/ws` (WebSocket natif, sans repli SockJS au lot 1) |
| Protocole | STOMP 1.2 |
| Adresse | `wss://<hôte>/ws` en recette et production (TLS obligatoire), `ws://localhost:8080/ws` en développement |
| Courtier | Courtier simple en mémoire de Spring (pas de courtier externe au pilote, ADR 0006) |
| Corps des messages | JSON UTF-8, en-tête `content-type:application/json` |

### Authentification par jeton

Les navigateurs ne permettent pas d'ajouter un en-tête `Authorization` à la poignée de main WebSocket : le jeton est donc présenté dans la trame STOMP `CONNECT`.

```
CONNECT
accept-version:1.2
host:fidju
Authorization:Bearer eyJhbGciOiJSUzI1NiIs...
heart-beat:<cx>,<cy>

^@
```

- Le jeton est le jeton d'accès OIDC émis par Keycloak, le même que pour l'API REST. Il est vérifié (signature, émetteur, audience, expiration) à la réception de `CONNECT`.
- Jeton absent ou invalide, ou compte désactivé : le serveur répond par une trame `ERROR` (en-tête `message:UNAUTHENTICATED` ou `message:ACCOUNT_DISABLED`) et ferme la connexion.
- **Expiration en cours de session** : le serveur ferme la session à l'expiration du jeton, par une trame `ERROR` avec `message:TOKEN_EXPIRED`. Le client renouvelle son jeton auprès de Keycloak puis se reconnecte (section 5). Aucun renouvellement de jeton n'a lieu sur une session ouverte.
- Les battements de cœur STOMP (`heart-beat`) sont activés dans les deux sens ; leurs valeurs sont des paramètres de configuration (voir les questions ouvertes de `docs/api/README.md`).
- **Tablette sans chauffeur connecté** : l'identité propre de la tablette (rôle `TABLET`, ADR 0011) ne sert qu'à envoyer les positions hors service par REST. Elle n'ouvre pas de session WebSocket : `CONNECT` avec un jeton `TABLET` reçoit `ERROR` (`message:FORBIDDEN`), comme tout jeton refusé selon le flux (jeton portant à la fois `DRIVER` et `TABLET`, `DRIVER` d'un compte de service).
- **Chauffeur : tablette appelante** (ADR 0038 point 4, ADR 0040 point 5) : `CONNECT` avec un jeton `DRIVER` applique les contrôles de la section « Sécurité et rôles » du contrat OpenAPI. Le jeton doit être un jeton d'utilisateur émis par le client d'une tablette de la flotte (`fidju-tablette-<tabletId>`, lu dans `azp`), et cette tablette ne doit pas être révoquée. Sinon : `ERROR` avec `message:TABLET_IDENTITY_REQUIRED` (autre client, ou tablette sans fiche) ou `message:TABLET_REVOKED`, puis fermeture de la connexion. La tablette résolue reste attachée à la session ; les abonnements du chauffeur (section 4) sont contrôlés pour ce chauffeur et cette tablette.
- **Tablette révoquée en cours de session** (ADR 0040, point 9) : à la révocation d'une tablette (`revokeTablet`), le serveur ferme aussitôt toute session ouverte avec un jeton de son client, par une trame `ERROR` avec `message:TABLET_REVOKED`, sans attendre l'expiration du jeton. La fermeture a lieu après la validation (commit) de la transaction qui enregistre la révocation ; aucune session n'est fermée si la révocation est refusée ou annulée, ni pour une tablette déjà révoquée, dont les sessions ont été fermées à la première révocation. Une nouvelle trame `CONNECT` reçoit le même refus. L'app affiche le refus et ne tente pas de reconnexion en boucle (section 5).
- **Compte désactivé en cours de session** (`deactivateUser`) : à la désactivation d'un compte chauffeur ou back-office, le serveur ferme aussitôt toute session ouverte avec un jeton de ce compte, par une trame `ERROR` avec `message:ACCOUNT_DISABLED`, sans attendre l'expiration du jeton. La fermeture a lieu après la validation (commit) de la transaction locale qui enregistre le compte inactif, y compris quand la désactivation reste inachevée dans Keycloak : c'est cet enregistrement qui fait refuser les jetons du compte par l'API REST (`403 ACCOUNT_DISABLED`). Aucune session n'est fermée si la désactivation est refusée (`404 RESOURCE_NOT_FOUND`, `409 RIDE_IN_PROGRESS`). Une nouvelle trame `CONNECT` reçoit le même refus, et une trame `SUBSCRIBE` d'une session encore ouverte avec un jeton de ce compte aussi. L'app affiche le refus et ne tente pas de reconnexion en boucle (section 5). Seule la réactivation (`activateUser`) lève le refus ; elle ne rouvre aucune session.
- **Suppression du compte passager** (L1-ACC-03, contrat 3.33.0 : `requestMyAccountDeletion`, `createAccountDeletionRequest`) : même règle que la désactivation ci-dessus. Le serveur ferme aussitôt toute session ouverte avec un jeton de ce compte, par une trame `ERROR` avec `message:ACCOUNT_DISABLED`, après la validation de la transaction qui enregistre la demande, que la désactivation dans Keycloak soit déjà confirmée ou non. Aucune session n'est fermée si la demande est refusée (`409`). Une nouvelle trame `CONNECT` et une trame `SUBSCRIBE` d'une session encore ouverte reçoivent le même refus jusqu'à l'effacement, puis `message:UNAUTHENTICATED`. L'app passager efface les données locales du compte et revient à l'écran du numéro. Aucune route ne lève ce refus en 3.33.0 (question 113 de `docs/api/README.md`).
- **Rôles modifiés en cours de session** (`updateUser` qui ajoute ou retire un rôle) : les rôles d'une session sont ceux de son jeton et ne changent jamais en cours de session. À toute modification des rôles d'un compte, le serveur ferme aussitôt toute session ouverte avec un jeton de ce compte, par une trame `ERROR` avec `message:TOKEN_EXPIRED`, sans attendre l'expiration du jeton. Quand la modification aboutit, la fermeture a lieu après la validation (commit) de la transaction locale, donc après la révocation des sessions Keycloak du compte. Elle a lieu dès qu'une modification des rôles a été tentée dans Keycloak (retrait, ajout ou révocation des sessions), que cette modification aboutisse ou non : un échec en cours de route peut laisser dans Keycloak des rôles déjà changés. Rien n'est fermé si aucun rôle ne change, ni si la modification est refusée avant tout appel de modification des rôles à Keycloak (`400`, `404`, `409`, `422`, ou échec de la mise à jour de l'identité, qui précède les rôles). Le client suit la règle de `TOKEN_EXPIRED` (section 5, étape 3) : il demande un nouveau jeton à Keycloak, même si celui de la session fermée n'a pas encore expiré, et ne réutilise jamais ce dernier. `updateUser` ayant révoqué les sessions Keycloak du compte, le renouvellement échoue : l'app revient à l'écran de connexion, et la nouvelle connexion porte les nouveaux rôles (double facteur compris pour un rôle du back-office, ADR 0020). Ces deux fermetures, comme celle d'une tablette révoquée, sont journalisées comme les refus de `CONNECT` : code, motif fixe propre à chacune (« compte désactivé », « rôles modifiés », « tablette révoquée »), session et compte, ou session et tablette pour la tablette révoquée, jamais le jeton. La fermeture d'une tablette révoquée n'a lieu qu'après la validation de la révocation.
- **Fin de session du chauffeur** (ADR 0010) : après la fermeture du service, l'app chauffeur se déconnecte du WebSocket puis de Keycloak. Une fermeture par le gestionnaire (`closeShiftByManager`, contrat 3.27.0) n'émet aucun message et ne ferme aucune session : l'app l'apprend par REST (« Sur le téléphone », description de cette opération), puis se déconnecte de même. Quand la session Keycloak expire, le renouvellement du jeton échoue ; l'app ferme le WebSocket et revient à l'écran de connexion.

### Envois des clients

Les clients ne font que des `SUBSCRIBE` et `UNSUBSCRIBE`. Toute trame `SEND` est refusée par une trame `ERROR` (`message:FORBIDDEN`). Les positions de la tablette passent par `POST /api/v1/tracking/positions`, pas par le WebSocket.

## 2. Enveloppe commune

Chaque message a la même enveloppe :

```json
{
  "type": "RIDE_STATUS_CHANGED",
  "messageId": "0192b6f4-7a1e-7c3d-9a51-3f0f2a8e4c11",
  "sentAt": "2026-10-21T09:14:03Z",
  "data": { }
}
```

| Champ | Type | Description |
| --- | --- | --- |
| `type` | chaîne | Type de message, liste fermée par destination (section 3). Un client ignore un type inconnu. |
| `messageId` | UUID | Identifiant unique du message, pour écarter un doublon. |
| `sentAt` | date-time UTC | Heure d'émission par le serveur. |
| `data` | objet | Contenu propre au type. |

### Ordre des messages et règle de fusion

Le serveur ne garantit pas l'ordre entre deux destinations différentes, ni entre un message WebSocket et une réponse REST. L'ordre se reconstruit ainsi :

- **Courses : `revision`.** Chaque message qui porte l'état d'une course (`RIDE_STATUS_CHANGED`, `RIDE_UPDATED`, `PAYMENT_AWAITED`, `PAYMENT_STATUS_CHANGED`, `PAYMENT_TIMEOUT`, `PAYMENT_RECEIVED`, `RIDE_ASSIGNED`) contient `data.revision` et l'objet `data.ride` complet, dont `ride.revision` a la même valeur. `revision` est le champ `Ride.revision` du contrat OpenAPI : il augmente strictement à chaque modification enregistrée de la course, transition de statut ou non, et il est identique dans les réponses REST et dans les messages. La valeur peut sauter des nombres (un abonné ne reçoit pas forcément chaque révision) ; le client ne compare que l'ordre.
- **`version` n'ordonne pas.** `version` (identique à `Ride.version` et à `RideEvent.sequence`) est le numéro du dernier événement de course : il n'augmente qu'aux transitions de statut et sert à relier un message au journal des événements (`GET /api/v1/rides/{rideId}/events`), pas à décider si un état est plus récent.
- **Paiements : `payment.revision`.** Chaque objet `Payment` (champ `data.payment` de `PAYMENT_STATUS_CHANGED` et de `PAYMENT_RECEIVED`, ou réponse REST) porte `revision`, le champ `Payment.revision` du contrat OpenAPI : un compteur propre à chaque paiement, qui part de 1 à sa création et augmente strictement à chaque modification enregistrée du paiement (changement de statut, confirmation tardive d'un paiement `CANCELLED` ou `EXPIRED`, remboursement réussi). Il est indépendant de la `revision` de la course et identique dans les réponses REST et dans les messages. Comme pour les courses, le client ne compare que l'ordre.
- **Positions : `recordedAt`.** Les messages `VEHICLE_POSITION` et `DRIVER_POSITION` sont ordonnés par l'heure d'enregistrement du point.

**Règle de fusion, unique pour toutes les destinations et pour la resynchronisation (section 5)** : pour chaque course, le client conserve le dernier objet `Ride` appliqué et sa `revision`, notée R, quelle que soit sa provenance (réponse REST ou message).

1. Un message dont `messageId` a déjà été traité est écarté.
2. Un état de course reçu (message ci-dessus, ou `Ride` d'une réponse REST) dont `revision` est strictement supérieure à R remplace l'objet conservé, et R prend cette valeur.
3. Un état dont `revision` est inférieure ou égale à R est ignoré : il est plus ancien, ou identique à l'état déjà appliqué.
4. **Paiements : fusion par `payment.revision`.** Pour chaque paiement (`payment.id`), le client conserve le dernier objet `Payment` appliqué et sa `revision`, notée P, quelle que soit sa provenance : `data.payment` d'un `PAYMENT_STATUS_CHANGED` ou d'un `PAYMENT_RECEIVED`, ou réponse REST (`getPayment`, `listRidePayments`, `initiateMobileMoneyPayment`, `recordCashPayment`, `lastPayment` de `listUnpaidRides`). Un état de paiement reçu remplace l'état connu si le client ne connaît pas encore ce paiement, ou si sa `revision` est strictement supérieure à P, et P prend cette valeur ; sinon il est ignoré. Le statut du paiement n'intervient pas : un paiement `SUCCEEDED` change encore quand il est remboursé (`refundedAmountXof`), et un paiement `CANCELLED` ou `EXPIRED` passe à `SUCCEEDED` sur une confirmation tardive du fournisseur (mise en rapprochement). Cette fusion est indépendante de la `revision` de la course : un message écarté par la règle 3 pour sa course met quand même à jour son paiement. Une nouvelle tentative crée un nouveau paiement, dont la `revision` repart de 1. Seules exceptions au remplacement entier : le motif d'écart (`discrepancyReason`) et, depuis le contrat 3.44.0, l'heure de mise en rapprochement (`reconciliationRequiredAt`), absents de tout message (section 3.4), ne sont pas effacés par un message ; le client qui les a reçus par REST pour ce paiement les conserve, et une réponse REST de même `revision` qui les porte les complète.
5. Une position est appliquée si son `recordedAt` est plus récent que celui de la dernière position appliquée pour le même véhicule ou la même course.

Comme chaque message de course porte l'objet `Ride` complet, et chaque message de paiement l'objet `Payment` complet hors motif d'écart (exception de la règle 4), une révision manquée (message perdu, vue filtrée) n'empêche pas de converger : l'état suivant reçu la remplace entièrement.

**Course anonymisée** (contrat 3.12.0, ADR 0063) : l'anonymisation d'une course, 12 mois après sa création, fait avancer sa `revision` sans publier de message ; une relecture REST rend la course anonymisée avec sa nouvelle révision. Si un message porte ensuite cette course (par exemple `RIDE_STATUS_CHANGED` vers `PAYEE` après une confirmation tardive d'un paiement), son objet `Ride` a la forme décrite dans le schéma `Ride` du contrat (« Course anonymisée ») : `anonymizedAt` renseigné, `pickup` absent, `dropoff` à `null`, motif d'annulation absent, nom, numéro et langue du client à `null`. La règle de fusion ne change pas : l'objet reçu remplace entièrement l'objet conservé, lieux compris.

**Remboursement réussi** (contrat 3.39.0, L1-PAY-04) : le passage d'un remboursement à `SUCCEEDED` met à jour le total remboursé de la course (`Ride.refundedAmountXof`, vue du passager seulement) et fait avancer sa `revision` sans publier de message, comme l'anonymisation ; une relecture REST (`getRide`, `listRides`) rend la nouvelle valeur. Un message qui porte ensuite cette course rend, dans la vue du passager, le même total. La règle de fusion ne change pas.

## 3. Destinations

Récapitulatif :

| Destination | Pour qui | Types de messages |
| --- | --- | --- |
| `/topic/fleet/positions` | Back-office | `VEHICLE_POSITION` |
| `/topic/fleet/rides` | Back-office, sauf l'administrateur | `RIDE_STATUS_CHANGED`, `RIDE_UPDATED`, `PAYMENT_TIMEOUT` |
| `/topic/alerts` | Back-office | `ALERT_RAISED`, `ALERT_UPDATED` |
| `/topic/rides/{rideId}/status` | Passager de la course, chauffeur attribué, back-office | `RIDE_STATUS_CHANGED`, `RIDE_UPDATED`, `PAYMENT_AWAITED`, `PAYMENT_STATUS_CHANGED`, `PAYMENT_TIMEOUT`, `PAYMENT_RECEIVED` |
| `/topic/rides/{rideId}/driver-position` | Passager de la course, back-office | `DRIVER_POSITION` |
| `/user/queue/dispatch/offers` | Chauffeur destinataire | `DISPATCH_OFFER`, `DISPATCH_OFFER_CLOSED`, `RIDE_ASSIGNED` |
| `/topic/alerts/driver-records` | Gestionnaire de flotte, administrateur | `ALERT_RAISED`, `ALERT_UPDATED` (alertes `DRIVER_LICENSE_EXPIRING`) |
| `/topic/alerts/driver-activity` | Gestionnaire de flotte seulement | `ALERT_RAISED`, `ALERT_UPDATED` (alertes `OFF_DUTY_MOVEMENT`, `OFF_SCHEDULE_SHIFT` et `HELD_DRIVER_ACTIONS`) |
| `/topic/alerts/refunds` | Support seulement (contrat 3.38.0) | `ALERT_RAISED`, `ALERT_UPDATED` (alertes `REFUND_UNCONFIRMED` et, depuis le contrat 3.44.0, `PAYMENT_RECONCILIATION_REQUIRED`) |

Rôles du back-office : `OPERATOR`, `FLEET_MANAGER`, `SUPPORT`, `ADMIN`.

### 3.1 `/topic/fleet/positions` — positions de la flotte

- **Abonnés autorisés** : `OPERATOR`, `FLEET_MANAGER`, `SUPPORT`, `ADMIN`.
- **Émission** : à chaque lot de positions reçu d'une tablette, un message par véhicule avec le point en service le plus récent du lot, seulement s'il est plus récent que la dernière position connue. Les points anciens renvoyés après une coupure réseau sont stockés mais pas diffusés comme position en direct.
- **Positions hors service** (ADR 0011) : jamais publiées sur cette destination. Elles servent uniquement à détecter la circulation hors service et n'apparaissent au back-office qu'à travers l'alerte `OFF_DUTY_MOVEMENT`, réservée au gestionnaire de flotte (section 3.8).
- **Usage** : carte « Flotte en direct ». L'état initial se charge par `GET /api/v1/tracking/vehicles/positions/latest`.

Type `VEHICLE_POSITION` :

```json
{
  "type": "VEHICLE_POSITION",
  "messageId": "0192b6f4-8c20-7a44-b1de-5c2e9f0a7d32",
  "sentAt": "2026-10-21T09:14:05Z",
  "data": {
    "vehicleId": "0192b5a0-1111-7000-8000-000000000001",
    "fleetNumber": "2",
    "driverId": "0192b5a0-2222-7000-8000-000000000002",
    "shiftId": "0192b6e0-3333-7000-8000-000000000003",
    "availability": "ON_RIDE",
    "currentRideId": "0192b6f0-4444-7000-8000-000000000004",
    "position": {
      "recordedAt": "2026-10-21T09:14:02Z",
      "point": { "lat": 12.5681, "lng": -16.2733 },
      "source": "TABLET",
      "speedMetersPerSecond": 6.4,
      "headingDegrees": 182.0,
      "accuracyMeters": 8.0
    },
    "receivedAt": "2026-10-21T09:14:04Z"
  }
}
```

`availability` reprend `DriverAvailability` (`OFF_DUTY`, `AVAILABLE`, `ON_RIDE`) ; `position` reprend `PositionPoint`.

**Champs de `data` et valeurs `null`** (contrat 3.7.1). L'exemple ci-dessus est complet : véhicule en course. Le message reprend la vue de `getLatestVehiclePosition` au même instant, par la même règle (schéma `VehicleLiveStatus`), avec une seule différence : `position` n'y vaut jamais `null`. Le cœur écrit chaque clé du tableau, y compris quand elle vaut `null`. Ces champs ne sont pas tous dans `required` du schéma `VehicleLiveStatus`, qui sert l'état initial : un client accepte donc aussi une clé absente, et la lit comme `null`.

| Champ | Valeur `null` | Correspondance dans `VehicleLiveStatus` |
| --- | --- | --- |
| `vehicleId` | Jamais | `vehicle.id` |
| `fleetNumber` | Quand le numéro de parc du véhicule n'est pas fixé | `vehicle.fleetNumber` |
| `driverId` | Quand le véhicule n'a pas de service ouvert (`availability` `OFF_DUTY`) ; sinon c'est le chauffeur du service ouvert du véhicule au moment du message, qui n'est pas forcément celui qui conduisait au point mesuré (ADR 0044, point 1) | `driver.id` (voir la remarque sous le tableau) |
| `shiftId` | Quand le véhicule n'a pas de service ouvert (`OFF_DUTY`) ; sinon c'est le service ouvert du véhicule au moment du message, qui n'est pas forcément le service du lot reçu | `shiftId` |
| `availability` | Jamais | `availability` |
| `currentRideId` | Quand le chauffeur n'a pas de course en cours (`AVAILABLE`) ou que le véhicule n'a pas de service ouvert (`OFF_DUTY`). Renseigné seulement avec `ON_RIDE` : course `ACCEPTEE`, `SUR_PLACE` ou `EN_COURSE` du chauffeur du service ouvert | `currentRideId` |
| `position` | Jamais : un message n'est émis que pour une position en service | `lastPosition`, qui vaut `null` dans la vue REST quand le véhicule n'a aucune position en service |
| `position.recordedAt`, `position.point` | Jamais | `lastPosition.recordedAt`, `lastPosition.point` |
| `position.source` | Jamais : toujours `TABLET` au pilote. Dans `PositionPoint`, ce champ est facultatif et déprécié en entrée seulement ; en sortie, il porte la source enregistrée | `lastPosition.source` |
| `position.speedMetersPerSecond`, `position.headingDegrees`, `position.accuracyMeters` | Quand la tablette n'a pas envoyé la valeur dans le point (champs facultatifs et nullables de `PositionPoint`) | mêmes champs de `lastPosition` |
| `receivedAt` | Jamais : c'est l'heure de réception de `position` par le serveur | `receivedAt`, qui vaut `null` dans la vue REST avec `lastPosition` |

- **`OFF_DUTY` dans un message.** Une position hors service n'est jamais publiée, mais un message peut porter `OFF_DUTY` avec `driverId`, `shiftId` et `currentRideId` à `null`. C'est le cas quand la tablette renvoie, après une coupure, des points mesurés pendant un service fermé depuis, plus récents que la dernière position en service connue : ce sont des positions en service, et la règle d'« Émission » ci-dessus les diffuse, car elle n'écarte que les points plus anciens que cette dernière position. L'état du véhicule est lu au moment du message, pas à celui de la mesure.
- **`driverId` et `driver`.** `driverId` désigne le chauffeur du service ouvert, même quand son compte est introuvable dans l'annuaire des comptes. Dans ce cas, `VehicleLiveStatus.driver` vaut `null` dans la vue REST, alors que le message porte `driverId`.
- **Champs de `VehicleLiveStatus` absents du message** (minimisation) : `vehicle.plateNumber`, le prénom et le nom du chauffeur, `silent`. La tablette silencieuse se suit par `/topic/alerts` (alerte `TABLET_SILENT`, section 3.3) et par l'état initial.

### 3.2 `/topic/fleet/rides` — courses en direct pour le back-office

- **Abonnés autorisés** : `OPERATOR`, `FLEET_MANAGER`, `SUPPORT`. `ADMIN` est refusé (contrat 3.7.0) : les messages `RIDE_STATUS_CHANGED` et `RIDE_UPDATED` portent l'objet `Ride` complet, celui que rend `getRide`, motif d'annulation compris, et l'administrateur ne lit pas `getRide` (ADR 0048, point 4 : « l'administrateur ne voit pas le motif d'annulation d'une course »).
- **Émission** : à chaque transition de statut de toute course (y compris création d'une course hélée et bascule en `DISPATCH_OPERATEUR`, qui alimente « Demandes sans chauffeur »), à chaque changement d'information hors statut (`RIDE_UPDATED`) et à l'échéance du délai d'attente d'un paiement mobile (`PAYMENT_TIMEOUT`, même format qu'en section 3.4).
- **Usage** : liste des courses, file des demandes sans chauffeur, apparition en direct des courses hélées, liste « Courses non payées » (ADR 0009). L'état initial se charge par `GET /api/v1/rides`, `GET /api/v1/dispatch/unassigned-rides` et `GET /api/v1/payments/unpaid-rides`. Une course entre dans la liste des courses non payées sur `RIDE_STATUS_CHANGED` vers `TERMINEE`, y est marquée en retard sur `PAYMENT_TIMEOUT` et en sort sur `RIDE_STATUS_CHANGED` vers `PAYEE`.

Type `RIDE_STATUS_CHANGED` (même format que sur `/topic/rides/{rideId}/status`) :

```json
{
  "type": "RIDE_STATUS_CHANGED",
  "messageId": "0192b6f4-9d31-7b55-82ef-6d3fa01b8e43",
  "sentAt": "2026-10-21T09:10:00Z",
  "data": {
    "rideId": "0192b6f0-4444-7000-8000-000000000004",
    "version": 1,
    "revision": 1,
    "origin": "HELEE",
    "fromStatus": null,
    "toStatus": "EN_COURSE",
    "actor": { "userId": "0192b5a0-2222-7000-8000-000000000002", "role": "DRIVER" },
    "occurredAt": "2026-10-21T09:09:58Z",
    "ride": { "...": "objet Ride complet du contrat OpenAPI, vu par le back-office" }
  }
}
```

Type `RIDE_UPDATED` : même enveloppe, `data` contient `rideId`, `version`, `revision`, `changes` (liste des champs modifiés parmi `dropoff`, `paymentMethod`, `pickupEtaSeconds`) et `ride` (objet `Ride` complet). Le prix annoncé (`announcedPriceXof`), la réduction (`discountXof`) et le montant dû (`amountDueXof`) sont fixés à la création de la course et ne changent jamais (ADR 0007, ADR 0013). Exemple : destination d'une course hélée renseignée par le chauffeur.

```json
{
  "type": "RIDE_UPDATED",
  "messageId": "0192b6f5-0a42-7c66-93f0-7e4fb12c9f54",
  "sentAt": "2026-10-21T09:16:20Z",
  "data": {
    "rideId": "0192b6f0-4444-7000-8000-000000000004",
    "version": 1,
    "revision": 2,
    "changes": ["dropoff"],
    "ride": { "...": "objet Ride complet" }
  }
}
```

Un `RIDE_UPDATED` ne change pas `version` (aucune transition de statut) mais fait toujours avancer `revision`. Il est appliqué ou écarté selon la règle de fusion de la section 2, sur `revision` uniquement, comme `RIDE_STATUS_CHANGED`.

### 3.3 `/topic/alerts` — alertes pour le back-office

- **Abonnés autorisés** : `OPERATOR`, `FLEET_MANAGER`, `SUPPORT`, `ADMIN`.
- **Émission** : création d'une alerte (`ALERT_RAISED`) et tout changement de statut, de position ou d'escalade (`ALERT_UPDATED` : accusé de réception, fermeture automatique, SMS d'escalade envoyé).
- **Types publiés** : `TABLET_SILENT`, `OUT_OF_ZONE`, `SAFETY`, `MAINTENANCE_DUE` et, depuis le contrat 3.29.0, `HELD_SAFETY_ALERT` (alerte de sécurité gardée sur le téléphone, ADR 0093 acceptée). Les alertes réservées à certains rôles ne passent jamais par cette destination : `DRIVER_LICENSE_EXPIRING`, qui touche au dossier chauffeur, passe uniquement par `/topic/alerts/driver-records` (section 3.7) ; `OFF_DUTY_MOVEMENT`, `OFF_SCHEDULE_SHIFT` et `HELD_DRIVER_ACTIONS` (contrat 3.28.0), qui touchent au contrôle de l'activité des chauffeurs salariés, passent uniquement par `/topic/alerts/driver-activity` (section 3.8) ; `REFUND_UNCONFIRMED` (contrat 3.38.0), remboursement Wave à vérifier par le support, et `PAYMENT_RECONCILIATION_REQUIRED` (contrat 3.44.0), paiement Wave mis en rapprochement, passent uniquement par `/topic/alerts/refunds` (section 3.9).
- **Usage** : bandeau d'alertes et signal sonore ou visuel du back-office. L'état initial se charge par `GET /api/v1/alerts?status=OPEN&status=ACKNOWLEDGED`, qui ne renvoie à chaque rôle que les alertes qu'il peut voir.
- Une alerte de sécurité (`SAFETY`) doit être accusée par `POST /api/v1/alerts/{alertId}/acknowledge` ; la réception du message WebSocket ne vaut pas accusé de réception. Il en va de même d'une alerte de sécurité gardée perdue (`HELD_SAFETY_ALERT` en attente d'accusé, ci-dessous).

Type `ALERT_RAISED` (le même format sert à `ALERT_UPDATED`) :

```json
{
  "type": "ALERT_RAISED",
  "messageId": "0192b6f5-1b53-7d77-a401-8f50c23da065",
  "sentAt": "2026-10-21T09:20:11Z",
  "data": {
    "alert": {
      "id": "0192b6f5-5555-7000-8000-000000000005",
      "type": "SAFETY",
      "status": "OPEN",
      "vehicle": { "id": "0192b5a0-1111-7000-8000-000000000001", "plateNumber": "ZG-0000-A", "fleetNumber": "2" },
      "driver": { "id": "0192b5a0-2222-7000-8000-000000000002", "firstName": "Prénom", "lastName": "Nom" },
      "passenger": { "id": "0192b5a0-6666-7000-8000-000000000006", "displayName": "Prénom", "phoneNumber": "+221770000000" },
      "rideId": "0192b6f0-4444-7000-8000-000000000004",
      "shiftId": "0192b6e0-3333-7000-8000-000000000003",
      "position": { "lat": 12.5650, "lng": -16.2790 },
      "positionRecordedAt": "2026-10-21T09:20:09Z",
      "raisedBy": { "userId": "0192b5a0-6666-7000-8000-000000000006", "role": "PASSENGER" },
      "createdAt": "2026-10-21T09:20:10Z",
      "acknowledgedAt": null,
      "acknowledgedBy": null,
      "resolvedAt": null,
      "escalatedBySmsAt": null
    }
  }
}
```

`data.alert` est l'objet `Alert` du contrat OpenAPI. Pour une alerte `TABLET_SILENT`, `raisedBy` vaut `null` et `position` est la dernière position reçue pendant le service en cours, lue à la création de l'alerte : la position en service rattachée à ce service, la plus récente par heure de mesure, avec son heure de mesure dans `positionRecordedAt` (décision du product owner titulaire du 6 novembre 2026). L'alerte ne reprend jamais la position d'un service précédent, qui peut être celle d'un autre chauffeur : si le service en cours n'a encore reçu aucune position, `position` et `positionRecordedAt` valent `null`. La vue « Flotte en direct » garde sa propre règle (sa dernière position en service peut dater du service précédent, ADR 0044) : pendant un service encore sans position, l'alerte et la carte peuvent donc différer.

**Alerte de sécurité gardée sur le téléphone** (`HELD_SAFETY_ALERT`, contrat 3.29.0 ; ADR 0093, acceptée le 27 décembre 2026 par le product owner titulaire, réponse « 788 A B A » ; issue #783) : une alerte de sécurité déclenchée par un chauffeur dont la session a expiré sans réseau reste sur le téléphone avec ses autres actions (ADR 0014, arbitrage 3). Le téléphone la compte dans son signalement (`reportHeldDriverActions`, type `SAFETY_ALERT`), et le cœur ouvre alors cette alerte, pour que l'opérateur la voie dans le bandeau des alertes de sécurité (« Alerte de sécurité gardée sur le téléphone »). Le reste du signalement reste réservé au gestionnaire de flotte (`HELD_DRIVER_ACTIONS`, section 3.8).

- **Destinataires** (question 107 de `README.md`, tranchée le 27 décembre 2026, option A) : les quatre rôles abonnés à `/topic/alerts` (`OPERATOR`, `FLEET_MANAGER`, `SUPPORT`, `ADMIN`). Sa visibilité est celle de `SAFETY`, par une seule règle (`AlertVisibility`, aussi appliquée par `listAlerts` et `getAlert`). Accusé par `OPERATOR`, `FLEET_MANAGER` ou `ADMIN` ; `SUPPORT` la lit sans l'accuser.
- **Contenu** : `driver`, `vehicle` (ou `null`), `heldActions` réduit à l'entrée `SAFETY_ALERT` (nombre d'alertes de sécurité gardées), `heldSince` (heure, sur le téléphone, de la plus ancienne ; `null` si le téléphone ne l'a pas envoyée) et `heldExpiresAt` (`heldSince` plus 72 heures), puis `heldSafetyOutcome` et `safetyAlertId` dès que l'issue est connue. Ni contenu, ni course, ni position, ni passager : `rideId`, `position`, `positionRecordedAt`, `passenger`, `raisedBy`, `tabletId`, `shiftId`, `expiredActions` et `escalatedBySmsAt` valent `null`. Le back-office n'offre donc ni « Voir sur la carte » ni « Voir la course ».
- **En cours, en attente d'accusé.** Une alerte est en cours tant qu'elle n'est pas résolue et que `heldSafetyOutcome` vaut `null`. Elle est en attente d'accusé quand elle a l'issue `EXPIRED_ON_PHONE` ou `NO_LONGER_HELD` sans être résolue. Au plus une alerte en cours par téléphone et par chauffeur ; les alertes en attente d'accusé n'entrent pas dans cette limite.
- **`ALERT_RAISED`** : premier signalement appliqué qui compte une `SAFETY_ALERT` gardée pour ce chauffeur, quand aucune alerte `HELD_SAFETY_ALERT` n'est en cours pour ce téléphone et ce chauffeur ; nouvelle alerte en attente d'accusé qui remplace une alerte déjà accusée (ci-dessous). **`ALERT_UPDATED`** : signalement qui change le nombre ou `heldSince` d'une alerte en cours, issue connue, accusé de réception, fermeture.
- **Alerte réelle arrivée : fermeture automatique** (`RESOLVED`, accusée ou non, issue `SAFETY_ALERT_RECEIVED`, seule issue qui ferme d'elle-même) : quand l'alerte `SAFETY` réelle de ce chauffeur arrive depuis ce téléphone (`safetyAlertId` la désigne ; son `ALERT_RAISED` est publié avant l'`ALERT_UPDATED` de la fermeture, le bandeau ne se vide donc pas entre les deux), ou quand un renvoi de `triggerSafetyAlert` est rejoué avec une clé déjà servie avec succès (réponse perdue : l'alerte `SAFETY` existe déjà, aucun `ALERT_RAISED` n'est publié, seul l'`ALERT_UPDATED` de la fermeture part, avant la réponse rejouée). Une alerte gardée qui double une alerte déjà reçue (réponse perdue) est donc ouverte, puis fermée en `SAFETY_ALERT_RECEIVED` au rejeu.
- **Alerte perdue : accusé exigé** (question 104 de `README.md`, tranchée le 27 décembre 2026, option B ; même mécanique que l'option B de la question 101 pour `HELD_DRIVER_ACTIONS`, section 3.8). Quand un signalement ne compte plus l'alerte gardée sans qu'une alerte `SAFETY` ait été créée ni rejouée, l'alerte en cours prend l'issue `EXPIRED_ON_PHONE` (supprimée par le téléphone à 72 heures) ou `NO_LONGER_HELD` (renvoi refusé, par exemple après la fin de la course), sans se fermer (`ALERT_UPDATED`) ; `heldActions`, `heldSince` et `heldExpiresAt` gardent leurs dernières valeurs. Elle reste dans le bandeau jusqu'à l'accusé de réception :
  - alerte `OPEN` : elle reste `OPEN`, et l'accusé la passe directement à `RESOLVED` (`ALERT_UPDATED`) ;
  - alerte déjà `ACKNOWLEDGED` (accusée pendant qu'elle était gardée, donc sans que la perte ait été vue) : elle passe à `RESOLVED` avec cette issue, et une nouvelle alerte `OPEN`, en attente d'accusé, reprend le chauffeur, le véhicule, `heldActions`, `heldSince`, `heldExpiresAt` et l'issue. L'`ALERT_RAISED` de la nouvelle part avant l'`ALERT_UPDATED` de l'ancienne ; l'accusé de la nouvelle la passe directement à `RESOLVED`.
- **Alerte en attente d'accusé** : son issue est acquise, seul l'accusé la change. L'alerte `SAFETY` réelle qui arrive ensuite (création ou rejeu réussi) ne la ferme pas et ne change pas son issue : rien ne la relie à l'alerte perdue, qui peut en être une autre ; elle ne ferme que l'alerte en cours du couple, s'il y en a une. Un signalement qui compte de nouveau une `SAFETY_ALERT` gardée ouvre une nouvelle alerte en cours (`ALERT_RAISED`) sans toucher à l'alerte en attente ; plusieurs alertes en attente d'accusé peuvent donc coexister pour un même couple, chacune à accuser.
- **Accusé de réception d'une alerte en cours** : possible (`OPEN` vers `ACKNOWLEDGED`), jamais exigé pour la fermeture par l'alerte réelle. Pas d'escalade par SMS, qui reste propre à l'alerte `SAFETY` réelle. Une alerte `RESOLVED` n'est jamais rouverte.
- Questions encore ouvertes (renvoi refusé après la course, escalade, téléphone révoqué, doublure d'une alerte déjà reçue) : questions 105, 106, 108 et 109 de `README.md`.

```json
{
  "type": "ALERT_RAISED",
  "messageId": "0192b6f7-2d31-7e44-9c55-2e66f77a8b99",
  "sentAt": "2026-10-21T21:05:12Z",
  "data": {
    "alert": {
      "id": "0192b6f7-cccc-7000-8000-00000000000c",
      "type": "HELD_SAFETY_ALERT",
      "status": "OPEN",
      "vehicle": { "id": "0192b5a0-1111-7000-8000-000000000001", "plateNumber": "ZG-0000-A", "fleetNumber": "2" },
      "driver": { "id": "0192b5a0-2222-7000-8000-000000000002", "firstName": "Prénom", "lastName": "Nom" },
      "passenger": null,
      "rideId": null,
      "shiftId": null,
      "tabletId": null,
      "position": null,
      "positionRecordedAt": null,
      "raisedBy": null,
      "heldActions": [ { "type": "SAFETY_ALERT", "count": 1 } ],
      "heldSince": "2026-10-21T20:41:30Z",
      "heldExpiresAt": "2026-10-24T20:41:30Z",
      "expiredActions": null,
      "heldSafetyOutcome": null,
      "safetyAlertId": null,
      "createdAt": "2026-10-21T21:05:11Z",
      "acknowledgedAt": null,
      "acknowledgedBy": null,
      "resolvedAt": null,
      "escalatedBySmsAt": null
    }
  }
}
```

**Entretien dû** (`MAINTENANCE_DUE`, L1-FLT-02) : `vehicle`, `maintenancePlanId`, `maintenancePlanLabel` (nature de l'entretien, libellé actuel du plan au moment du message ; contrat 3.6.0), `dueOdometerKm` et `dueDate` décrivent l'échéance ; `driver`, `position` et `rideId` valent `null`. Un libellé de plan modifié ne déclenche pas de `ALERT_UPDATED` : il apparaît au message suivant de l'alerte ou à la relecture REST. Fermée (`RESOLVED`) à l'enregistrement de l'entretien, à la désactivation du plan, ou quand une correction de kilométrage fait sortir l'échéance du préavis.

Les valeurs des exemples (positions, heures) sont fictives.

### 3.4 `/topic/rides/{rideId}/status` — statut de la course

- **Abonnés autorisés** :
  - `PASSENGER` : uniquement le passager de la course ;
  - `DRIVER` : uniquement le chauffeur attribué à la course (il y apprend par exemple une annulation par le passager ou l'opérateur) ;
  - `OPERATOR`, `FLEET_MANAGER`, `SUPPORT` : toute course.
- **Émission** : chaque transition de statut (`RIDE_STATUS_CHANGED`), chaque changement hors statut (`RIDE_UPDATED`, notamment le temps d'arrivée estimé du chauffeur), et le cycle du paiement après la course (ADR 0009) : paiement attendu (`PAYMENT_AWAITED`), changement de statut d'une tentative de paiement (`PAYMENT_STATUS_CHANGED`), délai d'attente dépassé (`PAYMENT_TIMEOUT`), paiement reçu (`PAYMENT_RECEIVED`).
- **Usage** : écran « Suivi du chauffeur » (étapes Acceptée, Sur place, En course), écran de paiement de l'app passager, écran « Paiement Wave en attente » de la tablette avec le bouton « Encaisser en espèces », écran de course de la tablette. L'état initial se charge par `GET /api/v1/rides/{rideId}`.
- La vue `ride` envoyée respecte la minimisation du contrat : le passager ne reçoit le numéro de contact du chauffeur, et le chauffeur celui du passager, que de `ACCEPTEE` à `TERMINEE`. La note moyenne du chauffeur (`ride.driver.averageRating`, ADR 0033) n'est renseignée que pour le passager, de `ACCEPTEE` à `EN_COURSE`, et vaut `null` sous le seuil de 5 notes. Le serveur publie donc une vue adaptée à chaque catégorie d'abonné.
- **Identifiant du compte passager masqué au chauffeur** (ADR 0069, décision 3 ; contrat 3.15.0, section « Vue du chauffeur : identifiant du compte passager masqué » de `info.description`). Dans tout message reçu par une session `DRIVER` : `data.ride.passenger.id` est absent ; `data.actor.userId` (`RIDE_STATUS_CHANGED`), `data.ride.cancellation.cancelledBy.userId` et `data.payment.recordedBy.userId` sont absents quand l'auteur est le passager (`role` `PASSENGER`, qui reste rendu). Le prénom reste visible. Cette règle ne change ni la vue du passager ni celle du back-office ; la vue du passager a sa propre règle pour `data.actor.userId` (ADR 0076, décision 3, ci-dessous).
- **Motif d'annulation du chauffeur ou de l'opérateur absent pour le passager** (ADR 0084, décision 3 ; contrat 3.25.0, section « Vue du passager : motif d'annulation du chauffeur ou de l'opérateur absent » de `info.description`). Dans tout message reçu par le passager de la course, quel que soit son type, `data.ride.cancellation.reason` est absent (clé non écrite) quand `data.ride.cancellation.cancelledBy.role` n'est pas `PASSENGER`. `data.actor.role` et `data.ride.cancellation.cancelledBy.role` restent rendus : l'app dit qui a annulé. Quand le passager a lui-même annulé, il relit son propre motif : comportement inchangé depuis 3.24.0, hors de la décision 3 de l'ADR 0084 (note 93 de `README.md`). La vue du back-office (ici et sur `/topic/fleet/rides`, ADR 0046) et la vue du chauffeur ne changent pas : le motif y figure quel que soit l'auteur.
- **Total remboursé, vue du passager seulement** (contrat 3.39.0, L1-PAY-04, question 150 de `README.md`). `data.ride.refundedAmountXof` est présent dans tout message reçu par le passager de la course (0 sans remboursement réussi) et absent (clé non écrite) des vues du chauffeur et du back-office. Ni motif, ni mode, ni auteur, ni référence d'un remboursement n'est porté par un message de cette destination. Aucun message n'est publié au passage d'un remboursement à `SUCCEEDED` (section 2, « Remboursement réussi »).
- **Filtrage de la destination partagée.** La destination est commune au passager, au chauffeur et au back-office, mais le filtre est fait par le serveur, jamais par le client :
  1. À l'abonnement (`SUBSCRIBE`), le serveur fixe la catégorie de la session pour cette destination, d'après le jeton et la course en base (section 4) : **chauffeur** pour une session `DRIVER` (chauffeur attribué), **passager** pour le passager de la course, **back-office** pour `OPERATOR`, `FLEET_MANAGER` et `SUPPORT`. Une session `DRIVER` reçoit toujours la vue du chauffeur.
  2. Pour chaque événement, le serveur construit une vue par catégorie (minimisation ci-dessus) et la remet aux seules sessions de cette catégorie. Les vues d'un même événement portent le même `type`, le même `messageId` et la même `revision` : un client n'en reçoit qu'une, et la règle de fusion de la section 2 ne change pas.
  3. Aucune vue complète n'est diffusée à toutes les sessions pour être triée ensuite par l'app. Un message que le serveur ne sait pas rattacher à la catégorie de la session n'est pas remis.

  Mise en œuvre conseillée au cœur (sans effet sur les échanges) : la catégorie est gardée dans les attributs de la session STOMP à l'abonnement ; un intercepteur du canal sortant ne laisse passer, pour chaque session, que la vue de sa catégorie, marquée par un en-tête interne retiré avant l'envoi.

  **État de la mise en œuvre au cœur (L1-RID-04, partie statut de la course).** Les vues du back-office, du passager et du chauffeur sont servies. `OPERATOR`, `FLEET_MANAGER` et `SUPPORT` s'abonnent à toute course existante (vue du back-office). `PASSENGER` s'abonne à sa seule course, à tout statut (annulée ou payée comprises, section 4 : « sa course », sans condition de statut) : le cœur relit la course en base à chaque abonnement ; une course d'un autre passager, une course inconnue, une course sans compte passager (hélée ou saisie par l'opérateur) et un identifiant mal formé donnent le même refus `FORBIDDEN`, et un jeton qui porte aussi le rôle `DRIVER` n'est pas admis comme passager. `DRIVER` s'abonne à la seule course attribuée à son compte sur le véhicule de la tablette de sa session (celle que le `CONNECT` a résolue), à tout statut (même règle que `getRide` pour le chauffeur) : le cœur relit la course en base à chaque abonnement ; une course d'un autre chauffeur, non attribuée, inconnue, d'un autre véhicule, une tablette libre et un identifiant mal formé donnent le même refus `FORBIDDEN`, et le rôle `DRIVER` d'un jeton l'emporte sur ses autres rôles (seule la vue du chauffeur lui est ouverte). La catégorie (back-office, passager ou chauffeur) est fixée à l'abonnement et gardée par session et par identifiant d'abonnement ; le filtrage est fait au canal sortant, qui ne remet à une session que la vue de sa catégorie (en-tête interne de message, jamais écrit dans la trame STOMP) : un message sans catégorie, ou d'une autre catégorie, n'est pas remis. Les messages publiés sur cette destination sont `RIDE_STATUS_CHANGED`, `RIDE_UPDATED` (changements hors statut) et `PAYMENT_TIMEOUT`, publiés aussi sur `/topic/fleet/rides` pour le back-office, `PAYMENT_AWAITED`, publié sur cette seule destination à la fin de course, après le `RIDE_STATUS_CHANGED` vers `TERMINEE` dont il porte la même `revision`, et jamais pour une course à montant dû nul, puis `PAYMENT_RECEIVED`, publié lui aussi sur cette seule destination à l'encaissement qui fait passer la course à `PAYEE`, avant le `RIDE_STATUS_CHANGED` vers `PAYEE` dont il porte la même `revision`, et jamais pour une confirmation tardive sur une course déjà `PAYEE`. Chaque message est construit une fois par catégorie : mêmes `type`, `messageId`, `sentAt` et `revision` pour les vues, `data.ride` propre à la catégorie. La vue du passager est celle que `getRide` lui sert (même construction : ni identifiant de service, ni numéro ou nom d'un client saisi par l'opérateur) ; le cœur sert `driver` (`id`, `firstName`, `averageRating`, jamais `lastName`) dans la vue du passager de `ACCEPTEE`, `SUR_PLACE` et `EN_COURSE` seulement, comme `getRide` (`averageRating` est `null` sous 5 notes) ; `driver` reste `null` dans les autres statuts, et aucun numéro de contact (`contactPhoneNumber`) n'est remis, ni par `getRide` ni par cette destination. Dans la vue du passager, `data.actor.userId` de `RIDE_STATUS_CHANGED`, `data.ride.cancellation.cancelledBy.userId` et `data.payment.recordedBy.userId` de `PAYMENT_RECEIVED` sont écrits à `null` (le rôle de l'auteur reste), comme l'auteur d'un événement du journal et d'une annulation que `getRide` et `listRideEvents` rendent au passager. Pour `data.actor.userId` de `RIDE_STATUS_CHANGED`, la règle est tranchée (ADR 0076, décision 3) : dans la vue du passager, il vaut toujours `null`, quel que soit le rôle de l'auteur (chauffeur, back-office, passager ou système), et `data.actor.role` reste rendu ; l'exemple ci-dessous la suit. Aucune vue n'est construite pour le passager d'une course sans compte passager, ni pour le chauffeur d'une course non attribuée. La vue du chauffeur est celle que `getRide` lui sert, sans les clés qui portent le compte du passager (clés absentes, non écrites à `null`, comme les réponses REST du chauffeur) ; elle part sur cette destination seulement, jamais sur `/topic/fleet/rides`. `ADMIN` est refusé (`FORBIDDEN`). `PAYMENT_STATUS_CHANGED` est publié, dans les trois vues, pour le paiement Wave en ligne encore `PENDING` annulé (`CANCELLED`) par une déclaration « payé par Wave » par le QR fixe du marchand (l'encaissement en espèces ne l'annule pas encore) ; aucun paiement Wave en ligne n'étant encore créé (L1-PAY-02), ce message n'est pas émis en pratique ; le temps d'arrivée estimé (`pickupEtaSeconds`) n'est pas encore publié sur cette destination.

Exemple `RIDE_STATUS_CHANGED` reçu par le passager :

```json
{
  "type": "RIDE_STATUS_CHANGED",
  "messageId": "0192b6f5-2c64-7e88-b512-9061d34eb176",
  "sentAt": "2026-10-21T09:05:31Z",
  "data": {
    "rideId": "0192b6f0-7777-7000-8000-000000000007",
    "version": 3,
    "revision": 4,
    "origin": "APP",
    "fromStatus": "RECHERCHE",
    "toStatus": "ACCEPTEE",
    "actor": { "userId": null, "role": "DRIVER" },
    "occurredAt": "2026-10-21T09:05:30Z",
    "ride": {
      "id": "0192b6f0-7777-7000-8000-000000000007",
      "origin": "APP",
      "status": "ACCEPTEE",
      "version": 3,
      "revision": 4,
      "driver": { "id": "0192b5a0-2222-7000-8000-000000000002", "firstName": "Prénom", "contactPhoneNumber": "+221770000001", "averageRating": 4.8 },
      "vehicle": { "id": "0192b5a0-1111-7000-8000-000000000001", "plateNumber": "ZG-0000-A", "fleetNumber": "2" },
      "pickup": { "point": { "lat": 12.5600, "lng": -16.2700 }, "label": "Marché Saint-Maur", "landmarkId": null },
      "dropoff": { "point": { "lat": 12.5750, "lng": -16.2800 }, "label": "Hôpital régional", "landmarkId": null },
      "announcedPriceXof": 500,
      "promoCode": null,
      "discountXof": 0,
      "amountDueXof": 500,
      "paymentMethod": "WAVE",
      "paymentStatus": null,
      "mobilePaymentDeadlineAt": null,
      "pickupEtaSeconds": 240,
      "createdAt": "2026-10-21T09:05:02Z",
      "acceptedAt": "2026-10-21T09:05:30Z"
    }
  }
}
```

Les valeurs de l'exemple (prix, durées, numéros de version et de révision) sont fictives : ici `revision` dépasse `version` parce qu'une modification hors statut a eu lieu avant l'acceptation. Une annulation porte `toStatus: "ANNULEE"` et `ride.cancellation` (auteur, motif, statut de départ) ; pour le passager, le motif du chauffeur ou de l'opérateur en est absent (ADR 0084, décision 3, ci-dessus).

#### Cycle du paiement après la course (ADR 0009)

Le mode choisi à la commande n'est qu'une intention : aucun message de paiement n'est émis avant `TERMINEE`. L'ordre des messages pour une course payée par Wave est le suivant :

| Étape | Messages | App passager | Tablette |
| --- | --- | --- | --- |
| Fin de course | `RIDE_STATUS_CHANGED` vers `TERMINEE`, puis `PAYMENT_AWAITED` | Écran « Payer » avec le montant dû | « Paiement Wave en attente », bouton « Encaisser en espèces » |
| Paiement initié par le passager | `PAYMENT_STATUS_CHANGED` (`PENDING`) | Ouverture de Wave | Attente |
| Échec ou abandon | `PAYMENT_STATUS_CHANGED` (`FAILED`, `CANCELLED` ou `EXPIRED`) | Réessayer ou payer en espèces | Bouton « Encaisser en espèces » mis en avant |
| Délai dépassé sans succès | `PAYMENT_TIMEOUT` | « Payez en espèces au chauffeur » | Invitation à encaisser en espèces |
| Succès Wave (notification du fournisseur) | `PAYMENT_STATUS_CHANGED` (`SUCCEEDED`), `PAYMENT_RECEIVED`, puis `RIDE_STATUS_CHANGED` vers `PAYEE`, tous trois à la même révision de course | « Paiement reçu », accès au reçu | « Paiement reçu » |
| Encaissement en espèces par le chauffeur | `PAYMENT_STATUS_CHANGED` (`CANCELLED`) du paiement Wave encore `PENDING`, s'il y en a un, puis `PAYMENT_RECEIVED` (paiement en espèces) et `RIDE_STATUS_CHANGED` vers `PAYEE`, tous à la même révision de course | « Paiement reçu », accès au reçu | « Paiement reçu » |
| Déclaration « payé par Wave » par le QR fixe du marchand, toute origine de course (`declareWaveQrPayment`, contrat 3.21.0, ADR 0081 et ADR 0082) | `PAYMENT_STATUS_CHANGED` (`CANCELLED`) du paiement Wave en ligne encore `PENDING`, s'il y en a un, puis `PAYMENT_RECEIVED` (paiement `WAVE`, `channel` à `MERCHANT_QR_DECLARATION`) et `RIDE_STATUS_CHANGED` vers `PAYEE`, tous à la même révision de course | « Paiement reçu », accès au reçu (course de l'app ; sans objet pour une course hélée, sans compte passager) | « Paiement reçu » |

**Déclaration Wave par le QR fixe du marchand** (ADR 0081, décision 1 ; ADR 0082 ; contrat 3.21.0). La déclaration vaut pour toute course, quelle que soit son origine (application, opérateur, hélée). Comme un encaissement en espèces, elle crée un paiement directement `SUCCEEDED`, en révision 1, sans passage par `PENDING` : elle n'émet jamais `PAYMENT_STATUS_CHANGED` pour elle-même, et aucun message ne vient de Wave pour elle (ni notification serveur, ni confirmation). Pour elle-même, seuls `PAYMENT_RECEIVED` et `RIDE_STATUS_CHANGED` vers `PAYEE` sont émis, à la même révision de course (règle « Une écriture, une révision » ci-dessous). Si la course a un paiement Wave en ligne encore `PENDING`, la déclaration l'annule dans la même transaction, exactement comme l'encaissement en espèces (ADR 0082, décision 2 ; cas « Course Wave finalement encaissée en espèces » ci-dessous) : `PAYMENT_STATUS_CHANGED` (`CANCELLED`) pour ce paiement, avant `PAYMENT_RECEIVED`, à la même révision de course. Une confirmation tardive par Wave de ce paiement annulé émet ensuite `PAYMENT_STATUS_CHANGED` seul (`SUCCEEDED`, mis en rapprochement pour le support ; tableau « Paiement modifié après sa sortie de `PENDING` » ci-dessous) : la course reste `PAYEE`. C'est un double paiement présumé, pas établi : la déclaration ne porte aucune référence de transaction (ADR 0082, décision 3, réponse F), si bien qu'une déclaration inexacte suivie de la confirmation du vrai paiement en ligne laisse la même trace qu'un vrai double paiement. Règle de l'ADR 0009 pour un paiement confirmé après son annulation : il est signalé pour rapprochement et remboursé selon L1-PAY-03, hors plateforme (ADR 0082, décision 2), et le remboursement n'intervient qu'après un rapprochement qui montre, dans le relevé Wave du compte marchand, une transaction par le QR fixe distincte du paiement en ligne (reconnu à sa `providerReference`). Le sort d'un double paiement présumé que le relevé ne confirme pas n'est pas fixé (question 80 de `README.md`). Aucun message n'est ajouté sur le sujet de la course pour ce rapprochement ; depuis le contrat 3.44.0, la mise en rapprochement du paiement en ligne confirmé ouvre l'alerte `PAYMENT_RECONCILIATION_REQUIRED` du support (section 3.9). `data.payment` porte `method` à `WAVE`, `channel` à `MERCHANT_QR_DECLARATION`, `recordedBy` (le chauffeur), `vehicle` et `declaredAt` (heure de la déclaration sur la tablette) ; `providerReference` vaut `null`. Sur `/topic/fleet/rides` (section 3.2), le `RIDE_STATUS_CHANGED` vers `PAYEE` fait sortir la course de la liste « Courses non payées », comme pour tout paiement réussi ; aucun type de message n'est ajouté. Une déclaration rejouée depuis la file locale avec sa clé d'origine ne crée pas de second paiement et n'émet aucun nouveau message. Une déclaration refusée parce que le réglage du QR fixe est inactif (`422 PAYMENT_PROVIDER_NOT_AVAILABLE`, ADR 0089, contrat 3.26.0) n'émet aucun message ; un changement du réglage non plus.

**`PAYMENT_STATUS_CHANGED` et espèces** (contrat 3.19.2). `PAYMENT_STATUS_CHANGED` est émis à la création d'une tentative de paiement mobile (`PENDING`) et à chaque changement de statut d'un paiement existant, et seulement dans ces cas. Un encaissement en espèces n'en émet jamais pour lui-même : il crée un paiement directement `SUCCEEDED`, en révision 1, sans changement de statut (`recordCashPayment` ; ADR 0009 ; cœur : `StoredPayment.cash`), et son état n'est publié que par `PAYMENT_RECEIVED`. D'où, selon le cas :

- **Course en espèces** : `PAYMENT_AWAITED` à la fin de course (la tablette affiche le bouton d'encaissement avec le montant dû, `deadlineAt` à `null`), puis, à l'encaissement, `PAYMENT_RECEIVED` et `RIDE_STATUS_CHANGED` vers `PAYEE`. Jamais de `PAYMENT_TIMEOUT` (aucune échéance). `PAYMENT_STATUS_CHANGED` n'est émis que si le passager paie la course par Wave en ligne (contrat 3.34.0, question 123 du README du contrat, option C : `initiateMobileMoneyPayment` accepte une course prévue en espèces) : il suit alors les lignes « Paiement initié par le passager » et suivantes du tableau ci-dessus, sans `PAYMENT_TIMEOUT` ; tant que ce paiement est `PENDING` et sa session non expirée, la fermeture du service est refusée (`409 WAVE_PAYMENT_PENDING`), et un encaissement en espèces l'annule (`PAYMENT_STATUS_CHANGED` `CANCELLED`, puis `PAYMENT_RECEIVED`).
- **Course Wave finalement encaissée en espèces** (bouton « Encaisser en espèces », ADR 0009) : l'encaissement annule, dans la même transaction, le paiement mobile encore `PENDING` de la course (`recordCashPayment` ; `evenements-modules.md`, section 3.8). Ce passage `PENDING` → `CANCELLED` est un changement de statut : il émet `PAYMENT_STATUS_CHANGED` pour le paiement Wave, avant `PAYMENT_RECEIVED` pour le paiement en espèces, puis `RIDE_STATUS_CHANGED` vers `PAYEE`. Si aucun paiement Wave n'est `PENDING` (jamais lancé, ou déjà `FAILED`, `CANCELLED` ou `EXPIRED`), rien n'est annulé et la suite est celle d'une course en espèces. `ride.paymentMethod` garde l'intention de la commande (`WAVE`) : l'encaissement ne la modifie pas et n'émet pas de `RIDE_UPDATED` ; `ride.paymentStatus` vaut `SUCCEEDED`, statut du dernier paiement de la course, l'encaissement en espèces.
- **Montant dû nul** : la course passe directement à `PAYEE` à la fin de course, sans message de paiement. Depuis le contrat 3.35.0, un code promotionnel ne rend jamais le montant dû nul (pas de course gratuite, question 127 de `README.md`).

Une confirmation tardive par Wave d'un paiement annulé par l'encaissement émet ensuite `PAYMENT_STATUS_CHANGED` seul (tableau « Paiement modifié après sa sortie de `PENDING` » ci-dessous).

**Ordre et fusion.** Les messages `PAYMENT_AWAITED`, `PAYMENT_TIMEOUT` et `PAYMENT_RECEIVED` sont des messages de course au sens de la section 2 : ils portent `data.revision` et l'objet `data.ride` complet, dans la vue de l'abonné, et suivent la même règle de fusion que `RIDE_STATUS_CHANGED` ; l'objet `data.payment` de `PAYMENT_RECEIVED` suit la fusion par `payment.revision` (règle 4). Aucun d'eux ne s'ordonne par `version`. L'écran affiché se déduit de l'état de course appliqué (`status`, `amountDueXof`, `mobilePaymentDeadlineAt`, `paymentStatus`) et non du type du dernier message reçu : un message perdu, écarté ou reçu avant le `RIDE_STATUS_CHANGED` qui le précède ne fausse pas l'affichage, et la relecture REST de la section 5 suffit à le reconstituer.

**Une écriture, une révision.** Les messages nés d'une même écriture de la course portent tous la course dans son état validé à la fin de cette écriture, avec la même `data.revision` : `PAYMENT_AWAITED` et le `RIDE_STATUS_CHANGED` vers `TERMINEE` ; `PAYMENT_STATUS_CHANGED`, `PAYMENT_RECEIVED` et le `RIDE_STATUS_CHANGED` vers `PAYEE` d'un paiement qui fait passer la course à `PAYEE`. Le premier reçu est appliqué, les suivants sont ignorés pour `data.ride` par la règle 3, sans perte ; leur ordre d'arrivée n'a pas d'effet. Aucun état intermédiaire non validé n'est publié : en particulier, un paiement réussi pris en compte ne laisse jamais voir la course `TERMINEE` avec `paymentStatus` à `SUCCEEDED`, ni par message ni par REST, puisqu'il la fait passer à `PAYEE` dans la même écriture. Le cas d'une notification Wave dont le montant diffère du montant dû, qui ne fait pas passer la course à `PAYEE` et est journalisée (L1-PAY-02 ; réserve B4 de la revue du contrat), n'est pas tranché ici : son effet sur le paiement, sur `ride.paymentStatus` et sur les messages reste à écrire avec cette story. Ces messages sont envoyés après la validation de la transaction ; si elle échoue, aucun n'est envoyé.

Type `PAYMENT_AWAITED` :

```json
{
  "type": "PAYMENT_AWAITED",
  "messageId": "0192b6f5-3a01-7f11-8a22-a1b2c3d4e5f6",
  "sentAt": "2026-10-21T09:29:41Z",
  "data": {
    "rideId": "0192b6f0-7777-7000-8000-000000000007",
    "revision": 7,
    "paymentMethod": "WAVE",
    "announcedPriceXof": 500,
    "discountXof": 0,
    "amountDueXof": 500,
    "deadlineAt": "2026-10-21T09:39:40Z",
    "ride": { "...": "objet Ride complet, statut TERMINEE" }
  }
}
```

`deadlineAt` reprend `Ride.mobilePaymentDeadlineAt` (heure de fin de course plus le paramètre `mobilePaymentTimeoutSeconds`) ; il vaut `null` pour une course en espèces, et pour une course en mode mobile terminée alors que le délai d'attente n'avait jamais été saisi (`PaymentSettings.mobilePaymentTimeoutSeconds` à `null`, contrat 3.14.0) : la course n'a alors pas d'échéance, la tablette n'a pas de temps restant à afficher et aucun `PAYMENT_TIMEOUT` n'est émis pour elle (« Délai d'attente jamais saisi », description du tag `payment` du contrat). L'échéance est fixée par la transition vers `TERMINEE` elle-même : `PAYMENT_AWAITED` porte donc la même `revision` que le `RIDE_STATUS_CHANGED` vers `TERMINEE` qu'il suit, et l'un des deux est ignoré par la règle 3 sans perte. La tablette affiche le temps restant d'après `deadlineAt`. Le bouton « Encaisser en espèces » reste disponible pendant toute l'attente : `POST /api/v1/payments/cash` annule le paiement mobile encore en attente.

Type `PAYMENT_TIMEOUT` :

```json
{
  "type": "PAYMENT_TIMEOUT",
  "messageId": "0192b6f5-3b02-7f22-8b33-b2c3d4e5f6a7",
  "sentAt": "2026-10-21T09:39:40Z",
  "data": {
    "rideId": "0192b6f0-7777-7000-8000-000000000007",
    "revision": 9,
    "paymentMethod": "WAVE",
    "amountDueXof": 500,
    "deadlineAt": "2026-10-21T09:39:40Z",
    "lastPaymentStatus": "FAILED",
    "ride": { "...": "objet Ride complet, statut TERMINEE" }
  }
}
```

`lastPaymentStatus` est le statut de la dernière tentative (`null` si le passager n'a rien initié). Le dépassement du délai ne modifie pas la course : `data.revision` est sa révision courante, si bien qu'un client déjà à jour ignore `data.ride` par la règle 3 tout en affichant l'invitation à payer en espèces ; le retard se déduit aussi de `mobilePaymentDeadlineAt` dépassée, notamment après une reconnexion. La course reste `TERMINEE` et figure dans la liste « Courses non payées » du back-office. Le passager peut encore payer par Wave tant que la course n'est pas `PAYEE`.

Type `PAYMENT_RECEIVED` :

```json
{
  "type": "PAYMENT_RECEIVED",
  "messageId": "0192b6f5-3c03-7f33-8c44-c3d4e5f6a7b8",
  "sentAt": "2026-10-21T09:40:31Z",
  "data": {
    "rideId": "0192b6f0-7777-7000-8000-000000000007",
    "revision": 10,
    "payment": {
      "id": "0192b6f6-cccc-7000-8000-00000000000c",
      "rideId": "0192b6f0-7777-7000-8000-000000000007",
      "method": "CASH",
      "channel": "CASH_COLLECTION",
      "status": "SUCCEEDED",
      "revision": 1,
      "amountXof": 500,
      "refundedAmountXof": 0,
      "providerReference": null,
      "failureReason": null,
      "createdAt": "2026-10-21T09:40:30Z",
      "completedAt": "2026-10-21T09:40:30Z"
    },
    "receiptAvailable": true,
    "ride": { "...": "objet Ride complet, statut PAYEE, paymentStatus SUCCEEDED" }
  }
}
```

`data.payment` est l'objet `Payment` réussi, sans `checkoutUrl`, ni `discrepancyReason`, ni `reconciliationRequiredAt` ; `data.payment.revision` est la révision propre du paiement (ici 1 : un encaissement en espèces crée un paiement directement `SUCCEEDED`).

**Course déjà `PAYEE`, même révision que le passage à `PAYEE`** (contrat 3.19.2). Le paiement réussi pris en compte et le passage de la course à `PAYEE` sont écrits ensemble, dans la transaction du paiement, par une seule écriture de la course (`evenements-modules.md`, sections 3.6 et 3.8 ; cœur : `RidePaymentUpdates.applySucceededPayment`, `StoredRide.paid`). `data.ride` est donc la course `PAYEE`, avec `paymentStatus` à `SUCCEEDED`, `finalPriceXof` et `paidAt` renseignés, et `data.revision` est la révision de ce passage : la même que celle du `RIDE_STATUS_CHANGED` vers `PAYEE` qui suit (règle « Une écriture, une révision » ci-dessus). `PAYMENT_RECEIVED` n'est émis que pour le paiement qui fait passer la course à `PAYEE` : une confirmation tardive sur une course déjà `PAYEE` n'émet que `PAYMENT_STATUS_CHANGED`. Le reçu se lit ensuite par `GET /api/v1/rides/{rideId}/receipt` (L1-PAY-04).

**Émetteur** : le module `ride`, à l'appel de son API publique `RidePaymentUpdates` par le module `payment`, dans la transaction du paiement ; le module `payment` y transmet le paiement dans sa forme du sujet de la course (sans `checkoutUrl` ni `discrepancyReason`, avec `recordedBy` et son rôle), dont `ride` construit `data.payment` dans la vue de chaque catégorie d'abonné, retrait de `recordedBy.userId` d'un auteur passager pour une session `DRIVER` compris (ADR 0069, décision 3, ci-dessus) ; aucun événement Spring Modulith ne porte ce paiement (`evenements-modules.md`, sections 3.6 et 4).

**Motif d'écart retiré des messages** (arbitrage du product owner titulaire du 6 novembre 2026, question 40, contrat 3.5.0). Le motif d'écart saisi par le chauffeur à l'encaissement (`Payment.discrepancyReason`) ne figure dans aucun message du sujet de la course, quel que soit l'abonné : `data.payment` de `PAYMENT_RECEIVED` et de `PAYMENT_STATUS_CHANGED` ne porte jamais ce champ. Il n'est rendu que par REST, au chauffeur auteur de l'encaissement (réponse de `recordCashPayment`, `getPayment`, `listRidePayments`), au gestionnaire de flotte et à l'administrateur (`getPayment`, `listRidePayments`, `lastPayment` de `listUnpaidRides`, et `listCashHandoverPayments` pour la vue de caisse). Le passager, l'opérateur et le support ne le reçoivent nulle part.

**Mise en rapprochement retirée des messages** (contrat 3.44.0 ; question 152 de `docs/api/README.md`, tranchée A le 29 décembre 2026). L'heure de mise en rapprochement d'un paiement (`Payment.reconciliationRequiredAt`) ne figure dans aucun message, quel que soit l'abonné. Elle n'est rendue que par REST, au support et à l'administrateur (`getPayment`, `listRidePayments`, `lastPayment` de `listUnpaidRides`, `listPaymentsRequiringReconciliation`). Aucun message de ce sujet n'annonce une mise en rapprochement : la première mise en rapprochement d'un paiement ouvre l'alerte `PAYMENT_RECONCILIATION_REQUIRED` du support, publiée sur `/topic/alerts/refunds` seulement (question 155, tranchée B le 29 décembre 2026 ; section 3.9).

Les exemples de cette section suivent une même course : fin de course et paiement attendu (révision de course 7), paiement Wave initié (course 8, paiement Wave en révision 1, `PENDING`) puis refusé (course 9, paiement Wave en révision 2, `FAILED`, exemple `PAYMENT_STATUS_CHANGED` ci-dessous), délai dépassé sans nouvelle révision, encaissement en espèces par le chauffeur et passage à `PAYEE` dans la même écriture (course 10, paiement espèces en révision 1 ; `PAYMENT_RECEIVED` et `RIDE_STATUS_CHANGED` vers `PAYEE` portent tous deux la révision 10). Le paiement Wave étant déjà `FAILED`, l'encaissement n'annule rien et n'émet aucun `PAYMENT_STATUS_CHANGED`. Les révisions de course et celles de chaque paiement sont des compteurs distincts. La valeur 500 est le tarif initial de l'ADR 0007 ; les heures, le délai et les numéros de révision sont fictifs.

Type `PAYMENT_STATUS_CHANGED` :

```json
{
  "type": "PAYMENT_STATUS_CHANGED",
  "messageId": "0192b6f5-3d75-7f99-8623-a172e45fc287",
  "sentAt": "2026-10-21T09:31:12Z",
  "data": {
    "rideId": "0192b6f0-7777-7000-8000-000000000007",
    "revision": 9,
    "payment": {
      "id": "0192b6f5-8888-7000-8000-000000000008",
      "rideId": "0192b6f0-7777-7000-8000-000000000007",
      "method": "WAVE",
      "channel": "ONLINE_CHECKOUT",
      "status": "FAILED",
      "revision": 2,
      "amountXof": 500,
      "refundedAmountXof": 0,
      "providerReference": "référence-du-fournisseur",
      "failureReason": "PROVIDER_DECLINED",
      "createdAt": "2026-10-21T09:30:02Z",
      "completedAt": "2026-10-21T09:31:11Z"
    },
    "ride": { "...": "objet Ride complet, avec paymentStatus mis à jour" }
  }
}
```

`data.payment` est l'objet `Payment` du contrat, sans `checkoutUrl`, ni `discrepancyReason`, ni `reconciliationRequiredAt` ; `failureReason` y porte la cause normalisée (`PaymentFailureReason`, depuis 3.45.0), la même pour tous les abonnés, jamais le code brut du fournisseur ; `amountXof` est le montant dû de la course, demandé au fournisseur, même pour une tentative refusée. Le changement de statut fait avancer `payment.revision` (de 1, `PENDING`, à 2, `FAILED`, dans l'exemple). Quand il touche le dernier paiement de la course, il modifie aussi `Ride.paymentStatus`, donc fait avancer la `revision` de la course ; `data.ride` est l'objet `Ride` après ce changement, dans la vue de l'abonné, et `data.revision` sa révision. Le message suit la règle de fusion de la section 2 : règles 2 et 3 pour `data.ride`, règle 4 pour `data.payment`. Sur `FAILED`, `CANCELLED` ou `EXPIRED`, l'app passager propose de réessayer ou de passer en espèces (`PUT /api/v1/rides/{rideId}/payment-method`), et la tablette met en avant le bouton « Encaisser en espèces ». Quand le changement de statut est écrit dans la même transaction qu'un passage de la course à `PAYEE` (succès Wave, ou annulation du paiement Wave `PENDING` par un encaissement en espèces), `data.ride` est la course `PAYEE` et `data.revision` la révision de ce passage, partagée avec `PAYMENT_RECEIVED` et avec le `RIDE_STATUS_CHANGED` vers `PAYEE`, envoyés ensuite (règle « Une écriture, une révision »).

**Paiement modifié après sa sortie de `PENDING`.** Un paiement peut encore changer après avoir quitté `PENDING`, et chaque modification fait avancer sa `revision` :

| Cas | Effet sur le paiement | Message |
| --- | --- | --- |
| Confirmation tardive par le fournisseur d'un paiement Wave `CANCELLED` (le chauffeur a encaissé en espèces ou déclaré un paiement par le QR fixe du marchand entre-temps) ou `EXPIRED` | Passe à `SUCCEEDED`, mis en rapprochement pour le support (L1-PAY-02). Course déjà `PAYEE` par un autre règlement (cas d'un paiement `CANCELLED`, annulé par le règlement qui a payé la course) : course inchangée, double paiement présumé. Course encore `TERMINEE` (paiement `EXPIRED` que rien n'a remplacé) : ce paiement la paie, comme un succès reçu à l'heure, et n'est pas un double paiement (`Payment.reconciliationRequiredAt`) | Course déjà `PAYEE` : `PAYMENT_STATUS_CHANGED`, avec `data.payment` à jour. Course encore `TERMINEE` : les messages de la ligne « Succès Wave » de la section 3.4 (`PAYMENT_STATUS_CHANGED`, `PAYMENT_RECEIVED`, puis `RIDE_STATUS_CHANGED` vers `PAYEE`). Dans les deux cas, à la première mise en rapprochement du paiement, `ALERT_RAISED` (`PAYMENT_RECONCILIATION_REQUIRED`) sur `/topic/alerts/refunds` (contrat 3.44.0, section 3.9) |
| Succès annoncé par le fournisseur pour un autre montant ou une autre devise que le paiement (contrat 3.44.0) | Statut et montant inchangés ; première mise en rapprochement (`reconciliationRequiredAt` renseignée), `revision` avancée | Aucun message sur ce sujet : l'état se relit par `getPayment`, `listRidePayments` ou `listPaymentsRequiringReconciliation` (support et administrateur), fusionné par la règle 4. Si c'est la première mise en rapprochement du paiement, `ALERT_RAISED` (`PAYMENT_RECONCILIATION_REQUIRED`) sur `/topic/alerts/refunds` (section 3.9) |
| Demande de remboursement fournisseur créée (`PENDING`, L1-PAY-03) | `pendingRefundAmountXof` augmenté du montant réservé, statut inchangé (`SUCCEEDED`) | Aucun message au lot 1 : l'état se relit par `getPayment` ou `listRidePayments`, fusionné par la règle 4 |
| Demande de remboursement fournisseur restée sans réponse (`UNCONFIRMED`, « à vérifier », contrat 3.37.0), y compris après le dernier renvoi par le cœur, quand l'alerte `REFUND_UNCONFIRMED` est levée au support (contrat 3.38.0, section 3.9) | Aucun : la réservation reste dans `pendingRefundAmountXof`, `revision` inchangée | Aucun message au lot 1, même relecture |
| Remboursement fournisseur abouti ou échoué (depuis `PENDING` ou `UNCONFIRMED`, par la réponse de Wave à la demande, à un renvoi de la même demande par le cœur ou par sa notification ; contrat 3.37.0 ; ou, depuis 3.38.0, par l'issue notée par le support, `recordRefundOutcome`) | Réussi : montant réservé transféré de `pendingRefundAmountXof` vers `refundedAmountXof` ; échoué (refus explicite du fournisseur, ou demande dont il est certain qu'elle n'est pas partie) : réservation libérée | Aucun message au lot 1, même relecture |
| Remboursement manuel (immédiatement réussi) | `refundedAmountXof` mis à jour, statut inchangé (`SUCCEEDED`) | Aucun message au lot 1, même relecture |

Exemple, pour une autre course payée en espèces pendant que le paiement Wave était en attente : le paiement Wave est créé `PENDING` (révision 1), puis annulé par l'encaissement en espèces (`CANCELLED`, révision 2) ; la confirmation tardive de Wave le passe `SUCCEEDED` (révision 3), et le remboursement manuel saisi par le support porte `refundedAmountXof` à 500 (révision 4). Un client qui connaît la révision 2 applique la 3 puis la 4 ; une réponse REST en retard qui porte encore la révision 2 ou 3 est ignorée. Le dernier paiement de la course reste l'encaissement en espèces : la confirmation tardive ne modifie pas la course, `data.revision` est sa révision courante et `data.ride` est ignoré par la règle 3, tandis que `data.payment` est appliqué par la règle 4.

```json
{
  "type": "PAYMENT_STATUS_CHANGED",
  "messageId": "0192b6f7-1e22-7b33-8c44-2e55f66a7b88",
  "sentAt": "2026-10-21T11:02:15Z",
  "data": {
    "rideId": "0192b6f7-dddd-7000-8000-00000000000d",
    "revision": 12,
    "payment": {
      "id": "0192b6f7-eeee-7000-8000-00000000000e",
      "rideId": "0192b6f7-dddd-7000-8000-00000000000d",
      "method": "WAVE",
      "channel": "ONLINE_CHECKOUT",
      "status": "SUCCEEDED",
      "revision": 3,
      "amountXof": 500,
      "refundedAmountXof": 0,
      "providerReference": "référence-du-fournisseur",
      "failureReason": null,
      "createdAt": "2026-10-21T10:51:40Z",
      "completedAt": "2026-10-21T11:02:14Z"
    },
    "ride": { "...": "objet Ride complet, statut PAYEE, inchangé" }
  }
}
```

Les identifiants, heures et numéros de révision de cet exemple sont fictifs.

### 3.5 `/topic/rides/{rideId}/driver-position` — position du chauffeur pour le passager

- **Abonnés autorisés** :
  - `PASSENGER` : uniquement le passager de la course, et seulement tant que la course est `ACCEPTEE`, `SUR_PLACE` ou `EN_COURSE` ;
  - `OPERATOR`, `FLEET_MANAGER`, `SUPPORT` : toute course.
- **Émission** : à chaque position reçue du véhicule attribué, pendant les statuts `ACCEPTEE`, `SUR_PLACE` et `EN_COURSE` uniquement. Aucune position n'est publiée avant l'acceptation ni après la fin de la course.
- **Fin** : quand la course quitte ces statuts, le serveur cesse de publier. Le client se désabonne de lui-même à réception de `RIDE_STATUS_CHANGED` vers `TERMINEE` ou `ANNULEE` ; tout nouvel abonnement du passager est alors refusé.
- **Abonnement du passager** : comme son autorisation dépend du statut de la course, le passager ne s'abonne à cette destination qu'après avoir constaté, par l'état de course appliqué selon la section 2 (message `RIDE_STATUS_CHANGED` ou réponse REST), que la course est `ACCEPTEE`, `SUR_PLACE` ou `EN_COURSE`. Après une reconnexion, il suit l'ordre de la section 5 ; un refus dû à une course terminée entre-temps se traite comme à l'étape 8 de la section 5.

Type `DRIVER_POSITION` :

```json
{
  "type": "DRIVER_POSITION",
  "messageId": "0192b6f5-4e86-70aa-9734-b283f56a0398",
  "sentAt": "2026-10-21T09:07:15Z",
  "data": {
    "rideId": "0192b6f0-7777-7000-8000-000000000007",
    "point": { "lat": 12.5620, "lng": -16.2712 },
    "headingDegrees": 95.0,
    "recordedAt": "2026-10-21T09:07:13Z",
    "pickupEtaSeconds": 120
  }
}
```

`pickupEtaSeconds` n'est renseigné que de `ACCEPTEE` à `SUR_PLACE`. Le passager ne reçoit ni la vitesse ni la précision ni l'identifiant du service. La page publique du lien de partage n'utilise pas le WebSocket : elle interroge `GET /api/v1/shared-rides/{shareToken}` (`getSharedRide`) à son ouverture et à chaque appui sur « Actualiser », sans relecture automatique (décision du product owner titulaire du 28 décembre 2026, L1-RID-04 ; contrat 3.36.0).

### 3.6 `/user/queue/dispatch/offers` — propositions de course au chauffeur

- **Abonnés autorisés** : `DRIVER`. Destination personnelle : le client s'abonne à `/user/queue/dispatch/offers` et ne reçoit que ses propres messages (résolution par l'utilisateur du jeton). Un abonnement à la file d'un autre utilisateur est impossible par construction.
- **Émission** :
  - `DISPATCH_OFFER` : nouvelle proposition (attribution automatique) ;
  - `DISPATCH_OFFER_CLOSED` : la proposition n'attend plus de réponse (délai dépassé, course annulée entre-temps, proposition traitée depuis un autre appel) ;
  - `RIDE_ASSIGNED` : course attribuée à la main par l'opérateur (pas de réponse attendue, la course est déjà `ACCEPTEE`).
- **Usage** : carte « Nouvelle course » de la tablette avec barre de temps restant. La réponse passe par `POST /api/v1/dispatch/offers/{offerId}/accept` ou `/decline`. Après une reconnexion, l'état se recharge par `GET /api/v1/dispatch/offers/current`.
- La proposition arrive aussi en notification push si la tablette n'est pas connectée au WebSocket.

Type `DISPATCH_OFFER` :

```json
{
  "type": "DISPATCH_OFFER",
  "messageId": "0192b6f5-5f97-71bb-a845-c394067b14a9",
  "sentAt": "2026-10-21T09:05:05Z",
  "data": {
    "offer": {
      "id": "0192b6f5-9999-7000-8000-000000000009",
      "rideId": "0192b6f0-7777-7000-8000-000000000007",
      "status": "PENDING",
      "attempt": 1,
      "pickup": { "point": { "lat": 12.5600, "lng": -16.2700 }, "label": "Marché Saint-Maur", "landmarkId": null },
      "dropoff": { "point": { "lat": 12.5750, "lng": -16.2800 }, "label": "Hôpital régional", "landmarkId": null },
      "announcedPriceXof": 500,
      "paymentMethod": "WAVE",
      "pickupEtaSeconds": 240,
      "pickupDistanceMeters": 1100,
      "offeredAt": "2026-10-21T09:05:05Z",
      "expiresAt": "2026-10-21T09:05:35Z"
    }
  }
}
```

`data.offer` est l'objet `DispatchOffer` du contrat. Le délai de réponse réel vient de `offerTimeoutSeconds` (paramètre d'administration) ; la tablette affiche le temps restant d'après `expiresAt` et ne se fie pas à son horloge seule si l'écart avec `sentAt` est important. La proposition ne contient pas le numéro du passager.

Type `DISPATCH_OFFER_CLOSED` :

```json
{
  "type": "DISPATCH_OFFER_CLOSED",
  "messageId": "0192b6f5-60a8-72cc-b956-d4a5178c25ba",
  "sentAt": "2026-10-21T09:05:35Z",
  "data": {
    "offerId": "0192b6f5-9999-7000-8000-000000000009",
    "rideId": "0192b6f0-7777-7000-8000-000000000007",
    "status": "EXPIRED"
  }
}
```

`status` vaut `EXPIRED`, `WITHDRAWN`, `ACCEPTED` ou `DECLINED` (`DispatchOfferStatus`).

Type `RIDE_ASSIGNED` :

```json
{
  "type": "RIDE_ASSIGNED",
  "messageId": "0192b6f5-71b9-73dd-8a67-e5b6289d36cb",
  "sentAt": "2026-10-21T09:12:40Z",
  "data": {
    "rideId": "0192b6f0-7777-7000-8000-000000000007",
    "revision": 5,
    "assignedBy": { "userId": "0192b5a0-aaaa-7000-8000-00000000000a", "role": "OPERATOR" },
    "ride": { "...": "objet Ride complet, vu par le chauffeur" }
  }
}
```

`data.revision` est la révision de `data.ride` ; le message suit la règle de fusion de la section 2. `data.ride` est la vue du chauffeur : sans `passenger.id` (ADR 0069, contrat 3.15.0 ; section 3.4).

### 3.7 `/topic/alerts/driver-records` — alertes du dossier chauffeur

- **Abonnés autorisés** : `FLEET_MANAGER`, `ADMIN`.
- **Émission** : `ALERT_RAISED` et `ALERT_UPDATED` des seules alertes `DRIVER_LICENSE_EXPIRING` (L1-DRV-03), même format qu'en section 3.3. Au plus une alerte non résolue par chauffeur, pour son permis en vigueur.
  - **Création** (`ALERT_RAISED`, statut `OPEN`) : quand la date d'expiration du permis en vigueur entre dans le préavis `licenseExpiryNoticeDays` (jour du fuseau `Africa/Dakar`, permis expiré compris), au passage quotidien, à l'enregistrement du permis ou à la saisie du préavis. Préavis jamais saisi (`getDriverSettings` à `404 DRIVER_SETTINGS_NOT_SET`) : alerte pour un permis déjà expiré seulement, à partir du lendemain de sa date d'expiration (question 121 de `README.md`, option B, tranchée le 29 décembre 2026).
  - **Préavis saisi ou modifié** : les permis en vigueur sont réévalués sans attendre le passage quotidien, après l'enregistrement de `updateDriverSettings`, avec les créations et fermetures qui en découlent (question 122, point b, option B, tranchée le 29 décembre 2026).
  - **Moment des messages** : l'écriture qui déclenche la réévaluation (permis téléversé, corrigé ou supprimé, préavis saisi, passage quotidien) publie son événement de module dans sa transaction ; l'alerte est mise à jour ensuite, après validation, de façon asynchrone et avec reprise en cas d'échec (`docs/conception/evenements-modules.md`, section 1, règle 5), et `ALERT_RAISED` ou `ALERT_UPDATED` part à ce moment. Ces messages peuvent donc arriver après la réponse HTTP de l'écriture ; une lecture des alertes juste après cette réponse peut encore rendre l'état précédent ; un échec de la mise à jour de l'alerte n'annule pas l'écriture.
  - **Fermeture** (`ALERT_UPDATED`, statut `RESOLVED`, que l'alerte soit `OPEN` ou `ACKNOWLEDGED`) : quand le permis en vigueur sort du préavis (nouveau permis, date corrigée, préavis réduit), ou quand le chauffeur n'a plus de permis en vigueur (suppression du permis en vigueur par `deleteDriverDocument`, non servie à ce jour ; à ce jour, aucune alerte ne signale l'absence de permis ; question 162, point b, ouverte, à trancher avant que le cœur serve cette route). Le temps qui passe ne ferme jamais l'alerte.
  - **Remplacement** : un nouveau permis (téléversement, l'ancien passe `REPLACED`) ou une date d'expiration corrigée (`updateDriverDocument`, non servie à ce jour) alors que le permis en vigueur reste à signaler : l'alerte en cours, accusée ou non, est fermée (`ALERT_UPDATED`, `RESOLVED`), puis une nouvelle alerte `OPEN` est créée pour ce permis (`ALERT_RAISED`, nouveaux `driverDocumentId` et `dueDate`), à accuser de nouveau. Une alerte ne garde jamais une date périmée et n'est jamais rouverte. Même permis et même date : aucun message.
  - Remplacement et suppression : comportement du cœur (PR #892), découlant d'un seul permis en vigueur par chauffeur, sans décision écrite du product owner titulaire (question 162 de `README.md`).
- **Accusé de réception** (`acknowledgeAlert`) : par `FLEET_MANAGER` ou `ADMIN` seulement (`404 RESOURCE_NOT_FOUND` pour les autres rôles), `OPEN` vers `ACKNOWLEDGED` (`ALERT_UPDATED`). Il n'empêche aucune fermeture ni aucun remplacement ; une alerte `RESOLVED`, quelle que soit la cause de sa fermeture, ne s'accuse plus : `409 ALERT_ALREADY_ACKNOWLEDGED`. Après un remplacement, c'est la nouvelle alerte qu'il faut accuser.
- **Contenu** : `driver`, `driverDocumentId` et `dueDate` (date d'expiration du permis) ; ni fichier, ni numéro de permis. `vehicle`, `position` et `rideId` valent `null`.
- **Pourquoi une destination à part** : le courtier en mémoire ne filtre pas un même sujet selon le rôle de l'abonné. Le dossier chauffeur est réservé au gestionnaire de flotte et à l'administrateur ; ses alertes passent donc par une destination réservée à ces rôles.

### 3.8 `/topic/alerts/driver-activity` — alertes sur l'activité des chauffeurs

- **Abonnés autorisés** : `FLEET_MANAGER` seulement.
- **Émission** : `ALERT_RAISED` et `ALERT_UPDATED` des seules alertes `OFF_DUTY_MOVEMENT` (L1-TRK-03), `OFF_SCHEDULE_SHIFT` (L1-DRV-04) et `HELD_DRIVER_ACTIONS` (ADR 0014, arbitrage 3 ; contrat 3.28.0), même format qu'en section 3.3. Ces alertes ne sont publiées sur aucune autre destination.
- **Usage** : bandeau d'alertes du gestionnaire. L'état initial se charge par `GET /api/v1/alerts?status=OPEN&status=ACKNOWLEDGED`, qui ne renvoie ces alertes qu'au rôle `FLEET_MANAGER` (`listAlerts` et `getAlert` les filtrent pour les autres rôles).
- **Pourquoi le seul gestionnaire** : l'ADR 0011 prévoit une alerte de circulation hors service « au gestionnaire », et c'est la seule voie par laquelle des positions hors service sont visibles. La prise de service hors planning, signalée au gestionnaire selon le parcours 4 du dossier, relève du même contrôle de l'activité des chauffeurs salariés. L'ADR 0014 (arbitrage 3) prévient de même « le gestionnaire » des actions gardées sur un téléphone, qu'il régularise seul (`closeShiftByManager`, `validateCashHandover`). Ni `OPERATOR`, ni `SUPPORT`, ni `ADMIN` ne les reçoivent ; le courtier en mémoire ne filtrant pas un sujet selon le rôle, elles ont leur propre destination, distincte de `/topic/alerts/driver-records`, ouverte à l'administrateur.

**Circulation hors service** (`OFF_DUTY_MOVEMENT`, ADR 0011) : alerte créée par le serveur quand une position hors service, reçue pendant les heures d'ouverture, s'écarte du point de référence du véhicule de plus du seuil `offDutyMovementThresholdMeters` (règle complète dans la description du tag `tracking` du contrat). `driver` est le chauffeur du dernier service du véhicule, `shiftId` ce dernier service, `rideId` et `raisedBy` valent `null`. Tant que l'alerte est ouverte, chaque nouvelle position hors service du véhicule produit un `ALERT_UPDATED` avec `position` et `positionRecordedAt` à jour, sans nouvelle alerte ; l'ouverture d'un service sur le véhicule la ferme (`RESOLVED`).

```json
{
  "type": "ALERT_RAISED",
  "messageId": "0192b6f6-0c11-7a22-8b33-1d44e55f6a77",
  "sentAt": "2026-10-21T19:42:08Z",
  "data": {
    "alert": {
      "id": "0192b6f6-bbbb-7000-8000-00000000000b",
      "type": "OFF_DUTY_MOVEMENT",
      "status": "OPEN",
      "vehicle": { "id": "0192b5a0-1111-7000-8000-000000000001", "plateNumber": "ZG-0000-A", "fleetNumber": "2" },
      "driver": { "id": "0192b5a0-2222-7000-8000-000000000002", "firstName": "Prénom", "lastName": "Nom" },
      "passenger": null,
      "rideId": null,
      "shiftId": "0192b6e0-3333-7000-8000-000000000003",
      "position": { "lat": 12.5702, "lng": -16.2655 },
      "positionRecordedAt": "2026-10-21T19:42:01Z",
      "raisedBy": null,
      "createdAt": "2026-10-21T19:42:07Z",
      "acknowledgedAt": null,
      "acknowledgedBy": null,
      "resolvedAt": null,
      "escalatedBySmsAt": null
    }
  }
}
```

**Prise de service hors planning** (`OFF_SCHEDULE_SHIFT`, L1-DRV-04) : `vehicle`, `driver` et `shiftId` désignent le service ouvert sans créneau planifié correspondant ; `position` et `rideId` valent `null`. Elle se traite par accusé de réception du gestionnaire.

**Actions gardées sur un téléphone pour un chauffeur déconnecté** (`HELD_DRIVER_ACTIONS`, ADR 0014, arbitrage 3 ; contrat 3.28.0) : alerte créée ou mise à jour par le cœur à la réception d'un signalement du téléphone (`reportHeldDriverActions`, rôle `TABLET`, ADR 0092 acceptée). Le téléphone lui-même ne reçoit rien : `TABLET` n'ouvre aucune session. `ALERT_RAISED` à la création de l'alerte : premier signalement qui nomme le chauffeur avec des actions gardées ou une suppression nouvelle, quand aucune alerte non résolue n'existe pour ce téléphone et ce chauffeur ; `ALERT_UPDATED` à chaque signalement qui change `heldActions`, `heldSince` ou `expiredActions`, à l'accusé de réception et à la fermeture (`RESOLVED`). Un signalement rejoué avec sa clé, ou qui ne change rien, n'émet aucun message. `data` porte `driver`, `shiftId`, `tabletId`, `vehicle`, `heldActions`, `heldSince`, `heldExpiresAt` et `expiredActions` : des nombres d'actions par type, jamais un montant, une course, un motif d'écart ni une donnée du passager. Les suppressions sont comptées une seule fois, d'après les totaux cumulés envoyés par le téléphone (`expiredActionTotals`), même quand un signalement déjà appliqué est renvoyé sous une nouvelle clé. Une alerte de sécurité gardée (`SAFETY_ALERT` dans `heldActions`) reste comptée ici, pour la mise en avant dans le panneau du gestionnaire (proposition 68 de `docs/design/README.md`) ; elle ouvre en plus une alerte `HELD_SAFETY_ALERT` sur `/topic/alerts` (section 3.3, contrat 3.29.0, ADR 0093 acceptée), que le gestionnaire reçoit aussi par son abonnement à cette destination. Seule cette alerte, réduite au chauffeur, au véhicule, au nombre et aux heures, atteint les autres rôles ; rien de ce qui est publié ici ne change. Règle de fermeture (question 101 de `README.md`, tranchée le 27 décembre 2026 par le product owner titulaire, option B ; détail dans la description de `AlertType` du contrat), « plus rien n'est gardé » voulant dire qu'un signalement ne liste plus le chauffeur ou le liste avec `heldActions` vide : sans action supprimée (`Alert.expiredActions` vide), `RESOLVED` dès que plus rien n'est gardé, l'alerte étant `OPEN` ou `ACKNOWLEDGED` ; avec au moins une action supprimée, `RESOLVED` seulement quand l'alerte est accusée **et** que plus rien n'est gardé : l'accusé de réception la passe directement à `RESOLVED` si plus rien n'est gardé, sinon à `ACKNOWLEDGED`, et le premier signalement où plus rien n'est gardé la passe ensuite à `RESOLVED` ; une suppression nouvelle comptée sur une alerte déjà `ACKNOWLEDGED` la passe à `RESOLVED` (`ALERT_UPDATED`) et crée une nouvelle alerte `OPEN` (`ALERT_RAISED`) qui porte ces seules suppressions et les actions encore gardées. La fermeture par signalement est journalisée avec le téléphone comme auteur. Une alerte `RESOLVED` n'est jamais rouverte : un signalement qui nomme de nouveau le chauffeur avec des actions gardées ou une suppression nouvelle crée une nouvelle alerte.

Les valeurs de l'exemple (positions, heures) sont fictives.

### 3.9 `/topic/alerts/refunds` — remboursements à vérifier et paiements à rapprocher, pour le support

Depuis le contrat 3.38.0 (L1-PAY-03 ; réponse du product owner titulaire à la question 145, point (d), 29 décembre 2026, issue #813). Depuis le contrat 3.44.0, aussi les paiements Wave mis en rapprochement (L1-PAY-02 ; question 155 de `README.md`, tranchée B par le product owner titulaire le 29 décembre 2026).

- **Abonnés autorisés** : `SUPPORT` seulement, pour les deux types d'alertes (question 146 de `README.md`, tranchée A le 2 janvier 2027 : pas d'ouverture à `ADMIN`). Les deux types suivent la même règle : une ouverture future à `ADMIN` vaudrait pour les deux. L'administrateur lit déjà les paiements à rapprocher par REST (`listPaymentsRequiringReconciliation`, question 152, tranchée A), sans l'alerte.
- **Émission, `REFUND_UNCONFIRMED`** : `ALERT_RAISED` et `ALERT_UPDATED`, même format qu'en section 3.3. `ALERT_RAISED` quand le dernier renvoi d'un remboursement Wave par le cœur reste sans réponse (`Refund.supportCheckRequiredAt` renseigné ; le remboursement reste `UNCONFIRMED`, sa réservation gardée, `409 REFUND_PENDING` maintenu) ; `ALERT_UPDATED` à la fermeture (`RESOLVED`), quand le remboursement sort de `UNCONFIRMED` : issue notée par le support (`recordRefundOutcome`) ou réponse tardive de Wave.
- **Émission, `PAYMENT_RECONCILIATION_REQUIRED`** (contrat 3.44.0) : `ALERT_RAISED`, même format qu'en section 3.3, après la validation de la transaction où le cœur pose pour la première fois `Payment.reconciliationRequiredAt` sur la notification serveur de Wave (succès d'un paiement `CANCELLED` ou `EXPIRED`, succès d'un paiement `PENDING` dont la course est déjà payée, succès annoncé à un autre montant ou une autre devise ; question 154, tranchée A). Une alerte par paiement : une mise en rapprochement suivante du même paiement n'émet rien. `ALERT_UPDATED` à la fermeture (`RESOLVED`), par l'accusé du support (`acknowledgeAlert`, qui la passe directement de `OPEN` à `RESOLVED` ; question 159 de `README.md`, tranchée A le 2 janvier 2027). Aucune fermeture automatique, ni au remboursement du paiement ; fermer l'alerte ne retire pas le paiement de `listPaymentsRequiringReconciliation` (question 153, tranchée A).
- Ces deux types ne sont publiés sur aucune autre destination, jamais sur `/topic/alerts`.
- **Contenu, `REFUND_UNCONFIRMED`** : `refundId` et `rideId` seuls ; `paymentId`, `vehicle`, `driver`, `shiftId`, `position`, `raisedBy`, `passenger` et les champs des autres types valent `null`. Jamais le numéro du passager, ni une donnée de son compte Wave, ni un montant, ni le motif du remboursement. Le support relit le remboursement par `getRefund`.
- **Contenu, `PAYMENT_RECONCILIATION_REQUIRED`** : `paymentId` et `rideId` seuls ; `refundId`, `vehicle`, `driver`, `shiftId`, `position`, `raisedBy`, `passenger` et les champs des autres types valent `null`. Jamais le numéro du passager, ni une donnée de son compte Wave, ni un montant, ni la cause de la mise en rapprochement (question 156). Le support relit le paiement par `getPayment` et les autres paiements de la course par `listRidePayments`.
- **Usage** : bandeau d'alertes du support. L'état initial se charge par `GET /api/v1/alerts?status=OPEN`, qui ne renvoie ces alertes qu'au rôle `SUPPORT` (`listAlerts` et `getAlert` les filtrent pour les autres rôles). Une alerte `REFUND_UNCONFIRMED` n'a pas d'accusé de réception et se ferme d'elle-même ; une alerte `PAYMENT_RECONCILIATION_REQUIRED` est fermée par l'accusé du support, quand il a traité le paiement (remboursé, ou rien à rembourser).
- **Pourquoi une destination à part** : le courtier en mémoire ne filtre pas un même sujet selon le rôle de l'abonné ; le rapprochement d'un remboursement ou d'un paiement avec Wave revient au support, et les autres rôles du back-office n'ont pas à recevoir ces alertes.

## 4. Règles d'autorisation

| Destination | `PASSENGER` | `DRIVER` | `OPERATOR` | `FLEET_MANAGER` | `SUPPORT` | `ADMIN` |
| --- | --- | --- | --- | --- | --- | --- |
| `/topic/fleet/positions` | non | non | oui | oui | oui | oui |
| `/topic/fleet/rides` | non | non | oui | oui | oui | non |
| `/topic/alerts` | non | non | oui | oui | oui | oui |
| `/topic/alerts/driver-records` | non | non | non | oui | non | oui |
| `/topic/alerts/driver-activity` | non | non | non | oui | non | non |
| `/topic/alerts/refunds` | non | non | non | non | oui | non |
| `/topic/rides/{rideId}/status` | sa course | course attribuée | oui | oui | oui | non |
| `/topic/rides/{rideId}/driver-position` | sa course, de `ACCEPTEE` à `EN_COURSE` | non | oui | oui | oui | non |
| `/user/queue/dispatch/offers` | non | sa file | non | non | non | non |

Le rôle `TABLET` (identité de la tablette hors service) n'a accès à aucune destination. La colonne `DRIVER` suppose une session ouverte depuis une tablette de la flotte non révoquée (section 1) ; « course attribuée » s'entend d'une course rattachée à un service du chauffeur sur le véhicule de cette tablette (règle « Tablette appelante » du contrat OpenAPI). La colonne `ADMIN` suit `getRide`, que l'administrateur ne lit pas (ADR 0048, point 4) : aucune destination qui porte l'objet `Ride` ne lui est ouverte, ni `/topic/fleet/rides` (contrat 3.7.0), ni `/topic/rides/{rideId}/status`, ni `/user/queue/dispatch/offers` (`data.ride` de `RIDE_ASSIGNED`).

- Le contrôle est fait **à chaque `SUBSCRIBE`** par un intercepteur du canal entrant, d'après les rôles du jeton et, pour les destinations d'une course, d'après la course en base (passager, chauffeur attribué, statut).
- Un abonnement refusé reçoit une trame `ERROR` (`message:FORBIDDEN`) et la session est fermée, conformément à STOMP. Une destination de course inconnue est traitée comme refusée, pour ne pas révéler l'existence de la course.
- Le serveur ne publie sur une destination de course qu'une vue conforme à la minimisation (section 8 du dossier) : jamais de numéro de téléphone hors de la période de course, jamais de position avant l'acceptation ni après la fin, jamais le motif d'écart d'un encaissement (`discrepancyReason`, contrat 3.5.0), jamais l'identifiant du compte passager à une session `DRIVER` (ADR 0069, contrat 3.15.0, section 3.4), jamais au passager le motif d'annulation saisi par le chauffeur ou l'opérateur (ADR 0084, contrat 3.25.0, section 3.4).
- L'accès du support aux trajets d'un passager est journalisé, y compris par abonnement WebSocket.
- Tout abonnement à une destination absente de ce document est refusé.
- Le serveur limite le débit des trames `CONNECT` et `SUBSCRIBE` par utilisateur (valeurs de configuration du serveur) ; au-delà, il répond par une trame `ERROR` (`message:RATE_LIMITED`) et ferme la session. Le client applique alors le délai croissant de la section 5, étape 2.

## 5. Reconnexion

Le courtier en mémoire ne conserve aucun message : un message émis pendant une coupure est perdu pour le client. La règle est donc **se reconnecter, se réabonner aux destinations dont l'autorisation ne dépend pas du statut d'une course, resynchroniser par REST, puis seulement s'abonner aux destinations qui en dépendent**.

Une seule destination a une autorisation qui dépend du statut de la course : `/topic/rides/{rideId}/driver-position` pour le passager (section 3.5). Un abonnement refusé fermant toute la session (section 4), le passager ne s'y réabonne jamais avant d'avoir relu le statut de sa course.

1. **Détection** : perte de la connexion ou absence de battement de cœur du serveur.
2. **Nouvelle tentative** : délai croissant avec une part aléatoire, plafonné (valeurs de configuration des applications) ; tentative immédiate au retour du réseau signalé par le système.
3. **Jeton** : si le jeton d'accès a expiré ou va expirer, le renouveler auprès de Keycloak avant d'envoyer `CONNECT`. Sur `ERROR` `TOKEN_EXPIRED`, renouveler le jeton (même s'il n'a pas encore expiré, section 1, rôles modifiés) puis reconnecter ; si le renouvellement échoue, ou sur `UNAUTHENTICATED` après renouvellement, renvoyer l'utilisateur à l'écran de connexion. Sur `ACCOUNT_DISABLED` (toute app) : supprimer tous les jetons stockés de l'utilisateur (accès, rafraîchissement et jeton d'identité OIDC `id_token`), ne pas reconnecter et afficher le refus à l'utilisateur. La connexion ne repart que sur une action de l'utilisateur, jamais par une redirection automatique vers Keycloak : un compte resté désactivé ne provoque donc pas de boucle. Sur l'app chauffeur, l'identité propre de la tablette (client `fidju-tablette-<tabletId>`, rôle `TABLET`) n'est pas touchée : la désactivation vise le compte, pas l'appareil. Exemple : le back-office affiche un écran « Compte désactivé » avec un bouton « Se reconnecter ». Le même traitement vaut pour un refus REST `403` de code `ACCOUNT_DISABLED` (réponse `Forbidden` de `openapi.yaml`). Sur `TABLET_REVOKED` ou `TABLET_IDENTITY_REQUIRED` (app chauffeur), ne pas reconnecter : le refus ne se lève pas par un nouvel essai.
4. **Réabonnement, première étape** : le client se réabonne à toutes ses destinations **sauf** `/topic/rides/{rideId}/driver-position` côté passager ; le serveur ne garde aucun abonnement d'une session à l'autre. Le passager se réabonne donc d'abord à `/topic/rides/{rideId}/status`, qui reste autorisé quel que soit le statut de sa course. Le chauffeur et le back-office se réabonnent à toutes leurs destinations, aucune ne dépendant du statut d'une course pour eux.
5. **Resynchronisation**, après ces abonnements pour ne rien manquer entre les deux :

   | Client | Appels REST après reconnexion |
   | --- | --- |
   | App passager | `GET /api/v1/rides/{rideId}` pour la course suivie, y compris en attente de paiement (`TERMINEE`) ; `GET /api/v1/rides/{rideId}/payments` si `paymentStatus` n'est pas nul. Une course `PAYEE` ou `ANNULEE` est affichée dans cet état, puis l'app se désabonne de sa destination |
   | App chauffeur | `GET /api/v1/driver/shifts/current`, `GET /api/v1/dispatch/offers/current`, `GET /api/v1/rides/{rideId}` pour la course en cours (`ACCEPTEE`, `SUR_PLACE` ou `EN_COURSE`, désignée par `Shift.currentRideId` depuis le contrat 3.23.0, y compris après un redémarrage de l'app ou du téléphone) ou en attente de paiement (`TERMINEE`, `mobilePaymentDeadlineAt` donne l'échéance ; en mode mobile, `null` signifie « sans échéance », délai d'attente jamais saisi à la fin de la course, et non « échéance dépassée » : la course n'est pas en retard et l'app n'affiche pas l'invitation de `PAYMENT_TIMEOUT`, contrat 3.14.0) ; `GET /api/v1/rides/{rideId}/payments` si `paymentStatus` n'est pas nul |
   | Back-office | `GET /api/v1/tracking/vehicles/positions/latest`, `GET /api/v1/alerts?status=OPEN&status=ACKNOWLEDGED`, `GET /api/v1/dispatch/unassigned-rides`, `GET /api/v1/payments/unpaid-rides`, liste des courses affichée |

6. **Fusion** : les réponses REST et les messages reçus pendant et après la resynchronisation sont fusionnés par la règle unique de la section 2 (`revision` pour les courses, y compris les messages du cycle de paiement ; `payment.revision` pour les paiements, y compris les paiements relus par `GET /api/v1/rides/{rideId}/payments` ; `recordedAt` pour les positions ; `messageId` pour les doublons). Une réponse REST qui porte une `revision` inférieure ou égale à celle d'un message déjà appliqué est ignorée, et inversement. Un message du cycle de paiement perdu pendant la coupure n'a pas à être rejoué : l'écran de paiement se reconstitue à partir de la course relue (section 3.4).
7. **Réabonnement, seconde étape (passager)** : une fois la fusion faite, le passager s'abonne à `/topic/rides/{rideId}/driver-position` seulement si l'état appliqué de la course est `ACCEPTEE`, `SUR_PLACE` ou `EN_COURSE`. Sinon il ne s'y abonne pas et affiche l'état reçu (course terminée, payée ou annulée). Si un `RIDE_STATUS_CHANGED` fait ensuite entrer la course dans ces statuts, il s'abonne à ce moment.
8. **Course terminée entre la relecture et l'abonnement** : si la course quitte ces statuts juste avant l'abonnement de l'étape 7, le serveur refuse l'abonnement et ferme la session (`ERROR` `message:FORBIDDEN`). Le client ne traite pas ce refus comme une perte d'autorisation de l'utilisateur : il reprend la reconnexion à l'étape 1, avec le délai croissant de l'étape 2 ; la relecture de l'étape 5 montre alors la course hors de ces statuts et l'étape 7 ne s'abonne pas. Après un nombre plafonné de refus consécutifs sur la même destination (valeur de configuration des applications), le client cesse de s'y abonner et suit la course par interrogation REST, comme lorsque le WebSocket est indisponible.

   **Back-office : plafond des courses refusées.** Ce second plafond est propre au back-office et distinct du précédent. Un refus fermant toute la session (section 4), le back-office abonne seule chaque destination qu'il n'a pas encore vue acceptée, à l'essai : elle est tenue pour acceptée après 3 s sans refus, et la suivante attend son tour. Le traitement d'un `FORBIDDEN` reçu dans une session ouverte est alors le suivant :

   - **Pendant l'essai** : le refus désigne la destination à l'essai. Elle seule n'est plus abonnée tant qu'une page la suit, et cette page passe en relecture REST ; la session reprend pour les autres destinations, avec le délai croissant de l'étape 2.
   - **Après l'essai** (refus tardif, réseau lent) : le refus n'est attribué à une destination `/topic/rides/{rideId}/status` que si elle est la dernière abonnée, sans autre abonnement parti depuis son acceptation, et si le plafond n'est pas atteint. Seule cette course passe alors en relecture REST ; le reste de la session reprend en direct, avec le même délai croissant. Sinon, le direct est fermé pour toute la session.
   - **Plafond** : `RIDE_REFUSALS_LIMIT = 5` courses distinctes dont l'abonnement à `/topic/rides/{rideId}/status` a été refusé, refus reçus pendant l'essai de 3 s compris, pendant la vie du service temps réel du back-office (le compte n'est remis à zéro que lorsque plus aucune page ne suit de destination et que la connexion est fermée). Le plafond atteint, un refus tardif n'est plus attribué à une course : retour à la fermeture globale du direct, sans nouvelle tentative tant que la page reste ouverte.
   - **Toujours traités pour toute la session**, jamais attribués à une course : le refus du `CONNECT`, `UNAUTHENTICATED` répété, `TOKEN_EXPIRED` et `ACCOUNT_DISABLED` (étape 3), `TABLET_REVOKED` et `TABLET_IDENTITY_REQUIRED`, un refus tardif d'une destination de flotte ou d'alertes, et tout refus qui ne peut pas être attribué avec certitude à une course (par exemple, un autre abonnement est parti depuis l'acceptation de la dernière course).

   Le plafond de l'étape 8 compte des refus **consécutifs sur une même destination** ; celui du back-office compte des **courses distinctes refusées**, chacune étant écartée dès son premier refus. Comme celui de l'étape 8, c'est une valeur technique des applications (configuration du client, pas une règle métier) : elle borne les reconnexions provoquées par des refus d'abonnement et n'a aucun effet sur les droits, le cœur refusant l'abonnement dans tous les cas (section 4).

9. **Actions en attente** : la reconnexion du WebSocket ne rejoue rien. Les actions mises en file sur l'appareil sont renvoyées par REST avec leur `Idempotency-Key` d'origine, indépendamment du WebSocket.

Si le WebSocket reste indisponible, les applications continuent à fonctionner en interrogeant les mêmes routes REST à intervalle régulier ; les notifications push et les SMS de secours couvrent les étapes clés (story L1-NOT-01).

## 6. Évolution

Les destinations et les formats de ce document font partie du contrat d'API v1. Leur évolution suit les règles de `docs/api/README.md` : ajout d'un type de message ou d'un champ sans rupture, toute suppression ou changement de sens par une nouvelle version et une pull request dédiée. L'historique des changements est tenu dans la section « Historique des versions » de `docs/api/README.md` (dernier changement de ce document : 3.33.0, sessions fermées à la suppression du compte passager, section 1).
