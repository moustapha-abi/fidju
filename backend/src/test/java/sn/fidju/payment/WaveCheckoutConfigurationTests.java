package sn.fidju.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Choix de la passerelle Wave, contrôle des réglages, corps de la demande et expiration de la session. */
class WaveCheckoutConfigurationTests {

    private static WaveCheckoutProperties properties(String provider, String baseUrl, String apiKey) {
        return new WaveCheckoutProperties(
                provider,
                baseUrl,
                apiKey,
                "https://exemple.invalid/succes",
                "https://exemple.invalid/echec",
                Duration.ofSeconds(3),
                Duration.ofSeconds(8),
                Duration.ofMinutes(30));
    }

    private static WaveCheckoutProperties withSessionTtl(String provider, Duration ttl) {
        WaveCheckoutProperties valid = properties(provider, "https://api.wave.invalid", "fausse-cle");
        return new WaveCheckoutProperties(
                valid.provider(),
                valid.baseUrl(),
                valid.apiKey(),
                valid.successUrl(),
                valid.errorUrl(),
                valid.connectTimeout(),
                valid.readTimeout(),
                ttl);
    }

    @ParameterizedTest
    @ValueSource(strings = {"fake", "wave"})
    void anOpenProviderNeedsAStrictlyPositiveSessionTtl(String provider) {
        for (Duration invalid : new Duration[] {null, Duration.ZERO, Duration.ofMinutes(-1)}) {
            assertThatThrownBy(() -> WaveCheckoutConfiguration.gateway(withSessionTtl(provider, invalid), false))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("default-session-ttl");
        }
    }

    @Test
    void theExpiryOfWaveIsKeptAndTheDefaultAppliesWithoutOne() {
        Instant createdAt = Instant.parse("2026-12-28T10:00:00Z");
        Instant fromWave = Instant.parse("2026-12-28T10:05:00Z");
        Duration ttl = Duration.ofMinutes(30);

        assertThat(PaymentRules.sessionExpiry(fromWave, createdAt, ttl)).isEqualTo(fromWave);
        assertThat(PaymentRules.sessionExpiry(null, createdAt, ttl))
                .isEqualTo(Instant.parse("2026-12-28T10:30:00Z"));
    }

    @Test
    void nothingConfiguredMeansClosed() {
        assertThat(WaveCheckoutConfiguration.gateway(properties("", "", ""), false).isAvailable()).isFalse();
        assertThat(WaveCheckoutConfiguration.gateway(properties(null, null, null), false).isAvailable()).isFalse();
    }

    @Test
    void fakeAndWaveProvidersAreOpen() {
        assertThat(WaveCheckoutConfiguration.gateway(properties("fake", "", ""), false))
                .isInstanceOf(FakeWaveCheckoutGateway.class);
        assertThat(WaveCheckoutConfiguration.gateway(
                        properties("wave", "https://api.wave.invalid", "fausse-cle"), false))
                .isInstanceOf(HttpWaveCheckoutGateway.class);
    }

    @Test
    void invalidSettingsStopTheStartupWithoutQuotingTheValues() {
        assertThatThrownBy(() -> WaveCheckoutConfiguration.gateway(properties("autre", "", ""), false))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> WaveCheckoutConfiguration.gateway(
                        properties("wave", "https://api.wave.invalid", ""), false))
                .hasMessageContaining("api-key");
        assertThatThrownBy(() -> WaveCheckoutConfiguration.gateway(
                        properties("wave", "http://api.wave.invalid", "fausse-cle"), false))
                .hasMessageContaining("base-url")
                .hasMessageNotContaining("api.wave.invalid");
        assertThat(WaveCheckoutConfiguration.gateway(properties("wave", "http://127.0.0.1:1", "fausse-cle"), true))
                .isInstanceOf(HttpWaveCheckoutGateway.class);
    }

    @Test
    void theKeyNeverAppearsInTheProperties() {
        assertThat(properties("wave", "https://api.wave.invalid", "fausse-cle").toString())
                .doesNotContain("fausse-cle");
    }

    @Test
    void theRequestNeedsARideAndAKnownProvider() {
        assertThatThrownBy(() -> PaymentRules.mobileMoneyPayment(null)).isInstanceOf(PaymentException.class);
        assertThatThrownBy(() -> PaymentRules.mobileMoneyPayment(new MobileMoneyPaymentRequest(null, "WAVE")))
                .isInstanceOf(PaymentException.class);
        assertThatThrownBy(() -> PaymentRules.mobileMoneyPayment(
                        new MobileMoneyPaymentRequest(java.util.UUID.randomUUID(), "CASH")))
                .isInstanceOf(PaymentException.class);
    }

    @Test
    void aSessionExpiresAtItsInstant() {
        Instant now = Instant.parse("2026-12-28T10:00:00Z");

        assertThat(PaymentRules.isSessionExpired(null, now)).isFalse();
        assertThat(PaymentRules.isSessionExpired(now.plusSeconds(1), now)).isFalse();
        assertThat(PaymentRules.isSessionExpired(now, now)).isTrue();
    }
}
