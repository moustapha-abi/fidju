package sn.fidju.safety;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;
import sn.fidju.ride.RideQueries;
import sn.fidju.ride.RideQueries.RideParties;
import sn.fidju.ride.RideStatus;

/**
 * Fermeture de l'alerte de sécurité gardée ({@code HELD_SAFETY_ALERT}) à l'arrivée de l'alerte réelle, par création ou
 * par rejeu idempotent de {@code triggerSafetyAlert} (ADR 0093, point 6 ; L1-DRV-01, L1-SAF-01, issue #783), sur une
 * vraie base PostgreSQL (Testcontainers). Données fictives.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class HeldSafetyAlertClosingIntegrationTests {

    private static final String SAFETY = "/api/v1/safety/alerts";
    private static final String HELD = "/api/v1/tracking/held-driver-actions";

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-000000007901");
    private static final UUID V2 = UUID.fromString("0190d0a0-0000-7000-8000-000000007902");
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-000000007911");
    private static final UUID T2 = UUID.fromString("0190d0a0-0000-7000-8000-000000007912");
    private static final UUID AWA = UUID.fromString("0190d0a0-0000-7000-8000-000000007921");
    private static final UUID BINTA = UUID.fromString("0190d0a0-0000-7000-8000-000000007922");
    private static final UUID SHIFT = UUID.fromString("0190d0a0-0000-7000-8000-000000007931");

    private static final String FIRST_NAME = "Prénomgardefictif";
    private static final String LAST_NAME = "Nomgardefictif";

    @Autowired
    private MockMvc mvc;

    @MockitoSpyBean
    private RideQueries rideQueries;

    @Autowired
    private JdbcTemplate jdbc;

    private Instant now;
    private int reports;

    @BeforeEach
    void fleetAndDrivers() {
        cleanup();
        now = Instant.now().truncatedTo(ChronoUnit.MILLIS).minusSeconds(3600);
        reports = 0;
        vehicle(V1, "ZG-HSC-1");
        vehicle(V2, "ZG-HSC-2");
        TestTablets.insert(jdbc, T1, V1);
        TestTablets.insert(jdbc, T2, V2);
        driver(AWA, "+221770007921");
        driver(BINTA, "+221770007922");
        jdbc.update("INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                + " VALUES (?, ?, ?, 'OPEN', now(), 0)", SHIFT, AWA, V1);
    }

    @AfterEach
    void cleanup() {
        jdbc.update("DELETE FROM fidju.alerts WHERE driver_id IN (?, ?)", AWA, BINTA);
        jdbc.update("DELETE FROM fidju.rides WHERE driver_id = ? OR shift_id = ?", AWA, SHIFT);
        jdbc.update("DELETE FROM fidju.safety_idempotent_requests WHERE caller_id IN (?, ?)", AWA, BINTA);
        jdbc.update("DELETE FROM fidju.tracking_idempotent_requests WHERE operation IN"
                + " ('reportHeldDriverActions', 'acknowledgeAlert')");
        jdbc.update("DELETE FROM fidju.shifts WHERE id = ?", SHIFT);
        jdbc.update("DELETE FROM fidju.tablets WHERE id IN (?, ?)", T1, T2);
        jdbc.update("DELETE FROM fidju.vehicles WHERE id IN (?, ?)", V1, V2);
        jdbc.update("DELETE FROM fidju.users WHERE id IN (?, ?)", AWA, BINTA);
    }

    @ParameterizedTest
    @ValueSource(strings = {"OPEN", "ACKNOWLEDGED"})
    void theRealAlertClosesTheHeldOne(String state, CapturedOutput output) throws Exception {
        report(T1, AWA, 1);
        UUID held = current(T1, AWA);
        if ("ACKNOWLEDGED".equals(state)) {
            acknowledge(held);
        }

        UUID safety = created(trigger(UUID.randomUUID(), ride()));

        assertClosedBy(held, safety);
        assertThat(output.getAll())
                .contains("Alerte " + held + " (alerte de sécurité gardée) fermée par l'alerte " + safety
                        + ", auteur : cœur.")
                .doesNotContain("+22177", "770007921", FIRST_NAME, LAST_NAME);
    }

    @ParameterizedTest
    @ValueSource(strings = {"OPEN", "ACKNOWLEDGED"})
    void theReplayOfALostResponseClosesTheHeldOneAndNoLossIsReportedAfterwards(String state) throws Exception {
        UUID ride = ride();
        UUID key = UUID.randomUUID();
        UUID safety = created(trigger(key, ride));
        // Réponse perdue : le téléphone compte toujours l'alerte comme gardée.
        report(T1, AWA, 1);
        UUID held = current(T1, AWA);
        if ("ACKNOWLEDGED".equals(state)) {
            acknowledge(held);
        }

        trigger(key, ride)
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"));

        assertClosedBy(held, safety);
        assertThat(safetyAlerts()).isEqualTo(1);
        report(T1, AWA, 0);
        assertClosedBy(held, safety);
        assertThat(heldAlerts()).isEqualTo(1);
    }

    @Test
    void aReplayWithoutHeldAlertChangesNothing() throws Exception {
        UUID ride = ride();
        UUID key = UUID.randomUUID();
        created(trigger(key, ride));

        trigger(key, ride).andExpect(status().isCreated());

        assertThat(heldAlerts()).isZero();
        assertThat(safetyAlerts()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(ints = {404, 409})
    void theReplayOfAMemorizedRefusalClosesNothing(int refusal) throws Exception {
        UUID ride = refusal == 404 ? UUID.randomUUID() : ride();
        if (refusal == 409) {
            jdbc.update("UPDATE fidju.rides SET status = 'TERMINEE' WHERE id = ?", ride);
        }
        UUID key = UUID.randomUUID();
        trigger(key, ride).andExpect(status().is(refusal));
        report(T1, AWA, 1);
        UUID held = current(T1, AWA);

        trigger(key, ride)
                .andExpect(status().is(refusal))
                .andExpect(header().string("Idempotent-Replayed", "true"));

        assertUntouched(held, "OPEN", null);
    }

    @Test
    void alertsWaitingForTheAcknowledgementAreNeitherClosedNorChanged() throws Exception {
        UUID ride = ride();
        UUID key = UUID.randomUUID();
        report(T1, AWA, 1);
        UUID lost = current(T1, AWA);
        report(T1, AWA, 0);
        assertUntouched(lost, "OPEN", "NO_LONGER_HELD");

        created(trigger(key, ride));
        assertUntouched(lost, "OPEN", "NO_LONGER_HELD");
        trigger(key, ride).andExpect(status().isCreated());
        assertUntouched(lost, "OPEN", "NO_LONGER_HELD");
    }

    @Test
    void theAlertsOfAnotherPhoneOrAnotherDriverAreUntouched() throws Exception {
        report(T2, AWA, 1);
        report(T1, BINTA, 1);
        UUID otherPhone = current(T2, AWA);
        UUID otherDriver = current(T1, BINTA);
        UUID ride = ride();
        UUID key = UUID.randomUUID();

        created(trigger(key, ride));
        trigger(key, ride).andExpect(status().isCreated());

        assertUntouched(otherPhone, "OPEN", null);
        assertUntouched(otherDriver, "OPEN", null);
    }

    @Test
    void theReplayFromOnePhoneLeavesTheHeldAlertOfTheSameDriverOnAnotherPhone() throws Exception {
        UUID ride = ride();
        UUID key = UUID.randomUUID();
        UUID safety = created(trigger(key, ride));
        report(T1, AWA, 1);
        report(T2, AWA, 1);
        UUID onFirst = current(T1, AWA);
        UUID onSecond = current(T2, AWA);

        trigger(key, ride).andExpect(status().isCreated());

        assertClosedBy(onFirst, safety);
        assertUntouched(onSecond, "OPEN", null);
    }

    @Test
    void anAlertRaisedByThePassengerClosesNothing() throws Exception {
        UUID ride = ride();
        UUID passenger = UUID.randomUUID();
        doReturn(Optional.of(new RideParties(ride, RideStatus.EN_COURSE, passenger, AWA, V1, SHIFT)))
                .when(rideQueries).findParties(ride);
        report(T1, AWA, 1);
        UUID held = current(T1, AWA);
        UUID key = UUID.randomUUID();

        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(post(SAFETY)
                            .header(HttpHeaders.AUTHORIZATION,
                                    TestTokens.tokenFor("PASSENGER").subject(passenger.toString()).bearer())
                            .header("Idempotency-Key", key.toString())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"rideId\":\"" + ride + "\"}"))
                    .andExpect(status().isCreated());
        }

        assertUntouched(held, "OPEN", null);
        jdbc.update("DELETE FROM fidju.alerts WHERE ride_id = ?", ride);
        jdbc.update("DELETE FROM fidju.safety_idempotent_requests WHERE caller_id = ?", passenger);
    }

    // ---------------------------------------------------------------- outils

    private void assertClosedBy(UUID held, UUID safety) {
        Map<String, Object> row = row(held);
        assertThat(row.get("status")).isEqualTo("RESOLVED");
        assertThat(row.get("held_safety_outcome")).isEqualTo("SAFETY_ALERT_RECEIVED");
        assertThat(row.get("safety_alert_id")).isEqualTo(safety);
        assertThat(row.get("resolved_at")).isNotNull();
    }

    private void assertUntouched(UUID held, String status, String outcome) {
        Map<String, Object> row = row(held);
        assertThat(row.get("status")).isEqualTo(status);
        assertThat(row.get("held_safety_outcome")).isEqualTo(outcome);
        assertThat(row.get("safety_alert_id")).isNull();
        assertThat(row.get("resolved_at")).isNull();
    }

    private Map<String, Object> row(UUID alert) {
        return jdbc.queryForMap(
                "SELECT status, held_safety_outcome, safety_alert_id, resolved_at FROM fidju.alerts WHERE id = ?",
                alert);
    }

    private UUID current(UUID tablet, UUID driver) {
        List<UUID> ids = jdbc.queryForList(
                "SELECT id FROM fidju.alerts WHERE type = 'HELD_SAFETY_ALERT' AND tablet_id = ? AND driver_id = ?"
                        + " AND status <> 'RESOLVED' AND held_safety_outcome IS NULL",
                UUID.class, tablet, driver);
        assertThat(ids).hasSize(1);
        return ids.get(0);
    }

    private int heldAlerts() {
        return count("HELD_SAFETY_ALERT");
    }

    private int safetyAlerts() {
        return count("SAFETY");
    }

    private int count(String type) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM fidju.alerts WHERE type = ? AND driver_id = ?", Integer.class, type, AWA);
    }

    /** Signalement de {@code safety} alertes de sécurité gardées pour ce chauffeur, aucune si zéro. */
    private void report(UUID tablet, UUID driver, int safety) throws Exception {
        Instant at = now.plusSeconds(reports++);
        String held = safety == 0
                ? "\"heldActions\":[]"
                : "\"heldActions\":[{\"type\":\"SAFETY_ALERT\",\"count\":" + safety + "}],\"oldestHeldAt\":\"" + now
                        + "\",\"oldestHeldSafetyAlertAt\":\"" + now + "\"";
        String body = "{\"reportedAt\":\"" + at + "\",\"countersStartedAt\":\"" + Instant.parse("2026-01-01T00:00:00Z")
                + "\",\"drivers\":[{\"driverId\":\"" + driver + "\"," + held + ",\"expiredActionTotals\":[]}]}";
        mvc.perform(put(HELD)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.tabletAccount(tablet).subject(UUID.randomUUID().toString()).bearer())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isNoContent());
    }

    private void acknowledge(UUID alert) throws Exception {
        mvc.perform(post("/api/v1/alerts/" + alert + "/acknowledge")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor("OPERATOR").bearer()))
                .andExpect(status().isOk());
    }

    /** Déclenchement par Awa depuis le téléphone {@code T1}. */
    private ResultActions trigger(UUID key, UUID ride) throws Exception {
        return mvc.perform(post(SAFETY)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.driverOn(T1).subject(AWA.toString()).bearer())
                .header("Idempotency-Key", key.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"rideId\":\"" + ride + "\"}"));
    }

    private static UUID created(ResultActions result) throws Exception {
        String body = result.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(JsonPath.read(body, "$.id"));
    }

    private UUID ride() {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update("INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, customer_phone, customer_name, customer_language, price_estimate_id,"
                        + " created_at, started_at) VALUES (?, 'OPERATEUR', 'EN_COURSE', 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH',"
                        + " '+221700000007', 'Client Fictif', 'fr', ?, now(), now())",
                id, AWA, V1, SHIFT, fare, UUID.randomUUID());
        return id;
    }

    private void vehicle(UUID id, String plate) {
        jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status,"
                + " created_at) VALUES (?, ?, 'Modèle fictif', 3, 0, 'ACTIVE', now())", id, plate);
    }

    private void driver(UUID id, String phone) {
        jdbc.update("INSERT INTO fidju.users (id, phone_number, first_name, last_name, roles, enabled, created_at,"
                        + " created_by_id, updated_at, updated_by_id)"
                        + " VALUES (?, ?, ?, ?, ARRAY['DRIVER']::varchar(20)[], true, now(), ?, now(), ?)",
                id, phone, FIRST_NAME, LAST_NAME, id, id);
    }
}
