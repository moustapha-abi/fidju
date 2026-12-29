package sn.fidju.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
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
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;
import sn.fidju.notification.RecordingSmsGateway;

/**
 * Envoi du reçu par SMS de bout en bout (L1-PAY-04, partie 2) : route, envoi automatique, écouteurs dans leur fil,
 * PostgreSQL (Testcontainers), politique de recette (liste fermée) et passerelle de test.
 *
 * <p><strong>Données de test fictives</strong> : numéros, identifiants, montants, texte du SMS et limite inventés ;
 * ni le texte ni la limite ne sont décidés.
 */
@SpringBootTest(
        properties = {
            "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
            "fidju.notification.sms.provider=reel-de-test",
            "fidju.notification.sms.allowed-numbers=+221770000811,+221770000812",
            "fidju.notification.sms.daily-cap=1000",
            "fidju.notification.sms.receipt.text-cash=Essai {receiptNumber} {amountXof}",
            "fidju.payment.receipt-sms.max-requests-per-ride=2"
        })
@AutoConfigureMockMvc
@Import({
    TestDatabaseConfiguration.class,
    TestJwtDecoderConfiguration.class,
    RecordingSmsGateway.Config.class
})
@ExtendWith(OutputCaptureExtension.class)
class PaymentReceiptSmsApiIntegrationTests {

    private static final Duration WAIT = Duration.ofSeconds(20);
    private static final UUID VEHICLE = UUID.randomUUID();
    private static final UUID TABLET = UUID.randomUUID();
    private static final String PASSENGER_PHONE = "+221770000811";
    private static final String CUSTOMER_PHONE = "+221770000812";
    private static final String UNLISTED = "+221770000899";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private RecordingSmsGateway sms;

    private UUID driver;
    private UUID shift;
    private UUID passenger;

    @BeforeEach
    void oneDriverOnShift() {
        emptyTables();
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
        jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status,"
                + " created_at) VALUES (?, 'ZG-951', 'Modèle fictif', 3, 1000, 'ACTIVE', now())", VEHICLE);
        TestTablets.insert(jdbc, TABLET, VEHICLE);
        TestTablets.ensureRoleTablet(jdbc);
        driver = UUID.randomUUID();
        passenger = UUID.randomUUID();
        shift = UUID.randomUUID();
        jdbc.update("INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                + " VALUES (?, ?, ?, 'OPEN', '2026-12-28T06:00:00Z', 1000)", shift, driver, VEHICLE);
        jdbc.update(
                "INSERT INTO fidju.users (id, phone_number, roles, enabled, created_at, created_by_id, updated_at,"
                        + " updated_by_id) VALUES (?, ?, ARRAY['PASSENGER']::varchar(20)[], true, now(), ?, now(), ?)",
                passenger, PASSENGER_PHONE, passenger, passenger);
        sms.reset();
    }

    @AfterEach
    void leaveNothing() {
        awaitListeners();
        emptyTables();
        TestDatabase.owner().update("DELETE FROM fidju.users WHERE id = ?", passenger);
    }

    private void emptyTables() {
        jdbc.update("DELETE FROM fidju.receipt_sms_notifications");
        jdbc.update("DELETE FROM fidju.payment_idempotent_requests");
        jdbc.update("DELETE FROM fidju.payments");
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        jdbc.update("DELETE FROM fidju.ride_idempotent_requests");
    }

