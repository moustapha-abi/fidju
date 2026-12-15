package sn.fidju.keycloak.ticket;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.util.Base64;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Vérifie un ticket signé par le cœur (JWS compact, ES256 seul). Logique pure : ni API Keycloak, ni horloge
 * propre (l'heure est passée en paramètre), pour être testée sans serveur. Le format est décrit dans le README.
 *
 * <p>Ordre : taille, structure, en-tête, clé, signature, revendications, dates, garde de redémarrage, puis
 * consommation du jti. Un ticket n'est consommé que s'il a passé tout le reste.
 */
public final class TicketValidator {

    /** Durée de vie maximale d'un ticket (exp - iat), en secondes : borne ferme, non réglable. */
    public static final long MAX_LIFETIME_SECONDS = 60;
    /** Tolérance d'horloge, en secondes, pour iat dans le futur et pour exp. */
    public static final long CLOCK_SKEW_SECONDS = 5;
    public static final int MAX_TICKET_LENGTH = 2048;
    /** 31 décembre 9999 : borne qui interdit tout dépassement d'entier dans les calculs de dates. */
    private static final long MAX_EPOCH_SECONDS = 253_402_300_799L;

    private static final Pattern BASE64URL = Pattern.compile("[A-Za-z0-9_-]+");
    private static final Pattern SUBJECT = Pattern.compile("[A-Za-z0-9-]{1,64}");
    private static final Pattern JTI = Pattern.compile("[A-Za-z0-9._~-]{1,128}");
    private static final Set<String> REQUIRED_CLAIMS = Set.of("iss", "aud", "sub", "iat", "exp", "jti");

    // Doublons de clés JSON refusés ; rien après le document.
    private static final ObjectMapper JSON = new ObjectMapper(
            JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    public sealed interface Result {
        /** Ticket valide et consommé : {@code subject} est l'identifiant Keycloak du compte. */
        record Accepted(String subject, String jti) implements Result { }

        record Refused(Refusal reason) implements Result { }
    }

    private final String issuer;
    private final String audience;
    private final TicketKeys keys;
    private final long startedAtSeconds;
    private final ReplayGuard replayGuard;

    /**
     * @param startedAtSeconds heure de démarrage de Keycloak : tout ticket émis jusqu'à cet instant (+ tolérance)
     *     est refusé, car un ticket déjà utilisé avant un redémarrage ne serait plus dans la mémoire du rejeu
     */
    public TicketValidator(String issuer, String audience, TicketKeys keys, long startedAtSeconds, ReplayGuard replayGuard) {
        this.issuer = issuer;
        this.audience = audience;
        this.keys = keys;
        this.startedAtSeconds = startedAtSeconds;
        this.replayGuard = replayGuard;
    }

    public Result validate(String ticket, long nowSeconds) {
        if (issuer == null || issuer.isBlank() || audience == null || audience.isBlank()
                || startedAtSeconds < 0 || startedAtSeconds > MAX_EPOCH_SECONDS) {
            return refuse(Refusal.BAD_CONFIGURATION);
        }
        if (keys.isEmpty()) {
            return refuse(Refusal.NO_VALID_KEY);
        }
        if (ticket == null || ticket.isEmpty()) {
            return refuse(Refusal.NO_PARAMETER);
        }
        if (ticket.length() > MAX_TICKET_LENGTH) {
            return refuse(Refusal.TOO_LONG);
        }
        String[] parts = ticket.split("\\.", -1);
        if (parts.length != 3) {
            return refuse(Refusal.MALFORMED);
        }
        for (String part : parts) {
            if (!BASE64URL.matcher(part).matches()) {
                return refuse(Refusal.MALFORMED);
            }
        }

        JsonNode header = parseObject(parts[0]);
        if (header == null) {
            return refuse(Refusal.MALFORMED);
        }
        // Algorithme : ES256 exactement. « none », HS256, RS256 et le reste sont refusés ici.
        if (!isText(header.get("alg"), "ES256")) {
            return refuse(Refusal.BAD_ALGORITHM);
        }
        if (header.has("crit")) {
            return refuse(Refusal.MALFORMED);
        }
        JsonNode kidNode = header.get("kid");
        if (kidNode == null || !kidNode.isTextual()) {
            return refuse(Refusal.UNKNOWN_KEY);
        }
        Optional<ECPublicKey> key = keys.find(kidNode.textValue());
        if (key.isEmpty()) {
            return refuse(Refusal.UNKNOWN_KEY);
        }

        if (!signatureValid(key.get(), parts)) {
            return refuse(Refusal.BAD_SIGNATURE);
        }

        // La signature est bonne : on lit enfin les revendications.
        JsonNode claims = parseObject(parts[1]);
        if (claims == null) {
            return refuse(Refusal.MALFORMED);
        }
        for (String name : REQUIRED_CLAIMS) {
            if (!claims.has(name) || claims.get(name).isNull()) {
                return refuse(Refusal.MISSING_CLAIM);
            }
        }
        if (!claims.get("iss").isTextual() || !claims.get("aud").isTextual() || !claims.get("sub").isTextual()
                || !claims.get("jti").isTextual()) {
            return refuse(Refusal.BAD_CLAIM); // dont aud sous forme de liste : une seule valeur, en chaîne
        }
        if (!issuer.equals(claims.get("iss").textValue())) {
            return refuse(Refusal.BAD_ISSUER);
        }
        if (!audience.equals(claims.get("aud").textValue())) {
            return refuse(Refusal.BAD_AUDIENCE);
        }
        String subject = claims.get("sub").textValue();
        String jti = claims.get("jti").textValue();
        if (!SUBJECT.matcher(subject).matches() || !JTI.matcher(jti).matches()) {
            return refuse(Refusal.BAD_CLAIM);
        }
        Long iat = epochSeconds(claims.get("iat"));
        Long exp = epochSeconds(claims.get("exp"));
        if (iat == null || exp == null) {
            return refuse(Refusal.BAD_CLAIM);
        }

        // Dates : toutes bornées (1 à MAX_EPOCH_SECONDS), donc sans dépassement dans les sommes ci-dessous.
        if (exp <= iat || exp - iat > MAX_LIFETIME_SECONDS) {
            return refuse(Refusal.BAD_LIFETIME);
        }
        if (iat > nowSeconds + CLOCK_SKEW_SECONDS) {
            return refuse(Refusal.NOT_YET_VALID);
        }
        if (nowSeconds > exp + CLOCK_SKEW_SECONDS) {
            return refuse(Refusal.EXPIRED);
        }
        if (iat <= startedAtSeconds + CLOCK_SKEW_SECONDS) {
            return refuse(Refusal.ISSUED_BEFORE_START);
        }

        // Dernière étape : consommation atomique. Conservé jusqu'à la fin de validité, tolérance comprise.
        long ttl = Math.max(CLOCK_SKEW_SECONDS, exp + CLOCK_SKEW_SECONDS - nowSeconds) + CLOCK_SKEW_SECONDS;
        try {
            if (!replayGuard.firstUse(jti, ttl)) {
                return refuse(Refusal.REPLAYED);
            }
        } catch (RuntimeException e) {
            return refuse(Refusal.STORE_FAILURE); // en cas de doute, refus
        }
        return new Result.Accepted(subject, jti);
    }

    private static Result refuse(Refusal reason) {
        return new Result.Refused(reason);
    }

    private static boolean isText(JsonNode node, String expected) {
        return node != null && node.isTextual() && expected.equals(node.textValue());
    }

    /** Entier entre 1 et MAX_EPOCH_SECONDS, sinon null : refuse 0, les négatifs, les décimaux, les très grands nombres. */
    private static Long epochSeconds(JsonNode node) {
        if (node == null || !node.isIntegralNumber() || !node.canConvertToLong()) {
            return null;
        }
        long value = node.longValue();
        return value >= 1 && value <= MAX_EPOCH_SECONDS ? value : null;
    }

    private static JsonNode parseObject(String base64url) {
        try {
            byte[] raw = Base64.getUrlDecoder().decode(base64url);
            JsonNode node = JSON.readTree(raw);
            return node != null && node.isObject() ? node : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean signatureValid(ECPublicKey key, String[] parts) {
        try {
            byte[] signature = Base64.getUrlDecoder().decode(parts[2]);
            if (signature.length != 64) {
                return false;
            }
            Signature verifier = Signature.getInstance("SHA256withECDSAinP1363Format");
            verifier.initVerify(key);
            verifier.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
            return verifier.verify(signature);
        } catch (Exception e) {
            return false;
        }
    }
}
