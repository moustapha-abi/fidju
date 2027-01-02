package sn.fidju.payment;

import java.time.Instant;
import java.util.UUID;

/**
 * Ligne de la table {@code payment_refunds} (migrations V74 et V79). Motif, détail et commentaire sont des textes
 * libres : {@link #toString()} ne les montre pas.
 *
 * @param providerAnswered faux tant que l'appel au fournisseur n'a pas abouti
 * @param supportCheckRequiredAt heure à laquelle le dernier renvoi par le cœur est resté sans réponse, sinon
 *     {@code null} ; gardée après la sortie de {@code UNCONFIRMED}
 * @param outcomeRecordedByUserId agent du support qui a noté l'issue, sinon {@code null}, comme le rôle et le
 *     commentaire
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
        RefundFailureReason failureReason,
        RefundUnconfirmedReason unconfirmedReason,
        boolean providerAnswered,
        UUID requestedByUserId,
        String requestedByRole,
        Instant createdAt,
        Instant completedAt,
        Instant supportCheckRequiredAt,
        UUID outcomeRecordedByUserId,
        String outcomeRecordedByRole,
        String outcomeComment) {

    /** Ce remboursement avec l'issue donnée par le fournisseur. */
    StoredRefund resolved(
            RefundStatus next,
            String reference,
            RefundFailureReason failure,
            RefundUnconfirmedReason unconfirmed,
            Instant completed) {
        return new StoredRefund(id, paymentId, rideId, method, mode, next, amountXof, reason, manualDetails, reference,
                failure, unconfirmed, true, requestedByUserId, requestedByRole, createdAt, completed,
                supportCheckRequiredAt, outcomeRecordedByUserId, outcomeRecordedByRole, outcomeComment);
    }

    /** Ce remboursement avec l'issue notée par le support. */
    StoredRefund recorded(
            RefundStatus next,
            String reference,
            RefundFailureReason failure,
            UUID actorUserId,
            String actorRole,
            String comment,
            Instant completed) {
        return new StoredRefund(id, paymentId, rideId, method, mode, next, amountXof, reason, manualDetails, reference,
                failure, null, providerAnswered, requestedByUserId, requestedByRole, createdAt, completed,
                supportCheckRequiredAt, actorUserId, actorRole, comment);
    }

    @Override
    public String toString() {
        return "StoredRefund[id=" + id + ", paymentId=" + paymentId + ", mode=" + mode + ", status=" + status
                + ", amountXof=" + amountXof + ", textes masqués]";
    }
}
