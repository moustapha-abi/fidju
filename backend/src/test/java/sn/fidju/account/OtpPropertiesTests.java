package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

/** Paramètres du code SMS : valeurs par défaut de l'ADR 0031 et contrôles au démarrage ; sans contexte Spring. */
class OtpPropertiesTests {

    @Test
    void defaultsAreThoseOfAdr0031WithoutResendDelay() {
        OtpProperties properties = bind(Map.of());

        assertThat(properties.codeLength()).isEqualTo(6);
        assertThat(properties.validity()).isEqualTo(Duration.ofMinutes(5));
        assertThat(properties.maxFailedAttempts()).isEqualTo(5);
        assertThat(properties.lockDuration()).isEqualTo(Duration.ofMinutes(15));
        assertThat(properties.maxRequestsPerWindow()).isEqualTo(3);
        assertThat(properties.requestWindow()).isEqualTo(Duration.ofHours(1));
        assertThat(properties.resendDelay()).isNull();
        assertThat(properties.sendThreads()).isEqualTo(4);
        assertThat(properties.sendQueueCapacity()).isEqualTo(100);
    }

    @Test
    void theSendExecutorNeedsAtLeastOneThreadAndOneQueueSlot() {
        assertRefused("send-threads", "0");
        assertRefused("send-queue-capacity", "0");
    }

    @Test
    void globalSmsLimitAndMinimumResponseTimeHaveNoDefaultValue() {
        OtpProperties properties = bind(Map.of());

        assertThat(properties.globalSmsLimit()).isNull();
        assertThat(properties.globalSmsWindow()).isNull();
        assertThat(properties.minResponseTime()).isNull();
        assertThat(properties.hasGlobalSmsLimit()).isFalse();
        assertThat(properties.missingGlobalSmsSettings())
                .containsExactly("fidju.account.otp.global-sms-limit", "fidju.account.otp.global-sms-window");
    }

    @Test
    void globalSmsLimitNeedsBothValuesAndNamesTheMissingOne() {
        OtpProperties onlyLimit = bind(Map.of("fidju.account.otp.global-sms-limit", "50"));
        assertThat(onlyLimit.hasGlobalSmsLimit()).isFalse();
        assertThat(onlyLimit.missingGlobalSmsSettings()).containsExactly("fidju.account.otp.global-sms-window");

        OtpProperties both = bind(Map.of(
                "fidju.account.otp.global-sms-limit", "50",
                "fidju.account.otp.global-sms-window", "1h",
                "fidju.account.otp.min-response-time", "300ms"));
        assertThat(both.hasGlobalSmsLimit()).isTrue();
        assertThat(both.missingGlobalSmsSettings()).isEmpty();
        assertThat(both.globalSmsLimit()).isEqualTo(50);
        assertThat(both.globalSmsWindow()).isEqualTo(Duration.ofHours(1));
        assertThat(both.minResponseTime()).isEqualTo(Duration.ofMillis(300));
    }

    @Test
    void theRouteNeedsTheGlobalLimitAndTheMinimumResponseTime() {
        assertThat(bind(Map.of()).missingRouteSettings())
                .containsExactly(
                        "fidju.account.otp.global-sms-limit",
                        "fidju.account.otp.global-sms-window",
                        "fidju.account.otp.min-response-time");
        assertThat(bind(Map.of(
                                "fidju.account.otp.global-sms-limit", "5",
                                "fidju.account.otp.global-sms-window", "1h"))
                        .missingRouteSettings())
                .containsExactly("fidju.account.otp.min-response-time");
        assertThat(bind(Map.of(
                                "fidju.account.otp.global-sms-limit", "5",
                                "fidju.account.otp.global-sms-window", "1h",
                                "fidju.account.otp.min-response-time", "9s"))
                        .missingRouteSettings())
                .isEmpty();
    }

    @Test
    void everyParameterCanBeSet() {
        OtpProperties properties = bind(Map.of(
                "fidju.account.otp.code-length", "8",
                "fidju.account.otp.validity", "3m",
                "fidju.account.otp.max-failed-attempts", "3",
                "fidju.account.otp.lock-duration", "30m",
                "fidju.account.otp.max-requests-per-window", "5",
                "fidju.account.otp.request-window", "2h",
                "fidju.account.otp.resend-delay", "45s"));

        assertThat(properties.codeLength()).isEqualTo(8);
        assertThat(properties.validity()).isEqualTo(Duration.ofMinutes(3));
        assertThat(properties.maxFailedAttempts()).isEqualTo(3);
        assertThat(properties.lockDuration()).isEqualTo(Duration.ofMinutes(30));
        assertThat(properties.maxRequestsPerWindow()).isEqualTo(5);
        assertThat(properties.requestWindow()).isEqualTo(Duration.ofHours(2));
        assertThat(properties.resendDelay()).isEqualTo(Duration.ofSeconds(45));
    }

    @Test
    void outOfBoundsValuesPreventStartupAndNameTheProperty() {
        assertRefused("code-length", "3");
        assertRefused("code-length", "9");
        assertRefused("validity", "0s");
        assertRefused("validity", "-1m");
        assertRefused("max-failed-attempts", "0");
        assertRefused("lock-duration", "0s");
        assertRefused("max-requests-per-window", "0");
        assertRefused("request-window", "0s");
        assertRefused("resend-delay", "0s");
        assertRefused("global-sms-limit", "0");
        assertRefused("global-sms-window", "0s");
        assertRefused("min-response-time", "0s");
    }

    private static void assertRefused(String name, String value) {
        assertThatThrownBy(() -> bind(Map.of("fidju.account.otp." + name, value)))
                .isInstanceOf(BindException.class)
                .rootCause()
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("fidju.account.otp." + name);
    }

    private static OtpProperties bind(Map<String, String> values) {
        return new Binder(new MapConfigurationPropertySource(values))
                .bindOrCreate("fidju.account.otp", OtpProperties.class);
    }
}
