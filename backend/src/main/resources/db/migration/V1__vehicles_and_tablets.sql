-- L1-FLT-01, véhicules et tablettes (issue #85).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju (chemin de recherche fixé
-- par spring.flyway.default-schema). Les droits du rôle d'exécution fidju_app (SELECT, INSERT, UPDATE,
-- DELETE) sur ces tables viennent de « ALTER DEFAULT PRIVILEGES FOR ROLE fidju_migration IN SCHEMA fidju »,
-- posé par infra/recette/postgres/roles-coeur.sh avant le démarrage du cœur : aucun GRANT ici.
--
-- Colonnes : champs des schémas Vehicle et Tablet du contrat (docs/api/openapi.yaml). Identifiants UUID v7
-- générés par le cœur, sans valeur par défaut en base ; instants en timestamptz (ADR 0015).

CREATE TABLE vehicles (
    id            uuid         NOT NULL,
    plate_number  varchar(20)  NOT NULL,
    fleet_number  varchar(10),
    model         varchar(100) NOT NULL,
    seat_capacity integer      NOT NULL,
    odometer_km   bigint       NOT NULL,
    status        varchar(20)  NOT NULL,
    created_at    timestamptz  NOT NULL,
    CONSTRAINT vehicles_pk PRIMARY KEY (id),
    CONSTRAINT vehicles_plate_number_not_blank_ck CHECK (btrim(plate_number) <> ''),
    CONSTRAINT vehicles_model_not_blank_ck CHECK (btrim(model) <> ''),
    CONSTRAINT vehicles_seat_capacity_ck CHECK (seat_capacity >= 1),
    CONSTRAINT vehicles_odometer_km_ck CHECK (odometer_km >= 0),
    -- VehicleStatus du contrat.
    CONSTRAINT vehicles_status_ck CHECK (status IN ('ACTIVE', 'MAINTENANCE', 'RETIRED'))
);

-- Immatriculation unique, sans tenir compte de la casse (« dk-1234-a » et « DK-1234-A » sont le même véhicule).
CREATE UNIQUE INDEX vehicles_plate_number_uk ON vehicles (upper(plate_number));

COMMENT ON TABLE vehicles IS 'Tricycles de la flotte (L1-FLT-01).';
COMMENT ON COLUMN vehicles.plate_number IS 'Immatriculation, unique sans tenir compte de la casse.';
COMMENT ON COLUMN vehicles.fleet_number IS 'Numéro du tricycle affiché aux passagers et sur la carte du back-office.';
COMMENT ON COLUMN vehicles.seat_capacity IS 'Capacité en places passagers.';
COMMENT ON COLUMN vehicles.odometer_km IS 'Dernier kilométrage connu.';

CREATE TABLE tablets (
    id            uuid         NOT NULL,
    imei          varchar(15)  NOT NULL,
    model         varchar(100) NOT NULL,
    sim_number    varchar(20)  NOT NULL,
    app_version   varchar(30),
    vehicle_id    uuid,
    associated_at timestamptz,
    created_at    timestamptz  NOT NULL,
    CONSTRAINT tablets_pk PRIMARY KEY (id),
    CONSTRAINT tablets_imei_uk UNIQUE (imei),
    CONSTRAINT tablets_imei_format_ck CHECK (imei ~ '^[0-9]{15}$'),
    CONSTRAINT tablets_model_not_blank_ck CHECK (btrim(model) <> ''),
    CONSTRAINT tablets_sim_number_not_blank_ck CHECK (btrim(sim_number) <> ''),
    -- Une tablette n'est associée qu'à un seul véhicule à la fois : une seule colonne vehicle_id.
    CONSTRAINT tablets_vehicle_fk FOREIGN KEY (vehicle_id) REFERENCES vehicles (id),
    -- Un véhicule n'a qu'une tablette (Vehicle.tabletId du contrat) ; plusieurs tablettes libres (NULL) restent
    -- possibles.
    CONSTRAINT tablets_vehicle_uk UNIQUE (vehicle_id),
    -- La date d'association existe si et seulement si la tablette est associée.
    CONSTRAINT tablets_association_ck CHECK ((vehicle_id IS NULL) = (associated_at IS NULL))
);

COMMENT ON TABLE tablets IS 'Tablettes embarquées, au plus une par véhicule et un véhicule par tablette (L1-FLT-01).';
COMMENT ON COLUMN tablets.sim_number IS 'Numéro de la carte SIM de la tablette.';
COMMENT ON COLUMN tablets.app_version IS 'Version de l''app chauffeur installée.';
COMMENT ON COLUMN tablets.vehicle_id IS 'Véhicule associé, au plus un.';
