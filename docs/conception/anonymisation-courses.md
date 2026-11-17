# Anonymisation des courses à 12 mois — modèle

- Statut : proposé (issue #322, partie architecte). Les choix marqués « question ouverte » attendent la réponse écrite du product owner titulaire ; une ADR les consignera.
- Date : 17 novembre 2026
- Sources : politique de confidentialité publiée (`docs/conformite/politique-confidentialite-site.md`, §7, ligne « Courses »), ADR 0022 (positions liées à une course), ADR 0030 (point 3, courses : 12 mois), ADR 0035 (point 3, purge des estimations), ADR 0047 (point 6, réponses mémorisées : 30 jours), ADR 0061 (décisions 8 et 9), registre des traitements (T2), migrations V8 à V31 du cœur, contrat 3.8.0 (`docs/api/openapi.yaml`).
- Avis de la conformité dans l'issue #322 : une seule échéance, 12 mois, qui couvre (a) le nom et le numéro du client d'une course saisie par l'opérateur et (b) le départ et l'arrivée précis de toute course. La sortie de la liste des courses non payées à 90 jours (ADR 0061, décision 9) n'est pas une anonymisation et reste hors de ce document.

## 1. Objet et règle

La politique publiée annonce : « Courses : 12 mois ; ensuite, le départ et l'arrivée sont supprimés ou arrondis au quartier, et le nom et le numéro du client d'une commande par téléphone sont supprimés ». Le cœur ne le fait pas aujourd'hui : aucune tâche ne touche aux courses passées, et la contrainte `rides_operator_ck` (V11) exige un numéro sur toute course d'origine `OPERATEUR`.

La course elle-même reste : elle porte les montants, les statuts et les horodatages dont ont besoin la caisse, les paiements, les remboursements, les remises de caisse et les statistiques. L'anonymisation est donc une **mise à jour en place** de la ligne `rides`, faite une seule fois, par une tâche planifiée du module `ride`, et jamais une suppression de la course.

La durée de conservation de la course anonymisée elle-même (au-delà de 12 mois) n'est fixée par aucun document : voir la question 7.

## 2. Inventaire des données visées

Relevé fait sur les migrations de `backend/src/main/resources/db/migration` à la date du document (V1 à V31, plus `afterMigrate.sql`).

### 2.1 Table `rides` (module `ride`)

| Colonne | Migration | Donnée | Visée par |
| --- | --- | --- | --- |
| `customer_phone` | V11 | numéro du client d'une course saisie par l'opérateur | (a) |
| `customer_name` | V11 | nom du client, saisi par l'opérateur | (a) |
| `customer_language` | V11 | langue des SMS du client | conséquence de (a) : `rides_customer_ck` impose `NULL` sans numéro (section 3.2) |
| `driver_note` | V11 | indication libre pour le chauffeur (repère, point de rendez-vous) ; texte libre qui précise le départ | (b), et conséquence de (a) par `rides_customer_ck` |
| `pickup_point` | V10 | point de départ, `geography(Point, 4326) NOT NULL` | (b) |
| `pickup_label` | V11 | libellé du départ, texte libre (adresse, repère) | (b) |
| `pickup_landmark_id` | V11 | repère choisi pour le départ (point précis) | (b) |
| `dropoff_point` | V10 | point d'arrivée, nullable | (b) |
| `dropoff_label` | V10 | libellé de l'arrivée, texte libre | (b) |
| `dropoff_landmark_id` | V10 | repère choisi pour l'arrivée | (b) |
| `cancellation_reason` | V13 | motif d'annulation, texte libre, `NOT NULL` pour une course `ANNULEE` (`rides_cancellation_ck`) ; peut contenir un nom, un numéro ou une adresse | ni (a) ni (b) au sens strict : question 5 |

Colonnes gardées telles quelles (ni nom, ni numéro, ni lieu) : `id`, `origin`, `status`, `version`, `revision`, `driver_id`, `vehicle_id`, `shift_id`, `fare_id`, `price_estimate_id`, `announced_price_xof`, `discount_xof`, `amount_due_xof`, `final_price_xof`, `payment_method`, `payment_status`, `last_payment_id`, `created_at`, `accepted_at`, `started_at`, `paid_at`, `cancelled_at`, `cancelled_by_user_id`, `cancelled_by_role`, `cancelled_from_status`.

### 2.2 Autres tables qui portent une donnée de course

| Table, colonne | Migration | Constat | Traitement |
| --- | --- | --- | --- |
| `ride_events` (toutes colonnes) | V10 | identifiants, statuts, auteur (identifiant Keycloak), heures. **Aucune position, aucun motif** : la colonne `position` du schéma `RideEvent` du contrat n'existe pas en base, et `RideEvent.reason` est relu dans `rides.cancellation_reason` (commentaire de V13). | rien à faire. Le journal n'est ni modifié ni complété (section 3.3). |
| `ride_idempotent_requests.response_body` | V10 | copie de la course rendue (départ, arrivée, nom et numéro du client) | supprimée 30 jours après sa création (ADR 0047, point 6 ; `RideIdempotentResponsePurge`), donc bien avant 12 mois. Invariant à garder : section 5.6. |
| `ride_idempotent_requests.request_hash` | V10, V13 | empreinte SHA-256 de la requête, qui inclut la position facultative d'annulation (commentaire de V13) | supprimée avec la ligne, à 30 jours. |
| `payment_idempotent_requests.response_body` | V21 | réponse d'un encaissement (motif d'écart) ; pas de départ ni d'arrivée relevé | 30 jours (ADR 0047). Hors périmètre. |
| `price_estimates.customer_phone`, `pickup`, `dropoff` | V8 | numéro du client et points de l'estimation reprise par une course opérateur (`rides.price_estimate_id`, sans clé étrangère) | suppression 24 heures après `expires_at` (ADR 0035, point 3). **Cette purge n'est pas écrite dans le cœur à la date du document** (aucune suppression dans `sn.fidju.pricing`) : prérequis, section 5.7. |
| `pricing_idempotent_requests.response_body` | V8 | estimation rendue, avec ses points | 24 heures (ADR 0035, `PricingIdempotentResponsePurge`). |
| `vehicle_positions` (hypertable) | V9 | positions du tricycle, liées au véhicule et au service, **pas à la course** (aucune colonne `ride_id`) | ADR 0022 : 3 mois en service puis agrégats ; « positions liées à une course conservées avec la course ». Aucune purge n'est écrite à ce jour (partie 2 de L1-TRK-01). Écart à signaler : section 5.7. |
| `alerts.position`, `alerts.ride_id` | V22, V31 | position du déclenchement d'une alerte `SAFETY`, rattachée à la course | durée propre aux alertes de sécurité (« 12 mois après leur clôture », politique §7 ; #59). Hors périmètre : l'anonymisation de la course ne touche pas au registre de `tracking`. |
| `payments.discrepancy_reason` | V21 | motif d'écart, texte libre | pièce comptable (T5, « durée légale », politique §7). Hors périmètre. |
| `event_publication.serialized_event` | V16 | événements entre modules ; `RideStatusChanged`, `RideShareLinkSmsRequested`, `RideReceiptSmsRequested` ne portent que des identifiants (evenements-modules.md, règle 6) ; publications terminées supprimées à la complétion (règle 11) | rien à faire. |

