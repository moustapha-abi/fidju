-- L1-TRK-01, partie 1 : positions GPS des tricycles (issue #123 ; ADR 0003, 0011, 0015, 0022).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app viennent des
-- droits par défaut posés par infra/recette/postgres/roles-coeur.sh : aucun GRANT ici ; afterMigrate.sql retire ensuite
-- UPDATE et TRUNCATE sur vehicle_positions (une position ne se réécrit pas). La version 8 est réservée par une autre
-- pull request (#120).
--
-- Les extensions postgis et timescaledb sont créées par le superutilisateur à l'initialisation de la base, jamais par
-- une migration ; leurs types et fonctions (geography, create_hypertable, by_range) sont dans le schéma public, trouvé
-- par le search_path des rôles du cœur.
--
-- Positions : pas d'identifiant propre, clé naturelle (véhicule, source, heure de mesure) qui porte le dédoublonnage
-- (ADR 0015) ; point en geography(Point, 4326) ; instants en timestamptz. Chaque position garde l'indication en
-- service ou hors service (ADR 0011), pour la durée de conservation propre à chaque catégorie (ADR 0022, purge en
-- partie 2). Aucune valeur métier ici (ni cadence, ni heures d'ouverture, ni durée de conservation).

CREATE TABLE vehicle_positions (
    vehicle_id      uuid                   NOT NULL,
    source          varchar(12)            NOT NULL,
    recorded_at     timestamptz            NOT NULL,
    received_at     timestamptz            NOT NULL,
    point           geography(Point, 4326) NOT NULL,
    speed_mps       double precision,
    heading_degrees double precision,
    accuracy_meters double precision,
    on_duty         boolean                NOT NULL,
    shift_id        uuid,
    -- Dédoublonnage : un point déjà reçu n'est pas réécrit (INSERT ... ON CONFLICT DO NOTHING). La clé contient la
    -- colonne de partitionnement de l'hypertable, comme TimescaleDB l'exige pour toute unicité.
    CONSTRAINT vehicle_positions_vehicle_source_recorded_at_uk UNIQUE (vehicle_id, source, recorded_at),
    -- Véhicule et service connus ; ni l'un ni l'autre ne sont supprimés par le cœur.
    CONSTRAINT vehicle_positions_vehicle_fk FOREIGN KEY (vehicle_id) REFERENCES vehicles (id),
    CONSTRAINT vehicle_positions_shift_fk FOREIGN KEY (shift_id) REFERENCES shifts (id),
    -- PositionSource du contrat : TABLET (seule source au pilote), GPS_DEVICE (lot ultérieur, ADR 0003).
    CONSTRAINT vehicle_positions_source_ck CHECK (source IN ('TABLET', 'GPS_DEVICE')),
    -- Une position en service est rattachée à un service ; une position hors service ne l'est pas.
    CONSTRAINT vehicle_positions_on_duty_shift_ck CHECK (on_duty = (shift_id IS NOT NULL)),
    -- Bornes du schéma PositionPoint.
    CONSTRAINT vehicle_positions_speed_mps_ck CHECK (speed_mps IS NULL OR speed_mps >= 0),
    CONSTRAINT vehicle_positions_heading_degrees_ck
        CHECK (heading_degrees IS NULL OR (heading_degrees >= 0 AND heading_degrees < 360)),
    CONSTRAINT vehicle_positions_accuracy_meters_ck CHECK (accuracy_meters IS NULL OR accuracy_meters >= 0)
);

-- Hypertable partitionnée par heure de mesure, intervalle de morceaux par défaut de TimescaleDB (aucune valeur choisie
-- ici ; à régler avec la compression et la purge si le volume le demande).
SELECT create_hypertable('vehicle_positions', by_range('recorded_at'));

-- Dernière position en service d'un véhicule (routes de dernière position, partie suivante) : les positions hors
-- service n'en sortent jamais (ADR 0011).
CREATE INDEX vehicle_positions_on_duty_vehicle_recorded_at_idx
    ON vehicle_positions (vehicle_id, recorded_at DESC) WHERE on_duty;

COMMENT ON TABLE vehicle_positions IS
    'Positions GPS des tricycles (L1-TRK-01), hypertable TimescaleDB ; données de localisation de salariés, jamais journalisées.';
COMMENT ON COLUMN vehicle_positions.recorded_at IS 'Heure de la mesure GPS sur l''appareil (UTC), clé de dédoublonnage.';
COMMENT ON COLUMN vehicle_positions.received_at IS 'Heure de réception du lot par le serveur.';
COMMENT ON COLUMN vehicle_positions.point IS 'Position WGS84 (SRID 4326).';
COMMENT ON COLUMN vehicle_positions.on_duty IS 'Vrai : position en service ; faux : position hors service (ADR 0011).';
COMMENT ON COLUMN vehicle_positions.shift_id IS 'Service de rattachement d''une position en service.';

-- Réponses mémorisées de submitPositions par clé Idempotency-Key (section « Idempotence » du contrat), même forme que
-- driver_idempotent_requests (V5) en attendant le mécanisme commun. Une ligne par appelant et par clé ; seules les
-- réponses 2xx et les erreurs métier 4xx sont mémorisées ; aucune réponse du module ne contient de coordonnée ni de
-- secret.
CREATE TABLE tracking_idempotent_requests (
    id              uuid        NOT NULL,
    caller_id       uuid        NOT NULL,
    idempotency_key uuid        NOT NULL,
    operation       varchar(40) NOT NULL,
    request_hash    bytea       NOT NULL,
    response_status integer     NOT NULL,
    response_body   text        NOT NULL,
    created_at      timestamptz NOT NULL,
    CONSTRAINT tracking_idempotent_requests_pk PRIMARY KEY (id),
    CONSTRAINT tracking_idempotent_requests_caller_key_uk UNIQUE (caller_id, idempotency_key),
    -- Empreinte SHA-256 de l'opération et du corps.
    CONSTRAINT tracking_idempotent_requests_request_hash_ck CHECK (octet_length(request_hash) = 32),
    CONSTRAINT tracking_idempotent_requests_response_status_ck CHECK (response_status BETWEEN 200 AND 499)
);

COMMENT ON TABLE tracking_idempotent_requests IS
    'Réponses mémorisées des opérations du module tracking par clé Idempotency-Key (L1-TRK-01).';
COMMENT ON COLUMN tracking_idempotent_requests.caller_id IS 'Appelant : identifiant du compte Keycloak (sub du jeton).';
