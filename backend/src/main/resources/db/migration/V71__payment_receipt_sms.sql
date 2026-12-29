-- L1-PAY-04, partie 2 : envoi du reçu par SMS (sendRideReceiptSms, et envoi automatique au passage à PAYEE d'une course
-- saisie par l'opérateur).
--
-- Exécutée par Flyway sous le rôle fidju_migration. Les droits de fidju_app viennent des droits par défaut ; les droits
-- plus étroits sur payment_receipt_sms_dispatches (SELECT et INSERT) sont posés par le rappel afterMigrate.sql.
--
-- Aucune donnée personnelle : ni numéro, ni texte du SMS, ni nom. Le numéro est relu à l'envoi.

-- Demandes d'envoi d'un reçu (module payment) : base de la limite des envois par course et de l'envoi automatique unique.
CREATE TABLE payment_receipt_sms_dispatches (
    id           uuid        NOT NULL,
    ride_id      uuid        NOT NULL,
    receipt_id   uuid        NOT NULL,
    trigger_kind varchar(10) NOT NULL,
    requested_at timestamptz NOT NULL,
    CONSTRAINT payment_receipt_sms_dispatches_pk PRIMARY KEY (id),
    CONSTRAINT payment_receipt_sms_dispatches_ride_fk FOREIGN KEY (ride_id) REFERENCES rides (id) ON DELETE CASCADE,
    CONSTRAINT payment_receipt_sms_dispatches_receipt_fk FOREIGN KEY (receipt_id)
        REFERENCES payment_receipts (id) ON DELETE CASCADE,
    CONSTRAINT payment_receipt_sms_dispatches_trigger_ck CHECK (trigger_kind IN ('AUTOMATIC', 'REQUEST'))
);

CREATE INDEX payment_receipt_sms_dispatches_ride_ix ON payment_receipt_sms_dispatches (ride_id);

-- Un seul envoi automatique par course.
CREATE UNIQUE INDEX payment_receipt_sms_dispatches_automatic_uk
    ON payment_receipt_sms_dispatches (ride_id) WHERE trigger_kind = 'AUTOMATIC';

COMMENT ON TABLE payment_receipt_sms_dispatches IS
    'Demandes d''envoi du reçu par SMS (L1-PAY-04) ; ni numéro ni texte.';

-- Un SMS au plus par demande (module notification) : réservation écrite avant l'appel à la passerelle.
CREATE TABLE receipt_sms_notifications (
    dispatch_id uuid        NOT NULL,
    created_at  timestamptz NOT NULL,
    CONSTRAINT receipt_sms_notifications_pk PRIMARY KEY (dispatch_id)
);

COMMENT ON TABLE receipt_sms_notifications IS
    'Réservation de l''envoi d''un SMS de reçu, une par demande (L1-PAY-04) ; ni numéro ni texte.';
