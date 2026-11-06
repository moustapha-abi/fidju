-- L1-FLT-02, partie 6a : alerte « entretien dû » (MAINTENANCE_DUE) au registre des alertes (issue #112).
--
-- Exécutée par Flyway sous le rôle fidju_migration, comme V22 : les droits de fidju_app viennent des droits par défaut
-- posés par infra/recette/postgres/roles-coeur.sh ; aucun GRANT ici.
--
-- Champs du schéma Alert du contrat propres à cette alerte : plan d'entretien concerné (maintenancePlanId) et échéance
-- (dueOdometerKm, dueDate), recopiée du plan quand l'alerte est ouverte. L'alerte vise une échéance : quand l'échéance
-- du plan change (entretien réalisé, plan modifié, correction du relevé de l'entretien), l'alerte est fermée et, si la
-- nouvelle échéance est encore dans son préavis, une autre est ouverte. Aucune valeur métier ici (ni seuil, ni préavis).

ALTER TABLE alerts
    ADD COLUMN maintenance_plan_id uuid,
    ADD COLUMN due_odometer_km     bigint,
    ADD COLUMN due_date            date,
    -- Plan du module fleet, jamais supprimé par le cœur (désactivation seulement), comme le véhicule (alerts_vehicle_fk).
    ADD CONSTRAINT alerts_maintenance_plan_fk FOREIGN KEY (maintenance_plan_id) REFERENCES maintenance_plans (id),
    ADD CONSTRAINT alerts_due_odometer_km_ck CHECK (due_odometer_km IS NULL OR due_odometer_km >= 0),
    -- Entretien dû : véhicule, plan et au moins une échéance (un plan actif en a toujours une). Les autres types ne
    -- portent ni plan ni échéance par kilométrage ; due_date sert aussi à DRIVER_LICENSE_EXPIRING (contrat).
    ADD CONSTRAINT alerts_maintenance_due_ck CHECK (
        (type = 'MAINTENANCE_DUE' AND vehicle_id IS NOT NULL AND maintenance_plan_id IS NOT NULL
            AND (due_odometer_km IS NOT NULL OR due_date IS NOT NULL))
        OR (type <> 'MAINTENANCE_DUE' AND maintenance_plan_id IS NULL AND due_odometer_km IS NULL));

-- Une seule alerte « entretien dû » non résolue (OPEN ou ACKNOWLEDGED) par plan. La création insère avec
-- ON CONFLICT DO NOTHING sur cet index : deux réévaluations concurrentes ne créent jamais de doublon.
CREATE UNIQUE INDEX alerts_maintenance_due_unresolved_plan_uk
    ON alerts (maintenance_plan_id) WHERE type = 'MAINTENANCE_DUE' AND status <> 'RESOLVED';

COMMENT ON COLUMN alerts.maintenance_plan_id IS 'Plan d''entretien concerné, pour une alerte MAINTENANCE_DUE.';
COMMENT ON COLUMN alerts.due_odometer_km IS
    'Échéance par kilométrage du plan à l''ouverture de l''alerte MAINTENANCE_DUE.';
COMMENT ON COLUMN alerts.due_date IS
    'Échéance par date du plan (jour du fuseau Africa/Dakar) à l''ouverture de l''alerte MAINTENANCE_DUE.';
