package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;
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
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;
import sn.fidju.shared.PhoneNumber;

/**
 * Effacement à l'échéance d'un compte passager (L1-ACC-03), avec une vraie base PostgreSQL et un faux Keycloak.
 *
 * <p><strong>Données de test fictives</strong> ; les délais sont des valeurs d'essai, pas des décisions.
 */
@SpringBootTest(properties = {
    "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
    "fidju.account.deletion.processing-delay-days=10",
    "fidju.account.deletion.accounting-records-retention-months=24",
    "fidju.account.deletion.erasure-enabled=true",
    // Aucun passage planifié pendant le test : il appelle eraseDue lui-même.
    "fidju.account.deletion.retry-interval=1h"
})
@AutoConfigureMockMvc
@Import({
    TestJwtDecoderConfiguration.class,
    TestDatabaseConfiguration.class,
    PassengerErasureIntegrationTests.Fakes.class
})
@ExtendWith(OutputCaptureExtension.class)
class PassengerErasureIntegrationTests {

    private static final Instant START = Instant.parse("2026-12-28T10:15:00Z");
    private static final Instant DUE = START.plus(Duration.ofDays(10));
    /** Numéro d'un autre préfixe que ceux des passagers du test. */
    private static final String OTHER_PHONE = "+221700000001";

    /** Module tiers simulé : comptes effacés, et échec à la demande. */
    static final class RecordingEraser implements PassengerDataEraser {

        final List<UUID> erased = new CopyOnWriteArrayList<>();
        volatile String failure;

        @Override
        public OwningModule module() {
            return OwningModule.RIDE;
        }

        @Override
        public void erase(UUID passengerId) {
            if (failure != null) {
                throw new IllegalStateException(failure);
            }
            erased.add(passengerId);
        }
    }

    static final class ErasedEvents {

        final List<PassengerAccountErased> received = new CopyOnWriteArrayList<>();

