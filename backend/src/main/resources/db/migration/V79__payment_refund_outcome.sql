-- L1-PAY-03 (issue #813) : issue d'un remboursement Wave « à vérifier » notée par le support (recordRefundOutcome,
-- contrat 3.38.0 ; choix 146 A et 147 A).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju : aucun GRANT ici. Le droit UPDATE de
-- fidju_app sur les nouvelles colonnes est posé par le rappel afterMigrate.sql.
--
-- 1. Table payment_refunds : heure à partir de laquelle le support doit vérifier (dernier renvoi resté sans réponse),
--    puis auteur et commentaire de la saisie. La base refuse une saisie incomplète, faite par un autre rôle que le
--    support, ou sur un remboursement qui n'attendait pas le support.
-- 2. Table payment_refund_journal : référence chez Wave, commentaire et dernière cause « à vérifier » de la saisie.
--
-- Données personnelles : le commentaire est un texte libre du support, soumis aux mêmes règles que le motif : jamais
-- dans les journaux applicatifs, jamais montré au passager.

ALTER TABLE payment_refunds
    ADD COLUMN support_check_required_at   timestamptz,
    ADD COLUMN outcome_recorded_by_user_id uuid,
    ADD COLUMN outcome_recorded_by_role    varchar(20),
    ADD COLUMN outcome_comment             varchar(1000);

ALTER TABLE payment_refunds
    ADD CONSTRAINT payment_refunds_outcome_ck CHECK (
        (outcome_recorded_by_user_id IS NULL
            AND outcome_recorded_by_role IS NULL
            AND outcome_comment IS NULL)
        OR (outcome_recorded_by_user_id IS NOT NULL
            AND outcome_recorded_by_role IS NOT NULL
            AND outcome_recorded_by_role = 'SUPPORT'
            AND outcome_comment IS NOT NULL
            AND support_check_required_at IS NOT NULL
            AND mode = 'PROVIDER'
            AND status IN ('SUCCEEDED', 'FAILED')
            AND (status <> 'SUCCEEDED' OR provider_reference IS NOT NULL)));

COMMENT ON COLUMN payment_refunds.support_check_required_at IS
    'Heure à laquelle le dernier renvoi par le cœur est resté sans réponse : le support peut noter l''issue.';
COMMENT ON COLUMN payment_refunds.outcome_recorded_by_user_id IS 'Agent du support qui a noté l''issue (sub du jeton).';
COMMENT ON COLUMN payment_refunds.outcome_comment IS 'Commentaire de la saisie (même règle que le motif).';

ALTER TABLE payment_refund_journal
    ADD COLUMN provider_reference          varchar(100),
    ADD COLUMN outcome_comment             varchar(1000),
    ADD COLUMN previous_unconfirmed_reason varchar(30);

COMMENT ON COLUMN payment_refund_journal.provider_reference IS
    'Référence chez Wave, pour une issue SUCCEEDED notée par le support.';
COMMENT ON COLUMN payment_refund_journal.outcome_comment IS 'Commentaire, écrit à la saisie de l''issue seulement.';
COMMENT ON COLUMN payment_refund_journal.previous_unconfirmed_reason IS
    'Dernière cause « à vérifier » avant la saisie de l''issue.';
