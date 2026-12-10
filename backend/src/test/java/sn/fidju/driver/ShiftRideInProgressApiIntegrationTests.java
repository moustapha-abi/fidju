package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Refus {@code 409 RIDE_IN_PROGRESS} de {@code closeShift} (L1-DRV-01, issue #605, contrat 3.22.1) de bout en bout dans
 * le cœur : jetons signés localement, courses écrites en base, vraie base PostgreSQL (Testcontainers). Vérifie le refus
 * pour chaque statut actif, le service resté ouvert sans remise ni relevé de fin, l'ordre des refus du contrat, le rejeu
 * à clé identique et la fermeture permise une fois la course terminée et encaissée.
 *
 * <p><strong>Données de test fictives</strong> : aucune donnée du passager n'existe, les courses sont hélées.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
class ShiftRideInProgressApiIntegrationTests {

    private static final String SHIFTS = "/api/v1/driver/shifts";
    private static final String KEY = "Idempotency-Key";
    private static final Duration DELIVERY_WAIT = Duration.ofSeconds(20);

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000009e2");
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000009f2");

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
                        + " VALUES (?, 'ZG-952', 'Modèle fictif', 3, 1000, 'ACTIVE', now())",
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
        jdbc.update(
                "DELETE FROM fidju.alerts WHERE vehicle_id = ?"
                        + " OR shift_id IN (SELECT id FROM fidju.shifts WHERE vehicle_id = ?)",
                V1,
                V1);
        jdbc.update("DELETE FROM fidju.planned_shift_changes");
        jdbc.update("DELETE FROM fidju.planned_shifts");
        jdbc.update("DELETE FROM fidju.shifts");
    }

    // ---------------------------------------------------------------- refus par statut actif

    @Test
    void anActiveRideRefusesTheClosureAndNothingIsWritten() throws Exception {
        for (String rideStatus : List.of("ACCEPTEE", "SUR_PLACE", "EN_COURSE")) {
            UUID ride = insertRide(rideStatus, null);

            close(UUID.randomUUID(), 1010)
                    .andExpect(status().isConflict())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.code").value("RIDE_IN_PROGRESS"))
                    .andExpect(jsonPath("$.status").value(409))
                    .andExpect(jsonPath("$.type").value("https://fidju.sn/problems/ride-in-progress"))
                    .andExpect(jsonPath("$.pendingWaveRides").doesNotExist());

            assertShiftUntouched();
            jdbc.update("DELETE FROM fidju.ride_events WHERE ride_id = ?", ride);
            jdbc.update("DELETE FROM fidju.rides WHERE id = ?", ride);
        }
    }

    // ---------------------------------------------------------------- ordre des refus

    @Test
    void odometerInvalidComesBeforeRideInProgress() throws Exception {
        insertRide("EN_COURSE", null);

        close(UUID.randomUUID(), 900)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("ODOMETER_INVALID"));
        assertShiftUntouched();
    }

    @Test
    void noOpenShiftComesBeforeRideInProgress() throws Exception {
        close(UUID.randomUUID(), 1010).andExpect(status().isOk());
        insertRide("EN_COURSE", null);

        close(UUID.randomUUID(), 1010)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NO_OPEN_SHIFT"));
    }

    @Test
    void rideInProgressComesBeforeWavePaymentPending() throws Exception {
        insertRide("TERMINEE", Instant.now().plus(5, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.MILLIS));
        insertRide("EN_COURSE", null);

        close(UUID.randomUUID(), 1010)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RIDE_IN_PROGRESS"))
                .andExpect(jsonPath("$.pendingWaveRides").doesNotExist());
        assertShiftUntouched();
    }

    // ---------------------------------------------------------------- rejeu idempotent

    /** Le refus est mémorisé : même clé, même réponse, même après la fin de la course. */
    @Test
    void aReplayGivesTheSameRefusalEvenAfterTheRideEnded() throws Exception {
        UUID ride = insertRide("EN_COURSE", null);
        UUID key = UUID.randomUUID();

        MvcResult original = close(key, 1010).andExpect(status().isConflict()).andReturn();
        jdbc.update("UPDATE fidju.rides SET status = 'TERMINEE' WHERE id = ?", ride);

        MvcResult replay = close(key, 1010)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RIDE_IN_PROGRESS"))
                .andReturn();
        assertThat(replay.getResponse().getHeader(ShiftIdempotency.REPLAYED_HEADER))
                .isEqualTo("true");
        assertThat(replay.getResponse().getContentAsString())
                .isEqualTo(original.getResponse().getContentAsString());
        assertShiftUntouched();
    }

    // ---------------------------------------------------------------- fermeture permise

    @Test
    void theClosureIsAllowedOnceTheRideIsFinishedAndPaid() throws Exception {
        UUID ride = insertRide("EN_COURSE", null);
        close(UUID.randomUUID(), 1010).andExpect(status().isConflict());

        jdbc.update("UPDATE fidju.rides SET status = 'TERMINEE' WHERE id = ?", ride);
        as(post("/api/v1/payments/cash")
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rideId\":\"" + ride + "\",\"amountXof\":500}"))
                .andExpect(status().isCreated());

        close(UUID.randomUUID(), 1010).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT status FROM fidju.shifts WHERE id = ?", String.class, shift))
                .isEqualTo("CLOSED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.cash_handovers", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void aFinishedRideDoesNotBlockTheClosure() throws Exception {
        insertRide("TERMINEE", null);

        close(UUID.randomUUID(), 1010).andExpect(status().isOk());
    }

    // ---------------------------------------------------------------- outils

    private void assertShiftUntouched() {
        assertThat(jdbc.queryForObject("SELECT status FROM fidju.shifts WHERE id = ?", String.class, shift))
                .isEqualTo("OPEN");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.cash_handovers", Integer.class)).isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.odometer_readings WHERE shift_id = ? AND source = 'SHIFT_END'",
                        Integer.class,
                        shift))
                .isZero();
    }

    private ResultActions close(UUID key, long endOdometerKm) throws Exception {
        return as(post(SHIFTS + "/" + shift + "/close")
                .header(KEY, key.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"endOdometerKm\":" + endOdometerKm + "}"));
    }

    private ResultActions as(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(
                HttpHeaders.AUTHORIZATION, TestTokens.driverOn(T1).subject(driver.toString()).bearer()));
    }

    /** Course hélée du service au statut donné, 500 XOF dus, prévue en Wave, avec l'échéance donnée (ou aucune). */
    private UUID insertRide(String rideStatus, Instant deadline) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, mobile_payment_deadline_at, created_at, started_at)"
                        + " VALUES (?, 'HELEE', ?, 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'WAVE', ?,"
                        + " now(), now())",
                id,
                rideStatus,
                driver,
                V1,
                shift,
                fare,
                deadline == null ? null : Timestamp.from(deadline));
        return id;
    }
}