    @Test
    void theRouteRequiresAToken() throws Exception {
        mvc.perform(post(path(UUID.randomUUID())).header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"DRIVER", "FLEET_MANAGER", "ADMIN", "TABLET"})
    void rolesOutsideTheContractAreRefused(String role) throws Exception {
        String token = role.equals("DRIVER") ? driverToken() : bearer(role);

        send(UUID.randomUUID(), token, UUID.randomUUID())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    /** Le périmètre passe avant tout statut : un autre passager ne distingue ni course non payée ni numéro inconnu. */
    @Test
    void anotherPassengerAndAnUnknownRideGetNotFound() throws Exception {
        String other = TestTokens.tokenFor("PASSENGER").subject(UUID.randomUUID().toString()).bearer();
        UUID paid = paidAppRide();
        assertNotFoundAndNothingRecorded(paid, other);
        assertNotFoundAndNothingRecorded(UUID.randomUUID(), other);

        // Course de l'app non payée : 404, pas 409.
        assertNotFoundAndNothingRecorded(appRide(), other);

        // Course payée dont le compte est désactivé : 404, pas 422.
        jdbc.update("UPDATE fidju.users SET enabled = false WHERE id = ?", passenger);
        assertNotFoundAndNothingRecorded(paid, other);

        // Course payée saisie par l'opérateur : 404 pour tout jeton PASSENGER.
        UUID operator = operatorRide(CUSTOMER_PHONE);
        jdbc.update(
                "UPDATE fidju.rides SET status = 'PAYEE', final_price_xof = amount_due_xof, paid_at = now()"
                        + " WHERE id = ?",
                operator);
        assertNotFoundAndNothingRecorded(operator, other);
        assertNotFoundAndNothingRecorded(operator, bearer("PASSENGER"));
    }

    private void assertNotFoundAndNothingRecorded(UUID ride, String authorization) throws Exception {
        send(ride, authorization, UUID.randomUUID())
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        assertThat(dispatches(ride)).isZero();
    }

    @Test
    void theIdempotencyKeyIsRequired() throws Exception {
        mvc.perform(post(path(UUID.randomUUID())).header(HttpHeaders.AUTHORIZATION, passengerToken()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_MISSING"));
    }

    @Test
    void anUnpaidRideIsRefused() throws Exception {
        send(appRide(), passengerToken(), UUID.randomUUID())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RIDE_NOT_PAID"));
    }

    @Test
    void aRideWithoutNumberIsRefused() throws Exception {
        UUID ride = paidAppRide();
        jdbc.update("UPDATE fidju.users SET enabled = false WHERE id = ?", passenger);

        send(ride, bearer("SUPPORT"), UUID.randomUUID())
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("RECEIPT_RECIPIENT_UNKNOWN"));
        assertThat(dispatches(ride)).isZero();
    }

    /** Course de l'app : rien sans demande ; la demande envoie au numéro du compte, sans numéro dans les journaux. */
    @Test
    void anAppRideSendsOnlyOnRequest(CapturedOutput output) throws Exception {
        UUID ride = paidAppRide();
        awaitListeners();
        assertThat(sms.sent()).isEmpty();
        assertThat(dispatches(ride)).isZero();

        send(ride, passengerToken(), UUID.randomUUID())
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.smsRequested").value(true))
                .andExpect(jsonPath("$.recipientPhoneMasked").value("+221 77 *** ** 11"));

        awaitListeners();
        assertThat(sms.sent()).hasSize(1);
        assertThat(sms.sent().get(0).recipient()).isEqualTo(PASSENGER_PHONE);
        assertThat(sms.sent().get(0).text()).isEqualTo("Essai " + ride + " 500");
        assertThat(output.getAll()).doesNotContain("770000811").doesNotContain("Essai " + ride);
    }

    @Test
    void theSameKeyReplaysWithoutASecondSms() throws Exception {
        UUID ride = paidAppRide();
        UUID key = UUID.randomUUID();

        send(ride, passengerToken(), key).andExpect(status().isAccepted());
        send(ride, passengerToken(), key)
                .andExpect(status().isAccepted())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.recipientPhoneMasked").value("+221 77 *** ** 11"));
        send(paidAppRide(), passengerToken(), key)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));

        awaitListeners();
        assertThat(sms.sent()).hasSize(1);
        assertThat(dispatches(ride)).isEqualTo(1);
    }

    /** Limite de la course, tous appelants confondus ; le refus n'est pas mémorisé avec la clé. */
    @Test
    void theLimitOfTheRideIsEnforced() throws Exception {
        UUID ride = paidAppRide();
        send(ride, passengerToken(), UUID.randomUUID()).andExpect(status().isAccepted());
        send(ride, bearer("OPERATOR"), UUID.randomUUID()).andExpect(status().isAccepted());
        UUID key = UUID.randomUUID();

        for (int attempt = 0; attempt < 2; attempt++) {
            send(ride, passengerToken(), key)
                    .andExpect(status().isTooManyRequests())
                    .andExpect(jsonPath("$.code").value("RATE_LIMITED"))
                    .andExpect(header().doesNotExist("Idempotent-Replayed"));
        }

        awaitListeners();
        assertThat(sms.sent()).hasSize(2);
        assertThat(dispatches(ride)).isEqualTo(2);
    }

    @Test
    void anOperatorRideSendsItsReceiptOnceAtPaymentAndCanBeResent(CapturedOutput output) throws Exception {
        UUID ride = operatorRide(CUSTOMER_PHONE);
        payCash(ride);

        await().atMost(WAIT).untilAsserted(() -> assertThat(sms.sent()).hasSize(1));
        awaitListeners();
        assertThat(sms.sent().get(0).recipient()).isEqualTo(CUSTOMER_PHONE);
        assertThat(dispatches(ride)).isEqualTo(1);

        // L'envoi automatique n'est pas compté : deux renvois restent possibles.
        send(ride, bearer("OPERATOR"), UUID.randomUUID()).andExpect(status().isAccepted());
        send(ride, bearer("SUPPORT"), UUID.randomUUID()).andExpect(status().isAccepted());
        awaitListeners();
        assertThat(sms.sent()).hasSize(3);
        assertThat(output.getAll()).doesNotContain("770000812");
    }

