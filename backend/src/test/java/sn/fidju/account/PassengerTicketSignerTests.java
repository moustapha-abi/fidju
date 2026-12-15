package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Ticket signé du passager (ADR 0077 et 0086) : forme, signature vérifiée avec la clé publique, {@code kid}, dates,
 * {@code jti}, refus des clés invalides sans jamais les recopier. Aucune clé dans le dépôt : elles sont générées en
 * mémoire.
 */
class PassengerTicketSignerTests {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final UUID ACCOUNT = UUID.fromString("0b7e2f6c-5a6e-4f2e-9c3a-1d2e3f4a5b6c");
    private static final Instant NOW = Instant.parse("2026-12-15T10:00:00.789Z");

    private final KeyPair pair = PassengerTicketTestKeys.newPair();
    private final PassengerTicketSigner signer = PassengerTicketSigner.create(
            PassengerTicketTestKeys.encodedPrivateKey(pair), PassengerTicketTestKeys.ISSUER, PassengerTicketTestKeys.AUDIENCE);

    @Test
    void isACompactJwsWithThreeBase64UrlSegments() {
        String ticket = signer.sign(ACCOUNT, NOW);

        assertThat(ticket.split("\\.", -1)).hasSize(3).allSatisfy(segment -> assertThat(segment).matches("[A-Za-z0-9_-]+"));
    }

    @Test
    void carriesExactlyTheExpectedHeaderAndClaims() throws Exception {
        String[] parts = signer.sign(ACCOUNT, NOW).split("\\.");

        JsonNode header = decode(parts[0]);
        assertThat(names(header)).containsExactlyInAnyOrder("alg", "kid");
        assertThat(header.get("alg").textValue()).isEqualTo("ES256");

        JsonNode claims = decode(parts[1]);
        assertThat(names(claims)).containsExactlyInAnyOrder("iss", "aud", "sub", "iat", "exp", "jti");
        assertThat(claims.get("iss").textValue()).isEqualTo(PassengerTicketTestKeys.ISSUER);
        assertThat(claims.get("aud").isTextual()).isTrue();
        assertThat(claims.get("aud").textValue()).isEqualTo(PassengerTicketTestKeys.AUDIENCE);
        assertThat(claims.get("sub").textValue()).isEqualTo(ACCOUNT.toString());
        assertThat(claims.get("iat").isIntegralNumber()).isTrue();
        assertThat(claims.get("exp").isIntegralNumber()).isTrue();
    }

    @Test
    void expiresSixtySecondsAfterTheIssueTimeTruncatedToTheSecond() throws Exception {
        JsonNode claims = decode(signer.sign(ACCOUNT, NOW).split("\\.")[1]);

        assertThat(claims.get("iat").longValue()).isEqualTo(NOW.getEpochSecond());
        assertThat(claims.get("exp").longValue() - claims.get("iat").longValue()).isEqualTo(60);
        assertThat(PassengerTicketSigner.LIFETIME.toSeconds()).isEqualTo(60);
    }

    @Test
    void usesAFreshRandomJtiEachTime() throws Exception {
        Set<String> jtis = new HashSet<>();
        for (int i = 0; i < 500; i++) {
            jtis.add(decode(signer.sign(ACCOUNT, NOW).split("\\.")[1]).get("jti").textValue());
        }

        assertThat(jtis).hasSize(500).allSatisfy(jti -> assertThat(jti).matches("[A-Za-z0-9._~-]{1,128}"));
        // 128 bits aléatoires, Base64url : 22 caractères.
        assertThat(jtis).allSatisfy(jti -> assertThat(jti).hasSize(22));
    }

    @Test
    void signsWithTheRawRAndSFormatOnSixtyFourBytesVerifiedByThePublicKey() throws Exception {
        String ticket = signer.sign(ACCOUNT, NOW);
        String[] parts = ticket.split("\\.");

        byte[] signature = Base64.getUrlDecoder().decode(parts[2]);
        assertThat(signature).hasSize(64);
        Signature verifier = Signature.getInstance("SHA256withECDSAinP1363Format");
        verifier.initVerify(pair.getPublic());
        verifier.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
        assertThat(verifier.verify(signature)).isTrue();

        // Une signature d'un autre ticket ne vaut pas : le ticket est bien lié à sa charge.
        String other = signer.sign(UUID.randomUUID(), NOW).split("\\.")[1];
        verifier.initVerify(pair.getPublic());
        verifier.update((parts[0] + "." + other).getBytes(StandardCharsets.US_ASCII));
        assertThat(verifier.verify(signature)).isFalse();
    }

    @Test
    void theKidIsTheRfc7638ThumbprintOfThePublicKey() throws Exception {
        String kid = decode(signer.sign(ACCOUNT, NOW).split("\\.")[0]).get("kid").textValue();

        assertThat(kid).isEqualTo(expectedKid((ECPublicKey) pair.getPublic())).hasSize(43);
    }

