package sn.fidju.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.notNullValue;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.time.Duration;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;
import sn.fidju.ride.RideStatusChanged;
import sn.fidju.shared.WaveQrPaymentSetting;

/**
 * Réglage « paiement Wave par QR fixe actif » (ADR 0089, issue #634) sur {@code declareWaveQrPayment}, de bout en bout :
 * contrôleur, sécurité, idempotence, service du module Paiement et vraie base PostgreSQL (Testcontainers).
 *
 * <p>Le réglage n'est pas fixé ici : le contexte ne porte aucune valeur, donc le réglage est **à sa valeur par défaut,
 * inactif** ({@code WaveQrPaymentSetting} réel, espionné pour simuler une activation ou une coupure entre deux requêtes
 * d'un même test). Les tests de la déclaration réussie, réglage actif, sont dans {@code
 * WaveQrPaymentApiIntegrationTests}.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0, numéro de test
 * ({@code +22170000000x}), nom inventé qui ne désigne personne.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@RecordApplicationEvents
class WaveQrPaymentSettingApiIntegrationTests {

    private static final String KEY = "Idempotency-Key";
    private static final String DECLARED_AT = "2026-12-06T08:59:59.123Z";
    private static final Duration DELIVERY_WAIT = Duration.ofSeconds(20);

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000007e1");
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000007f1");
    private static final String PHONE = "+221700000008";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationEvents events;

    @MockitoSpyBean
    private WaveQrPaymentSetting setting;

    private UUID driverA;
    private UUID shiftA;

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
        insertVehicle(V1, "ZG-811", "9");
        TestTablets.insert(jdbc, T1, V1);
        TestTablets.ensureRoleTablet(jdbc);
        driverA = UUID.randomUUID();
        shiftA = insertOpenShift(driverA, V1);
    }

    @AfterEach
    void leaveNoRideNorPayment() {
        await().atMost(DELIVERY_WAIT).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.event_publication p WHERE EXISTS (SELECT 1 FROM fidju.rides r"
                                + " WHERE p.serialized_event LIKE '%' || r.id::text || '%')",
                        Integer.class))
                .isZero());
        emptyTables();
    }

    private void emptyTables() {
        jdbc.update("DELETE FROM fidju.payment_idempotent_requests");
        jdbc.update("DELETE FROM fidju.payments");
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        jdbc.update("DELETE FROM fidju.ride_idempotent_requests");
    }

    // ---------------------------------------------------------------- réglage absent : inactif

    @Test
    void theSettingIsInactiveWhenNothingSetsIt() {
        assertThat(new WaveQrPaymentSetting(null).isEnabled()).isFalse();
        assertThat(setting.isEnabled()).isFalse();
    }

    @Test
    void anInactiveSettingRefusesTheDeclarationAndWritesNothing() throws Exception {
        UUID ride = insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0, "CASH");

        expectProblem(declare(ride, UUID.randomUUID(), body(500)), 422, "PAYMENT_PROVIDER_NOT_AVAILABLE");

        assertUnpaid(ride);
        // Aucun message de course : ni transition, ni paiement.
        assertThat(events.stream(RideStatusChanged.class).count()).isZero();
        // Seul le refus est mémorisé avec la clé d'idempotence.
        assertThat(storedResponseCount()).isEqualTo(1);
    }

    @ParameterizedTest(name = "course {0}")
    @ValueSource(strings = {"APP", "OPERATEUR", "HELEE"})
    void theRefusalDoesNotDependOnTheOriginOfTheRide(String origin) throws Exception {
        UUID ride = insertRide(origin, "TERMINEE", driverA, V1, shiftA, 0, "CASH");

        expectProblem(declare(ride, UUID.randomUUID(), body(500)), 422, "PAYMENT_PROVIDER_NOT_AVAILABLE");

        assertUnpaid(ride);
    }

    // ---------------------------------------------------------------- ordre des contrôles

    @Test
    void theSettingIsCheckedAfterAlreadyPaidAndAfterTheStatus() throws Exception {
        UUID paid = insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0, "CASH");
        cashPay(paid).andExpect(status().isCreated());
        // Montant faux, réglage inactif, course déjà payée : 409 PAYMENT_ALREADY_COMPLETED prime.
        expectProblem(declare(paid, UUID.randomUUID(), body(1)), 409, "PAYMENT_ALREADY_COMPLETED");

        for (String rideStatus : new String[] {"ACCEPTEE", "SUR_PLACE", "EN_COURSE", "ANNULEE"}) {
            UUID ride = insertRide("HELEE", rideStatus, driverA, V1, shiftA, 0, "CASH");
            expectProblem(declare(ride, UUID.randomUUID(), body(1)), 409, "PAYMENT_NOT_ALLOWED_IN_STATUS");
            assertThat(rideStatus(ride)).isEqualTo(rideStatus);
            // Une seule course active par chauffeur (rides_active_driver_uk) : place au statut suivant.
            jdbc.update("DELETE FROM fidju.rides WHERE id = ?", ride);
        }
    }

    @Test
    void theSettingIsCheckedBeforeTheAmount() throws Exception {
        UUID ride = insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0, "CASH");

        // Montant faux ET réglage inactif : 422 PAYMENT_PROVIDER_NOT_AVAILABLE, pas PAYMENT_AMOUNT_MISMATCH.
        expectProblem(declare(ride, UUID.randomUUID(), body(1)), 422, "PAYMENT_PROVIDER_NOT_AVAILABLE");

        assertUnpaid(ride);
    }

    @Test
    void anActiveSettingChecksTheAmountAgain() throws Exception {
        UUID ride = insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0, "CASH");
        doReturn(true).when(setting).isEnabled();

        expectProblem(declare(ride, UUID.randomUUID(), body(1)), 422, "PAYMENT_AMOUNT_MISMATCH");

        assertUnpaid(ride);
    }

    @Test
    void anUnknownRideIsStillNotFoundWhenTheSettingIsInactive() throws Exception {
        expectProblem(declare(UUID.randomUUID(), UUID.randomUUID(), body(500)), 404, "RESOURCE_NOT_FOUND");
    }

    // ---------------------------------------------------------------- aucun effet de bord

    @Test
    void thePendingOnlineWavePaymentIsNotCancelledAndTheRideStaysFinished() throws Exception {
        UUID ride = insertRide("APP", "TERMINEE", driverA, V1, shiftA, 0, "WAVE");
        UUID pending = insertWavePayment(ride, "PENDING");

        expectProblem(declare(ride, UUID.randomUUID(), body(500)), 422, "PAYMENT_PROVIDER_NOT_AVAILABLE");

        assertThat(paymentStatus(pending)).isEqualTo("PENDING");
        assertThat(paymentRevision(pending)).isEqualTo(1L);
        assertThat(paymentCountOf(ride)).isEqualTo(1);
        assertThat(rideStatus(ride)).isEqualTo("TERMINEE");
        assertThat(eventCount(ride)).isZero();
        assertThat(events.stream(RideStatusChanged.class).count()).isZero();
    }

    @Test
    void theCashPaymentStaysPossibleAfterTheRefusal() throws Exception {
        UUID ride = insertRide("APP", "TERMINEE", driverA, V1, shiftA, 0, "WAVE");
        insertWavePayment(ride, "PENDING");
        expectProblem(declare(ride, UUID.randomUUID(), body(500)), 422, "PAYMENT_PROVIDER_NOT_AVAILABLE");

        cashPay(ride)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.method").value("CASH"))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));

        assertThat(rideStatus(ride)).isEqualTo("PAYEE");
    }

    // ---------------------------------------------------------------- idempotence

    @Test
    void theSameKeyReplayedReceivesTheSameRefusalEvenWhenTheSettingBecameActive() throws Exception {
        UUID ride = insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0, "CASH");
        UUID key = UUID.randomUUID();
        String first = expectProblem(declare(ride, key, body(500)), 422, "PAYMENT_PROVIDER_NOT_AVAILABLE")
                .andExpect(header().doesNotExist(PaymentIdempotency.REPLAYED_HEADER))
                .andReturn().getResponse().getContentAsString();

        doReturn(true).when(setting).isEnabled();

        String replay = expectProblem(declare(ride, key, body(500)), 422, "PAYMENT_PROVIDER_NOT_AVAILABLE")
                .andExpect(header().string(PaymentIdempotency.REPLAYED_HEADER, "true"))
                .andReturn().getResponse().getContentAsString();
        assertThat(replay).isEqualTo(first);
        assertUnpaid(ride);
        assertThat(storedResponseCount()).isEqualTo(1);
    }

    @Test
    void aNewKeyIsEvaluatedAgainAndAcceptedOnceTheSettingIsActive() throws Exception {
        UUID ride = insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0, "CASH");
        expectProblem(declare(ride, UUID.randomUUID(), body(500)), 422, "PAYMENT_PROVIDER_NOT_AVAILABLE");
        assertUnpaid(ride);

        doReturn(true).when(setting).isEnabled();

        declare(ride, UUID.randomUUID(), body(500)).andExpect(status().isCreated());
        assertThat(rideStatus(ride)).isEqualTo("PAYEE");
    }

    @Test
    void aNewKeyIsRefusedAgainWhileTheSettingStaysInactive() throws Exception {
        UUID ride = insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0, "CASH");

        expectProblem(declare(ride, UUID.randomUUID(), body(500)), 422, "PAYMENT_PROVIDER_NOT_AVAILABLE");
        expectProblem(declare(ride, UUID.randomUUID(), body(500)), 422, "PAYMENT_PROVIDER_NOT_AVAILABLE");

        assertUnpaid(ride);
        assertThat(storedResponseCount()).isEqualTo(2);
    }

    /** Déclaration enregistrée, puis réglage coupé (redémarrage du cœur), puis rejeu de la file locale : réponse d'origine. */
    @Test
    void aDeclarationAlreadyRecordedIsReplayedWithItsOriginalResponseAfterTheCut() throws Exception {
        UUID ride = insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0, "CASH");
        UUID key = UUID.randomUUID();
        doReturn(true).when(setting).isEnabled();
        String original = declare(ride, key, body(500))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist(PaymentIdempotency.REPLAYED_HEADER))
                .andReturn().getResponse().getContentAsString();
        String paymentId = JsonPath.read(original, "$.id");

        doReturn(false).when(setting).isEnabled();

        String replay = declare(ride, key, body(500))
                .andExpect(status().isCreated())
                .andExpect(header().string(PaymentIdempotency.REPLAYED_HEADER, "true"))
                .andExpect(jsonPath("$.id").value(paymentId))
                .andReturn().getResponse().getContentAsString();
        assertThat(replay).isEqualTo(original);
        assertThat(paymentCountOf(ride)).isEqualTo(1);
        assertThat(rideStatus(ride)).isEqualTo("PAYEE");

        // Un nouveau geste, autre clé, sur une autre course : refusé, le réglage étant coupé.
        UUID other = insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0, "CASH");
        expectProblem(declare(other, UUID.randomUUID(), body(500)), 422, "PAYMENT_PROVIDER_NOT_AVAILABLE");
        assertUnpaid(other);
    }

    // ---------------------------------------------------------------- outils

    private static String path(UUID ride) {
        return "/api/v1/rides/" + ride + "/payments/wave-qr";
    }

    private static String body(long amount) {
        return "{\"amountXof\":" + amount + ",\"occurredAt\":\"" + DECLARED_AT + "\"}";
    }

    /** Déclaration par le chauffeur, connecté sur la tablette donnée. */
    private ResultActions declare(UUID ride, UUID key, String body) throws Exception {
        return mvc.perform(post(path(ride))
                .header(HttpHeaders.AUTHORIZATION, TestTokens.driverOn(T1).subject(driverA.toString()).bearer())
                .header(KEY, key.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private ResultActions cashPay(UUID ride) throws Exception {
        return mvc.perform(post("/api/v1/payments/cash")
                .header(HttpHeaders.AUTHORIZATION, TestTokens.driverOn(T1).subject(driverA.toString()).bearer())
                .header(KEY, UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"rideId\":\"" + ride + "\",\"amountXof\":500}"));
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

    /** Course restée au statut {@code TERMINEE}, sans paiement ni transition. */
    private void assertUnpaid(UUID ride) {
        assertThat(rideStatus(ride)).isEqualTo("TERMINEE");
        assertThat(paymentCountOf(ride)).isZero();
        assertThat(eventCount(ride)).isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT final_price_xof IS NULL AND paid_at IS NULL AND last_payment_id IS NULL"
                                + " FROM fidju.rides WHERE id = ?",
                        Boolean.class,
                        ride))
                .isTrue();
    }

    private String rideStatus(UUID ride) {
        return jdbc.queryForObject("SELECT status FROM fidju.rides WHERE id = ?", String.class, ride);
    }

    private int eventCount(UUID ride) {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.ride_events WHERE ride_id = ?", Integer.class, ride);
    }

    private int paymentCountOf(UUID ride) {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.payments WHERE ride_id = ?", Integer.class, ride);
    }

    private int storedResponseCount() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.payment_idempotent_requests", Integer.class);
    }

    private String paymentStatus(UUID payment) {
        return jdbc.queryForObject("SELECT status FROM fidju.payments WHERE id = ?", String.class, payment);
    }

    private long paymentRevision(UUID payment) {
        return jdbc.queryForObject("SELECT revision FROM fidju.payments WHERE id = ?", Long.class, payment);
    }

    /** Paiement Wave en ligne de 500 XOF au statut donné, écrit directement (le paiement en ligne n'est pas encore réalisé). */
    private UUID insertWavePayment(UUID ride, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.payments (id, ride_id, shift_id, method, channel, status, revision, amount_xof,"
                        + " announced_price_xof, amount_due_xof, created_at, expires_at) VALUES (?, ?, ?, 'WAVE',"
                        + " 'ONLINE_CHECKOUT', ?, 1, 500, 500, 500, now(), now() + interval '30 minutes')",
                id,
                ride,
                shiftA,
                status);
        return id;
    }

    private void insertVehicle(UUID id, String plate, String fleetNumber) {
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, fleet_number, model, seat_capacity, odometer_km, status,"
                        + " created_at) VALUES (?, ?, ?, 'Modèle fictif', 3, 1000, 'ACTIVE', now())",
                id,
                plate,
                fleetNumber);
    }

    private UUID insertOpenShift(UUID driver, UUID vehicle) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                        + " VALUES (?, ?, ?, 'OPEN', '2026-12-06T06:00:00Z', 1000)",
                id,
                driver,
                vehicle);
        return id;
    }

    /**
     * Course écrite directement, version et révision à 1 ; prix annoncé 500 XOF, réduction donnée, mode de paiement prévu
     * donné. Une course de l'app a un compte passager ; une course saisie par l'opérateur, un client fictif ; une course
     * annulée, son annulation complète.
     */
    private UUID insertRide(
            String origin, String status, UUID driver, UUID vehicle, UUID shift, long discount, String paymentMethod) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        boolean operator = origin.equals("OPERATEUR");
        boolean app = origin.equals("APP");
        boolean cancelled = status.equals("ANNULEE");
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, customer_phone, customer_name, customer_language, price_estimate_id,"
                        + " passenger_id, created_at, started_at, cancelled_at, cancelled_by_user_id,"
                        + " cancelled_by_role, cancellation_reason, cancelled_from_status) VALUES (?, ?, ?, 1, 1, ?, ?,"
                        + " ?, ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, ?, ?, ?, ?, ?, ?, ?, ?,"
                        + " now(), now(), CASE WHEN ? THEN now() END, ?, ?, ?, ?)",
                id,
                origin,
                status,
                driver,
                vehicle,
                shift,
                fare,
                discount,
                500 - discount,
                paymentMethod,
                operator ? PHONE : null,
                operator ? "Client Fictif Declaration" : null,
                operator ? "fr" : null,
                operator || app ? UUID.randomUUID() : null,
                app ? UUID.randomUUID() : null,
                cancelled,
                cancelled ? driver : null,
                cancelled ? "DRIVER" : null,
                cancelled ? "Motif fictif d'annulation" : null,
                cancelled ? "SUR_PLACE" : null);
        return id;
    }
}
