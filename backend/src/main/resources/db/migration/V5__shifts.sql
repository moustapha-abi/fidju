-- L1-DRV-01, prise et fin de service, partie 1 (issue #107).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app (SELECT,
-- INSERT, UPDATE, DELETE) viennent des droits par défaut posés par infra/recette/postgres/roles-coeur.sh : aucun
-- GRANT ici.
--
-- Colonnes : champs du schéma Shift du contrat (docs/api/openapi.yaml) et heure de l'action sur l'appareil
-- (occurredAt de ShiftOpen et ShiftClose), conservée à côté de l'heure de réception du serveur (ADR 0015, point 6).
-- Identifiants UUID v7 générés par le cœur, sans valeur par défaut ; instants en timestamptz ; kilométrages en
-- bigint.

CREATE TABLE shifts (
    id                uuid        NOT NULL,
    driver_id         uuid        NOT NULL,
    vehicle_id        uuid        NOT NULL,
    status            varchar(10) NOT NULL,
    started_at        timestamptz NOT NULL,
    start_odometer_km bigint      NOT NULL,
    start_occurred_at timestamptz,
    ended_at          timestamptz,
    end_odometer_km   bigint,
    end_occurred_at   timestamptz,
    CONSTRAINT shifts_pk PRIMARY KEY (id),
    CONSTRAINT shifts_vehicle_fk FOREIGN KEY (vehicle_id) REFERENCES vehicles (id),
    -- ShiftStatus du contrat.
    CONSTRAINT shifts_status_ck CHECK (status IN ('OPEN', 'CLOSED')),
    CONSTRAINT shifts_start_odometer_km_ck CHECK (start_odometer_km >= 0),
    -- Fin de service jamais inférieure au début (ODOMETER_INVALID de closeShift).
    CONSTRAINT shifts_end_odometer_km_ck CHECK (end_odometer_km IS NULL OR end_odometer_km >= start_odometer_km),
    -- Un service fermé a son heure et son kilométrage de fin ; un service ouvert n'en a pas (ni heure de fin sur
    -- l'appareil).
    CONSTRAINT shifts_closure_ck CHECK (
        (status = 'CLOSED') = (ended_at IS NOT NULL)
        AND (ended_at IS NULL) = (end_odometer_km IS NULL)
        AND (end_occurred_at IS NULL OR ended_at IS NOT NULL)),
    CONSTRAINT shifts_ended_after_started_ck CHECK (ended_at IS NULL OR ended_at >= started_at)
);

-- Un seul service ouvert par chauffeur (SHIFT_ALREADY_OPEN) et un seul par véhicule (VEHICLE_IN_SHIFT), même entre
-- requêtes concurrentes.
CREATE UNIQUE INDEX shifts_open_driver_uk ON shifts (driver_id) WHERE status = 'OPEN';
CREATE UNIQUE INDEX shifts_open_vehicle_uk ON shifts (vehicle_id) WHERE status = 'OPEN';

-- Liste des services (listShifts) : heure d'ouverture décroissante, puis identifiant.
CREATE INDEX shifts_started_at_idx ON shifts (started_at DESC, id DESC);
-- Dernier service d'un véhicule (dernier kilométrage connu) et filtres par véhicule ou par chauffeur.
CREATE INDEX shifts_vehicle_started_at_idx ON shifts (vehicle_id, started_at DESC, id DESC);
CREATE INDEX shifts_driver_started_at_idx ON shifts (driver_id, started_at DESC, id DESC);

COMMENT ON TABLE shifts IS 'Services des chauffeurs : prise et fin de service (L1-DRV-01).';
COMMENT ON COLUMN shifts.driver_id IS 'Chauffeur : identifiant du compte Keycloak (sub du jeton, ADR 0015).';
COMMENT ON COLUMN shifts.started_at IS 'Heure de réception de l''ouverture par le serveur.';
COMMENT ON COLUMN shifts.start_occurred_at IS 'Heure de l''ouverture sur l''appareil, si elle a été mise en file.';
COMMENT ON COLUMN shifts.ended_at IS 'Heure de réception de la fermeture par le serveur.';
COMMENT ON COLUMN shifts.end_occurred_at IS 'Heure de la fermeture sur l''appareil, si elle a été mise en file.';

-- Réponses mémorisées des requêtes du module portant un en-tête Idempotency-Key (section « Idempotence » du contrat).
-- Une ligne par appelant et par clé : le rejeu avec le même corps renvoie la réponse mémorisée ; une autre requête sous
-- la même clé est refusée (IDEMPOTENCY_KEY_REUSED). Seules les réponses 2xx et les erreurs métier 4xx sont
-- mémorisées ; aucune réponse du module ne contient de secret.
CREATE TABLE driver_idempotent_requests (
    id              uuid        NOT NULL,
    caller_id       uuid        NOT NULL,
    idempotency_key uuid        NOT NULL,
    operation       varchar(40) NOT NULL,
    request_hash    bytea       NOT NULL,
    response_status integer     NOT NULL,
    response_body   text        NOT NULL,
    created_at      timestamptz NOT NULL,
    CONSTRAINT driver_idempotent_requests_pk PRIMARY KEY (id),
    CONSTRAINT driver_idempotent_requests_caller_key_uk UNIQUE (caller_id, idempotency_key),
    -- Empreinte SHA-256 de l'opération et du corps.
    CONSTRAINT driver_idempotent_requests_request_hash_ck CHECK (octet_length(request_hash) = 32),
    CONSTRAINT driver_idempotent_requests_response_status_ck CHECK (response_status BETWEEN 200 AND 499)
);

COMMENT ON TABLE driver_idempotent_requests IS
    'Réponses mémorisées des opérations du module driver par clé Idempotency-Key (L1-DRV-01).';
COMMENT ON COLUMN driver_idempotent_requests.caller_id IS 'Appelant : identifiant du compte Keycloak (sub du jeton).';
