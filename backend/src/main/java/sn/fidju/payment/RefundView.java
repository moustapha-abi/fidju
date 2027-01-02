package sn.fidju.payment;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.UUID;

/** Schéma {@code Refund} du contrat ; les clés nulles sont écrites. */
@JsonInclude(JsonInclude.Include.ALWAYS)
record RefundView(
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
        PaymentView.ActorView requestedBy,
        Instant createdAt,
        Instant completedAt,
        Instant supportCheckRequiredAt,
        PaymentView.ActorView outcomeRecordedBy,
        String outcomeComment) {

    static RefundView of(StoredRefund refund) {
        return new RefundView(
                refund.id(),
                refund.paymentId(),
                refund.rideId(),
                refund.method(),
                refund.mode(),
                refund.status(),
                refund.amountXof(),
                refund.reason(),
                refund.manualDetails(),
                refund.providerReference(),
                refund.failureReason(),
                refund.unconfirmedReason(),
                new PaymentView.ActorView(refund.requestedByUserId(), refund.requestedByRole(), null),
                refund.createdAt(),
                refund.completedAt(),
                refund.supportCheckRequiredAt(),
                refund.outcomeRecordedByUserId() == null
                        ? null
                        : new PaymentView.ActorView(
                                refund.outcomeRecordedByUserId(), refund.outcomeRecordedByRole(), null),
                refund.outcomeComment());
    }

    @Override
    public String toString() {
        return "Refund[id=" + id + ", paymentId=" + paymentId + ", status=" + status + ", textes masqués]";
    }
}
