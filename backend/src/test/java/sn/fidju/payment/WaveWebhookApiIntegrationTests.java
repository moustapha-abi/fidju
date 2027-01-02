package sn.fidju.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mockingDetails;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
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
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;
import sn.fidju.shared.RealtimeMessage;

/**
 * {@code receiveWaveWebhook} de bout en bout (L1-PAY-02) : sécurité réelle, vraie base PostgreSQL (Testcontainers), faux
 * fournisseur pour la session et notifications signées avec un secret fictif.
 */
@SpringBootTest(
        properties = {
            "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
            "fidju.payment.wave.checkout.provider=fake",
            "fidju.payment.wave.webhook.secret=" + WaveWebhookApiIntegrationTests.SECRET
        })
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
class WaveWebhookApiIntegrationTests {

    static final String SECRET = "secret-fictif-de-test";

    private static final String KEY = "Idempotency-Key";
    private static final String PATH = "/api/v1/payments/mobile-money";
    private static final String WEBHOOK = "/api/v1/payments/webhooks/wave";
    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-000000000be9");
    private static final UUID TABLET = UUID.fromString("0190d0a0-0000-7000-8000-000000000bf9");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoSpyBean
    private SimpMessagingTemplate broker;

    @Autowired
    private ObjectMapper json;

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
                + " status, created_at) VALUES (?, 'ZG-966', '66', 'Modèle fictif', 3, 1000, 'ACTIVE', now())",
                VEHICLE);
        TestTablets.insert(jdbc, TABLET, VEHICLE);
        passenger = UUID.randomUUID();
        driver = UUID.randomUUID();
        shift = UUID.randomUUID();
        jdbc.update("INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                + " VALUES (?, ?, ?, 'OPEN', '2026-12-28T06:00:00Z', 1000)", shift, driver, VEHICLE);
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
        jdbc.update("DELETE FROM fidju.payment_idempotent_requests");
        jdbc.update("DELETE FROM fidju.payments");
        jdbc.update("DELETE FROM fidju.payment_wave_webhook_events");
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
    }

    @Test
    void aSignedSuccessPaysTheRideOnceHoweverOftenItIsReceived() throws Exception {
        UUID ride = pendingRide();
        String body = success("EV_" + ride, ride, "500", "XOF");

        deliver(body).andExpect(status().isOk())
                .andExpect(jsonPath("$.received").value(true))
                .andExpect(jsonPath("$.duplicate").value(false));
        deliver(body).andExpect(status().isOk()).andExpect(jsonPath("$.duplicate").value(true));

        assertThat(paymentsOf(ride)).containsExactly("WAVE:SUCCEEDED:2:false");
        assertThat(jdbc.queryForObject(
                        "SELECT status = 'PAYEE' AND payment_status = 'SUCCEEDED' AND final_price_xof = 500"
                                + " FROM fidju.rides WHERE id = ?",
                        Boolean.class,
                        ride))
                .isTrue();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.ride_events WHERE ride_id = ? AND to_status = 'PAYEE'",
                        Integer.class,
                        ride))
                .isEqualTo(1);
        mvc.perform(get("/api/v1/rides/" + ride).header(HttpHeaders.AUTHORIZATION, bearer(passenger)))
                .andExpect(jsonPath("$.status").value("PAYEE"));
    }

    @Test
    void twoSimultaneousDeliveriesOfTheSameEventPayTheRideOnce() throws Exception {
        UUID ride = pendingRide();
        String body = success("EV_" + ride, ride, "500", "XOF");
        clearInvocations(broker);
        ExecutorService deliveries = Executors.newFixedThreadPool(2);
        // La course est retenue par une autre transaction : la première livraison attend sur elle, la seconde sur
        // l'identifiant d'événement de la première. Les deux sont alors en cours en même temps.
        try (Connection lock = sn.fidju.TestDatabase.owner().getDataSource().getConnection()) {
            lock.setAutoCommit(false);
            try (PreparedStatement statement =
                    lock.prepareStatement("SELECT id FROM fidju.rides WHERE id = ? FOR UPDATE")) {
                statement.setObject(1, ride);
                statement.execute();
            }
            Future<String> first = deliveries.submit(() -> acknowledgement(body));
            Future<String> second = deliveries.submit(() -> acknowledgement(body));
            await().atMost(Duration.ofSeconds(10))
                    .until(() -> sn.fidju.TestDatabase.owner()
                                    .queryForObject(
                                            "SELECT count(DISTINCT pid) FROM pg_locks WHERE NOT granted",
                                            Integer.class)
                            >= 2);
            lock.rollback();

            assertThat(List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(
                            "{\"received\":true,\"duplicate\":false}", "{\"received\":true,\"duplicate\":true}");
        } finally {
            deliveries.shutdownNow();
        }

        assertThat(paymentsOf(ride)).containsExactly("WAVE:SUCCEEDED:2:false");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.ride_events WHERE ride_id = ? AND to_status = 'PAYEE'",
                        Integer.class,
                        ride))
                .isEqualTo(1);
        // Un message PAYMENT_RECEIVED, envoyé sous plusieurs vues avec le même identifiant.
        assertThat(mockingDetails(broker).getInvocations().stream()
                        .flatMap(invocation -> Arrays.stream(invocation.getArguments()))
                        .filter(RealtimeMessage.class::isInstance)
                        .map(RealtimeMessage.class::cast)
                        .filter(message -> message.type().equals("PAYMENT_RECEIVED"))
                        .map(RealtimeMessage::messageId)
                        .distinct())
                .hasSize(1);
    }

    private String acknowledgement(String body) throws Exception {
        return deliver(body).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    @Test
    void aMissingWrongOrOldSignatureProcessesNothing() throws Exception {
        UUID ride = pendingRide();
        String body = success("EV_" + ride, ride, "500", "XOF");

        for (String header : new String[] {
            null, sign(body, "autre-secret", Instant.now()), sign(body, SECRET, Instant.now().minusSeconds(600))
        }) {
            var request = post(WEBHOOK).contentType(MediaType.APPLICATION_JSON).content(body);
            if (header != null) {
                request.header("Wave-Signature", header);
            }
            mvc.perform(request)
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("WEBHOOK_SIGNATURE_INVALID"));
        }

        assertThat(paymentsOf(ride)).containsExactly("WAVE:PENDING:1:false");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.payment_wave_webhook_events", Integer.class))
                .isZero();
    }

    @Test
    void aSignedDeliveryCarryingATokenIsForbiddenAndProcessesNothing() throws Exception {
        UUID ride = pendingRide();
        String body = success("EV_" + ride, ride, "500", "XOF");

        mvc.perform(post(WEBHOOK)
                        .header(HttpHeaders.AUTHORIZATION, bearer(passenger))
                        .header("Wave-Signature", sign(body, SECRET, Instant.now()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden());

        assertThat(paymentsOf(ride)).containsExactly("WAVE:PENDING:1:false");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.payment_wave_webhook_events", Integer.class))
                .isZero();
    }

    @Test
    void aSignedUnreadableBodyIsRefused() throws Exception {
        deliver("pas du json")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("WEBHOOK_PAYLOAD_INVALID"));
    }

    @ParameterizedTest
    @CsvSource({"400, XOF", "600, XOF", "500, EUR"})
    void anotherAmountOrCurrencyNeverPaysTheRide(String amount, String currency) throws Exception {
        UUID ride = pendingRide();

        deliver(success("EV_" + ride, ride, amount, currency)).andExpect(status().isOk());

        assertThat(paymentsOf(ride)).containsExactly("WAVE:PENDING:1:true");
        assertThat(rideStatus(ride)).isEqualTo("TERMINEE");
        assertThat(outcome("EV_" + ride)).isEqualTo("AMOUNT_MISMATCH");
    }

    @Test
    void aSuccessAfterCashIsKeptForReconciliationAndLeavesTheRideAsIs() throws Exception {
        UUID ride = pendingRide();
        mvc.perform(post("/api/v1/payments/cash")
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.driverOn(TABLET).subject(driver.toString()).bearer())
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rideId\":\"" + ride + "\",\"amountXof\":500}"))
                .andExpect(status().isCreated());
        long revision = rideRevision(ride);

        deliver(success("EV_" + ride, ride, "500", "XOF")).andExpect(status().isOk());

        assertThat(paymentsOf(ride)).containsExactly("WAVE:SUCCEEDED:3:true", "CASH:SUCCEEDED:1:false");
        assertThat(rideRevision(ride)).isEqualTo(revision);
        assertThat(outcome("EV_" + ride)).isEqualTo("LATE_SUCCESS");
    }

    @Test
    void aSuccessOfAnExpiredSessionPaysTheRideAndCancelsItsReplacement() throws Exception {
        UUID ride = pendingRide();
        String first = reference(ride);
        jdbc.update("UPDATE fidju.payments SET expires_at = now() - interval '1 minute' WHERE ride_id = ?", ride);
        initiate(ride, UUID.randomUUID()).andExpect(status().isCreated());

        deliver(successOf("EV_" + ride, first, "500", "XOF")).andExpect(status().isOk());

        assertThat(paymentsOf(ride)).containsExactly("WAVE:SUCCEEDED:3:true", "WAVE:CANCELLED:2:false");
        assertThat(rideStatus(ride)).isEqualTo("PAYEE");
    }

    @Test
    void aFailureLeavesTheRideUnpaidAndALaterSuccessIsStillKept() throws Exception {
        UUID ride = pendingRide();

        deliver("{\"id\":\"EV_F" + ride + "\",\"type\":\"checkout.session.payment_failed\",\"data\":{\"id\":\""
                        + reference(ride) + "\",\"last_payment_error\":{\"code\":\"insufficient-funds\"}}}")
                .andExpect(status().isOk());

        assertThat(paymentsOf(ride)).containsExactly("WAVE:FAILED:2:false");
        assertThat(jdbc.queryForObject(
                        "SELECT status = 'TERMINEE' AND payment_status = 'FAILED' FROM fidju.rides WHERE id = ?",
                        Boolean.class,
                        ride))
                .isTrue();
        mvc.perform(get("/api/v1/rides/" + ride + "/payments")
                        .header(HttpHeaders.AUTHORIZATION, bearer(passenger)))
                .andExpect(jsonPath("$.items[0].failureReason").value("PROVIDER_DECLINED"));

        deliver(success("EV_S" + ride, ride, "500", "XOF")).andExpect(status().isOk());

        assertThat(paymentsOf(ride)).containsExactly("WAVE:SUCCEEDED:3:true");
        assertThat(jdbc.queryForObject(
                        "SELECT failure_reason FROM fidju.payments WHERE ride_id = ?", String.class, ride))
                .isNull();
        assertThat(rideStatus(ride)).isEqualTo("PAYEE");
    }

    @ParameterizedTest
    @CsvSource({
        "insufficient-funds, PROVIDER_DECLINED",
        "blocked-account, PROVIDER_DECLINED",
        "payment-failure, PROVIDER_ERROR",
        "code-inconnu-fictif, PROVIDER_ERROR",
        ", PROVIDER_ERROR"
    })
    void onlyTheNormalisedCauseOfAFailureIsKeptServedAndLoggedAndAReplayChangesNothing(
            String code, String reason, CapturedOutput output) throws Exception {
        UUID ride = pendingRide();
        String event = "EV_F" + ride;
        String body = failure(event, ride, code);
        clearInvocations(broker);

        deliver(body).andExpect(status().isOk()).andExpect(jsonPath("$.duplicate").value(false));
        // Rejeu du même événement, avec un autre code : ignoré.
        deliver(failure(event, ride, "payment-failure".equals(code) ? "insufficient-funds" : "payment-failure"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.duplicate").value(true));

        assertThat(paymentsOf(ride)).containsExactly("WAVE:FAILED:2:false");
        assertThat(jdbc.queryForObject(
                        "SELECT failure_reason FROM fidju.payments WHERE ride_id = ?", String.class, ride))
                .isEqualTo(reason);
        mvc.perform(get("/api/v1/rides/" + ride + "/payments")
                        .header(HttpHeaders.AUTHORIZATION, bearer(passenger)))
                .andExpect(jsonPath("$.items[0].failureReason").value(reason));
        await().atMost(Duration.ofSeconds(20))
                .untilAsserted(() -> assertThat(sentMessages()).contains("\"failureReason\":\"" + reason + "\""));
        assertThat(output.getAll()).contains("Notification Wave reçue");
        if (code != null) {
            assertThat(jdbc.queryForList(
                            "SELECT p::text FROM fidju.payments p UNION ALL"
                                    + " SELECT e::text FROM fidju.payment_wave_webhook_events e",
                            String.class))
                    .noneMatch(row -> row.contains(code));
            assertThat(sentMessages()).doesNotContain(code);
            assertThat(output.getAll()).doesNotContain(code);
        }
    }

    /** Contenu ({@code data}) des messages envoyés, en JSON : leur {@code toString} le masque. */
    private String sentMessages() {
        return mockingDetails(broker).getInvocations().stream()
                .flatMap(invocation -> Arrays.stream(invocation.getArguments()))
                .filter(RealtimeMessage.class::isInstance)
                .map(message -> json(((RealtimeMessage) message).data()))
                .collect(Collectors.joining("\n"));
    }

    private String json(Object data) {
        try {
            return json.writeValueAsString(data);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private String failure(String event, UUID ride, String code) {
        String error = code == null ? "" : ",\"last_payment_error\":{\"code\":\"" + code + "\"}";
        return "{\"id\":\"" + event + "\",\"type\":\"checkout.session.payment_failed\",\"data\":{\"id\":\""
                + reference(ride) + "\"" + error + "}}";
    }

    @Test
    void anUnknownSessionOrTypeIsAcknowledgedWithoutEffect() throws Exception {
        deliver(successOf("EV_inconnu", "cos-inconnu", "500", "XOF")).andExpect(status().isOk());
        deliver("{\"id\":\"EV_test\",\"type\":\"test.test_event\"}").andExpect(status().isOk());

        assertThat(outcome("EV_inconnu")).isEqualTo("UNKNOWN_SESSION");
        assertThat(outcome("EV_test")).isEqualTo("IGNORED");
    }

    private UUID pendingRide() throws Exception {
        UUID ride = insertRide("TERMINEE", 0);
        initiate(ride, UUID.randomUUID()).andExpect(status().isCreated());
        return ride;
    }

    private String success(String event, UUID ride, String amount, String currency) {
        return successOf(event, reference(ride), amount, currency);
    }

    private static String successOf(String event, String session, String amount, String currency) {
        return "{\"id\":\"" + event + "\",\"type\":\"checkout.session.completed\",\"data\":{\"id\":\"" + session
                + "\",\"amount\":\"" + amount + "\",\"currency\":\"" + currency
                + "\",\"payment_status\":\"succeeded\",\"transaction_id\":\"T_fictif\"}}";
    }

    private ResultActions deliver(String body) throws Exception {
        return mvc.perform(post(WEBHOOK)
                .header("Wave-Signature", sign(body, SECRET, Instant.now()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private static String sign(String body, String secret, Instant at) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String timestamp = Long.toString(at.getEpochSecond());
            return "t=" + timestamp + ",v1="
                    + HexFormat.of().formatHex(mac.doFinal((timestamp + body).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private String reference(UUID ride) {
        return jdbc.queryForObject(
                "SELECT provider_reference FROM fidju.payments WHERE ride_id = ? ORDER BY created_at, id LIMIT 1",
                String.class,
                ride);
    }

    /** {@code moyen:statut:révision:à rapprocher}, par ordre de création. */
    private java.util.List<String> paymentsOf(UUID ride) {
        return jdbc.queryForList(
                "SELECT method || ':' || status || ':' || revision || ':' ||"
                        + " (reconciliation_required_at IS NOT NULL) FROM fidju.payments"
                        + " WHERE ride_id = ? ORDER BY created_at, id",
                String.class,
                ride);
    }

    private String rideStatus(UUID ride) {
        return jdbc.queryForObject("SELECT status FROM fidju.rides WHERE id = ?", String.class, ride);
    }

    private long rideRevision(UUID ride) {
        return jdbc.queryForObject("SELECT revision FROM fidju.rides WHERE id = ?", Long.class, ride);
    }

    private String outcome(String event) {
        return jdbc.queryForObject(
                "SELECT outcome FROM fidju.payment_wave_webhook_events WHERE event_id = ?", String.class, event);
    }

    private ResultActions initiate(UUID ride, UUID key) throws Exception {
        return mvc.perform(request(ride, "WAVE", key, bearer(passenger)));
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request(
            UUID ride, String provider, UUID key, String token) {
        return post(PATH)
                .header(HttpHeaders.AUTHORIZATION, token)
                .header(KEY, key.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"rideId\":\"" + ride + "\",\"provider\":\"" + provider + "\"}");
    }

    private static String bearer(UUID subject) {
        return TestTokens.tokenFor("PASSENGER").subject(subject.toString()).bearer();
    }

    private int payments(UUID ride) {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.payments WHERE ride_id = ?", Integer.class, ride);
    }

    /** Course de l'app du passager, prix annoncé 500 XOF, mode prévu Wave. */
    private UUID insertRide(String status, long discount) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, price_estimate_id, passenger_id, created_at, started_at) VALUES (?, 'APP',"
                        + " ?, 1, 1, ?, ?, ?, ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, ?, ?, 'WAVE', ?, ?, now(),"
                        + " now())",
                id,
                status,
                driver,
                VEHICLE,
                shift,
                fare,
                discount,
                500 - discount,
                UUID.randomUUID(),
                passenger);
        return id;
    }
}
