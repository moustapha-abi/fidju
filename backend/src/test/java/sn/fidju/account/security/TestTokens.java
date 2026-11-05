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

    /**
     * Tablette libre des tests de rôles ({@link #tokenFor}) : sa fiche est posée par
     * {@code sn.fidju.TestTablets#ensureRoleTablet}, pour que les jetons {@code DRIVER} et {@code TABLET} passent les
     * contrôles d'entrée et que seul le rôle de la route décide.
     */
    public static final UUID ROLE_TABLET = UUID.fromString("0190d0a0-0000-7000-8000-00000000abcd");

    /**
     * Jeton du rôle, émis par son client habituel : {@code PASSENGER} par l'app passager, {@code DRIVER} par un
     * chauffeur connecté sur {@link #ROLE_TABLET}, {@code TABLET} par le compte de service de cette tablette, les autres
     * par le back-office.
     */
    public static Builder tokenFor(String role) {
        return switch (role) {
            case "PASSENGER" -> token("fidju-passenger-app", role);
            case "DRIVER" -> driverOn(ROLE_TABLET);
            case "TABLET" -> tabletAccount(ROLE_TABLET);
            default -> token("fidju-backoffice", role);
        };
    }

    /** Client Keycloak de la tablette dont la fiche porte cet identifiant ({@code fidju-tablette-<tabletId>}, ADR 0040). */
    public static String tabletClient(UUID tabletId) {
        return "fidju-tablette-" + tabletId;
    }

    /**
     * Jeton d'utilisateur d'un chauffeur connecté sur la tablette (flux code d'autorisation) : client de la tablette,
     * rôle {@code DRIVER}, sans la revendication du compte de service.
     */
    public static Builder driverOn(UUID tabletId) {
        return token(tabletClient(tabletId), "DRIVER");
    }

    /**
     * Jeton du compte de service de la tablette (flux client credentials) : client de la tablette, rôle {@code TABLET},
     * et la revendication {@code client_id} que Keycloak pose sur ce seul jeton.
     */
    public static Builder tabletAccount(UUID tabletId) {
        String client = tabletClient(tabletId);
        return token(client, "TABLET").claim("client_id", client);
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

        /** Revendication quelconque, ajoutée ou remplacée. */
        public Builder claim(String name, Object value) {
            claims.claim(name, value);
            return this;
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
