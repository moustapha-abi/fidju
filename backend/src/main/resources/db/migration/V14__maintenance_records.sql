-- L1-FLT-02, entretiens réalisés et historique d'un véhicule (issue #112, partie 3).
--
-- Exécutée par Flyway sous le rôle fidju_migration, comme V1 et V7 : les droits de fidju_app (SELECT, INSERT, UPDATE,
-- DELETE) viennent des droits par défaut posés par infra/recette/postgres/roles-coeur.sh ; aucun GRANT ici.
--
-- maintenance_records : champs du schéma MaintenanceRecord du contrat (docs/api/openapi.yaml). Identifiant UUID v7
-- généré par le cœur, sans valeur par défaut ; instants en timestamptz ; kilométrage en bigint (ADR 0015). Auteur :
-- identifiant du compte (sub du jeton) et rôle, jamais un nom. Aucun coût d'entretien (question ouverte du backlog).
--
-- Le kilométrage de l'entretien n'est pas encore recopié dans une table de relevés : la table odometer_readings et
-- l'opération recordOdometerReading viendront avec la partie « relevés et corrections » de L1-FLT-02. Le relevé
-- d'entretien de ce jour-là reprendra maintenance_records.odometer_km.
--
-- maintenance_plans : dernier entretien réalisé (lastMaintenanceRecordId du contrat) et date de fin d'un plan non
-- périodique réalisé (dueStatus COMPLETED).

CREATE TABLE maintenance_records (
    id                  uuid          NOT NULL,
    vehicle_id          uuid          NOT NULL,
    maintenance_plan_id uuid,
    performed_at        timestamptz   NOT NULL,
    odometer_km         bigint        NOT NULL,
    description         varchar(2000) NOT NULL,
    recorded_by_user_id uuid          NOT NULL,
    recorded_by_role    varchar(20)   NOT NULL,
    created_at          timestamptz   NOT NULL,
    CONSTRAINT maintenance_records_pk PRIMARY KEY (id),
    CONSTRAINT maintenance_records_vehicle_fk FOREIGN KEY (vehicle_id) REFERENCES vehicles (id),
    CONSTRAINT maintenance_records_odometer_km_ck CHECK (odometer_km >= 0),
    CONSTRAINT maintenance_records_description_not_blank_ck CHECK (btrim(description) <> ''),
    -- x-roles de recordMaintenance.
    CONSTRAINT maintenance_records_recorded_by_role_ck CHECK (recorded_by_role IN ('FLEET_MANAGER', 'ADMIN'))
);

-- Le plan d'un entretien est un plan du même véhicule (409 MAINTENANCE_PLAN_NOT_APPLICABLE au cœur) : clé étrangère
-- composée, vérifiée seulement quand le plan est renseigné (MATCH SIMPLE).
ALTER TABLE maintenance_plans ADD CONSTRAINT maintenance_plans_id_vehicle_uk UNIQUE (id, vehicle_id);
ALTER TABLE maintenance_records ADD CONSTRAINT maintenance_records_plan_fk
    FOREIGN KEY (maintenance_plan_id, vehicle_id) REFERENCES maintenance_plans (id, vehicle_id);

-- listMaintenanceRecords : tri par date de réalisation décroissante, puis identifiant décroissant, avec ou sans filtre.
CREATE INDEX maintenance_records_performed_idx ON maintenance_records (performed_at DESC, id DESC);
CREATE INDEX maintenance_records_vehicle_performed_idx
    ON maintenance_records (vehicle_id, performed_at DESC, id DESC);
CREATE INDEX maintenance_records_plan_performed_idx
    ON maintenance_records (maintenance_plan_id, performed_at DESC, id DESC)
    WHERE maintenance_plan_id IS NOT NULL;

COMMENT ON TABLE maintenance_records IS 'Entretiens réalisés des véhicules, historique consultable au back-office (L1-FLT-02).';
COMMENT ON COLUMN maintenance_records.maintenance_plan_id IS 'Plan d''entretien concerné ; absent pour un entretien non planifié (réparation).';
COMMENT ON COLUMN maintenance_records.performed_at IS 'Date de réalisation déclarée par le gestionnaire (UTC).';
COMMENT ON COLUMN maintenance_records.odometer_km IS 'Kilométrage du véhicule à l''entretien, jamais inférieur au dernier kilométrage connu à l''enregistrement.';
COMMENT ON COLUMN maintenance_records.description IS 'Description libre de l''entretien ; jamais écrite dans les journaux applicatifs.';
COMMENT ON COLUMN maintenance_records.recorded_by_user_id IS 'Compte de l''auteur (sub du jeton Keycloak).';
COMMENT ON COLUMN maintenance_records.created_at IS 'Heure d''enregistrement par le cœur (UTC).';

ALTER TABLE maintenance_plans ADD COLUMN last_maintenance_record_id uuid;
ALTER TABLE maintenance_plans ADD COLUMN completed_at timestamptz;
ALTER TABLE maintenance_plans ADD CONSTRAINT maintenance_plans_last_record_fk
    FOREIGN KEY (last_maintenance_record_id) REFERENCES maintenance_records (id);
-- Un plan ne se termine que par un entretien réalisé.
ALTER TABLE maintenance_plans ADD CONSTRAINT maintenance_plans_completed_ck
    CHECK (completed_at IS NULL OR last_maintenance_record_id IS NOT NULL);

COMMENT ON COLUMN maintenance_plans.last_maintenance_record_id IS 'Dernier entretien réalisé rattaché au plan.';
COMMENT ON COLUMN maintenance_plans.completed_at IS 'Fin d''un plan non périodique, à l''enregistrement de son entretien (dueStatus COMPLETED).';
