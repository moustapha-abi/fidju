package sn.fidju.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.hasSize;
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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;
import sn.fidju.ride.RidePaymentUpdates;

/**
 * {@code createRefund}, {@code listRefunds} et {@code recordRefundOutcome} de bout en bout (L1-PAY-03) : sécurité
 * réelle, idempotence, vraie base PostgreSQL (Testcontainers) sous {@code fidju_app}, passerelle Wave de test. Données fictives.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@RecordApplicationEvents
@ExtendWith(OutputCaptureExtension.class)
@Import({
    TestJwtDecoderConfiguration.class,
    TestDatabaseConfiguration.class,
    RefundApiIntegrationTests.StubWave.class
})
class RefundApiIntegrationTests {

    private static final String KEY = "Idempotency-Key";
    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-000000000be1");
    private static final UUID TABLET = UUID.fromString("0190d0a0-0000-7000-8000-000000000bf1");
    private static final String REASON = "Motif-confidentiel 771234567";
    private static final String COMMENT = "Commentaire-confidentiel : vu au portail marchand";
    private static final String WAVE_REFERENCE = "ref-saisie-secrete";

    private static final AtomicInteger CALLS = new AtomicInteger();
    private static volatile boolean waveAvailable = true;
    private static volatile Supplier<WaveRefundGateway.Outcome> waveAnswer;

    @TestConfiguration(proxyBeanMethods = false)
    static class StubWave {

        @Bean
        @Primary
        WaveRefundGateway stubWaveRefundGateway() {
            return new WaveRefundGateway() {
                @Override
                public boolean isAvailable() {
                    return waveAvailable;
                }

                @Override
                public Outcome refund(UUID refundId, String sessionId) {
                    CALLS.incrementAndGet();
                    return waveAnswer.get();
                }
            };
        }
    }

    @Autowired
    private RefundStore store;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private RefundService service;

    @Autowired
    private RidePaymentUpdates rides;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private ApplicationEvents events;

    private final UUID support = UUID.randomUUID();
    private UUID passenger;
    private UUID driver;
    private UUID shift;

    @BeforeEach
    void oneDriverOnShift() {
        emptyTables();
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
        sn.fidju.TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        sn.fidju.TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
        jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, fleet_number, model, seat_capacity, odometer_km,"
                + " status, created_at) VALUES (?, 'ZG-902', '10', 'Modèle fictif', 3, 1000, 'ACTIVE', now())",
                VEHICLE);
        TestTablets.insert(jdbc, TABLET, VEHICLE);
        passenger = UUID.randomUUID();
        driver = UUID.randomUUID();
        shift = UUID.randomUUID();
        jdbc.update("INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                + " VALUES (?, ?, ?, 'OPEN', '2026-12-28T06:00:00Z', 1000)", shift, driver, VEHICLE);
        CALLS.set(0);
        waveAvailable = true;
        waveAnswer = () -> new WaveRefundGateway.Outcome.Succeeded("ref-wave-secrete");
    }

    @AfterEach
    void leaveNoRideNorPayment() {
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.event_publication p WHERE EXISTS (SELECT 1 FROM fidju.rides r"
                                + " WHERE p.serialized_event LIKE '%' || r.id::text || '%')",
                        Integer.class))
                .isZero());
        emptyTables();
    }

    private void emptyTables() {
        sn.fidju.TestDatabase.owner().update("DELETE FROM fidju.payment_refund_journal");
        jdbc.update("DELETE FROM fidju.payment_idempotent_requests");
        // Les remboursements suivent leur paiement (suppression en cascade).
        jdbc.update("DELETE FROM fidju.payments");
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
    }

    @Test
    void aWaveRefundIsReservedBeforeTheCallThenDone() throws Exception {
        UUID payment = wavePayment();
        waveAnswer = () -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(state(payment)).isEqualTo("0/500/2");
            assertThat(jdbc.queryForObject("SELECT status FROM fidju.payment_refunds", String.class))
                    .isEqualTo("PENDING");
            return new WaveRefundGateway.Outcome.Succeeded("ref-wave-secrete");
        };

        refund(payment, "PROVIDER", 500)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.method").value("WAVE"))
                .andExpect(jsonPath("$.amountXof").value(500))
                .andExpect(jsonPath("$.providerReference").value("ref-wave-secrete"))
                .andExpect(jsonPath("$.failureReason").value(nullValue()))
                .andExpect(jsonPath("$.unconfirmedReason").value(nullValue()))
                .andExpect(jsonPath("$.requestedBy.role").value("SUPPORT"))
                .andExpect(jsonPath("$.requestedBy.userId").value(support.toString()))
                .andExpect(jsonPath("$.completedAt").isString());

        assertThat(state(payment)).isEqualTo("500/0/3");
        assertThat(events.stream(RefundSucceeded.class)).singleElement()
                .extracting(RefundSucceeded::amountXof).isEqualTo(500L);
        assertThat(jdbc.queryForList(
                        "SELECT status || ':' || coalesce(actor_role, 'systeme') FROM fidju.payment_refund_journal"
                                + " ORDER BY occurred_at, id",
                        String.class))
                .containsExactlyInAnyOrder("PENDING:SUPPORT", "SUCCEEDED:systeme");
        mvc.perform(get("/api/v1/payments/" + payment).header(HttpHeaders.AUTHORIZATION, bearer("SUPPORT", support)))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.refundedAmountXof").value(500))
                .andExpect(jsonPath("$.pendingRefundAmountXof").value(0))
                .andExpect(jsonPath("$.revision").value(3));
        refund(payment, "PROVIDER", 500)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REFUND_ALREADY_REFUNDED"));
        assertThat(CALLS.get()).isEqualTo(1);
    }

    @Test
    void aSucceededRefundIsServedToThePassengerOnlyAndAdvancesTheRevision() throws Exception {
        UUID payment = wavePayment();
        UUID ride = paidBy(payment);
        passengerReadsRefunded(ride, 0, 1);

        refund(payment, "PROVIDER", 500).andExpect(status().isCreated());

        passengerReadsRefunded(ride, 500, 2);
        mvc.perform(get("/api/v1/rides").header(HttpHeaders.AUTHORIZATION, bearer("PASSENGER", passenger)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].refundedAmountXof").value(500));
        mvc.perform(get("/api/v1/rides/" + ride + "/receipt")
                        .header(HttpHeaders.AUTHORIZATION, bearer("PASSENGER", passenger)))
                .andExpect(jsonPath("$.refundedAmountXof").value(500));
        for (String token : List.of(
                TestTokens.driverOn(TABLET).subject(driver.toString()).bearer(),
                bearer("OPERATOR", UUID.randomUUID()),
                bearer("FLEET_MANAGER", UUID.randomUUID()),
                bearer("SUPPORT", support))) {
            mvc.perform(get("/api/v1/rides/" + ride).header(HttpHeaders.AUTHORIZATION, token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.refundedAmountXof").doesNotExist());
            mvc.perform(get("/api/v1/rides").header(HttpHeaders.AUTHORIZATION, token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].refundedAmountXof").doesNotExist());
        }
        assertThat(jdbc.queryForObject(
                        "SELECT status || '/' || version FROM fidju.rides WHERE id = ?", String.class, ride))
                .isEqualTo("PAYEE/1");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.ride_events", Integer.class)).isZero();

        // Le même total appliqué de nouveau ne change ni le total ni la révision.
        transaction.executeWithoutResult(status -> {
            rides.lockForPayment(ride);
            rides.applyRefundedAmount(ride, payment, 500);
        });
        passengerReadsRefunded(ride, 500, 2);
    }

    @Test
    void aRefundThatDidNotSucceedIsNotCounted() throws Exception {
        UUID payment = wavePayment();
        UUID ride = paidBy(payment);

        waveAnswer = () -> new WaveRefundGateway.Outcome.Refused();
        refund(payment, "PROVIDER", 500).andExpect(jsonPath("$.status").value("FAILED"));
        passengerReadsRefunded(ride, 0, 1);

        waveAnswer = () -> new WaveRefundGateway.Outcome.Deferred();
        refund(payment, "PROVIDER", 500).andExpect(jsonPath("$.status").value("PENDING"));
        passengerReadsRefunded(ride, 0, 1);

        jdbc.update("UPDATE fidju.payment_refunds SET provider_answered = false WHERE status = 'PENDING'");
        service.interruptUnanswered();
        passengerReadsRefunded(ride, 0, 1);
    }

    @Test
    void theRefundOfAnotherPaymentOfTheRideIsNeitherOnTheRideNorOnTheReceipt() throws Exception {
        UUID settling = wavePayment();
        UUID ride = paidBy(settling);
        // Second paiement réussi de la même course, mis en rapprochement (ADR 0009, ADR 0082).
        UUID other = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.payments (id, ride_id, shift_id, method, channel, status, revision, amount_xof,"
                        + " announced_price_xof, amount_due_xof, created_at, completed_at, provider_reference)"
                        + " VALUES (?, ?, ?, 'WAVE', 'ONLINE_CHECKOUT', 'SUCCEEDED', 1, 500, 500, 500, now(), now(), ?)",
                other,
                ride,
                shift,
                "cos-secrete-" + other);

        refund(other, "MANUAL", 500).andExpect(status().isCreated());

        passengerReadsRefunded(ride, 0, 1);
        mvc.perform(get("/api/v1/rides/" + ride + "/receipt")
                        .header(HttpHeaders.AUTHORIZATION, bearer("PASSENGER", passenger)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.refundedAmountXof").value(0))
                .andExpect(jsonPath("$.refunds", hasSize(0)));
    }

    @Test
    void aRefusalFreesTheAmountForANewRequest() throws Exception {
        UUID payment = wavePayment();
        waveAnswer = () -> new WaveRefundGateway.Outcome.Refused();

        refund(payment, "PROVIDER", 500)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.failureReason").value("PROVIDER_DECLINED"));

        assertThat(state(payment)).isEqualTo("0/0/3");
        assertThat(events.stream(RefundSucceeded.class)).isEmpty();
        refund(payment, "MANUAL", 500).andExpect(status().isCreated());
    }

    @Test
    void aRequestThatNeverLeftFailsAsNotSent() throws Exception {
        UUID payment = wavePayment();
        waveAnswer = () -> new WaveRefundGateway.Outcome.NotSent();

        refund(payment, "PROVIDER", 500)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.failureReason").value("NOT_SENT"));

        assertThat(jdbc.queryForObject("SELECT failure_reason FROM fidju.payment_refunds", String.class))
                .isEqualTo("NOT_SENT");
        assertThat(jdbc.queryForList(
                        "SELECT cause FROM fidju.payment_refund_journal WHERE status = 'FAILED' AND payment_id = ?",
                        String.class,
                        payment))
                .containsExactly("NOT_SENT");
        assertThat(state(payment)).isEqualTo("0/0/3");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void anyDoubtKeepsTheAmountReserved(boolean throwing) throws Exception {
        UUID payment = wavePayment();
        waveAnswer = throwing
                ? () -> {
                    throw new IllegalStateException("corps-brut-wave");
                }
                : () -> new WaveRefundGateway.Outcome.Unknown(RefundUnconfirmedReason.PROVIDER_TIMEOUT);

        refund(payment, "PROVIDER", 500)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("UNCONFIRMED"))
                .andExpect(jsonPath("$.unconfirmedReason")
                        .value(throwing ? "CALL_INTERRUPTED" : "PROVIDER_TIMEOUT"))
                .andExpect(jsonPath("$.failureReason").value(nullValue()))
                .andExpect(jsonPath("$.completedAt").value(nullValue()));

        assertThat(state(payment)).isEqualTo("0/500/2");
        for (String mode : List.of("PROVIDER", "MANUAL")) {
            refund(payment, mode, 500)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("REFUND_PENDING"));
        }
        assertThat(CALLS.get()).isEqualTo(1);
    }

    @Test
    void aRestartTurnsOnlyAnUnansweredPendingRequestIntoUnconfirmed() throws Exception {
        UUID payment = wavePayment();
        waveAnswer = () -> new WaveRefundGateway.Outcome.Deferred();
        refund(payment, "PROVIDER", 500).andExpect(jsonPath("$.status").value("PENDING"));

        service.interruptUnanswered();
        assertThat(refundStatus()).isEqualTo("PENDING");

        jdbc.update("UPDATE fidju.payment_refunds SET provider_answered = false");
        service.interruptUnanswered();
        assertThat(refundStatus()).isEqualTo("UNCONFIRMED");
        assertThat(state(payment)).isEqualTo("0/500/2");
    }

    @Test
    void theSameKeyReplaysTheRefundInItsCurrentStateWithoutCallingWave() throws Exception {
        UUID payment = wavePayment();
        UUID key = UUID.randomUUID();
        waveAnswer = () -> new WaveRefundGateway.Outcome.Deferred();
        String id = JsonPath.read(
                refund(payment, "PROVIDER", 500, key).andReturn().getResponse().getContentAsString(), "$.id");
        jdbc.update("UPDATE fidju.payment_refunds SET provider_answered = false");
        service.interruptUnanswered();

        refund(payment, "PROVIDER", 500, key)
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.status").value("UNCONFIRMED"))
                .andExpect(jsonPath("$.reason").value(REASON));

        assertThat(CALLS.get()).isEqualTo(1);
        assertThat(refunds()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT response_body FROM fidju.payment_idempotent_requests", String.class))
                .contains(id)
                .doesNotContain("Motif-confidentiel");
        refund(payment, "MANUAL", 500, key)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
    }

    @Test
    void twoSimultaneousRequestsNeverRefundTwice() throws Exception {
        UUID payment = wavePayment();

        CompletableFuture<Integer> first = CompletableFuture.supplyAsync(() -> statusOfManual(payment));
        CompletableFuture<Integer> second = CompletableFuture.supplyAsync(() -> statusOfManual(payment));

        assertThat(List.of(first.get(), second.get())).containsExactlyInAnyOrder(201, 409);
        assertThat(refunds()).isEqualTo(1);
        assertThat(state(payment)).isEqualTo("500/0/2");
    }

    @Test
    void aCashRefundIsManualAndShowsOnTheReceipt() throws Exception {
        UUID ride = insertRide("TERMINEE");
        String body = mvc.perform(post("/api/v1/payments/cash")
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.driverOn(TABLET).subject(driver.toString()).bearer())
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rideId\":\"" + ride + "\",\"amountXof\":500}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        UUID payment = UUID.fromString(JsonPath.read(body, "$.id"));

        refund(payment, "PROVIDER", 500)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("REFUND_PROVIDER_NOT_SUPPORTED"));
        refund(payment, "MANUAL", 500)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.manualDetails").value("Rendu en espèces"));

        mvc.perform(get("/api/v1/rides/" + ride + "/receipt")
                        .header(HttpHeaders.AUTHORIZATION, bearer("PASSENGER", passenger)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.refundedAmountXof").value(500))
                .andExpect(jsonPath("$.refunds", hasSize(1)))
                .andExpect(jsonPath("$.refunds[0].amountXof").value(500))
                .andExpect(jsonPath("$.refunds[0].refundedAt").isString())
                .andExpect(jsonPath("$.refunds[0].reason").doesNotExist());
        assertThat(jdbc.queryForObject("SELECT status FROM fidju.rides WHERE id = ?", String.class, ride))
                .isEqualTo("PAYEE");
        assertThat(CALLS.get()).isZero();
        // Encaissement réel puis remboursement manuel : même total sur la course que sur le reçu.
        mvc.perform(get("/api/v1/rides/" + ride).header(HttpHeaders.AUTHORIZATION, bearer("PASSENGER", passenger)))
                .andExpect(jsonPath("$.refundedAmountXof").value(500));
    }

    @ParameterizedTest
    @CsvSource({
        "PROVIDER, 499, 422, REFUND_PARTIAL_NOT_ALLOWED",
        "MANUAL, 501, 422, REFUND_PARTIAL_NOT_ALLOWED"
    })
    void onlyTheWholeAmountIsRefunded(String mode, long amount, int expected, String code) throws Exception {
        UUID payment = wavePayment();

        refund(payment, mode, amount)
                .andExpect(status().is(expected))
                .andExpect(jsonPath("$.code").value(code));

        assertThat(refunds()).isZero();
        assertThat(state(payment)).isEqualTo("0/0/1");
    }

    @Test
    void aClosedProviderModeAndAManualRefundWithoutDetailsAreRefused() throws Exception {
        UUID payment = wavePayment();
        waveAvailable = false;

        refund(payment, "PROVIDER", 500)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("REFUND_PROVIDER_NOT_SUPPORTED"));
        send(payment, "{\"amountXof\":500,\"reason\":\"Motif\",\"mode\":\"MANUAL\"}", bearer("ADMIN", support), null)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("REFUND_DETAILS_REQUIRED"));

        assertThat(refunds()).isZero();
    }

    @Test
    void aPaymentThatDidNotSucceedIsNotRefunded() throws Exception {
        UUID payment = wavePayment();
        jdbc.update("UPDATE fidju.payments SET status = 'CANCELLED' WHERE id = ?", payment);

        refund(payment, "MANUAL", 500)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REFUND_NOT_ALLOWED"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"reason\":\"Motif\",\"mode\":\"MANUAL\"}",
        "{\"amountXof\":0,\"reason\":\"Motif\",\"mode\":\"MANUAL\"}",
        "{\"amountXof\":500.0,\"reason\":\"Motif\",\"mode\":\"MANUAL\"}",
        "{\"amountXof\":500,\"mode\":\"MANUAL\"}",
        "{\"amountXof\":500,\"reason\":\"  \",\"mode\":\"MANUAL\"}",
        "{\"amountXof\":500,\"reason\":\"Motif\",\"mode\":\"AUTRE\"}",
        "{\"amountXof\":500,\"reason\":\"Motif\",\"mode\":\"MANUAL\",\"manualDetails\":\"\"}"
    })
    void anInvalidBodyIsRefused(String body) throws Exception {
        UUID payment = wavePayment();

        send(payment, body, bearer("SUPPORT", support), null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        assertThat(refunds()).isZero();
    }

    @Test
    void anUnknownPaymentIsNotFound() throws Exception {
        refund(UUID.randomUUID(), "MANUAL", 500)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER"})
    void onlySupportAndAdminRefundOrList(String role) throws Exception {
        UUID payment = wavePayment();
        String token = role.equals("DRIVER")
                ? TestTokens.driverOn(TABLET).subject(driver.toString()).bearer()
                : bearer(role, UUID.randomUUID());

        send(payment, "{}", token, null).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/refunds").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isForbidden());

        assertThat(refunds()).isZero();
    }

    @Test
    void anonymousCallsAreRefused() throws Exception {
        mvc.perform(post("/api/v1/payments/" + UUID.randomUUID() + "/refunds")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/refunds")).andExpect(status().isUnauthorized());
    }

    @Test
    void theListIsFilteredAndPagedFromTheMostRecent() throws Exception {
        UUID older = wavePayment();
        UUID newer = wavePayment();
        refund(older, "MANUAL", 500).andExpect(status().isCreated());
        refund(newer, "PROVIDER", 500).andExpect(status().isCreated());
        String token = bearer("ADMIN", support);

        String page = mvc.perform(get("/api/v1/refunds?limit=1").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].paymentId").value(newer.toString()))
                .andReturn().getResponse().getContentAsString();
        String cursor = JsonPath.read(page, "$.nextCursor");
        mvc.perform(get("/api/v1/refunds?limit=1&cursor=" + cursor).header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(jsonPath("$.items[0].paymentId").value(older.toString()))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
        UUID ride = jdbc.queryForObject("SELECT ride_id FROM fidju.payments WHERE id = ?", UUID.class, older);
        mvc.perform(get("/api/v1/refunds?rideId=" + ride).header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].paymentId").value(older.toString()));
        mvc.perform(get("/api/v1/refunds?status=FAILED").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(jsonPath("$.items", hasSize(0)));
        mvc.perform(get("/api/v1/refunds?to=2000-01-01T00:00:00Z").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(jsonPath("$.items", hasSize(0)));
        for (String bad : List.of("status=AUTRE", "limit=0", "cursor=xx", "rideId=1")) {
            mvc.perform(get("/api/v1/refunds?" + bad).header(HttpHeaders.AUTHORIZATION, token))
                    .andExpect(status().isBadRequest());
        }
    }

    @Test
    void theLogsCarryNoReasonNumberNorWaveData(CapturedOutput output) throws Exception {
        UUID payment = wavePayment();
        waveAnswer = () -> {
            throw new IllegalStateException("corps-brut-wave");
        };

        refund(payment, "PROVIDER", 500).andExpect(status().isCreated());
        mvc.perform(get("/api/v1/refunds").header(HttpHeaders.AUTHORIZATION, bearer("SUPPORT", support)))
                .andExpect(status().isOk());

        assertThat(output.getAll())
                .contains("Accès du support " + support)
                .doesNotContain("Motif-confidentiel", "771234567", "corps-brut-wave", "cos-secrete");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "UPDATE fidju.payment_refunds SET amount_xof = 1",
        "UPDATE fidju.payment_refunds SET reason = 'autre'",
        "DELETE FROM fidju.payment_refunds",
        "UPDATE fidju.payment_refund_journal SET status = 'FAILED'",
        "DELETE FROM fidju.payment_refund_journal"
    })
    void theRunningRoleCannotRewriteARefundNorItsJournal(String sql) {
        assertThatThrownBy(() -> jdbc.update(sql)).as(sql).hasStackTraceContaining("permission denied");
    }

    @Test
    void theDatabaseRefusesMoreThanThePaidAmount() {
        UUID payment = wavePayment();

        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE fidju.payments SET refunded_amount_xof = 500, pending_refund_amount_xof = 500"
                                + " WHERE id = ?",
                        payment))
                .hasMessageContaining("payments_refund_amounts_ck");
    }

    @Test
    void aSucceededOutcomeSettlesTheRefundAsAWaveSuccessDoes() throws Exception {
        UUID payment = wavePayment();
        UUID refund = refundAwaitingSupport(payment);

        outcome(refund, succeeded(), bearer("SUPPORT", support), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(refund.toString()))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.providerReference").value(WAVE_REFERENCE))
                .andExpect(jsonPath("$.failureReason").value(nullValue()))
                .andExpect(jsonPath("$.unconfirmedReason").value(nullValue()))
                .andExpect(jsonPath("$.supportCheckRequiredAt").isString())
                .andExpect(jsonPath("$.outcomeRecordedBy.userId").value(support.toString()))
                .andExpect(jsonPath("$.outcomeRecordedBy.role").value("SUPPORT"))
                .andExpect(jsonPath("$.outcomeComment").value(COMMENT))
                .andExpect(jsonPath("$.completedAt").isString());

        assertThat(state(payment)).isEqualTo("500/0/3");
        assertThat(events.stream(RefundSucceeded.class)).singleElement()
                .extracting(RefundSucceeded::refundId).isEqualTo(refund);
        assertThat(jdbc.queryForObject(
                        "SELECT status || '|' || actor_role || '|' || provider_reference || '|' || outcome_comment"
                                + " || '|' || previous_unconfirmed_reason FROM fidju.payment_refund_journal"
                                + " WHERE actor_user_id = ? AND outcome_comment IS NOT NULL AND refund_id = ?",
                        String.class,
                        support,
                        refund))
                .isEqualTo("SUCCEEDED|SUPPORT|" + WAVE_REFERENCE + "|" + COMMENT + "|PROVIDER_TIMEOUT");
        assertThat(CALLS.get()).isEqualTo(1);
    }

    @Test
    void aFailedOutcomeFreesTheAmountForANewRequest() throws Exception {
        UUID payment = wavePayment();
        UUID refund = refundAwaitingSupport(payment);
        refund(payment, "MANUAL", 500).andExpect(jsonPath("$.code").value("REFUND_PENDING"));

        outcome(refund, failed(), bearer("SUPPORT", support), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.failureReason").value("SUPPORT_REPORTED"))
                .andExpect(jsonPath("$.providerReference").value(nullValue()))
                .andExpect(jsonPath("$.outcomeComment").value(COMMENT));

        assertThat(state(payment)).isEqualTo("0/0/3");
        assertThat(events.stream(RefundSucceeded.class)).isEmpty();
        refund(payment, "MANUAL", 500).andExpect(status().isCreated());
    }

    @Test
    void theOutcomeIsRecordedOnceAndReplayedWithTheSameKey() throws Exception {
        UUID payment = wavePayment();
        UUID refund = refundAwaitingSupport(payment);
        UUID key = UUID.randomUUID();
        String token = bearer("SUPPORT", support);
        outcome(refund, succeeded(), token, key).andExpect(status().isOk());

        outcome(refund, succeeded(), token, key)
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.id").value(refund.toString()))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));
        outcome(refund, failed(), token, key)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        outcome(refund, failed(), token, UUID.randomUUID())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REFUND_OUTCOME_NOT_ALLOWED"));
        outcome(refund, succeeded(), token, null).andExpect(status().isConflict());

        assertThat(state(payment)).isEqualTo("500/0/3");
        assertThat(events.stream(RefundSucceeded.class)).hasSize(1);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.payment_refund_journal WHERE outcome_comment IS NOT NULL",
                        Integer.class))
                .isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT response_body FROM fidju.payment_idempotent_requests", String.class))
                .noneMatch(body -> body.contains("confidentiel") || body.contains(WAVE_REFERENCE));
    }

    @Test
    void twoSimultaneousOutcomesSettleTheRefundOnce() throws Exception {
        UUID payment = wavePayment();
        UUID refund = refundAwaitingSupport(payment);

        CompletableFuture<Integer> first = CompletableFuture.supplyAsync(() -> statusOfOutcome(refund, succeeded()));
        CompletableFuture<Integer> second = CompletableFuture.supplyAsync(() -> statusOfOutcome(refund, failed()));

        assertThat(List.of(first.get(), second.get())).containsExactlyInAnyOrder(200, 409);
        assertThat(state(payment)).isIn("500/0/3", "0/0/3");
    }

    @Test
    void aLateWaveAnswerDoesNotChangeARecordedOutcome() throws Exception {
        UUID payment = wavePayment();
        UUID refund = refundAwaitingSupport(payment);
        outcome(refund, failed(), bearer("SUPPORT", support), null).andExpect(status().isOk());
        waveAnswer = () -> new WaveRefundGateway.Outcome.Succeeded("ref-wave-tardive");

        StoredRefund answered = service.callProvider(store.findById(refund).orElseThrow());

        assertThat(answered.status()).isEqualTo(RefundStatus.FAILED);
        assertThat(answered.providerReference()).isNull();
        assertThat(state(payment)).isEqualTo("0/0/3");
        assertThat(events.stream(RefundSucceeded.class)).isEmpty();
    }

    @Test
    void anOutcomeIsRefusedUnlessTheRefundAwaitsTheSupport() throws Exception {
        String token = bearer("SUPPORT", support);
        UUID manualPayment = wavePayment();
        refund(manualPayment, "MANUAL", 500).andExpect(status().isCreated());
        UUID manual = refundOf(manualPayment);
        UUID unconfirmedPayment = wavePayment();
        waveAnswer = () -> new WaveRefundGateway.Outcome.Unknown(RefundUnconfirmedReason.PROVIDER_TIMEOUT);
        refund(unconfirmedPayment, "PROVIDER", 500).andExpect(status().isCreated());
        UUID stillResent = refundOf(unconfirmedPayment);
        UUID pendingPayment = wavePayment();
        waveAnswer = () -> new WaveRefundGateway.Outcome.Deferred();
        refund(pendingPayment, "PROVIDER", 500).andExpect(status().isCreated());

        for (UUID refused : List.of(manual, stillResent, refundOf(pendingPayment))) {
            outcome(refused, succeeded(), token, null)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("REFUND_OUTCOME_NOT_ALLOWED"));
        }

        assertThat(state(unconfirmedPayment)).isEqualTo("0/500/2");
        assertThat(state(pendingPayment)).isEqualTo("0/500/2");
        assertThat(events.stream(RefundSucceeded.class)).hasSize(1);
    }

    @Test
    void aSuccessWithoutTheWaveReferenceIsRefused() throws Exception {
        UUID payment = wavePayment();
        UUID refund = refundAwaitingSupport(payment);

        for (String body : List.of(
                "{\"outcome\":\"SUCCEEDED\",\"comment\":\"Vu\"}",
                "{\"outcome\":\"SUCCEEDED\",\"comment\":\"Vu\",\"providerReference\":null}")) {
            outcome(refund, body, bearer("SUPPORT", support), null)
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.code").value("REFUND_PROVIDER_REFERENCE_REQUIRED"));
        }

        assertThat(state(payment)).isEqualTo("0/500/2");
        assertThat(refundStatus()).isEqualTo("UNCONFIRMED");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"comment\":\"Vu\"}",
        "{\"outcome\":\"PENDING\",\"comment\":\"Vu\"}",
        "{\"outcome\":\"FAILED\"}",
        "{\"outcome\":\"FAILED\",\"comment\":\"  \"}",
        "{\"outcome\":\"FAILED\",\"comment\":\"Vu\",\"providerReference\":\"ref\"}",
        "{\"outcome\":\"SUCCEEDED\",\"comment\":\"Vu\",\"providerReference\":\"\"}"
    })
    void anInvalidOutcomeBodyIsRefusedBeforeLookingForTheRefund(String body) throws Exception {
        outcome(UUID.randomUUID(), body, bearer("SUPPORT", support), null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void anOutcomeOnAnUnknownRefundIsNotFound() throws Exception {
        String token = bearer("SUPPORT", support);
        outcome(UUID.randomUUID(), failed(), token, null)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        mvc.perform(post("/api/v1/refunds/abc/outcome")
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(failed()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Remboursement inconnu."));
    }

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN", "OPERATOR", "FLEET_MANAGER", "PASSENGER", "DRIVER"})
    void onlyTheSupportRecordsAnOutcome(String role) throws Exception {
        UUID payment = wavePayment();
        UUID refund = refundAwaitingSupport(payment);
        String token = role.equals("DRIVER")
                ? TestTokens.driverOn(TABLET).subject(driver.toString()).bearer()
                : bearer(role, UUID.randomUUID());

        outcome(refund, failed(), token, null).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/refunds/" + refund + "/outcome")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(failed()))
                .andExpect(status().isUnauthorized());

        assertThat(refundStatus()).isEqualTo("UNCONFIRMED");
    }

    @Test
    void theOutcomeLogsCarryNoCommentNorWaveReference(CapturedOutput output) throws Exception {
        UUID refund = refundAwaitingSupport(wavePayment());

        outcome(refund, succeeded(), bearer("SUPPORT", support), UUID.randomUUID()).andExpect(status().isOk());

        assertThat(output.getAll())
                .contains("issue SUCCEEDED notée par le compte " + support)
                .doesNotContain("Commentaire-confidentiel", WAVE_REFERENCE, "Motif-confidentiel", "cos-secrete");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "UPDATE fidju.payment_refunds SET outcome_recorded_by_user_id = gen_random_uuid(),"
                + " outcome_recorded_by_role = 'SUPPORT', outcome_comment = 'x'",
        "UPDATE fidju.payment_refunds SET outcome_comment = 'x'"
    })
    void theDatabaseRefusesAnOutcomeThatWasNotExpected(String sql) throws Exception {
        refund(wavePayment(), "MANUAL", 500).andExpect(status().isCreated());

        assertThatThrownBy(() -> jdbc.update(sql)).as(sql).hasStackTraceContaining("payment_refunds_outcome_ck");
    }

    /** Remboursement « à vérifier » aux renvois épuisés ; les renvois n'étant pas faits, l'heure est posée en base. */
    private UUID refundAwaitingSupport(UUID payment) throws Exception {
        waveAnswer = () -> new WaveRefundGateway.Outcome.Unknown(RefundUnconfirmedReason.PROVIDER_TIMEOUT);
        refund(payment, "PROVIDER", 500).andExpect(jsonPath("$.status").value("UNCONFIRMED"));
        UUID refund = refundOf(payment);
        jdbc.update("UPDATE fidju.payment_refunds SET support_check_required_at = now() WHERE id = ?", refund);
        return refund;
    }

    private UUID refundOf(UUID payment) {
        return jdbc.queryForObject("SELECT id FROM fidju.payment_refunds WHERE payment_id = ?", UUID.class, payment);
    }

    private static String succeeded() {
        return "{\"outcome\":\"SUCCEEDED\",\"comment\":\"" + COMMENT + "\",\"providerReference\":\""
                + WAVE_REFERENCE + "\"}";
    }

    private static String failed() {
        return "{\"outcome\":\"FAILED\",\"comment\":\"" + COMMENT + "\"}";
    }

    private ResultActions outcome(UUID refund, String body, String token, UUID key) throws Exception {
        var request = post("/api/v1/refunds/" + refund + "/outcome")
                .header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
        if (key != null) {
            request.header(KEY, key.toString());
        }
        return mvc.perform(request);
    }

    private int statusOfOutcome(UUID refund, String body) {
        try {
            return outcome(refund, body, bearer("SUPPORT", support), null).andReturn().getResponse().getStatus();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private int statusOfManual(UUID payment) {
        try {
            return refund(payment, "MANUAL", 500).andReturn().getResponse().getStatus();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private ResultActions refund(UUID payment, String mode, long amount) throws Exception {
        return refund(payment, mode, amount, UUID.randomUUID());
    }

    private ResultActions refund(UUID payment, String mode, long amount, UUID key) throws Exception {
        String details = mode.equals("MANUAL") ? ",\"manualDetails\":\"Rendu en espèces\"" : "";
        return send(
                payment,
                "{\"amountXof\":" + amount + ",\"reason\":\"" + REASON + "\",\"mode\":\"" + mode + "\"" + details + "}",
                bearer("SUPPORT", support),
                key);
    }

    private ResultActions send(UUID payment, String body, String token, UUID key) throws Exception {
        var request = post("/api/v1/payments/" + payment + "/refunds")
                .header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
        if (key != null) {
            request.header(KEY, key.toString());
        }
        return mvc.perform(request);
    }

    private static String bearer(String role, UUID subject) {
        return TestTokens.tokenFor(role).subject(subject.toString()).bearer();
    }

    /** « remboursé/réservé/révision » du paiement. */
    private String state(UUID payment) {
        return jdbc.queryForObject(
                "SELECT refunded_amount_xof || '/' || pending_refund_amount_xof || '/' || revision"
                        + " FROM fidju.payments WHERE id = ?",
                String.class,
                payment);
    }

    private int refunds() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.payment_refunds", Integer.class);
    }

    private String refundStatus() {
        return jdbc.queryForObject("SELECT status FROM fidju.payment_refunds", String.class);
    }

    /** Paiement Wave en ligne réussi de 500 XOF d'une nouvelle course payée. */
    private UUID wavePayment() {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.payments (id, ride_id, shift_id, method, channel, status, revision, amount_xof,"
                        + " announced_price_xof, amount_due_xof, created_at, completed_at, provider_reference)"
                        + " VALUES (?, ?, ?, 'WAVE', 'ONLINE_CHECKOUT', 'SUCCEEDED', 1, 500, 500, 500, now(), now(), ?)",
                id,
                insertRide("PAYEE"),
                shift,
                "cos-secrete-" + id);
        return id;
    }

    /** Course du paiement, marquée payée par lui ; rend son identifiant. */
    private UUID paidBy(UUID payment) {
        UUID ride = jdbc.queryForObject("SELECT ride_id FROM fidju.payments WHERE id = ?", UUID.class, payment);
        jdbc.update(
                "UPDATE fidju.rides SET final_price_xof = 500, paid_at = now(), payment_status = 'SUCCEEDED',"
                        + " last_payment_id = ? WHERE id = ?",
                payment,
                ride);
        return ride;
    }

    private void passengerReadsRefunded(UUID ride, int refundedXof, int revision) throws Exception {
        mvc.perform(get("/api/v1/rides/" + ride).header(HttpHeaders.AUTHORIZATION, bearer("PASSENGER", passenger)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.refundedAmountXof").value(refundedXof))
                .andExpect(jsonPath("$.revision").value(revision));
    }

    /** Course de l'app du passager, prix annoncé 500 XOF. */
    private UUID insertRide(String status) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, price_estimate_id, passenger_id, created_at, started_at) VALUES (?, 'APP',"
                        + " ?, 1, 1, ?, ?, ?, ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'WAVE', ?, ?, now(),"
                        + " now())",
                id,
                status,
                driver,
                VEHICLE,
                shift,
                fare,
                UUID.randomUUID(),
                passenger);
        return id;
    }
}
