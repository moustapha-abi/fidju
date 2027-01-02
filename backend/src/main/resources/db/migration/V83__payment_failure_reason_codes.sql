-- L1-PAY-02 et L1-PAY-03 (issues #268 et #813) : cause d'échec normalisée d'un paiement et d'un remboursement (contrat
-- 3.45.0, PaymentFailureReason et RefundFailureReason).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju : aucun GRANT ici.
--
-- 1. Table payments : le code brut de Wave gardé jusqu'ici est remplacé par la cause normalisée. Un refus que Wave nomme
--    donne PROVIDER_DECLINED ; tout autre paiement FAILED, sans cause comprise, donne PROVIDER_ERROR ; hors FAILED, la
--    cause est effacée. La révision avance de un sur les seuls paiements dont la cause change : le contrat veut que
--    Payment.revision augmente strictement à chaque modification enregistrée du paiement.
-- 2. Table payment_refunds : les textes fixés par le cœur deviennent des codes.
-- 3. La base n'admet plus que ces codes, et exige la cause d'un paiement FAILED (celle d'un remboursement l'est depuis
--    V74).
--
-- La table payment_wave_webhook_events n'a jamais eu de colonne pour ce code. Le journal d'audit des remboursements
-- (payment_refund_journal) n'est pas réécrit : seul le commentaire de sa colonne cause est posé.

UPDATE payments AS payment
SET failure_reason = normalised.failure_reason,
    revision = payment.revision + 1
FROM (
    SELECT id,
        CASE
            WHEN status <> 'FAILED' THEN NULL
            WHEN failure_reason IN ('blocked-account', 'cross-border-payment-not-allowed', 'customer-age-restricted',
                'insufficient-funds', 'kyb-limits-exceeded', 'payer-mobile-mismatch') THEN 'PROVIDER_DECLINED'
            ELSE 'PROVIDER_ERROR'
        END AS failure_reason
    FROM payments
) AS normalised
WHERE payment.id = normalised.id AND payment.failure_reason IS DISTINCT FROM normalised.failure_reason;

UPDATE payment_refunds
SET failure_reason = CASE
        WHEN outcome_recorded_by_user_id IS NOT NULL THEN 'SUPPORT_REPORTED'
        WHEN failure_reason = 'La demande n''est pas partie chez Wave.' THEN 'NOT_SENT'
        ELSE 'PROVIDER_DECLINED'
    END
WHERE status = 'FAILED';

-- V66 interdisait déjà une cause hors FAILED ; elle devient obligatoire sur FAILED.
ALTER TABLE payments DROP CONSTRAINT payments_failure_reason_ck;
ALTER TABLE payments
    ADD CONSTRAINT payments_failure_reason_ck CHECK ((status = 'FAILED') = (failure_reason IS NOT NULL)),
    ADD CONSTRAINT payments_failure_reason_value_ck CHECK (failure_reason IN ('PROVIDER_DECLINED', 'PROVIDER_ERROR'));

ALTER TABLE payment_refunds
    ADD CONSTRAINT payment_refunds_failure_reason_value_ck CHECK (
        failure_reason IN ('PROVIDER_DECLINED', 'NOT_SENT', 'SUPPORT_REPORTED'));

COMMENT ON COLUMN payments.failure_reason IS
    'Cause normalisée de l''échec (PaymentFailureReason) : jamais le code du fournisseur.';
COMMENT ON COLUMN payment_refunds.failure_reason IS
    'Cause normalisée de l''échec (RefundFailureReason) : jamais la réponse du fournisseur.';
COMMENT ON COLUMN payment_refund_journal.cause IS
    'Avant V83 : texte français fixé par le cœur (SUPPORT_REPORTED pour une issue notée par le support) ; depuis V83 :'
    ' code RefundFailureReason. Ligne « à vérifier », avant comme depuis : nom RefundUnconfirmedReason.';
