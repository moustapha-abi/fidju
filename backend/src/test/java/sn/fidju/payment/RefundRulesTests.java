package sn.fidju.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Règles de {@code createRefund} et de {@code recordRefundOutcome}, choix de la passerelle de remboursement. */
class RefundRulesTests {

    private static final UUID PAYMENT = UUID.randomUUID();
    private static final long LARGE = 5_000_000_000L;

    @Test
    void anAmountBeyondAnIntIsKeptAsIs() {
        RefundOrder order = RefundRules.order(PAYMENT, body(LARGE, "Motif", "PROVIDER", null));

        assertThat(order.amountXof()).isEqualTo(LARGE);
    }

    @Test
    void theTextLimitCountsCharactersNotBytes() {
        String reason = "é".repeat(RefundRules.TEXT_MAX_LENGTH);

        assertThat(RefundRules.order(PAYMENT, body(500, reason, "PROVIDER", null)).reason()).isEqualTo(reason);
        assertThatThrownBy(() -> RefundRules.order(PAYMENT, body(500, reason + "é", "PROVIDER", null)))
                .isInstanceOf(PaymentException.class);
    }

    @Test
    void theManualDescriptionIsNotKeptForTheProvider() {
        assertThat(RefundRules.order(PAYMENT, body(500, "Motif", "PROVIDER", "Détail")).manualDetails())
                .isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"CASH_COLLECTION", "MERCHANT_QR_DECLARATION"})
    void thereIsNoProviderRefundOutsideTheOnlineCheckout(String channel) {
        PaymentChannel kind = PaymentChannel.valueOf(channel);
        StoredPayment payment = payment(kind == PaymentChannel.CASH_COLLECTION ? PaymentMethod.CASH : PaymentMethod.WAVE,
                kind);
        RefundOrder order = RefundRules.order(PAYMENT, body(500, "Motif", "PROVIDER", null));

        assertThatThrownBy(() -> RefundRules.check(payment, order, true))
                .isInstanceOfSatisfying(PaymentException.class, refused -> assertThat(refused.code())
                        .isEqualTo(PaymentErrorCode.REFUND_PROVIDER_NOT_SUPPORTED));
    }

    @Test
    void theOutcomeTextLimitsAreThoseOfTheContract() {
        String comment = "é".repeat(RefundRules.TEXT_MAX_LENGTH);
        String reference = "r".repeat(RefundRules.PROVIDER_REFERENCE_MAX_LENGTH);

        assertThat(outcome("SUCCEEDED", comment, reference).providerReference()).isEqualTo(reference);
        assertThatThrownBy(() -> outcome("SUCCEEDED", comment + "é", reference))
                .isInstanceOf(PaymentException.class);
        assertThatThrownBy(() -> outcome("SUCCEEDED", comment, reference + "r"))
                .isInstanceOf(PaymentException.class);
    }

    @Test
    void theOutcomeOrderShowsNoFreeTextInItsStringForm() {
        assertThat(outcome("SUCCEEDED", "Commentaire libre", "ref-wave").toString())
                .doesNotContain("Commentaire libre", "ref-wave");
    }

    @Test
    void theGatewayIsClosedUnlessTheStubIsChosen() {
        assertThat(WaveRefundConfiguration.gateway("", "wave").isAvailable()).isFalse();
        assertThat(WaveRefundConfiguration.gateway("fake", "fake")).isInstanceOf(FakeWaveRefundGateway.class);
    }

    @Test
    void theStubIsRefusedWithARealPaymentProvider() {
        assertThatThrownBy(() -> WaveRefundConfiguration.gateway("fake", "wave"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> WaveRefundConfiguration.gateway("wave", ""))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void theStubOnlyRefundsItsOwnCheckoutSessions() {
        UUID refund = UUID.randomUUID();
        FakeWaveRefundGateway stub = new FakeWaveRefundGateway();

        assertThat(stub.refund(refund, FakeWaveCheckoutGateway.SESSION_PREFIX + PAYMENT))
                .isEqualTo(new WaveRefundGateway.Outcome.Succeeded(FakeWaveRefundGateway.REFERENCE_PREFIX + refund));
        assertThat(stub.refund(refund, "cos-reelle")).isEqualTo(new WaveRefundGateway.Outcome.NotSent());
    }

    private static RefundOutcomeOrder outcome(String outcome, String comment, String reference) {
        return RefundRules.outcomeOrder(PAYMENT, new RefundOutcomeRequest(outcome, comment, reference));
    }

    private static RefundRequest body(long amount, String reason, String mode, String details) {
        return new RefundRequest(JsonNodeFactory.instance.numberNode(amount), reason, mode, details);
    }

    private static StoredPayment payment(PaymentMethod method, PaymentChannel channel) {
        Instant now = Instant.parse("2026-12-29T10:00:00Z");
        return new StoredPayment(PAYMENT, UUID.randomUUID(), UUID.randomUUID(), method, channel,
                PaymentStatus.SUCCEEDED, 1, 500, 500, 500, null, null, null, null, null, null, null, null, now, now);
    }
}
