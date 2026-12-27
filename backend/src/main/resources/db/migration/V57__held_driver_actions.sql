-- L1-DRV-01, issue #779 (ADR 0014, arbitrage 3 ; ADR 0092 ; contrat 3.28.0, reportHeldDriverActions) : actions gardées
-- sur un téléphone pour un chauffeur déconnecté.
--
-- Exécutée par Flyway sous le rôle fidju_migration. Les droits de fidju_app viennent des droits par défaut posés par
-- infra/recette/postgres/roles-coeur.sh : aucun GRANT ici. Aucune valeur métier ici (ni durée de conservation).
-- Ni montant, ni course, ni donnée du passager, ni contenu d'action : des identifiants, des nombres et des heures.

-- 1. Alerte HELD_DRIVER_ACTIONS au registre. Comptes par type en jsonb : {"CASH_PAYMENT": 2} ; {} si aucun.
ALTER TABLE alerts
    ADD COLUMN tablet_id       uuid,
    ADD COLUMN held_actions    jsonb,
    ADD COLUMN held_since      timestamptz,
    ADD COLUMN expired_actions jsonb;

ALTER TABLE alerts DROP CONSTRAINT alerts_type_ck;
ALTER TABLE alerts ADD CONSTRAINT alerts_type_ck CHECK (type IN ('TABLET_SILENT', 'OUT_OF_ZONE', 'OFF_DUTY_MOVEMENT',
    'SAFETY', 'MAINTENANCE_DUE', 'DRIVER_LICENSE_EXPIRING', 'OFF_SCHEDULE_SHIFT', 'HELD_DRIVER_ACTIONS'));

-- Les quatre colonnes n'appartiennent qu'à ce type. tablet_id sans clé étrangère : l'alerte reste lisible quoi que
-- devienne la fiche du téléphone.
ALTER TABLE alerts ADD CONSTRAINT alerts_held_driver_actions_ck CHECK (
    (type = 'HELD_DRIVER_ACTIONS' AND tablet_id IS NOT NULL AND driver_id IS NOT NULL
        AND held_actions IS NOT NULL AND expired_actions IS NOT NULL
        AND (held_since IS NULL) = (held_actions = '{}'::jsonb))
    OR (type <> 'HELD_DRIVER_ACTIONS' AND tablet_id IS NULL AND held_actions IS NULL AND expired_actions IS NULL
        AND held_since IS NULL));

-- Une seule alerte non résolue par téléphone et par chauffeur.
CREATE UNIQUE INDEX alerts_held_driver_actions_unresolved_uk
    ON alerts (tablet_id, driver_id) WHERE type = 'HELD_DRIVER_ACTIONS' AND status <> 'RESOLVED';

-- 2. Déduplication des suppressions à 72 heures, hors de la table des alertes et des clés d'idempotence.
CREATE TABLE held_action_tablet_reports (
    tablet_id           uuid        NOT NULL,
    last_reported_at    timestamptz NOT NULL,
    counters_started_at timestamptz NOT NULL,
    CONSTRAINT held_action_tablet_reports_pk PRIMARY KEY (tablet_id),
    CONSTRAINT held_action_tablet_reports_tablet_fk FOREIGN KEY (tablet_id) REFERENCES tablets (id) ON DELETE CASCADE
);

CREATE TABLE held_action_expired_totals (
    tablet_id     uuid        NOT NULL,
    driver_id     uuid        NOT NULL,
    action_type   varchar(32) NOT NULL,
    highest_total integer     NOT NULL,
    CONSTRAINT held_action_expired_totals_pk PRIMARY KEY (tablet_id, driver_id, action_type),
    CONSTRAINT held_action_expired_totals_report_fk FOREIGN KEY (tablet_id)
        REFERENCES held_action_tablet_reports (tablet_id) ON DELETE CASCADE,
    CONSTRAINT held_action_expired_totals_driver_fk FOREIGN KEY (driver_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT held_action_expired_totals_total_ck CHECK (highest_total > 0)
);

CREATE INDEX held_action_expired_totals_driver_idx ON held_action_expired_totals (driver_id);

COMMENT ON TABLE held_action_tablet_reports IS
    'Par téléphone : dernier signalement appliqué et départ retenu des totaux d''actions supprimées (contrat 3.28.0).';
COMMENT ON TABLE held_action_expired_totals IS
    'Plus haut total d''actions supprimées à 72 heures reçu, par téléphone, chauffeur et type ; donnée d''activité du chauffeur, durée de conservation à inscrire au registre (question 103 du contrat).';
COMMENT ON COLUMN alerts.held_actions IS 'Actions encore gardées sur le téléphone, nombre par type ; donnée d''activité du chauffeur.';
COMMENT ON COLUMN alerts.expired_actions IS 'Actions supprimées à 72 heures comptées dans cette alerte, nombre par type.';
