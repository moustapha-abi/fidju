package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Suppression du compte passager depuis l'app (L1-ACC-03, partie 1) de bout en bout : sécurité, idempotence, refus pour
 * une course, désactivation, événement, journal et reprise Keycloak, avec une vraie base PostgreSQL et un faux Keycloak.
 *
 * <p><strong>Données de test fictives</strong>.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({
    TestJwtDecoderConfiguration.class,
    TestDatabaseConfiguration.class,
    AccountDeletionApiIntegrationTests.KeycloakAndClock.class
})
@RecordApplicationEvents
@ExtendWith(OutputCaptureExtension.class)
class AccountDeletionApiIntegrationTests {

    private static final String REQUEST = "/api/v1/me/deletion-request";
    private static final String TERMS = "/api/v1/me/deletion-terms";
    private static final String KEY = "Idempotency-Key";
    private static final Instant START = Instant.parse("2026-12-28T10:15:00Z");

    @TestConfiguration(proxyBeanMethods = false)
    static class KeycloakAndClock {

        private final MutableClock clock = new MutableClock(START);

        @Bean
        @Primary
        ScriptedKeycloakAdmin deletionKeycloakAdmin() {
            return new ScriptedKeycloakAdmin(clock);
        }

        @Bean
        @Primary
        MutableClock deletionTestClock() {
            return clock;
        }
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ScriptedKeycloakAdmin keycloak;

    @Autowired
    private MutableClock clock;

    @Autowired
    private ApplicationEvents events;

    @Autowired
    private PassengerDeactivation deactivation;

    @Autowired
    private ActivePassengerLock passengerLock;

    @Autowired
    private PlatformTransactionManager transactions;

    private final List<UUID> rides = new ArrayList<>();
    private UUID passenger;
    private String phone;

    @BeforeEach
    void aPassenger() {
        keycloak.reset();
        clock.set(START);
        TestTablets.ensureRoleTablet(jdbc);
        phone = "+22176" + String.format("%07d", ThreadLocalRandom.current().nextInt(10_000_000));
        passenger = keycloak.createUser(
                new KeycloakAdmin.NewKeycloakUser(UUID.randomUUID().toString(), null, null, null));
        jdbc.update("INSERT INTO fidju.users (id, phone_number, roles, enabled, created_at, created_by_id, updated_at,"
                        + " updated_by_id) VALUES (?, ?, CAST('{PASSENGER}' AS varchar(20)[]), true, ?, ?, ?, ?)",
                passenger, phone, at(START), passenger, at(START), passenger);
    }

    @AfterEach
    void cleanUp() {
        awaitDeliveries();
        for (UUID ride : rides) {
            jdbc.update("DELETE FROM fidju.ride_events WHERE ride_id = ?", ride);
            jdbc.update("DELETE FROM fidju.rides WHERE id = ?", ride);
        }
        jdbc.update("DELETE FROM fidju.account_deletion_requests");
        jdbc.update("DELETE FROM fidju.account_idempotent_requests");
        jdbc.update("DELETE FROM fidju.users WHERE id = ?", passenger);
        keycloak.reset();
    }

