package sn.fidju.account.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;

/**
 * Sans aucune valeur de limite de débit ({@code fidju.anonymous-access.*} : aucune valeur par défaut, ADR 0063,
 * décision 7), le cœur démarre et l'accès sans compte reste <strong>fermé</strong> : l'appel sans jeton reçoit
 * {@code 401 UNAUTHENTICATED} comme avant l'ouverture, jamais un accès sans limite. Les appels avec un jeton ne changent
 * pas.
 */
@SpringBootTest(properties = {
    "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
    "fidju.pricing.estimate-validity=10m"
})
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
class AnonymousAccessClosedSecurityTests {

    private static final String BODY = "{\"pickup\":{\"lat\":0.5,\"lng\":0.5},\"dropoff\":{\"lat\":0.5,\"lng\":0.5}}";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void registerTheRoleTablet() {
        TestTablets.ensureRoleTablet(jdbc);
    }

    @Test
    void landmarksStayClosedWithoutToken() throws Exception {
        expectUnauthenticated(mvc.perform(get("/api/v1/places/landmarks")));
    }

    @Test
    void estimatesStayClosedWithoutToken() throws Exception {
        expectUnauthenticated(mvc.perform(post("/api/v1/pricing/estimates")
                .contentType(MediaType.APPLICATION_JSON).content(BODY)));
    }

    @Test
    void callsWithATokenAreNotAffected() throws Exception {
        mvc.perform(get("/api/v1/places/landmarks")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor("PASSENGER").bearer()))
                .andExpect(status().isOk());
    }

    private static void expectUnauthenticated(ResultActions actions) throws Exception {
        actions.andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("https://fidju.sn/problems/unauthenticated"))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }
}
