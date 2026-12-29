package sn.fidju.payment;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Vérification de l'en-tête {@code Wave-Signature} : {@code t=<secondes>,v1=<hex>[,v1=<hex>…]}, chaque {@code v1} étant
 * le HMAC-SHA256, avec le secret du webhook, de l'horodatage tel qu'écrit suivi du corps brut ({@code
 * L0-H3-gestes-wave-13-novembre.md}, section 9 ; à confirmer sur le compte marchand). Comparaison à durée constante ;
 * horodatage hors de la tolérance refusé. Sans secret, rien n'est accepté.
 */
@Component
@EnableConfigurationProperties(WaveWebhookProperties.class)
class WaveSignatureVerifier {

    private static final Logger log = LoggerFactory.getLogger(WaveSignatureVerifier.class);

    private static final String ALGORITHM = "HmacSHA256";

    /** Plus long en-tête lu : bien au-delà d'une rotation de secret. */
    private static final int MAX_HEADER_LENGTH = 1024;

    private final byte[] secret;
    private final Duration tolerance;
    private final Clock clock;

    WaveSignatureVerifier(WaveWebhookProperties properties, Clock clock) {
        String configured = properties.secret() == null ? "" : properties.secret().trim();
        this.secret = configured.getBytes(StandardCharsets.UTF_8);
        this.tolerance = properties.tolerance();
        this.clock = clock;
        if (tolerance == null || tolerance.isZero() || tolerance.isNegative()) {
            throw new IllegalStateException(
                    "fidju.payment.wave.webhook.tolerance doit être une durée strictement positive.");
        }
        if (secret.length == 0) {
            log.info("Notification Wave : aucun secret configuré, toute notification est refusée.");
        }
    }

    /** Vrai si l'en-tête signe ce corps avec le secret, à une heure proche de celle du serveur. */
    boolean isValid(String header, byte[] body) {
        if (secret.length == 0 || header == null || header.length() > MAX_HEADER_LENGTH) {
            return false;
        }
        String timestamp = null;
        List<String> signatures = new ArrayList<>();
        for (String part : header.split(",")) {
            String[] pair = part.trim().split("=", 2);
            if (pair.length != 2) {
                continue;
            }
            if (pair[0].equals("t")) {
                timestamp = pair[1];
            } else if (pair[0].equals("v1")) {
                signatures.add(pair[1].toLowerCase(Locale.ROOT));
            }
        }
        if (timestamp == null || !timestamp.matches("[0-9]{1,12}") || signatures.isEmpty()) {
            return false;
        }
        Duration age = Duration.between(Instant.ofEpochSecond(Long.parseLong(timestamp)), clock.instant());
        if (age.abs().compareTo(tolerance) > 0) {
            return false;
        }
        byte[] expected = HexFormat.of().formatHex(hmac(timestamp, body)).getBytes(StandardCharsets.US_ASCII);
        boolean valid = false;
        for (String signature : signatures) {
            valid |= MessageDigest.isEqual(expected, signature.getBytes(StandardCharsets.UTF_8));
        }
        return valid;
    }

    private byte[] hmac(String timestamp, byte[] body) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(secret, ALGORITHM));
            mac.update(timestamp.getBytes(StandardCharsets.US_ASCII));
            return mac.doFinal(body);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 indisponible.", e);
        }
    }
}
