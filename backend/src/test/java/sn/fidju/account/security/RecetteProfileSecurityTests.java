package sn.fidju.account.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.account.Role;

/**
 * Profil {@code recette} sans {@code FIDJU_OIDC_ISSUER_URI} : le cœur démarre, ses sondes répondent, et tous les
 * jetons sont refusés. Le décodeur réel est utilisé (aucun décodeur de test).
 */
@SpringBootTest(properties = "FIDJU_OIDC_ISSUER_URI=")
@AutoConfigureMockMvc
@ActiveProfiles("recette")
@Import(TestDatabaseConfiguration.class)
class RecetteProfileSecurityTests {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ClientRolePolicy policy;

    @Test
    void healthIsUpWithoutIssuer() throws Exception {
        mvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void everyTokenIsRejectedWithoutIssuer() throws Exception {
        mvc.perform(get("/api/test/admin")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.token("fidju-backoffice", "ADMIN").bearer()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void devCliIsUnknownInRecette() {
        assertThat(policy.isKnownClient("fidju-dev-cli")).isFalse();
        assertThat(policy.allowedRoles("fidju-backoffice"))
                .containsExactlyInAnyOrder(Role.OPERATOR, Role.FLEET_MANAGER, Role.SUPPORT, Role.ADMIN);
    }
}
