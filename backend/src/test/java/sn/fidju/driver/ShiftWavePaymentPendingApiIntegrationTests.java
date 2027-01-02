package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Refus {@code 409 WAVE_PAYMENT_PENDING} de {@code closeShift} (L1-DRV-01 et L1-PAY-01, issue #583, contrat 3.22.0) de
 * bout en bout dans le cœur : jetons signés localement, contrôles réels de la sécurité, courses et paiements écrits en
 * base, encaissement par la vraie route {@code recordCashPayment}, vraie base PostgreSQL (Testcontainers).
 *
 * <p>Chaque test part de tables de courses, de paiements et de remises vides, avec un véhicule actif, sa tablette et un
 * service ouvert du chauffeur ; il les laisse vides. <strong>Données de test fictives</strong> : aucune donnée du
 * passager n'existe, les courses sont hélées.
 */
// Réglage « paiement Wave par QR fixe actif » : inactif par défaut (ADR 0089), activé ici pour la déclaration.
@SpringBootTest(
        properties = {
            "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
            "fidju.payment.wave-qr.enabled=true"
        })
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class ShiftWavePaymentPendingApiIntegrationTests {

    private static final String SHIFTS = "/api/v1/driver/shifts";
    private static final String CASH = "/api/v1/payments/cash";
    private static final String KEY = "Idempotency-Key";
    private static final Duration DELIVERY_WAIT = Duration.ofSeconds(20);

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000009e1");
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000009f1");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    private UUID driver;
    private UUID shift;

    @BeforeEach
    void oneDriverOnShift() {
        emptyTables();
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status, created_at)"
                        + " VALUES (?, 'ZG-951', 'Modèle fictif', 3, 1000, 'ACTIVE', now())",
                V1);
        TestTablets.insert(jdbc, T1, V1);
        TestTablets.ensureRoleTablet(jdbc);
        driver = UUID.randomUUID();
        shift = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                        + " VALUES (?, ?, ?, 'OPEN', '2026-11-05T06:00:00Z', 1000)",
                shift,
                driver,
                V1);
    }

    @AfterEach
    void leaveNoRidePaymentNorHandover() {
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
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        // Le service ouvert de ce test, sans position, peut faire naître une alerte « tablette silencieuse »
        // (alerts_shift_fk) : alertes et services supprimés ici pour ne rien laisser aux classes suivantes.
        jdbc.update(
                "DELETE FROM fidju.alerts WHERE vehicle_id = ?"
                        + " OR shift_id IN (SELECT id FROM fidju.shifts WHERE vehicle_id = ?)",
                V1,
                V1);
        jdbc.update("DELETE FROM fidju.planned_shift_changes");
        jdbc.update("DELETE FROM fidju.planned_shifts");
        jdbc.update("DELETE FROM fidju.shifts");
    }

    // ---------------------------------------------------------------- refus et désignation des courses

    @Test
    void aRideWithAnUnexpiredDeadlineAndNoPaymentRefusesTheClosureAndIsNamed(CapturedOutput output) throws Exception {
        Instant deadline = inFiveMinutes();
        UUID ride = insertWaveRide(deadline);

        String body = close(UUID.randomUUID())
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("WAVE_PAYMENT_PENDING"))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.type").value("https://fidju.sn/problems/wave-payment-pending"))
                .andExpect(jsonPath("$.pendingWaveRides.length()").value(1))
                .andExpect(jsonPath("$.pendingWaveRides[0].rideId").value(ride.toString()))
                .andExpect(jsonPath("$.pendingWaveRides[0].amountDueXof").value(500))
                .andReturn().getResponse().getContentAsString();

        // Rien d'autre que les trois champs du contrat, aucune donnée du passager.
        assertThat(JsonPath.<java.util.Map<String, Object>>read(body, "$.pendingWaveRides[0]")).containsOnlyKeys(
                "rideId", "amountDueXof", "mobilePaymentDeadlineAt");
        Instant returned = Instant.parse(JsonPath.read(body, "$.pendingWaveRides[0].mobilePaymentDeadlineAt"));
        assertThat(returned).isEqualTo(deadline);
        // Le service reste ouvert, aucune remise n'est créée.
        assertThat(jdbc.queryForObject("SELECT status FROM fidju.shifts WHERE id = ?", String.class, shift))
                .isEqualTo("OPEN");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.cash_handovers", Integer.class)).isZero();
        // Aucun relevé de fin de service n'est écrit.
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.odometer_readings WHERE shift_id = ? AND source = 'SHIFT_END'",
                        Integer.class,
                        shift))
                .isZero();
        // Journal : l'identifiant de la course, ni montant ni échéance.
        String line = output.getAll()
                .lines()
                .filter(l -> l.contains("refusée (WAVE_PAYMENT_PENDING)"))
                .map(l -> l.substring(l.indexOf("Fermeture du service")))
                .findFirst()
                .orElseThrow();
        assertThat(line).contains(ride.toString());
        // Les identifiants retirés (ils peuvent contenir « 500 » par hasard), il ne reste ni montant ni échéance.
        String withoutIds = line.replace(ride.toString(), "").replace(shift.toString(), "");
        assertThat(withoutIds)
                .doesNotContain("500").doesNotContain(deadline.toString())
                .doesNotContain("amountDue");
    }

    @Test
    void allThePendingRidesOfTheShiftAreNamed() throws Exception {
        UUID first = insertWaveRide(inFiveMinutes());
        UUID second = insertWaveRide(inFiveMinutes());
        insertWaveRide(null);

        String body = close(UUID.randomUUID())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WAVE_PAYMENT_PENDING"))
                .andReturn().getResponse().getContentAsString();

        List<String> named = JsonPath.read(body, "$.pendingWaveRides[*].rideId");
        assertThat(named).containsExactlyInAnyOrder(first.toString(), second.toString());
    }

    @Test
    void aWaveRideWithoutDeadlineDoesNotBlockTheClosureAndStaysUnpaid() throws Exception {
        UUID ride = insertWaveRide(null);
        insertWavePayment(ride, "PENDING");

        close(UUID.randomUUID())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unpaidRideCount").value(1));

        assertThat(jdbc.queryForObject("SELECT status FROM fidju.rides WHERE id = ?", String.class, ride))
                .isEqualTo("TERMINEE");
        // Le paiement Wave en cours n'est ni annulé ni rejeté par la fermeture.
        assertThat(jdbc.queryForObject(
                        "SELECT status FROM fidju.payments WHERE ride_id = ?", String.class, ride))
                .isEqualTo("PENDING");
    }

    @Test
    void anExpiredDeadlineDoesNotBlockTheClosure() throws Exception {
        UUID ride = insertWaveRide(Instant.now().minusSeconds(60));
        insertWavePayment(ride, "PENDING");

        close(UUID.randomUUID()).andExpect(status().isOk());
    }

    @Test
    void aLastWavePaymentThatFailedDoesNotBlockTheClosure() throws Exception {
        UUID ride = insertWaveRide(inFiveMinutes());
        insertWavePayment(ride, "FAILED");

        close(UUID.randomUUID()).andExpect(status().isOk());
    }

    /** Contrat 3.8.1 : un dernier paiement Orange Money {@code PENDING} ne bloque pas la fermeture. */
    @Test
    void aLastOrangeMoneyPaymentDoesNotBlockTheClosure() throws Exception {
        UUID ride = insertWaveRide(inFiveMinutes());
        insertPayment(ride, "WAVE", "FAILED", Instant.now().minusSeconds(30));
        insertPayment(ride, "ORANGE_MONEY", "PENDING", Instant.now().minusSeconds(10));

        close(UUID.randomUUID()).andExpect(status().isOk());
    }

    @Test
    void aWaveRetryAfterARefusalBlocksTheClosureAgain() throws Exception {
        UUID ride = insertWaveRide(inFiveMinutes());
        insertPayment(ride, "WAVE", "FAILED", Instant.now().minusSeconds(30));
        insertPayment(ride, "WAVE", "PENDING", Instant.now().minusSeconds(10));

        close(UUID.randomUUID())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.pendingWaveRides[0].rideId").value(ride.toString()));
    }

    /** ADR 0061 : un paiement Wave confirmé juste avant la fermeture (course {@code PAYEE}) ne la bloque pas. */
    @Test
    void aWavePaymentConfirmedJustBeforeTheClosureDoesNotBlockIt() throws Exception {
        UUID ride = insertWaveRide(inFiveMinutes());
        UUID payment = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.payments (id, ride_id, shift_id, method, status, revision, amount_xof,"
                        + " announced_price_xof, amount_due_xof, created_at, completed_at)"
                        + " VALUES (?, ?, ?, 'WAVE', 'SUCCEEDED', 1, 500, 500, 500, now(), now())",
                payment,
                ride,
                shift);
        jdbc.update(
                "UPDATE fidju.rides SET status = 'PAYEE', version = 2, revision = 2, final_price_xof = 500,"
                        + " paid_at = now(), payment_status = 'SUCCEEDED', last_payment_id = ? WHERE id = ?",
                payment,
                ride);

        close(UUID.randomUUID()).andExpect(status().isOk());
    }

    /** Contrat 3.21.0 : la déclaration par le QR fixe du marchand lève le refus. */
    @Test
    void aWaveQrDeclarationLiftsTheRefusal() throws Exception {
        UUID ride = insertWaveRide(inFiveMinutes());
        close(UUID.randomUUID()).andExpect(status().isConflict());

        as(post("/api/v1/rides/" + ride + "/payments/wave-qr")
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amountXof\":500,\"occurredAt\":\"" + Instant.now() + "\"}"))
                .andExpect(status().isCreated());

        close(UUID.randomUUID()).andExpect(status().isOk());
    }

    @Test
    void aPaidRideDoesNotBlockTheClosure() throws Exception {
        UUID ride = insertWaveRide(inFiveMinutes());
        pay(ride).andExpect(status().isCreated());

        close(UUID.randomUUID()).andExpect(status().isOk());
    }

    /**
     * Contrat 3.34.0, question 124 : sans fournisseur Wave configuré (état par défaut), le paiement en ligne est refusé,
     * rien n'est écrit et la fermeture reste permise.
     */
    @Test
    void anUnconfiguredWaveProviderRefusesTheOnlinePaymentAndWritesNothing() throws Exception {
        UUID passenger = UUID.randomUUID();
        UUID ride = insertWaveRide(null);
        jdbc.update(
                "UPDATE fidju.rides SET origin = 'APP', passenger_id = ?, price_estimate_id = ?,"
                        + " payment_method = 'CASH' WHERE id = ?",
                passenger,
                UUID.randomUUID(),
                ride);

        mvc.perform(post("/api/v1/payments/mobile-money")
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.tokenFor("PASSENGER").subject(passenger.toString()).bearer())
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rideId\":\"" + ride + "\",\"provider\":\"WAVE\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("PAYMENT_PROVIDER_NOT_AVAILABLE"));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.payments", Integer.class)).isZero();
        close(UUID.randomUUID()).andExpect(status().isOk());
    }

    // ---------------------------------------------------------------- rejeu idempotent

    /**
     * Rejeu avec la même clé après l'encaissement d'une des deux courses : même refus, même liste (les deux courses),
     * sans recalcul ; une nouvelle clé ne désigne plus que la course restante ; une fois réglée, la fermeture passe.
     */
    @Test
    void aReplayGivesTheSameRefusalAndTheSameListWithoutRecomputing() throws Exception {
        UUID first = insertWaveRide(inFiveMinutes());
        UUID second = insertWaveRide(inFiveMinutes());
        UUID key = UUID.randomUUID();

        MvcResult original = close(key).andExpect(status().isConflict()).andReturn();
        pay(first).andExpect(status().isCreated());

        MvcResult replay = close(key)
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andReturn();
        assertThat(replay.getResponse().getHeader(ShiftIdempotency.REPLAYED_HEADER)).isEqualTo("true");
        assertThat(replay.getResponse().getContentAsString())
                .isEqualTo(original.getResponse().getContentAsString());
        List<String> replayed = JsonPath.read(replay.getResponse().getContentAsString(), "$.pendingWaveRides[*].rideId");
        assertThat(replayed).containsExactlyInAnyOrder(first.toString(), second.toString());

        close(UUID.randomUUID())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.pendingWaveRides.length()").value(1))
                .andExpect(jsonPath("$.pendingWaveRides[0].rideId").value(second.toString()));

        pay(second).andExpect(status().isCreated());
        close(UUID.randomUUID()).andExpect(status().isOk());
    }

    // ---------------------------------------------------------------- champ absent des autres refus

    /** Un autre refus 409 de {@code closeShift} (service déjà fermé) ne porte pas {@code pendingWaveRides}. */
    @Test
    void anotherConflictCarriesNoPendingList() throws Exception {
        close(UUID.randomUUID()).andExpect(status().isOk());

        String body = close(UUID.randomUUID())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NO_OPEN_SHIFT"))
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain("pendingWaveRides");
    }

    // ---------------------------------------------------------------- outils

    private static Instant inFiveMinutes() {
        return Instant.now().plus(5, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.MILLIS);
    }

    private org.springframework.test.web.servlet.ResultActions close(UUID key) throws Exception {
        return as(post(SHIFTS + "/" + shift + "/close")
                .header(KEY, key.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"endOdometerKm\":1010}"));
    }

    private org.springframework.test.web.servlet.ResultActions pay(UUID ride) throws Exception {
        return as(post(CASH)
                .header(KEY, UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"rideId\":\"" + ride + "\",\"amountXof\":500}"));
    }

    private org.springframework.test.web.servlet.ResultActions as(MockHttpServletRequestBuilder request)
            throws Exception {
        return mvc.perform(request.header(
                HttpHeaders.AUTHORIZATION, TestTokens.driverOn(T1).subject(driver.toString()).bearer()));
    }

    /** Course hélée {@code TERMINEE} du service, 500 XOF dus, prévue en Wave, avec l'échéance donnée (ou aucune). */
    private UUID insertWaveRide(Instant deadline) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, mobile_payment_deadline_at, created_at, started_at)"
                        + " VALUES (?, 'HELEE', 'TERMINEE', 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'WAVE', ?,"
                        + " now(), now())",
                id,
                driver,
                V1,
                shift,
                fare,
                deadline == null ? null : Timestamp.from(deadline));
        return id;
    }

    private void insertWavePayment(UUID ride, String status) {
        insertPayment(ride, "WAVE", status, Instant.now().minusSeconds(10));
    }

    private void insertPayment(UUID ride, String method, String status, Instant createdAt) {
        jdbc.update(
                "INSERT INTO fidju.payments (id, ride_id, shift_id, method, status, revision, amount_xof,"
                        + " announced_price_xof, amount_due_xof, created_at, failure_reason)"
                        + " VALUES (?, ?, ?, ?, ?, 1, 500, 500, 500, ?, ?)",
                UUID.randomUUID(),
                ride,
                shift,
                method,
                status,
                Timestamp.from(createdAt),
                "FAILED".equals(status) ? "PROVIDER_ERROR" : null);
    }
}
