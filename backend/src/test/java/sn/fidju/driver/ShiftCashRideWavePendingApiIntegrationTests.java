package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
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

/**
 * Fin de service bloquée par un paiement Wave en ligne en attente sur une course prévue en espèces (L1-PAY-02, contrat
 * 3.34.0, question 123, option C), pour {@code closeShift} et {@code closeShiftByManager} : vraie route
 * {@code initiateMobileMoneyPayment} avec le faux fournisseur, vraie base PostgreSQL (Testcontainers). La notification
 * serveur de Wave n'étant pas encore reçue, le succès et l'échec sont écrits en base comme elle le fera. Données
 * fictives.
 */
@SpringBootTest(
        properties = {
            "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
            "fidju.payment.wave.checkout.provider=fake",
            "fidju.payment.wave-qr.enabled=true"
        })
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
class ShiftCashRideWavePendingApiIntegrationTests {

    private static final String KEY = "Idempotency-Key";
    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-000000007ae1");
    private static final UUID TABLET = UUID.fromString("0190d0a0-0000-7000-8000-000000007af1");

    /** Les deux fermetures du service. */
    enum Closer {
        DRIVER,
        FLEET_MANAGER
    }

    /** Ce qui met fin à l'attente. */
    enum Release {
        SUCCESS,
        FAILURE,
        EXPIRY,
        CASH_COLLECTION,
        QR_DECLARATION
    }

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
                        + " VALUES (?, 'ZG-967', 'Modèle fictif', 3, 1000, 'ACTIVE', now())",
                VEHICLE);
        TestTablets.insert(jdbc, TABLET, VEHICLE);
        TestTablets.ensureRoleTablet(jdbc);
        driver = UUID.randomUUID();
        shift = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                        + " VALUES (?, ?, ?, 'OPEN', '2026-12-28T06:00:00Z', 1000)",
                shift,
                driver,
                VEHICLE);
    }

    @AfterEach
    void leaveNoRidePaymentNorHandover() {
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
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update(
                "DELETE FROM fidju.alerts WHERE vehicle_id = ?"
                        + " OR shift_id IN (SELECT id FROM fidju.shifts WHERE vehicle_id = ?)",
                VEHICLE,
                VEHICLE);
        jdbc.update("DELETE FROM fidju.planned_shift_changes");
        jdbc.update("DELETE FROM fidju.planned_shifts");
        jdbc.update("DELETE FROM fidju.shifts");
    }

    static Stream<Arguments> closersAndReleases() {
        return Stream.of(Closer.values())
                .flatMap(closer -> Stream.of(Release.values()).map(release -> Arguments.of(closer, release)));
    }

    @ParameterizedTest
    @MethodSource("closersAndReleases")
    void aPendingOnlineWavePaymentBlocksTheClosureUntilItEnds(Closer closer, Release release) throws Exception {
        UUID passenger = UUID.randomUUID();
        UUID ride = insertRide("CASH", passenger, null);
        initiate(ride, passenger);

        String body = close(closer)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WAVE_PAYMENT_PENDING"))
                .andExpect(jsonPath("$.pendingWaveRides.length()").value(1))
                .andExpect(jsonPath("$.pendingWaveRides[0].rideId").value(ride.toString()))
                .andExpect(jsonPath("$.pendingWaveRides[0].amountDueXof").value(500))
                .andExpect(jsonPath("$.pendingWaveRides[0].mobilePaymentDeadlineAt").value(nullValue()))
                .andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<Map<String, Object>>read(body, "$.pendingWaveRides[0]"))
                .containsOnlyKeys("rideId", "amountDueXof", "mobilePaymentDeadlineAt");
        assertThat(shiftStatus()).isEqualTo("OPEN");

        end(ride, release);

        close(closer).andExpect(status().isOk());
        assertThat(shiftStatus()).isEqualTo("CLOSED");
    }

    /** Sans paiement en ligne lancé, une course prévue en espèces ne bloque pas. */
    @ParameterizedTest
    @EnumSource(Closer.class)
    void aCashRideWithoutOnlinePaymentDoesNotBlockTheClosure(Closer closer) throws Exception {
        insertRide("CASH", UUID.randomUUID(), null);

        close(closer).andExpect(status().isOk()).andExpect(jsonPath("$.unpaidRideCount").value(1));
    }

    /** Course prévue Wave : attente bornée par le délai, rendue avec son échéance, même session encore ouverte. */
    @ParameterizedTest
    @EnumSource(Closer.class)
    void aWaveRideKeepsItsDeadlineRule(Closer closer) throws Exception {
        UUID passenger = UUID.randomUUID();
        Instant deadline = Instant.now().plus(5, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.MILLIS);
        UUID ride = insertRide("WAVE", passenger, deadline);
        initiate(ride, passenger);

        String body = close(closer)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.pendingWaveRides[0].rideId").value(ride.toString()))
                .andReturn().getResponse().getContentAsString();
        assertThat(Instant.parse(JsonPath.read(body, "$.pendingWaveRides[0].mobilePaymentDeadlineAt")))
                .isEqualTo(deadline);

        jdbc.update(
                "UPDATE fidju.rides SET mobile_payment_deadline_at = now() - interval '1 minute' WHERE id = ?", ride);

        close(closer).andExpect(status().isOk());
    }

    // ---------------------------------------------------------------- outils

    private void end(UUID ride, Release release) throws Exception {
        switch (release) {
            case SUCCESS -> {
                jdbc.update(
                        "UPDATE fidju.payments SET status = 'SUCCEEDED', checkout_url = NULL, revision = 2,"
                                + " completed_at = now() WHERE ride_id = ?",
                        ride);
                jdbc.update(
                        "UPDATE fidju.rides SET status = 'PAYEE', version = version + 1, revision = revision + 1,"
                                + " final_price_xof = 500, paid_at = now(), payment_status = 'SUCCEEDED' WHERE id = ?",
                        ride);
            }
            case FAILURE -> {
                jdbc.update(
                        "UPDATE fidju.payments SET status = 'FAILED', failure_reason = 'PROVIDER_ERROR',"
                                + " checkout_url = NULL, revision = 2 WHERE ride_id = ?",
                        ride);
                jdbc.update(
                        "UPDATE fidju.rides SET payment_status = 'FAILED', revision = revision + 1 WHERE id = ?",
                        ride);
            }
            // La durée par défaut est écoulée sans que le paiement soit encore passé EXPIRED.
            case EXPIRY -> jdbc.update(
                    "UPDATE fidju.payments SET expires_at = expires_at - interval '31 minutes' WHERE ride_id = ?",
                    ride);
            case CASH_COLLECTION -> asDriver("/api/v1/payments/cash",
                            "{\"rideId\":\"" + ride + "\",\"amountXof\":500}")
                    .andExpect(status().isCreated());
            case QR_DECLARATION -> asDriver(
                            "/api/v1/rides/" + ride + "/payments/wave-qr",
                            "{\"amountXof\":500,\"occurredAt\":\"" + Instant.now() + "\"}")
                    .andExpect(status().isCreated());
        }
    }

    private void initiate(UUID ride, UUID passenger) throws Exception {
        mvc.perform(post("/api/v1/payments/mobile-money")
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.tokenFor("PASSENGER").subject(passenger.toString()).bearer())
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rideId\":\"" + ride + "\",\"provider\":\"WAVE\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"));
        // Le faux fournisseur ne donne aucune expiration : la durée par défaut s'applique (ADR 0096).
        assertThat(jdbc.queryForObject(
                        "SELECT expires_at = created_at + interval '30 minutes' FROM fidju.payments WHERE ride_id = ?",
                        Boolean.class,
                        ride))
                .isTrue();
    }

    private ResultActions asDriver(String path, String content) throws Exception {
        return mvc.perform(post(path)
                .header(HttpHeaders.AUTHORIZATION,
                        TestTokens.driverOn(TABLET).subject(driver.toString()).bearer())
                .header(KEY, UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(content));
    }

    private ResultActions close(Closer closer) throws Exception {
        String content = "{\"endOdometerKm\":1010}";
        if (closer == Closer.DRIVER) {
            return asDriver("/api/v1/driver/shifts/" + shift + "/close", content);
        }
        return mvc.perform(post("/api/v1/shifts/" + shift + "/close")
                .header(HttpHeaders.AUTHORIZATION,
                        TestTokens.tokenFor("FLEET_MANAGER").subject(UUID.randomUUID().toString()).bearer())
                .header(KEY, UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(content));
    }

    private String shiftStatus() {
        return jdbc.queryForObject("SELECT status FROM fidju.shifts WHERE id = ?", String.class, shift);
    }

    /** Course de l'app {@code TERMINEE} du service, 500 XOF dus, au mode prévu et à l'échéance donnés. */
    private UUID insertRide(String plannedMethod, UUID passenger, Instant deadline) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, mobile_payment_deadline_at, price_estimate_id, passenger_id, created_at,"
                        + " started_at) VALUES (?, 'APP', 'TERMINEE', 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, ?, ?, ?, ?, now(),"
                        + " now())",
                id,
                driver,
                VEHICLE,
                shift,
                fare,
                plannedMethod,
                deadline == null ? null : Timestamp.from(deadline),
                UUID.randomUUID(),
                passenger);
        return id;
    }
}
