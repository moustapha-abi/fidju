package sn.fidju.account.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import sn.fidju.FidjuApplication;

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
        SpringApplicationBuilder application =
                defaultProfile("fidju.security.oidc.issuer-uri=http://auth.fidju.test/realms/fidju");

        assertThatThrownBy(() -> {
                    try (ConfigurableApplicationContext context = application.run()) {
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
        SpringApplicationBuilder application = defaultProfile(
                "fidju.security.oidc.issuer-uri=https://auth.fidju.test/auth/realms/fidju",
                "fidju.security.oidc.jwk-set-uri=http://keycloak:8080/auth/realms/fidju/protocol/openid-connect/certs");

        try (ConfigurableApplicationContext context = application.run()) {
            assertThat(context.isActive()).isTrue();
        }
    }

    private static SpringApplicationBuilder defaultProfile(String... properties) {
        String[] all = new String[properties.length + 1];
        all[0] = "server.port=0";
        System.arraycopy(properties, 0, all, 1, properties.length);
        return new SpringApplicationBuilder(FidjuApplication.class).properties(all);
    }
}
