package sn.fidju.payment;

import java.time.Instant;
import java.util.UUID;

/**
 * Schéma {@code Payment} du contrat. Champs sans source dans cette partie : {@code refundedAmountXof} et
 * {@code pendingRefundAmountXof} valent 0 (remboursements, L1-PAY-03) ; {@code providerReference},
 * {@code checkoutUrl}, {@code expiresAt} et {@code failureReason} sont {@code null} (paiement mobile, L1-PAY-02) ;
 * {@code recordedBy.displayName} est {@code null}, comme les autres auteurs servis par le cœur.
 *
 * <p>Le motif d'écart est un texte libre : {@link #toString()} ne le montre pas.
 */
record PaymentView(
        UUID id,
        UUID rideId,
        PaymentMethod method,
        PaymentStatus status,
        long revision,
        long amountXof,
        Long announcedPriceXof,
        Long amountDueXof,
        long refundedAmountXof,
        long pendingRefundAmountXof,
        String discrepancyReason,
        String providerReference,
        String checkoutUrl,
        Instant expiresAt,
        String failureReason,
        ActorView recordedBy,
        Instant createdAt,
        Instant completedAt) {

    /** Schéma {@code Actor} : auteur d'une action. */
    record ActorView(UUID userId, String role, String displayName) {}

    static PaymentView of(StoredPayment payment) {
        return new PaymentView(
                payment.id(),
                payment.rideId(),
                payment.method(),
                payment.status(),
                payment.revision(),
                payment.amountXof(),
                payment.announcedPriceXof(),
                payment.amountDueXof(),
                0L,
                0L,
                payment.discrepancyReason(),
                null,
                null,
                null,
                null,
                payment.recordedByRole() == null
                        ? null
                        : new ActorView(payment.recordedByUserId(), payment.recordedByRole(), null),
                payment.createdAt(),
                payment.completedAt());
    }

    @Override
    public String toString() {
        return "Payment[id=" + id + ", rideId=" + rideId + ", method=" + method + ", status=" + status + ", revision="
                + revision + ", motif masqué]";
    }
}
