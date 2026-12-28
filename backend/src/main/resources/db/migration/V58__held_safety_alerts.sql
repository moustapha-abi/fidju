-- L1-DRV-01 / L1-SAF-01, issue #783 (ADR 0093 ; contrat 3.29.0) : alerte de sécurité gardée sur le téléphone d'un
-- chauffeur déconnecté, signalée à l'opérateur.
--
-- Exécutée par Flyway sous le rôle fidju_migration. Les droits de fidju_app viennent des droits par défaut posés par
-- infra/recette/postgres/roles-coeur.sh : aucun GRANT ici. Ni contenu, ni course, ni position, ni donnée du passager.

ALTER TABLE alerts
    ADD COLUMN held_safety_outcome varchar(32),
    ADD COLUMN safety_alert_id     uuid;

ALTER TABLE alerts DROP CONSTRAINT alerts_type_ck;
ALTER TABLE alerts ADD CONSTRAINT alerts_type_ck CHECK (type IN ('TABLET_SILENT', 'OUT_OF_ZONE', 'OFF_DUTY_MOVEMENT',
    'SAFETY', 'MAINTENANCE_DUE', 'DRIVER_LICENSE_EXPIRING', 'OFF_SCHEDULE_SHIFT', 'HELD_DRIVER_ACTIONS',
    'HELD_SAFETY_ALERT'));

-- Colonnes des actions gardées (V57), partagées avec la nouvelle alerte : tablet_id y sert à la seule unicité (il n'est
-- pas servi), held_actions ne compte que SAFETY_ALERT, held_since reste nul si le téléphone n'a pas envoyé l'heure.
ALTER TABLE alerts DROP CONSTRAINT alerts_held_driver_actions_ck;
ALTER TABLE alerts ADD CONSTRAINT alerts_held_driver_actions_ck CHECK (
    (type = 'HELD_DRIVER_ACTIONS' AND tablet_id IS NOT NULL AND driver_id IS NOT NULL
        AND held_actions IS NOT NULL AND expired_actions IS NOT NULL
        AND (held_since IS NULL) = (held_actions = '{}'::jsonb))
    OR (type = 'HELD_SAFETY_ALERT' AND tablet_id IS NOT NULL AND driver_id IS NOT NULL
        AND held_actions IS NOT NULL AND held_actions <> '{}'::jsonb AND expired_actions IS NULL)
    OR (type NOT IN ('HELD_DRIVER_ACTIONS', 'HELD_SAFETY_ALERT') AND tablet_id IS NULL AND held_actions IS NULL
        AND expired_actions IS NULL AND held_since IS NULL));

-- Issue : propre au nouveau type ; une alerte close en a toujours une ; l'alerte réelle n'est désignée qu'avec
-- SAFETY_ALERT_RECEIVED, qui ferme.
ALTER TABLE alerts ADD CONSTRAINT alerts_held_safety_outcome_ck CHECK (
    (held_safety_outcome IS NULL OR (type = 'HELD_SAFETY_ALERT'
        AND held_safety_outcome IN ('SAFETY_ALERT_RECEIVED', 'EXPIRED_ON_PHONE', 'NO_LONGER_HELD')))
    AND (type <> 'HELD_SAFETY_ALERT' OR status <> 'RESOLVED' OR held_safety_outcome IS NOT NULL)
    AND (safety_alert_id IS NOT NULL) = (held_safety_outcome IS NOT DISTINCT FROM 'SAFETY_ALERT_RECEIVED')
    AND (held_safety_outcome IS DISTINCT FROM 'SAFETY_ALERT_RECEIVED' OR status = 'RESOLVED'));

-- Une seule alerte en cours (non résolue, sans issue) par téléphone et par chauffeur ; celles en attente d'accusé
-- n'entrent pas dans la limite.
CREATE UNIQUE INDEX alerts_held_safety_alert_current_uk
    ON alerts (tablet_id, driver_id)
    WHERE type = 'HELD_SAFETY_ALERT' AND status <> 'RESOLVED' AND held_safety_outcome IS NULL;

COMMENT ON COLUMN alerts.held_safety_outcome IS 'Issue d''une alerte de sécurité gardée (HeldSafetyAlertOutcome).';
COMMENT ON COLUMN alerts.safety_alert_id IS 'Alerte SAFETY réelle arrivée, issue SAFETY_ALERT_RECEIVED seulement.';
