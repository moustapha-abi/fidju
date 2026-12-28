package sn.fidju.payment;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Reçu enregistré (table {@code payment_receipts}, V61) : ce qui est figé à son émission. Ni nom, ni numéro, ni lieu.
 *
 * @param receiptId identifiant du reçu (UUID v7)
 * @param paymentId paiement qui a réglé la course, {@code null} pour un montant dû nul
 * @param issuedAt enregistrement du reçu
 */
record StoredReceipt(
        UUID receiptId,
        UUID rideId,
        UUID paymentId,
        PaymentMethod method,
        long announcedPriceXof,
        long discountXof,
        long amountPaidXof,
        Instant paidAt,
        Instant issuedAt) {

    StoredReceipt {
        Objects.requireNonNull(receiptId, "receiptId");
        Objects.requireNonNull(rideId, "rideId");
        Objects.requireNonNull(method, "method");
        Objects.requireNonNull(paidAt, "paidAt");
        Objects.requireNonNull(issuedAt, "issuedAt");
    }
}
