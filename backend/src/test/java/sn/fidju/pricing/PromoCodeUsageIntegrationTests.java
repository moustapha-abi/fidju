package sn.fidju.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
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
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Code promotionnel à l'estimation et usages (L1-PRC-02) sur la vraie base : réduction, refus, usage et libération,
 * dernier usage disputé par deux transactions, droits de {@code fidju_app}, effacement du numéro.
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
class PromoCodeUsageIntegrationTests {

    private static final String PHONE = "+221700000001";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PromoCodeRedemptions redemptions;

    @Autowired
    private PromoCodeRedemptionAnonymization anonymization;

    @Autowired
    private PromoCodeProperties properties;

    @Autowired
    private NamedParameterJdbcTemplate namedJdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void initialFareAndATestServiceZone() {
        deleteAll();
        PricingSchemaIntegrationTests.resetToInitialFare();
        jdbc.update("DELETE FROM fidju.zones");
        jdbc.update("INSERT INTO fidju.zones (id, name, type, geometry, created_at, updated_at) VALUES (?,"
                        + " 'Zone de test', 'SERVICE', ST_SetSRID(ST_GeomFromGeoJSON(?), 4326)::geography, now(), now())",
                UUID.randomUUID(),
                "{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1,0],[1,1],[0,1],[0,0]]]}");
    }

    @AfterEach
    void deleteAll() {
        TestDatabase.owner().execute("DELETE FROM fidju.promo_code_redemptions");
        TestDatabase.owner().execute("DELETE FROM fidju.price_estimates");
        TestDatabase.owner().execute("DELETE FROM fidju.pricing_idempotent_requests");
        TestDatabase.owner().execute("DELETE FROM fidju.promo_code_changes");
        TestDatabase.owner().execute("DELETE FROM fidju.promo_codes");
    }

    @Test
    void aValidCodeIsAppliedToTheEstimateWithoutConsumingAUse() throws Exception {
        code("MOITIE", null, 33, 1, 1);

        estimate(UUID.randomUUID(), "PASSENGER", "moitie", null)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.promoCode").value("MOITIE"))
                .andExpect(jsonPath("$.priceXof").value(500))
                .andExpect(jsonPath("$.discountXof").value(165))
                .andExpect(jsonPath("$.amountDueXof").value(335));
        estimate(UUID.randomUUID(), "OPERATOR", "MOITIE", PHONE)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.discountXof").value(165));

        assertThat(usageCount("MOITIE")).isZero();
    }

    @Test
    void eachRefusalHasTheCodeOfTheContract() throws Exception {
        code("EPUISE", 100L, null, 1, null);
        code("UNEFOIS", 100L, null, null, 1);
        code("INACTIF", 100L, null, null, null);
        code("PASSE-1", 100L, null, null, null);
        TestDatabase.owner().execute("UPDATE fidju.promo_codes SET active = false WHERE code = 'INACTIF'");
        TestDatabase.owner().execute(
                "UPDATE fidju.promo_codes SET valid_until = now() - interval '1 minute' WHERE code = 'PASSE-1'");
        UUID first = UUID.randomUUID();
        redeem(estimateId(first, "PASSENGER", "EPUISE", null), UUID.randomUUID());
        redeem(estimateId(first, "PASSENGER", "UNEFOIS", null), UUID.randomUUID());

        for (String invalid : List.of("INCONNU", "INACTIF", "PASSE-1", "court")) {
            // Un compte par essai : la limite d'essais par compte est éprouvée par PromoCodeAttemptLimitIntegrationTests.
            expectRefusal(estimate(UUID.randomUUID(), "PASSENGER", invalid, null), "PROMO_CODE_INVALID");
        }
        expectRefusal(estimate(UUID.randomUUID(), "PASSENGER", "EPUISE", null), "PROMO_CODE_EXHAUSTED");
        expectRefusal(estimate(first, "PASSENGER", "UNEFOIS", null), "PROMO_CODE_PASSENGER_LIMIT_REACHED");
        estimate(UUID.randomUUID(), "PASSENGER", "UNEFOIS", null).andExpect(status().isCreated());
    }

