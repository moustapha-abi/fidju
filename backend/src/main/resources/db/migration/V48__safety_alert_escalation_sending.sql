-- L1-SAF-01 (issue #291, partie 2b-2b) : envoi du SMS d'escalade d'une alerte de sécurité non accusée à son échéance
-- (règles écrites du product owner titulaire du 26 et du 27 novembre 2026, portées par le contrat 3.17.0,
-- triggerSafetyAlert, « Escalade par SMS »).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app viennent des
-- droits par défaut posés par infra/recette/postgres/roles-coeur.sh ; les retraits de droits sont dans afterMigrate.sql.
--
-- 1. alerts.escalated_by_sms_at : heure d'envoi du SMS d'escalade (heure du serveur, UTC), champ escalatedBySmsAt du
--    schéma Alert du contrat. Nulle tant que le SMS n'est pas parti, et pour tout type d'alerte autre que SAFETY. Posée une
--    seule fois par le module Suivi, qui tient le registre des alertes (UPDATE conditionnel à « encore nulle »). Aucune
--    donnée personnelle : une heure.
--
-- 2. safety_alert_escalation_outcomes : issue d'une échéance d'escalade, une ligne au plus par alerte, écrite une seule
--    fois par le module Sécurité. SENT : le SMS est parti (au moins un destinataire). SKIPPED : à l'échéance, l'alerte
--    était déjà accusée, fermée ou escaladée, rien n'est envoyé. Une échéance sans issue est « à traiter » : c'est ce que
--    la tâche d'envoi lit (échéance passée, aucune issue), si bien que le travail de la tâche reste borné à ce qui n'est
--    pas encore traité, sans relire tout l'historique des alertes. La clé primaire garantit une seule issue par alerte,
--    en plus du verrou de ligne de l'alerte que la tâche prend pendant l'envoi. Aucun numéro, aucune position, aucun nom.
--
-- Écriture unique garantie par les droits : afterMigrate.sql retire UPDATE, DELETE et TRUNCATE à fidju_app (SELECT et
-- INSERT restent). La suppression en cascade depuis safety_alert_escalations (donc depuis alerts) reste possible, elle
-- s'exécute avec les droits du propriétaire.

ALTER TABLE alerts
    ADD COLUMN escalated_by_sms_at timestamptz;

-- Réservée aux alertes SAFETY ; jamais antérieure à la création.
ALTER TABLE alerts
    ADD CONSTRAINT alerts_escalated_by_sms_ck
        CHECK (escalated_by_sms_at IS NULL OR (type = 'SAFETY' AND escalated_by_sms_at >= created_at));

COMMENT ON COLUMN alerts.escalated_by_sms_at IS
    'Alerte SAFETY : heure (serveur, UTC) d''envoi du SMS d''escalade, nulle tant qu''il n''est pas parti ; nulle pour les autres types.';

CREATE TABLE safety_alert_escalation_outcomes (
    alert_id    uuid        NOT NULL,
    outcome     varchar(10) NOT NULL,
    recorded_at timestamptz NOT NULL,
    CONSTRAINT safety_alert_escalation_outcomes_pk PRIMARY KEY (alert_id),
    CONSTRAINT safety_alert_escalation_outcomes_escalation_fk
        FOREIGN KEY (alert_id) REFERENCES safety_alert_escalations (alert_id) ON DELETE CASCADE,
    CONSTRAINT safety_alert_escalation_outcomes_outcome_ck CHECK (outcome IN ('SENT', 'SKIPPED'))
);

COMMENT ON TABLE safety_alert_escalation_outcomes IS
    'Alerte SAFETY : issue de l''échéance d''escalade, une ligne au plus par alerte, écrite une fois (SENT : SMS parti ; SKIPPED : alerte déjà accusée, fermée ou escaladée à l''échéance). Pas de ligne = échéance à traiter. Aucun numéro ici.';
COMMENT ON COLUMN safety_alert_escalation_outcomes.recorded_at IS 'Heure du serveur (UTC) à laquelle l''issue a été enregistrée.';
