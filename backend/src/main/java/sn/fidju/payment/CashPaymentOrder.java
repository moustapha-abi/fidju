package sn.fidju.payment;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Encaissement en espèces contrôlé ({@link PaymentRules#cashPayment}).
 *
 * <p>Le motif d'écart est un texte libre : {@link #toString()} ne le montre pas.
 *
 * @param amountXof montant encaissé, au moins 0
 * @param discrepancyReason motif d'écart tel que reçu, ou {@code null}
 * @param occurredAt heure du geste sur la tablette, tronquée à la milliseconde, ou {@code null}
 */
record CashPaymentOrder(UUID rideId, long amountXof, String discrepancyReason, Instant occurredAt) {

    CashPaymentOrder {
        Objects.requireNonNull(rideId, "rideId");
        if (amountXof < 0) {
            throw new IllegalArgumentException("Montant encaissé négatif.");
        }
    }

    @Override
    public String toString() {
        return "CashPaymentOrder[rideId=" + rideId + ", amountXof=" + amountXof + ", motif "
                + (discrepancyReason == null ? "absent" : "masqué") + ", occurredAt=" + occurredAt + "]";
    }
}
