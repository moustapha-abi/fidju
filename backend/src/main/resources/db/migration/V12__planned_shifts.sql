-- L1-DRV-04, planning des services, partie 1 (issue #147) : créneaux planifiés et journal de leurs modifications.
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app (SELECT,
-- INSERT, UPDATE, DELETE) viennent des droits par défaut posés par infra/recette/postgres/roles-coeur.sh : aucun
-- GRANT ici. Le journal est mis en ajout seul pour fidju_app par afterMigrate.sql.
--
-- Colonnes : champs du schéma PlannedShift du contrat (docs/api/openapi.yaml), hors driverName (lu dans le module
-- account quand son API publique le permettra) et hors displayName de l'auteur. Identifiants UUID v7 générés par le
-- cœur, sans valeur par défaut ; instants en timestamptz (UTC, ADR 0015).
--
-- Statut : seuls PLANNED, STARTED et CANCELLED sont enregistrés. MISSED (créneau passé sans service rattaché) est
-- calculé à la lecture par le cœur, à partir de ends_at et de l'heure courante : aucune tâche planifiée n'a à
-- réécrire les créneaux passés.
--
-- Chevauchement : un chauffeur ou un véhicule n'a pas deux créneaux actifs (PLANNED ou STARTED) qui se chevauchent
-- (409 PLANNED_SHIFT_CONFLICT). Une contrainte d'exclusion demanderait l'extension btree_gist (égalité sur uuid dans
-- un index GiST), absente de la base : les extensions sont créées par le superutilisateur à l'initialisation
-- (infra/postgres/initdb/100-fidju.sh), jamais par une migration. La règle est donc tenue par le cœur, sous verrous
-- consultatifs de transaction par chauffeur et par véhicule (sn.fidju.driver.PlannedShiftLocks), qui sérialisent les
-- écritures concurrentes ; l'index ci-dessous sert la recherche des chevauchements.

CREATE TABLE planned_shifts (
    id              uuid         NOT NULL,
    driver_id       uuid         NOT NULL,
    vehicle_id      uuid         NOT NULL,
    starts_at       timestamptz  NOT NULL,
    ends_at         timestamptz  NOT NULL,
    status          varchar(10)  NOT NULL,
    shift_id        uuid,
    note            varchar(500),
    created_by_id   uuid         NOT NULL,
    created_by_role varchar(20)  NOT NULL,
    created_at      timestamptz  NOT NULL,
    CONSTRAINT planned_shifts_pk PRIMARY KEY (id),
    CONSTRAINT planned_shifts_vehicle_fk FOREIGN KEY (vehicle_id) REFERENCES vehicles (id),
    CONSTRAINT planned_shifts_shift_fk FOREIGN KEY (shift_id) REFERENCES shifts (id),
    -- Un service n'est rattaché qu'à un seul créneau (partie 2 de L1-DRV-04).
    CONSTRAINT planned_shifts_shift_uk UNIQUE (shift_id),
    -- PlannedShiftStatus du contrat, sans MISSED (calculé à la lecture).
    CONSTRAINT planned_shifts_status_ck CHECK (status IN ('PLANNED', 'STARTED', 'CANCELLED')),
    -- Fin postérieure au début (PlannedShiftCreate.endsAt).
    CONSTRAINT planned_shifts_period_ck CHECK (ends_at > starts_at),
    -- Un créneau commencé, et lui seul, porte le service rattaché.
    CONSTRAINT planned_shifts_started_ck CHECK ((status = 'STARTED') = (shift_id IS NOT NULL)),
    -- Rôles de l'auteur : x-roles de createPlannedShift.
    CONSTRAINT planned_shifts_created_by_role_ck CHECK (created_by_role IN ('FLEET_MANAGER', 'ADMIN'))
);

-- Liste du planning (listPlannedShifts, listMyPlannedShifts) : début croissant, puis identifiant.
CREATE INDEX planned_shifts_starts_at_idx ON planned_shifts (starts_at, id);
-- Planning d'un chauffeur et d'un véhicule, et recherche des chevauchements parmi les créneaux actifs.
CREATE INDEX planned_shifts_driver_starts_at_idx ON planned_shifts (driver_id, starts_at, id);
CREATE INDEX planned_shifts_vehicle_starts_at_idx ON planned_shifts (vehicle_id, starts_at, id);

COMMENT ON TABLE planned_shifts IS 'Créneaux du planning des services (L1-DRV-04).';
COMMENT ON COLUMN planned_shifts.driver_id IS 'Chauffeur : identifiant du compte Keycloak (ADR 0015).';
COMMENT ON COLUMN planned_shifts.status IS 'PLANNED, STARTED ou CANCELLED ; MISSED est calculé à la lecture.';
COMMENT ON COLUMN planned_shifts.shift_id IS 'Service ouvert sur ce créneau (partie 2 de L1-DRV-04).';
COMMENT ON COLUMN planned_shifts.created_by_id IS 'Auteur : identifiant du compte Keycloak (sub du jeton).';

-- Journal des créations, modifications et annulations de créneaux (critère d'acceptation de L1-DRV-04 : qui, quand,
-- avant, après). Une ligne par action, jamais modifiée : fidju_app y perd UPDATE et TRUNCATE (afterMigrate.sql) et
-- garde DELETE pour une purge future (durée de conservation à fixer, registre des traitements T9). L'état avant et
-- après ne reprend que les champs du créneau ; aucun nom ni numéro de téléphone.
CREATE TABLE planned_shift_changes (
    id               uuid        NOT NULL,
    planned_shift_id uuid        NOT NULL,
    action           varchar(10) NOT NULL,
    actor_id         uuid        NOT NULL,
    actor_role       varchar(20) NOT NULL,
    occurred_at      timestamptz NOT NULL,
    before_state     jsonb,
    after_state      jsonb       NOT NULL,
    CONSTRAINT planned_shift_changes_pk PRIMARY KEY (id),
    CONSTRAINT planned_shift_changes_planned_shift_fk FOREIGN KEY (planned_shift_id) REFERENCES planned_shifts (id),
    CONSTRAINT planned_shift_changes_action_ck CHECK (action IN ('CREATED', 'UPDATED', 'CANCELLED')),
    CONSTRAINT planned_shift_changes_actor_role_ck CHECK (actor_role IN ('FLEET_MANAGER', 'ADMIN')),
    -- Une création n'a pas d'état antérieur ; une modification et une annulation en ont un.
    CONSTRAINT planned_shift_changes_before_ck CHECK ((action = 'CREATED') = (before_state IS NULL))
);

CREATE INDEX planned_shift_changes_planned_shift_idx ON planned_shift_changes (planned_shift_id, occurred_at, id);

COMMENT ON TABLE planned_shift_changes IS
    'Journal des créations, modifications et annulations de créneaux planifiés (L1-DRV-04).';
COMMENT ON COLUMN planned_shift_changes.actor_id IS 'Auteur : identifiant du compte Keycloak (sub du jeton).';
COMMENT ON COLUMN planned_shift_changes.before_state IS 'Créneau avant l''action ; absent pour une création.';
COMMENT ON COLUMN planned_shift_changes.after_state IS 'Créneau après l''action.';