    /** Calcul indépendant du code testé : JWK minimal, membres dans l'ordre alphabétique, coordonnées sur 32 octets. */
    private static String expectedKid(ECPublicKey key) throws Exception {
        Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
        String jwk = "{\"crv\":\"P-256\",\"kty\":\"EC\",\"x\":\"" + b64.encodeToString(fixed32(key.getW().getAffineX()))
                + "\",\"y\":\"" + b64.encodeToString(fixed32(key.getW().getAffineY())) + "\"}";
        return b64.encodeToString(MessageDigest.getInstance("SHA-256").digest(jwk.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void theKidIsDerivedEvenWhenACoordinateOfThePublicKeyIsShorterThan32Bytes() throws Exception {
        // Tire des clés jusqu'à en trouver une dont une coordonnée tient sur moins de 32 octets (environ 1 sur 128) :
        // la coordonnée doit être complétée par des zéros à gauche pour l'empreinte.
        KeyPair shortCoordinate = null;
        for (int i = 0; i < 20_000 && shortCoordinate == null; i++) {
            KeyPair candidate = PassengerTicketTestKeys.newPair();
            ECPublicKey key = (ECPublicKey) candidate.getPublic();
            if (key.getW().getAffineX().bitLength() <= 247 || key.getW().getAffineY().bitLength() <= 247) {
                shortCoordinate = candidate;
            }
        }
        assertThat(shortCoordinate).as("une clé à coordonnée courte a été trouvée").isNotNull();
        PassengerTicketSigner s = PassengerTicketSigner.create(
                PassengerTicketTestKeys.encodedPrivateKey(shortCoordinate), PassengerTicketTestKeys.ISSUER, PassengerTicketTestKeys.AUDIENCE);
        String[] parts = s.sign(ACCOUNT, NOW).split("\\.");

        assertThat(decode(parts[0]).get("kid").textValue())
                .isEqualTo(expectedKid((ECPublicKey) shortCoordinate.getPublic()));
        Signature verifier = Signature.getInstance("SHA256withECDSAinP1363Format");
        verifier.initVerify(shortCoordinate.getPublic());
        verifier.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
        assertThat(verifier.verify(Base64.getUrlDecoder().decode(parts[2]))).isTrue();
    }

    @Test
    void acceptsAPemEnvelopeAndLineBreaks() throws Exception {
        String base64 = PassengerTicketTestKeys.encodedPrivateKey(pair);
        String pem = "-----BEGIN PRIVATE KEY-----\n" + base64.replaceAll("(.{64})", "$1\n") + "\n-----END PRIVATE KEY-----\n";

        PassengerTicketSigner fromPem =
                PassengerTicketSigner.create(pem, PassengerTicketTestKeys.ISSUER, PassengerTicketTestKeys.AUDIENCE);

        assertThat(decode(fromPem.sign(ACCOUNT, NOW).split("\\.")[0]).get("kid").textValue())
                .isEqualTo(decode(signer.sign(ACCOUNT, NOW).split("\\.")[0]).get("kid").textValue());
    }

    @Test
    void escapesTheIssuerAndTheAudienceInTheJson() throws Exception {
        PassengerTicketSigner odd = PassengerTicketSigner.create(
                PassengerTicketTestKeys.encodedPrivateKey(pair), "a\"b\\c\nd", "é\u0001\"");

        JsonNode claims = decode(odd.sign(ACCOUNT, NOW).split("\\.")[1]);

        assertThat(claims.get("iss").textValue()).isEqualTo("a\"b\\c\nd");
        assertThat(claims.get("aud").textValue()).isEqualTo("é\u0001\"");
    }

    @Test
    void refusesAnInvalidPrivateKeyWithoutRepeatingIt() {
        String rsa = PassengerTicketTestKeys.rsaEncodedPrivateKey();
        String p384 = PassengerTicketTestKeys.encodedPrivateKey(PassengerTicketTestKeys.pair("secp384r1"));
        String garbage = "cle-invalide-a-ne-jamais-recopier";
        String notDer = Base64.getEncoder().encodeToString("pas une cle".getBytes(StandardCharsets.UTF_8));
        List<String> invalid = new ArrayList<>(List.of(rsa, p384, garbage, notDer, "", "   ", "-----BEGIN PRIVATE KEY-----"));
        invalid.add(null);

        for (String key : invalid) {
            assertThatThrownBy(() -> PassengerTicketSigner.create(key, PassengerTicketTestKeys.ISSUER, PassengerTicketTestKeys.AUDIENCE))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasNoCause()
                    .satisfies(failure -> {
                        // Message fixe exact : il ne peut donc reprendre aucun octet de la clé.
                        assertThat(failure.getMessage()).isEqualTo("Clé privée illisible : une clé EC de la courbe P-256 au"
                                + " format PKCS#8 en Base64 est attendue.");
                    });
        }
    }

    @Test
    void refusesAnEmptyIssuerOrAudienceAndOneThatMakesTheTicketTooLong() {
        String key = PassengerTicketTestKeys.encodedPrivateKey(pair);

        assertThatThrownBy(() -> PassengerTicketSigner.create(key, " ", PassengerTicketTestKeys.AUDIENCE))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PassengerTicketSigner.create(key, PassengerTicketTestKeys.ISSUER, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PassengerTicketSigner.create(key, "x".repeat(3000), PassengerTicketTestKeys.AUDIENCE))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining("xxxx");
    }

    @Test
    void toStringShowsNoKeyMaterial() {
        String text = signer.toString();

        assertThat(text).doesNotContain(PassengerTicketTestKeys.encodedPrivateKey(pair)).doesNotContain(PassengerTicketTestKeys.ISSUER);
        assertThat(Pattern.compile("[A-Za-z0-9+/=]{40,}").matcher(text).find()).isFalse();
    }

    private static JsonNode decode(String segment) throws Exception {
        return JSON.readTree(Base64.getUrlDecoder().decode(segment));
    }

    private static List<String> names(JsonNode object) {
        List<String> names = new ArrayList<>();
        for (Iterator<String> it = object.fieldNames(); it.hasNext(); ) {
            names.add(it.next());
        }
        return names;
    }

    private static byte[] fixed32(BigInteger n) {
        byte[] raw = n.toByteArray();
        byte[] out = new byte[32];
        int length = Math.min(raw.length, 32);
        System.arraycopy(raw, raw.length - length, out, 32 - length, length);
        return out;
    }
}
