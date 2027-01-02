# Frontières des modules et événements publics — lot 1

- Statut : proposé, à valider avec la story L0-02 (issue #20)
- Date : 23 octobre 2026
- Sources : `docs/conception/dossier-conception.md` (sections 4 à 6), ADR 0006 et ADR 0009 à 0013, contrat `docs/api/openapi.yaml` 2.0.0 et `docs/api/websocket.md`, stories de `docs/backlog/lot-1.md`
- Décisions liées : [ADR 0014](../decisions/0014-gestion-etat-flutter.md), [ADR 0015](../decisions/0015-identifiants-et-fuseaux.md)

Ce document fixe, pour les dix modules Spring Modulith du cœur (`sn.fidju.<module>`), ce que chacun expose aux autres : son API publique, les événements qu'il publie et les modules dont il a le droit de dépendre. Il ne couvre que ce que les stories du lot 1 consomment réellement, y compris les stories P1 ajoutées par l'ADR 0013. Un événement sans consommateur au lot 1 n'est pas publié.

## 1. Règles communes

1. **API publique** : les types du paquet racine du module (`sn.fidju.ride`, …) sont son API ; tout sous-paquet est interne. Un module n'importe jamais le sous-paquet d'un autre ; `ApplicationModules.verify()` le contrôle en CI (ADR 0006).
2. **Dépendances sans cycle** : chaque module déclare ses dépendances autorisées (`@ApplicationModule(allowedDependencies = …)` dans `package-info.java`), conformément au tableau de la section 2. Écouter l'événement d'un module, c'est en dépendre.
3. **Besoin d'un module bas envers un module haut** : le module bas définit une interface fournisseur (SPI) dans son paquet racine ; le module haut l'implémente. Exemple : `driver` a besoin du nombre de courses d'un service, `ride` lui fournit par `ShiftRideStatistics`.
4. **Appel ou événement** :
   - **appel de l'API publique** quand l'appelant a besoin du résultat ou quand la règle doit tenir dans la même transaction (attribution d'une course, passage à `PAYEE`, relevé de kilométrage à la prise de service, recalcul de la remise de caisse) ;
   - **événement** pour une réaction qui peut suivre (lancer l'attribution, envoyer une notification, créer une alerte).
5. **Livraison des événements** : par défaut `@ApplicationModuleListener` (après validation de la transaction, asynchrone, enregistré dans le registre de publications de Spring Modulith en base, rejoué en cas d'échec). La seule exception est marquée « synchrone » (écouteur `@EventListener` exécuté dans la transaction de l'émetteur) dans les tableaux. Il n'existe pas d'événement « après validation, non enregistré » : Spring Modulith inscrit au registre de publications tout écouteur transactionnel (`@ApplicationModuleListener` comme `@TransactionalEventListener`). Une donnée qui ne doit pas entrer dans le registre (code SMS, position) ne passe donc **jamais** par un événement : elle passe par un appel direct ou par une SPI (règle 3), appelée après validation de la transaction si besoin (voir `VehiclePositionObserver`, section 3.4).
6. **Forme d'un événement** : `record` Java immuable, nom en anglais au passé (`RideStatusChanged`), identifiants UUID et `occurredAt` (`Instant`, UTC, ADR 0015). Pas de donnée personnelle superflue : ni numéro de téléphone, ni code SMS, ni nom, ni numéro ou date d'une pièce du dossier chauffeur. Le consommateur relit ce qu'il lui faut par l'API publique de l'émetteur.
7. **Consommateurs idempotents** : un événement peut être livré deux fois (rejeu du registre). Chaque consommateur se protège par une clé métier (par exemple `rideId` + `version` pour `RideStatusChanged`).
8. **Temps réel** : chaque module publie lui-même les messages STOMP de ses destinations (section 4), à partir de son propre état, par un composant technique partagé qui pose l'enveloppe (`type`, `messageId`, `sentAt`). Les messages STOMP ne sont pas des événements entre modules.
9. **Paquet technique partagé** `sn.fidju.shared` : générateur d'identifiants, horloge, fuseau métier (ADR 0015), type point WGS84, idempotence HTTP, enveloppe STOMP. Aucune règle métier.
10. **Fournisseurs externes** : chaque adaptateur vit dans le module qui l'utilise, derrière une interface de ce module, avec un faux fournisseur pour le développement, la recette et les tests.
    - Le cœur **refuse de démarrer** si un faux fournisseur de paiement (Wave, y compris pour les remboursements) ou de SMS est actif sous le profil de production. Un test de démarrage le vérifie.
    - Le faux fournisseur SMS n'écrit **jamais** le code de connexion (journal, fichier, réponse) hors du poste de développement : en recette comme ailleurs, le code n'apparaît dans aucune sortie.
11. **Conservation du registre de publications** : les publications terminées sont supprimées dès leur complétion (mode de complétion par suppression de Spring Modulith, `spring.modulith.events.completion-mode=delete`) ; aucun historique des événements livrés n'est gardé en base. Les publications en échec restent au registre pour être rejouées et sont supervisées : toute publication en échec remonte dans la supervision d'exploitation. Seule la durée maximale de conservation d'une publication en échec reste à arbitrer (section 5, question 5).
12. **Mots de passe** : le cœur ne voit jamais le mot de passe d'un chauffeur (ADR 0010) ; aucun module ne le reçoit, ne le transmet ni ne le journalise.

## 2. Dépendances autorisées

`A → B` : A appelle l'API publique de B, écoute ses événements ou implémente une de ses SPI.

| Module | Dépend de | Fournisseurs externes |
| --- | --- | --- |
| `account` | `fleet` | Keycloak (administration) |
| `fleet` | aucun | aucun |
| `driver` | `account`, `fleet` | aucun |
| `tracking` | `account`, `fleet`, `driver` | OSRM |
| `pricing` | `tracking` | aucun |
| `ride` | `account`, `fleet`, `driver`, `tracking`, `pricing` | Nominatim ou Photon |
| `dispatch` | `ride`, `driver`, `tracking` | aucun |
| `payment` | `ride`, `driver`, `tracking` | Wave, paiements et remboursements (Orange Money au lot 2) |
| `notification` | `account`, `ride`, `dispatch`, `payment` | FCM, passerelle SMS |
| `safety` | `account`, `driver`, `ride`, `tracking`, `notification` | aucun |

`notification → payment` est nouveau (reçu par SMS, L1-PAY-04). Il ne crée pas de cycle : `payment` ne dépend pas de `notification`.

`payment → tracking` est nouveau (contrat 3.44.0, L1-PAY-02, question 155 de `docs/api/README.md`, tranchée B) : `payment` ouvre et ferme ses alertes du support (`PAYMENT_RECONCILIATION_REQUIRED` et, sur le même chemin, `REFUND_UNCONFIRMED` du contrat 3.38.0, dont le chemin n'était pas encore écrit ici) par l'API publique `AlertRegistry` de `tracking`, comme `safety` pour `SAFETY` (section 3.4). Il ne crée pas de cycle : `tracking` ne dépend que de `account`, `fleet` et `driver`, dont aucun ne dépend de `payment`. Un événement publié par `payment` et écouté par `tracking` en créerait un (`tracking → payment → ride → tracking`) : l'appel direct est retenu.

`account → fleet` est nouveau (PR #183, ADR 0040, point 3) : la sécurité de `account` (`account.security`) lit la tablette d'un client émetteur par l'API publique `TabletDirectory` de `fleet` (section 3.1 et section 6, point 11). Il ne crée pas de cycle : `fleet` ne dépend d'aucun module du domaine (`allowedDependencies = "shared"`).

```mermaid
flowchart BT
  account --> fleet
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
  payment --> tracking
  notification --> account
  notification --> ride
  notification --> dispatch
  notification --> payment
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
  account -- PassengerAccountDeactivated --> notification
  account -- PassengerAccountDeactivated --> ride
  fleet -- TabletRevoked --> account
  fleet -- MaintenanceDueChanged --> tracking
  driver -- ShiftOpened --> tracking
  driver -- DriverLicenseExpiryChanged --> tracking
  tracking -.->|"SPI VehiclePositionObserver, appel après validation, pas un événement"| ride
  ride -- RideStatusChanged --> dispatch
  ride -- RideStatusChanged --> notification
  ride -- RideStatusChanged --> payment
  ride -- RidePaymentMethodChanged --> payment
  ride -- RideShareLinkSmsRequested --> notification
  dispatch -- DispatchOfferMade --> notification
  payment -- RideReceiptSmsRequested --> notification
  payment -- RefundSucceeded --> notification
```

## 3. Modules

### 3.1 `account` — comptes et identité

- **API publique** : `UserDirectory` (utilisateur par identifiant, ou plusieurs en une seule lecture pour les listes paginées : téléphone, prénom, nom, langue, rôles, compte actif ; profil chauffeur saisi à la création : matricule et numéro de permis). Le matricule est aussi le nom d'utilisateur Keycloak du chauffeur (ADR 0010) : `account` en garantit l'unicité (`EMPLOYEE_NUMBER_ALREADY_EXISTS`) et répercute sa modification dans Keycloak. La langue du profil (`User.language`) est la seule source de la langue des notifications.
- **SPI définies** :
  - `OtpSender` : envoi du code SMS de connexion, implémentée par `notification` (`SmsOtpSender`, interne). Deux méthodes :
    - `authorize(PhoneNumber)` : politique d'envoi des SMS réels (liste fermée de numéros, plafond quotidien, ADR 0062, décision 4). `account` l'appelle **avant** de créer le code : un refus n'en laisse aucun. Le plafond est décompté dès l'autorisation, même si l'envoi échoue ensuite ;
    - `sendLoginCode(PhoneNumber, LoginCode, Language)` : envoi du code, après `authorize`. La langue vaut `null` si l'app ne l'a pas précisée.

    `LoginCode` et `OtpSendException` appartiennent aussi à l'API publique de `account`. Un refus de la politique est traité comme un échec du fournisseur : même exception, même message, et la réponse ne dit pas lequel des deux motifs s'applique. Sur un échec de `sendLoginCode`, la demande de code est annulée. Le code n'est jamais écrit dans un journal, une exception ou une réponse ; le numéro n'est journalisé que masqué. Le code passe par un appel direct, jamais par un événement, pour ne pas finir dans le registre de publications. Le code SMS est réservé aux passagers (ADR 0010) : `account` n'appelle `OtpSender` que pour un numéro inconnu ou rattaché à un compte `PASSENGER`, et renvoie la même réponse dans tous les cas. Constat au 22 novembre 2026 : `OtpService` n'applique pas encore cette règle, il appelle `OtpSender` quel que soit le compte rattaché au numéro. Aucun module ne fait passer le mot de passe d'un chauffeur : la tablette s'authentifie directement auprès de Keycloak.
  - `AccountDeactivationGuard` : refus de désactiver un chauffeur en course (`409 RIDE_IN_PROGRESS`), implémentée par `driver`.
  - `PassengerRatingProvider` : note moyenne du passager, implémentée par `safety`.
  - `PassengerDeletionGuard` (L1-ACC-03, contrat 3.33.0) : course ouverte du passager qui fait refuser la suppression de son compte (`ACCOUNT_DELETION_RIDE_IN_PROGRESS`, `ACCOUNT_DELETION_RIDE_UNPAID` ; règle de la question 110 du README du contrat), implémentée par `ride`. Appelée dans la transaction qui enregistre la demande, comme `AccountDeactivationGuard`.
  - `PassengerDataEraser` (L1-ACC-03) : effacement, à l'échéance, des données d'un compte passager tenues par un autre module, appelé par la tâche planifiée de `account` avec le seul identifiant du compte. Implémentations : `ride` (courses détachées du compte, liens de partage), `safety` (notes, signalements et alertes selon la question 9 de L1-ACC-03), `notification` (jetons push et journal des envois). `payment` l'implémente seulement si la question 8 garde un lien entre une pièce comptable et le compte (dépendance `payment → account` à ajouter à la section 2 ce jour-là). Chaque implémentation est idempotente ; la demande ne passe `DATA_ERASED` que si toutes réussissent, sinon `FAILED` (étape `ERASURE`) et reprise. Un appel direct, pas un événement : `account` doit connaître l'issue de chaque module pour l'état de la demande.
  - `DriverOwnRatingProvider` (ADR 0033) : note du chauffeur pour son propre profil (`UserProfile.averageRating` du rôle `DRIVER`, `getMyProfile`), implémentée par `driver` (section 3.3). `account` ne dépend pas de `driver` : il ne peut lire la note que par cette SPI.
- **Identité `TABLET`** : ce n'est pas un utilisateur (ADR 0011). `account` ne la crée pas et ne publie rien pour elle ; le rattachement d'un jeton `TABLET` ou `DRIVER` à une tablette, d'après son client émetteur, relève de `fleet` (section 3.2, ADR 0040). `account` (`ClientRolePolicy` autorise `DRIVER` et `TABLET` pour un client de tablette, reconnu par `fidju.security.tablet-client-pattern`, et eux seuls tant que ce client n'est pas aussi listé dans `fidju.security.clients` : les rôles qui y sont configurés pour lui s'ajoutent, aucun contrôle au démarrage ne l'empêche ; `CallingTabletFilter` contrôle ensuite le flux, voir ci-dessous) admet `TABLET` du seul compte de service d'un client de tablette et `DRIVER` des seuls jetons d'utilisateur émis par un client de tablette, et refuse un jeton qui porte les deux (contrat 3.2.0, section « Sécurité et rôles »).
- **Contrôle de la tablette appelante** (ADR 0040, points 3 et 5 ; PR #183) : `account.security` (`CallingTabletFilter`), après l'authentification du jeton et avant le contrôle des rôles de la route (`x-roles`), contrôle tout jeton qui fait valoir `DRIVER` ou `TABLET`, dans cet ordre :
  1. **rôle selon le flux** : un jeton qui porte `DRIVER` et `TABLET`, `TABLET` d'un jeton d'utilisateur ou `DRIVER` du jeton d'un compte de service est refusé (`403 FORBIDDEN`). Le jeton du compte de service d'un client est reconnu par la seule revendication `client_id`, posée par Keycloak (portée `service_account`), égale au client émetteur (`azp`) ; jamais par un nom d'utilisateur ni par le préfixe `service-account-`. Le nom de la revendication est réglable (`fidju.security.service-account-client-claim`) dans une liste fermée qui ne contient que `client_id` : toute autre valeur empêche le démarrage ;
  2. **tablette identifiée** : la tablette est résolue par le client émetteur (`azp`, de la forme `fidju-tablette-<tabletId>`) en lisant `fleet.TabletDirectory` (section 3.2) ; client qui n'est pas un client de tablette ou tablette sans fiche : `403 TABLET_IDENTITY_REQUIRED` ;
  3. **tablette non révoquée** : `403 TABLET_REVOKED`, y compris pour un jeton émis avant la révocation.

  La fiche est relue dans `fleet` à chaque requête, sans cache. Une requête admise porte la tablette appelante (`shared.CallingTablet` : tablette, véhicule associé, heure d'association) ; les routes en déduisent le véhicule, jamais d'une donnée envoyée par l'app. `account` ne lit `fleet` que par son API publique (`TabletDirectory`, `TabletIdentity`), jamais par ses classes internes.
- **Événements consommés** : `TabletRevoked` (section 3.2). `account.security` (`TabletRevocationClosure`, `@ApplicationModuleListener`) ferme les sessions STOMP ouvertes avec un jeton du client de la tablette révoquée (`ERROR` avec `message:TABLET_REVOKED`, `docs/api/websocket.md`, section 1) ; consommateur idempotent par nature : une seconde livraison ne trouve plus de session ouverte pour cette tablette (issue #349).
- **Événements publiés** :

| Événement | Champs essentiels | Déclencheur | Consommateurs | Livraison |
| --- | --- | --- | --- | --- |
| `UserCreated` | `userId`, `roles`, `occurredAt` | `createUser`, ou premier `verifyOtp` d'un passager | `driver` : crée le profil chauffeur si le rôle `DRIVER` est présent | synchrone |
| `PassengerAccountDeactivated` | `userId`, `deletionRequestId`, `occurredAt` | demande de suppression enregistrée (`requestMyAccountDeletion`, `createAccountDeletionRequest`, L1-ACC-03, contrat 3.33.0) | `notification` : supprime les jetons push du compte et n'envoie plus rien à ce compte ; `ride` : arrête ses liens de partage actifs | après validation |

`UserCreated` ne porte pas le profil chauffeur (`DriverProfile` : matricule, numéro de permis) : le numéro de permis est une donnée personnelle directe. `driver` relit le profil par `UserDirectory`, dans la même transaction, à la réception de l'événement.

**Suppression du compte passager** (L1-ACC-03, contrat 3.33.0). `account` porte la demande, son état et la tâche planifiée d'effacement (ADR 0030, « Développement »). Dans la transaction qui enregistre la demande : contrôle `PassengerDeletionGuard`, compte inactif dans le cœur, demande enregistrée, publication de `PassengerAccountDeactivated` (règle 5 : la publication est inscrite au registre de Spring Modulith dans cette transaction, ses consommateurs `@ApplicationModuleListener` s'exécutent après la validation et sont rejoués en cas d'échec ; un arrêt après la validation ne perd donc pas l'événement). Après la validation : désactivation et révocation des sessions dans Keycloak (adaptateur d'administration de `account`, repris en cas d'échec), fermeture des sessions STOMP par `account.security` (comme `deactivateUser`). L'événement ne porte ni numéro ni nom (règle 6) ; ses consommateurs sont idempotents par `deletionRequestId`. À l'échéance : appels `PassengerDataEraser`, puis suppression du profil et du compte Keycloak par `account`. La demande est gardée sans numéro ni nom, mais elle ne sert pas de liste de rejeu après une restauration (registre, T10) : une restauration de la base la ramène aussi à l'état de la sauvegarde. La liste de rejeu doit survivre à la restauration, donc être tenue hors de la base restaurée ; sa forme est à décider (question 119 du README du contrat, architecte et `devops`).

### 3.2 `fleet` — véhicules, tablettes, kilométrage, entretien

- **API publique** :
  - `FleetService` et ses types de lecture (`Vehicle`, `Tablet`, `FleetPage`) : véhicule (statut `ACTIVE`, `MAINTENANCE` ou `RETIRED`, immatriculation, numéro de flotte, capacité), seul ou en liste ; tablette associée (`Vehicle.tabletId`) et véhicule d'une tablette (`Tablet.vehicleId`) ; verrou de la ligne du véhicule pour l'ouverture d'un service (`lockVehicle`, dans la transaction de l'appelant). Lu par `driver`, `ride` et `tracking` ;
  - `TabletDirectory` et son type `TabletIdentity` : **tablette d'un client émetteur** (ADR 0040, point 3). `findByClientId` prend l'identifiant du client Keycloak qui a émis le jeton (`azp`, de la forme `fidju-tablette-<tabletId>`, `<tabletId>` en forme canonique : UUID en minuscules) et rend la fiche `Tablet` correspondante : identifiant, véhicule associé et heure d'association (`associatedAt`, tous deux vides pour une tablette libre), heure de révocation (`revokedAt`, renseignée si la tablette est révoquée) ; résultat vide pour un client qui n'est pas un client de tablette, un identifiant mal formé ou une tablette sans fiche. Aucune donnée envoyée par l'app n'entre dans la résolution. La fiche est relue en base à chaque appel, sans cache, pour que la révocation soit immédiate. Lue par `account.security` à chaque requête `DRIVER` ou `TABLET` (section 3.1). La révocation elle-même (`revokeTablet`) est interne au module et journalisée ; le rattachement par le client ne demande aucune colonne, seule `revoked_at` s'ajoute à la fiche (ADR 0040, point 3). Fermeture des sessions WebSocket d'une tablette révoquée : événement `TabletRevoked` consommé par `account` (tableau ci-dessous et section 6, point 11) ;
  - `OdometerReadingService` (L1-FLT-02) : dernier relevé valide du véhicule (`lastValidOdometerKm`), sur lequel `driver` fonde le refus `ODOMETER_INVALID` ; enregistrement d'un relevé de prise ou de fin de service (`recordShiftReading`), appelé par `driver` dans la transaction de `openShift`, `closeShift` et `closeShiftByManager` (auteur du relevé : le gestionnaire), sous le verrou du véhicule. `driver` garde le kilométrage de prise et de fin sur le service ; une correction d'un de ces relevés (`correctOdometerReading`) lui est reportée par la SPI `ShiftOdometerCorrections` ;
  - `MaintenancePlanService` : lecture des plans d'entretien, dont les libellés de plusieurs plans en une lecture (`planLabels`), lue par `tracking` pour `Alert.maintenancePlanLabel`.
- **SPI définies** :
  - `VehicleShiftGuard` (service ouvert sur un véhicule, pour refuser le passage à `MAINTENANCE` ou `RETIRED` par `409 VEHICLE_IN_SHIFT`), implémentée par `driver`. L'ouverture d'un service et le changement de statut du véhicule verrouillent la même ligne de véhicule (`FleetService.lockVehicle`), pour qu'un service ne s'ouvre pas sur un véhicule qui passe en entretien ;
  - `ShiftOdometerCorrections` : report sur le service d'une correction de son relevé de prise ou de fin, appelé dans la transaction de la correction, implémentée par `driver`. `driver` refuse une valeur qui mettrait la fin du service sous son début (`422 ODOMETER_INVALID`).
- **Événements publiés** :

| Événement | Champs essentiels | Déclencheur | Consommateurs | Livraison |
| --- | --- | --- | --- | --- |
| `TabletRevoked` | `tabletId`, `occurredAt` | première révocation d'une tablette (`revokeTablet`, ADR 0040, point 9) ; une tablette déjà révoquée n'en publie pas de nouveau, une révocation refusée ou annulée n'en livre aucun | `account` : ferme les sessions STOMP de la tablette (`TABLET_REVOKED`), écouteur `@ApplicationModuleListener` | après validation, enregistré |
| `MaintenanceDueChanged` | `maintenancePlanId`, `vehicleId`, `dueStatus`, `occurredAt` | réévaluation d'une échéance d'entretien : relevé de kilométrage (y compris de prise ou de fin de service et de correction), entretien enregistré, plan modifié ou désactivé, passage d'une date d'échéance (jour du fuseau `Africa/Dakar`, ADR 0015) | `tracking` : crée l'alerte `MAINTENANCE_DUE` à l'entrée dans le préavis, la ferme à sa sortie | après validation, enregistré |

`tracking` relit l'échéance (`dueOdometerKm`, `dueDate`) par une lecture du plan dans `fleet`, recopiée dans l'alerte à son ouverture. La nature de l'entretien (`label`, rendue dans `Alert.maintenancePlanLabel` depuis le contrat 3.6.0) n'est pas recopiée : `tracking` la lit dans `fleet`, par son API publique, à chaque rendu de l'alerte. Le registre des alertes vit dans `tracking`, qui dépend de `fleet` : `fleet` ne peut donc pas l'appeler sans cycle, d'où l'événement.

### 3.3 `driver` — chauffeurs, services, caisse, dossier, planning

- **API publique** :
  - `ShiftQueries` : service ouvert d'un chauffeur (identifiant, véhicule, début), services ouverts ; service d'un véhicule à un instant donné (classement des positions par `tracking`) ; dernier service fermé d'un véhicule (chauffeur, heure de fermeture), pour le point de référence et le chauffeur de l'alerte `OFF_DUTY_MOVEMENT` ;
  - `DriverAvailability` : disponibilité (`OFF_DUTY`, `AVAILABLE`, `ON_RIDE`) et course en cours ; chauffeurs disponibles avec leur véhicule, limités aux véhicules `ACTIVE` (L1-FLT-02) ; `markOnRide(driverId, rideId)` et `markAvailable(driverId)`, appelées par `ride` dans la transaction de la transition ;
  - `DriverDirectory` : prénom, nom, matricule, numéro de contact ;
  - `CashHandovers` (ADR 0012) : appelée par `payment` dans la transaction de `recordCashPayment` ; refuse l'encaissement si la remise du service est validée (`409 CASH_HANDOVER_ALREADY_VALIDATED`), sinon recalcule son montant attendu ; la remise est verrouillée pendant l'opération, comme pendant `validateCashHandover` ;
  - `DriverLicenseStatus` (L1-DRV-03) : date d'expiration d'un permis, et rien d'autre du dossier, pour l'alerte `DRIVER_LICENSE_EXPIRING` ;
  - `DriverPublicRating` (ADR 0033) : note moyenne d'un chauffeur montrée au passager, ou valeur vide sous le seuil. Lue par `ride` pour la seule vue du passager d'une course `ACCEPTEE`, `SUR_PLACE` ou `EN_COURSE` (`DriverSummary.averageRating`). Elle ne renvoie ni le nombre de notes, ni les notes, ni les commentaires. Règle de calcul ci-dessous (« Note du chauffeur »).
- **SPI définies** :
  - `ShiftRideStatistics` (courses d'un service par origine, courses annulées, courses `TERMINEE` sans paiement réussi), implémentée par `ride` ;
  - `ShiftCollections` (ADR 0012), implémentée par `payment` : pour un service, nombre de courses payées en espèces, somme de leurs montants dus (`amountDueXof`, prix annoncé moins la réduction promotionnelle), somme des montants déclarés par le chauffeur à l'encaissement, total des paiements mobiles réussis. C'est la base de `CashHandover.expectedAmountXof`, `declaredAmountXof` et du récapitulatif de service ;
  - `DriverRatingProvider`, implémentée par `safety` : pour un chauffeur et une fenêtre `[début, fin[` fournie par `driver`, le **nombre** `n` de notes reçues des passagers et enregistrées dans la fenêtre, et leur **somme** `s`, deux entiers (`long`). Ni moyenne, ni note individuelle, ni commentaire, ni auteur. Seul `driver` applique le seuil et l'arrondi (ADR 0033).
- **Implémente** : `AccountDeactivationGuard` (`account`), `VehicleShiftGuard` (`fleet`), `DriverOwnRatingProvider` (`account`).
- **Note du chauffeur** (ADR 0033, arbitrages du 31 octobre 2026) : une seule règle, interne à `driver`, sert trois lectures. Rien n'est enregistré, ni par course, ni par nuit : chaque lecture appelle `DriverRatingProvider` et recalcule la valeur.
  - **Calcul** : `driver` lit `n` et `s` sur la fenêtre ; si `n` est inférieur au seuil (5), la valeur est vide ; sinon la note vaut `(20 * s + n) / (2 * n)` dixièmes, en division entière sur des `long` (pour des valeurs positives, la division entière de Java arrondit vers le bas : c'est la moyenne arrondie au dixième le plus proche, la moitié vers le haut). La valeur JSON est produite à partir des dixièmes (par exemple `BigDecimal.valueOf(dixiemes, 1)`, qui donne `4.4` ou `5.0`), jamais d'une moyenne en `double`. Exemples de test : 87 pour 20 notes donnent 44 (4,4) ; 93 pour 20 donnent 47 (4,7) ; 38 pour 8 donnent 48 (4,8) ; 25 pour 5 donnent 50 (5,0) ; 4 notes donnent une valeur vide.
  - **Vue du passager** (`DriverPublicRating`, lue par `ride`) : fenêtre des 12 mois glissants qui précèdent l'instant de lecture, par l'horloge partagée (ADR 0015).
  - **Vue du back-office** (`listDrivers`, servie par `driver`) : même fenêtre que le passager. Le champ n'est calculé et écrit que si l'appelant a le rôle `FLEET_MANAGER` ou `ADMIN` ; pour `OPERATOR` et `SUPPORT`, `driver` n'appelle pas `DriverRatingProvider` et le champ est absent. `dispatch` ne lit jamais la note : elle n'entre ni dans l'attribution automatique ni dans l'attribution manuelle.
  - **Vue du chauffeur** (`DriverOwnRatingProvider`, lue par `account` pour `getMyProfile`) : **recalcul nocturne**. La fenêtre est close au dernier passage de minuit (00 h 00, fuseau métier `Africa/Dakar`, ADR 0015) et couvre les 12 mois qui le précèdent. Toutes les lectures d'une même journée portent donc sur la même fenêtre et donnent la même valeur ; une note reçue dans la journée ne compte qu'à partir de la nuit suivante. Ce recalcul ne demande ni tâche planifiée ni table : la fin de fenêtre suffit. Il tient parce que les notes sont horodatées par le serveur à leur réception et que la purge n'enlève que des notes sorties de la fenêtre (section 3.9).
  - **Configuration** : fenêtre (12 mois), seuil (5 notes) et heure de coupure (minuit) sont des valeurs de configuration du serveur fixées par l'ADR 0033, pas des paramètres d'administration. Le cœur refuse de démarrer si le seuil est inférieur à 1 ou si la fenêtre dépasse la durée de conservation des notes (`safety`). Un test de démarrage le vérifie.
- **Remise de caisse** (ADR 0012) : créée par `driver` dans la transaction de `closeShift` ou de `closeShiftByManager`, une par service fermé, même à montant attendu nul. Ni le chauffeur ni le gestionnaire ne la créent à la main.
- **Fermeture par le gestionnaire** (ADR 0021, contrat 3.27.0, `closeShiftByManager`) : interne à `driver`, même chemin que `closeShift` (verrou du véhicule puis du service, refus, relevé, remise), sans le contrôle de la tablette appelante. Aucun événement publié, comme `closeShift` : les autres modules relisent l'état du service.
  - **Modèle** : deux colonnes sur le service, écrites dans la transaction de la fermeture. `closed_by_role` (`DRIVER` ou `FLEET_MANAGER`, vide si le service est ouvert ; `DRIVER` pour les services déjà fermés) alimente `Shift.closedByRole`. `closed_by_user_id` (`sub` du gestionnaire, vide pour une fermeture par le chauffeur) n'est pas rendu par les lectures du service. Avec l'identifiant du service et son heure de fin, elles forment le journal de la fermeture. Migration Flyway à écrire par l'agent `backend`.
  - **Conservation** : celle du service, qui n'est pas décidée (registre des traitements, T4, issue #25). `closed_by_user_id` est une donnée personnelle du gestionnaire : à inscrire au registre avec sa durée.
- **Trace d'accès aux encaissements d'une remise** (décisions écrites du product owner titulaire du 6 novembre 2026, issue #208 ; contrat 3.5.1, `listCashHandoverPayments`) : interne à `driver`, qui sert la route ; aucun événement publié, aucune API publique, aucune route de lecture au lot 1.
  - **Table** `cash_handover_access_traces` (schéma `fidju`) : `id` (UUID), `cash_handover_id` (remise consultée), `accessed_by_user_id` (`sub` du jeton de l'appelant, identifiant Keycloak), `accessed_at` (`timestamptz`, heure du cœur, UTC). Aucune colonne pour le rôle, le motif d'écart, un montant, un paiement, une course ou le curseur (minimisation ; même contenu que la trace de `getUser`, ADR 0041, point 7). Migration Flyway à écrire par l'agent `backend`.
  - **Écriture** : une ligne par réponse `200`, chaque page lue comprise (ADR 0048, Q43 = A) ; aucune ligne pour une requête refusée (`400`, `401`, `403`, `404`). Si l'écriture échoue, la lecture échoue par une erreur serveur sans rendre d'encaissement (ADR 0048, Q42 = A).
  - **Droits** : trace en ajout seul. Dans `afterMigrate.sql`, `fidju_app` perd `UPDATE` et `TRUNCATE` sur `cash_handover_access_traces`, comme pour `planned_shift_changes` et `keycloak_admin_calls` ; il garde `INSERT` pour écrire la trace et `DELETE`, qui ne sert qu'à la purge. Suite du durcissement des droits : issue #216.
  - **Conservation et purge** : 3 mois après `accessed_at` (`P3M`). Purge sur le modèle de `PlannedShiftJournalPurge` : tâche planifiée du module, qui supprime les lignes dont `accessed_at` est antérieur à l'heure du cœur moins la durée de conservation et ne journalise que leur nombre ; durée en propriété de configuration (valeur par défaut `P3M`), une valeur nulle ou négative empêche le cœur de démarrer.
- **Dossier chauffeur** (L1-DRV-03) et **planning** (L1-DRV-04) : internes au module. Aucun autre module ne lit les pièces ni leurs fichiers ; seule la date d'expiration du permis sort, par `DriverLicenseStatus`.
- **Événements consommés** : `UserCreated`.
- **Événements publiés** :

| Événement | Champs essentiels | Déclencheur | Consommateurs | Livraison |
| --- | --- | --- | --- | --- |
| `ShiftOpened` | `shiftId`, `driverId`, `vehicleId`, `plannedShiftId`, `offSchedule`, `occurredAt` | `openShift` | `tracking` : crée l'alerte `OFF_SCHEDULE_SHIFT` si `offSchedule` (L1-DRV-04) ; ferme l'alerte `OFF_DUTY_MOVEMENT` ouverte du véhicule (ADR 0011) | après validation, enregistré |
| `DriverLicenseExpiryChanged` | `driverId`, `driverDocumentId`, `inNotice`, `occurredAt` | enregistrement ou modification d'un permis, passage du préavis `licenseExpiryNoticeDays` (jour du fuseau `Africa/Dakar`) | `tracking` : crée l'alerte `DRIVER_LICENSE_EXPIRING`, ou la ferme quand le permis sort du préavis | après validation, enregistré |

Ni le numéro du permis ni sa date d'expiration ne figurent dans `DriverLicenseExpiryChanged` : `tracking` relit la date par `DriverLicenseStatus`. Les autres modules lisent l'état d'un service ou d'un chauffeur par l'API au moment voulu (classement des positions, tablette silencieuse, recherche de candidats).

### 3.4 `tracking` — positions, zones, alertes

- **API publique** :
  - `PositionQueries` : dernière position **en service** par véhicule, véhicules dans un rayon autour d'un point (PostGIS) ; les positions hors service n'en sortent jamais (ADR 0011) ;
  - `ServiceZones` : appartenance d'un point à la zone de service ;
  - `RoutingService` : temps d'arrivée et distance d'itinéraire entre deux points (adaptateur OSRM et faux fournisseur), utilisé par `dispatch` et `ride` ;
  - `AlertRegistry` : création d'une alerte (dont `SAFETY` pour `safety`, et `REFUND_UNCONFIRMED` et `PAYMENT_RECONCILIATION_REQUIRED` pour `payment`, contrats 3.38.0 et 3.44.0), fermeture de `REFUND_UNCONFIRMED` à la demande de `payment`, statut d'une alerte, enregistrement de l'escalade par SMS.
- **SPI définies** :

| SPI | Données transmises | Déclencheur | Implémentée par | Appel |
| --- | --- | --- | --- | --- |
| `VehiclePositionObserver` | `VehiclePositionUpdate` : `vehicleId`, `shiftId`, `recordedAt`, `point`, `headingDegrees` | lot de positions reçu, point **en service** le plus récent s'il est plus récent que le dernier connu (même règle que `VEHICLE_POSITION`) | `ride` : `DRIVER_POSITION` et temps d'arrivée estimé | par `tracking`, **après validation** de la transaction qui enregistre le lot, **hors registre de publications** |

- **Événements consommés** : `MaintenanceDueChanged`, `ShiftOpened`, `DriverLicenseExpiryChanged`.
- **Événements publiés** : aucun au lot 1.

La transmission de la position à `ride` n'est **pas un événement** : un écouteur `@ApplicationModuleListener` ou `@TransactionalEventListener` serait inscrit au registre de publications, qui garderait en base une position de personne. Règles :

- `tracking` définit `VehiclePositionObserver` et le type `VehiclePositionUpdate` dans son paquet racine ; `ride` l'implémente. La dépendance reste `ride → tracking` (section 2) : aucun cycle.
- `tracking` appelle les implémentations depuis un `TransactionSynchronization.afterCommit` qu'il enregistre lui-même dans la transaction d'enregistrement du lot ; jamais par `ApplicationEventPublisher`, pour cette donnée, sous aucune forme.
- **Seuls les points en service** sont transmis (`shiftId` non nul), qu'ils arrivent sous un jeton `DRIVER` ou sous un jeton `TABLET` rattaché par le serveur à un service du véhicule. Un point hors service n'est jamais transmis à `ride` ni à aucun autre module.
- Un échec de `ride` est intercepté par `tracking` : il n'annule pas l'enregistrement du lot et n'est pas rejoué, la position suivante remplace la position perdue.
- **Pas de journalisation du point** : ni `tracking` ni `ride` ne journalisent `VehiclePositionUpdate` ni ses coordonnées, à aucun niveau, y compris dans les messages d'erreur. Le `toString` par défaut d'un `record` exposant la position, `VehiclePositionUpdate` le redéfinit pour ne montrer que `vehicleId` et `recordedAt`.
- **Tests exigés** : après l'enregistrement d'un lot de positions, aucune ligne n'est ajoutée au registre de publications de Spring Modulith ; l'implémentation de `ride` est appelée après validation, et pas en cas d'annulation de la transaction ; un lot qui ne contient que des points hors service ne l'appelle pas ; `toString` de `VehiclePositionUpdate` ne contient pas les coordonnées.

**Positions hors service** (ADR 0011) : traitées entièrement dans `tracking`, sans événement ni SPI.

- **Classement** : chaque point d'un lot `TABLET` est rattaché au service du véhicule ouvert à son heure de mesure (`ShiftQueries`), ou classé hors service s'il tombe dans les heures d'ouverture, ou rejeté (`OUTSIDE_OPERATING_HOURS`) et non conservé. Les heures d'ouverture sont évaluées dans le fuseau `Africa/Dakar` (ADR 0015). La tablette et son véhicule sont lus dans la tablette appelante (`shared.CallingTablet`), posée sur la requête par `account.security` après son contrôle (section 3.1), jamais d'une donnée envoyée par l'app.
- **Détection de la circulation hors service** : règle du tag `tracking` du contrat. Le point de référence et le chauffeur du dernier service viennent de `ShiftQueries` ; le seuil et les heures d'ouverture, de `TrackingSettings`. Une seule alerte `OFF_DUTY_MOVEMENT` ouverte par véhicule ; elle est fermée à la réception de `ShiftOpened`.
- **Minimisation** : un point hors service n'alimente ni `VEHICLE_POSITION`, ni `PositionQueries`, ni `VehiclePositionObserver`. Il n'est visible qu'à travers l'alerte `OFF_DUTY_MOVEMENT`, publiée sur la seule destination `/topic/alerts/driver-activity` (section 4).

**Alertes** : `tracking` tient le registre de toutes les alertes, y compris celles dont la règle appartient à un autre module (`MAINTENANCE_DUE` pour `fleet`, `DRIVER_LICENSE_EXPIRING` et `OFF_SCHEDULE_SHIFT` pour `driver`, `SAFETY` pour `safety`, `REFUND_UNCONFIRMED` et `PAYMENT_RECONCILIATION_REQUIRED` pour `payment`). Il choisit la destination STOMP d'après le type (section 4) et filtre `listAlerts` et `getAlert` par rôle. Aucune alerte ne fait l'objet d'un événement public : aucun autre module ne réagit à leur création au lot 1 ; `safety` lit le statut de l'alerte quand le délai d'escalade expire.
- **Actions gardées sur un téléphone** (ADR 0014, arbitrage 3 ; contrat 3.28.0, `reportHeldDriverActions`) : route servie par `tracking`, comme les deux autres routes `TABLET`. `tracking` résout le téléphone par `TabletDirectory` (`fleet`), vérifie le chauffeur et son service par l'API publique de `driver` (`ShiftQueries` ou équivalent, à écrire par l'agent `backend`), puis crée, met à jour ou ferme l'alerte `HELD_DRIVER_ACTIONS`. Aucun événement publié. **Modèle** : sur la table `alerts`, l'identifiant du téléphone, les comptes par type d'actions gardées et supprimées, l'heure de la plus ancienne action gardée ; une seule alerte non résolue par téléphone et par chauffeur (index unique partiel, comme `TABLET_SILENT`). Hors de la table `alerts`, gardés indépendamment des alertes et des clés d'idempotence : par téléphone, l'heure du dernier signalement appliqué et le `countersStartedAt` retenu ; pour ce départ, par téléphone, chauffeur et type, le plus haut total `expiredActionTotals` reçu (déduplication des suppressions, contrat 3.28.0). Le départ est comparé par égalité seulement ; chaque changement de départ est journalisé (téléphone, ancienne et nouvelle valeur). Aucun total n'est retenu pour une entrée ignorée (`driverId` qui ne désigne pas un compte `DRIVER`). Ces totaux sont gardés tant que la fiche du téléphone existe, supprimés avec elle et, pour un chauffeur, à la suppression de son compte ; leur durée est à inscrire au registre des traitements et revient au titulaire (question 103 de `docs/api/README.md`). Aucun montant, aucune course, aucun contenu d'action. Migration Flyway à écrire par l'agent `backend` (ADR 0092 acceptée le 27 décembre 2026). **Conservation** : celle des alertes, à inscrire au registre des traitements (donnée d'activité du chauffeur).

### 3.5 `pricing` — tarif unique et codes promotionnels

- **API publique** :
  - `FareQueries` : tarif en vigueur (ADR 0007) ;
  - `PriceEstimates` : estimation valide ou expirée, prix annoncé, code promotionnel, réduction (`discountXof`) et montant dû, départ et arrivée ; lue par `ride` à la création d'une course ;
  - `PromoCodeRedemptions` (L1-PRC-02) : `redeem(…)` enregistre l'usage du code dans la transaction de création de la course, avec contrôle atomique des usages restants (deux passagers ne prennent pas le même dernier usage) ; `release(rideId)` libère l'usage dans la transaction d'annulation. Les deux sont appelées par `ride`.
- **Événements publiés** : aucun au lot 1. Une modification de tarif ou de code promotionnel est journalisée dans le module ; `ride` lit le tarif et la réduction à chaque création de course, et les fige sur la course (ADR 0013).

`pricing` n'écoute pas `RideStatusChanged` pour libérer un usage : `ride → pricing` existe déjà, l'inverse créerait un cycle.

### 3.6 `ride` — courses et cycle de statuts

- **API publique** :
  - `RideQueries` : état d'une course (statut, origine, passager, chauffeur, véhicule, service, prix annoncé, réduction, montant dû, mode prévu, statut du dernier paiement, échéance du paiement mobile), course active d'un chauffeur ou d'un véhicule, courses `TERMINEE` sans paiement réussi avec leurs filtres (pour `listUnpaidRides`), données d'une course payée utiles au reçu, contact et langue du client (pour `notification`) ;
  - `RideAssignment` : `assign(rideId, driverId, vehicleId, shiftId, actor)` (`RECHERCHE` ou `DISPATCH_OPERATEUR` → `ACCEPTEE`), `handOverToOperator(rideId)` (`RECHERCHE` → `DISPATCH_OPERATEUR`) ;
  - `RidePaymentUpdates` : `applyPaymentStatus(rideId, payment)`, appelée par `payment` dans sa transaction. La course retient son dernier paiement, fixé à chaque nouvelle tentative. Si le paiement est ce dernier paiement, `paymentStatus` et la révision de la course avancent (hors encaissement en espèces, voir plus bas). Un paiement réussi pris en compte sur une course `TERMINEE` fixe le prix final et la fait passer à `PAYEE`. Sur une course déjà `PAYEE` (confirmation tardive d'un paiement Wave annulé par un encaissement en espèces, ADR 0009), la course ne change pas. Le sort d'une notification Wave dont le montant diffère du montant dû (elle ne fait pas passer la course à `PAYEE` et est journalisée) reste à écrire avec L1-PAY-02 et la réserve B4 de la revue du contrat ; ce document ne le tranche pas.
    - **Paiement transmis.** Le paiement est transmis en argument, dans sa forme du sujet de la course : objet `Payment` du contrat sans `checkoutUrl` ni `discrepancyReason`, avec sa propre `revision` et `recordedBy` (identifiant et rôle de l'auteur), par un type de l'API publique de `ride`, car `ride` ne dépend pas de `payment`. `ride` en construit `data.payment` de `PAYMENT_STATUS_CHANGED` et `PAYMENT_RECEIVED` dans la vue de chaque catégorie d'abonné (`websocket.md`, section 3.4, « Filtrage de la destination partagée ») : en particulier, pour une session `DRIVER`, il retire `data.payment.recordedBy.userId` quand l'auteur est le passager (rôle `PASSENGER`, qui reste rendu ; ADR 0069, décision 3 ; `websocket.md`, section 3.4, « Identifiant du compte passager masqué au chauffeur »). C'est pourquoi la forme transmise porte le rôle de l'auteur. `ride` publie ces messages après validation de la transaction, avec la course dans son état validé (`websocket.md`, section 3.4, « Une écriture, une révision », contrat 3.19.2).
    - **Une écriture, une révision.** Un paiement réussi pris en compte et le passage à `PAYEE` sont une seule écriture de la course : `PAYMENT_RECEIVED` porte la course `PAYEE` et la même `revision` que le `RIDE_STATUS_CHANGED` vers `PAYEE`. Un encaissement en espèces qui annule le paiement Wave encore `PENDING` de la course fait un seul appel, celui du paiement réussi (`applySucceededPayment` au cœur), qui reçoit l'encaissement en espèces et, s'il y en a un, le paiement Wave annulé, tous deux dans leur forme du sujet de la course. `payment` écrit l'annulation dans ses propres tables sans appeler `RidePaymentUpdates` pour elle ; `ride` écrit la course une seule fois (`PAYEE`, dernier paiement : l'encaissement en espèces, `paymentStatus` à `SUCCEEDED`), avec une seule avance de `revision`, puis publie `PAYMENT_STATUS_CHANGED` (`CANCELLED`) pour le paiement Wave, `PAYMENT_RECEIVED` et `RIDE_STATUS_CHANGED` vers `PAYEE`, tous à cette révision.
    - **Pourquoi un appel et pas un événement.** Le passage à `PAYEE` doit tenir dans la transaction du paiement (règle 4), et chaque message doit porter la révision de l'écriture de la course faite dans cette transaction. Un événement est livré après validation, de façon asynchrone, par le registre de publications (règle 5) : le message serait détaché de cette écriture, et le paiement serait copié dans le registre. La relecture par une SPI que `payment` implémente reste possible (règle 3 ; `LastPaymentStatuses` le fait pour `PAYMENT_TIMEOUT`), mais elle n'est pas utile ici : le paiement est déjà en main dans la transaction de l'appelant.
    - **État du cœur.** Seule la partie « paiement réussi » existe (`applySucceededPayment(rideId, SucceededPayment)`, L1-PAY-01). `SucceededPayment` porte l'identifiant, le montant, l'auteur, l'heure du geste et le paiement dans sa forme du sujet de la course (`RidePaymentUpdates.PaymentMessage`), dont `ride` construit `data.payment` de `PAYMENT_RECEIVED`, publié dans la vue du back-office et dans celle du passager, sans l'identifiant du compte de l'auteur de l'encaissement pour le passager, et dans celle du chauffeur, sans l'identifiant du compte d'un auteur passager (L1-PAY-02, L1-RID-04). `PAYMENT_STATUS_CHANGED` (`CANCELLED`) est publié, dans les trois vues, pour le paiement Wave en ligne encore `PENDING` annulé par une déclaration par le QR fixe du marchand ; aucun paiement Wave en ligne n'étant encore créé, il n'est pas émis en pratique. Restent à faire avec le paiement mobile (L1-PAY-02) : `PAYMENT_STATUS_CHANGED` d'un paiement mobile initié par le passager (`PENDING`, puis ses changements de statut), et l'annulation du paiement Wave `PENDING` par un encaissement en espèces ;
    - **Total remboursé** (contrat 3.39.0, L1-PAY-04, `Ride.refundedAmountXof`) : `applyRefundedAmount(rideId, paymentId, refundedAmountXof)`, appelée par `payment` dans la transaction qui fait passer un remboursement à `SUCCEEDED`, avec le nouveau total des remboursements réussis du paiement. `ride` ne l'applique que si `paymentId` est le paiement qui a fait passer la course à `PAYEE` (celui du reçu) ; il retient le total, fait avancer `revision` d'une unité, sans changer `version` ni le statut, sans écrire dans `ride_events` et sans publier de message STOMP (comme l'anonymisation). Un appel et pas un événement : `ride` ne dépend pas de `payment` (règle 2), et la révision doit avancer dans la même écriture que le remboursement. Un appel rejoué avec un total déjà appliqué ne change rien. Le total n'est rendu que dans les vues du passager (question 150 de `docs/api/README.md`) ;
  - `RideShareLinks` : destinataire et adresse d'un lien de partage à envoyer par SMS.
- **Vue du passager** : `ride` lit `DriverPublicRating` (`driver`) à chaque construction de la vue du passager d'une course `ACCEPTEE`, `SUR_PLACE` ou `EN_COURSE`, REST comme STOMP. La note n'est pas enregistrée sur la course ; sa variation ne fait pas avancer la révision (ADR 0033).
- **SPI définies** : `MobilePaymentTimeoutPolicy` (délai d'attente du paiement mobile, `PaymentSettings.mobilePaymentTimeoutSeconds`), implémentée par `payment`. `ride` la lit au passage à `TERMINEE` pour fixer `mobilePaymentDeadlineAt` ; le paramètre appartient à `payment`, et `ride` ne peut pas l'appeler directement sans cycle.
- **Implémente** : `ShiftRideStatistics` (`driver`), `VehiclePositionObserver` (`tracking`, appelée après validation, hors registre de publications).
- **Appels** : `PromoCodeRedemptions` à la création et à l'annulation (section 3.5).
- **Anonymisation à 12 mois** (#322, [anonymisation-courses.md](anonymisation-courses.md)) : tâche planifiée interne au module, qui efface le nom et le numéro du client et le départ et l'arrivée précis des courses échues. Elle n'appelle aucun autre module, ne publie aucun événement ni message STOMP, n'écrit pas dans `ride_events` et fait avancer `revision` d'une unité, sans changer `version`.
- **Événements consommés** : aucun au lot 1.
- **Événements publiés** :

| Événement | Champs essentiels | Déclencheur | Consommateurs | Livraison |
| --- | --- | --- | --- | --- |
| `RideStatusChanged` | `rideId`, `version` (= `RideEvent.sequence`), `revision`, `origin`, `fromStatus`, `toStatus`, `actor` (`userId`, `role`, nul si système), `passengerId`, `driverId`, `vehicleId`, `shiftId`, `occurredAt` | chaque transition du cycle (section 6 du dossier), y compris la création et le passage direct à `PAYEE` d'une course à montant dû nul | `dispatch`, `notification`, `payment` | après validation, enregistré |
| `RidePaymentMethodChanged` | `rideId`, `revision`, `previousMethod`, `newMethod`, `actor`, `occurredAt` | `changeRidePaymentMethod` | `payment` : annule le paiement mobile `PENDING` de la course | synchrone |
| `RideShareLinkSmsRequested` | `rideId`, `shareLinkId`, `occurredAt` | `createRideShareLink` avec `recipientPhone` | `notification` : envoie le lien par SMS | après validation, enregistré |

Un seul événement de statut, plutôt qu'un événement par transition : il reprend la ligne du journal des événements de course et le message `RIDE_STATUS_CHANGED`, et chaque consommateur filtre sur `toStatus`. Les changements hors statut (`RIDE_UPDATED`) n'ont pas de consommateur interne au lot 1.

**Paiement après la course** (ADR 0009) : rien n'est débité à la commande, aucun paiement ne peut exister avant `TERMINEE` (`409 PAYMENT_NOT_ALLOWED_IN_STATUS`), et une annulation n'a donc aucun effet sur `payment`. Au passage à `TERMINEE`, `ride` fixe l'échéance du paiement mobile et publie `PAYMENT_AWAITED`. À l'échéance, une tâche planifiée de `ride` publie `PAYMENT_TIMEOUT` une seule fois par course, sans modifier la course ni sa révision.

### 3.7 `dispatch` — attribution

- **API publique** : aucune utilisée par un autre module au lot 1.
- **Événements consommés** : `RideStatusChanged` vers `RECHERCHE` (lance la recherche : candidats de `driver` sur véhicule `ACTIVE`, positions en service de `tracking`, classement par `RoutingService`) et vers `ANNULEE` (retire la proposition en attente).
- **Événements publiés** :

| Événement | Champs essentiels | Déclencheur | Consommateurs | Livraison |
| --- | --- | --- | --- | --- |
| `DispatchOfferMade` | `offerId`, `rideId`, `driverId`, `attempt`, `expiresAt`, `occurredAt` | nouvelle proposition au chauffeur | `notification` : push à la tablette | après validation, enregistré |

- Acceptation (`acceptDispatchOffer`), bascule faute de candidat et attribution manuelle (`assignRideManually`) passent par `RideAssignment`. Le push au chauffeur sur attribution manuelle découle de `RideStatusChanged` (`DISPATCH_OPERATEUR` → `ACCEPTEE`).

### 3.8 `payment` — encaissements, remboursements, reçus

- **API publique** : `ReceiptQueries` (contenu d'un reçu à envoyer par SMS), utilisée par `notification`.
- **Implémente** : `ShiftCollections` (`driver`), `MobilePaymentTimeoutPolicy` (`ride`).
- **Appels** : `RidePaymentUpdates` (`ride`), `CashHandovers` (`driver`), `RideQueries` (montant dû, course non payée, données du reçu), `ShiftQueries` (service fermé, pour les courses en espèces non encaissées de `listUnpaidRides`), `AlertRegistry` (`tracking` ; alertes du support `REFUND_UNCONFIRMED` et `PAYMENT_RECONCILIATION_REQUIRED`, contrats 3.38.0 et 3.44.0).
- **Événements consommés** :
  - `RidePaymentMethodChanged` ;
  - `RideStatusChanged` vers `PAYEE` : crée le reçu de la course (L1-PAY-04), de façon idempotente par `rideId` ; pour une course d'origine `OPERATEUR`, demande aussi l'envoi du reçu par SMS. Si `getRideReceipt` est appelée avant le traitement de l'événement, le reçu est créé de la même façon.
- **Événements publiés** :

| Événement | Champs essentiels | Déclencheur | Consommateurs | Livraison |
| --- | --- | --- | --- | --- |
| `RideReceiptSmsRequested` | `receiptId`, `rideId`, `dispatchId`, `occurredAt` | `sendRideReceiptSms`, ou passage à `PAYEE` d'une course `OPERATEUR` | `notification` : envoie le reçu par SMS au numéro de la course | après validation, enregistré |
| `RefundSucceeded` | `refundId`, `paymentId`, `rideId`, `amountXof`, `refundedAt`, `occurredAt` | passage d'un remboursement à `SUCCEEDED` : saisie `MANUAL`, confirmation de Wave à l'appel, ou notification de Wave (`receiveWaveWebhook`) pour un remboursement `PENDING` ou `UNCONFIRMED` ; une fois par remboursement | `notification` : SMS au passager (choix R3 B, contrat 3.37.0) | après validation, enregistré |

- **Passage à `PAYEE`** : la course est mise à jour par `RidePaymentUpdates` dans la même transaction que le paiement, car `recordCashPayment` et la notification de paiement réussi exigent le passage immédiat à `PAYEE`. Un encaissement en espèces annule, dans la même transaction, le paiement mobile encore `PENDING` de la course. Une déclaration « payé par Wave » par le QR fixe du marchand (`declareWaveQrPayment`, contrat 3.21.0, toute origine de course) passe aussi la course à `PAYEE` dans sa transaction et annule de même le paiement Wave en ligne encore `PENDING` (ADR 0082, décision 2). Quand le réglage « paiement Wave par QR fixe actif » est inactif (valeur par défaut, ADR 0089, contrat 3.26.0), la déclaration est refusée avant toute écriture et aucun événement n'est publié. Le réglage est porté par `shared` : `payment` le lit pour le refus, `driver` pour `Shift.waveQrPaymentEnabled`, sans dépendance de `driver` vers `payment`.
- **Encaissement et caisse** (ADR 0012) : `recordCashPayment` appelle `CashHandovers` dans sa transaction ; un encaissement rejoué pendant que la remise attend sa validation la recalcule, après validation il est refusé et la course reste non payée.
- **Motif d'écart** (question 40 de `docs/api/README.md`, arbitrage du product owner titulaire du 6 novembre 2026, contrat 3.5.0) : le motif saisi à l'encaissement (`discrepancyReason`) reste dans `payment`. Il n'est rendu qu'au chauffeur auteur de l'encaissement, au gestionnaire de flotte et à l'administrateur, et la vue de caisse (`listCashHandoverPayments`) le rend au gestionnaire et à l'administrateur. Le paiement transmis à `RidePaymentUpdates` pour les messages du sujet de la course (`PAYMENT_RECEIVED`, `PAYMENT_STATUS_CHANGED`) ne le porte pas : `ride` ne le reçoit jamais.
- **Confirmation tardive** (ADR 0009) : un succès Wave reçu pour un paiement `CANCELLED` ou `EXPIRED` n'est jamais ignoré. Le paiement passe `SUCCEEDED`, sa `revision` avance, il est mis en rapprochement pour le support, et `RidePaymentUpdates` est appelée pour publier `PAYMENT_STATUS_CHANGED` ; la course déjà `PAYEE` ne change pas.
- **Alerte du support pour un paiement à rapprocher** (contrat 3.44.0 ; question 155 de `docs/api/README.md`, tranchée B le 29 décembre 2026) : quand `payment` pose pour la première fois `reconciliationRequiredAt` (question 154, tranchée A : pose seulement si la colonne est vide), il appelle `AlertRegistry` dans la même transaction pour ouvrir l'alerte `PAYMENT_RECONCILIATION_REQUIRED` (`paymentId`, `rideId`, rien d'autre) ; `tracking` l'écrit et la publie sur `/topic/alerts/refunds` après validation, et rien n'est publié si la transaction est annulée. Un rejeu de la même notification Wave (identifiant d'événement déjà vu) et une mise en rapprochement suivante du même paiement n'ouvrent pas d'autre alerte : une alerte par paiement au plus (index unique partiel sur `alerts`, par paiement, migration à écrire par l'agent `backend`). La fermeture est faite par `tracking`, à l'accusé du support (`acknowledgeAlert` ; question 159, tranchée A le 2 janvier 2027) : `payment` n'y intervient pas et ne la ferme pas au remboursement. Aucun événement de module.
- **Remboursements** (L1-PAY-03, contrat 3.37.0) : internes au module. La réservation du montant (`pendingRefundAmountXof`) et le contrôle du montant encore remboursable forment une seule opération sur la ligne du paiement, verrouillée : deux demandes simultanées ne dépassent jamais le montant payé. Remboursement total seulement (choix R1 A du product owner titulaire, 28 décembre 2026 ; question 30 de `docs/api/README.md`). Le remboursement `PENDING` et sa réservation sont validés en base avant l'appel à Wave, fait hors de la transaction verrouillée ; un `PENDING` resté sans réponse (par exemple après un redémarrage) garde sa réservation ; à la reprise, un `PENDING` dont l'appel à Wave n'a pas abouti passe `UNCONFIRMED` (tout doute donne `UNCONFIRMED`) et relève ensuite de la sortie de cet état décrite ci-dessous. Une demande dont il est certain qu'elle n'est pas partie (échec de connexion avant l'envoi) passe `FAILED` avec sa cause, tracée au journal, et libère sa réservation ; tout doute donne `UNCONFIRMED`. Une demande partie chez Wave sans réponse qui en établisse le résultat passe `UNCONFIRMED` et garde sa réservation : aucune nouvelle demande, ni Wave ni à la main, tant qu'une réponse de Wave ne l'a pas fait passer `SUCCEEDED` ou `FAILED`. Cette réponse vient d'une notification de Wave ou, sans notification, du renvoi par le cœur de la même demande (choix 139 B du product owner titulaire, 29 décembre 2026, PR #860) : même `Refund.id`, même session Checkout Wave, même clé d'idempotence, sans nouveau remboursement ni nouvelle réservation ; la sortie de `UNCONFIRMED` se fait sous le verrou du paiement, une seule fois. Cadence et nombre de renvois à fixer (question 145 de `docs/api/README.md`) ; comportement de Wave à confirmer en recette. Un remboursement ne change ni le statut de la course (`PAYEE`) ni la remise de caisse (choix R4 A : espèces rendues hors de la caisse du chauffeur ; aucun appel à `CashHandovers`). À son passage à `SUCCEEDED`, dans la transaction qui écrit ce statut, il appelle `RidePaymentUpdates.applyRefundedAmount` (section 3.6, total remboursé de la course, contrat 3.39.0) et publie `RefundSucceeded` : l'événement ne part qu'après validation, et un rejeu (même clé d'idempotence, notification de Wave déjà reçue) ne le publie pas une seconde fois.
- **Webhooks Wave** : le traitement de `receiveWaveWebhook` suit la réserve B4 de [la revue du contrat](../conformite/revue-contrat-api-v1.md), rappelée par [la revue de la PR #22](../conformite/revue-pr-22-arbitrages.md) : rapprochement de l'événement avec le paiement (identifiant de session, montant égal à `amountXof`, c'est-à-dire au montant dû de la course, devise XOF), fenêtre d'horodatage contre le rejeu, unicité de l'identifiant d'événement garantie dans la transaction qui met à jour le paiement. Une notification dont le montant diffère du montant dû ne fait pas passer la course à `PAYEE` et est journalisée (L1-PAY-02). Les notifications de résultat d'un remboursement passent par la même route et suivent les mêmes règles.
- **Cause d'un échec** (contrat 3.45.0 ; questions 149, 160 et 161 de `docs/api/README.md`) : `payment` garde et rend une cause normalisée, `PaymentFailureReason` pour un paiement `FAILED` et `RefundFailureReason` pour un remboursement `FAILED`, jamais le code ou le texte du fournisseur. La correspondance des codes de Wave est faite dans l'adaptateur, à la lecture de la notification ou de la réponse ; le code brut ne sort pas de l'adaptateur (ni base, ni journal de l'application). Le paiement transmis à `RidePaymentUpdates` porte cette seule cause, que `ride` recopie dans `data.payment` sans l'interpréter. Aucun événement public ne porte de cause d'échec (`RefundSucceeded` n'en a pas).
- Adaptateur `MobileMoneyProvider` : paiement et, si l'API marchande Wave le permet (question 26 de `docs/api/README.md`), remboursement ; Wave et faux fournisseur au lot 1 ; Orange Money au lot 2.

### 3.9 `safety` — alerte, notation, signalement

- **API publique** : `SafetyEscalationSettingsService.current()` (paramètres d'escalade en vigueur : délai sans accusé et de 1 à 3 numéros ; vide tant que rien n'est saisi), destinée à l'envoi du SMS d'escalade du module lui-même (L1-SAF-01, partie 2b-2) ; aucune utilisée par un autre module au lot 1. Les numéros sont une donnée personnelle : masqués dans toute trace, le journal des modifications (`safety_escalation_settings_changes`) ne porte que des numéros masqués et n'est exposé par aucune route.
- **Implémente** : `PassengerRatingProvider` (`account`), `DriverRatingProvider` (`driver`).
- **Horodatage** : une note, un commentaire ou un signalement porte l'heure du serveur à sa réception (`Instant`, UTC), jamais l'heure de l'appareil. Une note envoyée depuis la file hors ligne de l'app compte à sa réception ; son rejeu, reconnu par la clé d'idempotence, ne crée pas de seconde note.
- **Conservation et purge** (ADR 0033) : notes et commentaires conservés 12 mois après leur enregistrement (politique de confidentialité publiée, PR #92) ; signalements conservés 12 mois après leur dépôt (arbitrage du 31 octobre 2026, #58). Une purge passe chaque nuit, au passage de minuit (`Africa/Dakar`) : elle supprime les notes et commentaires enregistrés, et les signalements déposés, plus de 12 mois avant ce passage. Une donnée est ainsi supprimée dans les 24 heures qui suivent ses 12 mois. La purge n'enlève jamais une note encore comptée, ni par la fenêtre glissante du passager et du back-office, ni par la fenêtre du jour du chauffeur. Le sort des notes d'un passager qui supprime son compte reste ouvert (question 9 de L1-ACC-03).
- **Appels** : `RideQueries` (course active, personnes, véhicule), `AlertRegistry` (création de l'alerte `SAFETY`, statut à l'échéance, escalade enregistrée), `NotificationSender` (SMS d'escalade vers les numéros de `SafetySettings`).
- **Événements publiés** : aucun au lot 1. Le signalement d'un passager par le chauffeur (`reportRideIssue`) est enregistré sans traitement par le support avant le lot 2 (ADR 0013).

### 3.10 `notification` — push et SMS

- **API publique** : `NotificationSender` (envoi d'un SMS à partir d'un gabarit, utilisé par `safety`).
- **Implémente** : `OtpSender` (`account`), pour les seuls passagers (section 3.1).
- **Événements consommés** :
  - `RideStatusChanged` : push au passager pour `ACCEPTEE`, `SUR_PLACE` et `TERMINEE`, SMS pour `ACCEPTEE` et `SUR_PLACE` si l'appareil n'est pas joignable (L1-NOT-01) ; SMS au client d'une course `OPERATEUR` (L1-RID-02) ; passager et chauffeur attribué informés sur `ANNULEE` (`cancelRide`) ; push au chauffeur sur `DISPATCH_OPERATEUR` → `ACCEPTEE` (`assignRideManually`) ;
  - `DispatchOfferMade` : push au chauffeur ;
  - `RideShareLinkSmsRequested` : SMS du lien de partage ;
  - `RideReceiptSmsRequested` : SMS du reçu, au seul numéro de la course (compte du passager ou numéro saisi par l'opérateur), contenu lu par `ReceiptQueries` (section 5, question 7) ;
  - `RefundSucceeded` : SMS du remboursement effectué (choix R3 B, contrat 3.37.0), au seul numéro de la course (compte du passager ou numéro saisi par l'opérateur), lu par `RideQueries`, et seulement s'il est connu ; date du remboursement (fuseau `Africa/Dakar`) et montant seuls, texte de la proposition 73 de `docs/design/README.md`, en français sans accents (ADR 0057, ADR 0062). Un seul SMS par `refundId` : la livraison de l'événement est au moins une fois, `notification` dédoublonne par `refundId` ; un échec d'envoi ne remonte pas à `payment`.
- Langue : profil de l'utilisateur (`UserDirectory`), ou `customerLanguage` de la course pour un client sans compte (`RideQueries`).
- **Événements publiés** : aucun au lot 1.
- Adaptateurs FCM et passerelle SMS, avec faux fournisseur en développement et en recette (L1-NOT-01, L1-PAY-04).

## 4. Messages STOMP par module émetteur

| Type de message (`websocket.md`) | Destinations | Module émetteur |
| --- | --- | --- |
| `VEHICLE_POSITION` | `/topic/fleet/positions` | `tracking`, points en service seulement |
| `ALERT_RAISED`, `ALERT_UPDATED` | `/topic/alerts` (`TABLET_SILENT`, `OUT_OF_ZONE`, `SAFETY`, `MAINTENANCE_DUE`) | `tracking` (y compris les alertes créées pour `safety` et `fleet`) |
| `ALERT_RAISED`, `ALERT_UPDATED` | `/topic/alerts/driver-records` (`DRIVER_LICENSE_EXPIRING`) | `tracking`, pour `driver` |
| `ALERT_RAISED`, `ALERT_UPDATED` | `/topic/alerts/driver-activity` (`OFF_DUTY_MOVEMENT`, `OFF_SCHEDULE_SHIFT`, `HELD_DRIVER_ACTIONS`) | `tracking` (règle propre ou pour `driver`) |
| `ALERT_RAISED`, `ALERT_UPDATED` | `/topic/alerts/refunds` (`REFUND_UNCONFIRMED`, contrat 3.38.0 ; `PAYMENT_RECONCILIATION_REQUIRED`, contrat 3.44.0) | `tracking`, pour `payment` |
| `RIDE_STATUS_CHANGED`, `RIDE_UPDATED` | `/topic/fleet/rides`, `/topic/rides/{rideId}/status` | `ride` |
| `PAYMENT_AWAITED` | `/topic/rides/{rideId}/status` | `ride`, au passage à `TERMINEE` (même `revision` que le `RIDE_STATUS_CHANGED` qu'il suit) |
| `PAYMENT_STATUS_CHANGED`, `PAYMENT_RECEIVED` | `/topic/rides/{rideId}/status` | `ride`, à l'appel de `RidePaymentUpdates` par `payment`, qui lui transmet le paiement ; envoi après validation (le message porte l'objet `Ride` validé et sa `revision`, la même que celle du `RIDE_STATUS_CHANGED` vers `PAYEE` quand la même transaction fait passer la course à `PAYEE`, et l'objet `Payment` et sa propre `revision`) |
| `PAYMENT_TIMEOUT` | `/topic/rides/{rideId}/status`, `/topic/fleet/rides` | `ride`, à l'échéance `mobilePaymentDeadlineAt` |
| `DRIVER_POSITION` | `/topic/rides/{rideId}/driver-position` | `ride`, à l'appel de `VehiclePositionObserver` |
| `DISPATCH_OFFER`, `DISPATCH_OFFER_CLOSED`, `RIDE_ASSIGNED` | `/user/queue/dispatch/offers` | `dispatch` |

Un jeton `TABLET` n'ouvre aucune session WebSocket (`websocket.md`, section 1) : aucun module ne publie vers l'identité de la tablette.

## 5. Questions ouvertes

Levées par les arbitrages du 23 octobre : le paiement Wave en attente à l'annulation et le succès Wave tardif (ADR 0009 : aucun paiement avant `TERMINEE` ; un succès tardif passe `SUCCEEDED` et part en rapprochement), et la circulation hors service (ADR 0011 : détection interne à `tracking`, section 3.4).

1. **SMS au client d'une course saisie par l'opérateur** : L1-RID-02 parle des « étapes clés » sans les énumérer ; L1-NOT-01 fixe push pour Acceptée, Sur place, Terminée et SMS pour Acceptée, Sur place. Liste des étapes envoyées par SMS à confirmer par le product owner.
2. **Push de proposition au chauffeur** : `websocket.md` (3.6) prévoit le push « si la tablette n'est pas connectée au WebSocket ». Le cœur ne suit pas la présence des sessions STOMP : push systématique ou suivi de présence, à trancher.
3. **Alerte « tablette silencieuse » ouverte à la fermeture du service** : fermée automatiquement ou laissée au gestionnaire ? Non tranché (L1-TRK-02 ne prévoit que le retour des positions, et `acknowledgeAlert` ne cite que ce cas de fermeture). D'ici la décision, ni `closeShift` ni `closeShiftByManager` (contrat 3.27.0) ne changent l'alerte : question 99 de `docs/api/README.md`. La fermeture automatique du service (issue #24) devra suivre le même chemin que `closeShift` (remise de caisse, relevé de kilométrage).
4. **Langue des SMS d'escalade de sécurité** : les destinataires sont des numéros configurés, sans profil ni langue.
5. **Durée de conservation des publications en échec** : le principe est fixé (section 1, règle 11 : publications terminées supprimées à la complétion, échecs supervisés). Reste la durée maximale pendant laquelle une publication en échec est gardée au registre avant purge. À arbitrer par le product owner avec la conformité, en même temps que la durée de conservation des positions (L0-H8).
6. **Fermeture du service pendant un paiement Wave en attente** (question ouverte de L1-DRV-01) : **levée** par l'ADR 0061 (décision 6), la question 45 de `docs/api/README.md` (contrat 3.8.0) et l'arbitrage du product owner titulaire du 16 novembre 2026 sur Orange Money (contrat 3.8.1). `closeShift` refuse la fermeture (`409 WAVE_PAYMENT_PENDING`) tant qu'une course `TERMINEE` du service, au mode `WAVE` et avant `mobilePaymentDeadlineAt`, n'a encore lancé aucun paiement mobile ou a pour dernier paiement un paiement Wave `PENDING`. Un dernier paiement Orange Money `PENDING` ne bloque pas : la fermeture ne l'annule pas, il reste valable (course `PAYEE` s'il réussit) et n'entre pas dans `ShiftCollections` au titre des espèces. Pour ce contrôle, `ShiftRideStatistics` (ou `RideQueries`) devra donner les courses du service en attente de paiement Wave, avec le mode (`WAVE` ou `ORANGE_MONEY`) et le statut du dernier paiement : à écrire avec l'agent `backend` quand le refus sera codé.
7. **Contenu du SMS de reçu** (L1-PAY-04, revue de la PR #22, constat C15 et question 6) : avec ou sans départ et arrivée. `ReceiptQueries` n'exposera à `notification` que les champs retenus. À arbitrer par le product owner.

## 6. Points à signaler

1. **Nombre de modules** : le dossier (section 3) décrit douze modules fonctionnels, dont neuf au lot 1 ; `CLAUDE.md` et `backend/README.md` fixent dix modules Spring Modulith. Ce document suit les dix modules techniques ; la correspondance entre les deux découpages n'est écrite nulle part.
2. **Propriétaire des zones** : `backend/README.md` attribue les zones à `pricing` (« Zones, tarifs, estimation ») ; le contrat les place dans `tracking`, et l'ADR 0007 supprime les zones tarifaires. Ce document suit le contrat ; le README reste à aligner par l'agent `backend`.
3. **Géofences et alertes** : le dossier (section 3) les range dans « Flotte et suivi » ; le contrat et `backend/README.md` les placent dans `tracking`, `fleet` ne gardant que véhicules et tablettes. Ce document suit le contrat. Avec le contrat 2.0.0, `fleet` porte aussi le kilométrage et l'entretien, et le registre de `tracking` reçoit les alertes de `fleet` et `driver` (section 3.4).
4. **Langue** : le contrat porte la langue à la fois dans le profil (`User.language`, module `account`) et dans les préférences de notification (tag `notification`), en précisant que c'est « la langue du profil ». Ce document en fait une seule donnée, détenue par `account`.
5. **OSRM dans `tracking`** : le dossier cite OSRM pour l'attribution (`dispatch`), mais `ride` en a aussi besoin pour le temps d'arrivée affiché au passager. Placer l'adaptateur dans `dispatch` créerait un cycle (`dispatch` → `ride` → `dispatch`) ; il est donc proposé dans `tracking`.
6. **Paiement mis en rapprochement** : le contrat (`receiveWaveWebhook`, `PaymentStatus`) met en rapprochement pour le support un succès Wave tardif, et L1-PAY-02 exige que la course soit « signalée au back-office pour remboursement ». Aucun champ de `Payment` ni aucune route ne permet au back-office de retrouver ces paiements. **Levé** par le contrat 3.44.0 (issue #268) : le marquage reste détenu par `payment` et ne donne lieu à aucun événement de module ; il est exposé par `Payment.reconciliationRequiredAt` et la route `listPaymentsRequiringReconciliation` du même module, réservées au support et à l'administrateur, et signalé au support par l'alerte `PAYMENT_RECONCILIATION_REQUIRED`, ouverte par `payment` au registre de `tracking` (`AlertRegistry`, section 3.8). Questions 152 à 154 de `docs/api/README.md` tranchées A et question 155 tranchée B par le product owner titulaire le 29 décembre 2026 ; fermeture de l'alerte par l'accusé du support : question 159, tranchée A le 2 janvier 2027.
7. **Remboursement en espèces et caisse** : **levé** le 28 décembre 2026 par le choix R4 A du product owner titulaire (PR #817) : l'argent est rendu hors de la caisse du chauffeur, la remise est inchangée. Le contrat (`createRefund`, 3.37.0) et ce document l'appliquent (aucun appel de `payment` vers `CashHandovers` pour un remboursement). La question de L1-DRV-02 (« effet sur la caisse à préciser ») est à aligner dans le backlog par l'agent `product-owner`.
8. **Numéro de permis en deux endroits** : le profil chauffeur de `account` (`DriverProfile.licenseNumber`, obligatoire à la création) et la pièce « permis » du dossier de `driver` (`DriverDocument.documentNumber`, L1-DRV-03) portent chacun un numéro de permis, sans règle qui les relie. La source de vérité est à désigner par le product owner, avec la conformité (minimisation).
9. **Véhicule en entretien** : L1-FLT-02 refuse le passage en `MAINTENANCE` « jusqu'à la fin de la course » et laisse ouverte la prise de service sur un véhicule `MAINTENANCE` (« refusée ou seulement signalée ») ; le contrat refuse le passage pendant tout service ouvert (`VEHICLE_IN_SHIFT`) et refuse la prise de service (`VEHICLE_NOT_AVAILABLE`). Ce document suit le contrat (`VehicleShiftGuard`, section 3.2) ; l'écart reste à confirmer par le product owner.
10. **Activation de la collecte hors service** : L1-TRK-01 n'autorise la collecte des positions hors service en production qu'après l'information écrite des chauffeurs ; le contrat 2.0.0 (`getTabletReportingConfig`, `TrackingSettings`) n'a aucun réglage pour l'activer ou la désactiver. L'ADR 0014 (point 6) suppose ce réglage ; son ajout au contrat relève d'une évolution à proposer par l'architecte.
11. **Contrôle de la tablette appelante à chaque requête** (ADR 0040, contrat 3.2.0) : **choix fixé** (PR #183) : dépendance `account → fleet`. La vérification des jetons vit dans `account` (`account.security`, `CallingTabletFilter`), qui lit la tablette d'un client émetteur et sa révocation par l'API publique de `fleet` (`TabletDirectory`, `TabletIdentity`, section 3.2). La voie d'une SPI définie par `account` et implémentée par `fleet` n'est pas retenue. Aucun cycle : `fleet` ne dépend d'aucun module du domaine. Le tableau et le diagramme de la section 2 sont à jour. **Fermeture des sessions WebSocket d'une tablette révoquée : choix fixé** (issue #349) : `fleet` publie `TabletRevoked` (`tabletId`, `occurredAt`) à la première révocation (`revokeTablet`), et `account` l'écoute (`account.security.TabletRevocationClosure`, `@ApplicationModuleListener` : après validation, asynchrone, transaction propre, registre de publications) pour fermer les sessions STOMP de la tablette par `ERROR` avec `message:TABLET_REVOKED`. Écouter `fleet` ne demande aucune dépendance nouvelle : `account → fleet` existe déjà (règle 2 de la section 1). L'événement est reporté aux sections 2 (diagramme des événements), 3.1 et 3.2.
12. **Envoi du code SMS de connexion : sens de la dépendance entre `account` et `notification`** — **réglé le 22 novembre 2026** (branche `lot1/account-spi-envoi-code`, issue #187). Le code suit désormais les sections 2, 3.1 et 3.10. `account` définit la SPI `OtpSender`, avec `LoginCode` et `OtpSendException`. `notification` l'implémente (`SmsOtpSender`, interne) et déclare `allowedDependencies = {"shared", "account"}`. `SmsGateway`, `SmsSendPolicy` et `SmsDeliveryException` sont internes à `notification`. `account` n'importe plus rien de `notification` ; `ModularityTests` le vérifie. Entre les deux modules, il ne reste que `notification → account` : `notification` peut donc écouter `RideStatusChanged`, `DispatchOfferMade` et `RideReceiptSmsRequested` sans cycle (règle 2 de la section 1). Historique : relevé sur la PR #183, le code de `main` faisait appeler `notification.SmsGateway` par `account.OtpService`, soit `account → notification`, ce qui aurait créé un cycle avec chacune des dépendances prévues pour `notification`.
