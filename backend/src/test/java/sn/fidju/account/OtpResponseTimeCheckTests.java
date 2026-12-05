package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/**
 * Contrôle de {@code min-response-time} avec le fournisseur réel, sans Spring : au moins 2 secondes (ADR 0078), une
 * fois l'envoi asynchrone (ADR 0076). L'échéance d'envoi du fournisseur n'entre plus dans le calcul.
 */
class OtpResponseTimeCheckTests {

    private static OtpProperties properties(Duration minResponseTime) {
        return new OtpProperties(6, Duration.ofMinutes(5), 5, Duration.ofMinutes(15), 3, Duration.ofHours(1), null, 10,
                Duration.ofHours(1), minResponseTime, 4, 100);
    }

    private static MockEnvironment lafricamobile() {
        return new MockEnvironment().withProperty(OtpResponseTimeCheck.PROVIDER_PROPERTY, "lafricamobile");
    }

    @Test
    void theMinimumIsTwoSeconds() {
        assertThat(OtpResponseTimeCheck.MINIMUM).isEqualTo(Duration.ofSeconds(2));
    }

    @Test
    void aValueBelowTwoSecondsIsRefusedWithLafricamobile() {
        assertThatThrownBy(() -> new OtpResponseTimeCheck(properties(Duration.ofSeconds(1)), lafricamobile()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("fidju.account.otp.min-response-time")
                .hasMessageContaining("PT2S");
        assertThatThrownBy(() -> new OtpResponseTimeCheck(properties(Duration.ofMillis(1999)), lafricamobile()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void twoSecondsOrMoreIsAcceptedWithLafricamobile() {
        assertThatCode(() -> new OtpResponseTimeCheck(properties(Duration.ofSeconds(2)), lafricamobile()))
                .doesNotThrowAnyException();
        assertThatCode(() -> new OtpResponseTimeCheck(properties(Duration.ofSeconds(9)), lafricamobile()))
                .doesNotThrowAnyException();
    }

    /** L'ancienne règle (échéance d'envoi + 1 s) ne s'applique plus : le fournisseur n'est plus dans la requête. */
    @Test
    void theProviderSendTimeoutNoLongerRaisesTheMinimum() {
        MockEnvironment env = lafricamobile().withProperty("fidju.notification.sms.lafricamobile.read-timeout", "12s");

        assertThatCode(() -> new OtpResponseTimeCheck(properties(Duration.ofSeconds(2)), env))
                .doesNotThrowAnyException();
    }

    @Test
    void withTheFakeProviderOrNoValueNothingIsChecked() {
        assertThatCode(() -> new OtpResponseTimeCheck(
                        properties(Duration.ofMillis(10)),
                        new MockEnvironment().withProperty(OtpResponseTimeCheck.PROVIDER_PROPERTY, "fake")))
                .doesNotThrowAnyException();
        assertThatCode(() -> new OtpResponseTimeCheck(properties(null), lafricamobile()))
                .doesNotThrowAnyException();
    }
}
