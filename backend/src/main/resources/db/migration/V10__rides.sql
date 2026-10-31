-- L1-RID-03, course hélée, partie 1 (issue #129) : socle du module ride.
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app viennent
-- des droits par défaut posés par infra/recette/postgres/roles-coeur.sh : aucun GRANT ici. Le journal des transitions
-- est rendu append-only par afterMigrate.sql. Les versions 8 et 9 sont réservées par d'autres pull requests (#120,
-- #126).
--
-- Colonnes : seulement les champs du schéma Ride du contrat (docs/api/openapi.yaml) qu'une course hélée renseigne,
-- plus l'identifiant de la version du tarif figée à la création (ADR 0007, CurrentFare). Les autres champs (passager,
-- client, estimation, code promotionnel, paiement, attribution, annulation) viendront avec les stories qui les
-- écrivent. Identifiants UUID v7 générés par le cœur, sans valeur par défaut ; instants en timestamptz ; montants en
-- bigint, francs CFA entiers ; points en geography(Point, 4326) (ADR 0015).

CREATE TABLE rides (
    id                  uuid                   NOT NULL,
    origin              varchar(10)            NOT NULL,
    status              varchar(20)            NOT NULL,
    version             bigint                 NOT NULL,
    revision            bigint                 NOT NULL,
    driver_id           uuid,
    vehicle_id          uuid,
    shift_id            uuid,
    pickup_point        geography(Point, 4326) NOT NULL,
    dropoff_point       geography(Point, 4326),
    dropoff_label       varchar(200),
    dropoff_landmark_id uuid,
    fare_id             uuid                   NOT NULL,
    announced_price_xof bigint                 NOT NULL,
    discount_xof        bigint                 NOT NULL,
    amount_due_xof      bigint                 NOT NULL,
    payment_method      varchar(15)            NOT NULL,
    created_at          timestamptz            NOT NULL,
    started_at          timestamptz,
    CONSTRAINT rides_pk PRIMARY KEY (id),
    CONSTRAINT rides_vehicle_fk FOREIGN KEY (vehicle_id) REFERENCES vehicles (id),
    CONSTRAINT rides_shift_fk FOREIGN KEY (shift_id) REFERENCES shifts (id),
    -- Pas de clé étrangère vers fares : une version du tarif ne se supprime jamais (déclencheur fares_history_guard,
    -- V3), et une clé étrangère ferait refuser TRUNCATE par PostgreSQL avant ce déclencheur, qui doit rester le seul
    -- motif de refus éprouvé pour le propriétaire de la table.
    -- RideOrigin, RideStatus et PaymentMethod du contrat.
    CONSTRAINT rides_origin_ck CHECK (origin IN ('APP', 'OPERATEUR', 'HELEE')),
    CONSTRAINT rides_status_ck CHECK (status IN ('DEMANDEE', 'RECHERCHE', 'DISPATCH_OPERATEUR', 'ACCEPTEE',
                                                 'SUR_PLACE', 'EN_COURSE', 'TERMINEE', 'PAYEE', 'ANNULEE')),
    CONSTRAINT rides_payment_method_ck CHECK (payment_method IN ('CASH', 'WAVE', 'ORANGE_MONEY')),
    -- version : numéro du dernier événement de course ; revision : compteur de toute modification. Tous deux propres à
    -- la course, partent de 1 ; une transition fait avancer les deux, donc revision n'est jamais sous version.
    CONSTRAINT rides_version_ck CHECK (version >= 1),
    CONSTRAINT rides_revision_ck CHECK (revision >= version),
    -- Montants : montant dû = prix annoncé - réduction, jamais négatif (schéma Ride, L1-PRC-02).
    CONSTRAINT rides_amounts_ck CHECK (
        announced_price_xof >= 0
        AND discount_xof >= 0
        AND discount_xof <= announced_price_xof
        AND amount_due_xof = announced_price_xof - discount_xof),
    -- Course hélée : chauffeur, véhicule et service connus dès la création ; pas de code promotionnel (tag pricing).
    CONSTRAINT rides_hailed_ck CHECK (
        origin <> 'HELEE'
        OR (driver_id IS NOT NULL AND vehicle_id IS NOT NULL AND shift_id IS NOT NULL AND discount_xof = 0)),
    -- Libellé et repère d'arrivée seulement avec un point d'arrivée (schéma Place : point obligatoire).
    CONSTRAINT rides_dropoff_place_ck CHECK (
        dropoff_point IS NOT NULL OR (dropoff_label IS NULL AND dropoff_landmark_id IS NULL)),
    -- Une course en cours a son heure de prise en charge.
    CONSTRAINT rides_started_ck CHECK (status <> 'EN_COURSE' OR started_at IS NOT NULL)
);

-- Une seule course active par chauffeur (RIDE_IN_PROGRESS, statuts ACCEPTEE, SUR_PLACE ou EN_COURSE du contrat), même
-- entre requêtes concurrentes : filet de sécurité derrière le contrôle du service, verrouillé pendant la création.
CREATE UNIQUE INDEX rides_active_driver_uk ON rides (driver_id)
    WHERE status IN ('ACCEPTEE', 'SUR_PLACE', 'EN_COURSE');

-- Courses d'un chauffeur et d'un service (consultation, statistiques du service à venir).
CREATE INDEX rides_driver_created_at_idx ON rides (driver_id, created_at DESC, id DESC);
CREATE INDEX rides_shift_idx ON rides (shift_id);