### 2.3 Données qui n'existent pas encore en base

À la date du document, aucune migration ne crée : lien de partage, reçu, journal des SMS et notifications, usage de code promotionnel, compte passager rattaché à la course (`passenger_id`), tracé de course. Règles à respecter par les stories qui les créeront :

- **Reçu** (L1-PAY-04) : la politique annonce les reçus « sans départ ni arrivée » pour leur durée légale. Le reçu ne copie donc pas `pickupLabel` et `dropoffLabel` dans sa propre table : `getRideReceipt` les relit sur la course, et ils deviennent nuls après l'anonymisation (le schéma `Receipt` les déclare déjà nullables).
- **Journal des SMS** : 3 mois, numéro masqué, sans texte (ADR 0030) : expiré avant 12 mois, rien à faire ici.
- **Lien de partage** : le numéro du destinataire n'est pas conservé après l'envoi (registre, R26) ; le lien expire à la fin de la course.
- **Position d'un événement de course** (`RideEvent.position` du contrat, « Événement de course » de la section 5 du dossier) : si une colonne est ajoutée à `ride_events`, elle entre dans l'anonymisation dans la même pull request. `ride_events` est en ajout seul (`afterMigrate.sql` retire `UPDATE` à `fidju_app`) : la migration devra accorder `UPDATE` sur cette seule colonne, sur le modèle de `fares.effective_until`.
- **Tracé de course** ou toute table qui rattache des positions à une course (ADR 0022) : même règle, effacé ou arrondi avec la course.
- **`passenger_id`** (course commandée depuis l'app, L1-RID-01) : identifiant de compte, ni nom ni numéro ; le nom et le numéro restent dans l'annuaire des comptes, avec la durée du compte. Hors de la ligne « Courses » de la politique ; voir section 6, point d'attention 2.

### 2.4 Journaux applicatifs

Les commentaires des migrations V10, V11 et V13 fixent que départ, arrivée, libellés, numéro, nom, indication et motif ne sont **jamais journalisés** par le cœur. Les journaux techniques sont gardés 30 jours. La tâche d'anonymisation ne journalise que des nombres (section 5.5).

## 3. Ce que fait l'anonymisation

### 3.1 Valeurs après anonymisation

| Colonne | Après anonymisation |
| --- | --- |
| `customer_phone`, `customer_name`, `customer_language`, `driver_note` | `NULL` |
| `pickup_point`, `dropoff_point` | selon la question 2 : `NULL` (option A) ou point arrondi (option B). Un `dropoff_point` déjà nul (course hélée sans destination) reste nul. |
| `pickup_label`, `dropoff_label` | option A : `NULL` ; option B : nom du quartier retenu, ou `NULL` si le mécanisme n'en donne pas |
| `pickup_landmark_id`, `dropoff_landmark_id` | `NULL` dans les deux options : un repère désigne un lieu précis (pharmacie, rond-point) |
| `cancellation_reason` | selon la question 5 |
| `anonymized_at` (nouvelle colonne) | heure du cœur au moment de l'anonymisation (UTC, tronquée à la milliseconde, ADR 0015) |
| `revision` | `revision + 1` (section 3.3) |
| toutes les autres colonnes | inchangées |

### 3.2 Contraintes existantes à respecter

- `rides_customer_ck` (V11) : sans numéro, nom, langue et indication doivent être nuls. Les quatre colonnes sont effacées ensemble : la contrainte reste telle quelle.
- `rides_dropoff_place_ck` (V10) : sans point d'arrivée, libellé et repère d'arrivée sont nuls. Respectée par l'option A (tout est effacé) comme par l'option B (le repère est effacé, le point reste).
- `rides_operator_ck` (V11) : à remplacer (section 4.2).
- `rides_cancellation_ck` (V13) : exige `cancellation_reason IS NOT NULL` pour une course `ANNULEE`. Si la question 5 retient l'effacement, la contrainte est adaptée de la même façon que `rides_operator_ck`.
- `pickup_point NOT NULL` (V10) : levé seulement si l'option A est retenue (section 4.1).

### 3.3 Invariants

1. **Comptes inchangés** : aucune colonne de montant, de statut, de paiement, de service, de chauffeur ou de véhicule n'est écrite. Les tables `payments`, `cash_handovers`, `cash_handover_validations` et `odometer_readings` ne sont pas touchées ; le nombre de courses en espèces et le montant attendu d'une remise de caisse restent les mêmes avant et après.
2. **`Ride.version` inchangé, journal des transitions intact** : l'anonymisation n'est pas une transition de statut. Elle n'insère aucune ligne dans `ride_events`, n'en modifie aucune (`UPDATE` y est d'ailleurs retiré à `fidju_app`) et ne publie pas `RideStatusChanged`.
3. **`Ride.revision` augmente de 1** : le contrat fixe que `revision` « augmente strictement à chaque modification enregistrée de la course ». Les champs servis changent : la révision avance, une seule fois.
4. **Aucun message STOMP** : la course est terminée depuis 12 mois et n'a plus d'abonné utile ; une relecture REST rend l'état anonymisé avec sa nouvelle révision.
5. **Irréversible** : une fois `anonymized_at` posé, il ne revient jamais à `NULL` et les colonnes effacées ne sont plus réécrites (garde en base, section 4.4).
6. **Les transitions restent possibles** : une confirmation tardive d'un paiement Wave (ADR 0009) peut encore faire passer une course anonymisée de `TERMINEE` à `PAYEE`. La nouvelle forme des contraintes l'admet ; le reçu SMS d'une course `OPERATEUR` anonymisée n'a plus de destinataire (section 5.8).

## 4. Modèle en base (migration à écrire par `backend`)

Numéro de version : le premier libre au moment de la pull request (V32 à la date du document, sous réserve des numéros réservés par les pull requests ouvertes).

### 4.1 Colonne

```sql
ALTER TABLE rides ADD COLUMN anonymized_at timestamptz;
COMMENT ON COLUMN rides.anonymized_at IS
    'Heure de l''anonymisation à 12 mois (#322) : nom, numéro, départ et arrivée effacés ou arrondis ; NULL avant.';
```

Option A seulement (suppression du départ) : `ALTER TABLE rides ALTER COLUMN pickup_point DROP NOT NULL;` plus la contrainte `rides_pickup_ck CHECK (pickup_point IS NOT NULL OR anonymized_at IS NOT NULL)`.

### 4.2 Remplacement de `rides_operator_ck`

Forme proposée (le numéro n'est plus exigé d'une course anonymisée ; l'arrivée non plus si l'option A est retenue) :

```sql
ALTER TABLE rides DROP CONSTRAINT rides_operator_ck;
ALTER TABLE rides ADD CONSTRAINT rides_operator_ck CHECK (
    origin <> 'OPERATEUR'
    OR (price_estimate_id IS NOT NULL
        AND (anonymized_at IS NOT NULL
             OR (customer_phone IS NOT NULL AND dropoff_point IS NOT NULL))));
```

Avec l'option B, la condition sur `dropoff_point` peut rester hors de la parenthèse, puisque le point arrondi demeure. Le nom de la contrainte est gardé, pour que les tests et messages d'erreur existants la retrouvent.

### 4.3 Contrainte de cohérence de l'anonymisation

```sql
ALTER TABLE rides ADD CONSTRAINT rides_anonymized_ck CHECK (
    anonymized_at IS NULL
    OR (customer_phone IS NULL AND customer_name IS NULL AND customer_language IS NULL AND driver_note IS NULL
        AND pickup_landmark_id IS NULL AND dropoff_landmark_id IS NULL
        -- option A : AND pickup_point IS NULL AND pickup_label IS NULL AND dropoff_point IS NULL AND dropoff_label IS NULL
        AND anonymized_at >= created_at));
```

La partie sur les points et les libellés dépend de la question 2 ; celle sur `cancellation_reason`, de la question 5.

### 4.4 Garde contre la réécriture

Déclencheur `rides_anonymized_guard` (`BEFORE UPDATE`, pour tous les rôles, sur le modèle de `fares_history_guard` en V3 et `cash_handovers_validated_guard` en V24) : si `OLD.anonymized_at IS NOT NULL`, il refuse toute écriture qui remet `anonymized_at` à `NULL`, le change, ou rend non nul l'une des colonnes effacées (ou change le point arrondi, option B). Les autres colonnes (statut, paiement, révision) restent modifiables, pour l'invariant 6 de la section 3.3.

### 4.5 Index

```sql
CREATE INDEX rides_anonymization_due_idx ON rides (created_at, id) WHERE anonymized_at IS NULL;
```

Index partiel : il ne contient que les courses à traiter et se vide à mesure. Il convient au déclencheur recommandé (question 1, option B). Avec l'option A, la fin de course n'est pas une colonne (`completedAt` est lu dans `ride_events`, `RideRepository.RIDE_COLUMNS`) : la sélection passe par l'index `ride_events_ride_sequence_uk`, ou par une colonne de fin de course à ajouter, à décider avec `backend`.

L'index `rides_customer_phone_created_at_idx` (V11, partiel `WHERE customer_phone IS NOT NULL`) perd d'office les courses anonymisées : la recherche par numéro (`listRides`, paramètre `customerPhone`) ne les trouve plus, ce qui est voulu.

### 4.6 Rôle de base de données

La tâche s'exécute sous `fidju_app`, comme les autres purges du cœur (`PlannedShiftJournalPurge`, `RideIdempotentResponsePurge`). `fidju_app` a déjà `SELECT` et `UPDATE` sur `rides` par les droits par défaut de `infra/recette/postgres/roles-coeur.sh` ; `afterMigrate.sql` ne restreint pas `rides`. Aucun nouveau rôle, aucun `GRANT` dans la migration (règle de toutes les migrations du cœur : exécutées sous `fidju_migration`, droits de `fidju_app` venus de `roles-coeur.sh`). `ride_events` garde ses droits réduits (pas d'`UPDATE`), ce qui protège l'invariant 2.

## 5. Tâche planifiée

### 5.1 Emplacement

Module `ride`, classe interne (par exemple `RideAnonymization`), sur le modèle de `PlannedShiftJournalPurge` : `@Scheduled`, `NamedParameterJdbcTemplate`, `Clock` partagé, propriétés `fidju.ride.anonymization.*` avec valeur par défaut et contrôle au démarrage. Aucun autre module n'est appelé ; aucun événement n'est publié ; `evenements-modules.md` (section 3.6) le note.

### 5.2 Échéance

- Durée : `fidju.ride.anonymization.retention`, valeur par défaut `P12M` (ADR 0030, point 3 ; politique §7). Calcul de la limite identique à celui du journal des créneaux : heure du cœur, en UTC, moins la durée (`PlannedShiftJournalPurge.cutoff`).
- Horodatage de départ : question 1.
- Statuts concernés : question 6.
- Le cœur refuse de démarrer si la durée dépasse 12 mois (la politique ne peut pas être dépassée par configuration) ou si elle ne dépasse pas le maximum du séjour dans la liste des courses non payées (`unpaidRideListingDays`, paramètre d'administration, valeur 90 jours, au plus 364 jours selon le contrat 3.8.0 ; ADR 0061, décision 9) : une course ne doit jamais être anonymisée tant qu'elle peut encore figurer dans cette liste.

### 5.3 Cadence

Une passe toutes les heures, la première une heure après le démarrage, comme les autres purges du cœur : une course est ainsi anonymisée moins d'une heure après son échéance. Une passe nocturne, comme la purge des notes de `safety`, est aussi possible ; le délai d'une heure est plus protecteur et ne demande aucun choix de valeur nouveau.

### 5.4 Traitement par lots et idempotence

Chaque passe traite des lots successifs, chacun dans sa propre transaction, jusqu'à ce qu'un lot revienne vide :

1. sélection d'au plus `fidju.ride.anonymization.batch-size` courses dues : `WHERE anonymized_at IS NULL AND <horodatage> < :cutoff ORDER BY created_at, id FOR UPDATE SKIP LOCKED` ;
2. mise à jour de ces courses (section 3.1), `revision = revision + 1`, `anonymized_at = :now`, avec la même condition `anonymized_at IS NULL` dans le `UPDATE`.

Propriétés :

- **idempotence** : une course n'est traitée qu'une fois (`anonymized_at IS NULL` dans la sélection et dans la mise à jour) ; une passe relancée après un arrêt reprend où l'autre s'est arrêtée ; une seconde passe immédiate ne modifie rien et ne fait pas avancer la révision ;
- **concurrence** : `SKIP LOCKED` laisse de côté une course verrouillée par une autre transaction (confirmation tardive d'un paiement, `RideRepository.lockById`), reprise à la passe suivante ; aucune attente, aucun interblocage avec les écritures de la course ;
- **plusieurs instances du cœur** : le pilote n'en a qu'une ; `SKIP LOCKED` suffit même s'il y en avait deux, sans verrou applicatif ni nouvelle technologie ;
- **taille de lot** : valeur technique de configuration, bornée au démarrage (au moins 1) ; elle limite la durée des verrous, pas le résultat.

### 5.5 Journalisation

Un message par passe, seulement si des courses ont été traitées : nombre de courses anonymisées et limite appliquée, comme `PlannedShiftJournalPurge`. Jamais d'identifiant de course, de numéro, de nom, de point, de libellé ni de motif. Un échec est journalisé sans les valeurs des colonnes (le message d'erreur de PostgreSQL d'une violation de contrainte peut citer la ligne : il est journalisé sous une forme réduite, nom de la contrainte seulement).

### 5.6 Invariant avec les réponses mémorisées

Les réponses mémorisées de `ride` et de `payment` (copies de la course) sont supprimées à 30 jours (ADR 0047, point 6). Le cœur refuse de démarrer si `fidju.ride.idempotent-responses.retention` ou `fidju.payment.idempotent-responses.retention` atteint la durée d'anonymisation : sinon une copie non anonymisée survivrait à la course.

### 5.7 Prérequis signalés

- **Purge des estimations de prix** (ADR 0035, point 3) : non écrite dans le cœur. Sans elle, `price_estimates` garde le numéro du client et les points d'une course opérateur au-delà de 12 mois. Elle doit être livrée au plus tard avec l'anonymisation ; elle reste propre à `pricing` (aucune écriture de `ride` dans la table d'un autre module).
- **Purge des positions** (ADR 0022) : non écrite. L'ADR 0022 dit « positions liées à une course conservées avec la course » alors que `vehicle_positions` ne porte aucun lien vers une course et que les points en service sont purgés à 3 mois. Tant qu'aucune table ne rattache de positions à une course, il n'y a rien à anonymiser à 12 mois. Si une story crée ce rattachement, elle applique la section 2.3.

### 5.8 Effets sur les autres traitements

- **Reçu par SMS d'une course `OPERATEUR` anonymisée** (passage tardif à `PAYEE`, ou `sendRideReceiptSms`) : plus de numéro. `sendRideReceiptSms` répond `422 RECEIPT_RECIPIENT_UNKNOWN`, comme pour une course hélée ; l'envoi automatique est abandonné sans erreur ni rejeu (la publication de `RideReceiptSmsRequested` doit se terminer, pas rester en échec au registre).
- **Liste des courses non payées** : une course y est déjà sortie depuis 9 mois (90 jours, ADR 0061) ; rien à faire.
- **Historique « Mes courses »** du passager et vues du back-office : départ et arrivée nuls ou arrondis, sans erreur d'affichage (travail des agents `mobile` et `backoffice` une fois le contrat aligné).

## 6. Effets sur le contrat d'API (propositions, à faire dans une pull request dédiée de l'architecte)

Le contrat 3.8.0 n'est pas modifié par ce document. Constats :

| Schéma, champ | Aujourd'hui | Après anonymisation | Changement proposé |
| --- | --- | --- | --- |
| `Ride.passenger` (`PassengerSummary.displayName`, `phoneNumber`) d'une course `OPERATEUR` | nullables | nuls | aucun changement de forme ; décrire que nom et numéro sont nuls après l'anonymisation. |
| `Ride.customerLanguage` | nullable | nul | description seulement. |
| `Ride.pickup` (`Place`, `point` requis) | **requis**, non nullable | option A : nul ; option B : point arrondi, `label` = quartier ou nul, `landmarkId` nul | option A : `pickup` devient nullable, **changement incompatible** pour les apps et le back-office (version majeure du contrat) ; option B : description seulement. |
| `Ride.dropoff` | nullable (course hélée sans destination) | nul (A) ou arrondi (B) | description à compléter. |
| `RideCancellationInfo.reason` | **requis**, chaîne | selon la question 5 | si effacé : `reason` nullable (changement incompatible) ; si remplacé : description. |
| `RideEvent.reason` | nullable | suit `cancellation_reason` | description. |
| `Receipt.pickupLabel`, `dropoffLabel` | nullables | nuls | description (« jamais conservés dans le reçu »). |
| `listRides`, paramètre `customerPhone` | filtre | ne trouve plus les courses anonymisées | description. |
| `Ride.anonymizedAt` | n'existe pas | — | question 4 : champ facultatif et nullable, ajout compatible. |

Aucun message STOMP n'est ajouté (`docs/api/websocket.md` inchangé).

## 7. Découpage pour l'agent `backend`

Toutes les parties portent le label `validation-humaine` (données personnelles et positions). Chacune se relit en moins de 30 minutes.

1. **Migration, partie indépendante des questions** : colonne `anonymized_at`, nouvelle `rides_operator_ck` (forme de la section 4.2 adaptée à l'option retenue, ou forme B par défaut si la migration précède la réponse, puis élargie), `rides_anonymized_ck` limitée aux colonnes du client et aux repères, garde `rides_anonymized_guard`, index `rides_anonymization_due_idx`. Tests de migration sur base réelle (Testcontainers, comme les tests de V18) :
   - une course `OPERATEUR` sans numéro et non anonymisée est toujours refusée ; anonymisée, elle est acceptée ;
   - `rides_anonymized_ck` refuse une course anonymisée qui garde un numéro, un nom, une langue, une indication ou un repère ;
   - la garde refuse la remise à `NULL` de `anonymized_at` et la réécriture d'un numéro, pour `fidju_app` comme pour le propriétaire ; elle laisse passer un changement de statut et de révision.
2. **Tâche, partie client** : `RideAnonymization` sur `customer_phone`, `customer_name`, `customer_language`, `driver_note`, repères, `anonymized_at`, `revision`. Propriétés, contrôles au démarrage (sections 5.2 et 5.6). Tests avec horloge simulée :
   - bornes : une course dont l'horodatage de départ est 12 mois moins une milliseconde avant l'heure du cœur est gardée, 12 mois plus une milliseconde est anonymisée ;
   - idempotence : deuxième passe sans effet, `revision` avancée une seule fois ;
   - lots : `batch-size + 1` courses dues traitées en une passe, en deux transactions ;
   - concurrence : une course verrouillée par une autre transaction est sautée puis traitée à la passe suivante ;
   - invariants : `version`, nombre de lignes de `ride_events`, montants de `rides`, lignes de `payments` et de `cash_handovers` identiques avant et après ;
   - journal : le message ne contient ni numéro, ni nom, ni coordonnée, ni identifiant de course (capture du journal) ;
   - démarrage refusé si la durée dépasse 12 mois, si elle ne dépasse pas 364 jours (maximum de `unpaidRideListingDays`), ou si une durée de réponses mémorisées l'atteint.
3. **Tâche, partie départ et arrivée**, après la réponse à la question 2 : migration complémentaire (option A : `pickup_point` nullable et `rides_pickup_ck` ; option B : données du mécanisme d'arrondi), extension de `rides_anonymized_ck` et de la garde. Tests : course hélée sans destination, course avec et sans repère, point situé à la limite de deux quartiers (option B), course anonymisée relue par `getRide`.
4. **Lecture et effets** : `RideRepository` et `RideViews` acceptent les champs nuls ; `sendRideReceiptSms` répond `422 RECEIPT_RECIPIENT_UNKNOWN` ; l'envoi automatique du reçu se termine sans rejeu ; `listRides` par numéro n'inclut pas les courses anonymisées. Tests d'API sur une course anonymisée, par rôle (opérateur, gestionnaire, support, passager). Après la pull request de contrat (section 6).
5. **Prérequis** (pull requests séparées, déjà dues) : purge des estimations de prix (ADR 0035), purge des positions (ADR 0022).

## 8. Questions ouvertes

Elles sont à trancher par le product owner titulaire ; les questions 2 et 5 demandent aussi l'avis de l'agent `conformite`. Aucune n'est tranchée par ce document.

1. **Point de départ des 12 mois.**
   - A : fin de la course — passage à `TERMINEE` (lu dans `ride_events`), annulation (`cancelled_at`), création pour une course jamais terminée ; c'est la référence de la décision 9 de l'ADR 0061 (« 90 jours après la fin de la course »).
   - B : création de la course (`created_at`), pour toutes.
   - Recommandation : **B**. Écart de quelques minutes avec A pour une course normale, toujours dans le sens le plus protecteur ; une seule colonne, indexée, sans relecture du journal ; couvre sans règle à part les courses restées dans un statut non terminal. Le paiement tardif n'est pas concerné : il ne touche pas aux données effacées. Limite de B : avec `unpaidRideListingDays` réglé à son maximum (364 jours), une course terminée plus d'un jour après sa création pourrait être anonymisée en restant dans la liste des courses non payées ; avec la valeur décidée de 90 jours, le cas ne se présente pas.
2. **Départ et arrivée : suppression ou arrondi au quartier** (la politique publiée admet les deux).
   - A : suppression (points, libellés et repères nuls). Simple, sans donnée de référence, résultat sans lieu. Coût : `pickup_point` devient nullable en base et `Ride.pickup` dans le contrat, changement incompatible pour les trois clients.
   - B : arrondi. Mécanismes possibles :
     - B1, repère le plus proche parmi les 60 repères de `landmarks` (V20), point du repère et son quartier (`neighborhood`, un repère sans quartier) : données déjà là, mais répartition inégale (13 repères à l'Escale) et aucun arrondi quand le départ est le repère lui-même ;
     - B2, point de quartier le plus proche : nouvelle table de référence des quartiers, tirée des 31 points de quartier d'OpenStreetMap relevés par `docs/cartographie/couverture-osm-ziguinchor.md` (aucun contour : rattachement approximatif), liste à valider par le product owner comme les repères ; c'est la lecture la plus proche du texte publié ;
     - B3, grille de coordonnées (pas fixe en degrés, sans libellé) : sans donnée, mais le pas est une valeur à choisir et le résultat n'est pas un « quartier ».
   - Recommandation : **A**. Aucune story du lot 1 n'utilise le lieu d'une course passée de plus de 12 mois (pas de travail spéculatif) ; minimisation complète ; pas de jeu de données nouveau à valider. Si une statistique par quartier est voulue, **B2**.
3. **Statistiques attendues sur les courses anonymisées.** Seule la réponse à cette question peut justifier l'option B de la question 2. Options : A, aucune statistique de lieu (nombres et montants seulement) ; B, demande par quartier. Recommandation : **A** au lot 1.
4. **Signaler l'anonymisation dans l'API** (`Ride.anonymizedAt`, facultatif et nullable, back-office seulement).
   - A : ajouter le champ (évolution compatible du contrat) ; le back-office affiche « Données du client supprimées » au lieu de champs vides inexpliqués.
   - B : ne rien ajouter ; les champs nuls suffisent.
   - Recommandation : **A**.
5. **Motif d'annulation** (`rides.cancellation_reason`, texte libre) : la politique ne le cite pas, la conformité limite l'échéance à (a) et (b), mais la migration V13 dit que sa conservation « suit celle de la course ».
   - A : garder le motif tel quel ;
   - B : l'effacer à 12 mois (`RideCancellationInfo.reason` nullable, changement incompatible du contrat, et `rides_cancellation_ck` adaptée) ;
   - C : le remplacer par un texte fixe, choisi par le product owner (contrat inchangé).
   - Recommandation : **B**, regroupé avec le changement de contrat de la question 2 si l'option A y est retenue ; sinon **C**. Avis de la conformité attendu.
6. **Courses restées dans un statut non terminal** (`DEMANDEE`, `RECHERCHE`, `DISPATCH_OPERATEUR`, `ACCEPTEE`, `SUR_PLACE`, `EN_COURSE`) depuis plus de 12 mois.
   - A : les anonymiser comme les autres ;
   - B : les exclure et les signaler à l'exploitation.
   - Recommandation : **A** : la politique annonce 12 mois sans exception ; une telle course est une anomalie, que la fermeture du service oublié (ADR 0061, « Ce qui reste ouvert ») doit empêcher en amont.
7. **Durée de conservation de la course anonymisée** (montants, statuts, dates, chauffeur, véhicule). Aucun document ne la fixe. Options : A, durée légale des pièces comptables (comme les paiements, politique §7), puis suppression ; B, sans limite. Recommandation : **A**, durée à faire préciser par le juriste. Hors de la tâche de cette issue ; une suppression demandera de traiter `payments` et `ride_events` dans le même mouvement.

## 9. Points d'attention pour la conformité

1. L'ADR 0022 (« positions liées à une course conservées avec la course ») suppose un rattachement qui n'existe pas en base (section 5.7).
2. Une course commandée depuis l'app gardera `passenger_id` après l'anonymisation : la course est alors pseudonyme, pas anonyme, tant que le compte existe. La politique n'annonce que l'effacement du départ, de l'arrivée, du nom et du numéro ; le sort de ce lien à la suppression du compte relève de L1-ACC-03 (#93).
3. `ride_events.actor_user_id` et `rides.cancelled_by_user_id` gardent l'identifiant du compte auteur (passager, chauffeur, opérateur) ; même remarque.
