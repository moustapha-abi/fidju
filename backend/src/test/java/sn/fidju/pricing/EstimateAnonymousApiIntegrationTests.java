package sn.fidju.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static sn.fidju.pricing.PricingSchemaIntegrationTests.INITIAL_FARE;

import com.jayway.jsonpath.JsonPath;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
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
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Estimation du prix sans compte ({@code createPriceEstimate} sans en-tête {@code Authorization}, ADR 0061, décision 3 ;
 * contrat 3.9.0 ; issue #370) de bout en bout : sécurité réelle, contrôleur, service, module Suivi (zone de service) et
 * vraie base PostgreSQL avec PostGIS (Testcontainers). Le test central : <strong>rien n'est enregistré</strong>.
 *
 * <p><strong>Données de test fictives</strong> : zone de service carrée arbitraire autour du point 0, 0 (golfe de
 * Guinée) ; adresses de documentation (RFC 5737) ; limites de débit et durée de validité d'essai propres aux tests, pas
 * des valeurs décidées.
 */
@SpringBootTest(properties = {
    "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
    "fidju.pricing.estimate-validity=10m",
    "fidju.anonymous-access.price-estimate.per-ip-limit=100000",
    "fidju.anonymous-access.price-estimate.per-ip-window=1h",
    "fidju.anonymous-access.price-estimate.global-limit=100000",
    "fidju.anonymous-access.price-estimate.global-window=1h",
    "fidju.anonymous-access.landmarks.per-ip-limit=100000",
    "fidju.anonymous-access.landmarks.per-ip-window=1h",
    "fidju.anonymous-access.landmarks.global-limit=100000",
    "fidju.anonymous-access.landmarks.global-window=1h"
})
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class EstimateAnonymousApiIntegrationTests {

    private static final String ESTIMATES = "/api/v1/pricing/estimates";
    private static final String KEY = "Idempotency-Key";
    private static final String UUID_V7 = "[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[0-9a-f]{4}-[0-9a-f]{12}";
    private static final String UTC_INSTANT = "\\d{4}-\\d{2}-\\d{2}T[0-9:.]+Z";

    /** Données de test fictives : carré arbitraire de 1 degré de côté. */
    private static final String TEST_SQUARE =
            "{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1,0],[1,1],[0,1],[0,0]]]}";

    private static final String INSIDE = "{\"lat\":0.5,\"lng\":0.5}";
    private static final String INSIDE_TOO = "{\"lat\":0.271828,\"lng\":0.314159}";
    private static final String OUTSIDE = "{\"lat\":1.5,\"lng\":1.5}";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PriceEstimates priceEstimates;

    @BeforeEach
    void initialFareNoEstimateAndATestServiceZone() {
        PricingSchemaIntegrationTests.resetToInitialFare();
        jdbc.update("DELETE FROM fidju.pricing_idempotent_requests");
        jdbc.update("DELETE FROM fidju.zones");
        jdbc.update("INSERT INTO fidju.zones (id, name, type, geometry, created_at, updated_at)"
                        + " VALUES (?, 'Zone de test', 'SERVICE', ST_SetSRID(ST_GeomFromGeoJSON(?), 4326)::geography,"
                        + " now(), now())",
                UUID.randomUUID(), TEST_SQUARE);
    }

    // ---------------------------------------------------------------- réponse complète

    @Test
    void anAnonymousCallGetsTheFullEstimateWithoutAnyReduction() throws Exception {
        String response = anonymous(body(INSIDE, INSIDE_TOO))
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(header().doesNotExist(EstimateIdempotency.REPLAYED_HEADER))
                .andExpect(jsonPath("$.id").value(matchesPattern(UUID_V7)))
                .andExpect(jsonPath("$.priceXof").value(500))
                .andExpect(jsonPath("$.currency").value("XOF"))
                .andExpect(jsonPath("$.fareId").value(INITIAL_FARE.toString()))
                .andExpect(jsonPath("$.promoCode").value(nullValue()))
                .andExpect(jsonPath("$.discountXof").value(0))
                .andExpect(jsonPath("$.amountDueXof").value(500))
                .andExpect(jsonPath("$.pickup.lat").value(0.5))
                .andExpect(jsonPath("$.pickup.lng").value(0.5))
                .andExpect(jsonPath("$.dropoff.lat").value(0.271828))
                .andExpect(jsonPath("$.dropoff.lng").value(0.314159))
                .andExpect(jsonPath("$.distanceMeters").value(nullValue()))
                .andExpect(jsonPath("$.durationSeconds").value(nullValue()))
                .andExpect(jsonPath("$.route").value(nullValue()))
                .andExpect(jsonPath("$.expiresAt").value(matchesPattern(UTC_INSTANT)))
                .andReturn().getResponse().getContentAsString();
        // Montants en entiers JSON, jamais 500.0.
        assertThat(response).contains("\"priceXof\":500,", "\"discountXof\":0,", "\"amountDueXof\":500,");
    }

    @Test
    void aPointOutsideTheServiceAreaIsRefusedLikeWithAToken() throws Exception {
        expectProblem(anonymous(body(OUTSIDE, INSIDE)), 422, "OUTSIDE_SERVICE_AREA")
                .andExpect(jsonPath("$.detail").value("Le départ est hors de la zone de service."));
        expectProblem(anonymous(body(INSIDE, OUTSIDE)), 422, "OUTSIDE_SERVICE_AREA")
                .andExpect(jsonPath("$.detail").value("L'arrivée est hors de la zone de service."));
        expectProblem(anonymous(body(OUTSIDE, OUTSIDE)), 422, "OUTSIDE_SERVICE_AREA")
                .andExpect(jsonPath("$.detail").value("Le départ et l'arrivée sont hors de la zone de service."));
        assertNothingStored();
    }

    @Test
    void withoutAnyServiceZoneEveryAnonymousEstimateIsRefused() throws Exception {
        jdbc.update("DELETE FROM fidju.zones");
        expectProblem(anonymous(body(INSIDE, INSIDE_TOO)), 422, "OUTSIDE_SERVICE_AREA");
        assertNothingStored();
    }

    @Test
    void anInvalidBodyIsAValidationError() throws Exception {
        expectProblem(anonymous("{\"pickup\":" + INSIDE + "}"), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("dropoff"));
        expectProblem(anonymous("{"), 400, "VALIDATION_ERROR");
        assertNothingStored();
    }

    // ---------------------------------------------------------------- rien n'est enregistré

    @Test
    void nothingIsStoredNeitherTheEstimateNorItsPointsNorTheAnswer() throws Exception {
        anonymous(body(INSIDE, INSIDE_TOO)).andExpect(status().isCreated());
        anonymous(body(INSIDE, INSIDE_TOO)).andExpect(status().isCreated());
        assertNothingStored();
    }

    @Test
    void theIdempotencyKeyIsIgnoredAndNeverReplaysAnAnswer() throws Exception {
        UUID key = UUID.randomUUID();
        String first = anonymousWithKey(key.toString(), body(INSIDE, INSIDE_TOO))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist(EstimateIdempotency.REPLAYED_HEADER))
                .andReturn().getResponse().getContentAsString();
        String second = anonymousWithKey(key.toString(), body(INSIDE, INSIDE_TOO))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist(EstimateIdempotency.REPLAYED_HEADER))
                .andReturn().getResponse().getContentAsString();
        // Même clé, même corps : deux calculs distincts, deux identifiants.
        assertThat((String) JsonPath.read(first, "$.id")).isNotEqualTo(JsonPath.read(second, "$.id"));
        // Même clé, autre corps : pas de 422 IDEMPOTENCY_KEY_REUSED, la clé n'est pas lue.
        anonymousWithKey(key.toString(), body(INSIDE, INSIDE)).andExpect(status().isCreated());
        // Une valeur qui n'est pas un UUID est ignorée aussi.
        anonymousWithKey("pas-un-uuid", body(INSIDE, INSIDE)).andExpect(status().isCreated());
        assertNothingStored();
    }

    @Test
    void theGeneratedIdIsRefusedWhenAnOrderTakesItUpAgain() throws Exception {
        String id = JsonPath.read(
                anonymous(body(INSIDE, INSIDE_TOO)).andExpect(status().isCreated())
                        .andReturn().getResponse().getContentAsString(),
                "$.id");
        // Contrôle fait à la création d'une course (createOperatorRide) : estimation inconnue, 404 RESOURCE_NOT_FOUND.
        assertThat(priceEstimates.check(UUID.fromString(id), UUID.randomUUID(), null))
                .isInstanceOf(EstimateCheck.Unknown.class);
        assertNothingStored();
    }

    // ---------------------------------------------------------------- champs réservés aux appels avec un compte

    @Test
    void aPromoCodeInAnAnonymousCallIsRefusedWithoutAnyCalculation() throws Exception {
        expectUnauthenticated(anonymous(bodyWith(INSIDE, INSIDE_TOO, "\"promoCode\":\"BIENVENUE\"")));
        assertNothingStored();
    }

    @Test
    void aCustomerPhoneInAnAnonymousCallIsRefusedWithoutAnyCalculation() throws Exception {
        expectUnauthenticated(anonymous(bodyWith(INSIDE, INSIDE_TOO, "\"customerPhone\":\"+221700000001\"")));
        assertNothingStored();
    }

    @Test
    void theRefusalComesBeforeEveryOtherCheckOfTheBody() throws Exception {
        // Départ hors zone, code présent : 401 d'abord, la zone n'est pas contrôlée.
        expectUnauthenticated(anonymous(bodyWith(OUTSIDE, OUTSIDE, "\"promoCode\":\"BIENVENUE\"")));
        // Numéro mal formé, présent : 401 aussi, pas 400.
        expectUnauthenticated(anonymous(bodyWith(INSIDE, INSIDE, "\"customerPhone\":\"770000001\"")));
        // Code vide, présent : 401 aussi.
        expectUnauthenticated(anonymous(bodyWith(INSIDE, INSIDE, "\"promoCode\":\"\"")));
        assertNothingStored();
    }

    // ---------------------------------------------------------------- avec un jeton : inchangé

    @Test
    void withATokenTheIdempotencyKeyStaysRequiredAndTheEstimateIsStoredForTheCaller() throws Exception {
        String sub = UUID.randomUUID().toString();
        String bearer = TestTokens.tokenFor("PASSENGER").subject(sub).bearer();
        expectProblem(mvc.perform(post(ESTIMATES).header(HttpHeaders.AUTHORIZATION, bearer)
                .contentType(MediaType.APPLICATION_JSON).content(body(INSIDE, INSIDE_TOO))), 400,
                "IDEMPOTENCY_KEY_MISSING");
        assertThat(estimateCount()).isZero();

        String id = JsonPath.read(
                mvc.perform(post(ESTIMATES).header(HttpHeaders.AUTHORIZATION, bearer)
                                .header(KEY, UUID.randomUUID().toString())
                                .contentType(MediaType.APPLICATION_JSON).content(body(INSIDE, INSIDE_TOO)))
                        .andExpect(status().isCreated())
                        .andReturn().getResponse().getContentAsString(),
                "$.id");
        assertThat(estimateCount()).isEqualTo(1);
        assertThat(priceEstimates.check(UUID.fromString(id), UUID.fromString(sub), null))
                .isInstanceOf(EstimateCheck.Valid.class);
    }

    /**
     * Ordre des {@code 400} avec un jeton, documenté dans le README (#370) : le corps est lu avant la clé, donc un corps
     * illisible reçoit {@code VALIDATION_ERROR} même sans {@code Idempotency-Key}.
     */
    @Test
    void withATokenAnUnreadableBodyIsReportedBeforeAMissingIdempotencyKey() throws Exception {
        String bearer = TestTokens.tokenFor("PASSENGER").subject(UUID.randomUUID().toString()).bearer();
        expectProblem(mvc.perform(post(ESTIMATES).header(HttpHeaders.AUTHORIZATION, bearer)
                .contentType(MediaType.APPLICATION_JSON).content("{")), 400, "VALIDATION_ERROR");
        expectProblem(mvc.perform(post(ESTIMATES).header(HttpHeaders.AUTHORIZATION, bearer)
                .contentType(MediaType.APPLICATION_JSON).content(body(INSIDE, INSIDE_TOO))), 400,
                "IDEMPOTENCY_KEY_MISSING");
        assertThat(estimateCount()).isZero();
    }

    @Test
    void withATokenThePromoCodeIsStillCheckedNotRefusedAsUnauthenticated() throws Exception {
        expectProblem(mvc.perform(post(ESTIMATES)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.tokenFor("PASSENGER").subject(UUID.randomUUID().toString()).bearer())
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bodyWith(INSIDE, INSIDE_TOO, "\"promoCode\":\"BIENVENUE\""))),
                422, "PROMO_CODE_INVALID");
    }

    // ---------------------------------------------------------------- journaux

    @Test
    void neitherThePointsNorTheAddressNorTheBodyAreLogged(CapturedOutput output) throws Exception {
        String address = "203.0.113.77";
        MockHttpServletRequestBuilder request = post(ESTIMATES)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(INSIDE_TOO, "{\"lat\":0.161803,\"lng\":0.577215}"))
                .with(servletRequest -> {
                    servletRequest.setRemoteAddr(address);
                    return servletRequest;
                });
        mvc.perform(request).andExpect(status().isCreated());
        anonymous(body(OUTSIDE, "{\"lat\":1.414213,\"lng\":1.732050}")).andExpect(status().isUnprocessableEntity());
        assertThat(output.getAll())
                .doesNotContain(address, "0.271828", "0.314159", "0.161803", "0.577215", "1.414213", "1.732050");
    }

    // ---------------------------------------------------------------- outils

    private ResultActions anonymous(String body) throws Exception {
        return mvc.perform(post(ESTIMATES).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions anonymousWithKey(String key, String body) throws Exception {
        return mvc.perform(post(ESTIMATES).header(KEY, key).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static String body(String pickup, String dropoff) {
        return "{\"pickup\":" + pickup + ",\"dropoff\":" + dropoff + "}";
    }

    /** Corps valide plus un champ réservé aux appels avec un compte (déjà écrit en JSON, sans virgule). */
    private static String bodyWith(String pickup, String dropoff, String extraField) {
        return "{\"pickup\":" + pickup + ",\"dropoff\":" + dropoff + "," + extraField + "}";
    }

    private int estimateCount() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.price_estimates", Integer.class);
    }

    private void assertNothingStored() {
        assertThat(estimateCount()).as("estimations enregistrées").isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.pricing_idempotent_requests", Integer.class))
                .as("réponses mémorisées")
                .isZero();
    }

    private static ResultActions expectUnauthenticated(ResultActions actions) throws Exception {
        return actions.andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
                .andExpect(jsonPath("$.type").value("https://fidju.sn/problems/unauthenticated"));
    }

    private static ResultActions expectProblem(ResultActions actions, int status, String code) throws Exception {
        return actions.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.title").value(notNullValue()))
                .andExpect(jsonPath("$.detail").value(notNullValue()));
    }
}
