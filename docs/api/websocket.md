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
- **Tablette sans chauffeur connecté** : l'identité propre de la tablette (rôle `TABLET`, ADR 0010) ne sert qu'à envoyer les positions hors service par REST. Elle n'ouvre pas de session WebSocket : `CONNECT` avec un jeton `TABLET` reçoit `ERROR` (`message:FORBIDDEN`).
- **Fin de session du chauffeur** (ADR 0009) : après la fermeture du service, l'app chauffeur se déconnecte du WebSocket puis de Keycloak. Quand la session Keycloak expire, le renouvellement du jeton échoue ; l'app ferme le WebSocket et revient à l'écran de connexion.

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

Le serveur ne garantit pas l'ordre entre deux destinations différentes. Pour une course, l'ordre se reconstruit avec `version` (numéro du dernier événement de course, identique à `Ride.version` et `RideEvent.sequence`) : un `RIDE_STATUS_CHANGED` dont `version` est inférieure ou égale à celle déjà connue est ignoré (règle propre à `RIDE_UPDATED` en section 3.2).

## 3. Destinations

Récapitulatif :

| Destination | Pour qui | Types de messages |
| --- | --- | --- |
| `/topic/fleet/positions` | Back-office | `VEHICLE_POSITION` |
| `/topic/fleet/rides` | Back-office | `RIDE_STATUS_CHANGED`, `RIDE_UPDATED`, `PAYMENT_TIMEOUT` |
| `/topic/alerts` | Back-office | `ALERT_RAISED`, `ALERT_UPDATED` |
| `/topic/rides/{rideId}/status` | Passager de la course, chauffeur attribué, back-office | `RIDE_STATUS_CHANGED`, `RIDE_UPDATED`, `PAYMENT_AWAITED`, `PAYMENT_STATUS_CHANGED`, `PAYMENT_TIMEOUT`, `PAYMENT_RECEIVED` |
| `/topic/rides/{rideId}/driver-position` | Passager de la course, back-office | `DRIVER_POSITION` |
| `/user/queue/dispatch/offers` | Chauffeur destinataire | `DISPATCH_OFFER`, `DISPATCH_OFFER_CLOSED`, `RIDE_ASSIGNED` |
| `/topic/alerts/driver-records` | Gestionnaire de flotte, administrateur | `ALERT_RAISED`, `ALERT_UPDATED` (alertes `DRIVER_LICENSE_EXPIRING`) |

Rôles du back-office : `OPERATOR`, `FLEET_MANAGER`, `SUPPORT`, `ADMIN`.

### 3.1 `/topic/fleet/positions` — positions de la flotte

- **Abonnés autorisés** : `OPERATOR`, `FLEET_MANAGER`, `SUPPORT`, `ADMIN`.
- **Émission** : à chaque lot de positions reçu d'une tablette, un message par véhicule avec le point en service le plus récent du lot, seulement s'il est plus récent que la dernière position connue. Les points anciens renvoyés après une coupure réseau sont stockés mais pas diffusés comme position en direct.
- **Positions hors service** (ADR 0010) : jamais publiées sur cette destination. Elles servent uniquement à détecter la circulation hors service et n'apparaissent au back-office qu'à travers l'alerte `OFF_DUTY_MOVEMENT` (section 3.3).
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

### 3.2 `/topic/fleet/rides` — courses en direct pour le back-office

- **Abonnés autorisés** : `OPERATOR`, `FLEET_MANAGER`, `SUPPORT`, `ADMIN`.
- **Émission** : à chaque transition de statut de toute course (y compris création d'une course hélée et bascule en `DISPATCH_OPERATEUR`, qui alimente « Demandes sans chauffeur »), à chaque changement d'information hors statut (`RIDE_UPDATED`) et à l'échéance du délai d'attente d'un paiement mobile (`PAYMENT_TIMEOUT`, même format qu'en section 3.4).
- **Usage** : liste des courses, file des demandes sans chauffeur, apparition en direct des courses hélées, liste « Courses non payées » (ADR 0008). L'état initial se charge par `GET /api/v1/rides`, `GET /api/v1/dispatch/unassigned-rides` et `GET /api/v1/payments/unpaid-rides`. Une course entre dans la liste des courses non payées sur `RIDE_STATUS_CHANGED` vers `TERMINEE`, y est marquée en retard sur `PAYMENT_TIMEOUT` et en sort sur `RIDE_STATUS_CHANGED` vers `PAYEE`.