    @Test
    void aReplayedPaymentEventSendsNoSecondAutomaticSms(
            @Autowired PaymentReceiptSmsService service) throws Exception {
        UUID ride = operatorRide(CUSTOMER_PHONE);
        payCash(ride);
        await().atMost(WAIT).untilAsserted(() -> assertThat(sms.sent()).hasSize(1));

        service.requestAutomatic(ride);

        awaitListeners();
        assertThat(sms.sent()).hasSize(1);
        assertThat(dispatches(ride)).isEqualTo(1);
    }

    @Test
    void aNumberOutsideTheClosedListReceivesNothing(CapturedOutput output) throws Exception {
        UUID ride = paidAppRide();
        jdbc.update("UPDATE fidju.users SET phone_number = ? WHERE id = ?", UNLISTED, passenger);

        send(ride, passengerToken(), UUID.randomUUID()).andExpect(status().isAccepted());

        awaitListeners();
        assertThat(sms.sent()).isEmpty();
        assertThat(output.getAll()).doesNotContain("770000899");
    }

    @Test
    void theApplicationRoleCannotRewriteTheRequests() {
        for (String privilege : new String[] {"UPDATE", "DELETE", "TRUNCATE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju_app', 'fidju.payment_receipt_sms_dispatches', ?)",
                            Boolean.class,
                            privilege))
                    .as(privilege)
                    .isFalse();
        }
    }

    // ---------------------------------------------------------------- outils

    private void awaitListeners() {
        await().atMost(WAIT).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.event_publication p WHERE p.completion_date IS NULL AND EXISTS"
                                + " (SELECT 1 FROM fidju.rides r WHERE p.serialized_event LIKE '%' || r.id::text || '%')",
                        Integer.class))
                .isZero());
    }

    private int dispatches(UUID ride) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM fidju.payment_receipt_sms_dispatches WHERE ride_id = ?", Integer.class, ride);
    }

    private UUID fare() {
        return jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
    }

    /** Course {@code PAYEE} de l'app, sans événement. */
    private UUID paidAppRide() {
        UUID id = appRide();
        jdbc.update(
                "UPDATE fidju.rides SET status = 'PAYEE', final_price_xof = amount_due_xof, paid_at = now()"
                        + " WHERE id = ?",
                id);
        return id;
    }

    private UUID appRide() {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, price_estimate_id, passenger_id, created_at, started_at)"
                        + " VALUES (?, 'APP', 'TERMINEE', 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH', ?, ?,"
                        + " now(), now())",
                id,
                driver,
                VEHICLE,
                shift,
                fare(),
                UUID.randomUUID(),
                passenger);
        return id;
    }

    /** Course {@code TERMINEE} saisie par l'opérateur, numéro du client fictif. */
    private UUID operatorRide(String phone) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, customer_phone, customer_name, customer_language, price_estimate_id,"
                        + " created_at, started_at) VALUES (?, 'OPERATEUR', 'TERMINEE', 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH', ?,"
                        + " 'Client Fictif', 'fr', ?, now(), now())",
                id,
                driver,
                VEHICLE,
                shift,
                fare(),
                phone,
                UUID.randomUUID());
        return id;
    }

    private void payCash(UUID ride) throws Exception {
        mvc.perform(post("/api/v1/payments/cash")
                        .header(HttpHeaders.AUTHORIZATION, driverToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rideId\":\"" + ride + "\",\"amountXof\":500}"))
                .andExpect(status().isCreated());
    }

    private static String path(UUID ride) {
        return "/api/v1/rides/" + ride + "/receipt/sms";
    }

    private ResultActions send(UUID ride, String authorization, UUID key) throws Exception {
        return mvc.perform(post(path(ride))
                .header(HttpHeaders.AUTHORIZATION, authorization)
                .header("Idempotency-Key", key.toString()));
    }

    private String driverToken() {
        return TestTokens.driverOn(TABLET).subject(driver.toString()).bearer();
    }

    private String passengerToken() {
        return TestTokens.tokenFor("PASSENGER").subject(passenger.toString()).bearer();
    }

    private static String bearer(String role) {
        return TestTokens.tokenFor(role).subject(UUID.randomUUID().toString()).bearer();
    }
}
