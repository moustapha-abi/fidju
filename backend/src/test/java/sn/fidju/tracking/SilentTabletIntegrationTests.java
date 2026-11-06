package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;
import sn.fidju.tracking.AlertTestClockConfiguration.SettableClock;

/**
 * Alerte « tablette silencieuse » (L1-TRK-02, partie 1) de bout en bout dans le cœur, avec une horloge simulée : détection
 * par la tâche ({@link SilentTabletAlerts#detect()}, appelée par le test ; la tâche planifiée ne passe pas pendant les
 * tests), fermeture au retour des positions envoyées par {@code submitPositions}, et {@code silent} dans la vue « Flotte
 * en direct ». Vraie base PostgreSQL avec TimescaleDB et PostGIS (Testcontainers).
 *
 * <p>Délai de {@value #THRESHOLD_SECONDS} secondes : VALEUR D'ESSAI, pas une valeur décidée (issue #202, question 1).
 * Journaux du cœur et de Spring JDBC en {@code DEBUG} pendant chaque test : ni coordonnée ni nom ne doit y apparaître.
 * Coordonnées et noms fictifs, reconnaissables.
 */
@SpringBootTest(properties = {
    "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
    "fidju.tracking.max-batch-size=10",
    "fidju.tracking.silent-tablet-threshold-seconds=300"
})
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class, AlertTestClockConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class SilentTabletIntegrationTests {

    static final int THRESHOLD_SECONDS = 300;

    private static final List<String> DEBUG_LOGGERS = List.of("sn.fidju", "org.springframework.jdbc");

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-00000000e101");
    private static final UUID V2 = UUID.fromString("0190d0a0-0000-7000-8000-00000000e102");
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-00000000e201");
    private static final UUID AWA = UUID.fromString("0190d0a0-0000-7000-8000-00000000e301");

    /** Dernière position en service de V1 : ses décimales ne doivent apparaître dans aucun journal. */
    private static final double LAT = 12.5671234;
    private static final double LNG = -16.2781234;

    /** Position hors service : elle ne doit jamais devenir la position d'une alerte « tablette silencieuse ». */
    private static final double OFF_DUTY_LAT = 12.9876543;
    private static final double OFF_DUTY_LNG = -16.8765432;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private SilentTabletAlerts silentTablets;

    @Autowired
    private SettableClock clock;

    @Autowired
    private LoggingSystem loggingSystem;

    private Instant t0;

    @BeforeEach
    void fleet() {
        emptyTables();
        t0 = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        clock.set(t0);
        insertVehicle(V1, "ZG-SIL-1");
        insertVehicle(V2, "ZG-SIL-2");
        TestTablets.insert(jdbc, T1, V1);
        Timestamp at = Timestamp.from(t0.minus(1, ChronoUnit.DAYS));
        jdbc.update("INSERT INTO fidju.users (id, phone_number, first_name, last_name, roles, enabled, created_at,"
                        + " created_by_id, updated_at, updated_by_id)"
                        + " VALUES (?, ?, ?, ?, ARRAY['DRIVER']::varchar(20)[], true, ?, ?, ?, ?)",
                AWA, "+221770009901", "Awa", "Diatta", at, AWA, at, AWA);
        DEBUG_LOGGERS.forEach(logger -> loggingSystem.setLogLevel(logger, LogLevel.DEBUG));
    }

    @AfterEach
    void emptyTables() {
        DEBUG_LOGGERS.forEach(logger -> loggingSystem.setLogLevel(logger, null));
        jdbc.update("DELETE FROM fidju.alerts");
        jdbc.update("DELETE FROM fidju.tracking_idempotent_requests");
        jdbc.update("DELETE FROM fidju.vehicle_positions WHERE vehicle_id IN (?, ?)", V1, V2);
        jdbc.update("DELETE FROM fidju.planned_shift_changes");
        jdbc.update("DELETE FROM fidju.planned_shifts");
        jdbc.update("DELETE FROM fidju.shifts WHERE vehicle_id IN (?, ?)", V1, V2);
        jdbc.update("DELETE FROM fidju.tablets WHERE id = ?", T1);
        jdbc.update("DELETE FROM fidju.vehicles WHERE id IN (?, ?)", V1, V2);
        jdbc.update("DELETE FROM fidju.users WHERE id = ?", AWA);
    }

    // ---------------------------------------------------------------- détection

    @Test
    void anAlertIsRaisedOnlyAfterTheThresholdSinceTheLastReception(CapturedOutput output) {
        UUID shift = insertShift(AWA, V1, t0.minusSeconds(3600), null);
        insertPosition(V1, t0.minusSeconds(65), t0.minusSeconds(60), shift);

        assertThat(silentTablets.detect()).isZero();
        // Exactement le délai depuis la dernière réception : pas encore.
        clock.set(t0.minusSeconds(60).plusSeconds(THRESHOLD_SECONDS));
        assertThat(silentTablets.detect()).isZero();
        assertThat(count()).isZero();

        clock.advance(Duration.ofMillis(1));
        assertThat(silentTablets.detect()).isEqualTo(1);

        Map<String, Object> alert = jdbc.queryForMap("SELECT type, status, vehicle_id, driver_id, shift_id, ride_id,"
                + " ST_Y(position::geometry) AS lat, ST_X(position::geometry) AS lng, position_recorded_at, created_at,"
                + " acknowledged_at, resolved_at FROM fidju.alerts");
        assertThat(alert.get("type")).isEqualTo("TABLET_SILENT");
        assertThat(alert.get("status")).isEqualTo("OPEN");
        assertThat(alert.get("vehicle_id")).isEqualTo(V1);
        assertThat(alert.get("driver_id")).isEqualTo(AWA);
        assertThat(alert.get("shift_id")).isEqualTo(shift);
        assertThat(alert.get("ride_id")).isNull();
        assertThat((Double) alert.get("lat")).isEqualTo(LAT, org.assertj.core.api.Assertions.offset(1e-9));
        assertThat((Double) alert.get("lng")).isEqualTo(LNG, org.assertj.core.api.Assertions.offset(1e-9));
        assertThat(instant(alert.get("position_recorded_at"))).isEqualTo(t0.minusSeconds(65));
        assertThat(instant(alert.get("created_at"))).isEqualTo(clock.instant());
        assertThat(alert.get("acknowledged_at")).isNull();
        assertThat(alert.get("resolved_at")).isNull();

        String logs = output.getAll();
        assertThat(logs).contains("tablette silencieuse", V1.toString(), shift.toString());
        assertThat(logs).doesNotContain("5671234", "2781234", "Awa", "Diatta");
    }

    @Test
    void onlyOneAlertStaysOpenPerVehicle() {
        insertShift(AWA, V1, t0.minusSeconds(3600), null);
        clock.advance(Duration.ofHours(1));

        assertThat(silentTablets.detect()).isEqualTo(1);
        clock.advance(Duration.ofHours(1));
        assertThat(silentTablets.detect()).isZero();
        assertThat(count()).isEqualTo(1);

        // Accusée, elle n'est toujours pas résolue : pas de seconde alerte.
        jdbc.update("UPDATE fidju.alerts SET status = 'ACKNOWLEDGED', acknowledged_at = created_at,"
                + " acknowledged_by_id = ?, acknowledged_by_role = 'OPERATOR'", UUID.randomUUID());
        clock.advance(Duration.ofHours(1));
        assertThat(silentTablets.detect()).isZero();
        assertThat(count()).isEqualTo(1);
    }

    @Test
    void withoutAnyPositionTheShiftOpeningIsTheReference() {
        insertShift(AWA, V1, t0.minusSeconds(THRESHOLD_SECONDS), null);

        assertThat(silentTablets.detect()).isZero();
        clock.advance(Duration.ofMillis(1));
        assertThat(silentTablets.detect()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT position IS NULL AND position_recorded_at IS NULL FROM fidju.alerts",
                Boolean.class)).isTrue();
    }

    @Test
    void theLastKnownPositionMayComeFromThePreviousShift() {
        UUID previous = insertShift(AWA, V1, t0.minusSeconds(7200), t0.minusSeconds(3700));
        insertPosition(V1, t0.minusSeconds(3800), t0.minusSeconds(3790), previous);
        insertShift(AWA, V1, t0.minusSeconds(3600), null);

        assertThat(silentTablets.detect()).isEqualTo(1);
        assertThat(instant(jdbc.queryForObject("SELECT position_recorded_at FROM fidju.alerts", Object.class)))
                .isEqualTo(t0.minusSeconds(3800));
    }

    @Test
    void noAlertWithoutAnOpenShift() {
        UUID closed = insertShift(AWA, V1, t0.minusSeconds(7200), t0.minusSeconds(3600));
        insertPosition(V1, t0.minusSeconds(3700), t0.minusSeconds(3700), closed);
        clock.advance(Duration.ofDays(1));

        assertThat(silentTablets.detect()).isZero();
        assertThat(count()).isZero();
    }

    @Test
    void aPositionOfAnotherVehicleDoesNotCount() {
        UUID shift = insertShift(AWA, V2, t0.minusSeconds(3600), null);
        insertPosition(V1, t0.minusSeconds(10), t0.minusSeconds(10), null);

        assertThat(silentTablets.detect()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT shift_id FROM fidju.alerts", UUID.class)).isEqualTo(shift);
    }

    /**
     * Une position hors service du véhicule (ADR 0011), reçue après sa dernière position en service, ne repousse pas la
     * référence du délai et n'est jamais la position de l'alerte : seules comptent les positions du service.
     */
    @Test
    void aMoreRecentOffDutyPositionIsIgnored() {
        UUID shift = insertShift(AWA, V1, t0.minusSeconds(3600), null);
        insertPosition(V1, t0.minusSeconds(70), t0.minusSeconds(60), shift);
        insertPosition(V1, t0.minusSeconds(20), t0.minusSeconds(10), null, OFF_DUTY_LAT, OFF_DUTY_LNG);

        // Délai compté depuis la réception de la position en service (t0 - 60 s), pas de la position hors service.
        clock.set(t0.minusSeconds(60).plusSeconds(THRESHOLD_SECONDS));
        assertThat(silentTablets.detect()).isZero();
        clock.advance(Duration.ofMillis(1));
        assertThat(silentTablets.detect()).isEqualTo(1);

        Map<String, Object> alert = jdbc.queryForMap("SELECT ST_Y(position::geometry) AS lat,"
                + " ST_X(position::geometry) AS lng, position_recorded_at FROM fidju.alerts");
        assertThat((Double) alert.get("lat")).isEqualTo(LAT, org.assertj.core.api.Assertions.offset(1e-9));
        assertThat((Double) alert.get("lng")).isEqualTo(LNG, org.assertj.core.api.Assertions.offset(1e-9));
        assertThat(instant(alert.get("position_recorded_at"))).isEqualTo(t0.minusSeconds(70));
    }

    // ---------------------------------------------------------------- fermeture au retour des positions

    @Test
    void positionsBackResolveTheAlertAndSilentFollows(CapturedOutput output) throws Exception {
        UUID shift = insertShift(AWA, V1, t0.minusSeconds(3600), null);
        assertThat(silentTablets.detect()).isEqualTo(1);
        expectSilent(true);

        clock.advance(Duration.ofSeconds(30));
        submit(shift, clock.instant().minusSeconds(5));

        Map<String, Object> alert = jdbc.queryForMap("SELECT status, resolved_at FROM fidju.alerts");
        assertThat(alert.get("status")).isEqualTo("RESOLVED");
        assertThat(instant(alert.get("resolved_at"))).isEqualTo(clock.instant());
        expectSilent(false);
        // La réception vient d'avoir lieu : pas de nouvelle alerte.
        assertThat(silentTablets.detect()).isZero();
        assertThat(output.getAll()).contains("close").doesNotContain("5671234", "2781234", "Awa");
    }

    @Test
    void anAcknowledgedAlertIsResolvedTooAndKeepsItsAcknowledgement() throws Exception {
        UUID shift = insertShift(AWA, V1, t0.minusSeconds(3600), null);
        assertThat(silentTablets.detect()).isEqualTo(1);
        UUID operator = UUID.randomUUID();
        jdbc.update("UPDATE fidju.alerts SET status = 'ACKNOWLEDGED', acknowledged_at = created_at,"
                + " acknowledged_by_id = ?, acknowledged_by_role = 'OPERATOR'", operator);
        expectSilent(true);

        submit(shift, clock.instant().minusSeconds(1));

        Map<String, Object> alert =
                jdbc.queryForMap("SELECT status, resolved_at, acknowledged_by_id FROM fidju.alerts");
        assertThat(alert.get("status")).isEqualTo("RESOLVED");
        assertThat(alert.get("resolved_at")).isNotNull();
        assertThat(alert.get("acknowledged_by_id")).isEqualTo(operator);
        expectSilent(false);
    }

    @Test
    void duplicatePositionsDoNotResolveTheAlert() throws Exception {
        UUID shift = insertShift(AWA, V1, t0.minusSeconds(3600), null);
        Instant recordedAt = t0.minusSeconds(3500);
        submit(shift, recordedAt);
        clock.advance(Duration.ofHours(1));
        assertThat(silentTablets.detect()).isEqualTo(1);

        // Même point renvoyé, nouvelle clé : doublon, aucune position nouvelle.
        submit(shift, recordedAt);

        assertThat(jdbc.queryForObject("SELECT status FROM fidju.alerts", String.class)).isEqualTo("OPEN");
        expectSilent(true);
    }

    @Test
    void theClosedShiftDoesNotCloseTheAlert() {
        UUID shift = insertShift(AWA, V1, t0.minusSeconds(3600), null);
        assertThat(silentTablets.detect()).isEqualTo(1);

        jdbc.update("UPDATE fidju.shifts SET status = 'CLOSED', ended_at = ?::timestamptz, end_odometer_km = 10"
                + " WHERE id = ?", clock.instant().toString(), shift);

        assertThat(jdbc.queryForObject("SELECT status FROM fidju.alerts", String.class)).isEqualTo("OPEN");
    }

    // ---------------------------------------------------------------- outils

    private void expectSilent(boolean silent) throws Exception {
        mvc.perform(get("/api/v1/tracking/vehicles/" + V1 + "/positions/latest")
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.tokenFor("OPERATOR").subject(UUID.randomUUID().toString()).bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.silent").value(silent));
        String list = mvc.perform(get("/api/v1/tracking/vehicles/positions/latest")
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.tokenFor("FLEET_MANAGER").subject(UUID.randomUUID().toString()).bearer()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<Boolean> v1 = com.jayway.jsonpath.JsonPath.read(list, "$.items[?(@.vehicle.id == '" + V1 + "')].silent");
        List<Boolean> v2 = com.jayway.jsonpath.JsonPath.read(list, "$.items[?(@.vehicle.id == '" + V2 + "')].silent");
        assertThat(v1).containsExactly(silent);
        assertThat(v2).containsExactly(false);
    }

    /** Un point envoyé par le chauffeur depuis la tablette du véhicule V1, avec une nouvelle clé d'idempotence. */
    private void submit(UUID shift, Instant recordedAt) throws Exception {
        String body = "{\"shiftId\":\"" + shift + "\",\"points\":[{\"recordedAt\":\"" + recordedAt
                + "\",\"point\":{\"lat\":" + LAT + ",\"lng\":" + LNG + "},\"source\":\"TABLET\"}]}";
        mvc.perform(post("/api/v1/tracking/positions")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.driverOn(T1).subject(AWA.toString()).bearer())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());
    }

    private int count() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.alerts", Integer.class);
    }

    /** Instant d'une colonne {@code timestamptz} lue par {@link JdbcTemplate} ({@link Timestamp} par défaut). */
    static Instant instant(Object value) {
        return value instanceof Timestamp timestamp ? timestamp.toInstant() : ((OffsetDateTime) value).toInstant();
    }

    private void insertVehicle(UUID id, String plate) {
        jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status,"
                + " created_at) VALUES (?, ?, 'Bajaj RE', 3, 0, 'ACTIVE', now())", id, plate);
    }

    /** Service inséré directement, pour fixer ses heures ; fermé si {@code endedAt} est donné. */
    private UUID insertShift(UUID driver, UUID vehicle, Instant startedAt, Instant endedAt) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km, ended_at,"
                        + " end_odometer_km) VALUES (?, ?, ?, ?, ?::timestamptz, 0, ?::timestamptz, ?)",
                id,
                driver,
                vehicle,
                endedAt == null ? "OPEN" : "CLOSED",
                startedAt.toString(),
                endedAt == null ? null : endedAt.toString(),
                endedAt == null ? null : 10L);
        return id;
    }

    /** Position insérée directement ; en service si {@code shiftId} est donné, hors service sinon. */
    private void insertPosition(UUID vehicle, Instant recordedAt, Instant receivedAt, UUID shiftId) {
        insertPosition(vehicle, recordedAt, receivedAt, shiftId, LAT, LNG);
    }

    /** Position insérée directement, à ces coordonnées. */
    private void insertPosition(
            UUID vehicle, Instant recordedAt, Instant receivedAt, UUID shiftId, double lat, double lng) {
        jdbc.update(
                "INSERT INTO fidju.vehicle_positions (vehicle_id, source, recorded_at, received_at, point, on_duty,"
                        + " shift_id) VALUES (?, 'TABLET', ?::timestamptz, ?::timestamptz,"
                        + " ST_SetSRID(ST_MakePoint(?, ?), 4326)::geography, ?, ?)",
                vehicle,
                recordedAt.toString(),
                receivedAt.toString(),
                lng,
                lat,
                shiftId != null,
                shiftId);
    }
}
