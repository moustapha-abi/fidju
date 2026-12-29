package sn.fidju.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/** Limite des essais de code promotionnel par compte à l'estimation (L1-PRC-02), sur la vraie base. */
@SpringBootTest(properties = {
    "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
    "fidju.pricing.estimate-validity=10m",
    "fidju.pricing.promo-codes.enabled=true"
})
@AutoConfigureMockMvc
@Import({
    TestJwtDecoderConfiguration.class,
    TestDatabaseConfiguration.class,
    PromoCodeAttemptLimitIntegrationTests.MovingClockConfiguration.class
})
@ExtendWith(OutputCaptureExtension.class)
class PromoCodeAttemptLimitIntegrationTests {

    private static final String PHONE = "+221700000001";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PromoCodeAttempts attempts;

    @Autowired
    private PromoCodeProperties properties;

    @Autowired
    private MovingClock clock;

    @BeforeEach
    void initialFareZoneAndCode() {
        deleteAll();
        clock.now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        PricingSchemaIntegrationTests.resetToInitialFare();
        jdbc.update("DELETE FROM fidju.zones");
        jdbc.update("INSERT INTO fidju.zones (id, name, type, geometry, created_at, updated_at) VALUES (?,"
                        + " 'Zone de test', 'SERVICE', ST_SetSRID(ST_GeomFromGeoJSON(?), 4326)::geography, now(), now())",
                UUID.randomUUID(),
                "{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1,0],[1,1],[0,1],[0,0]]]}");
        TestDatabase.owner().update(
                "INSERT INTO fidju.promo_codes (id, code, discount_type, discount_amount_xof, valid_from, usage_count,"
                        + " active, created_by_user_id, created_at)"
                        + " VALUES (?, 'SECRET-42', 'FIXED_AMOUNT', 100, now() - interval '1 day', 0, true, ?, now())",
                UUID.randomUUID(), UUID.randomUUID());
    }

    @AfterEach
    void deleteAll() {
        TestDatabase.owner().execute("DELETE FROM fidju.promo_code_attempts");
        TestDatabase.owner().execute("DELETE FROM fidju.price_estimates");
        TestDatabase.owner().execute("DELETE FROM fidju.pricing_idempotent_requests");
        TestDatabase.owner().execute("DELETE FROM fidju.promo_codes");
    }

    @Test
    void theDecidedValuesAreTheDefaults() {
        assertThat(properties.maxAttempts()).isEqualTo(3);
        assertThat(properties.attemptWindow()).isEqualTo(Duration.ofMinutes(15));
    }

