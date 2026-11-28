package sn.fidju.account.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import sn.fidju.TestDatabaseConfiguration;

/**
 * Vérification des jetons et des rôles par l'API, profil par défaut (ni {@code dev} ni {@code recette}), avec des
 * jetons signés localement et les contrôles réels du cœur. L'émetteur, sans valeur par défaut dans ce profil, est
 * fixé à l'adresse {@code https://} fictive de {@link TestTokens#ISSUER}.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class ApiSecurityTests {

    @Autowired
    private MockMvc mvc;

    // ---------------------------------------------------------------- 401 UNAUTHENTICATED

    @Test
    void missingTokenIsRejectedWithProblemDetails() throws Exception {
        expectUnauthenticated(mvc.perform(get("/api/test/any-role")))
                .andExpect(jsonPath("$.instance").value("/api/test/any-role"));
    }

    @Test
    void malformedTokenIsRejected() throws Exception {
        expectUnauthenticated(call("/api/test/any-role", "Bearer pas-un-jeton"));
    }

    @Test
    void expiredTokenIsRejected() throws Exception {
        String token = TestTokens.token("fidju-backoffice", "ADMIN").expiredSince(Duration.ofMinutes(10)).bearer();
        expectUnauthenticated(call("/api/test/admin", token));
    }

    @Test
    void tokenWithoutExpiryIsRejected() throws Exception {
        String token = TestTokens.token("fidju-backoffice", "ADMIN").withoutExpiry().bearer();
        expectUnauthenticated(call("/api/test/admin", token));
    }

    @Test
    void tokenSignedWithAnotherKeyIsRejected() throws Exception {
        String token = TestTokens.token("fidju-backoffice", "ADMIN").signedWithUnknownKey().bearer();
        expectUnauthenticated(call("/api/test/admin", token));
    }

    @Test
    void tokenFromAnotherIssuerIsRejected() throws Exception {
        String token = TestTokens.token("fidju-backoffice", "ADMIN")
                .issuer("https://auth.fidju.test/realms/autre")
                .bearer();
        expectUnauthenticated(call("/api/test/admin", token));
    }

    @Test
    void tokenForAnotherAudienceIsRejected() throws Exception {
        String token = TestTokens.token("fidju-backoffice", "ADMIN").audience("account").bearer();
        expectUnauthenticated(call("/api/test/admin", token));
    }

    @Test
    void identityTokenIsRejected() throws Exception {
        String token = TestTokens.token("fidju-backoffice", "ADMIN").type("ID").bearer();
        expectUnauthenticated(call("/api/test/admin", token));
    }

    @Test
    void tokenWithoutAuthorizedPartyIsRejected() throws Exception {
        expectUnauthenticated(call("/api/test/admin", TestTokens.token(null, "ADMIN").bearer()));
    }

    @Test
    void tokenFromUnknownClientIsRejected() throws Exception {
        expectUnauthenticated(call("/api/test/admin", TestTokens.token("client-inconnu", "ADMIN").bearer()));
    }

    @Test
    void devCliIsRejectedOutsideDevProfile() throws Exception {
        expectUnauthenticated(call("/api/test/admin", TestTokens.token("fidju-dev-cli", "ADMIN").bearer()));
    }

    @Test
    void rejectedTokenNeverAppearsInResponseOrLogs(CapturedOutput output) throws Exception {
        String token = TestTokens.token("fidju-dev-cli", "ADMIN").encode();
        String body = expectUnauthenticated(call("/api/test/admin", "Bearer " + token))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(body).doesNotContain(token).doesNotContain("fidju-dev-cli");
        assertThat(output.getAll()).doesNotContain(token);
    }

    // ---------------------------------------------------------------- 200 et 403 FORBIDDEN

    @Test
    void backOfficeRoleThroughBackOfficeClientIsAccepted() throws Exception {
        call("/api/test/back-office", TestTokens.token("fidju-backoffice", "default-roles-fidju", "OPERATOR").bearer())
                .andExpect(status().isOk())
                .andExpect(content().json("[\"ROLE_OPERATOR\"]", true));
    }

    @Test
    void adminThroughBackOfficeClientIsAccepted() throws Exception {
        call("/api/test/admin", TestTokens.token("fidju-backoffice", "ADMIN").bearer())
                .andExpect(status().isOk())
                .andExpect(content().json("[\"ROLE_ADMIN\"]", true));
    }

    /**
     * Le client public de l'app chauffeur n'identifie aucune tablette : son jeton DRIVER est refusé (ADR 0040, point 4 ;
     * contrat 3.2.0). Les jetons des clients de tablette sont éprouvés par {@code CallingTabletSecurityTests}.
     */
    @Test
    void driverThroughDriverAppIdentifiesNoTablet() throws Exception {
        expectTabletIdentityRequired(call("/api/test/driver", TestTokens.token("fidju-driver-app", "DRIVER").bearer()));
    }

    /** Jeton d'utilisateur d'un client de tablette portant TABLET : rôle non admis selon le flux. */
    @Test
    void tabletRoleFromAUserTokenIsForbidden() throws Exception {
        expectForbidden(call("/api/test/tablet", TestTokens.token("fidju-tablette-dev-1", "default-roles-fidju", "TABLET",
                        "ADMIN").bearer()));
    }

    @Test
    void wrongRoleIsForbidden() throws Exception {
        expectForbidden(call("/api/test/back-office", TestTokens.token("fidju-passenger-app", "PASSENGER").bearer()))
                .andExpect(jsonPath("$.instance").value("/api/test/back-office"));
    }

    @Test
    void adminRoleObtainedThroughDriverAppIsRemoved() throws Exception {
        // ADMIN retiré par le client ; il reste DRIVER, refusé faute de tablette identifiée, avant les rôles de la route.
        String token = TestTokens.token("fidju-driver-app", "DRIVER", "ADMIN").bearer();

        expectTabletIdentityRequired(call("/api/test/admin", token));
        expectTabletIdentityRequired(call("/api/test/driver", token));
    }

    @Test
    void adminAccountThroughDriverAppHasNoRoleAtAll() throws Exception {
        expectForbidden(call("/api/test/any-role", TestTokens.token("fidju-driver-app", "ADMIN").bearer()));
    }

    @Test
    void rolesOutsideTheContractAreIgnored() throws Exception {
        String token = TestTokens.token(
                        "fidju-backoffice", "default-roles-fidju", "offline_access", "uma_authorization", "admin",
                        "ROLE_ADMIN")
                .bearer();
        expectForbidden(call("/api/test/any-role", token));
    }

    // ---------------------------------------------------------------- hors de /api

    @ParameterizedTest
    @ValueSource(strings = {"/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness"})
    void healthStaysPublic(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void otherActuatorEndpointsStayClosedEvenForAdmin() throws Exception {
        expectForbidden(call("/actuator/env", TestTokens.token("fidju-backoffice", "ADMIN").bearer()))
                .andExpect(content().string(not(containsString("propertySources"))));
        expectUnauthenticated(mvc.perform(get("/actuator/env")));
    }

    @Test
    void routesOutsideApiAreDeniedByDefault() throws Exception {
        expectForbidden(call("/autre", TestTokens.token("fidju-backoffice", "ADMIN").bearer()));
    }

    @Test
    void noSessionIsCreated() throws Exception {
        call("/api/test/admin", TestTokens.token("fidju-backoffice", "ADMIN").bearer())
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
                .andExpect(result -> assertThat(result.getRequest().getSession(false)).isNull());
    }

    // ---------------------------------------------------------------- outils

    private ResultActions call(String path, String authorization) throws Exception {
        return mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, authorization));
    }

    private static ResultActions expectUnauthenticated(ResultActions actions) throws Exception {
        return actions.andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("https://fidju.sn/problems/unauthenticated"))
                .andExpect(jsonPath("$.title").isString())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    private static ResultActions expectTabletIdentityRequired(ResultActions actions) throws Exception {
        return actions.andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.code").value("TABLET_IDENTITY_REQUIRED"))
                .andExpect(jsonPath("$.type").value("https://fidju.sn/problems/tablet-identity-required"));
    }

    private static ResultActions expectForbidden(ResultActions actions) throws Exception {
        return actions.andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("https://fidju.sn/problems/forbidden"))
                .andExpect(jsonPath("$.title").isString())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }
}
