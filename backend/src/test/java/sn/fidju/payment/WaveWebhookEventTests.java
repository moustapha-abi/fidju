package sn.fidju.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Lecture de la charge utile supposée de Wave (données fictives). */
class WaveWebhookEventTests {

    @Test
    void readsASuccessAndKeepsNothingAboutThePayer() {
        WaveWebhookEvent event = parse("{\"id\":\"EV_1\",\"type\":\"checkout.session.completed\",\"data\":{"
                        + "\"id\":\"cos-1\",\"amount\":\"500\",\"currency\":\"XOF\",\"payment_status\":\"succeeded\","
                        + "\"transaction_id\":\"T_1\",\"sender_mobile\":\"+221000000000\"}}")
                .orElseThrow();

        assertThat(event.kind()).isEqualTo(WaveWebhookEvent.Kind.SUCCESS);
        assertThat(event.amountXof()).isEqualTo(500L);
        assertThat(event.toString()).doesNotContain("221000000000", "cos-1", "T_1");
    }

    private static final String FAILED = "{\"id\":\"EV_1\",\"type\":\"checkout.session.payment_failed\","
            + "\"data\":{\"id\":\"cos-1\"%s}}";

    @ParameterizedTest
    @ValueSource(
            strings = {
                "blocked-account",
                "cross-border-payment-not-allowed",
                "customer-age-restricted",
                "insufficient-funds",
                "kyb-limits-exceeded",
                "payer-mobile-mismatch"
            })
    void aCodeThatWaveNamesIsADeclineAndIsNotKept(String code) {
        WaveWebhookEvent event = failure(code);

        assertThat(event.failureReason()).isEqualTo(PaymentFailureReason.PROVIDER_DECLINED);
        assertThat(event.toString()).contains("PROVIDER_DECLINED").doesNotContain(code);
    }

    @ParameterizedTest
    @ValueSource(strings = {"payment-failure", "code-inconnu-fictif", "code avec des espaces"})
    void aGenericOrUnknownCodeFallsBackToProviderErrorAndIsNotKept(String code) {
        WaveWebhookEvent event = failure(code);

        assertThat(event.failureReason()).isEqualTo(PaymentFailureReason.PROVIDER_ERROR);
        assertThat(event.toString()).doesNotContain(code);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", ",\"last_payment_error\":{}", ",\"last_payment_error\":{\"code\":null}"})
    void aFailureWithoutCodeFallsBackToProviderError(String error) {
        assertThat(parse(FAILED.formatted(error)).orElseThrow().failureReason())
                .isEqualTo(PaymentFailureReason.PROVIDER_ERROR);
    }

    private static WaveWebhookEvent failure(String code) {
        return parse(FAILED.formatted(
                        ",\"last_payment_error\":{\"code\":\"" + code + "\",\"message\":\"texte\"}"))
                .orElseThrow();
    }

    @Test
    void anyOtherTypeHasNothingToProcess() {
        assertThat(parse("{\"id\":\"EV_1\",\"type\":\"test.test_event\"}").orElseThrow().kind())
                .isEqualTo(WaveWebhookEvent.Kind.OTHER);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "pas du json",
                "[]",
                "{\"type\":\"test.test_event\"}",
                "{\"id\":\"EV_1\",\"type\":\"checkout.session.payment_failed\",\"data\":{}}",
                "{\"id\":\"EV_1\",\"type\":\"checkout.session.completed\",\"data\":{\"id\":\"cos-1\","
                        + "\"payment_status\":\"succeeded\",\"amount\":\"500.5\"}}"
            })
    void anUnreadableBodyIsRefused(String body) {
        assertThat(parse(body)).isEmpty();
    }

    private static Optional<WaveWebhookEvent> parse(String body) {
        return WaveWebhookEvent.parse(body.getBytes(StandardCharsets.UTF_8));
    }
}