Type `RIDE_STATUS_CHANGED` (même format que sur `/topic/rides/{rideId}/status`) :

```json
{
  "type": "RIDE_STATUS_CHANGED",
  "messageId": "0192b6f4-9d31-7b55-82ef-6d3fa01b8e43",
  "sentAt": "2026-10-21T09:10:00Z",
  "data": {
    "rideId": "0192b6f0-4444-7000-8000-000000000004",
    "version": 1,
    "origin": "HELEE",
    "fromStatus": null,
    "toStatus": "EN_COURSE",
    "actor": { "userId": "0192b5a0-2222-7000-8000-000000000002", "role": "DRIVER" },
    "occurredAt": "2026-10-21T09:09:58Z",
    "ride": { "...": "objet Ride complet du contrat OpenAPI, vu par le back-office" }
  }
}
```

Type `RIDE_UPDATED` : même enveloppe, `data` contient `rideId`, `version`, `changes` (liste des champs modifiés parmi `dropoff`, `paymentMethod`, `pickupEtaSeconds`) et `ride` (objet `Ride` complet). Le prix annoncé (`announcedPriceXof`), la réduction (`discountXof`) et le montant dû (`amountDueXof`) sont fixés à la création de la course et ne changent jamais (ADR 0007, ADR 0012). Exemple : destination d'une course hélée renseignée par le chauffeur.

```json
{
  "type": "RIDE_UPDATED",
  "messageId": "0192b6f5-0a42-7c66-93f0-7e4fb12c9f54",
  "sentAt": "2026-10-21T09:16:20Z",
  "data": {
    "rideId": "0192b6f0-4444-7000-8000-000000000004",
    "version": 1,
    "changes": ["dropoff"],
    "ride": { "...": "objet Ride complet" }
  }
}
```

`version` n'augmente qu'avec une transition de statut (événement de course). Un `RIDE_UPDATED` porte la `version` courante de la course : le client l'applique si cette `version` est supérieure ou égale à celle qu'il connaît, et l'écarte seulement si elle est inférieure.

### 3.3 `/topic/alerts` — alertes pour le back-office

- **Abonnés autorisés** : `OPERATOR`, `FLEET_MANAGER`, `SUPPORT`, `ADMIN`.
- **Émission** : création d'une alerte (`ALERT_RAISED`) et tout changement de statut, de position ou d'escalade (`ALERT_UPDATED` : accusé de réception, fermeture automatique, SMS d'escalade envoyé, nouvelle position d'une circulation hors service).
- **Types publiés** : `TABLET_SILENT`, `OUT_OF_ZONE`, `OFF_DUTY_MOVEMENT`, `SAFETY`, `MAINTENANCE_DUE`, `OFF_SCHEDULE_SHIFT`. Les alertes `DRIVER_LICENSE_EXPIRING`, qui touchent au dossier chauffeur, passent uniquement par `/topic/alerts/driver-records` (section 3.7).
- **Usage** : bandeau d'alertes et signal sonore ou visuel du back-office. L'état initial se charge par `GET /api/v1/alerts?status=OPEN&status=ACKNOWLEDGED`.
- Une alerte de sécurité (`SAFETY`) doit être accusée par `POST /api/v1/alerts/{alertId}/acknowledge` ; la réception du message WebSocket ne vaut pas accusé de réception.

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

`data.alert` est l'objet `Alert` du contrat OpenAPI. Pour une alerte `TABLET_SILENT`, `position` est la dernière position connue et `raisedBy` vaut `null`.

**Circulation hors service** (`OFF_DUTY_MOVEMENT`, ADR 0010) : alerte créée par le serveur quand une position hors service, reçue pendant les heures d'ouverture, s'écarte du point de référence du véhicule de plus du seuil `offDutyMovementThresholdMeters` (règle complète dans la description du tag `tracking` du contrat). `driver` est le chauffeur du dernier service du véhicule, `shiftId` ce dernier service, `rideId` et `raisedBy` valent `null`. Tant que l'alerte est ouverte, chaque nouvelle position hors service du véhicule produit un `ALERT_UPDATED` avec `position` et `positionRecordedAt` à jour, sans nouvelle alerte ; l'ouverture d'un service sur le véhicule la ferme (`RESOLVED`).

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

