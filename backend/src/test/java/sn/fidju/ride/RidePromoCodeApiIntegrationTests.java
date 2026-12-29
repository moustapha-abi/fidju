package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;
import sn.fidju.pricing.PricingSchemaIntegrationTests;

/**
 * Code promotionnel porté par la course (L1-PRC-02, partie 3) de bout en bout : création par le passager et par
 * l'opérateur, réduction figée, refus à la commande, dernier usage disputé, annulation qui rend l'usage, sur la vraie
 * base. Données fictives. La course hélée sans code est vérifiée par {@code RideApiIntegrationTests}.
 */
@SpringBootTest(properties = {
    "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
    // Valeur d'essai des tests (aucune valeur décidée, issue #117).
    "fidju.pricing.estimate-validity=10m",
    "fidju.pricing.promo-codes.enabled=true"
})
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class RidePromoCodeApiIntegrationTests {

    private static final String RIDES = "/api/v1/rides";
    private static final String OPERATOR_RIDES = "/api/v1/operator/rides";
    private static final String PHONE = "+221700000001";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void initialFareAndATestServiceZone() {
        emptyTables();
        // Tarif initial (500 XOF), quel que soit l'ordre des tests.
        PricingSchemaIntegrationTests.resetToInitialFare();
        jdbc.update("DELETE FROM fidju.zones");
        jdbc.update("INSERT INTO fidju.zones (id, name, type, geometry, created_at, updated_at) VALUES (?,"
                        + " 'Zone de test', 'SERVICE', ST_SetSRID(ST_GeomFromGeoJSON(?), 4326)::geography, now(), now())",
                UUID.randomUUID(),
                "{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1,0],[1,1],[0,1],[0,0]]]}");
        TestTablets.ensureRoleTablet(jdbc);
    }

    @AfterEach
    void leaveNothing() {
        // La bascule chez l'opérateur tourne dans un autre fil : elle est terminée avant de vider les tables.
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.event_publication p WHERE EXISTS (SELECT 1 FROM fidju.rides r"
                                + " WHERE p.serialized_event LIKE '%' || r.id::text || '%')",
                        Integer.class))
                .isZero());
        emptyTables();
    }

    private void emptyTables() {
        for (String table : List.of(
                "ride_events",
                "rides",
                "ride_idempotent_requests",
                "promo_code_redemptions",
                "price_estimates",
                "pricing_idempotent_requests",
                "promo_code_changes",
                "promo_codes")) {
            TestDatabase.owner().execute("DELETE FROM fidju." + table);
        }
    }

    @Test
    void aPassengerRideCarriesTheCodeAndUsesIt() throws Exception {
        code("BIENVENUE", 100, null, null);
        UUID passenger = UUID.randomUUID();

        String response = created(order(passenger, estimate(passenger, "PASSENGER", "bienvenue")))
                .andExpect(jsonPath("$.promoCode").value("BIENVENUE"))
                .andExpect(jsonPath("$.announcedPriceXof").value(500))
                .andExpect(jsonPath("$.discountXof").value(100))
                .andExpect(jsonPath("$.amountDueXof").value(400))
                .andReturn().getResponse().getContentAsString();

        assertThat(usageCount("BIENVENUE")).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                        "SELECT ride_id FROM fidju.promo_code_redemptions WHERE status = 'APPLIED'", UUID.class))
                .hasToString(JsonPath.<String>read(response, "$.id"));
    }

    @Test
    void anOperatorRideCarriesTheCodeAndUsesItForTheCustomer() throws Exception {
        code("APPEL-1", 100, null, 1);
        UUID operator = UUID.randomUUID();
        UUID first = estimate(operator, "OPERATOR", "APPEL-1");
        UUID second = estimate(operator, "OPERATOR", "APPEL-1");

        created(operatorOrder(operator, first))
                .andExpect(jsonPath("$.promoCode").value("APPEL-1"))
                .andExpect(jsonPath("$.amountDueXof").value(400));
        refused(operatorOrder(operator, second), 422, "PROMO_CODE_PASSENGER_LIMIT_REACHED");

        assertThat(count("rides")).isEqualTo(1);
        assertThat(usageCount("APPEL-1")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT customer_phone FROM fidju.promo_code_redemptions", String.class))
                .isEqualTo(PHONE);
    }

    /** Code modifié, expiré et désactivé : ni la course créée ni l'estimation déjà faite ne changent. */
    @Test
    void theReductionIsFrozenWhateverHappensToTheCode() throws Exception {
        code("FIGE-01", 100, null, null);
        UUID passenger = UUID.randomUUID();
        UUID estimate = estimate(passenger, "PASSENGER", "FIGE-01");
        TestDatabase.owner().execute("UPDATE fidju.promo_codes SET discount_amount_xof = 300, active = false,"
                + " valid_until = now() - interval '1 minute'");

        String response = created(order(passenger, estimate))
                .andExpect(jsonPath("$.discountXof").value(100))
                .andReturn().getResponse().getContentAsString();
        TestDatabase.owner().execute("UPDATE fidju.promo_codes SET discount_amount_xof = 50");

        mvc.perform(get(RIDES + "/" + JsonPath.<String>read(response, "$.id"))
                        .header(HttpHeaders.AUTHORIZATION, bearer(passenger, "PASSENGER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.promoCode").value("FIGE-01"))
                .andExpect(jsonPath("$.discountXof").value(100))
                .andExpect(jsonPath("$.amountDueXof").value(400));
    }

    @Test
    void theLastUseTakenSinceTheEstimateRefusesTheOrderAndTheRefusalIsStored() throws Exception {
        code("DERNIER", 100, 1, null);
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        UUID firstEstimate = estimate(first, "PASSENGER", "DERNIER");
        UUID secondEstimate = estimate(second, "PASSENGER", "DERNIER");
        created(order(first, firstEstimate));
        UUID key = UUID.randomUUID();

        refused(order(second, secondEstimate, key), 422, "PROMO_CODE_EXHAUSTED");
        order(second, secondEstimate, key)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(header().exists(RideIdempotency.REPLAYED_HEADER));

        assertThat(count("rides")).isEqualTo(1);
        assertThat(count("promo_code_redemptions")).isEqualTo(1);
        assertThat(usageCount("DERNIER")).isEqualTo(1);
    }

    @Test
    void twoConcurrentOrdersOnTheLastUseOnlyOneWins() throws Exception {
        code("DERNIER", 100, 1, null);
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        UUID firstEstimate = estimate(first, "PASSENGER", "DERNIER");
        UUID secondEstimate = estimate(second, "PASSENGER", "DERNIER");

        List<Integer> statuses = bothWhileTheCodeIsLocked(
                () -> statusOf(order(first, firstEstimate)), () -> statusOf(order(second, secondEstimate)));

        assertThat(statuses).containsExactlyInAnyOrder(201, 422);
        assertThat(count("rides")).isEqualTo(1);
        assertThat(count("promo_code_redemptions")).isEqualTo(1);
        assertThat(usageCount("DERNIER")).isEqualTo(1);
    }

    /**
     * La commande qui perd contre une commande simultanée du même passager reçoit {@code 409}, même quand la première a
     * pris le dernier usage (total ou du passager), et ne garde aucun usage.
     */
    @ParameterizedTest(name = "maxTotal={0}, maxParPassager={1}")
    @CsvSource({"5,", "1,", ",1"})
    void aSecondSimultaneousOrderOfTheSamePassengerKeepsNoUse(Integer maxTotal, Integer maxEach) throws Exception {
        code("PLUSIEURS", 100, maxTotal, maxEach);
        UUID passenger = UUID.randomUUID();
        UUID firstEstimate = estimate(passenger, "PASSENGER", "PLUSIEURS");
        UUID secondEstimate = estimate(passenger, "PASSENGER", "PLUSIEURS");

        List<Integer> statuses = bothWhileTheCodeIsLocked(
                () -> statusOf(order(passenger, firstEstimate)), () -> statusOf(order(passenger, secondEstimate)));

        assertThat(statuses).containsExactlyInAnyOrder(201, 409);
        assertThat(count("rides")).isEqualTo(1);
        assertThat(count("promo_code_redemptions")).isEqualTo(1);
        assertThat(usageCount("PLUSIEURS")).isEqualTo(1);
    }

    @Test
    void cancellingTheRideGivesTheUseBackOnce() throws Exception {
        code("UNEFOIS", 100, 1, 1);
        UUID passenger = UUID.randomUUID();
        String response = created(order(passenger, estimate(passenger, "PASSENGER", "UNEFOIS")))
                .andReturn().getResponse().getContentAsString();
        String rideId = JsonPath.read(response, "$.id");
        UUID key = UUID.randomUUID();

        cancel(passenger, rideId, key)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ANNULEE"))
                .andExpect(jsonPath("$.promoCode").value("UNEFOIS"))
                .andExpect(jsonPath("$.discountXof").value(100));
        cancel(passenger, rideId, key)
                .andExpect(status().isOk())
                .andExpect(header().exists(RideIdempotency.REPLAYED_HEADER));
        cancel(passenger, rideId, UUID.randomUUID()).andExpect(status().isConflict());

        assertThat(usageCount("UNEFOIS")).isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM fidju.promo_code_redemptions", String.class))
                .isEqualTo("RELEASED");
        // L'usage rendu sert à la commande suivante.
        created(order(passenger, estimate(passenger, "PASSENGER", "UNEFOIS")));
        assertThat(usageCount("UNEFOIS")).isEqualTo(1);
    }

    @Test
    void aRideWithoutCodeCarriesNone() throws Exception {
        UUID passenger = UUID.randomUUID();

        created(order(passenger, estimate(passenger, "PASSENGER", null)))
                .andExpect(jsonPath("$.promoCode").value(nullValue()))
                .andExpect(jsonPath("$.discountXof").value(0));

        assertThat(count("promo_code_redemptions")).isZero();
    }

    @Test
    void neitherTheCodeNorTheNumberIsLogged(CapturedOutput output) throws Exception {
        code("JOURNAL-77", 100, null, null);
        UUID operator = UUID.randomUUID();
        String response = created(operatorOrder(operator, estimate(operator, "OPERATOR", "JOURNAL-77")))
                .andReturn().getResponse().getContentAsString();
        cancel(operator, "OPERATOR", JsonPath.read(response, "$.id"), UUID.randomUUID()).andExpect(status().isOk());

        assertThat(output.getAll())
                .contains("saisie par l'opérateur", "annulée par")
                .doesNotContainIgnoringCase("JOURNAL-77")
                .doesNotContain("700000001");
    }

    @Test
    void theDatabaseRefusesAFreeRideWithACode() throws Exception {
        code("BIENVENUE", 100, null, null);
        UUID passenger = UUID.randomUUID();
        created(order(passenger, estimate(passenger, "PASSENGER", "BIENVENUE")));

        assertThatThrownBy(() -> TestDatabase.owner().execute(
                        "UPDATE fidju.rides SET discount_xof = announced_price_xof, amount_due_xof = 0"))
                .hasStackTraceContaining("rides_promo_code_ck");
    }

    // ---------------------------------------------------------------- outils

    private void code(String code, long amount, Integer maxTotal, Integer maxEach) {
        TestDatabase.owner().update(
                "INSERT INTO fidju.promo_codes (id, code, discount_type, discount_amount_xof, valid_from,"
                        + " max_total_uses, max_uses_per_passenger, usage_count, active, created_by_user_id,"
                        + " created_at) VALUES (?, ?, 'FIXED_AMOUNT', ?, now() - interval '1 day', ?, ?, 0, true, ?,"
                        + " now())",
                UUID.randomUUID(), code, amount, maxTotal, maxEach, UUID.randomUUID());
    }

    /** Estimation demandée par la vraie route ; pour l'opérateur, avec le numéro du client. */
    private UUID estimate(UUID account, String role, String code) throws Exception {
        String body = "{\"pickup\":{\"lat\":0.5,\"lng\":0.5},\"dropoff\":{\"lat\":0.5,\"lng\":0.5}"
                + (code == null ? "" : ",\"promoCode\":\"" + code + "\"")
                + (role.equals("OPERATOR") ? ",\"customerPhone\":\"" + PHONE + "\"" : "")
                + "}";
        String response = send(account, role, post("/api/v1/pricing/estimates"), UUID.randomUUID(), body)
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(JsonPath.read(response, "$.id"));
    }

    private ResultActions order(UUID passenger, UUID estimate) throws Exception {
        return order(passenger, estimate, UUID.randomUUID());
    }

    private ResultActions order(UUID passenger, UUID estimate, UUID key) throws Exception {
        String body = "{\"priceEstimateId\":\"" + estimate + "\",\"pickup\":{\"point\":{\"lat\":0.5,\"lng\":0.5}},"
                + "\"dropoff\":{\"point\":{\"lat\":0.5,\"lng\":0.5}},\"paymentMethod\":\"CASH\"}";
        return send(passenger, "PASSENGER", post(RIDES), key, body);
    }

    private ResultActions operatorOrder(UUID operator, UUID estimate) throws Exception {
        String body = "{\"priceEstimateId\":\"" + estimate + "\",\"customerPhone\":\"" + PHONE + "\","
                + "\"pickup\":{\"point\":{\"lat\":0.5,\"lng\":0.5}},\"dropoff\":{\"point\":{\"lat\":0.5,\"lng\":0.5}},"
                + "\"paymentMethod\":\"CASH\"}";
        return send(operator, "OPERATOR", post(OPERATOR_RIDES), UUID.randomUUID(), body);
    }

    private ResultActions cancel(UUID passenger, String rideId, UUID key) throws Exception {
        return cancel(passenger, "PASSENGER", rideId, key);
    }

    private ResultActions cancel(UUID account, String role, String rideId, UUID key) throws Exception {
        return send(account, role, post(RIDES + "/" + rideId + "/cancel"), key, "{\"reason\":\"Motif fictif\"}");
    }

    private ResultActions send(
            UUID account, String role, MockHttpServletRequestBuilder request, UUID key, String body) throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer(account, role))
                .header("Idempotency-Key", key.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private static String bearer(UUID subject, String role) {
        return TestTokens.tokenFor(role).subject(subject.toString()).bearer();
    }

    private static ResultActions created(ResultActions actions) throws Exception {
        return actions.andExpect(status().isCreated());
    }

    private static void refused(ResultActions actions, int status, String code) throws Exception {
        actions.andExpect(status().is(status)).andExpect(jsonPath("$.code").value(code));
    }

    private static int statusOf(ResultActions actions) {
        return actions.andReturn().getResponse().getStatus();
    }

    private interface Order {
        int send() throws Exception;
    }

    /**
     * Lance les deux commandes pendant qu'une autre transaction tient la ligne du code : elles attendent toutes deux,
     * puis se disputent le verrou à sa libération.
     */
    private List<Integer> bothWhileTheCodeIsLocked(Order first, Order second) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(3);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try {
            Future<?> holder = executor.submit(() -> new TransactionTemplate(transactionManager)
                    .executeWithoutResult(transaction -> {
                        jdbc.queryForList("SELECT id FROM fidju.promo_codes FOR UPDATE");
                        locked.countDown();
                        try {
                            release.await(20, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            Future<Integer> one = executor.submit(first::send);
            Future<Integer> two = executor.submit(second::send);
            assertThatThrownBy(() -> one.get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
            assertThat(two.isDone()).isFalse();
            release.countDown();
            holder.get(10, TimeUnit.SECONDS);
            return List.of(one.get(20, TimeUnit.SECONDS), two.get(20, TimeUnit.SECONDS));
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM fidju." + table, Integer.class);
    }

    private int usageCount(String code) {
        return jdbc.queryForObject("SELECT usage_count FROM fidju.promo_codes WHERE code = ?", Integer.class, code);
    }
}
