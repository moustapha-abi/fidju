package sn.fidju.account.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Jeton du compte de service ou jeton d'utilisateur (contrat 3.2.0, « Rôles selon le flux ») : seule la revendication
 * posée par Keycloak compte, jamais le nom d'utilisateur.
 */
class ServiceAccountTokensTests {

    private static final String CLIENT = "fidju-tablette-0190d0a0-0000-7000-8000-0000000000a1";

    private final ServiceAccountTokens tokens = new ServiceAccountTokens(null);

    @Test
    void theServiceAccountTokenCarriesItsClientInTheKeycloakClaim() {
        assertThat(tokens.isServiceAccountToken(jwt(Map.of("azp", CLIENT, "client_id", CLIENT)))).isTrue();
    }

    @Test
    void anyOtherTokenIsAUserToken() {
        assertThat(tokens.isServiceAccountToken(jwt(Map.of("azp", CLIENT)))).isFalse();
        assertThat(tokens.isServiceAccountToken(jwt(Map.of("azp", CLIENT, "client_id", "fidju-backoffice")))).isFalse();
        assertThat(tokens.isServiceAccountToken(jwt(Map.of("azp", CLIENT, "client_id", 42)))).isFalse();
        assertThat(tokens.isServiceAccountToken(jwt(Map.of("client_id", CLIENT)))).isFalse();
        assertThat(tokens.isServiceAccountToken(jwt(Map.of("azp", " ", "client_id", " ")))).isFalse();
        // Le nom d'utilisateur ne compte jamais.
        assertThat(tokens.isServiceAccountToken(jwt(Map.of(
                        "azp", CLIENT, "preferred_username", "service-account-" + CLIENT))))
                .isFalse();
    }

    @Test
    void theClaimCanBeConfigured() {
        ServiceAccountTokens configured = new ServiceAccountTokens("clientId");
        assertThat(configured.isServiceAccountToken(jwt(Map.of("azp", CLIENT, "clientId", CLIENT)))).isTrue();
        assertThat(configured.isServiceAccountToken(jwt(Map.of("azp", CLIENT, "client_id", CLIENT)))).isFalse();
        assertThat(new ServiceAccountTokens(" ").isServiceAccountToken(jwt(Map.of("azp", CLIENT, "client_id", CLIENT))))
                .isTrue();
    }

    private static Jwt jwt(Map<String, Object> claims) {
        Jwt.Builder builder = Jwt.withTokenValue("jeton")
                .header("alg", "RS256")
                .subject("0190d0a0-0000-7000-8000-0000000000b1")
                .issuedAt(Instant.now());
        claims.forEach(builder::claim);
        return builder.build();
    }
}