**Entretien dû** (`MAINTENANCE_DUE`, L1-FLT-02) : `vehicle`, `maintenancePlanId`, `dueOdometerKm` et `dueDate` décrivent l'échéance ; `driver`, `position` et `rideId` valent `null`. Fermée (`RESOLVED`) à l'enregistrement de l'entretien ou à la désactivation du plan.

**Prise de service hors planning** (`OFF_SCHEDULE_SHIFT`, L1-DRV-04) : `vehicle`, `driver` et `shiftId` désignent le service ouvert sans créneau planifié correspondant. Elle se traite par accusé de réception.

Les valeurs des exemples (positions, heures) sont fictives.

### 3.4 `/topic/rides/{rideId}/status` — statut de la course

- **Abonnés autorisés** :
  - `PASSENGER` : uniquement le passager de la course ;
  - `DRIVER` : uniquement le chauffeur attribué à la course (il y apprend par exemple une annulation par le passager ou l'opérateur) ;
  - `OPERATOR`, `FLEET_MANAGER`, `SUPPORT` : toute course.
- **Émission** : chaque transition de statut (`RIDE_STATUS_CHANGED`), chaque changement hors statut (`RIDE_UPDATED`, notamment le temps d'arrivée estimé du chauffeur), et le cycle du paiement après la course (ADR 0008) : paiement attendu (`PAYMENT_AWAITED`), changement de statut d'une tentative de paiement (`PAYMENT_STATUS_CHANGED`), délai d'attente dépassé (`PAYMENT_TIMEOUT`), paiement reçu (`PAYMENT_RECEIVED`).
- **Usage** : écran « Suivi du chauffeur » (étapes Acceptée, Sur place, En course), écran de paiement de l'app passager, écran « Paiement Wave en attente » de la tablette avec le bouton « Encaisser en espèces », écran de course de la tablette. L'état initial se charge par `GET /api/v1/rides/{rideId}`.
- La vue `ride` envoyée respecte la minimisation du contrat : le passager ne reçoit le numéro de contact du chauffeur, et le chauffeur celui du passager, que de `ACCEPTEE` à `TERMINEE`. Le serveur publie donc une vue adaptée à chaque catégorie d'abonné.

Exemple `RIDE_STATUS_CHANGED` reçu par le passager :

```json
{
  "type": "RIDE_STATUS_CHANGED",
  "messageId": "0192b6f5-2c64-7e88-b512-9061d34eb176",
  "sentAt": "2026-10-21T09:05:31Z",
  "data": {
    "rideId": "0192b6f0-7777-7000-8000-000000000007",
    "version": 3,
    "origin": "APP",
    "fromStatus": "RECHERCHE",
    "toStatus": "ACCEPTEE",
    "actor": { "userId": "0192b5a0-2222-7000-8000-000000000002", "role": "DRIVER" },
    "occurredAt": "2026-10-21T09:05:30Z",
    "ride": {
      "id": "0192b6f0-7777-7000-8000-000000000007",
      "origin": "APP",
      "status": "ACCEPTEE",
      "version": 3,
      "driver": { "id": "0192b5a0-2222-7000-8000-000000000002", "firstName": "Prénom", "contactPhoneNumber": "+221770000001" },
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

Les valeurs de l'exemple (prix, durées) sont fictives. Une annulation porte `toStatus: "ANNULEE"` et `ride.cancellation` (auteur, motif, statut de départ).

#### Cycle du paiement après la course (ADR 0008)

Le mode choisi à la commande n'est qu'une intention : aucun message de paiement n'est émis avant `TERMINEE`. L'ordre des messages pour une course payée par Wave est le suivant :

| Étape | Messages | App passager | Tablette |
| --- | --- | --- | --- |
| Fin de course | `RIDE_STATUS_CHANGED` vers `TERMINEE`, puis `PAYMENT_AWAITED` | Écran « Payer » avec le montant dû | « Paiement Wave en attente », bouton « Encaisser en espèces » |
| Paiement initié par le passager | `PAYMENT_STATUS_CHANGED` (`PENDING`) | Ouverture de Wave | Attente |
| Échec ou abandon | `PAYMENT_STATUS_CHANGED` (`FAILED`, `CANCELLED` ou `EXPIRED`) | Réessayer ou payer en espèces | Bouton « Encaisser en espèces » mis en avant |
| Délai dépassé sans succès | `PAYMENT_TIMEOUT` | « Payez en espèces au chauffeur » | Invitation à encaisser en espèces |
| Succès (Wave ou espèces) | `PAYMENT_STATUS_CHANGED` (`SUCCEEDED`), `PAYMENT_RECEIVED`, puis `RIDE_STATUS_CHANGED` vers `PAYEE` | « Paiement reçu », accès au reçu | « Paiement reçu » |

Pour une course en espèces, seuls `PAYMENT_AWAITED` (la tablette affiche le bouton d'encaissement avec le montant dû) puis `PAYMENT_RECEIVED` sont émis, sans `PAYMENT_TIMEOUT`. Si le montant dû est nul, la course passe directement à `PAYEE`, sans message de paiement. Un message de paiement porte `rideVersion`, la `version` de la course au moment de l'émission : un client écarte un message de paiement dont `rideVersion` est inférieure à la `version` qu'il connaît.

Type `PAYMENT_AWAITED` :

```json
{
  "type": "PAYMENT_AWAITED",
  "messageId": "0192b6f5-3a01-7f11-8a22-a1b2c3d4e5f6",
  "sentAt": "2026-10-21T09:29:41Z",
  "data": {
    "rideId": "0192b6f0-7777-7000-8000-000000000007",
    "rideVersion": 6,
    "paymentMethod": "WAVE",
    "announcedPriceXof": 500,
    "discountXof": 0,
    "amountDueXof": 500,
    "deadlineAt": "2026-10-21T09:39:40Z"
  }
}
```

`deadlineAt` reprend `Ride.mobilePaymentDeadlineAt` (heure de fin de course plus le paramètre `mobilePaymentTimeoutSeconds`) ; il vaut `null` pour une course en espèces. La tablette affiche le temps restant d'après `deadlineAt`. Le bouton « Encaisser en espèces » reste disponible pendant toute l'attente : `POST /api/v1/payments/cash` annule le paiement mobile encore en attente.

Type `PAYMENT_TIMEOUT` :

```json
{
  "type": "PAYMENT_TIMEOUT",
  "messageId": "0192b6f5-3b02-7f22-8b33-b2c3d4e5f6a7",
  "sentAt": "2026-10-21T09:39:40Z",
  "data": {
    "rideId": "0192b6f0-7777-7000-8000-000000000007",
    "rideVersion": 6,
    "paymentMethod": "WAVE",
    "amountDueXof": 500,
    "deadlineAt": "2026-10-21T09:39:40Z",
    "lastPaymentStatus": "PENDING"
  }
}
```

`lastPaymentStatus` est le statut de la dernière tentative (`null` si le passager n'a rien initié). La course reste `TERMINEE` et figure dans la liste « Courses non payées » du back-office. Le passager peut encore payer par Wave tant que la course n'est pas `PAYEE`.

Type `PAYMENT_RECEIVED` :

```json
{
  "type": "PAYMENT_RECEIVED",
  "messageId": "0192b6f5-3c03-7f33-8c44-c3d4e5f6a7b8",
  "sentAt": "2026-10-21T09:31:12Z",
  "data": {
    "rideId": "0192b6f0-7777-7000-8000-000000000007",
    "rideVersion": 6,
    "paymentId": "0192b6f5-8888-7000-8000-000000000008",
    "method": "WAVE",
    "amountXof": 500,
    "receiptAvailable": true
  }
}
```

Le reçu se lit ensuite par `GET /api/v1/rides/{rideId}/receipt` (L1-PAY-04). La valeur 500 des exemples est le tarif initial de l'ADR 0007 ; les heures et le délai sont fictifs.

Type `PAYMENT_STATUS_CHANGED` :

```json
{
  "type": "PAYMENT_STATUS_CHANGED",
  "messageId": "0192b6f5-3d75-7f99-8623-a172e45fc287",
  "sentAt": "2026-10-21T09:31:12Z",
  "data": {
    "rideId": "0192b6f0-7777-7000-8000-000000000007",
    "payment": {
      "id": "0192b6f5-8888-7000-8000-000000000008",
      "rideId": "0192b6f0-7777-7000-8000-000000000007",
      "method": "WAVE",
      "status": "FAILED",
      "amountXof": 0,
      "providerReference": "référence-du-fournisseur",
      "failureReason": "Paiement refusé par le fournisseur",
      "createdAt": "2026-10-21T09:30:02Z",
      "completedAt": "2026-10-21T09:31:11Z"
    }
  }
}
```

`data.payment` est l'objet `Payment` du contrat, sans `checkoutUrl`. Sur `FAILED`, `CANCELLED` ou `EXPIRED`, l'app passager propose de réessayer ou de passer en espèces (`PUT /api/v1/rides/{rideId}/payment-method`), et la tablette met en avant le bouton « Encaisser en espèces ». Le passage de la course à `PAYEE` fait l'objet d'un `RIDE_STATUS_CHANGED` distinct, précédé de `PAYMENT_RECEIVED`.

### 3.5 `/topic/rides/{rideId}/driver-position` — position du chauffeur pour le passager

- **Abonnés autorisés** :
  - `PASSENGER` : uniquement le passager de la course, et seulement tant que la course est `ACCEPTEE`, `SUR_PLACE` ou `EN_COURSE` ;
  - `OPERATOR`, `FLEET_MANAGER`, `SUPPORT` : toute course.
- **Émission** : à chaque position reçue du véhicule attribué, pendant les statuts `ACCEPTEE`, `SUR_PLACE` et `EN_COURSE` uniquement. Aucune position n'est publiée avant l'acceptation ni après la fin de la course.
- **Fin** : quand la course quitte ces statuts, le serveur cesse de publier. Le client se désabonne de lui-même à réception de `RIDE_STATUS_CHANGED` vers `TERMINEE` ou `ANNULEE` ; tout nouvel abonnement du passager est alors refusé.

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

`pickupEtaSeconds` n'est renseigné que de `ACCEPTEE` à `SUR_PLACE`. Le passager ne reçoit ni la vitesse ni la précision ni l'identifiant du service. La page publique du lien de partage n'utilise pas le WebSocket : elle interroge `GET /api/v1/shared-rides/{shareToken}`.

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
    "assignedBy": { "userId": "0192b5a0-aaaa-7000-8000-00000000000a", "role": "OPERATOR" },
    "ride": { "...": "objet Ride complet, vu par le chauffeur" }
  }
}
```

### 3.7 `/topic/alerts/driver-records` — alertes du dossier chauffeur

- **Abonnés autorisés** : `FLEET_MANAGER`, `ADMIN`.
- **Émission** : `ALERT_RAISED` et `ALERT_UPDATED` des seules alertes `DRIVER_LICENSE_EXPIRING` (L1-DRV-03), même format qu'en section 3.3. L'alerte est créée quand la date d'expiration du permis entre dans le préavis `licenseExpiryNoticeDays` ; elle se ferme (`RESOLVED`) à l'enregistrement d'un permis dont l'expiration sort du préavis.
- **Contenu** : `driver`, `driverDocumentId` et `dueDate` (date d'expiration du permis) ; ni fichier, ni numéro de permis. `vehicle`, `position` et `rideId` valent `null`.
- **Pourquoi une destination à part** : le courtier en mémoire ne filtre pas un même sujet selon le rôle de l'abonné. Le dossier chauffeur est réservé au gestionnaire de flotte et à l'administrateur ; ses alertes passent donc par une destination réservée à ces rôles.

## 4. Règles d'autorisation

| Destination | `PASSENGER` | `DRIVER` | `OPERATOR` | `FLEET_MANAGER` | `SUPPORT` | `ADMIN` |
| --- | --- | --- | --- | --- | --- | --- |
| `/topic/fleet/positions` | non | non | oui | oui | oui | oui |
| `/topic/fleet/rides` | non | non | oui | oui | oui | oui |
| `/topic/alerts` | non | non | oui | oui | oui | oui |
| `/topic/alerts/driver-records` | non | non | non | oui | non | oui |
| `/topic/rides/{rideId}/status` | sa course | course attribuée | oui | oui | oui | non |
| `/topic/rides/{rideId}/driver-position` | sa course, de `ACCEPTEE` à `EN_COURSE` | non | oui | oui | oui | non |
| `/user/queue/dispatch/offers` | non | sa file | non | non | non | non |

Le rôle `TABLET` (identité de la tablette hors service) n'a accès à aucune destination.

- Le contrôle est fait **à chaque `SUBSCRIBE`** par un intercepteur du canal entrant, d'après les rôles du jeton et, pour les destinations d'une course, d'après la course en base (passager, chauffeur attribué, statut).
- Un abonnement refusé reçoit une trame `ERROR` (`message:FORBIDDEN`) et la session est fermée, conformément à STOMP. Une destination de course inconnue est traitée comme refusée, pour ne pas révéler l'existence de la course.
- Le serveur ne publie sur une destination de course qu'une vue conforme à la minimisation (section 8 du dossier) : jamais de numéro de téléphone hors de la période de course, jamais de position avant l'acceptation ni après la fin.
- L'accès du support aux trajets d'un passager est journalisé, y compris par abonnement WebSocket.
- Tout abonnement à une destination absente de ce document est refusé.

## 5. Reconnexion

Le courtier en mémoire ne conserve aucun message : un message émis pendant une coupure est perdu pour le client. La règle est donc **se reconnecter, se réabonner, puis resynchroniser par REST**.

1. **Détection** : perte de la connexion ou absence de battement de cœur du serveur.
2. **Nouvelle tentative** : délai croissant avec une part aléatoire, plafonné (valeurs de configuration des applications) ; tentative immédiate au retour du réseau signalé par le système.
3. **Jeton** : si le jeton d'accès a expiré ou va expirer, le renouveler auprès de Keycloak avant d'envoyer `CONNECT`. Sur `ERROR` `TOKEN_EXPIRED`, renouveler puis reconnecter ; sur `UNAUTHENTICATED` après renouvellement, renvoyer l'utilisateur à l'écran de connexion.
4. **Réabonnement** : le client se réabonne à toutes ses destinations ; le serveur ne garde aucun abonnement d'une session à l'autre.
5. **Resynchronisation**, après les abonnements pour ne rien manquer entre les deux :

   | Client | Appels REST après reconnexion |
   | --- | --- |
   | App passager | `GET /api/v1/rides/{rideId}` pour la course active ou en attente de paiement (`TERMINEE`) ; si elle est `PAYEE` ou `ANNULEE`, désabonnement |
   | App chauffeur | `GET /api/v1/driver/shifts/current`, `GET /api/v1/dispatch/offers/current`, `GET /api/v1/rides/{rideId}` pour la course en cours ou en attente de paiement (`mobilePaymentDeadlineAt` donne l'échéance) |
   | Back-office | `GET /api/v1/tracking/vehicles/positions/latest`, `GET /api/v1/alerts?status=OPEN&status=ACKNOWLEDGED`, `GET /api/v1/dispatch/unassigned-rides`, `GET /api/v1/payments/unpaid-rides`, liste des courses affichée |

6. **Fusion** : un message WebSocket reçu pendant la resynchronisation n'est appliqué que si sa `version` ou sa `rideVersion` (courses et paiements) ou son `recordedAt` (positions) est plus récent que l'état chargé, ou égal pour les messages de paiement. Les doublons sont écartés par `messageId`.
7. **Actions en attente** : la reconnexion du WebSocket ne rejoue rien. Les actions mises en file sur l'appareil sont renvoyées par REST avec leur `Idempotency-Key` d'origine, indépendamment du WebSocket.

Si le WebSocket reste indisponible, les applications continuent à fonctionner en interrogeant les mêmes routes REST à intervalle régulier ; les notifications push et les SMS de secours couvrent les étapes clés (story L1-NOT-01).

## 6. Évolution

Les destinations et les formats de ce document font partie du contrat d'API v1. Leur évolution suit les règles de `docs/api/README.md` : ajout d'un type de message ou d'un champ sans rupture, toute suppression ou changement de sens par une nouvelle version et une pull request dédiée.
