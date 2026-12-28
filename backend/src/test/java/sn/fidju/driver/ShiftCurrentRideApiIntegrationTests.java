package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * {@code Shift.currentRideId} (L1-RID-04, contrat 3.23.0) de bout en bout dans le cœur : jetons signés localement,
 * courses écrites en base, vraie base PostgreSQL (Testcontainers). Vérifie la valeur dans {@code getCurrentShift},
 * {@code openShift}, {@code closeShift}, {@code getShiftSummary} et {@code listShifts} : chacun des trois statuts actifs,
 * {@code null} sans course, pour une course {@code TERMINEE}, pour un service fermé, et la course d'un autre chauffeur
 * jamais rendue.
 *
 * <p><strong>Données de test fictives</strong> : aucune donnée du passager n'existe, les courses sont hélées.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
class ShiftCurrentRideApiIntegrationTests {

    private static final String SHIFTS = "/api/v1/driver/shifts";
    private static final String KEY = "Idempotency-Key";
    private static final Duration DELIVERY_WAIT = Duration.ofSeconds(20);

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000009e3");
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000009f3");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    private UUID driver;
    private UUID otherDriver;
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
                        + " VALUES (?, 'ZG-953', 'Modèle fictif', 3, 1000, 'ACTIVE', now())",
                V1);
        TestTablets.insert(jdbc, T1, V1);
        TestTablets.ensureRoleTablet(jdbc);
        driver = UUID.randomUUID();
        otherDriver = UUID.randomUUID();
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

    // ---------------------------------------------------------------- getCurrentShift

    @Test
    void theCurrentShiftDesignatesTheRideInEachActiveStatus() throws Exception {
        for (String rideStatus : List.of("ACCEPTEE", "SUR_PLACE", "EN_COURSE")) {
            UUID ride = insertRide(rideStatus, driver, shift);

            current().andExpect(status().isOk()).andExpect(jsonPath("$.currentRideId").value(ride.toString()));

            deleteRide(ride);
        }
    }

    @Test
    void theCurrentShiftHasNoRideWithoutAnActiveRide() throws Exception {
        current().andExpect(status().isOk()).andExpect(jsonPath("$.currentRideId").value((Object) null));
    }

    @Test
    void aFinishedRideAwaitingPaymentIsNeverDesignated() throws Exception {
        insertRide("TERMINEE", driver, shift);

        current().andExpect(status().isOk()).andExpect(jsonPath("$.currentRideId").value((Object) null));
    }

    @Test
    void theRideOfAnotherDriverIsNeverDesignated() throws Exception {
        insertRide("EN_COURSE", otherDriver, shift);

        current().andExpect(status().isOk()).andExpect(jsonPath("$.currentRideId").value((Object) null));
    }

    // ---------------------------------------------------------------- openShift

    @Test
    void openShiftGivesNoRideAndAReplayGivesTheStoredResponse() throws Exception {
        jdbc.update("DELETE FROM fidju.shifts");
        UUID key = UUID.randomUUID();

        String first = as(post(SHIFTS)
                        .header(KEY, key.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"startOdometerKm\":1000}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.currentRideId").value((Object) null))
                .andReturn()
                .getResponse()
                .getContentAsString();
        UUID newShift = jdbc.queryForObject("SELECT id FROM fidju.shifts", UUID.class);
        insertRide("ACCEPTEE", driver, newShift);

        // Rejeu : réponse mémorisée de la première exécution, inchangée même si une course existe maintenant.
        String replay = as(post(SHIFTS)
                        .header(KEY, key.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"startOdometerKm\":1000}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.currentRideId").value((Object) null))
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(replay).isEqualTo(first);
    }

    // ---------------------------------------------------------------- closeShift et getShiftSummary

    @Test
    void theClosingSummaryHasNoRide() throws Exception {
        insertRide("TERMINEE", driver, shift);

        as(post(SHIFTS + "/" + shift + "/close")
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"endOdometerKm\":1010}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shift.status").value("CLOSED"))
                .andExpect(jsonPath("$.shift.currentRideId").value((Object) null));
    }

    @Test
    void theSummaryOfAnOpenShiftFollowsTheRuleOfTheCurrentShift() throws Exception {
        UUID ride = insertRide("EN_COURSE", driver, shift);

        summary().andExpect(status().isOk()).andExpect(jsonPath("$.shift.currentRideId").value(ride.toString()));
    }

    @Test
    void theSummaryOfAClosedShiftHasNoRide() throws Exception {
        jdbc.update(
                "UPDATE fidju.shifts SET status = 'CLOSED', closed_by_role = 'DRIVER', ended_at = '2026-11-05T18:00:00Z', end_odometer_km = 1010"
                        + " WHERE id = ?",
                shift);
        insertRide("EN_COURSE", driver, shift);

        summary().andExpect(status().isOk()).andExpect(jsonPath("$.shift.currentRideId").value((Object) null));
    }

    // ---------------------------------------------------------------- listShifts

    @Test
    void theListMixesOpenAndClosedShifts() throws Exception {
        UUID closedShift = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, ended_at, start_odometer_km,"
                        + " end_odometer_km, closed_by_role) VALUES (?, ?, ?, 'CLOSED', '2026-11-04T06:00:00Z',"
                        + " '2026-11-04T18:00:00Z', 900, 1000, 'DRIVER')",
                closedShift,
                driver,
                V1);
        UUID ride = insertRide("SUR_PLACE", driver, shift);

        mvc.perform(get("/api/v1/shifts")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor("FLEET_MANAGER").bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.id == '" + shift + "')].currentRideId")
                        .value(ride.toString()))
                .andExpect(jsonPath("$.items[?(@.id == '" + closedShift + "')].currentRideId")
                        .value((Object) null));
    }

    // ---------------------------------------------------------------- outils

    private ResultActions current() throws Exception {
        return as(get(SHIFTS + "/current"));
    }

    private ResultActions summary() throws Exception {
        return as(get("/api/v1/shifts/" + shift + "/summary"));
    }

    private ResultActions as(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(
                HttpHeaders.AUTHORIZATION, TestTokens.driverOn(T1).subject(driver.toString()).bearer()));
    }

    private void deleteRide(UUID ride) {
        jdbc.update("DELETE FROM fidju.ride_events WHERE ride_id = ?", ride);
        jdbc.update("DELETE FROM fidju.rides WHERE id = ?", ride);
    }

    /** Course hélée du chauffeur donné au statut donné, 500 XOF dus, prévue en espèces. */
    private UUID insertRide(String rideStatus, UUID rideDriver, UUID rideShift) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, created_at, started_at)"
                        + " VALUES (?, 'HELEE', ?, 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH',"
                        + " now(), now())",
                id,
                rideStatus,
                rideDriver,
                V1,
                rideShift,
                fare);
        return id;
    }
}
