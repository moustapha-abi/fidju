package sn.fidju.account.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import sn.fidju.FidjuApplication;
import sn.fidju.TestDatabase;

/**
 * Émetteur des jetons hors du profil {@code dev} (C41) : vide (tous les jetons refusés) ou en {@code https://} ; toute
 * autre valeur empêche le démarrage. Le profil {@code dev} admet le royaume local en {@code http://}.
 */
class IssuerConfigurationTests {

    // ---------------------------------------------------------------- règle seule

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
        "   ",
        "https://fidju.sn/auth/realms/fidju",
        "HTTPS://fidju.sn/auth/realms/fidju",
        "https://auth.fidju.test:8443/realms/fidju"
    })
    void emptyOrHttpsIssuerIsAcceptedOutsideDev(String issuer) {
        assertThatCode(() -> SecurityConfiguration.requireHttpsIssuerOutsideDev(issuer, false))
                .doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "http://localhost:8180/realms/fidju",
        "http://keycloak:8080/auth/realms/fidju",
        "fidju.sn/auth/realms/fidju",
        "https:///realms/fidju",
        " https://fidju.sn/auth/realms/fidju",
        "ftp://fidju.sn/realms/fidju"
    })
    void otherIssuerIsRefusedOutsideDev(String issuer) {
        assertThatThrownBy(() -> SecurityConfiguration.requireHttpsIssuerOutsideDev(issuer, false))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("FIDJU_OIDC_ISSUER_URI")
                .hasMessageContaining("https://");
    }

    @Test
    void httpIssuerIsAcceptedInDev() {
        assertThatCode(() -> SecurityConfiguration.requireHttpsIssuerOutsideDev(TestTokens.DEV_ISSUER, true))
                .doesNotThrowAnyException();
    }

    // ---------------------------------------------------------------- démarrage du cœur, profil par défaut

    @Test
    void httpIssuerPreventsStartupInDefaultProfile() {
        assertThatThrownBy(() -> {
                    try (ConfigurableApplicationContext context =
                            runDefaultProfile("--fidju.security.oidc.issuer-uri=http://auth.fidju.test/realms/fidju")) {
                        // Ne doit pas démarrer.
                    }
                })
                .rootCause()
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("https://")
                .hasMessageContaining("http://auth.fidju.test/realms/fidju");
    }

    @Test
    void httpsIssuerWithInternalHttpKeySetStartsInDefaultProfile() {
        try (ConfigurableApplicationContext context = runDefaultProfile(
                "--fidju.security.oidc.issuer-uri=https://auth.fidju.test/auth/realms/fidju",
                "--fidju.security.oidc.jwk-set-uri=http://keycloak:8080/auth/realms/fidju/protocol/openid-connect/certs")) {
            assertThat(context.isActive()).isTrue();
            assertThat(context.getBean(FidjuSecurityProperties.class).oidc().issuerUri())
                    .isEqualTo("https://auth.fidju.test/auth/realms/fidju");
        }
    }

    // ---------------------------------------------------------------- revendication du compte de service (ADR 0040)

    /** Une revendication hors de la liste fermée empêche le démarrage (revue de conformité, constat 1). */
    @ParameterizedTest
    @ValueSource(strings = {"azp", "preferred_username"})
    void aForbiddenServiceAccountClaimPreventsStartup(String claim) {
        assertThatThrownBy(() -> {
                    try (ConfigurableApplicationContext context = runDefaultProfile(
                            "--fidju.security.oidc.issuer-uri=https://auth.fidju.test/auth/realms/fidju",
                            "--fidju.security.service-account-client-claim=" + claim)) {
                        // Ne doit pas démarrer.
                    }
                })
                .rootCause()
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("fidju.security.service-account-client-claim");
    }

    @Test
    void theKeycloakServiceAccountClaimStarts() {
        try (ConfigurableApplicationContext context = runDefaultProfile(
                "--fidju.security.oidc.issuer-uri=https://auth.fidju.test/auth/realms/fidju",
                "--fidju.security.service-account-client-claim=client_id")) {
            assertThat(context.isActive()).isTrue();
            assertThat(context.getBean(FidjuSecurityProperties.class).serviceAccountClientClaim()).isEqualTo("client_id");
        }
    }

    /**
     * Démarre le cœur dans le profil par défaut, sur la base de test ({@link TestDatabase}). Les réglages passent en
     * arguments de ligne de commande : des propriétés par défaut ({@code SpringApplicationBuilder.properties}) seraient
     * masquées par {@code application.yml}.
     */
    private static ConfigurableApplicationContext runDefaultProfile(String... arguments) {
        List<String> all = new ArrayList<>();
        all.add("--server.port=0");
        all.addAll(List.of(TestDatabase.commandLineArguments()));
        all.addAll(List.of(arguments));
        return new SpringApplicationBuilder(FidjuApplication.class).run(all.toArray(String[]::new));
    }
}
