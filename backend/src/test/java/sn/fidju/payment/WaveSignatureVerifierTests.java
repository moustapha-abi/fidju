package sn.fidju.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** Signature {@code Wave-Signature} : secret et corps fictifs. */
class WaveSignatureVerifierTests {

    private static final Instant NOW = Instant.parse("2026-12-29T10:00:00Z");
    private static final String SECRET = "secret-fictif";
    private static final byte[] BODY = "{\"id\":\"EV_1\"}".getBytes(StandardCharsets.UTF_8);

    private final WaveSignatureVerifier verifier = verifier(SECRET);

    @Test
    void acceptsASignatureOfTheTimestampFollowedByTheRawBody() {
        assertThat(verifier.isValid(header(NOW, SECRET), BODY)).isTrue();
    }

    @Test
    void acceptsAnyOfSeveralSignatures() {
        String valid = header(NOW, SECRET);
        String header = valid.replace(",v1=", ",v1=00,v1=");

        assertThat(verifier.isValid(header, BODY)).isTrue();
    }

    @Test
    void refusesAnotherSecretOrAnAlteredBody() {
        assertThat(verifier.isValid(header(NOW, "autre"), BODY)).isFalse();
        assertThat(verifier.isValid(header(NOW, SECRET), "{\"id\":\"EV_2\"}".getBytes(StandardCharsets.UTF_8)))
                .isFalse();
    }

    @Test
    void refusesATimestampOutsideTheTolerance() {
        assertThat(verifier.isValid(header(NOW.minusSeconds(300), SECRET), BODY)).isTrue();
        assertThat(verifier.isValid(header(NOW.minusSeconds(301), SECRET), BODY)).isFalse();
        assertThat(verifier.isValid(header(NOW.plusSeconds(301), SECRET), BODY)).isFalse();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"t=abc,v1=00", "v1=00", "t=1", "n'importe quoi"})
    void refusesAMissingOrMalformedHeader(String header) {
        assertThat(verifier.isValid(header, BODY)).isFalse();
    }

    @ParameterizedTest
    @NullAndEmptySource
    void refusesEverythingWithoutASecret(String secret) {
        assertThat(verifier(secret).isValid(header(NOW, SECRET), BODY)).isFalse();
    }

    @Test
    void refusesToStartWithoutAPositiveTolerance() {
        assertThatThrownBy(() -> new WaveSignatureVerifier(
                        new WaveWebhookProperties(SECRET, Duration.ZERO), Clock.systemUTC()))
                .isInstanceOf(IllegalStateException.class);
    }

    private static WaveSignatureVerifier verifier(String secret) {
        return new WaveSignatureVerifier(
                new WaveWebhookProperties(secret, Duration.ofMinutes(5)), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    static String header(Instant at, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String timestamp = Long.toString(at.getEpochSecond());
            mac.update(timestamp.getBytes(StandardCharsets.US_ASCII));
            return "t=" + timestamp + ",v1=" + HexFormat.of().formatHex(mac.doFinal(BODY));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