    @Test
    void anAnonymousCallerCannotEnterACode() throws Exception {
        code("BIENVENUE", 100L, null, null, null);

        mvc.perform(post("/api/v1/pricing/estimates").contentType(MediaType.APPLICATION_JSON)
                        .content(body("BIENVENUE", null)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void aUseIsJournalledThenReleasedWithItsRide() throws Exception {
        code("UNEFOIS", 100L, null, 1, 1);
        UUID passenger = UUID.randomUUID();
        UUID ride = UUID.randomUUID();
        UUID estimate = estimateId(passenger, "PASSENGER", "UNEFOIS", null);

        assertThat(redeem(estimate, ride)).isEqualTo(new PromoCodeRedemption.Redeemed("UNEFOIS", 100));

        assertThat(jdbc.queryForMap("SELECT ride_id, passenger_user_id, customer_phone, discount_xof, status"
                        + " FROM fidju.promo_code_redemptions"))
                .containsEntry("ride_id", ride)
                .containsEntry("passenger_user_id", passenger)
                .containsEntry("customer_phone", null)
                .containsEntry("discount_xof", 100L)
                .containsEntry("status", "APPLIED");
        assertThat(usageCount("UNEFOIS")).isEqualTo(1);

        release(ride);
        release(ride);

        assertThat(usageCount("UNEFOIS")).isZero();
        assertThat(redeem(estimate, UUID.randomUUID())).isInstanceOf(PromoCodeRedemption.Redeemed.class);
        assertThat(usageCount("UNEFOIS")).isEqualTo(1);
    }

    @Test
    void theRemainingUsesAreCheckedAgainWhenTheRideIsCreated() throws Exception {
        code("UNEFOIS", 100L, null, null, 1);
        UUID passenger = UUID.randomUUID();
        UUID first = estimateId(passenger, "PASSENGER", "UNEFOIS", null);
        UUID second = estimateId(passenger, "PASSENGER", "UNEFOIS", null);
        redeem(first, UUID.randomUUID());

        assertThat(redeem(second, UUID.randomUUID())).isEqualTo(new PromoCodeRedemption.PassengerLimitReached());
        assertThat(redeem(estimateId(passenger, "PASSENGER", null, null), UUID.randomUUID()))
                .isEqualTo(new PromoCodeRedemption.NoCode());
        assertThat(usageCount("UNEFOIS")).isEqualTo(1);
    }

    @Test
    void aUseNeedsTheTransactionOfTheRide() throws Exception {
        code("BIENVENUE", 100L, null, null, null);
        UUID estimate = estimateId(UUID.randomUUID(), "PASSENGER", "BIENVENUE", null);

        assertThatThrownBy(() -> redemptions.redeem(estimate, UUID.randomUUID()))
                .isInstanceOf(IllegalTransactionStateException.class);
        transaction().executeWithoutResult(status -> {
            redemptions.redeem(estimate, UUID.randomUUID());
            status.setRollbackOnly();
        });
        assertThat(usageCount("BIENVENUE")).isZero();
        assertThat(redemptionCount()).isZero();
    }

    @Test
    void twoPassengersOnTheLastUseOnlyOneGetsIt() throws Exception {
        code("DERNIER", 100L, null, 1, null);
        UUID first = estimateId(UUID.randomUUID(), "PASSENGER", "DERNIER", null);
        UUID second = estimateId(UUID.randomUUID(), "PASSENGER", "DERNIER", null);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch firstRedeemed = new CountDownLatch(1);
        CountDownLatch mayCommit = new CountDownLatch(1);
        try {
            Future<PromoCodeRedemption> holder = executor.submit(() -> transaction().execute(status -> {
                PromoCodeRedemption result = redemptions.redeem(first, UUID.randomUUID());
                firstRedeemed.countDown();
                await(mayCommit);
                return result;
            }));
            assertThat(firstRedeemed.await(10, TimeUnit.SECONDS)).isTrue();
            Future<PromoCodeRedemption> waiter = executor.submit(() -> redeem(second, UUID.randomUUID()));
            // La seconde transaction attend le verrou de la ligne du code tant que la première n'est pas validée.
            assertThatThrownBy(() -> waiter.get(500, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
            mayCommit.countDown();

            assertThat(holder.get(10, TimeUnit.SECONDS)).isInstanceOf(PromoCodeRedemption.Redeemed.class);
            assertThat(waiter.get(10, TimeUnit.SECONDS)).isEqualTo(new PromoCodeRedemption.Exhausted());
        } finally {
            mayCommit.countDown();
            executor.shutdownNow();
        }
        assertThat(usageCount("DERNIER")).isEqualTo(1);
        assertThat(redemptionCount()).isEqualTo(1);
    }

    @Test
    void theNumberOfTheCustomerIsErasedAfterTwelveMonths() throws Exception {
        code("APPEL-1", 100L, null, null, 1);
        redeem(estimateId(UUID.randomUUID(), "OPERATOR", "APPEL-1", PHONE), UUID.randomUUID());
        expectRefusal(
                estimate(UUID.randomUUID(), "OPERATOR", "APPEL-1", PHONE), "PROMO_CODE_PASSENGER_LIMIT_REACHED");
        assertThat(anonymization.erase()).isZero();

        TestDatabase.owner().execute(
                "UPDATE fidju.promo_code_redemptions SET created_at = now() - interval '13 months'");

        assertThat(anonymization.erase()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT customer_phone FROM fidju.promo_code_redemptions", String.class))
                .isNull();
    }

    @Test
    void theRetentionBoundIsKeptAndOneMillisecondOlderIsErased() throws Exception {
        code("BORNE-1", 100L, null, null, null);
        redeem(estimateId(UUID.randomUUID(), "OPERATOR", "BORNE-1", PHONE), UUID.randomUUID());
        Instant now = Instant.parse("2028-03-15T10:00:00Z");
        var atBound = new PromoCodeRedemptionAnonymization(namedJdbc, properties, Clock.fixed(now, ZoneOffset.UTC));
        String setCreatedAt = "UPDATE fidju.promo_code_redemptions SET created_at = CAST(? AS timestamptz)";

        // Douze mois exactement : gardé.
        TestDatabase.owner().update(setCreatedAt, "2027-03-15T10:00:00Z");
        assertThat(atBound.erase()).isZero();

        TestDatabase.owner().update(setCreatedAt, "2027-03-15T09:59:59.999Z");
        assertThat(atBound.erase()).isEqualTo(1);
    }

    @Test
    void neitherTheCodeNorTheNumberIsLogged(CapturedOutput output) throws Exception {
        code("JOURNAL-77", 100L, null, null, null);
        UUID ride = UUID.randomUUID();

        redeem(estimateId(UUID.randomUUID(), "OPERATOR", "journal-77", PHONE), ride);
        release(ride);

        // La capture porte bien sur les lignes de l'usage et de sa libération.
        assertThat(output.getAll())
                .contains("enregistré pour la course " + ride, "libéré : course " + ride)
                .doesNotContainIgnoringCase("JOURNAL-77")
                .doesNotContain("700000001");
    }

    @Test
    void theApplicationRoleCanOnlyReleaseOrEraseAUse() throws Exception {
        code("GARDE-1", 100L, null, null, null);
        redeem(estimateId(UUID.randomUUID(), "PASSENGER", "GARDE-1", null), UUID.randomUUID());

        for (String sql : List.of(
                "UPDATE fidju.promo_code_redemptions SET discount_xof = 0",
                "UPDATE fidju.promo_code_redemptions SET ride_id = gen_random_uuid()",
                "DELETE FROM fidju.promo_code_redemptions")) {
            assertThatThrownBy(() -> jdbc.update(sql)).hasStackTraceContaining("permission denied");
        }
    }

    // ---------------------------------------------------------------- outils

    private void code(String code, Long amount, Integer percent, Integer maxTotal, Integer maxEach) {
        TestDatabase.owner().update(
                "INSERT INTO fidju.promo_codes (id, code, discount_type, discount_amount_xof, discount_percent,"
                        + " valid_from, max_total_uses, max_uses_per_passenger, usage_count, active,"
                        + " created_by_user_id, created_at)"
                        + " VALUES (?, ?, ?, ?, ?, now() - interval '1 day', ?, ?, 0, true, ?, now())",
                UUID.randomUUID(), code, amount != null ? "FIXED_AMOUNT" : "PERCENTAGE", amount, percent, maxTotal,
                maxEach, UUID.randomUUID());
    }

    private ResultActions estimate(UUID account, String role, String code, String phone) throws Exception {
        return mvc.perform(post("/api/v1/pricing/estimates")
                .header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).subject(account.toString()).bearer())
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(code, phone)));
    }

    private UUID estimateId(UUID account, String role, String code, String phone) throws Exception {
        String response = estimate(account, role, code, phone)
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return UUID.fromString(JsonPath.read(response, "$.id"));
    }

    private static String body(String code, String phone) {
        return "{\"pickup\":{\"lat\":0.5,\"lng\":0.5},\"dropoff\":{\"lat\":0.5,\"lng\":0.5}"
                + (code == null ? "" : ",\"promoCode\":\"" + code + "\"")
                + (phone == null ? "" : ",\"customerPhone\":\"" + phone + "\"")
                + "}";
    }

    private static void expectRefusal(ResultActions actions, String code) throws Exception {
        actions.andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value(code));
    }

    private TransactionTemplate transaction() {
        return new TransactionTemplate(transactionManager);
    }

    private PromoCodeRedemption redeem(UUID estimate, UUID ride) {
        return transaction().execute(status -> redemptions.redeem(estimate, ride));
    }

    private void release(UUID ride) {
        transaction().executeWithoutResult(status -> redemptions.release(ride));
    }

    private int usageCount(String code) {
        return jdbc.queryForObject("SELECT usage_count FROM fidju.promo_codes WHERE code = ?", Integer.class, code);
    }

    private int redemptionCount() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.promo_code_redemptions", Integer.class);
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}
