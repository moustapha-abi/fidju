# Frontières des modules et événements publics — lot 1

- Statut : proposé, à valider avec la story L0-02 (issue #20)
- Date : 23 octobre 2026
- Sources : `docs/conception/dossier-conception.md` (sections 4 à 6), ADR 0006, contrat `docs/api/openapi.yaml` 1.1.0 et `docs/api/websocket.md`, stories de `docs/backlog/lot-1.md`
- Décisions liées : [ADR 0014](../decisions/0014-gestion-etat-flutter.md), [ADR 0015](../decisions/0015-identifiants-et-fuseaux.md)

Ce document fixe, pour les dix modules Spring Modulith du cœur (`sn.fidju.<module>`), ce que chacun expose aux autres : son API publique, les événements qu'il publie et les modules dont il a le droit de dépendre. Il ne couvre que ce que les stories du lot 1 consomment réellement. Un événement sans consommateur au lot 1 n'est pas publié.

## 1. Règles communes

1. **API publique** : les types du paquet racine du module (`sn.fidju.ride`, …) sont son API ; tout sous-paquet est interne. Un module n'importe jamais le sous-paquet d'un autre ; `ApplicationModules.verify()` le contrôle en CI (ADR 0006).
2. **Dépendances sans cycle** : chaque module déclare ses dépendances autorisées (`@ApplicationModule(allowedDependencies = …)` dans `package-info.java`), conformément au tableau de la section 2. Écouter l'événement d'un module, c'est en dépendre.
3. **Besoin d'un module bas envers un module haut** : le module bas définit une interface fournisseur (SPI) dans son paquet racine ; le module haut l'implémente. Exemple : `driver` a besoin du nombre de courses d'un service, `ride` lui fournit par `ShiftRideStatistics`.
4. **Appel ou événement** :
   - **appel de l'API publique** quand l'appelant a besoin du résultat ou quand la règle doit tenir dans la même transaction (attribution d'une course, passage à `PAYEE`) ;
   - **événement** pour une réaction qui peut suivre (lancer l'attribution, envoyer une notification).
5. **Livraison des événements** : par défaut `@ApplicationModuleListener` (après validation de la transaction, asynchrone, enregistré dans le registre de publications de Spring Modulith en base, rejoué en cas d'échec). La seule exception est marquée « synchrone » (écouteur `@EventListener` exécuté dans la transaction de l'émetteur) dans les tableaux. Il n'existe pas d'événement « après validation, non enregistré » : Spring Modulith inscrit au registre de publications tout écouteur transactionnel (`@ApplicationModuleListener` comme `@TransactionalEventListener`). Une donnée qui ne doit pas entrer dans le registre (code SMS, position) ne passe donc **jamais** par un événement : elle passe par un appel direct ou par une SPI (règle 3), appelée après validation de la transaction si besoin (voir `VehiclePositionObserver`, section 3.4).
6. **Forme d'un événement** : `record` Java immuable, nom en anglais au passé (`RideStatusChanged`), identifiants UUID et `occurredAt` (`Instant`, UTC, ADR 0015). Pas de donnée personnelle superflue : ni numéro de téléphone, ni code SMS, ni nom. Le consommateur relit ce qu'il lui faut par l'API publique de l'émetteur.
7. **Consommateurs idempotents** : un événement peut être livré deux fois (rejeu du registre). Chaque consommateur se protège par une clé métier (par exemple `rideId` + `version` pour `RideStatusChanged`).
8. **Temps réel** : chaque module publie lui-même les messages STOMP de ses destinations (section 4), à partir de son propre état, par un composant technique partagé qui pose l'enveloppe (`type`, `messageId`, `sentAt`). Les messages STOMP ne sont pas des événements entre modules.
9. **Paquet technique partagé** `sn.fidju.shared` : générateur d'identifiants, horloge, type point WGS84, idempotence HTTP, enveloppe STOMP. Aucune règle métier.
10. **Fournisseurs externes** : chaque adaptateur vit dans le module qui l'utilise, derrière une interface de ce module, avec un faux fournisseur pour le développement, la recette et les tests.
    - Le cœur **refuse de démarrer** si un faux fournisseur de paiement (Wave) ou de SMS est actif sous le profil de production. Un test de démarrage le vérifie.
    - Le faux fournisseur SMS n'écrit **jamais** le code de connexion (journal, fichier, réponse) hors du poste de développement : en recette comme ailleurs, le code n'apparaît dans aucune sortie.
11. **Conservation du registre de publications** : les publications terminées sont supprimées dès leur complétion (mode de complétion par suppression de Spring Modulith, `spring.modulith.events.completion-mode=delete`) ; aucun historique des événements livrés n'est gardé en base. Les publications en échec restent au registre pour être rejouées et sont supervisées : toute publication en échec remonte dans la supervision d'exploitation. Seule la durée maximale de conservation d'une publication en échec reste à arbitrer (section 5, question 7).

## 2. Dépendances autorisées

`A → B` : A appelle l'API publique de B, écoute ses événements ou implémente une de ses SPI.

| Module | Dépend de | Fournisseurs externes |
| --- | --- | --- |
| `account` | aucun | Keycloak (administration) |
| `fleet` | aucun | aucun |
| `driver` | `account`, `fleet` | aucun |
| `tracking` | `account`, `fleet`, `driver` | OSRM |
| `pricing` | `tracking` | aucun |
| `ride` | `account`, `fleet`, `driver`, `tracking`, `pricing` | Nominatim ou Photon |
| `dispatch` | `ride`, `driver`, `tracking` | aucun |
| `payment` | `ride`, `driver` | Wave (Orange Money au lot 2) |
| `notification` | `account`, `ride`, `dispatch` | FCM, passerelle SMS |
| `safety` | `account`, `driver`, `ride`, `tracking`, `notification` | aucun |

```mermaid
flowchart BT
  account
  fleet
  driver --> account
  driver --> fleet
  tracking --> account
  tracking --> fleet
  tracking --> driver
  pricing --> tracking
  ride --> account
  ride --> fleet
  ride --> driver
  ride --> tracking
  ride --> pricing
  dispatch --> ride
  dispatch --> driver
  dispatch --> tracking
  payment --> ride
  payment --> driver
  notification --> account
  notification --> ride
  notification --> dispatch
  safety --> account
  safety --> driver
  safety --> ride
  safety --> tracking
  safety --> notification
```

Flux des événements publics du lot 1 (émetteur → consommateur, trait plein). Le trait pointillé n'est **pas** un événement : c'est l'appel par `tracking` de la SPI `VehiclePositionObserver`, implémentée par `ride`, après validation de la transaction (section 3.4) ; il n'entre pas dans le registre de publications.

```mermaid
flowchart LR
  account -- UserCreated --> driver
  tracking -.->|"SPI VehiclePositionObserver, appel après validation, pas un événement"| ride
  ride -- RideStatusChanged --> dispatch
  ride -- RideStatusChanged --> notification
  ride -- RidePaymentMethodChanged --> payment
  ride -- RideShareLinkSmsRequested --> notification
  dispatch -- DispatchOfferMade --> notification
```

## 3. Modules

### 3.1 `account` — comptes et identité

- **API publique** : `UserDirectory` (utilisateur par identifiant : téléphone, prénom, nom, langue, rôles, compte actif ; profil chauffeur saisi à la création : matricule et numéro de permis). La langue du profil (`User.language`) est la seule source de la langue des notifications.
- **SPI définies** :
  - `OtpSender` : envoi du code SMS de connexion, implémentée par `notification`. Le code passe par un appel direct, jamais par un événement, pour ne pas finir dans le registre de publications.
  - `AccountDeactivationGuard` : refus de désactiver un chauffeur en course (`409 RIDE_IN_PROGRESS`), implémentée par `driver`.
  - `PassengerRatingProvider` : note moyenne du passager, implémentée par `safety`.
- **Événements publiés** :

| Événement | Champs essentiels | Déclencheur | Consommateurs | Livraison |
| --- | --- | --- | --- | --- |
| `UserCreated` | `userId`, `roles`, `occurredAt` | `createUser`, ou premier `verifyOtp` d'un passager | `driver` : crée le profil chauffeur si le rôle `DRIVER` est présent | synchrone |

`UserCreated` ne porte pas le profil chauffeur (`DriverProfile` : matricule, numéro de permis) : le numéro de permis est une donnée personnelle directe. `driver` relit le profil par `UserDirectory`, dans la même transaction, à la réception de l'événement.

### 3.2 `fleet` — véhicules et tablettes

- **API publique** : `VehicleDirectory` (véhicule : statut, immatriculation, numéro de flotte, capacité ; tablette associée et véhicule d'une tablette).
- **Événements publiés** : aucun au lot 1. Le statut d'un véhicule est lu par `driver` à l'ouverture du service (`VEHICLE_NOT_AVAILABLE`).

### 3.3 `driver` — chauffeurs, services, caisse

- **API publique** :
  - `ShiftQueries` : service ouvert d'un chauffeur (identifiant, véhicule, début), services ouverts ;
  - `DriverAvailability` : disponibilité (`OFF_DUTY`, `AVAILABLE`, `ON_RIDE`) et course en cours ; chauffeurs disponibles avec leur véhicule ; `markOnRide(driverId, rideId)` et `markAvailable(driverId)`, appelées par `ride` dans la transaction de la transition ;
  - `DriverDirectory` : prénom, nom, matricule, numéro de contact.
- **SPI définies** : `ShiftRideStatistics` (courses d'un service par origine, courses sans paiement réussi), implémentée par `ride` ; `ShiftCollections` (espèces et mobile money encaissés d'un service, base du montant attendu de la remise de caisse), implémentée par `payment` ; `DriverRatingProvider` (note moyenne), implémentée par `safety`.
- **Implémente** : `AccountDeactivationGuard` (`account`).
- **Événements consommés** : `UserCreated`.
- **Événements publiés** : aucun au lot 1. Les modules qui ont besoin de l'état d'un service ou d'un chauffeur le lisent par l'API au moment voulu (rejet des positions hors service, tablette silencieuse, recherche de candidats).

### 3.4 `tracking` — positions, zones, alertes

- **API publique** :
  - `PositionQueries` : dernière position par véhicule, véhicules dans un rayon autour d'un point (PostGIS) ;
  - `ServiceZones` : appartenance d'un point à la zone de service ;
  - `RoutingService` : temps d'arrivée et distance d'itinéraire entre deux points (adaptateur OSRM et faux fournisseur), utilisé par `dispatch` et `ride` ;
  - `AlertRegistry` : création d'une alerte (dont `SAFETY` pour `safety`), statut d'une alerte, enregistrement de l'escalade par SMS.
- **SPI définies** :

| SPI | Données transmises | Déclencheur | Implémentée par | Appel |
| --- | --- | --- | --- | --- |
| `VehiclePositionObserver` | `VehiclePositionUpdate` : `vehicleId`, `shiftId`, `recordedAt`, `point`, `headingDegrees` | lot de positions reçu, point le plus récent s'il est plus récent que le dernier connu (même règle que `VEHICLE_POSITION`) | `ride` : `DRIVER_POSITION` et temps d'arrivée estimé | par `tracking`, **après validation** de la transaction qui enregistre le lot, **hors registre de publications** |

- **Événements publiés** : aucun au lot 1.

La transmission de la position à `ride` n'est **pas un événement** : un écouteur `@ApplicationModuleListener` ou `@TransactionalEventListener` serait inscrit au registre de publications, qui garderait en base une position de personne. Règles :

- `tracking` définit `VehiclePositionObserver` et le type `VehiclePositionUpdate` dans son paquet racine ; `ride` l'implémente. La dépendance reste `ride → tracking` (section 2) : aucun cycle.
- `tracking` appelle les implémentations depuis un `TransactionSynchronization.afterCommit` qu'il enregistre lui-même dans la transaction d'enregistrement du lot ; jamais par `ApplicationEventPublisher`, pour cette donnée, sous aucune forme.
- Un échec de `ride` est intercepté par `tracking` : il n'annule pas l'enregistrement du lot et n'est pas rejoué, la position suivante remplace la position perdue.
- **Pas de journalisation du point** : ni `tracking` ni `ride` ne journalisent `VehiclePositionUpdate` ni ses coordonnées, à aucun niveau, y compris dans les messages d'erreur. Le `toString` par défaut d'un `record` exposant la position, `VehiclePositionUpdate` le redéfinit pour ne montrer que `vehicleId` et `recordedAt`.
- **Tests exigés** : après l'enregistrement d'un lot de positions, aucune ligne n'est ajoutée au registre de publications de Spring Modulith ; l'implémentation de `ride` est appelée après validation, et pas en cas d'annulation de la transaction ; `toString` de `VehiclePositionUpdate` ne contient pas les coordonnées.

- Les alertes (`TABLET_SILENT`, `OUT_OF_ZONE`, `SAFETY`) ne font pas l'objet d'un événement public : aucun autre module ne réagit à leur création au lot 1 ; `safety` lit le statut de l'alerte quand le délai d'escalade expire.

### 3.5 `pricing` — tarif unique

- **API publique** : `FareQueries` (tarif en vigueur, ADR 0007) ; `PriceEstimates` (estimation valide ou expirée, montant, départ et arrivée), lue par `ride` à la création d'une course.
- **Événements publiés** : aucun au lot 1. Une modification de tarif est journalisée dans le module ; `ride` lit le tarif en vigueur à chaque création de course.

### 3.6 `ride` — courses et cycle de statuts

- **API publique** :
  - `RideQueries` : état d'une course (statut, origine, passager, chauffeur, véhicule, service, prix annoncé, mode et statut de paiement), course active d'un chauffeur ou d'un véhicule, contact et langue du client (pour `notification`) ;
  - `RideAssignment` : `assign(rideId, driverId, vehicleId, shiftId, actor)` (`RECHERCHE` ou `DISPATCH_OPERATEUR` → `ACCEPTEE`), `handOverToOperator(rideId)` (`RECHERCHE` → `DISPATCH_OPERATEUR`) ;
  - `RidePaymentUpdates` : `applyPaymentStatus(rideId, payment)` met à jour `paymentStatus` et la révision, fixe le prix final et passe la course `TERMINEE` à `PAYEE` sur un paiement réussi, dans la transaction de `payment` ;
  - `RideShareLinks` : destinataire et adresse d'un lien de partage à envoyer par SMS.
- **Implémente** : `ShiftRideStatistics` (`driver`), `VehiclePositionObserver` (`tracking`, appelée après validation, hors registre de publications).
- **Événements consommés** : aucun au lot 1.
- **Événements publiés** :

| Événement | Champs essentiels | Déclencheur | Consommateurs | Livraison |
| --- | --- | --- | --- | --- |
| `RideStatusChanged` | `rideId`, `version` (= `RideEvent.sequence`), `revision`, `origin`, `fromStatus`, `toStatus`, `actor` (`userId`, `role`, nul si système), `passengerId`, `driverId`, `vehicleId`, `shiftId`, `occurredAt` | chaque transition du cycle (section 6 du dossier), y compris la création | `dispatch`, `notification` | après validation, enregistré |
| `RidePaymentMethodChanged` | `rideId`, `revision`, `previousMethod`, `newMethod`, `actor`, `occurredAt` | `changeRidePaymentMethod` | `payment` : annule le paiement mobile `PENDING` | synchrone |
| `RideShareLinkSmsRequested` | `rideId`, `shareLinkId`, `occurredAt` | `createRideShareLink` avec `recipientPhone` | `notification` : envoie le lien par SMS | après validation, enregistré |

Un seul événement de statut, plutôt qu'un événement par transition : il reprend la ligne du journal des événements de course et le message `RIDE_STATUS_CHANGED`, et chaque consommateur filtre sur `toStatus`. Les changements hors statut (`RIDE_UPDATED`) n'ont pas de consommateur interne au lot 1.

### 3.7 `dispatch` — attribution

- **API publique** : aucune utilisée par un autre module au lot 1.
- **Événements consommés** : `RideStatusChanged` vers `RECHERCHE` (lance la recherche : candidats de `driver`, positions de `tracking`, classement par `RoutingService`) et vers `ANNULEE` (retire la proposition en attente).
- **Événements publiés** :

| Événement | Champs essentiels | Déclencheur | Consommateurs | Livraison |
| --- | --- | --- | --- | --- |
| `DispatchOfferMade` | `offerId`, `rideId`, `driverId`, `attempt`, `expiresAt`, `occurredAt` | nouvelle proposition au chauffeur | `notification` : push à la tablette | après validation, enregistré |

- Acceptation (`acceptDispatchOffer`), bascule faute de candidat et attribution manuelle (`assignRideManually`) passent par `RideAssignment`. Le push au chauffeur sur attribution manuelle découle de `RideStatusChanged` (`DISPATCH_OPERATEUR` → `ACCEPTEE`).

### 3.8 `payment` — encaissements

- **API publique** : aucune utilisée par un autre module au lot 1.
- **Implémente** : `ShiftCollections` (`driver`).
- **Événements consommés** : `RidePaymentMethodChanged`.
- **Événements publiés** : aucun au lot 1. La course est mise à jour par `RidePaymentUpdates` dans la même transaction que le paiement, car `recordCashPayment` et `completeRide` exigent le passage immédiat à `PAYEE`. Les notifications de Wave sont dédoublonnées par l'identifiant d'événement du fournisseur.
- **Webhooks Wave** : le traitement de `receiveWaveWebhook` suit la réserve B4 de [la revue du contrat](../conformite/revue-contrat-api-v1.md) : rapprochement de l'événement avec le paiement (identifiant de session, montant égal à `amountXof`, devise XOF), fenêtre d'horodatage contre le rejeu, unicité de l'identifiant d'événement garantie dans la transaction qui met à jour le paiement, et statut final d'un paiement jamais remplacé par un événement ultérieur.
- Adaptateur `MobileMoneyProvider` : Wave et faux fournisseur au lot 1 ; Orange Money au lot 2.

### 3.9 `safety` — alerte, notation, signalement

- **API publique** : aucune utilisée par un autre module au lot 1.
- **Implémente** : `PassengerRatingProvider` (`account`), `DriverRatingProvider` (`driver`).
- **Appels** : `RideQueries` (course active, personnes, véhicule), `AlertRegistry` (création de l'alerte `SAFETY`, statut à l'échéance, escalade enregistrée), `NotificationSender` (SMS d'escalade vers les numéros de `SafetySettings`).
- **Événements publiés** : aucun au lot 1.

### 3.10 `notification` — push et SMS

- **API publique** : `NotificationSender` (envoi d'un SMS à partir d'un gabarit, utilisé par `safety`).
- **Implémente** : `OtpSender` (`account`).
- **Événements consommés** :
  - `RideStatusChanged` : push au passager pour `ACCEPTEE`, `SUR_PLACE` et `TERMINEE`, SMS pour `ACCEPTEE` et `SUR_PLACE` si l'appareil n'est pas joignable (L1-NOT-01) ; SMS au client d'une course `OPERATEUR` (L1-RID-02) ; passager et chauffeur attribué informés sur `ANNULEE` (`cancelRide`) ; push au chauffeur sur `DISPATCH_OPERATEUR` → `ACCEPTEE` (`assignRideManually`) ;
  - `DispatchOfferMade` : push au chauffeur ;
  - `RideShareLinkSmsRequested` : SMS du lien de partage.
- Langue : profil de l'utilisateur (`UserDirectory`), ou `customerLanguage` de la course pour un client sans compte (`RideQueries`).
- **Événements publiés** : aucun au lot 1.
- Adaptateurs FCM et passerelle SMS, avec faux fournisseur en développement et en recette (L1-NOT-01).

## 4. Messages STOMP par module émetteur

| Type de message (`websocket.md`) | Destinations | Module émetteur |
| --- | --- | --- |
| `VEHICLE_POSITION` | `/topic/fleet/positions` | `tracking` |
| `ALERT_RAISED`, `ALERT_UPDATED` | `/topic/alerts` | `tracking` (y compris les alertes `SAFETY` créées pour `safety`) |
| `RIDE_STATUS_CHANGED`, `RIDE_UPDATED` | `/topic/fleet/rides`, `/topic/rides/{rideId}/status` | `ride` |
| `PAYMENT_STATUS_CHANGED` | `/topic/rides/{rideId}/status` | `ride`, à l'appel de `RidePaymentUpdates` (le message porte l'objet `Ride` et sa `revision`) |
| `DRIVER_POSITION` | `/topic/rides/{rideId}/driver-position` | `ride`, à l'appel de `VehiclePositionObserver` |
| `DISPATCH_OFFER`, `DISPATCH_OFFER_CLOSED`, `RIDE_ASSIGNED` | `/user/queue/dispatch/offers` | `dispatch` |

## 5. Questions ouvertes

1. **Paiement mobile en attente à l'annulation** : aucune source ne dit ce que devient un paiement Wave `PENDING` quand la course passe `ANNULEE`. Si une règle est fixée, `payment` consommera `RideStatusChanged`. Lié au moment du paiement mobile (question 1 de `docs/api/README.md`). Même question pour un **succès Wave tardif** : une notification de paiement réussi qui arrive après le passage de la course en espèces (`changeRidePaymentMethod`, `recordCashPayment`) ou après son annulation expose à un double encaissement ou à un encaissement sans course. Traitement (remboursement, rapprochement manuel, alerte) à décider par le product owner.
2. **SMS au client d'une course saisie par l'opérateur** : L1-RID-02 parle des « étapes clés » sans les énumérer ; L1-NOT-01 fixe push pour Acceptée, Sur place, Terminée et SMS pour Acceptée, Sur place. Liste des étapes envoyées par SMS à confirmer par le product owner.
3. **Push de proposition au chauffeur** : `websocket.md` (3.6) prévoit le push « si la tablette n'est pas connectée au WebSocket ». Le cœur ne suit pas la présence des sessions STOMP : push systématique ou suivi de présence, à trancher.
4. **Alerte « tablette silencieuse » ouverte à la fermeture du service** : fermée automatiquement ou laissée au gestionnaire ? Non écrit (L1-TRK-02 ne prévoit que le retour des positions).
5. **Circulation hors service** : aucun événement ni détecteur au lot 1 (question 12 de `docs/api/README.md`).
6. **Langue des SMS d'escalade de sécurité** : les destinataires sont des numéros configurés, sans profil ni langue.
7. **Durée de conservation des publications en échec** : le principe est fixé (section 1, règle 11 : publications terminées supprimées à la complétion, échecs supervisés). Reste la durée maximale pendant laquelle une publication en échec est gardée au registre avant purge. À arbitrer par le product owner avec la conformité, en même temps que la durée de conservation des positions (L0-H8).

## 6. Points à signaler

1. **Nombre de modules** : le dossier (section 3) décrit douze modules fonctionnels, dont neuf au lot 1 ; `CLAUDE.md` et `backend/README.md` fixent dix modules Spring Modulith. Ce document suit les dix modules techniques ; la correspondance entre les deux découpages n'est écrite nulle part.
2. **Propriétaire des zones** : `backend/README.md` attribue les zones à `pricing` (« Zones, tarifs, estimation ») ; le contrat les place dans `tracking`, et l'ADR 0007 supprime les zones tarifaires. Ce document suit le contrat ; le README reste à aligner par l'agent `backend`.
3. **Géofences et alertes** : le dossier (section 3) les range dans « Flotte et suivi » ; le contrat et `backend/README.md` les placent dans `tracking`, `fleet` ne gardant que véhicules et tablettes. Ce document suit le contrat.
4. **Langue** : le contrat porte la langue à la fois dans le profil (`User.language`, module `account`) et dans les préférences de notification (tag `notification`), en précisant que c'est « la langue du profil ». Ce document en fait une seule donnée, détenue par `account`.
5. **OSRM dans `tracking`** : le dossier cite OSRM pour l'attribution (`dispatch`), mais `ride` en a aussi besoin pour le temps d'arrivée affiché au passager. Placer l'adaptateur dans `dispatch` créerait un cycle (`dispatch` → `ride` → `dispatch`) ; il est donc proposé dans `tracking`.
