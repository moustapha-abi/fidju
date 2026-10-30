package sn.fidju.account.security;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Jetons de test signés localement, à la forme des jetons d'accès Keycloak du royaume de développement.
 *
 * <p>La clé RSA est générée au chargement de la classe ; aucun Keycloak n'est contacté. Publique pour les tests des
 * routes des autres modules, avec {@link TestJwtDecoderConfiguration}.
 */
public final class TestTokens {

    /**
     * Émetteur des jetons de test hors du profil {@code dev} : une adresse {@code https://} fictive, jamais contactée
     * (le décodeur de test lit la clé publique en mémoire). Les tests la fixent par une propriété.
     */
    public static final String ISSUER = "https://auth.fidju.test/realms/fidju";

    /** Émetteur par défaut du profil {@code dev} ({@code application-dev.yml}), seul profil où {@code http://} est admis. */
    static final String DEV_ISSUER = "http://localhost:8180/realms/fidju";
    static final String AUDIENCE = "fidju-backend";

    private static final KeyPair KEYS = generate();
    private static final KeyPair OTHER_KEYS = generate();

    private TestTokens() {}

    static RSAPublicKey publicKey() {
        return (RSAPublicKey) KEYS.getPublic();
    }

    public static Builder token(String azp, String... realmRoles) {
        return new Builder(azp, List.of(realmRoles));
    }

    public static final class Builder {
        private final JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder();
        private KeyPair signingKeys = KEYS;

        private Builder(String azp, List<String> realmRoles) {
            Instant now = Instant.now();
            claims.issuer(ISSUER)
                    .subject(UUID.randomUUID().toString())
                    .audience(List.of(AUDIENCE, "account"))
                    .issueTime(Date.from(now))
                    .expirationTime(Date.from(now.plus(Duration.ofMinutes(5))))
                    .jwtID(UUID.randomUUID().toString())
                    .claim("typ", "Bearer")
                    .claim("realm_access", Map.of("roles", realmRoles));
            if (azp != null) {
                claims.claim("azp", azp);
            }
        }

        /** Identifiant du compte ({@code sub}) ; aléatoire par défaut. */
        public Builder subject(String subject) {
            claims.subject(subject);
            return this;
        }

        Builder issuer(String issuer) {
            claims.issuer(issuer);
            return this;
        }

        Builder audience(String... audience) {
            claims.audience(List.of(audience));
            return this;
        }

        Builder type(String type) {
            claims.claim("typ", type);
            return this;
        }

        Builder expiredSince(Duration duration) {
            Instant expiry = Instant.now().minus(duration);
            claims.issueTime(Date.from(expiry.minus(Duration.ofMinutes(5)))).expirationTime(Date.from(expiry));
            return this;
        }

        Builder withoutExpiry() {
            claims.expirationTime(null);
            return this;
        }

        Builder signedWithUnknownKey() {
            signingKeys = OTHER_KEYS;
            return this;
        }

        String encode() {
            try {
                SignedJWT jwt = new SignedJWT(
                        new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test").build(), claims.build());
                jwt.sign(new RSASSASigner(signingKeys.getPrivate()));
                return jwt.serialize();
            } catch (JOSEException e) {
                throw new IllegalStateException(e);
            }
        }

        public String bearer() {
            return "Bearer " + encode();
        }
    }

    private static KeyPair generate() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
