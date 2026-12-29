-- L1-PAY-02 (issue #268) : notification serveur de Wave (receiveWaveWebhook).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju : aucun GRANT ici.
--
-- 1. Table payment_wave_webhook_events : un événement Wave par identifiant, ce qui rend le traitement idempotent. Seuls
--    des champs sans donnée de compte Wave sont gardés ; le corps reçu n'est pas enregistré. Pas de clé étrangère vers
--    payments : l'événement peut ne désigner aucun paiement connu.
-- 2. Table payments : motif d'échec (Payment.failureReason) et marque de rapprochement par le support, interne au module
--    (aucun champ du contrat ne l'expose).

CREATE TABLE payment_wave_webhook_events (
    event_id       varchar(100) NOT NULL,
    event_type     varchar(100) NOT NULL,
    session_id     varchar(100),
    transaction_id varchar(100),
    amount_xof     bigint,
    payment_id     uuid,
    outcome        varchar(20)  NOT NULL,
    received_at    timestamptz  NOT NULL,
    CONSTRAINT payment_wave_webhook_events_pk PRIMARY KEY (event_id),
    CONSTRAINT payment_wave_webhook_events_outcome_ck CHECK (
        outcome IN ('RECEIVED', 'SUCCEEDED', 'LATE_SUCCESS', 'FAILED', 'AMOUNT_MISMATCH', 'UNKNOWN_SESSION',
            'IGNORED'))
);

COMMENT ON TABLE payment_wave_webhook_events IS 'Événements de la notification serveur de Wave déjà reçus (L1-PAY-02).';
COMMENT ON COLUMN payment_wave_webhook_events.transaction_id IS 'Référence de la transaction chez Wave.';
COMMENT ON COLUMN payment_wave_webhook_events.outcome IS 'Suite donnée à l''événement ; RECEIVED le temps de la transaction.';

ALTER TABLE payments
    ADD COLUMN failure_reason             varchar(60),
    ADD COLUMN reconciliation_required_at timestamptz;

-- Le motif d'échec n'existe que sur un paiement FAILED : une confirmation tardive l'efface.
ALTER TABLE payments
    ADD CONSTRAINT payments_failure_reason_ck CHECK (failure_reason IS NULL OR status = 'FAILED');

CREATE INDEX payments_reconciliation_idx ON payments (reconciliation_required_at)
    WHERE reconciliation_required_at IS NOT NULL;

COMMENT ON COLUMN payments.failure_reason IS 'Code d''échec donné par le fournisseur (Payment.failureReason).';
COMMENT ON COLUMN payments.reconciliation_required_at IS
    'Paiement à rapprocher par le support (succès reçu hors de l''attente ou d''un autre montant), heure de la mise en rapprochement.';