COMMENT ON TABLE rides IS 'Courses et leur statut courant (module ride, L1-RID-03).';
COMMENT ON COLUMN rides.driver_id IS 'Chauffeur : identifiant du compte Keycloak (sub du jeton, ADR 0015).';
COMMENT ON COLUMN rides.pickup_point IS 'Départ (donnée de position : jamais journalisée).';
COMMENT ON COLUMN rides.dropoff_point IS 'Arrivée ; NULL pour une course hélée tant que la destination n''est pas saisie.';
COMMENT ON COLUMN rides.dropoff_landmark_id IS 'Repère choisi (Place.landmarkId), tel que reçu.';
COMMENT ON COLUMN rides.fare_id IS 'Version du tarif en vigueur à la création, dont le prix annoncé est repris (ADR 0007).';
COMMENT ON COLUMN rides.created_at IS 'Heure de réception de la création par le serveur.';
COMMENT ON COLUMN rides.started_at IS 'Heure de réception du passage à EN_COURSE par le serveur.';

-- Journal des transitions de statut (schéma RideEvent du contrat) : une ligne par transition, création comprise,
-- jamais modifiée (droits réduits par afterMigrate.sql). sequence est le rang de l'événement dans la course, égal à
-- Ride.version après cet événement.
CREATE TABLE ride_events (
    id            uuid        NOT NULL,
    ride_id       uuid        NOT NULL,
    sequence      bigint      NOT NULL,
    from_status   varchar(20),
    to_status     varchar(20) NOT NULL,
    actor_user_id uuid,
    actor_role    varchar(20) NOT NULL,
    occurred_at   timestamptz,
    recorded_at   timestamptz NOT NULL,
    CONSTRAINT ride_events_pk PRIMARY KEY (id),
    CONSTRAINT ride_events_ride_fk FOREIGN KEY (ride_id) REFERENCES rides (id),
    CONSTRAINT ride_events_ride_sequence_uk UNIQUE (ride_id, sequence),
    CONSTRAINT ride_events_sequence_ck CHECK (sequence >= 1),
    CONSTRAINT ride_events_from_status_ck CHECK (from_status IS NULL OR from_status IN ('DEMANDEE', 'RECHERCHE',
        'DISPATCH_OPERATEUR', 'ACCEPTEE', 'SUR_PLACE', 'EN_COURSE', 'TERMINEE', 'PAYEE', 'ANNULEE')),
    CONSTRAINT ride_events_to_status_ck CHECK (to_status IN ('DEMANDEE', 'RECHERCHE', 'DISPATCH_OPERATEUR',
        'ACCEPTEE', 'SUR_PLACE', 'EN_COURSE', 'TERMINEE', 'PAYEE', 'ANNULEE')),
    -- L'événement de création est le seul sans statut de départ.
    CONSTRAINT ride_events_creation_ck CHECK ((sequence = 1) = (from_status IS NULL)),
    CONSTRAINT ride_events_transition_ck CHECK (from_status IS NULL OR from_status <> to_status),
    -- Actor.role du contrat ; une action du système n'a pas de compte auteur, toute autre en a un.
    CONSTRAINT ride_events_actor_role_ck CHECK (actor_role IN ('PASSENGER', 'DRIVER', 'OPERATOR', 'FLEET_MANAGER',
        'SUPPORT', 'ADMIN', 'SYSTEM')),
    CONSTRAINT ride_events_actor_ck CHECK ((actor_role = 'SYSTEM') = (actor_user_id IS NULL))
);

COMMENT ON TABLE ride_events IS 'Journal des transitions de statut des courses (RideEvent), en ajout seul.';
COMMENT ON COLUMN ride_events.actor_user_id IS 'Auteur : identifiant du compte Keycloak ; NULL pour le système.';
COMMENT ON COLUMN ride_events.occurred_at IS 'Heure de l''action sur l''appareil, si elle a été mise en file.';
COMMENT ON COLUMN ride_events.recorded_at IS 'Heure d''enregistrement par le serveur.';

-- Réponses mémorisées des requêtes du module portant un en-tête Idempotency-Key (section « Idempotence » du contrat),
-- sur le modèle de driver_idempotent_requests (V5). Une ligne par appelant et par clé.
CREATE TABLE ride_idempotent_requests (
    id              uuid        NOT NULL,
    caller_id       uuid        NOT NULL,
    idempotency_key uuid        NOT NULL,
    operation       varchar(40) NOT NULL,
    request_hash    bytea       NOT NULL,
    response_status integer     NOT NULL,
    response_body   text        NOT NULL,
    created_at      timestamptz NOT NULL,
    CONSTRAINT ride_idempotent_requests_pk PRIMARY KEY (id),
    CONSTRAINT ride_idempotent_requests_caller_key_uk UNIQUE (caller_id, idempotency_key),
    -- Empreinte SHA-256 de l'opération et du corps.
    CONSTRAINT ride_idempotent_requests_request_hash_ck CHECK (octet_length(request_hash) = 32),
    CONSTRAINT ride_idempotent_requests_response_status_ck CHECK (response_status BETWEEN 200 AND 499)
);

COMMENT ON TABLE ride_idempotent_requests IS
    'Réponses mémorisées des opérations du module ride par clé Idempotency-Key (L1-RID-03).';
COMMENT ON COLUMN ride_idempotent_requests.caller_id IS 'Appelant : identifiant du compte Keycloak (sub du jeton).';