    @Test
    void threeAttemptsAreServedAndTheFourthIsRefusedWithoutBeingMemorized() throws Exception {
        UUID account = UUID.randomUUID();
        estimate(account, "FAUX-CODE", UUID.randomUUID()).andExpect(status().isUnprocessableEntity());
        estimate(account, "SECRET-42", UUID.randomUUID()).andExpect(status().isCreated());
        estimate(account, "FAUX-CODE", UUID.randomUUID()).andExpect(status().isUnprocessableEntity());
        UUID fourth = UUID.randomUUID();

        // Même un code valide : il n'est plus vérifié.
        estimate(account, "SECRET-42", fourth)
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"))
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "900"));
        assertThat(count("pricing_idempotent_requests")).isEqualTo(3);
        assertThat(count("price_estimates")).isEqualTo(1);
        assertThat(count("promo_code_attempts")).isEqualTo(3);

        // Sans code, l'estimation reste servie.
        estimate(account, null, UUID.randomUUID()).andExpect(status().isCreated());

        // La clé du refus n'a rien mémorisé : après la période, la même requête est traitée.
        clock.advance(Duration.ofMinutes(15));
        estimate(account, "SECRET-42", fourth).andExpect(status().isCreated());
    }

    @Test
    void thePeriodSlidesAndRefusedCallsDoNotExtendIt() throws Exception {
        UUID account = UUID.randomUUID();
        attempt(account);
        clock.advance(Duration.ofMinutes(5));
        attempt(account);
        attempt(account);

        clock.advance(Duration.ofMinutes(10).minusMillis(1));
        estimate(account, "SECRET-42", UUID.randomUUID())
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "1"));

        // Seul le premier essai est sorti de la période : un essai, pas trois.
        clock.advance(Duration.ofMillis(1));
        attempt(account);
        estimate(account, "SECRET-42", UUID.randomUUID())
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "300"));
    }

    @Test
    void eachAccountHasItsOwnCountAndTheOperatorIsLimitedToo() throws Exception {
        UUID first = UUID.randomUUID();
        UUID operator = UUID.randomUUID();
        for (int i = 0; i < 3; i++) {
            attempt(first);
        }
        estimate(first, "SECRET-42", UUID.randomUUID()).andExpect(status().isTooManyRequests());
        estimate(UUID.randomUUID(), "SECRET-42", UUID.randomUUID()).andExpect(status().isCreated());

        for (int i = 0; i < 3; i++) {
            operatorEstimate(operator).andExpect(status().isCreated());
        }
        operatorEstimate(operator).andExpect(status().isTooManyRequests());
    }

    @Test
    void aReplayIsNotCountedTwice() throws Exception {
        UUID account = UUID.randomUUID();
        UUID key = UUID.randomUUID();
        for (int i = 0; i < 5; i++) {
            estimate(account, "SECRET-42", key).andExpect(status().isCreated());
        }
        assertThat(count("promo_code_attempts")).isEqualTo(1);
        attempt(account);
        attempt(account);
        estimate(account, "SECRET-42", UUID.randomUUID()).andExpect(status().isTooManyRequests());
        // Au-delà de la limite, la réponse déjà mémorisée reste rendue.
        estimate(account, "SECRET-42", key).andExpect(status().isCreated());
    }

    @Test
    void concurrentAttemptsOfOneAccountDoNotPassTheLimit() throws Exception {
        UUID account = UUID.randomUUID();
        ExecutorService executor = Executors.newFixedThreadPool(6);
        try {
            List<Callable<Integer>> calls = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                calls.add(() -> estimate(account, "FAUX-CODE", UUID.randomUUID())
                        .andReturn()
                        .getResponse()
                        .getStatus());
            }
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> result : executor.invokeAll(calls)) {
                statuses.add(result.get());
            }
            assertThat(statuses).containsExactlyInAnyOrder(422, 422, 422, 429, 429, 429);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void neitherTheCodeNorTheNumberIsLogged(CapturedOutput output) throws Exception {
        UUID operator = UUID.randomUUID();
        for (int i = 0; i < 3; i++) {
            operatorEstimate(operator).andExpect(status().isCreated());
        }
        operatorEstimate(operator).andExpect(status().isTooManyRequests());

        assertThat(output.getAll())
                .contains("Limite d'essais de code promotionnel atteinte par le compte " + operator)
                .doesNotContainIgnoringCase("SECRET-42")
                .doesNotContain("700000001");
    }

    @Test
    void expiredAttemptsArePurgedAndTheApplicationRoleCannotRewriteThem() throws Exception {
        attempt(UUID.randomUUID());
        for (String sql : List.of(
                "UPDATE fidju.promo_code_attempts SET attempted_at = now() - interval '1 day'",
                "TRUNCATE fidju.promo_code_attempts")) {
            assertThatThrownBy(() -> jdbc.execute(sql)).hasStackTraceContaining("permission denied");
        }
        clock.advance(Duration.ofMinutes(15).minusMillis(1));
        assertThat(attempts.purge()).isZero();
        clock.advance(Duration.ofMillis(1));
        assertThat(attempts.purge()).isEqualTo(1);
    }

    // ---------------------------------------------------------------- outils

    private void attempt(UUID account) throws Exception {
        estimate(account, "FAUX-CODE", UUID.randomUUID()).andExpect(status().isUnprocessableEntity());
    }

    private ResultActions estimate(UUID account, String code, UUID key) throws Exception {
        return call(account, "PASSENGER", code, null, key);
    }

    private ResultActions operatorEstimate(UUID account) throws Exception {
        return call(account, "OPERATOR", "SECRET-42", PHONE, UUID.randomUUID());
    }

    private ResultActions call(UUID account, String role, String code, String phone, UUID key) throws Exception {
        return mvc.perform(post("/api/v1/pricing/estimates")
                .header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).subject(account.toString()).bearer())
                .header("Idempotency-Key", key.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"pickup\":{\"lat\":0.5,\"lng\":0.5},\"dropoff\":{\"lat\":0.5,\"lng\":0.5}"
                        + (code == null ? "" : ",\"promoCode\":\"" + code + "\"")
                        + (phone == null ? "" : ",\"customerPhone\":\"" + phone + "\"")
                        + "}"));
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM fidju." + table, Integer.class);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class MovingClockConfiguration {

        @Bean
        @Primary
        MovingClock movingClock() {
            return new MovingClock();
        }
    }

    /** Horloge avancée à la main par le test. */
    static final class MovingClock extends Clock {

        volatile Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
