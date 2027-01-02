-- L1-PAY-04 (issue #814) : total remboursé de la course (Ride.refundedAmountXof, contrat 3.39.0).
--
-- Exécutée par Flyway sous le rôle fidju_migration : aucun GRANT ici (droits par défaut de fidju_app sur rides
-- inchangés). Le module ride ne lit pas les tables du module payment à l'exécution : le total est porté par la course,
-- écrit par RidePaymentUpdates.applyRefundedAmount dans la transaction du remboursement réussi.
--
-- Total des remboursements réussis du paiement qui a payé la course : 0 sans remboursement, non nul seulement pour une
-- course PAYEE et jamais au-delà du prix payé.
ALTER TABLE rides
    ADD COLUMN refunded_amount_xof bigint NOT NULL DEFAULT 0;

ALTER TABLE rides
    ADD CONSTRAINT rides_refunded_amount_ck CHECK (
        refunded_amount_xof = 0
        OR (refunded_amount_xof > 0 AND status = 'PAYEE' AND final_price_xof IS NOT NULL
            AND refunded_amount_xof <= final_price_xof));

-- Reprise des remboursements réussis avant cette migration (L1-PAY-03, V74). La révision avance, comme à tout
-- remboursement : un client qui a déjà la course prend la nouvelle valeur.
UPDATE rides
SET refunded_amount_xof = payments.refunded_amount_xof,
    revision = rides.revision + 1
FROM payments
WHERE payments.id = rides.last_payment_id
  AND rides.status = 'PAYEE'
  AND payments.refunded_amount_xof > 0;

COMMENT ON COLUMN rides.refunded_amount_xof IS
    'Total des remboursements réussis du paiement qui a payé la course (XOF) ; servi au passager seulement.';
