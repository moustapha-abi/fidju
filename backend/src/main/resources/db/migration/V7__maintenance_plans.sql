-- L1-FLT-02, plans d'entretien des véhicules (issue #112, partie 1).
--
-- Exécutée par Flyway sous le rôle fidju_migration, comme V1 : les droits de fidju_app (SELECT, INSERT, UPDATE,
-- DELETE) viennent des droits par défaut posés par infra/recette/postgres/roles-coeur.sh ; aucun GRANT ici.
--
-- Colonnes : champs du schéma MaintenancePlan du contrat (docs/api/openapi.yaml), hors champs calculés (remainingKm,
-- dueStatus) et hors lastMaintenanceRecordId, qui viendra avec les entretiens réalisés. Identifiant UUID v7 généré par
-- le cœur, sans valeur par défaut ; instant en timestamptz ; échéance par date en date (jour du fuseau Africa/Dakar) ;
-- kilométrages en bigint (ADR 0015). Aucune valeur par défaut de seuil, de périodicité ni de préavis.

CREATE TABLE maintenance_plans (
    id              uuid         NOT NULL,
    vehicle_id      uuid         NOT NULL,
    label           varchar(100) NOT NULL,
    due_odometer_km bigint,
    due_date        date,
    interval_km     bigint,
    interval_days   integer,
    notice_km       bigint,
    notice_days     integer,
    active          boolean      NOT NULL,
    created_at      timestamptz  NOT NULL,
    CONSTRAINT maintenance_plans_pk PRIMARY KEY (id),
    CONSTRAINT maintenance_plans_vehicle_fk FOREIGN KEY (vehicle_id) REFERENCES vehicles (id),
    CONSTRAINT maintenance_plans_label_not_blank_ck CHECK (btrim(label) <> ''),
    -- Au moins une échéance, par kilométrage ou par date (anyOf de MaintenancePlanCreate).
    CONSTRAINT maintenance_plans_due_ck CHECK (due_odometer_km IS NOT NULL OR due_date IS NOT NULL),
    CONSTRAINT maintenance_plans_due_odometer_km_ck CHECK (due_odometer_km >= 0),
    CONSTRAINT maintenance_plans_interval_km_ck CHECK (interval_km >= 1),
    CONSTRAINT maintenance_plans_interval_days_ck CHECK (interval_days >= 1),
    CONSTRAINT maintenance_plans_notice_km_ck CHECK (notice_km >= 0),
    CONSTRAINT maintenance_plans_notice_days_ck CHECK (notice_days >= 0)
);

CREATE INDEX maintenance_plans_vehicle_idx ON maintenance_plans (vehicle_id);

COMMENT ON TABLE maintenance_plans IS 'Entretiens planifiés des véhicules, par seuil de kilométrage ou par date (L1-FLT-02).';
COMMENT ON COLUMN maintenance_plans.label IS 'Nature de l''entretien, saisie par le gestionnaire.';
COMMENT ON COLUMN maintenance_plans.due_odometer_km IS 'Prochaine échéance par kilométrage.';
COMMENT ON COLUMN maintenance_plans.due_date IS 'Prochaine échéance par date, jour du fuseau Africa/Dakar.';
COMMENT ON COLUMN maintenance_plans.interval_km IS 'Périodicité en kilomètres ; absente pour un entretien ponctuel.';
COMMENT ON COLUMN maintenance_plans.interval_days IS 'Périodicité en jours ; absente pour un entretien ponctuel.';
COMMENT ON COLUMN maintenance_plans.notice_km IS 'Préavis en kilomètres avant due_odometer_km ; absent : aucun préavis.';
COMMENT ON COLUMN maintenance_plans.notice_days IS 'Préavis en jours avant due_date ; absent : aucun préavis.';
COMMENT ON COLUMN maintenance_plans.active IS 'Faux : plan désactivé par le gestionnaire.';
