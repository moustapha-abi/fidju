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
import org.springframework.test.web.servlet.MockMvc;
import sn.fidju.TestDatabaseConfiguration;

/**
 * Profil par défaut sans {@code FIDJU_OIDC_ISSUER_URI} (C41) : aucun émetteur par défaut hors du profil {@code dev}.
 * Le cœur démarre, ses sondes répondent, et tous les jetons sont refusés, y compris un jeton du royaume local de
 * développement. Le décodeur réel est utilisé (aucun décodeur de test).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestDatabaseConfiguration.class)
class DefaultProfileWithoutIssuerTests {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private FidjuSecurityProperties properties;

    @Test
    void noIssuerByDefaultOutsideDev() {
        assertThat(properties.oidc().issuerUri()).isNullOrEmpty();
    }

    @Test
    void healthIsUpWithoutIssuer() throws Exception {
        mvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void everyTokenIsRejectedWithoutIssuer() throws Exception {
        for (String issuer : new String[] {TestTokens.DEV_ISSUER, TestTokens.ISSUER}) {
            mvc.perform(get("/api/test/admin")
                            .header(
                                    HttpHeaders.AUTHORIZATION,
                                    TestTokens.token("fidju-backoffice", "ADMIN").issuer(issuer).bearer()))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        }
    }
}
