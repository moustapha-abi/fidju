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

    @Test
    void readsAFailureWithAKnownCodeOnly() {
        String body = "{\"id\":\"EV_1\",\"type\":\"checkout.session.payment_failed\",\"data\":{\"id\":\"cos-1\","
                + "\"last_payment_error\":{\"code\":\"%s\",\"message\":\"texte\"}}}";

        assertThat(parse(body.formatted("insufficient-funds")).orElseThrow().failureReason())
                .isEqualTo("insufficient-funds");
        assertThat(parse(body.formatted("inconnu")).orElseThrow().failureReason()).isNull();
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
