-- L1-PAY-02 (issue #268) : session de paiement Wave en ligne (initiateMobileMoneyPayment).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju : aucun GRANT ici.
--
-- Colonnes du schéma Payment du contrat propres au paiement en ligne : référence de la session chez le fournisseur
-- (Payment.providerReference), adresse à ouvrir pour payer (Payment.checkoutUrl, effacée dès que le paiement quitte
-- PENDING) et expiration de la session (Payment.expiresAt).
--
-- Données personnelles : aucune donnée de compte Wave (numéro, nom, solde) n'est stockée.

ALTER TABLE payments
    ADD COLUMN provider_reference varchar(100),
    ADD COLUMN checkout_url       varchar(2048),
    ADD COLUMN expires_at         timestamptz;

ALTER TABLE payments
    -- Le lien de paiement n'existe que pour un paiement en attente.
    ADD CONSTRAINT payments_checkout_url_ck CHECK (checkout_url IS NULL OR status = 'PENDING'),
    -- Ni référence, ni lien, ni expiration hors du paiement en ligne.
    ADD CONSTRAINT payments_provider_session_ck CHECK (
        channel = 'ONLINE_CHECKOUT'
        OR (provider_reference IS NULL AND checkout_url IS NULL AND expires_at IS NULL)),
    -- Une session en attente a toujours une expiration (ADR 0096) : celle du fournisseur ou celle fixée par le cœur.
    ADD CONSTRAINT payments_online_pending_expiry_ck CHECK (
        channel IS DISTINCT FROM 'ONLINE_CHECKOUT' OR status <> 'PENDING' OR expires_at IS NOT NULL);

-- Une référence de session désigne un seul paiement.
CREATE UNIQUE INDEX payments_provider_reference_uq ON payments (provider_reference)
    WHERE provider_reference IS NOT NULL;

-- Au plus un paiement en ligne en attente par course (409 PAYMENT_IN_PROGRESS), en plus du verrou de la course.
CREATE UNIQUE INDEX payments_online_pending_uq ON payments (ride_id)
    WHERE status = 'PENDING' AND channel = 'ONLINE_CHECKOUT';

COMMENT ON COLUMN payments.provider_reference IS 'Référence de la session chez le fournisseur (Payment.providerReference).';
COMMENT ON COLUMN payments.checkout_url IS 'Adresse à ouvrir pour payer, tant que le paiement est PENDING (Payment.checkoutUrl).';
COMMENT ON COLUMN payments.expires_at IS 'Expiration de la session du fournisseur (Payment.expiresAt).';
