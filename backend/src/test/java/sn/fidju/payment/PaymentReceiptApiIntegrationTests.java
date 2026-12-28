package sn.fidju.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Reçu d'une course payée ({@code getRideReceipt}, L1-PAY-04) de bout en bout : contrôles réels de la sécurité,
 * paiements passés par les routes du chauffeur, vraie base PostgreSQL (Testcontainers). Données de test fictives.
 */
@SpringBootTest(
        properties = {
            "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
            "fidju.payment.wave-qr.enabled=true"
        })
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
class PaymentReceiptApiIntegrationTests {

    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-000000000ae1");
    private static final UUID TABLET = UUID.fromString("0190d0a0-0000-7000-8000-000000000af1");
    private static final String REASON = "Motif fictif du recu";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private PaymentReceiptService receiptService;

    @Autowired
    private TransactionTemplate transactions;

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
                + " created_at) VALUES (?, 'ZG-950', 'Modèle fictif', 3, 1000, 'ACTIVE', now())", VEHICLE);
        TestTablets.insert(jdbc, TABLET, VEHICLE);
        TestTablets.ensureRoleTablet(jdbc);
        driver = UUID.randomUUID();
        passenger = UUID.randomUUID();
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
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        jdbc.update("DELETE FROM fidju.ride_idempotent_requests");
    }

    // ---------------------------------------------------------------- accès

    @Test
    void theRouteRequiresAToken() throws Exception {
        mvc.perform(get(path(appRide(0))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"DRIVER", "FLEET_MANAGER", "ADMIN", "TABLET"})
    void rolesOutsideTheContractAreRefused(String role) throws Exception {
        UUID ride = appRide(0);
        payCash(ride, 500, null);
        String token = role.equals("DRIVER") ? driverToken() : bearer(role);

        receipt(ride, token).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"OPERATOR", "SUPPORT"})
    void operatorAndSupportReadAnyReceipt(String role) throws Exception {
        UUID ride = appRide(0);
        payCash(ride, 500, null);

        receipt(ride, bearer(role)).andExpect(status().isOk()).andExpect(jsonPath("$.rideId").value(ride.toString()));
    }

    /** Payée ou non, la course d'un autre passager répond comme une course inconnue. */
    @Test
    void anotherPassengerCannotTellTheRideExists() throws Exception {
        UUID paid = appRide(0);
        payCash(paid, 500, null);
        UUID unpaid = appRide(0);
        String other = TestTokens.tokenFor("PASSENGER").subject(UUID.randomUUID().toString()).bearer();

        for (String uri : new String[] {path(paid), path(unpaid), path(UUID.randomUUID()), "/api/v1/rides/x/receipt"}) {
            mvc.perform(get(uri).header(HttpHeaders.AUTHORIZATION, other))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        }
    }

    @Test
    void anUnpaidRideIsRefused() throws Exception {
        receipt(appRide(0), passengerToken())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RIDE_NOT_PAID"));
    }

    // ---------------------------------------------------------------- contenu

    /** Espèces sans écart, réduction comprise : montant payé égal à prix annoncé moins réduction. */
    @Test
    void theCashReceiptWithoutDifference() throws Exception {
        UUID ride = appRide(100);
        payCash(ride, 400, null);

        JsonNode body = read(receipt(ride, passengerToken()).andExpect(status().isOk()));

        assertThat(fieldsOf(body)).containsExactlyInAnyOrder(
                "receiptNumber", "rideId", "issuedAt", "startedAt", "completedAt", "paidAt", "pickupLabel",
                "dropoffLabel", "announcedPriceXof", "promoCode", "discountXof", "amountPaidXof",
                "refundedAmountXof", "refunds", "currency", "paymentMethod", "providerReference");
        assertThat(body.get("receiptNumber").asText()).isEqualTo(ride.toString());
        assertThat(body.get("pickupLabel").asText()).isEqualTo("Depart fictif");
        assertThat(body.get("dropoffLabel").asText()).isEqualTo("Arrivee fictive");
        assertThat(body.get("announcedPriceXof").asLong()).isEqualTo(500);
        assertThat(body.get("discountXof").asLong()).isEqualTo(100);
        assertThat(body.get("amountPaidXof").asLong()).isEqualTo(400);
        assertThat(body.get("currency").asText()).isEqualTo("XOF");
        assertThat(body.get("paymentMethod").asText()).isEqualTo("CASH");
        assertThat(body.get("providerReference").isNull()).isTrue();
        assertThat(body.get("refunds")).isEmpty();
        assertThat(body.get("refundedAmountXof").asLong()).isZero();
        assertThat(body.get("paidAt").asText()).endsWith("Z");
        assertThat(Instant.parse(body.get("issuedAt").asText()))
                .isAfterOrEqualTo(Instant.parse(body.get("paidAt").asText()));
        assertThat(read(receipt(ride, passengerToken())).get("issuedAt")).isEqualTo(body.get("issuedAt"));
    }

    /** Écart (ADR 0023) : le montant payé diffère de prix moins réduction ; ni motif ni libellé de solde. */
    @Test
    void theCashReceiptWithADifferenceNeverShowsTheReason() throws Exception {
        UUID ride = appRide(100);
        payCash(ride, 300, REASON);

        String body = receipt(ride, passengerToken()).andExpect(status().isOk())
                .andExpect(jsonPath("$.announcedPriceXof").value(500))
                .andExpect(jsonPath("$.discountXof").value(100))
                .andExpect(jsonPath("$.amountPaidXof").value(300))
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain(REASON).doesNotContain("discrepancy").doesNotContain("amountDue");
    }

    /** Déclaration par le QR fixe : mode Wave, aucune référence, aucune donnée de compte Wave. */
    @Test
    void theWaveQrReceiptHasNoReferenceNorWaveAccountData() throws Exception {
        UUID ride = appRide(0);
        mvc.perform(post("/api/v1/rides/" + ride + "/payments/wave-qr")
                        .header(HttpHeaders.AUTHORIZATION, driverToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amountXof\":500,\"occurredAt\":\"2026-12-28T09:00:00Z\"}"))
                .andExpect(status().isCreated());

        JsonNode body = read(receipt(ride, passengerToken()).andExpect(status().isOk()));

        assertThat(body.get("paymentMethod").asText()).isEqualTo("WAVE");
        assertThat(body.get("amountPaidXof").asLong()).isEqualTo(500);
        assertThat(body.get("providerReference").isNull()).isTrue();
        assertThat(body.toString()).doesNotContain("+221").doesNotContain("phone").doesNotContain("checkout");
    }

    @Test
    void anAnonymizedRideKeepsItsReceiptWithoutPlaces() throws Exception {
        UUID ride = appRide(0);
        payCash(ride, 500, null);
        jdbc.update(
                "UPDATE fidju.rides SET anonymized_at = now(), pickup_point = NULL, pickup_label = NULL,"
                        + " dropoff_point = NULL, dropoff_label = NULL WHERE id = ?",
                ride);

        JsonNode body = read(receipt(ride, passengerToken()).andExpect(status().isOk()));

        assertThat(body.get("pickupLabel").isNull()).isTrue();
        assertThat(body.get("dropoffLabel").isNull()).isTrue();
        assertThat(body.get("amountPaidXof").asLong()).isEqualTo(500);
    }

    // ---------------------------------------------------------------- enregistrement

    @Test
    void theReceiptIsRecordedWhenTheRideIsPaidWithoutAnyReading() throws Exception {
        UUID ride = appRide(100);
        payCash(ride, 400, null);

        await().atMost(Duration.ofSeconds(20))
                .untilAsserted(() -> assertThat(receiptRows(ride)).isEqualTo(1));
        assertThat(jdbc.queryForObject(
                        "SELECT announced_price_xof || ' ' || discount_xof || ' ' || amount_paid_xof || ' '"
                                + " || payment_method FROM fidju.payment_receipts WHERE ride_id = ?",
                        String.class,
                        ride))
                .isEqualTo("500 100 400 CASH");
    }

    /** Événement pas encore traité (ici : course déjà PAYEE, sans événement) : la lecture crée le reçu. */
    @Test
    void readingBeforeTheEventCreatesTheReceiptOnce() throws Exception {
        UUID ride = appRide(0);
        markPaidWithoutEvent(ride);

        JsonNode first = read(receipt(ride, passengerToken()).andExpect(status().isOk()));
        receiptService.createIfPaid(ride);
        receiptService.createIfPaid(ride);
        JsonNode second = read(receipt(ride, passengerToken()).andExpect(status().isOk()));

        assertThat(second).isEqualTo(first);
        assertThat(receiptRows(ride)).isEqualTo(1);
    }

    /** La lecture arrive pendant que la création par l'événement n'est pas validée : un seul reçu, le premier. */
    @Test
    void aReadingConcurrentWithTheEventGetsTheSameReceipt() throws Exception {
        UUID ride = appRide(0);
        markPaidWithoutEvent(ride);
        CompletableFuture<JsonNode> reading = new CompletableFuture<>();

        Instant issuedAt = transactions.execute(transaction -> {
            receiptService.createIfPaid(ride);
            Thread.ofVirtual().start(() -> {
                try {
                    reading.complete(read(receipt(ride, passengerToken()).andExpect(status().isOk())));
                } catch (Exception | AssertionError e) {
                    reading.completeExceptionally(e);
                }
            });
            // La lecture attend la validation de la première insertion.
            assertThatThrownBy(() -> reading.get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
            return jdbc.queryForObject(
                            "SELECT issued_at FROM fidju.payment_receipts WHERE ride_id = ?",
                            OffsetDateTime.class,
                            ride)
                    .toInstant();
        });

        assertThat(Instant.parse(reading.get(20, TimeUnit.SECONDS).get("issuedAt").asText()))
                .isEqualTo(issuedAt);
        assertThat(receiptRows(ride)).isEqualTo(1);
    }

    @Test
    void refusedReadingsRecordNothing() throws Exception {
        // Une seule course ouverte par passager (rides_open_passenger_uk) : la course payée d'abord.
        UUID paid = appRide(0);
        markPaidWithoutEvent(paid);
        receipt(paid, TestTokens.tokenFor("PASSENGER").subject(UUID.randomUUID().toString()).bearer())
                .andExpect(status().isNotFound());
        UUID unpaid = appRide(0);
        receipt(unpaid, passengerToken()).andExpect(status().isConflict());
        receiptService.createIfPaid(unpaid);

        assertThat(receiptRows(unpaid)).isZero();
        assertThat(receiptRows(paid)).isZero();
    }

    @Test
    void theApplicationRoleCanOnlyReadAndAddReceipts() {
        for (String privilege : new String[] {"SELECT", "INSERT"}) {
            assertThat(hasPrivilege(privilege)).as(privilege).isTrue();
        }
        for (String privilege : new String[] {"UPDATE", "DELETE", "TRUNCATE"}) {
            assertThat(hasPrivilege(privilege)).as(privilege).isFalse();
        }
    }

    // ---------------------------------------------------------------- outils

    private boolean hasPrivilege(String privilege) {
        return jdbc.queryForObject(
                "SELECT has_table_privilege('fidju_app', 'fidju.payment_receipts', ?)", Boolean.class, privilege);
    }

    private int receiptRows(UUID ride) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM fidju.payment_receipts WHERE ride_id = ?", Integer.class, ride);
    }

    /** Montant dû entièrement réglé sans paiement ni événement : la course seule passe à {@code PAYEE}. */
    private void markPaidWithoutEvent(UUID ride) {
        jdbc.update(
                "UPDATE fidju.rides SET status = 'PAYEE', final_price_xof = amount_due_xof, paid_at = now()"
                        + " WHERE id = ?",
                ride);
    }

    /** Course d'origine {@code APP} {@code TERMINEE} du passager, prix annoncé 500 XOF. */
    private UUID appRide(long discount) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, pickup_label, dropoff_point, dropoff_label, fare_id, announced_price_xof,"
                        + " discount_xof, amount_due_xof, payment_method, price_estimate_id, passenger_id, created_at,"
                        + " started_at) VALUES (?, 'APP', 'TERMINEE', 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography, 'Depart fictif',"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, 'Arrivee fictive', ?, 500, ?, ?,"
                        + " 'CASH', ?, ?, now(), now())",
                id,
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

    private void payCash(UUID ride, long amount, String reason) throws Exception {
        String reasonField = reason == null ? "" : ",\"discrepancyReason\":\"" + reason + "\"";
        mvc.perform(post("/api/v1/payments/cash")
                        .header(HttpHeaders.AUTHORIZATION, driverToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rideId\":\"" + ride + "\",\"amountXof\":" + amount + reasonField + "}"))
                .andExpect(status().isCreated());
    }

    private static String path(UUID ride) {
        return "/api/v1/rides/" + ride + "/receipt";
    }

    private ResultActions receipt(UUID ride, String authorization) throws Exception {
        return mvc.perform(get(path(ride)).header(HttpHeaders.AUTHORIZATION, authorization));
    }

    private JsonNode read(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private static List<String> fieldsOf(JsonNode body) {
        List<String> names = new ArrayList<>();
        body.fieldNames().forEachRemaining(names::add);
        return names;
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
