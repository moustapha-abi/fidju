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
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.TestTrackingSettings;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;
import sn.fidju.driver.OpenShift;
import sn.fidju.driver.ShiftPeriod;
import sn.fidju.driver.ShiftQueries;
import sn.fidju.shared.IdGenerator;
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
    "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER
})
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class, AlertTestClockConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class SilentTabletIntegrationTests {

    static final int THRESHOLD_SECONDS = 300;

    /** Attente maximale des tests de concurrence, en secondes : une borne, jamais une pause. */
    private static final long WAIT_SECONDS = 10;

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

    /** Position fictive d'un service précédent : elle ne doit jamais devenir la position de l'alerte (option B). */
    private static final double PREVIOUS_LAT = 0.0012345;
    private static final double PREVIOUS_LNG = 0.006789;

    /** Positions fictives du service en cours. */
    private static final double CURRENT_LAT = 0.0021;
    private static final double CURRENT_LNG = 0.0031;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private SilentTabletAlerts silentTablets;

    @Autowired
    private SettableClock clock;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private LoggingSystem loggingSystem;

    @Autowired
    private ShiftQueries shiftQueries;

    @Autowired
    private PositionRepository positionRepository;

    @Autowired
    private AlertRepository alertRepository;

    @Autowired
    private TrackingSettingsStore trackingSettings;

    @Autowired
    private IdGenerator ids;

    @Autowired
    private AlertMessages alertMessages;

    private Instant t0;

    @BeforeEach
    void fleet() {
        emptyTables();
        TestTrackingSettings.set(10, THRESHOLD_SECONDS);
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
        TestTrackingSettings.clear();
        DEBUG_LOGGERS.forEach(logger -> loggingSystem.setLogLevel(logger, null));
        jdbc.update("DELETE FROM fidju.alerts");
        // Une zone de service laissée par une autre classe ferait naître des alertes OUT_OF_ZONE (L1-TRK-03) :
        // ce test n'en suppose aucune.
        jdbc.update("DELETE FROM fidju.zones");
        jdbc.update("DELETE FROM fidju.tracking_idempotent_requests");
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
        jdbc.update("DELETE FROM fidju.vehicle_positions WHERE vehicle_id IN (?, ?)", V1, V2);
        jdbc.update("DELETE FROM fidju.planned_shift_changes");
        jdbc.update("DELETE FROM fidju.planned_shifts");
        jdbc.update(
                "DELETE FROM fidju.cash_handovers WHERE shift_id IN"
                        + " (SELECT id FROM fidju.shifts WHERE vehicle_id IN (?, ?))",
                V1, V2);
        jdbc.update("DELETE FROM fidju.shifts WHERE vehicle_id IN (?, ?)", V1, V2);
        jdbc.update("DELETE FROM fidju.tablets WHERE id = ?", T1);
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings WHERE vehicle_id IN (?, ?)", V1, V2);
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

    /**
     * Le délai vient des paramètres de suivi saisis, lus à chaque vérification (L1-TRK-01, partie 2) : jamais saisis,
     * aucune alerte même après des jours de silence ; saisi, l'alerte naît au-delà du délai ; une nouvelle valeur vaut
     * dès la vérification suivante.
     */
    @Test
    void theEnteredThresholdDecidesAndAChangeAppliesFromTheNextCheck() {
        insertShift(AWA, V1, t0.minusSeconds(3600), null);
        clock.advance(Duration.ofDays(3));

        TestTrackingSettings.clear();
        assertThat(silentTablets.detect()).isZero();
        assertThat(count()).isZero();

        // Délai saisi à plus de 3 jours : le silence ne l'atteint pas.
        TestTrackingSettings.set(10, 4 * 24 * 3600);
        assertThat(silentTablets.detect()).isZero();
        assertThat(count()).isZero();

        // Délai ramené à THRESHOLD_SECONDS : l'alerte naît à la vérification suivante.
        TestTrackingSettings.set(10, THRESHOLD_SECONDS);
        assertThat(silentTablets.detect()).isEqualTo(1);
        assertThat(count()).isEqualTo(1);
    }

    /**
     * Option B, décision du product owner titulaire du 6 novembre 2026 : la position d'un service précédent du véhicule
     * (qui peut être celle d'un autre chauffeur) n'est jamais reprise dans l'alerte ; le service en cours n'ayant encore
     * aucune position, l'alerte est créée sans position ni heure de mesure. La « Flotte en direct » (ADR 0044) n'est pas
     * concernée : elle montre toujours cette dernière position en service.
     */
    @Test
    void thePositionOfAPreviousShiftIsNeverTakenIntoTheAlert(CapturedOutput output) throws Exception {
        UUID previous = insertShift(AWA, V1, t0.minusSeconds(7200), t0.minusSeconds(3700));
        insertPosition(V1, t0.minusSeconds(3800), t0.minusSeconds(3790), previous, PREVIOUS_LAT, PREVIOUS_LNG);
        UUID current = insertShift(AWA, V1, t0.minusSeconds(3600), null);

        assertThat(silentTablets.detect()).isEqualTo(1);

        Map<String, Object> alert = jdbc.queryForMap("SELECT shift_id, position IS NULL AS no_position,"
                + " position_recorded_at FROM fidju.alerts");
        assertThat(alert.get("shift_id")).isEqualTo(current);
        assertThat(alert.get("no_position")).isEqualTo(true);
        assertThat(alert.get("position_recorded_at")).isNull();
        // « Flotte en direct » inchangée (ADR 0044) : véhicule silencieux, dernière position du service précédent.
        expectSilent(true);
        mvc.perform(get("/api/v1/tracking/vehicles/" + V1 + "/positions/latest")
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.tokenFor("OPERATOR").subject(UUID.randomUUID().toString()).bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lastPosition.recordedAt").value(t0.minusSeconds(3800).toString()));
        assertThat(output.getAll()).doesNotContain("0012345", "006789");
    }

    /** Le service en cours a des positions : l'alerte reprend la plus récente, pas celle du service précédent. */
    @Test
    void thePositionOfTheCurrentShiftIsTakenIntoTheAlert() {
        UUID previous = insertShift(AWA, V1, t0.minusSeconds(7200), t0.minusSeconds(3700));
        insertPosition(V1, t0.minusSeconds(3800), t0.minusSeconds(3790), previous, PREVIOUS_LAT, PREVIOUS_LNG);
        UUID current = insertShift(AWA, V1, t0.minusSeconds(3600), null);
        insertPosition(V1, t0.minusSeconds(3500), t0.minusSeconds(3490), current, CURRENT_LAT, CURRENT_LNG);
        insertPosition(V1, t0.minusSeconds(3400), t0.minusSeconds(3390), current, CURRENT_LAT, CURRENT_LNG + 0.001);

        assertThat(silentTablets.detect()).isEqualTo(1);

        Map<String, Object> alert = jdbc.queryForMap("SELECT ST_Y(position::geometry) AS lat,"
                + " ST_X(position::geometry) AS lng, position_recorded_at FROM fidju.alerts");
        assertThat((Double) alert.get("lat")).isEqualTo(CURRENT_LAT, org.assertj.core.api.Assertions.offset(1e-9));
        assertThat((Double) alert.get("lng"))
                .isEqualTo(CURRENT_LNG + 0.001, org.assertj.core.api.Assertions.offset(1e-9));
        assertThat(instant(alert.get("position_recorded_at"))).isEqualTo(t0.minusSeconds(3400));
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

        jdbc.update("UPDATE fidju.shifts SET status = 'CLOSED', closed_by_role = 'DRIVER', ended_at = ?::timestamptz, end_odometer_km = 10"
                + " WHERE id = ?", clock.instant().toString(), shift);

        assertThat(jdbc.queryForObject("SELECT status FROM fidju.alerts", String.class)).isEqualTo("OPEN");
    }

    // ---------------------------------------------------------------- concurrence : verrou par véhicule

    /**
     * Réception d'abord : une transaction enregistre une position du service et appelle la fermeture, comme
     * {@code submitPositions}, sans valider ; elle tient le verrou du véhicule (et, par la clé étrangère de la position,
     * un verrou partagé sur la ligne du service). La détection lancée pendant ce temps attend, sur la ligne du service
     * qu'elle revalide d'abord ou sur le verrou du véhicule ; après la validation, elle voit la position et ne crée pas
     * d'alerte. Sans le verrou, elle ne voyait pas la position non validée et laissait une alerte ouverte malgré son
     * arrivée (revue de la PR #203).
     */
    @Test
    void detectionWaitsForPositionsBeingRecordedThenSeesThem() throws Exception {
        UUID shift = insertShift(AWA, V1, t0.minusSeconds(3600), null);
        CountDownLatch recorded = new CountDownLatch(1);
        CountDownLatch commit = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Runnable reception = () -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                insertPosition(V1, t0.minusSeconds(2), t0, shift);
                silentTablets.resolveOnPositions(V1, t0);
                recorded.countDown();
                awaitLatch(commit);
            });
            Future<?> receiving = pool.submit(reception);
            assertThat(recorded.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();

            Callable<Integer> detection = silentTablets::detect;
            Future<Integer> detecting = pool.submit(detection);
            awaitLockWaiters(1);
            assertThat(detecting.isDone()).isFalse();

            commit.countDown();
            receiving.get(WAIT_SECONDS, TimeUnit.SECONDS);
            assertThat(detecting.get(WAIT_SECONDS, TimeUnit.SECONDS)).isZero();
        } finally {
            commit.countDown();
            pool.shutdownNow();
        }
        assertThat(count()).isZero();
        expectSilent(false);
    }

    /**
     * Détection d'abord : une passe de détection tourne dans une transaction de test non validée (sa transaction par
     * véhicule s'y joint) ; elle crée l'alerte et tient la ligne du service puis le verrou du véhicule. Un envoi de
     * positions par {@code submitPositions} pendant ce temps attend (sur la ligne du service à l'insertion de la
     * position, ou sur le verrou du véhicule) ; après la validation de l'alerte, il la voit et la ferme. Sans le
     * verrou, la fermeture ne voyait pas l'alerte non validée, qui restait ouverte.
     */
    @Test
    void positionsWaitForADetectionInProgressThenResolveItsAlert() throws Exception {
        UUID shift = insertShift(AWA, V1, t0.minusSeconds(3600), null);
        CountDownLatch detected = new CountDownLatch(1);
        CountDownLatch commit = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<Integer> detection = () -> new TransactionTemplate(transactionManager).execute(status -> {
                int created = silentTablets.detect();
                detected.countDown();
                awaitLatch(commit);
                return created;
            });
            Future<Integer> detecting = pool.submit(detection);
            assertThat(detected.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();

            Callable<Void> reception = () -> {
                submit(shift, t0.minusSeconds(1));
                return null;
            };
            Future<Void> receiving = pool.submit(reception);
            awaitLockWaiters(1);
            assertThat(receiving.isDone()).isFalse();

            commit.countDown();
            assertThat(detecting.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(1);
            receiving.get(WAIT_SECONDS, TimeUnit.SECONDS);
        } finally {
            commit.countDown();
            pool.shutdownNow();
        }
        assertThat(count()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM fidju.alerts", String.class)).isEqualTo("RESOLVED");
        expectSilent(false);
    }

    // ---------------------------------------------------------------- concurrence : fermeture du service

    /**
     * Service fermé par le vrai chemin ({@code closeShift}) entre la lecture des services ouverts et son examen : la
     * détection travaille sur un instantané périmé, mais la revalidation sous verrou ne trouve plus le service ouvert ;
     * aucune alerte (revue de la PR #203 : sans revalidation, une alerte naissait après la fermeture et bloquait le
     * véhicule).
     */
    @Test
    void aShiftClosedAfterTheSnapshotRaisesNoAlert() throws Exception {
        UUID shift = insertShift(AWA, V1, t0.minusSeconds(3600), null);
        List<ShiftPeriod> snapshot = shiftQueries.openShifts();
        assertThat(snapshot).extracting(ShiftPeriod::shiftId).containsExactly(shift);

        closeShift(shift);

        assertThat(shiftStatus(shift)).isEqualTo("CLOSED");
        assertThat(detectorWithSnapshot(snapshot).detect()).isZero();
        assertThat(count()).isZero();
    }

    /**
     * Service remplacé entre la lecture et l'examen : fermé, puis un nouveau service ouvert par le même chauffeur sur un
     * autre véhicule. Le service de l'instantané n'est pas examiné, même si son chauffeur a de nouveau un service ouvert.
     */
    @Test
    void aShiftReplacedAfterTheSnapshotRaisesNoAlert() throws Exception {
        UUID shift = insertShift(AWA, V1, t0.minusSeconds(3600), null);
        List<ShiftPeriod> snapshot = shiftQueries.openShifts();
        closeShift(shift);
        insertShift(AWA, V2, clock.instant(), null);

        assertThat(detectorWithSnapshot(snapshot).detect()).isZero();
        assertThat(count()).isZero();
    }

    /**
     * Fermeture d'abord : une transaction verrouille la ligne du service ({@code SELECT ... FOR UPDATE}, comme
     * {@code ShiftService.close}) et le ferme, sans valider. La détection lancée pendant ce temps lit encore le service
     * ouvert dans {@code openShifts()} (fermeture non validée), puis attend son verrou ; après la validation, elle ne le
     * trouve plus ouvert et ne crée pas d'alerte.
     */
    @Test
    void detectionWaitsForAClosingShiftThenSkipsIt() throws Exception {
        UUID shift = insertShift(AWA, V1, t0.minusSeconds(3600), null);
        CountDownLatch closed = new CountDownLatch(1);
        CountDownLatch commit = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Runnable closing = () -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                jdbc.queryForObject("SELECT id FROM fidju.shifts WHERE id = ? FOR UPDATE", UUID.class, shift);
                jdbc.update("UPDATE fidju.shifts SET status = 'CLOSED', closed_by_role = 'DRIVER', ended_at = ?::timestamptz,"
                        + " end_odometer_km = 10 WHERE id = ?", clock.instant().toString(), shift);
                closed.countDown();
                awaitLatch(commit);
            });
            Future<?> closingDone = pool.submit(closing);
            assertThat(closed.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();

            Callable<Integer> detection = silentTablets::detect;
            Future<Integer> detecting = pool.submit(detection);
            awaitLockWaiters(1);
            assertThat(detecting.isDone()).isFalse();

            commit.countDown();
            closingDone.get(WAIT_SECONDS, TimeUnit.SECONDS);
            assertThat(detecting.get(WAIT_SECONDS, TimeUnit.SECONDS)).isZero();
        } finally {
            commit.countDown();
            pool.shutdownNow();
        }
        assertThat(count()).isZero();
        assertThat(shiftStatus(shift)).isEqualTo("CLOSED");
    }

    /**
     * Détection d'abord : une passe de détection tourne dans une transaction de test non validée ; elle tient le verrou
     * de ligne du service revalidé et crée l'alerte. Une fermeture par le vrai chemin ({@code closeShift}) lancée
     * pendant ce temps attend ; elle aboutit après la validation de la détection. L'alerte, créée pendant que le service
     * était ouvert, est juste et reste ouverte (la fermeture du service ne ferme pas l'alerte).
     */
    @Test
    void closingWaitsForADetectionInProgress() throws Exception {
        UUID shift = insertShift(AWA, V1, t0.minusSeconds(3600), null);
        CountDownLatch detected = new CountDownLatch(1);
        CountDownLatch commit = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<Integer> detection = () -> new TransactionTemplate(transactionManager).execute(status -> {
                int created = silentTablets.detect();
                detected.countDown();
                awaitLatch(commit);
                return created;
            });
            Future<Integer> detecting = pool.submit(detection);
            assertThat(detected.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();

            Callable<Void> closing = () -> {
                closeShift(shift);
                return null;
            };
            Future<Void> closingDone = pool.submit(closing);
            awaitLockWaiters(1);
            assertThat(closingDone.isDone()).isFalse();
            assertThat(shiftStatus(shift)).isEqualTo("OPEN");

            commit.countDown();
            assertThat(detecting.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(1);
            closingDone.get(WAIT_SECONDS, TimeUnit.SECONDS);
        } finally {
            commit.countDown();
            pool.shutdownNow();
        }
        assertThat(shiftStatus(shift)).isEqualTo("CLOSED");
        assertThat(count()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM fidju.alerts", String.class)).isEqualTo("OPEN");
    }

    // ---------------------------------------------------------------- outils

    /** Attend la levée du loquet, au plus {@value #WAIT_SECONDS} secondes. */
    private static void awaitLatch(CountDownLatch latch) {
        try {
            if (!latch.await(WAIT_SECONDS, TimeUnit.SECONDS)) {
                throw new AssertionError("Loquet non levé à temps.");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    /**
     * Attend que {@code expected} sessions de la base de test attendent un verrou (au plus {@value #WAIT_SECONDS}
     * secondes), lu dans {@code pg_stat_activity} ({@code wait_event_type = 'Lock'}). Le verrou attendu peut être le
     * verrou consultatif « tablette silencieuse » du véhicule ou la ligne du service : la détection prend la ligne du
     * service avant le verrou consultatif, et l'insertion d'une position verrouille en partage la ligne de son service
     * (clé étrangère) avant que la réception ne prenne le verrou consultatif (voir {@link SilentTabletAlerts}).
     */
    private void awaitLockWaiters(int expected) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (lockWaiters() < expected) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("Aucune transaction n'attend de verrou.");
            }
            Thread.sleep(20);
        }
    }

    private int lockWaiters() {
        return jdbc.queryForObject(
                "SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() AND wait_event_type = 'Lock'",
                Integer.class);
    }

    /** Fermeture du service par le vrai chemin, {@code closeShift}, depuis la tablette du véhicule V1. */
    private void closeShift(UUID shift) throws Exception {
        mvc.perform(post("/api/v1/driver/shifts/" + shift + "/close")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.driverOn(T1).subject(AWA.toString()).bearer())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"endOdometerKm\":10}"))
                .andExpect(status().isOk());
    }

    private String shiftStatus(UUID shift) {
        return jdbc.queryForObject("SELECT status FROM fidju.shifts WHERE id = ?", String.class, shift);
    }

    /**
     * Détecteur dont la lecture des services ouverts rend un instantané figé ({@code snapshot}) ; le reste passe par
     * les vrais composants, dont la revalidation sous verrou ({@link ShiftQueries#lockOpenShiftOfDriver}).
     */
    private SilentTabletAlerts detectorWithSnapshot(List<ShiftPeriod> snapshot) {
        ShiftQueries stale = new ShiftQueries() {
            @Override
            public Optional<ShiftPeriod> findShift(UUID shiftId) {
                return shiftQueries.findShift(shiftId);
            }

            @Override
            public List<ShiftPeriod> openShifts() {
                return snapshot;
            }

            @Override
            public Optional<OpenShift> lockOpenShiftOfDriver(UUID driverId) {
                return shiftQueries.lockOpenShiftOfDriver(driverId);
            }

            @Override
            public Optional<ShiftPeriod> lockShift(UUID shiftId) {
                return shiftQueries.lockShift(shiftId);
            }
        };
        return new SilentTabletAlerts(
                stale, positionRepository, alertRepository, trackingSettings, ids, clock, transactionManager,
                alertMessages);
    }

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
                        + " end_odometer_km, closed_by_role)"
                        + " VALUES (?, ?, ?, ?, ?::timestamptz, 0, ?::timestamptz, ?, ?)",
                id,
                driver,
                vehicle,
                endedAt == null ? "OPEN" : "CLOSED",
                startedAt.toString(),
                endedAt == null ? null : endedAt.toString(),
                endedAt == null ? null : 10L,
                endedAt == null ? null : "DRIVER");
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
