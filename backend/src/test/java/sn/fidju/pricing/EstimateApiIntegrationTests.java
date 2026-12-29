package sn.fidju.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static sn.fidju.pricing.PricingSchemaIntegrationTests.INITIAL_FARE;

import com.jayway.jsonpath.JsonPath;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Route {@code createPriceEstimate} (L1-RID-02, partie 1) de bout en bout dans le cœur : jetons signés localement et
 * contrôles réels de la sécurité, contrôleur, idempotence, service, module Suivi (zone de service) et vraie base
 * PostgreSQL avec PostGIS (Testcontainers). Chaque test part du seul tarif initial, sans estimation, avec une zone de
 * service de test.
 *
 * <p><strong>Données de test fictives</strong> : zone de service carrée arbitraire autour du point 0, 0 (golfe de
 * Guinée), qui ne décrit aucune zone réelle ; numéros de test ({@code +22170000000x}) qui ne désignent personne. La
 * durée de validité de 10 minutes est une valeur d'essai propre aux tests, pas une valeur décidée.
 */
@SpringBootTest(properties = {
    "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
    // Valeur d'essai des tests (aucune valeur décidée, issue #117).
    "fidju.pricing.estimate-validity=10m"
})
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class EstimateApiIntegrationTests {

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

    /** Début d'un corps valide, sans l'accolade fermante. */
    private static final String VALID_POINTS = "{\"pickup\":{\"lat\":0.5,\"lng\":0.5},\"dropoff\":{\"lat\":0.5,\"lng\":0.5}";

    private static final String PHONE = "+221700000001";
    private static final String OTHER_PHONE = "+221700000002";

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");
    private static final Set<String> ESTIMATE_ROLES = Set.of("PASSENGER", "OPERATOR", "DRIVER");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private NamedParameterJdbcTemplate namedJdbc;

    @Autowired
    private PricingIdempotentResponseProperties idempotentResponseProperties;

    @BeforeEach
    void initialFareNoEstimateAndATestServiceZone() {
        PricingSchemaIntegrationTests.resetToInitialFare();
        jdbc.update("DELETE FROM fidju.pricing_idempotent_requests");
        jdbc.update("DELETE FROM fidju.zones");
        insertZone("SERVICE", TEST_SQUARE);
        TestTablets.ensureRoleTablet(jdbc);
    }

    // ---------------------------------------------------------------- rôles (x-roles du contrat)

    @Test
    void aTokenIsRequired() throws Exception {
        mvc.perform(post(ESTIMATES).header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(body(INSIDE, INSIDE_TOO)))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        assertEstimateCount(0);
    }

    @Test
    void theRouteAcceptsExactlyTheRolesOfTheContract() throws Exception {
        for (String role : ALL_ROLES.stream().sorted().toList()) {
            var response = asRole(role, post(ESTIMATES).header(KEY, UUID.randomUUID().toString())
                            .contentType(MediaType.APPLICATION_JSON).content(body(INSIDE, INSIDE_TOO)))
                    .andReturn()
                    .getResponse();
            if (ESTIMATE_ROLES.contains(role)) {
                assertThat(response.getStatus()).as(role).isEqualTo(201);
            } else {
                assertThat(response.getStatus()).as(role).isEqualTo(403);
                assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("FORBIDDEN");
            }
        }
        assertEstimateCount(3);
    }

    /** Les autres rôles sont refusés au filtre de sécurité, avant la lecture de l'en-tête et du corps (comme C57). */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET"})
    void otherRolesAreRefusedBeforeTheRequestIsRead(String role) throws Exception {
        expectForbidden(asRole(role, post(ESTIMATES).contentType(MediaType.APPLICATION_JSON).content("{")));
        expectForbidden(asRole(role, post(ESTIMATES).header(KEY, "pas-un-uuid")
                .contentType(MediaType.APPLICATION_JSON).content(body(INSIDE, INSIDE_TOO))));
        assertEstimateCount(0);
        assertStoredResponseCount(0);
    }

    @Test
    void aCallerWhoseSubjectIsNotAnAccountIdentifierIsRefused(CapturedOutput output) throws Exception {
        String bearer = TestTokens.token("fidju-passenger-app", "PASSENGER").subject("770000999").bearer();
        expectForbidden(mvc.perform(post(ESTIMATES).header(HttpHeaders.AUTHORIZATION, bearer)
                .header(KEY, UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content(body(INSIDE, INSIDE_TOO))));
        assertEstimateCount(0);
        assertThat(output.getAll()).doesNotContain("770000999");
    }

    // ---------------------------------------------------------------- estimation valide

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"PASSENGER", "OPERATOR", "DRIVER"})
    void eachRoleGetsTheCurrentFareInsideTheServiceArea(String role) throws Exception {
        String sub = UUID.randomUUID().toString();
        String response = as(sub, role, estimate(UUID.randomUUID(), body(INSIDE, INSIDE_TOO)))
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(header().doesNotExist(EstimateIdempotency.REPLAYED_HEADER))
                .andExpect(jsonPath("$.id").value(matchesPattern(UUID_V7)))
                .andExpect(jsonPath("$.priceXof").value(500))
                .andExpect(jsonPath("$.currency").value("XOF"))
                .andExpect(jsonPath("$.fareId").value(INITIAL_FARE.toString()))
                .andExpect(jsonPath("$.promoCode").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.discountXof").value(0))
                .andExpect(jsonPath("$.amountDueXof").value(500))
                .andExpect(jsonPath("$.pickup.lat").value(0.5))
                .andExpect(jsonPath("$.pickup.lng").value(0.5))
                .andExpect(jsonPath("$.dropoff.lat").value(0.271828))
                .andExpect(jsonPath("$.dropoff.lng").value(0.314159))
                .andExpect(jsonPath("$.distanceMeters").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.durationSeconds").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.route").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.expiresAt").value(matchesPattern(UTC_INSTANT)))
                .andReturn().getResponse().getContentAsString();
        // Montants en entiers JSON, jamais 500.0.
        assertThat(response).contains("\"priceXof\":500,", "\"discountXof\":0,", "\"amountDueXof\":500,");

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT fare_id, price_xof, discount_xof, amount_due_xof, created_by_user_id::text AS author,"
                        + " created_by_role, customer_phone, created_at, expires_at,"
                        + " ST_AsText(pickup) AS pickup, ST_AsText(dropoff) AS dropoff, ST_SRID(pickup::geometry) AS srid"
                        + " FROM fidju.price_estimates WHERE id = ?::uuid",
                (String) JsonPath.read(response, "$.id"));
        assertThat(row.get("fare_id")).isEqualTo(INITIAL_FARE);
        assertThat(row.get("price_xof")).isEqualTo(500L);
        assertThat(row.get("discount_xof")).isEqualTo(0L);
        assertThat(row.get("amount_due_xof")).isEqualTo(500L);
        assertThat(row.get("author")).isEqualTo(sub);
        assertThat(row.get("created_by_role")).isEqualTo(role);
        assertThat(row.get("customer_phone")).isNull();
        assertThat(row.get("pickup")).isEqualTo("POINT(0.5 0.5)");
        assertThat(row.get("dropoff")).isEqualTo("POINT(0.314159 0.271828)");
        assertThat(row.get("srid")).isEqualTo(4326);
        Instant createdAt = ((Timestamp) row.get("created_at")).toInstant();
        Instant expiresAt = ((Timestamp) row.get("expires_at")).toInstant();
        assertThat(Duration.between(createdAt, expiresAt)).isEqualTo(Duration.ofMinutes(10));
        assertThat((String) JsonPath.read(response, "$.expiresAt")).isEqualTo(expiresAt.toString());
    }

    @Test
    void theEstimateFollowsTheFareInForce() throws Exception {
        mvc.perform(put("/api/v1/admin/pricing/fare")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.token("fidju-backoffice", "ADMIN").bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"priceXof\":650}"))
                .andExpect(status().isOk());
        String fareId = jdbc.queryForObject(
                "SELECT id::text FROM fidju.fares WHERE effective_until IS NULL", String.class);

        asRole("PASSENGER", estimate(UUID.randomUUID(), body(INSIDE, INSIDE_TOO)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.priceXof").value(650))
                .andExpect(jsonPath("$.amountDueXof").value(650))
                .andExpect(jsonPath("$.fareId").value(fareId));
    }

    @Test
    void theCustomerPhoneIsStoredForTheOperatorOnly() throws Exception {
        String operatorEstimate = JsonPath.read(asRole("OPERATOR", estimate(UUID.randomUUID(),
                                bodyWith(INSIDE, INSIDE_TOO, null, PHONE)))
                        .andExpect(status().isCreated())
                        .andReturn().getResponse().getContentAsString(),
                "$.id");
        String passengerEstimate = JsonPath.read(asRole("PASSENGER", estimate(UUID.randomUUID(),
                                bodyWith(INSIDE, INSIDE_TOO, null, OTHER_PHONE)))
                        .andExpect(status().isCreated())
                        // Le schéma PriceEstimate ne renvoie pas le numéro.
                        .andExpect(jsonPath("$.customerPhone").doesNotExist())
                        .andReturn().getResponse().getContentAsString(),
                "$.id");

        assertThat(phoneOf(operatorEstimate)).isEqualTo(PHONE);
        assertThat(phoneOf(passengerEstimate)).isNull();
    }

    // ---------------------------------------------------------------- zone de service

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = ';', value = {
        "départ hors zone;{\"lat\":1.5,\"lng\":1.5};{\"lat\":0.5,\"lng\":0.5};Le départ est hors",
        "arrivée hors zone;{\"lat\":0.5,\"lng\":0.5};{\"lat\":1.5,\"lng\":1.5};arrivée est hors",
        "départ et arrivée hors zone;{\"lat\":1.5,\"lng\":1.5};{\"lat\":-1.5,\"lng\":0.5};Le départ et"
    })
    void aPointOutsideTheServiceAreaIsRefused(String name, String pickup, String dropoff, String detail)
            throws Exception {
        for (String role : ESTIMATE_ROLES) {
            expectProblem(asRole(role, estimate(UUID.randomUUID(), body(pickup, dropoff))), 422, "OUTSIDE_SERVICE_AREA")
                    .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString(detail)));
        }
        assertEstimateCount(0);
    }

    @Test
    void withoutAnyServiceZoneEveryEstimateIsRefused() throws Exception {
        jdbc.update("DELETE FROM fidju.zones");
        // Une zone interdite ne compte pas comme zone de service.
        insertZone("FORBIDDEN", TEST_SQUARE);

        for (String role : ESTIMATE_ROLES) {
            expectProblem(asRole(role, estimate(UUID.randomUUID(), body(INSIDE, INSIDE_TOO))), 422,
                    "OUTSIDE_SERVICE_AREA");
        }
        assertEstimateCount(0);
    }

    @Test
    void neitherPointNorPhoneIsLogged(CapturedOutput output) throws Exception {
        asRole("OPERATOR", estimate(UUID.randomUUID(), bodyWith(INSIDE_TOO, INSIDE_TOO, null, PHONE)))
                .andExpect(status().isCreated());
        asRole("OPERATOR", estimate(UUID.randomUUID(), bodyWith(INSIDE_TOO, "{\"lat\":1.271828,\"lng\":1.314159}",
                        "SECRET-PROMO", PHONE)))
                .andExpect(status().isUnprocessableEntity());

        assertThat(output.getAll()).doesNotContain("0.271828", "0.314159", "1.271828", "700000001", "SECRET-PROMO");
        assertThat(output.getAll()).contains("Estimation ");
    }

    // ---------------------------------------------------------------- code promotionnel (saisie fermée par défaut)

    @Test
    void anyPromoCodeIsInvalidForThePassengerAndTheOperator() throws Exception {
        expectProblem(asRole("PASSENGER", estimate(UUID.randomUUID(),
                bodyWith(INSIDE, INSIDE_TOO, "BIENVENUE", null))), 422, "PROMO_CODE_INVALID");
        expectProblem(asRole("OPERATOR", estimate(UUID.randomUUID(),
                bodyWith(INSIDE, INSIDE_TOO, "bienvenue", PHONE))), 422, "PROMO_CODE_INVALID");
        assertEstimateCount(0);
    }

    @Test
    void theOperatorNeedsTheCustomerPhoneWithAPromoCode() throws Exception {
        expectProblem(asRole("OPERATOR", estimate(UUID.randomUUID(),
                        bodyWith(INSIDE, INSIDE_TOO, "BIENVENUE", null))), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("customerPhone"));
        assertEstimateCount(0);
        assertStoredResponseCount(0);
    }

    @Test
    void theDriverCannotEnterAPromoCode() throws Exception {
        expectProblem(asRole("DRIVER", estimate(UUID.randomUUID(),
                        bodyWith(INSIDE, INSIDE_TOO, "BIENVENUE", null))), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("promoCode"));
        assertEstimateCount(0);
    }

    // ---------------------------------------------------------------- validations

    @ParameterizedTest(name = "{1} : {0}")
    @CsvSource(delimiter = ';', value = {
        "{\"dropoff\":{\"lat\":0.5,\"lng\":0.5}};pickup",
        "{\"pickup\":null,\"dropoff\":{\"lat\":0.5,\"lng\":0.5}};pickup",
        "{\"pickup\":{\"lat\":0.5,\"lng\":0.5}};dropoff",
        "{\"pickup\":{\"lng\":0.5},\"dropoff\":{\"lat\":0.5,\"lng\":0.5}};pickup.lat",
        "{\"pickup\":{\"lat\":0.5,\"lng\":0.5},\"dropoff\":{\"lat\":0.5}};dropoff.lng",
        "{\"pickup\":{\"lat\":90.1,\"lng\":0.5},\"dropoff\":{\"lat\":0.5,\"lng\":0.5}};pickup.lat",
        "{\"pickup\":{\"lat\":0.5,\"lng\":-180.1},\"dropoff\":{\"lat\":0.5,\"lng\":0.5}};pickup.lng",
        "{\"pickup\":{\"lat\":0.5,\"lng\":0.5},\"dropoff\":{\"lat\":[1],\"lng\":0.5}};dropoff.lat",
        VALID_POINTS + ",\"customerPhone\":\"770000001\"};customerPhone",
        VALID_POINTS + ",\"promoCode\":\"\"};promoCode",
        VALID_POINTS + ",\"promoCode\":\"ABCDEFGHIJKLMNOPQRSTUVWXYZ01234\"};promoCode"
    })
    void anInvalidRequestIsRefusedWithTheFieldInError(String body, String field) throws Exception {
        expectProblem(asRole("PASSENGER", estimate(UUID.randomUUID(), body)), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value(field));
        assertEstimateCount(0);
        assertStoredResponseCount(0);
    }

    @Test
    void anUnreadableBodyOrAnotherContentTypeIsAValidationError() throws Exception {
        expectProblem(asRole("PASSENGER", post(ESTIMATES).header(KEY, UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content("{")), 400, "VALIDATION_ERROR");
        expectProblem(asRole("PASSENGER", post(ESTIMATES).header(KEY, UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content("[]")), 400, "VALIDATION_ERROR");
        expectProblem(asRole("PASSENGER", post(ESTIMATES).header(KEY, UUID.randomUUID().toString())
                .contentType(MediaType.TEXT_PLAIN).content(body(INSIDE, INSIDE))), 400, "VALIDATION_ERROR");
        assertEstimateCount(0);
    }

    // ---------------------------------------------------------------- idempotence

    @Test
    void theIdempotencyKeyIsRequiredAndMustBeAUuid() throws Exception {
        expectProblem(asRole("PASSENGER", post(ESTIMATES)
                .contentType(MediaType.APPLICATION_JSON).content(body(INSIDE, INSIDE_TOO))), 400,
                "IDEMPOTENCY_KEY_MISSING");
        expectProblem(asRole("OPERATOR", post(ESTIMATES).header(KEY, "pas-un-uuid")
                        .contentType(MediaType.APPLICATION_JSON).content(body(INSIDE, INSIDE_TOO))), 400,
                "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value(KEY));
        assertEstimateCount(0);
    }

    @Test
    void replayingTheSameRequestReturnsTheSameEstimateWithoutADuplicate() throws Exception {
        String sub = UUID.randomUUID().toString();
        UUID key = UUID.randomUUID();
        String first = as(sub, "PASSENGER", estimate(key, body(INSIDE, INSIDE_TOO)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        String replayed = as(sub, "PASSENGER", estimate(key, body(INSIDE, INSIDE_TOO)))
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(header().string(EstimateIdempotency.REPLAYED_HEADER, "true"))
                .andReturn().getResponse().getContentAsString();

        assertThat(replayed).isEqualTo(first);
        assertEstimateCount(1);
    }

    /**
     * Après la purge des réponses mémorisées (24 heures, ADR 0035 et 0048 ; {@link PricingIdempotentResponsePurge}),
     * la même clé est traitée comme une nouvelle requête (constat C4 de la conformité). L'horloge de la purge est réglée
     * sur l'heure de création de la réponse mémorisée : la table est vidée avant chaque test de cette classe, rien
     * d'autre n'y est touché.
     */
    @Test
    void afterThePurgeTheSameKeyIsProcessedAsANewRequest() throws Exception {
        String sub = UUID.randomUUID().toString();
        UUID key = UUID.randomUUID();
        String first = as(sub, "PASSENGER", estimate(key, body(INSIDE, INSIDE_TOO)))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist(EstimateIdempotency.REPLAYED_HEADER))
                .andReturn().getResponse().getContentAsString();
        Instant storedAt = jdbc.queryForObject(
                "SELECT created_at FROM fidju.pricing_idempotent_requests", Timestamp.class).toInstant();

        // Purge à la limite exacte (création + 24 h) : la réponse est gardée, le renvoi est rejoué.
        assertThat(purgeAt(storedAt.plus(Duration.ofHours(24)))).isZero();
        String replayed = as(sub, "PASSENGER", estimate(key, body(INSIDE, INSIDE_TOO)))
                .andExpect(status().isCreated())
                .andExpect(header().string(EstimateIdempotency.REPLAYED_HEADER, "true"))
                .andReturn().getResponse().getContentAsString();
        assertThat(replayed).isEqualTo(first);
        assertEstimateCount(1);

        // Purge 1 ms au-delà : la réponse est supprimée, l'estimation reste.
        assertThat(purgeAt(storedAt.plus(Duration.ofHours(24)).plusMillis(1))).isEqualTo(1);
        assertStoredResponseCount(0);
        assertEstimateCount(1);

        // Même clé, même corps : requête traitée à nouveau, nouvelle estimation, sans en-tête de rejeu.
        String again = as(sub, "PASSENGER", estimate(key, body(INSIDE, INSIDE_TOO)))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist(EstimateIdempotency.REPLAYED_HEADER))
                .andExpect(jsonPath("$.id").value(matchesPattern(UUID_V7)))
                .andReturn().getResponse().getContentAsString();
        assertThat((String) JsonPath.read(again, "$.id")).isNotEqualTo(JsonPath.read(first, "$.id"));
        assertEstimateCount(2);
        // La nouvelle réponse est mémorisée à son tour : un renvoi suivant est rejoué.
        assertStoredResponseCount(1);
        as(sub, "PASSENGER", estimate(key, body(INSIDE, INSIDE_TOO)))
                .andExpect(status().isCreated())
                .andExpect(header().string(EstimateIdempotency.REPLAYED_HEADER, "true"));
        assertEstimateCount(2);
    }

    @Test
    void theSameKeyWithAnotherBodyIsRefusedWithoutProcessing() throws Exception {
        String sub = UUID.randomUUID().toString();
        UUID key = UUID.randomUUID();
        as(sub, "OPERATOR", estimate(key, body(INSIDE, INSIDE_TOO))).andExpect(status().isCreated());

        expectProblem(as(sub, "OPERATOR", estimate(key, body(INSIDE_TOO, INSIDE))), 422, "IDEMPOTENCY_KEY_REUSED");
        expectProblem(as(sub, "OPERATOR", estimate(key, bodyWith(INSIDE, INSIDE_TOO, null, PHONE))), 422,
                "IDEMPOTENCY_KEY_REUSED");
        assertEstimateCount(1);
        assertStoredResponseCount(1);
    }

    @Test
    void aCustomerPhoneIgnoredForAPassengerIsNotPartOfTheFingerprint() throws Exception {
        String sub = UUID.randomUUID().toString();
        UUID key = UUID.randomUUID();
        String first = as(sub, "PASSENGER", estimate(key, bodyWith(INSIDE, INSIDE_TOO, null, PHONE)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        // Même clé, seul le numéro (ignoré pour un passager) diffère : la même requête, rejouée.
        String replayed = as(sub, "PASSENGER", estimate(key, bodyWith(INSIDE, INSIDE_TOO, null, OTHER_PHONE)))
                .andExpect(status().isCreated())
                .andExpect(header().string(EstimateIdempotency.REPLAYED_HEADER, "true"))
                .andReturn().getResponse().getContentAsString();
        assertThat(replayed).isEqualTo(first);
        as(sub, "PASSENGER", estimate(key, body(INSIDE, INSIDE_TOO)))
                .andExpect(status().isCreated())
                .andExpect(header().string(EstimateIdempotency.REPLAYED_HEADER, "true"));
        assertEstimateCount(1);

        // L'empreinte mémorisée est celle de la requête sans numéro.
        byte[] stored = jdbc.queryForObject(
                "SELECT request_hash FROM fidju.pricing_idempotent_requests", byte[].class);
        assertThat(stored).isEqualTo(EstimateIdempotency.sha256(EstimateController.OPERATION + "\n"
                + EstimateRules.fingerprint(
                        new sn.fidju.shared.GeoPoint(0.5, 0.5), new sn.fidju.shared.GeoPoint(0.271828, 0.314159),
                        null, null)));
    }

    @Test
    void aBusinessErrorIsStoredAndReplayed() throws Exception {
        String sub = UUID.randomUUID().toString();
        UUID key = UUID.randomUUID();
        String refused = expectProblem(as(sub, "PASSENGER", estimate(key, body(OUTSIDE, INSIDE))), 422,
                        "OUTSIDE_SERVICE_AREA")
                .andReturn().getResponse().getContentAsString();

        // La zone de service s'étend : le rejeu de la même requête reçoit pourtant la réponse mémorisée.
        insertZone("SERVICE", "{\"type\":\"Polygon\",\"coordinates\":[[[1,1],[2,1],[2,2],[1,2],[1,1]]]}");
        String replayed = expectProblem(as(sub, "PASSENGER", estimate(key, body(OUTSIDE, INSIDE))), 422,
                        "OUTSIDE_SERVICE_AREA")
                .andExpect(header().string(EstimateIdempotency.REPLAYED_HEADER, "true"))
                .andReturn().getResponse().getContentAsString();
        assertThat(replayed).isEqualTo(refused);
        assertEstimateCount(0);

        // Une nouvelle action (nouvelle clé) est traitée.
        as(sub, "PASSENGER", estimate(UUID.randomUUID(), body(OUTSIDE, INSIDE))).andExpect(status().isCreated());
    }

    @Test
    void aKeyBelongsToItsCaller() throws Exception {
        UUID key = UUID.randomUUID();
        String first = as(UUID.randomUUID().toString(), "PASSENGER", estimate(key, body(INSIDE, INSIDE_TOO)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String second = as(UUID.randomUUID().toString(), "PASSENGER", estimate(key, body(INSIDE, INSIDE_TOO)))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist(EstimateIdempotency.REPLAYED_HEADER))
                .andReturn().getResponse().getContentAsString();

        assertThat((String) JsonPath.read(second, "$.id")).isNotEqualTo(JsonPath.read(first, "$.id"));
        assertEstimateCount(2);
    }

    @Test
    void aReplayDuringTheFirstProcessingIsRefusedUntilItEnds() throws Exception {
        String sub = UUID.randomUUID().toString();
        UUID key = UUID.randomUUID();
        long lockKey = EstimateIdempotency.lockKey(UUID.fromString(sub), key);
        // Une autre session tient le verrou de (appelant, clé), comme une requête de même clé en cours.
        try (Connection other = DriverManager.getConnection(
                TestDatabase.container().getJdbcUrl(), TestDatabase.APP_USER, TestDatabase.APP_PASSWORD)) {
            try (PreparedStatement lock = other.prepareStatement("SELECT pg_advisory_lock(?)")) {
                lock.setLong(1, lockKey);
                lock.execute();
            }
            expectProblem(as(sub, "PASSENGER", estimate(key, body(INSIDE, INSIDE_TOO))), 409,
                    "IDEMPOTENCY_REQUEST_IN_PROGRESS");
            assertEstimateCount(0);
            assertStoredResponseCount(0);
        }
        // Le traitement « en cours » s'est terminé sans réponse : le renvoi est traité.
        as(sub, "PASSENGER", estimate(key, body(INSIDE, INSIDE_TOO))).andExpect(status().isCreated());
    }

    // ---------------------------------------------------------------- outils

    private static String body(String pickup, String dropoff) {
        return bodyWith(pickup, dropoff, null, null);
    }

    private static String bodyWith(String pickup, String dropoff, String promoCode, String customerPhone) {
        StringBuilder body = new StringBuilder("{\"pickup\":").append(pickup).append(",\"dropoff\":").append(dropoff);
        if (promoCode != null) {
            body.append(",\"promoCode\":\"").append(promoCode).append('"');
        }
        if (customerPhone != null) {
            body.append(",\"customerPhone\":\"").append(customerPhone).append('"');
        }
        return body.append('}').toString();
    }

    private static MockHttpServletRequestBuilder estimate(UUID key, String body) {
        return post(ESTIMATES).header(KEY, key.toString()).contentType(MediaType.APPLICATION_JSON).content(body);
    }


    private ResultActions asRole(String role, MockHttpServletRequestBuilder request) throws Exception {
        return as(UUID.randomUUID().toString(), role, request);
    }

    private ResultActions as(String sub, String role, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(
                HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).subject(sub).bearer()));
    }

    private static ResultActions expectProblem(ResultActions actions, int status, String code) throws Exception {
        return actions.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.type").value(
                        "https://fidju.sn/problems/" + code.toLowerCase(Locale.ROOT).replace('_', '-')))
                .andExpect(jsonPath("$.title").value(notNullValue()))
                .andExpect(jsonPath("$.detail").value(notNullValue()));
    }

    private static void expectForbidden(ResultActions actions) throws Exception {
        actions.andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    private void insertZone(String type, String geometry) {
        jdbc.update("INSERT INTO fidju.zones (id, name, type, geometry, created_at, updated_at)"
                        + " VALUES (?, 'Zone de test', ?, ST_SetSRID(ST_GeomFromGeoJSON(?), 4326)::geography,"
                        + " now(), now())",
                UUID.randomUUID(), type, geometry);
    }

    private String phoneOf(String estimateId) {
        List<String> phones = jdbc.queryForList(
                "SELECT customer_phone FROM fidju.price_estimates WHERE id = ?::uuid", String.class, estimateId);
        assertThat(phones).hasSize(1);
        return phones.get(0);
    }

    private void assertEstimateCount(int expected) {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.price_estimates", Integer.class))
                .isEqualTo(expected);
    }

    /** Purge des réponses mémorisées du module, configurée comme dans le cœur, à l'heure donnée. */
    private int purgeAt(Instant now) {
        return new PricingIdempotentResponsePurge(
                        namedJdbc, idempotentResponseProperties, Clock.fixed(now, ZoneOffset.UTC))
                .purge();
    }

    private void assertStoredResponseCount(int expected) {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.pricing_idempotent_requests", Integer.class))
                .isEqualTo(expected);
    }
}
