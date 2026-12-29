# Anonymisation des courses à 12 mois — modèle

- Statut : questions tranchées par l'ADR 0063 (décisions 11 à 17 et 19, 19 novembre 2026), qui prime sur ce document en cas d'écart (issue #322, partie architecte). Les options retenues sont indiquées au §8.
- Date : 17 novembre 2026
- Sources : politique de confidentialité publiée (`docs/conformite/politique-confidentialite-site.md`, §7, ligne « Courses »), ADR 0022 (positions liées à une course), ADR 0030 (point 3, courses : 12 mois), ADR 0035 (point 3, purge des estimations), ADR 0047 (point 6, réponses mémorisées : 30 jours), ADR 0061 (décisions 8 et 9), registre des traitements (T2), migrations V8 à V31 du cœur, contrat 3.8.0 (`docs/api/openapi.yaml`).
- Avis de la conformité dans l'issue #322 : une seule échéance, 12 mois, qui couvre (a) le nom et le numéro du client d'une course saisie par l'opérateur et (b) le départ et l'arrivée précis de toute course. La sortie de la liste des courses non payées à 90 jours (ADR 0061, décision 9) n'est pas une anonymisation et reste hors de ce document.

## 1. Objet et règle

La politique publiée annonce : « Courses : 12 mois ; ensuite, le départ et l'arrivée sont supprimés ou arrondis au quartier, et le nom et le numéro du client d'une commande par téléphone sont supprimés ». Le cœur ne le fait pas aujourd'hui : aucune tâche ne touche aux courses passées, et la contrainte `rides_operator_ck` (V11) exige un numéro sur toute course d'origine `OPERATEUR`.

La course elle-même reste : elle porte les montants, les statuts et les horodatages dont ont besoin la caisse, les paiements, les remboursements, les remises de caisse et les statistiques. L'anonymisation est donc une **mise à jour en place** de la ligne `rides`, faite une seule fois, par une tâche planifiée du module `ride`, et jamais une suppression de la course.

**Portée exacte du mot « anonymisation ».** Le terme reprend celui de la politique et de l'issue, mais le résultat n'est pas anonyme au sens strict : il est **pseudonymisé**. La course gardée conserve des identifiants de personnes : `driver_id` (chauffeur), `cancelled_by_user_id` (auteur d'une annulation), `ride_events.actor_user_id` (auteur de chaque transition), et plus tard `passenger_id` (compte passager, L1-RID-01), ainsi que ses horodatages, son véhicule et son service. Croisées avec d'autres données (annuaire des comptes, positions du tricycle tant qu'elles existent, section 2.2), ces valeurs permettent de rattacher la course à une personne. Ce qui est garanti à 12 mois est donc l'effacement du nom et du numéro du client et du départ et de l'arrivée précis, pas l'impossibilité de toute ré-identification. La course pseudonymisée reste une donnée personnelle, soumise à sa propre durée de conservation (question 7) ; le registre des traitements doit la décrire ainsi.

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
| `vehicle_positions` (hypertable) | V9 | positions du tricycle, liées au véhicule et au service, **pas à la course** (aucune colonne `ride_id`) | **Redonne le départ et l'arrivée** : le point de `vehicle_positions`, croisé avec le véhicule (`vehicle_id`) et les heures de la course gardée (`accepted_at`, `started_at`, `completedAt` lu dans `ride_events`), restitue le trajet, donc le départ et l'arrivée précis, même après l'effacement des colonnes de `rides`. ADR 0022 : points en service gardés 3 mois puis remplacés par des agrégats sans identifiant de chauffeur ni de véhicule. Aucune purge n'est écrite à ce jour (partie 2 de L1-TRK-01) : **condition préalable**, section 5.7. |
| `alerts.position`, `alerts.ride_id` | V22, V31 | position du déclenchement d'une alerte `SAFETY`, rattachée à la course | durée propre aux alertes de sécurité (« 12 mois après leur clôture », politique §7 ; #59). Hors périmètre : l'anonymisation de la course ne touche pas au registre de `tracking`. |
| `payments.discrepancy_reason` | V21 | motif d'écart, texte libre | pièce comptable (T5, « durée légale », politique §7). Hors périmètre. |
| `event_publication.serialized_event` | V16 | événements entre modules ; `RideStatusChanged`, `RideShareLinkSmsRequested`, `RideReceiptSmsRequested` ne portent que des identifiants (evenements-modules.md, règle 6) ; publications terminées supprimées à la complétion (règle 11) | rien à faire. |

### 2.3 Données qui n'existent pas encore en base

À la date du document, aucune migration ne crée : lien de partage, reçu, journal des SMS et notifications, usage de code promotionnel, compte passager rattaché à la course (`passenger_id`), tracé de course. Règles à respecter par les stories qui les créeront :

- **Reçu** (L1-PAY-04) : la politique annonce les reçus « sans départ ni arrivée » pour leur durée légale. Le reçu ne copie donc pas `pickupLabel` et `dropoffLabel` dans sa propre table : `getRideReceipt` les relit sur la course, et ils deviennent nuls après l'anonymisation (le schéma `Receipt` les déclare déjà nullables).
- **Journal des SMS** : 3 mois, numéro masqué, sans texte (ADR 0030) : expiré avant 12 mois, rien à faire ici.
- **Lien de partage** : le numéro du destinataire n'est pas conservé après l'envoi (registre, R26 ; question 133 de `docs/api/README.md`, ouverte dans l'issue #822) ; le lien est valable 2 heures depuis sa création et s'arrête au plus tard 15 minutes après le passage de la course à `TERMINEE` ou `ANNULEE` (décision du product owner titulaire du 28 décembre 2026, contrat 3.36.0). La vue publique ne porte ni départ ni arrivée : rien n'y est à effacer à l'anonymisation.
- **Position d'un événement de course** (`RideEvent.position` du contrat, « Événement de course » de la section 5 du dossier) : si une colonne est ajoutée à `ride_events`, elle entre dans l'anonymisation dans la même pull request. `ride_events` est en ajout seul (`afterMigrate.sql` retire `UPDATE` à `fidju_app`) : la migration devra accorder `UPDATE` sur cette seule colonne, sur le modèle de `fares.effective_until`.
- **Tracé de course** ou toute table qui rattache des positions à une course (ADR 0022) : même règle, effacé ou arrondi avec la course.
- **`passenger_id`** (course commandée depuis l'app, L1-RID-01) : identifiant de compte, ni nom ni numéro ; le nom et le numéro restent dans l'annuaire des comptes, avec la durée du compte. Hors de la ligne « Courses » de la politique ; voir section 6, point d'attention 2.

### 2.4 Journaux et sauvegardes

- **Journaux applicatifs** : les commentaires des migrations V10, V11 et V13 fixent que départ, arrivée, libellés, numéro, nom, indication et motif ne sont **jamais journalisés** par le cœur. Les journaux techniques sont gardés 30 jours. La tâche d'anonymisation ne journalise que des nombres (section 5.5).
- **Journal du serveur PostgreSQL** : une violation de contrainte de vérification y écrit, par défaut, une ligne `DETAIL: Failing row contains (…)` avec **toutes les valeurs de la ligne refusée** (numéro, nom, coordonnées, libellés). Le cœur ne la maîtrise pas, et cela vaut pour toute écriture refusée de `rides`, pas seulement pour la tâche. Mesure à demander à l'agent `devops` (dossier `infra/`) : réglage `log_error_verbosity = terse`, qui retire les lignes `DETAIL` du journal du serveur, et durée de ce journal alignée sur les journaux techniques (30 jours). Une ligne déjà écrite y reste jusqu'à sa rotation.
- **Sauvegardes** : 30 jours glissants (ADR 0030, point 3). Une course anonymisée garde sa forme d'avant dans les sauvegardes jusqu'à leur rotation, soit au plus 30 jours après l'anonymisation ; la politique (§7) le dit déjà (« Une donnée supprimée reste dans les sauvegardes jusqu'à la fin de leur rotation »). Une restauration ramène des courses non anonymisées : la tâche les traite à sa passe suivante, puisque la sélection ne dépend que de `anonymized_at` et de l'échéance.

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

Pour la supervision (« un échec répété apparaît »), le cœur tient quatre mesures Micrometer. Elles ne touchent ni la santé ni la disponibilité (`readiness`), et aucune étiquette ne porte de donnée d'une course.

| Mesure | Type | Contenu |
| --- | --- | --- |
| `fidju.ride.anonymization.failures` | compteur | passes en échec ; étiquette `constraint` (nom de la contrainte, ou `inconnue`) |
| `fidju.ride.anonymization.rides` | compteur | courses anonymisées, lots validés avant un échec compris |
| `fidju.ride.anonymization.failures.consecutive` | jauge | passes en échec d'affilée ; 0 après une passe réussie |
| `fidju.ride.anonymization.last.success` | jauge | fin de la dernière passe réussie, en secondes depuis l'époque ; `NaN` tant qu'aucune |

Les jauges vivent en mémoire et repartent à zéro au redémarrage. Une `Error` Java (mémoire épuisée, par exemple) n'est pas comptée en échec : l'âge de `last.success` sert de filet. Collecte (#832) : le cœur envoie ces mesures en OTLP à un collecteur du réseau interne, sans route Actuator de plus ; l'envoi reste désactivé tant que ce collecteur n'est pas posé (`infra/recette/README.md`, « Collecte des mesures »). Le collecteur en recette et le seuil d'alerte restent à `devops`.

### 5.6 Invariant avec les réponses mémorisées

Les réponses mémorisées sont supprimées à 30 jours (ADR 0047, point 6), à 24 heures pour `pricing` (ADR 0035). Toute table de réponses mémorisées qui recopie une course ou l'un de ses champs visés garderait, si sa durée était allongée au-delà de 12 mois, une copie non anonymisée. Aujourd'hui : `ride_idempotent_requests` (la course), `payment_idempotent_requests` (paiement d'une course), `pricing_idempotent_requests` (points de l'estimation reprise), `safety_idempotent_requests` (alerte d'une course, avec sa position). Pour ne dépendre d'aucun inventaire à tenir à jour, le contrôle porte sur **toutes** les tables de réponses mémorisées du cœur : le cœur refuse de démarrer si l'une des durées `fidju.<module>.idempotent-responses.retention` (`account`, `driver`, `payment`, `pricing`, `ride`, `safety`, `tracking`, et tout module qui en ajoutera une) atteint la durée d'anonymisation. Une nouvelle table de réponses mémorisées entre dans ce contrôle dans la pull request qui la crée ; le test de démarrage les énumère toutes.

### 5.7 Conditions préalables, avant toute donnée réelle

L'anonymisation de `rides` ne tient pas la promesse de la politique si d'autres tables gardent le départ, l'arrivée ou le numéro. Deux purges sont donc des **conditions avant toute donnée réelle**, au même titre que l'anonymisation elle-même :

- **Purge des positions à 3 mois** (ADR 0022) : non écrite. Le croisement de `vehicle_positions` (`vehicle_id`, `recorded_at`, `point`, `shift_id`) avec le véhicule et les heures de la course gardée redonne son trajet, donc son départ et son arrivée (section 2.2). Sans cette purge, les points en service restent sans limite et l'effacement des colonnes de `rides` est contourné. Elle reste propre à `tracking` (politique de rétention TimescaleDB, remplacement par des agrégats sans identifiant de chauffeur ni de véhicule).
- **Purge des estimations de prix 24 heures après `expires_at`** (ADR 0035, point 3) : non écrite dans le cœur. Sans elle, `price_estimates` garde le numéro du client et les points d'une course opérateur au-delà de 12 mois. Elle reste propre à `pricing` (aucune écriture de `ride` dans la table d'un autre module).

L'ADR 0022 dit aussi « positions liées à une course conservées avec la course ». Aucune table ne rattache aujourd'hui de positions à une course : la purge à 3 mois couvre donc tous les points en service, ceux d'une course compris. Si une story crée ce rattachement, elle applique la section 2.3 (positions effacées ou arrondies avec la course à 12 mois).

### 5.8 Effets sur les autres traitements

- **Reçu par SMS d'une course `OPERATEUR` anonymisée** (passage tardif à `PAYEE`, ou `sendRideReceiptSms`) : plus de numéro. `sendRideReceiptSms` répond `422 RECEIPT_RECIPIENT_UNKNOWN`, comme pour une course hélée ; l'envoi automatique est abandonné sans erreur ni rejeu (la publication de `RideReceiptSmsRequested` doit se terminer, pas rester en échec au registre).
- **Liste des courses non payées** : une course y est déjà sortie depuis 9 mois (90 jours, ADR 0061) ; rien à faire.
- **Historique « Mes courses »** du passager et vues du back-office : départ et arrivée nuls ou arrondis, sans erreur d'affichage (travail des agents `mobile` et `backoffice` une fois le contrat aligné).

## 6. Effets sur le contrat d'API (propositions, à faire dans une pull request dédiée de l'architecte)

**Porté par le contrat 3.12.0** (ADR 0063, décisions 11 à 17) : options A des questions 2 et 4, option B de la question 5. Forme retenue : un champ effacé qui n'était pas nullable devient absent (`Ride.pickup`, `RideCancellationInfo.reason`, tous deux retirés de `required`), un champ déjà nullable vaut `null` ; `Ride.anonymizedAt` ajouté. Détail dans la description du schéma `Ride` (« Course anonymisée ») et dans l'historique des versions de `docs/api/README.md`. Le tableau ci-dessous garde les constats faits sur le contrat 3.8.0.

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

**Activation unique de la tâche.** La sélection (`anonymized_at IS NULL`) et la garde `rides_anonymized_guard` empêchent de revenir sur une course déjà anonymisée. Si la tâche tournait après la partie 2 seule, elle poserait `anonymized_at` sans toucher au départ ni à l'arrivée, et la partie 3 ne pourrait plus les traiter. Choix retenu : **les parties 2 et 3 sont relues dans deux pull requests, mais la tâche n'est planifiée qu'à la partie 3**. La partie 2 livre l'anonymisation des données du client comme une méthode testée directement, sans `@Scheduled` ni déclenchement par configuration ; la partie 3 complète la même mise à jour (une seule instruction `UPDATE` par lot, données du client et lieux ensemble), porte `rides_anonymized_ck` et la garde à leur forme complète, et seulement alors planifie la tâche. Justification : aucune base, de recette comme de production, ne contient jamais une course marquée anonymisée avec un départ précis ; la garde reste stricte, sans exception de rattrapage qui affaiblirait l'irréversibilité ; aucune donnée réelle n'existe avant la partie 3, qui doit de toute façon précéder l'ouverture (ADR 0061, décision 8). Un rattrapage dans la partie 3 aurait demandé un second marqueur ou une exception dans la garde, pour un état intermédiaire sans utilité.

1. **Migration, partie indépendante des questions** : colonne `anonymized_at`, nouvelle `rides_operator_ck` (forme de la section 4.2 adaptée à l'option retenue, ou forme B par défaut si la migration précède la réponse, puis élargie), `rides_anonymized_ck` limitée aux colonnes du client et aux repères, garde `rides_anonymized_guard`, index `rides_anonymization_due_idx`. Tests de migration sur base réelle (Testcontainers, comme les tests de V18) :
   - une course `OPERATEUR` sans numéro et non anonymisée est toujours refusée ; anonymisée, elle est acceptée ;
   - `rides_anonymized_ck` refuse une course anonymisée qui garde un numéro, un nom, une langue, une indication ou un repère ;
   - la garde refuse la remise à `NULL` de `anonymized_at` et la réécriture d'un numéro, pour `fidju_app` comme pour le propriétaire ; elle laisse passer un changement de statut et de révision.
2. **Anonymisation, partie client, sans planification** : `RideAnonymization` sur `customer_phone`, `customer_name`, `customer_language`, `driver_note`, repères, `anonymized_at`, `revision`. Propriétés, contrôles au démarrage (sections 5.2 et 5.6). Tests avec horloge simulée :
   - bornes : une course dont l'horodatage de départ est 12 mois moins une milliseconde avant l'heure du cœur est gardée, 12 mois plus une milliseconde est anonymisée ;
   - idempotence : deuxième passe sans effet, `revision` avancée une seule fois ;
   - lots : `batch-size + 1` courses dues traitées en une passe, en deux transactions ;
   - concurrence : une course verrouillée par une autre transaction est sautée puis traitée à la passe suivante ;
   - invariants : `version`, nombre de lignes de `ride_events`, montants de `rides`, lignes de `payments` et de `cash_handovers` identiques avant et après ;
   - journal : le message ne contient ni numéro, ni nom, ni coordonnée, ni identifiant de course (capture du journal) ;
   - démarrage refusé si la durée dépasse 12 mois, si elle ne dépasse pas 364 jours (maximum de `unpaidRideListingDays`), ou si une durée de réponses mémorisées l'atteint.
3. **Anonymisation, partie départ et arrivée, et planification de la tâche**, après la réponse à la question 2 : migration complémentaire (option A : `pickup_point` nullable et `rides_pickup_ck` ; option B : données du mécanisme d'arrondi), extension de `rides_anonymized_ck` et de la garde, `@Scheduled` (section 5.3). Test supplémentaire : une course est traitée en une seule fois, client et lieux ensemble, et aucune course n'est marquée anonymisée avec un point précis. Tests : course hélée sans destination, course avec et sans repère, point situé à la limite de deux quartiers (option B), course anonymisée relue par `getRide`.
4. **Lecture et effets** : `RideRepository` et `RideViews` acceptent les champs nuls ; `sendRideReceiptSms` répond `422 RECEIPT_RECIPIENT_UNKNOWN` ; l'envoi automatique du reçu se termine sans rejeu ; `listRides` par numéro n'inclut pas les courses anonymisées. Tests d'API sur une course anonymisée, par rôle (opérateur, gestionnaire, support, passager). Après la pull request de contrat (section 6).
5. **Conditions préalables** (pull requests séparées, déjà dues, fusionnées avant toute donnée réelle ; section 5.7) : purge des positions à 3 mois (ADR 0022, `tracking`), purge des estimations de prix (ADR 0035, `pricing`). Hors de `backend` : réglage du journal du serveur PostgreSQL par `devops` (section 2.4).

## 8. Questions ouvertes

**Tranchées par l'ADR 0063** (19 novembre 2026, « tout recommandé ») : question 1, B ; question 2, A ; question 3, A ; question 4, A ; question 5, B ; question 6, A ; question 7, A, durée légale à faire préciser par un juriste. Le motif d'écart et le commentaire de remise sont gardés avec les pièces comptables (décision 19). Le texte ci-dessous garde l'énoncé d'origine des questions.

**Avis de l'agent `conformite`** (revue du commit `c5b3c52`, 17 novembre 2026) : question 1, d'accord avec B ; question 2, favorable à A ; question 4, d'accord avec A ; question 5, favorable à B, ou C à défaut ; question 6, d'accord avec A ; question 7, d'accord avec A. Le mécanisme B1 de la question 2 est écarté.

1. **Point de départ des 12 mois.**
   - A : fin de la course — passage à `TERMINEE` (lu dans `ride_events`), annulation (`cancelled_at`), création pour une course jamais terminée ; c'est la référence de la décision 9 de l'ADR 0061 (« 90 jours après la fin de la course »).
   - B : création de la course (`created_at`), pour toutes.
   - Recommandation : **B**. Écart de quelques minutes avec A pour une course normale, toujours dans le sens le plus protecteur ; une seule colonne, indexée, sans relecture du journal ; couvre sans règle à part les courses restées dans un statut non terminal. Le paiement tardif n'est pas concerné : il ne touche pas aux données effacées. Limite de B : avec `unpaidRideListingDays` réglé à son maximum (364 jours), une course terminée plus d'un jour après sa création pourrait être anonymisée en restant dans la liste des courses non payées ; avec la valeur décidée de 90 jours, le cas ne se présente pas.
2. **Départ et arrivée : suppression ou arrondi au quartier** (la politique publiée admet les deux).
   - A : suppression (points, libellés et repères nuls). Simple, sans donnée de référence, résultat sans lieu. Coût : `pickup_point` devient nullable en base et `Ride.pickup` dans le contrat, changement incompatible pour les trois clients.
   - B : arrondi. Mécanismes possibles :
     - B1, repère le plus proche parmi les 60 repères de `landmarks` (V20) : **écarté**. Un repère n'est pas un quartier, et un départ choisi sur un repère ne serait pas arrondi du tout (son point est déjà celui du repère) ; s'y ajoutent une répartition inégale (13 repères à l'Escale) et un repère sans quartier ;
     - B2, point de quartier le plus proche : nouvelle table de référence des quartiers, tirée des 31 points de quartier d'OpenStreetMap relevés par `docs/cartographie/couverture-osm-ziguinchor.md` (aucun contour : rattachement approximatif), liste à valider par le product owner comme les repères ; c'est la lecture la plus proche du texte publié ;
     - B3, grille de coordonnées (pas fixe en degrés, sans libellé) : sans donnée, mais le pas est une valeur à choisir et le résultat n'est pas un « quartier ».
   - Recommandation : **A**. Aucune story du lot 1 n'utilise le lieu d'une course passée de plus de 12 mois (pas de travail spéculatif) ; minimisation complète ; pas de jeu de données nouveau à valider. Si une statistique par quartier est voulue, **B2**. Avis de la conformité : favorable à A.
3. **Statistiques attendues sur les courses anonymisées.** Seule la réponse à cette question peut justifier l'option B de la question 2. Options : A, aucune statistique de lieu (nombres et montants seulement) ; B, demande par quartier. Recommandation : **A** au lot 1.
4. **Signaler l'anonymisation dans l'API** (`Ride.anonymizedAt`, facultatif et nullable, back-office seulement).
   - A : ajouter le champ (évolution compatible du contrat) ; le back-office affiche « Données du client supprimées » au lieu de champs vides inexpliqués.
   - B : ne rien ajouter ; les champs nuls suffisent.
   - Recommandation : **A**.
5. **Motif d'annulation** (`rides.cancellation_reason`, texte libre) : la politique ne le cite pas, la conformité limite l'échéance à (a) et (b), mais la migration V13 dit que sa conservation « suit celle de la course ».
   - A : garder le motif tel quel ;
   - B : l'effacer à 12 mois (`RideCancellationInfo.reason` nullable, changement incompatible du contrat, et `rides_cancellation_ck` adaptée) ;
   - C : le remplacer par un texte fixe, choisi par le product owner (contrat inchangé).
   - Recommandation : **B**, regroupé avec le changement de contrat de la question 2 si l'option A y est retenue ; sinon **C**. Avis de la conformité : favorable à B, ou C à défaut.
6. **Courses restées dans un statut non terminal** (`DEMANDEE`, `RECHERCHE`, `DISPATCH_OPERATEUR`, `ACCEPTEE`, `SUR_PLACE`, `EN_COURSE`) depuis plus de 12 mois.
   - A : les anonymiser comme les autres ;
   - B : les exclure et les signaler à l'exploitation.
   - Recommandation : **A** : la politique annonce 12 mois sans exception ; une telle course est une anomalie, que la fermeture du service oublié (ADR 0061, « Ce qui reste ouvert ») doit empêcher en amont.
7. **Durée de conservation de la course anonymisée** (montants, statuts, dates, chauffeur, véhicule). Aucun document ne la fixe. Options : A, durée légale des pièces comptables (comme les paiements, politique §7), puis suppression ; B, sans limite. Recommandation : **A**, durée à faire préciser par le juriste. Hors de la tâche de cette issue ; une suppression demandera de traiter `payments` et `ride_events` dans le même mouvement.

## 9. Points d'attention pour la conformité

1. L'ADR 0022 (« positions liées à une course conservées avec la course ») suppose un rattachement qui n'existe pas en base. Sans lui, les points en service de `vehicle_positions`, croisés avec le véhicule et les heures de la course gardée, redonnent son départ et son arrivée : la purge à 3 mois est une condition préalable avant toute donnée réelle (sections 2.2 et 5.7).
2. Une course commandée depuis l'app gardera `passenger_id` après l'anonymisation : la course reste pseudonymisée (section 1), pas anonyme, tant que le compte existe. La politique n'annonce que l'effacement du départ, de l'arrivée, du nom et du numéro ; le sort de ce lien à la suppression du compte relève de L1-ACC-03 (#93).
3. `ride_events.actor_user_id` et `rides.cancelled_by_user_id` gardent l'identifiant du compte auteur (passager, chauffeur, opérateur) ; même remarque.
