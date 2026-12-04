package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/** Contrôle de {@code min-response-time} face à l'échéance d'envoi du fournisseur SMS, sans Spring. */
class OtpResponseTimeCheckTests {

    private static OtpProperties properties(Duration minResponseTime) {
        return new OtpProperties(6, Duration.ofMinutes(5), 5, Duration.ofMinutes(15), 3, Duration.ofHours(1), null, 10,
                Duration.ofHours(1), minResponseTime);
    }

    private static MockEnvironment lafricamobile() {
        return new MockEnvironment().withProperty(OtpResponseTimeCheck.PROVIDER_PROPERTY, "lafricamobile");
    }

    @Test
    void aValueBelowTheDefaultSendTimeoutIsRefusedWithLafricamobile() {
        assertThatThrownBy(() -> new OtpResponseTimeCheck(properties(Duration.ofSeconds(5)), lafricamobile()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("fidju.account.otp.min-response-time")
                .hasMessageContaining("fidju.notification.sms.lafricamobile.read-timeout")
                .hasMessageContaining("marge technique");
    }

    @Test
    void aValueEqualToTheSendTimeoutWithoutTheMarginIsRefused() {
        assertThatThrownBy(() -> new OtpResponseTimeCheck(properties(Duration.ofSeconds(8)), lafricamobile()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("PT9S");
        assertThatThrownBy(() -> new OtpResponseTimeCheck(properties(Duration.ofMillis(8999)), lafricamobile()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aValueBelowAConfiguredSendTimeoutIsRefused() {
        MockEnvironment env = lafricamobile()
                .withProperty(OtpResponseTimeCheck.READ_TIMEOUT_PROPERTY, "12s");

        assertThatThrownBy(() -> new OtpResponseTimeCheck(properties(Duration.ofSeconds(12)), env))
                .isInstanceOf(IllegalStateException.class);
        assertThatCode(() -> new OtpResponseTimeCheck(properties(Duration.ofSeconds(13)), env))
                .doesNotThrowAnyException();
    }

    @Test
    void aValueAtLeastTheDefaultSendTimeoutPlusTheMarginIsAccepted() {
        assertThatCode(() -> new OtpResponseTimeCheck(properties(Duration.ofSeconds(9)), lafricamobile()))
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
