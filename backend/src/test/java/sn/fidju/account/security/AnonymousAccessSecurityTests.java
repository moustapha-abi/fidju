package sn.fidju.account.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;

/**
 * Ouverture sans compte de {@code createPriceEstimate} et {@code listLandmarks} (ADR 0061, décision 3 ; contrat 3.9.0 ;
 * issue #370), côté sécurité : admission sans en-tête {@code Authorization}, jeton contrôlé comme ailleurs, autres routes
 * inchangées, limite de débit {@code 429}. Chaque test utilise sa propre adresse (adresses de documentation, RFC 5737)
 * pour ne pas dépendre des autres.
 *
 * <p>Valeurs d'essai propres aux tests, pas des valeurs décidées (question 51) : 3 appels par adresse et par heure pour
 * les repères, des seuils très hauts pour l'estimation.
 */
@SpringBootTest(properties = {
    "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
    "fidju.pricing.estimate-validity=10m",
    "fidju.anonymous-access.landmarks.per-ip-limit=3",
    "fidju.anonymous-access.landmarks.per-ip-window=1h",
    "fidju.anonymous-access.landmarks.global-limit=100000",
    "fidju.anonymous-access.landmarks.global-window=1h",
    "fidju.anonymous-access.price-estimate.per-ip-limit=100000",
    "fidju.anonymous-access.price-estimate.per-ip-window=1h",
    "fidju.anonymous-access.price-estimate.global-limit=100000",
    "fidju.anonymous-access.price-estimate.global-window=1h"
})
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class AnonymousAccessSecurityTests {

    private static final String LANDMARKS = "/api/v1/places/landmarks";
    private static final String ESTIMATES = "/api/v1/pricing/estimates";
    private static final String BODY = "{\"pickup\":{\"lat\":0.5,\"lng\":0.5},\"dropoff\":{\"lat\":0.5,\"lng\":0.5}}";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void registerTheRoleTablet() {
        TestTablets.ensureRoleTablet(jdbc);
    }

    // ---------------------------------------------------------------- sans en-tête Authorization

    @Test
    void landmarksAreServedWithoutAnyHeader() throws Exception {
        mvc.perform(from("203.0.113.10", get(LANDMARKS)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray());
    }

    @Test
    void anEstimateWithoutAnyHeaderIsNotRefusedBySecurity() throws Exception {
        int status = mvc.perform(from("203.0.113.11", estimate(BODY))).andReturn().getResponse().getStatus();
        // 201, ou 422 OUTSIDE_SERVICE_AREA selon les zones laissées par les autres tests : jamais 401, 403 ni 429.
        assertThat(status).isIn(201, 422);
    }

    @Test
    void anAnonymousCallDoesNotStartASessionOrSetACookie() throws Exception {
        mvc.perform(from("203.0.113.12", get(LANDMARKS)))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
                .andExpect(result -> assertThat(result.getRequest().getSession(false)).isNull());
    }

    // ---------------------------------------------------------------- les autres routes ne changent pas

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
        "/api/v1/zones",
        "/api/v1/pricing/fare",
        "/api/v1/places/search",
        "/api/v1/places/landmarks/un-sous-chemin",
        "/api/v1/pricing/estimates/un-sous-chemin",
        "/api/v1/rides"
    })
    void aNeighbouringRouteStaysRefusedWithoutToken(String path) throws Exception {
        expectUnauthenticated(mvc.perform(from("203.0.113.13", get(path))));
    }

    @Test
    void otherMethodsOnTheOpenPathsStayRefusedWithoutToken() throws Exception {
        expectUnauthenticated(mvc.perform(from("203.0.113.14", post(LANDMARKS)
                .contentType(MediaType.APPLICATION_JSON).content("{}"))));
        expectUnauthenticated(mvc.perform(from("203.0.113.14", delete(LANDMARKS))));
        expectUnauthenticated(mvc.perform(from("203.0.113.14", get(ESTIMATES))));
    }

    @Test
    void refusedAnonymousCallsOnOtherRoutesDoNotCountAgainstTheLimit() throws Exception {
        String address = "203.0.113.15";
        for (int i = 0; i < 10; i++) {
            expectUnauthenticated(mvc.perform(from(address, get("/api/v1/zones"))));
        }
        mvc.perform(from(address, get(LANDMARKS))).andExpect(status().isOk());
    }

    // ---------------------------------------------------------------- un jeton présenté est contrôlé

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {LANDMARKS, ESTIMATES})
    void anInvalidTokenIsRefusedWithoutFallingBackToTheAnonymousCall(String path) throws Exception {
        expectUnauthenticated(mvc.perform(from("203.0.113.16", withBody(path)
                .header(HttpHeaders.AUTHORIZATION, "Bearer pas-un-jeton"))));
        String expired = TestTokens.tokenFor("PASSENGER").expiredSince(Duration.ofMinutes(10)).bearer();
        expectUnauthenticated(mvc.perform(from("203.0.113.16", withBody(path)
                .header(HttpHeaders.AUTHORIZATION, expired))));
        String foreignKey = TestTokens.tokenFor("PASSENGER").signedWithUnknownKey().bearer();
        expectUnauthenticated(mvc.perform(from("203.0.113.16", withBody(path)
                .header(HttpHeaders.AUTHORIZATION, foreignKey))));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {LANDMARKS, ESTIMATES})
    void anAuthorizationHeaderThatIsNotABearerTokenIsRefusedToo(String path) throws Exception {
        expectUnauthenticated(mvc.perform(from("203.0.113.17", withBody(path)
                .header(HttpHeaders.AUTHORIZATION, "Basic dXRpbGlzYXRldXI6bW90ZGVwYXNzZQ=="))));
        expectUnauthenticated(mvc.perform(from("203.0.113.17", withBody(path)
                .header(HttpHeaders.AUTHORIZATION, ""))));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"TABLET", "FLEET_MANAGER", "SUPPORT", "ADMIN"})
    void aRoleOutsideTheContractRolesIsForbiddenOnBothOperations(String role) throws Exception {
        expectForbidden(mvc.perform(from("203.0.113.18", get(LANDMARKS)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).bearer()))));
        expectForbidden(mvc.perform(from("203.0.113.18", estimate(BODY)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).bearer()))));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"PASSENGER", "DRIVER", "OPERATOR"})
    void theContractRolesAreStillAdmittedWithAToken(String role) throws Exception {
        mvc.perform(from("203.0.113.19", get(LANDMARKS)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).bearer())))
                .andExpect(status().isOk());
    }

    @Test
    void withATokenTheIdempotencyKeyIsStillRequiredForTheEstimate() throws Exception {
        mvc.perform(from("203.0.113.20", estimate(BODY)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.tokenFor("PASSENGER").subject(UUID.randomUUID().toString()).bearer())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_MISSING"));
    }

    // ---------------------------------------------------------------- limite de débit

    @Test
    void aFourthAnonymousCallFromTheSameAddressIsRefusedWithRetryAfter() throws Exception {
        String address = "203.0.113.21";
        for (int i = 0; i < 3; i++) {
            mvc.perform(from(address, get(LANDMARKS))).andExpect(status().isOk());
        }
        ResultActions refused = mvc.perform(from(address, get(LANDMARKS)))
                .andExpect(status().isTooManyRequests())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("https://fidju.sn/problems/rate-limited"))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"))
                .andExpect(jsonPath("$.title").isString())
                .andExpect(jsonPath("$.detail").isString())
                .andExpect(jsonPath("$.instance").value(LANDMARKS));
        String retryAfter = refused.andReturn().getResponse().getHeader(HttpHeaders.RETRY_AFTER);
        assertThat(retryAfter).isNotNull();
        assertThat(Long.parseLong(retryAfter)).isBetween(1L, 3600L);
    }

    @Test
    void anotherAddressAndTheOtherOperationAreNotAffected() throws Exception {
        String address = "203.0.113.22";
        for (int i = 0; i < 4; i++) {
            mvc.perform(from(address, get(LANDMARKS)));
        }
        mvc.perform(from(address, get(LANDMARKS))).andExpect(status().isTooManyRequests());
        mvc.perform(from("203.0.113.23", get(LANDMARKS))).andExpect(status().isOk());
        assertThat(mvc.perform(from(address, estimate(BODY))).andReturn().getResponse().getStatus()).isIn(201, 422);
    }

    @Test
    void callsWithATokenAreNotCountedAndPassWhileTheAnonymousCallsAreRefused() throws Exception {
        String address = "203.0.113.24";
        for (int i = 0; i < 3; i++) {
            mvc.perform(from(address, get(LANDMARKS))).andExpect(status().isOk());
        }
        for (int i = 0; i < 6; i++) {
            mvc.perform(from(address, get(LANDMARKS)
                            .header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor("PASSENGER").bearer())))
                    .andExpect(status().isOk());
        }
        mvc.perform(from(address, get(LANDMARKS))).andExpect(status().isTooManyRequests());
    }

    @Test
    void everyAnonymousCallCountsWhateverItsAnswer() throws Exception {
        String address = "203.0.113.25";
        for (int i = 0; i < 3; i++) {
            // Paramètre hors bornes : 400, mais l'appel compte.
            mvc.perform(from(address, get(LANDMARKS).param("limit", "0"))).andExpect(status().isBadRequest());
        }
        mvc.perform(from(address, get(LANDMARKS))).andExpect(status().isTooManyRequests());
    }

    // ---------------------------------------------------------------- journaux

    @Test
    void theAddressAndTheRequestBodyAreNeverLogged(CapturedOutput output) throws Exception {
        String address = "203.0.113.99";
        String body = "{\"pickup\":{\"lat\":0.271828,\"lng\":0.314159},\"dropoff\":{\"lat\":0.161803,\"lng\":0.577215}}";
        for (int i = 0; i < 4; i++) {
            mvc.perform(from(address, get(LANDMARKS)));
        }
        mvc.perform(from(address, estimate(body)));
        mvc.perform(from(address, estimate("{\"promoCode\":\"SECRETCODE\"," + body.substring(1))));
        assertThat(output.getAll())
                .doesNotContain(address, "0.271828", "0.314159", "0.161803", "0.577215", "SECRETCODE");
    }

    // ---------------------------------------------------------------- outils

    private static MockHttpServletRequestBuilder estimate(String body) {
        return post(ESTIMATES).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static MockHttpServletRequestBuilder withBody(String path) {
        return path.equals(ESTIMATES) ? estimate(BODY) : get(path);
    }

    /** Pose l'adresse de l'appelant, telle que la voit le cœur derrière le proxy inverse de confiance. */
    private static MockHttpServletRequestBuilder from(String address, MockHttpServletRequestBuilder request) {
        return request.with(servletRequest -> {
            servletRequest.setRemoteAddr(address);
            return servletRequest;
        });
    }

    private static ResultActions expectUnauthenticated(ResultActions actions) throws Exception {
        return actions.andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("https://fidju.sn/problems/unauthenticated"))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    private static ResultActions expectForbidden(ResultActions actions) throws Exception {
        return actions.andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }
}