        @EventListener
        void on(PassengerAccountErased event) {
            received.add(event);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Fakes {

        private final MutableClock clock = new MutableClock(START);

        @Bean
        @Primary
        ScriptedKeycloakAdmin erasureKeycloakAdmin() {
            return new ScriptedKeycloakAdmin(clock);
        }

        @Bean
        @Primary
        MutableClock erasureTestClock() {
            return clock;
        }

        @Bean
        RecordingEraser recordingEraser() {
            return new RecordingEraser();
        }

        // notification et safety, aussi exigés par le verrou du démarrage, ont aussi leur implémentation réelle.
        @Bean
        PassengerDataEraser notificationEraser() {
            return new NoOpPassengerDataEraser(PassengerDataEraser.OwningModule.NOTIFICATION);
        }

        @Bean
        ErasedEvents erasedEvents() {
            return new ErasedEvents();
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
    private PassengerErasure erasure;

    @Autowired
    private RecordingEraser eraser;

    @Autowired
    private ErasedEvents events;

    private final List<UUID> passengers = new ArrayList<>();
    private UUID passenger;
    private String phone;
    private String username;

    @BeforeEach
    void aPassenger() {
        keycloak.reset();
        clock.set(START);
        eraser.erased.clear();
        eraser.failure = null;
        events.received.clear();
        TestTablets.ensureRoleTablet(jdbc);
        phone = "+22176" + String.format("%07d", ThreadLocalRandom.current().nextInt(10_000_000));
        username = UUID.randomUUID().toString();
        passenger = keycloak.createUser(new KeycloakAdmin.NewKeycloakUser(username, null, null, null));
        passengers.add(passenger);
        jdbc.update("INSERT INTO fidju.users (id, phone_number, roles, enabled, created_at, created_by_id, updated_at,"
                        + " updated_by_id) VALUES (?, ?, CAST('{PASSENGER}' AS varchar(20)[]), true, ?, ?, ?, ?)",
                passenger, phone, at(START), passenger, at(START), passenger);
        loginTraces();
    }

    @AfterEach
    void cleanUp() {
        passengers.forEach(this::awaitDeliveries);
        jdbc.update("DELETE FROM fidju.account_deletion_requests");
        jdbc.update("DELETE FROM fidju.account_idempotent_requests");
        jdbc.update("DELETE FROM fidju.otp_requests WHERE phone_number = ?", phone);
        jdbc.update("DELETE FROM fidju.otp_phone_states WHERE phone_number = ?", phone);
        jdbc.update("DELETE FROM fidju.passenger_keycloak_usernames WHERE phone_number = ?", phone);
        passengers.forEach(id -> jdbc.update("DELETE FROM fidju.users WHERE id = ?", id));
        keycloak.reset();
    }

    @Test
    void theDueRequestErasesTheAccountOnce(CapturedOutput output) throws Exception {
        requestDeletion();

        clock.set(DUE.minusMillis(1));
        erasure.eraseDue();
        assertUntouched("ACCOUNT_DISABLED");

        clock.set(DUE);
        erasure.eraseDue();
        erasure.eraseDue();

        assertThat(count("users", "id", passenger)).isZero();
        assertThat(count("otp_requests", "phone_number", phone)).isZero();
        assertThat(count("otp_phone_states", "phone_number", phone)).isZero();
        assertThat(count("passenger_keycloak_usernames", "phone_number", phone)).isZero();
        assertThat(rememberedOtpResponses(phone)).isZero();
        assertThat(rememberedOtpResponses(OTHER_PHONE)).isEqualTo(1);
        assertThat(keycloak.findUserByUsername(username)).isEmpty();
        assertThat(eraser.erased).containsExactly(passenger);
        assertThat(events.received).singleElement().satisfies(event -> {
            assertThat(event.userId()).isEqualTo(passenger);
            assertThat(event.deletionRequestId()).isEqualTo(requestId());
            assertThat(event.occurredAt()).isEqualTo(DUE);
        });
        assertThat(state()).isEqualTo("DATA_ERASED");
        assertThat(journal()).containsExactly("SUCCEEDED:false");
        assertThat(output.getAll()).doesNotContain(phone, phone.substring(4));

        as("SUPPORT", UUID.randomUUID(), get("/api/v1/admin/account-deletion-requests/{id}", requestId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DATA_ERASED"))
                .andExpect(jsonPath("$.erasedAt").value("2027-01-07T10:15:00Z"))
                .andExpect(jsonPath("$.phoneNumberMasked").value((Object) null));
        as("PASSENGER", passenger, get("/api/v1/me/deletion-terms"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void anUnconfirmedDeactivationAMissingDueDateAndAnAccountWithoutRequestAreLeftAlone() throws Exception {
        clock.set(DUE);
        erasure.eraseDue();
        assertThat(count("users", "id", passenger)).isEqualTo(1);

        clock.set(START);
        keycloak.failLogout(true);
        requestDeletion();
        clock.set(DUE);
        erasure.eraseDue();
        assertUntouched("FAILED");

        jdbc.update("UPDATE fidju.account_deletion_requests SET status = 'ACCOUNT_DISABLED', failure_step = NULL,"
                + " failed_at = NULL, erasure_due_at = NULL");
        erasure.eraseDue();
        assertUntouched("ACCOUNT_DISABLED");
    }

    @Test
    void aFailingModuleKeepsTheAccountAndTheErasureIsRetriedAfterTheInterval(CapturedOutput output)
            throws Exception {
        requestDeletion();
        clock.set(DUE);
        eraser.failure = "Ligne en échec : " + phone;

        erasure.eraseDue();

        assertUntouched("FAILED");
        assertThat(jdbc.queryForObject(
                        "SELECT failure_step || ':' || failed_attempts FROM fidju.account_deletion_requests",
                        String.class))
                .isEqualTo("ERASURE:1");
        assertThat(output.getAll()).contains("Effacement inachevé").doesNotContain(phone);

        eraser.failure = null;
        clock.advance(Duration.ofHours(1).minusMillis(1));
        erasure.eraseDue();
        assertUntouched("FAILED");

        clock.advance(Duration.ofMillis(1));
        erasure.eraseDue();
        assertThat(state()).isEqualTo("DATA_ERASED");
        assertThat(count("users", "id", passenger)).isZero();
        assertThat(journal()).containsExactly("FAILED:false", "SUCCEEDED:true");
    }

    @Test
    void aKeycloakFailureRollsBackTheDatabaseErasure() throws Exception {
        requestDeletion();
        clock.set(DUE);
        keycloak.failDeletion(true);

        erasure.eraseDue();

        assertUntouched("FAILED");
        assertThat(count("otp_phone_states", "phone_number", phone)).isEqualTo(1);
        assertThat(rememberedOtpResponses(phone)).isEqualTo(1);

        keycloak.failDeletion(false);
        clock.advance(Duration.ofHours(1));
        erasure.eraseDue();
        assertThat(state()).isEqualTo("DATA_ERASED");
        assertThat(keycloak.findUserByUsername(username)).isEmpty();
    }

    /** Données du module Tarification (implémentation réelle) : rien avant l'échéance, tout à l'échéance. */
    @Test
    void thePricingDataLeavesTheAccountAtTheDueDateOnly() throws Exception {
        UUID code = UUID.randomUUID();
        UUID ride = UUID.randomUUID();
        pricingData(code, ride);
        try {
            requestDeletion();
            clock.set(DUE.minusMillis(1));
            erasure.eraseDue();

            assertThat(count("price_estimates", "created_by_user_id", passenger)).isEqualTo(1);
            assertThat(count("promo_code_redemptions", "passenger_user_id", passenger)).isEqualTo(1);
            assertThat(count("promo_code_attempts", "user_id", passenger)).isEqualTo(1);
            assertThat(count("pricing_idempotent_requests", "caller_id", passenger)).isEqualTo(1);

            clock.set(DUE);
            erasure.eraseDue();
            erasure.eraseDue();

            assertThat(state()).isEqualTo("DATA_ERASED");
            assertThat(count("price_estimates", "created_by_user_id", passenger)).isZero();
            assertThat(count("promo_code_redemptions", "applied_by_user_id", passenger)).isZero();
            assertThat(count("promo_code_attempts", "user_id", passenger)).isZero();
            assertThat(count("pricing_idempotent_requests", "caller_id", passenger)).isZero();
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM fidju.promo_code_redemptions WHERE ride_id = ?"
                                    + " AND passenger_user_id IS NULL AND passenger_detached_at = ?",
                            Integer.class, ride, at(DUE)))
                    .isEqualTo(1);
        } finally {
            TestDatabase.owner().update("DELETE FROM fidju.promo_code_redemptions WHERE promo_code_id = ?", code);
            TestDatabase.owner().update("DELETE FROM fidju.promo_codes WHERE id = ?", code);
        }
    }

    private void pricingData(UUID code, UUID ride) {
        TestDatabase.owner().update(
                "INSERT INTO fidju.promo_codes (id, code, discount_type, discount_amount_xof, valid_from,"
                        + " usage_count, active, created_by_user_id, created_at)"
                        + " VALUES (?, ?, 'FIXED_AMOUNT', 100, ?, 1, true, ?, ?)",
                code, "EFFACE-" + code.toString().substring(0, 8).toUpperCase(Locale.ROOT), at(START),
                UUID.randomUUID(), at(START));
        jdbc.update("INSERT INTO fidju.price_estimates (id, fare_id, price_xof, discount_xof, amount_due_xof, pickup,"
                        + " dropoff, created_by_user_id, created_by_role, created_at, expires_at, promo_code_id)"
                        + " SELECT ?, id, 500, 100, 400, ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 'PASSENGER', ?, ?, ?"
                        + " FROM fidju.fares WHERE effective_until IS NULL",
                UUID.randomUUID(), passenger, at(START), at(START.plusSeconds(300)), code);
        jdbc.update("INSERT INTO fidju.promo_code_redemptions (id, promo_code_id, ride_id, passenger_user_id,"
                        + " applied_by_user_id, applied_by_role, discount_xof, status, created_at)"
                        + " VALUES (?, ?, ?, ?, ?, 'PASSENGER', 100, 'APPLIED', ?)",
                UUID.randomUUID(), code, ride, passenger, passenger, at(START));
        jdbc.update("INSERT INTO fidju.promo_code_attempts (id, user_id, attempted_at) VALUES (?, ?, ?)",
                UUID.randomUUID(), passenger, at(START));
        jdbc.update("INSERT INTO fidju.pricing_idempotent_requests (id, caller_id, idempotency_key, operation,"
                        + " request_hash, response_status, response_body, created_at)"
                        + " VALUES (?, ?, ?, 'createPriceEstimate', decode(repeat('00', 32), 'hex'), 201, '{}', ?)",
                UUID.randomUUID(), passenger, UUID.randomUUID(), at(START));
    }

    /** Données du module Paiement (implémentation réelle) : rien avant l'échéance, tout à l'échéance. */
    @Test
    void thePaymentDataLeavesTheAccountAtTheDueDateOnly() throws Exception {
        jdbc.update("INSERT INTO fidju.payment_idempotent_requests (id, caller_id, idempotency_key, operation,"
                        + " request_hash, response_status, response_body, created_at)"
                        + " VALUES (?, ?, ?, 'initiateMobileMoneyPayment', decode(repeat('00', 32), 'hex'), 201, '{}', ?)",
                UUID.randomUUID(), passenger, UUID.randomUUID(), at(START));
        requestDeletion();
        clock.set(DUE.minusMillis(1));
        erasure.eraseDue();

        assertThat(count("payment_idempotent_requests", "caller_id", passenger)).isEqualTo(1);

        clock.set(DUE);
        erasure.eraseDue();
        erasure.eraseDue();

        assertThat(state()).isEqualTo("DATA_ERASED");
        assertThat(count("payment_idempotent_requests", "caller_id", passenger)).isZero();
    }

    /** Défense : un compte qui n'est plus seulement passager n'est jamais effacé. */
    @Test
    void anAccountWithAnotherRoleIsNotErased() throws Exception {
        requestDeletion();
        jdbc.update("UPDATE fidju.users SET roles = CAST('{PASSENGER,SUPPORT}' AS varchar(20)[]), first_name = 'Awa',"
                + " last_name = 'Démo' WHERE id = ?", passenger);
        clock.set(DUE);

        erasure.eraseDue();

        assertUntouched("FAILED");
        assertThat(jdbc.queryForObject(
                        "SELECT failure_step FROM fidju.account_deletion_requests", String.class))
                .isEqualTo("ERASURE");
        assertThat(eraser.erased).isEmpty();
        assertThat(count("otp_requests", "phone_number", phone)).isEqualTo(1);
        assertThat(count("otp_phone_states", "phone_number", phone)).isEqualTo(1);
        assertThat(count("passenger_keycloak_usernames", "phone_number", phone)).isEqualTo(1);
        assertThat(rememberedOtpResponses(phone)).isEqualTo(1);
    }

    private void requestDeletion() throws Exception {
        as("PASSENGER", passenger,
                        post("/api/v1/me/deletion-request").header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isAccepted());
        awaitDeliveries(passenger);
    }

    private void loginTraces() {
        jdbc.update("INSERT INTO fidju.otp_requests (id, phone_number, code_salt, code_hash, created_at, expires_at)"
                        + " VALUES (?, ?, decode(repeat('00', 16), 'hex'), decode(repeat('00', 32), 'hex'), ?, ?)",
                UUID.randomUUID(), phone, at(START), at(START.plusSeconds(300)));
        jdbc.update("INSERT INTO fidju.otp_phone_states (id, phone_number, failed_attempts, updated_at)"
                + " VALUES (?, ?, 0, ?)", UUID.randomUUID(), phone, at(START));
        jdbc.update("INSERT INTO fidju.passenger_keycloak_usernames (phone_number, username, reserved_at)"
                + " VALUES (?, ?, ?)", phone, UUID.fromString(username), at(START));
        rememberOtpResponse(phone);
        rememberOtpResponse(OTHER_PHONE);
    }

    private void rememberOtpResponse(String number) {
        jdbc.update("INSERT INTO fidju.account_idempotent_requests (id, caller_id, idempotency_key, operation,"
                        + " request_hash, response_status, response_body, created_at)"
                        + " VALUES (?, ?, ?, 'requestOtp', decode(repeat('00', 32), 'hex'), 202, '{}', ?)",
                UUID.randomUUID(), OtpRequestController.callerOf(PhoneNumber.of(number)), UUID.randomUUID(),
                at(START));
    }

    private int rememberedOtpResponses(String number) {
        return count("account_idempotent_requests", "caller_id",
                OtpRequestController.callerOf(PhoneNumber.of(number)));
    }

    /** Rien n'est effacé ni annoncé. */
    private void assertUntouched(String expectedState) {
        assertThat(state()).isEqualTo(expectedState);
        assertThat(count("users", "id", passenger)).isEqualTo(1);
        assertThat(keycloak.findUserByUsername(username)).isPresent();
        assertThat(events.received).isEmpty();
    }

    private String state() {
        return jdbc.queryForObject("SELECT status FROM fidju.account_deletion_requests", String.class);
    }

    private UUID requestId() {
        return jdbc.queryForObject("SELECT id FROM fidju.account_deletion_requests", UUID.class);
    }

    private List<String> journal() {
        return jdbc.queryForList("SELECT outcome || ':' || retry FROM fidju.account_deletion_events"
                        + " WHERE user_id = ? AND step = 'ERASURE' ORDER BY occurred_at, id",
                String.class, passenger);
    }

    private int count(String table, String column, Object value) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM fidju." + table + " WHERE " + column + " = ?", Integer.class, value);
    }

    private void awaitDeliveries(UUID userId) {
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.event_publication WHERE completion_date IS NULL"
                                + " AND serialized_event LIKE ?",
                        Integer.class, "%" + userId + "%"))
                .isZero());
    }

    private ResultActions as(String role, UUID subject, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(
                HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).subject(subject.toString()).bearer()));
    }

    private static Object at(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
