package sn.fidju.payment;

import java.time.Instant;
import java.util.UUID;

/**
 * Ligne de la table {@code payment_refunds} (migration V74). Motif et détail sont des textes libres :
 * {@link #toString()} ne les montre pas.
 *
 * @param providerAnswered faux tant que l'appel au fournisseur n'a pas abouti
 */
record StoredRefund(
        UUID id,
        UUID paymentId,
        UUID rideId,
        PaymentMethod method,
        RefundMode mode,
        RefundStatus status,
        long amountXof,
        String reason,
        String manualDetails,
        String providerReference,
        String failureReason,
        RefundUnconfirmedReason unconfirmedReason,
        boolean providerAnswered,
        UUID requestedByUserId,
        String requestedByRole,
        Instant createdAt,
        Instant completedAt) {

    /** Ce remboursement avec l'issue donnée par le fournisseur. */
    StoredRefund resolved(
            RefundStatus next,
            String reference,
            String failure,
            RefundUnconfirmedReason unconfirmed,
            Instant completed) {
        return new StoredRefund(id, paymentId, rideId, method, mode, next, amountXof, reason, manualDetails, reference,
                failure, unconfirmed, true, requestedByUserId, requestedByRole, createdAt, completed);
    }

    @Override
    public String toString() {
        return "StoredRefund[id=" + id + ", paymentId=" + paymentId + ", mode=" + mode + ", status=" + status
                + ", amountXof=" + amountXof + ", motif masqué]";
    }
}