    @Test
    void theTermsAreNullWhileNothingIsConfigured() throws Exception {
        as("PASSENGER", get(TERMS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.processingDelayDays").value((Object) null))
                .andExpect(jsonPath("$.accountingRecordsRetentionMonths").value((Object) null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET"})
    void onlyAPassengerReachesTheRoutes(String role) throws Exception {
        as(role, get(TERMS)).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        as(role, post(REQUEST).header(KEY, UUID.randomUUID().toString()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        assertThat(count("account_deletion_requests")).isZero();
    }

    @Test
    void theKeyIsMandatory() throws Exception {
        request(null).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_MISSING"));
        assertThat(enabled()).isTrue();
    }

    @Test
    void theRequestDisablesTheAccountAtOnceAndTheSameKeyReplaysTheAnswer(CapturedOutput output) throws Exception {
        UUID key = UUID.randomUUID();
        String body = request(key)
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("RECEIVED"))
                .andExpect(jsonPath("$.requestedAt").value("2026-12-28T10:15:00Z"))
                .andExpect(jsonPath("$.erasureDueAt").value((Object) null))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).contains("\"erasureDueAt\":null");
        UUID requestId = UUID.fromString(JsonPath.read(body, "$.deletionRequestId"));
        assertThat(enabled()).isFalse();

        // Événement : identifiants et heure seulement.
        assertThat(events.stream(PassengerAccountDeactivated.class).toList())
                .containsExactly(new PassengerAccountDeactivated(passenger, requestId, START));
        awaitDeliveries();
        assertThat(keycloak.isEnabled(passenger)).isFalse();
        assertThat(keycloak.logoutsOf(passenger)).isEqualTo(1);
        assertThat(requestStatus()).isEqualTo("ACCOUNT_DISABLED");

        String replayed = request(key)
                .andExpect(status().isAccepted())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andReturn().getResponse().getContentAsString();
        assertThat(replayed).isEqualTo(body);
        assertThat(count("account_deletion_requests")).isEqualTo(1);
        assertThat(keycloak.logoutsOf(passenger)).isEqualTo(1);

        // Toute autre clé et toute autre opération sont refusées.
        request(UUID.randomUUID())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCOUNT_DISABLED"));
        perform(get(TERMS).header(KEY, key.toString()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCOUNT_DISABLED"));

        assertThat(jdbc.queryForList(
                        "SELECT step || ':' || outcome || ':' || channel FROM fidju.account_deletion_events"
                                + " WHERE user_id = ? AND actor_id = ? ORDER BY occurred_at, id",
                        String.class, passenger, passenger))
                .containsExactly("REQUEST:SUCCEEDED:APP", "DEACTIVATION:SUCCEEDED:APP");
        assertThat(output.getAll()).doesNotContain(phone);
    }

    @Test
    void theAdministratorCannotReactivateTheAccount() throws Exception {
        request(UUID.randomUUID()).andExpect(status().isAccepted());

        as("ADMIN", post("/api/v1/admin/users/{id}/activate", passenger))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACCOUNT_DELETION_IN_PROGRESS"));
        assertThat(enabled()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"DEMANDEE", "RECHERCHE", "DISPATCH_OPERATEUR"})
    void anActiveRideRefusesTheRequest(String rideStatus) throws Exception {
        ride(rideStatus, START);
        UUID key = UUID.randomUUID();

        request(key)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACCOUNT_DELETION_RIDE_IN_PROGRESS"));
        request(key).andExpect(status().isConflict()).andExpect(header().string("Idempotent-Replayed", "true"));

        assertThat(enabled()).isTrue();
        assertThat(count("account_deletion_requests")).isZero();
        assertThat(events.stream(PassengerAccountDeactivated.class)).isEmpty();
        assertThat(jdbc.queryForList(
                        "SELECT outcome || ':' || reason FROM fidju.account_deletion_events WHERE user_id = ?",
                        String.class, passenger))
                .containsExactly("REFUSED:ACCOUNT_DELETION_RIDE_IN_PROGRESS");
    }

    @Test
    void anUnpaidRideStillListedRefusesTheRequest() throws Exception {
        // Borne incluse : 90 jours tant que rien n'est saisi.
        ride("TERMINEE", START.minus(Duration.ofDays(90)));

        request(UUID.randomUUID())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACCOUNT_DELETION_RIDE_UNPAID"));
        assertThat(enabled()).isTrue();
    }

    @Test
    void anUnpaidRideThatLeftTheListDoesNotRefuseTheRequest() throws Exception {
        ride("TERMINEE", START.minus(Duration.ofDays(90)).minusSeconds(1));

        request(UUID.randomUUID()).andExpect(status().isAccepted());
        assertThat(enabled()).isFalse();
    }

    @Test
    void aKeycloakFailureLeavesTheAccountRefusedAndIsRetried() throws Exception {
        keycloak.failLogout(true);
        request(UUID.randomUUID()).andExpect(status().isAccepted());
        awaitDeliveries();

        assertThat(enabled()).isFalse();
        assertThat(requestStatus()).isEqualTo("FAILED");

        keycloak.failLogout(false);
        clock.advance(Duration.ofMinutes(2));
        deactivation.retry();

        assertThat(requestStatus()).isEqualTo("ACCOUNT_DISABLED");
        assertThat(keycloak.logoutsOf(passenger)).isEqualTo(1);
        assertThat(jdbc.queryForList(
                        "SELECT outcome || ':' || retry FROM fidju.account_deletion_events"
                                + " WHERE user_id = ? AND step = 'DEACTIVATION' ORDER BY occurred_at, id",
                        String.class, passenger))
                .containsExactly("FAILED:false", "SUCCEEDED:true");
    }

    @Test
    void theJournalCannotBeRewritten() throws Exception {
        request(UUID.randomUUID()).andExpect(status().isAccepted());

        for (String rewrite : List.of(
                "UPDATE fidju.account_deletion_events SET outcome = 'FAILED'",
                "DELETE FROM fidju.account_deletion_events",
                "TRUNCATE fidju.account_deletion_events")) {
            assertThatThrownBy(() -> jdbc.execute(rewrite))
                    .as(rewrite)
                    .hasStackTraceContaining("permission denied");
        }
    }

    @Test
    void aRideOrderedOverHttpAfterTheRequestIs403AndNothingIsWritten() throws Exception {
        request(UUID.randomUUID()).andExpect(status().isAccepted());
        UUID key = UUID.randomUUID();
        String order = "{\"priceEstimateId\":\"" + UUID.randomUUID() + "\","
                + "\"pickup\":{\"point\":{\"lat\":0.2,\"lng\":0.1}},"
                + "\"dropoff\":{\"point\":{\"lat\":0.4,\"lng\":0.3}},\"paymentMethod\":\"CASH\"}";

        perform(post("/api/v1/rides")
                        .header(KEY, key.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(order))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCOUNT_DISABLED"));

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.rides WHERE passenger_id = ?", Integer.class, passenger))
                .isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.ride_idempotent_requests WHERE idempotency_key = ?",
                        Integer.class, key))
                .isZero();
    }

    /** La commande tient le verrou partagé du compte : la demande l'attend, puis voit la course qu'elle a créée. */
    @Test
    void aRequestWaitsForTheOrderInProgressThenSeesItsRide() throws Exception {
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch create = new CountDownLatch(1);
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try {
            Future<?> order = threads.submit(
                    () -> new TransactionTemplate(transactions).executeWithoutResult(transaction -> {
                        passengerLock.lockActive(passenger);
                        locked.countDown();
                        awaitSignal(create);
                        ride("RECHERCHE", START);
                    }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();

            Future<MockHttpServletResponse> deletion =
                    threads.submit(() -> request(UUID.randomUUID()).andReturn().getResponse());
            await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM pg_stat_activity WHERE datname = current_database()"
                                    + " AND wait_event_type = 'Lock' AND query LIKE '%FOR UPDATE OF u'",
                            Integer.class))
                    .isEqualTo(1));
            assertThat(deletion.isDone()).isFalse();

            create.countDown();
            order.get(10, TimeUnit.SECONDS);
            MockHttpServletResponse response = deletion.get(10, TimeUnit.SECONDS);

            assertThat(response.getStatus()).isEqualTo(409);
            assertThat((String) JsonPath.read(response.getContentAsString(), "$.code"))
                    .isEqualTo("ACCOUNT_DELETION_RIDE_IN_PROGRESS");
            assertThat(enabled()).isTrue();
            assertThat(count("account_deletion_requests")).isZero();
        } finally {
            create.countDown();
            threads.shutdown();
            assertThat(threads.awaitTermination(20, TimeUnit.SECONDS)).isTrue();
        }
    }

    private static void awaitSignal(CountDownLatch signal) {
        try {
            if (!signal.await(20, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Signal attendu non reçu.");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @Test
    void aRideOrderedAfterTheDeactivationIsRefusedByTheLock() {
        TransactionTemplate transaction = new TransactionTemplate(transactions);
        transaction.executeWithoutResult(status -> passengerLock.lockActive(passenger));

        jdbc.update("UPDATE fidju.users SET enabled = false WHERE id = ?", passenger);

        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> passengerLock.lockActive(passenger)))
                .isInstanceOf(PassengerAccountDisabledException.class);
    }

    /** Course commandée depuis l'app ; l'heure de fin vient du journal des courses, comme dans listUnpaidRides. */
    private void ride(String rideStatus, Instant endedAt) {
        UUID id = UUID.randomUUID();
        rides.add(id);
        jdbc.update("INSERT INTO fidju.rides (id, origin, status, version, revision, passenger_id, pickup_point,"
                        + " dropoff_point, fare_id, price_estimate_id, announced_price_xof, discount_xof,"
                        + " amount_due_xof, payment_method, created_at) VALUES (?, 'APP', ?, 2, 2, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, ?, 500, 0, 500, 'CASH', ?)",
                id, rideStatus, passenger, UUID.randomUUID(), UUID.randomUUID(),
                at(endedAt.minus(Duration.ofHours(1))));
        if (rideStatus.equals("TERMINEE")) {
            jdbc.update("INSERT INTO fidju.ride_events (id, ride_id, sequence, from_status, to_status, actor_role,"
                            + " recorded_at) VALUES (?, ?, 2, 'EN_COURSE', 'TERMINEE', 'SYSTEM', ?)",
                    UUID.randomUUID(), id, at(endedAt));
        }
    }

    private void awaitDeliveries() {
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.event_publication WHERE completion_date IS NULL"
                                + " AND serialized_event LIKE ?",
                        Integer.class, "%" + passenger + "%"))
                .isZero());
    }

    private ResultActions request(UUID key) throws Exception {
        return perform(key == null ? post(REQUEST) : post(REQUEST).header(KEY, key.toString()));
    }

    private ResultActions perform(
            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(
                HttpHeaders.AUTHORIZATION, TestTokens.tokenFor("PASSENGER").subject(passenger.toString()).bearer()));
    }

    private ResultActions as(
            String role, org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request)
            throws Exception {
        UUID subject = role.equals("PASSENGER") ? passenger : UUID.randomUUID();
        return mvc.perform(request.header(
                HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).subject(subject.toString()).bearer()));
    }

    private boolean enabled() {
        return jdbc.queryForObject("SELECT enabled FROM fidju.users WHERE id = ?", Boolean.class, passenger);
    }

    private String requestStatus() {
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT status FROM fidju.account_deletion_requests WHERE user_id = ?", passenger);
        return (String) row.get("status");
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM fidju." + table, Integer.class);
    }

    private static Object at(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
