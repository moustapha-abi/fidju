package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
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
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.TestTrackingSettings;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;
import sn.fidju.shared.RealtimeMessage;
import sn.fidju.tracking.AlertMessages.AlertData;

/**
 * Alerte « sortie de zone » (L1-TRK-03, partie 3a) de bout en bout : positions envoyées par {@code submitPositions},
 * zone de service insérée directement, publication {@code ALERT_RAISED} sur {@code /topic/alerts}. Vraie base
 * PostgreSQL avec TimescaleDB et PostGIS (Testcontainers). Journaux du cœur et de Spring JDBC en {@code DEBUG} pendant
 * chaque test : aucune coordonnée ne doit y apparaître. Coordonnées fictives, reconnaissables.
 *
 * <p>Zone de test : le carré de -1 à 1 degré de latitude et de longitude.
 */
@SpringBootTest(properties = {
    "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER
})
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class OutOfZoneIntegrationTests {

    private static final String ALERTS_TOPIC = "/topic/alerts";
    private static final List<String> DEBUG_LOGGERS = List.of("sn.fidju", "org.springframework.jdbc");

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-00000000f501");
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-00000000f601");
    private static final UUID AWA = UUID.fromString("0190d0a0-0000-7000-8000-00000000f701");
    private static final UUID ZONE = UUID.fromString("0190d0a0-0000-7000-8000-00000000f801");

    /** Points fictifs : dans le carré (0,51, 0,52) et hors du carré (2,53, 2,54). */
    private static final double[] INSIDE = {0.5123456, 0.5234567};
    private static final double[] OUTSIDE = {2.5345678, 2.5456789};

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private org.springframework.transaction.PlatformTransactionManager transactions;

    @Autowired
    private AlertService alertService;

    @Autowired
    private sn.fidju.fleet.FleetService fleet;

    @Autowired
    private sn.fidju.driver.ShiftQueries shiftQueries;

    @Autowired
    private AlertRepository alertRepository;

    @Autowired
    private LoggingSystem loggingSystem;

    @MockitoSpyBean
    private SimpMessagingTemplate broker;

    private Instant t0;
    private UUID shift;

    @BeforeEach
    void anOpenShiftInsideAServiceZone() {
        emptyTables();
        TestTrackingSettings.set(10);
        t0 = Instant.now().truncatedTo(ChronoUnit.MILLIS).minusSeconds(3600);
        jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status,"
                + " created_at) VALUES (?, 'ZG-OOZ-1', 'Bajaj RE', 3, 0, 'ACTIVE', now())", V1);
        TestTablets.insert(jdbc, T1, V1);
        Timestamp at = Timestamp.from(t0.minus(1, ChronoUnit.DAYS));
        jdbc.update("INSERT INTO fidju.users (id, phone_number, first_name, last_name, roles, enabled, created_at,"
                        + " created_by_id, updated_at, updated_by_id)"
                        + " VALUES (?, ?, ?, ?, ARRAY['DRIVER']::varchar(20)[], true, ?, ?, ?, ?)",
                AWA, "+221770009902", "Awa", "Diatta", at, AWA, at, AWA);
        shift = UUID.randomUUID();
        jdbc.update("INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                        + " VALUES (?, ?, ?, 'OPEN', ?::timestamptz, 0)",
                shift, AWA, V1, t0.toString());
        insertServiceZone();
        DEBUG_LOGGERS.forEach(logger -> loggingSystem.setLogLevel(logger, LogLevel.DEBUG));
    }

    @AfterEach
    void emptyTables() {
        TestTrackingSettings.clear();
        DEBUG_LOGGERS.forEach(logger -> loggingSystem.setLogLevel(logger, null));
        jdbc.update("DELETE FROM fidju.alerts");
        jdbc.update("DELETE FROM fidju.zones");
        jdbc.update("DELETE FROM fidju.tracking_idempotent_requests");
        jdbc.update("DELETE FROM fidju.vehicle_positions WHERE vehicle_id = ?", V1);
        jdbc.update("DELETE FROM fidju.shifts WHERE vehicle_id = ?", V1);
        jdbc.update("DELETE FROM fidju.tablets WHERE id = ?", T1);
        jdbc.update("DELETE FROM fidju.vehicles WHERE id = ?", V1);
        jdbc.update("DELETE FROM fidju.users WHERE id = ?", AWA);
    }

    @Test
    void leavingTheZoneDuringAShiftRaisesAnOpenAlertPublishedOnTheAlertsTopic(CapturedOutput output) throws Exception {
        submit(point(60, INSIDE), point(120, OUTSIDE));

        Map<String, Object> alert = jdbc.queryForMap("SELECT type, status, vehicle_id, driver_id, shift_id, ride_id,"
                + " ST_Y(position::geometry) AS lat, ST_X(position::geometry) AS lng, position_recorded_at,"
                + " acknowledged_at, resolved_at FROM fidju.alerts");
        assertThat(alert.get("type")).isEqualTo("OUT_OF_ZONE");
        assertThat(alert.get("status")).isEqualTo("OPEN");
        assertThat(alert.get("vehicle_id")).isEqualTo(V1);
        assertThat(alert.get("driver_id")).isEqualTo(AWA);
        assertThat(alert.get("shift_id")).isEqualTo(shift);
        assertThat(alert.get("ride_id")).isNull();
        assertThat((Double) alert.get("lat")).isEqualTo(OUTSIDE[0], org.assertj.core.api.Assertions.offset(1e-9));
        assertThat((Double) alert.get("lng")).isEqualTo(OUTSIDE[1], org.assertj.core.api.Assertions.offset(1e-9));
        assertThat(instant(alert.get("position_recorded_at"))).isEqualTo(t0.plusSeconds(120));
        assertThat(alert.get("acknowledged_at")).isNull();
        assertThat(alert.get("resolved_at")).isNull();

        // ALERT_RAISED sur /topic/alerts, avec la vue de getAlert.
        List<RealtimeMessage> raised = published();
        assertThat(raised).hasSize(1);
        assertThat(raised.get(0).type()).isEqualTo("ALERT_RAISED");
        AlertData data = (AlertData) raised.get(0).data();
        assertThat(data.alert().type()).isEqualTo(AlertType.OUT_OF_ZONE);
        assertThat(data.alert().status()).isEqualTo(AlertStatus.OPEN);

        // Visible au back-office par la liste des alertes.
        mvc.perform(get("/api/v1/alerts?status=OPEN")
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.tokenFor("OPERATOR").subject(UUID.randomUUID().toString()).bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].type").value("OUT_OF_ZONE"))
                .andExpect(jsonPath("$.items[0].positionRecordedAt").value(t0.plusSeconds(120).toString()));

        String logs = output.getAll();
        assertThat(logs).contains("sortie de zone", V1.toString(), shift.toString());
        assertThat(logs).doesNotContain("5123456", "5234567", "5345678", "5456789", "Awa", "Diatta");
    }

    @Test
    void successiveBatchesWhileOutsideRaiseASingleAlert() throws Exception {
        submit(point(60, INSIDE), point(120, OUTSIDE));
        submit(point(180, OUTSIDE));
        submit(point(240, OUTSIDE), point(300, OUTSIDE));

        assertThat(count()).isEqualTo(1);
        assertThat(published()).hasSize(1);
    }

    /** Décision du 19 novembre 2026 : une seule alerte ouverte par service, même après un retour dans la zone. */
    @Test
    void twoSuccessiveExitsWithoutAcknowledgementRaiseASingleAlert() throws Exception {
        submit(point(60, INSIDE), point(120, OUTSIDE));
        submit(point(180, INSIDE));
        assertThat(count()).isEqualTo(1);
        submit(point(240, OUTSIDE));

        assertThat(alertTimes()).containsExactly(t0.plusSeconds(120));
        assertThat(count("status = 'OPEN'")).isEqualTo(1);
        assertThat(published()).hasSize(1);
    }

    /** Sortie, accusé de réception, retour dans la zone, nouvelle sortie : deux alertes. */
    @Test
    void exitThenAcknowledgementThenNewExitRaiseTwoAlerts() throws Exception {
        submit(point(60, INSIDE), point(120, OUTSIDE));
        acknowledgeTheOpenAlert(150);
        submit(point(180, INSIDE));
        assertThat(count()).isEqualTo(1);
        submit(point(240, OUTSIDE));

        assertThat(alertTimes()).containsExactly(t0.plusSeconds(120), t0.plusSeconds(240));
        assertThat(count("status = 'ACKNOWLEDGED'")).isEqualTo(1);
        assertThat(count("status = 'OPEN'")).isEqualTo(1);
        assertThat(raised()).hasSize(2);
    }

    /** L'accusé ne fait pas sortir le véhicule une seconde fois : tant qu'il reste hors zone, rien de plus. */
    @Test
    void acknowledgingWhileStillOutsideRaisesNothingUntilANewExit() throws Exception {
        submit(point(60, INSIDE), point(120, OUTSIDE));
        acknowledgeTheOpenAlert(150);
        submit(point(180, OUTSIDE), point(240, OUTSIDE));

        assertThat(count()).isEqualTo(1);
        assertThat(raised()).hasSize(1);
    }

    /** Deux sorties dans le même lot, sans accusé entre elles : une seule alerte, à la première. */
    @Test
    void twoExitsInTheSameBatchRaiseASingleAlert() throws Exception {
        submit(point(60, INSIDE), point(120, OUTSIDE), point(180, INSIDE), point(240, OUTSIDE));

        assertThat(alertTimes()).containsExactly(t0.plusSeconds(120));
        assertThat(published()).hasSize(1);
    }

    /**
     * Lot de positions mis en mémoire pendant une coupure, renvoyé en désordre alors que l'alerte du service est encore
     * ouverte : il contient une vraie nouvelle sortie (240 s) et ne crée aucun doublon.
     */
    @Test
    void aBatchResentAfterAnOutageWhileTheAlertIsOpenRaisesNoDuplicate() throws Exception {
        submit(point(60, INSIDE), point(120, OUTSIDE));
        assertThat(count()).isEqualTo(1);

        submit(point(300, OUTSIDE), point(180, INSIDE), point(240, OUTSIDE), point(150, OUTSIDE));

        assertThat(alertTimes()).containsExactly(t0.plusSeconds(120));
        assertThat(published()).hasSize(1);
    }

    /**
     * Lot 1 hors zone à +60 s et +180 s ; lot 2 tardif dans la zone à +120 s : le point de +180 s devient une sortie,
     * mais l'alerte de +60 s est encore ouverte : une seule alerte.
     */
    @Test
    void aLateInsidePointDoesNotRaiseASecondAlertWhileTheFirstIsOpen() throws Exception {
        submit(point(60, OUTSIDE), point(180, OUTSIDE));
        assertThat(count()).isEqualTo(1);

        submit(point(120, INSIDE));

        assertThat(alertTimes()).containsExactly(t0.plusSeconds(60));
        assertThat(published()).hasSize(1);
    }

    /** Même lots, mais l'alerte de +60 s est accusée avant le lot tardif : deux alertes, la seconde au point de +180 s. */
    @Test
    void aLateInsidePointMakesTheStoredFollowingPointOutsideAnExitOnceTheFirstAlertIsAcknowledged() throws Exception {
        submit(point(60, OUTSIDE), point(180, OUTSIDE));
        assertThat(count()).isEqualTo(1);
        acknowledgeTheOpenAlert(100);

        submit(point(120, INSIDE));

        List<Map<String, Object>> rows = jdbc.queryForList("SELECT position_recorded_at,"
                + " ST_Y(position::geometry) AS lat, ST_X(position::geometry) AS lng FROM fidju.alerts"
                + " ORDER BY position_recorded_at");
        assertThat(rows).hasSize(2);
        assertThat(instant(rows.get(0).get("position_recorded_at"))).isEqualTo(t0.plusSeconds(60));
        assertThat(instant(rows.get(1).get("position_recorded_at"))).isEqualTo(t0.plusSeconds(180));
        assertThat((Double) rows.get(1).get("lat")).isEqualTo(OUTSIDE[0], org.assertj.core.api.Assertions.offset(1e-9));
        assertThat((Double) rows.get(1).get("lng")).isEqualTo(OUTSIDE[1], org.assertj.core.api.Assertions.offset(1e-9));
        assertThat(raised()).hasSize(2);
    }

    @Test
    void aLateInsidePointBeforeAStoredPointInsideRaisesNothing() throws Exception {
        submit(point(60, INSIDE), point(180, INSIDE));

        submit(point(120, INSIDE));

        assertThat(count()).isZero();
        assertThat(published()).isEmpty();
    }

    @Test
    void withoutAnyServiceZoneNoAlertIsRaised() throws Exception {
        jdbc.update("DELETE FROM fidju.zones");

        submit(point(60, OUTSIDE), point(120, OUTSIDE));

        assertThat(count()).isZero();
        assertThat(published()).isEmpty();
    }

    @Test
    void aZoneOfAnotherTypeIsNotTheServiceZone() throws Exception {
        jdbc.update("UPDATE fidju.zones SET type = 'FORBIDDEN'");

        submit(point(60, OUTSIDE));

        assertThat(count()).isZero();
    }

    /** Lot renvoyé après une coupure, en désordre : l'alerte porte l'heure de mesure du premier point hors zone. */
    @Test
    void anUnorderedBatchRaisesTheAlertAtTheMeasuredTimeOfTheFirstPointOutside() throws Exception {
        submit(point(300, OUTSIDE), point(180, OUTSIDE), point(120, OUTSIDE), point(60, INSIDE));

        List<Timestamp> times = jdbc.queryForList(
                "SELECT position_recorded_at FROM fidju.alerts", Timestamp.class);
        assertThat(times).extracting(Timestamp::toInstant).containsExactly(t0.plusSeconds(120));
    }

    /** Lot rejoué (nouvelle clé d'idempotence, mêmes points) : doublons de positions, aucune alerte de plus. */
    @Test
    void aReplayedBatchCreatesNoDuplicate() throws Exception {
        submit(point(60, INSIDE), point(120, OUTSIDE), point(180, INSIDE), point(240, OUTSIDE));
        assertThat(count()).isEqualTo(1);

        submit(point(60, INSIDE), point(120, OUTSIDE), point(180, INSIDE), point(240, OUTSIDE));

        assertThat(count()).isEqualTo(1);
        assertThat(published()).hasSize(1);
    }

    /** Même rejeu après l'accusé de réception : les points déjà enregistrés ne sont pas réexaminés. */
    @Test
    void aBatchReplayedAfterTheAcknowledgementCreatesNoDuplicate() throws Exception {
        submit(point(60, INSIDE), point(120, OUTSIDE), point(180, INSIDE), point(240, OUTSIDE));
        acknowledgeTheOpenAlert();

        submit(point(60, INSIDE), point(120, OUTSIDE), point(180, INSIDE), point(240, OUTSIDE));

        assertThat(count()).isEqualTo(1);
        assertThat(raised()).hasSize(1);
    }

    @Test
    void aRefusedBatchRaisesNoAlert() throws Exception {
        // Lot refusé (service inconnu, 404) : rien n'est enregistré, aucune alerte, aucun message.
        String body = "{\"shiftId\":\"" + UUID.randomUUID() + "\",\"points\":[" + point(60, OUTSIDE) + "]}";
        mvc.perform(post("/api/v1/tracking/positions")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.driverOn(T1).subject(AWA.toString()).bearer())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isNotFound());

        assertThat(count()).isZero();
        assertThat(published()).isEmpty();
    }

    /** Un doublon (même heure de mesure) de coordonnées différentes ne crée rien et ne déplace rien. */
    @Test
    void aDuplicateWithOtherCoordinatesRaisesNothingAndMovesNothing() throws Exception {
        submit(point(60, INSIDE));

        submit(point(60, OUTSIDE));

        assertThat(count()).isZero();
        assertThat(published()).isEmpty();
        Map<String, Object> stored = jdbc.queryForMap("SELECT ST_Y(point::geometry) AS lat,"
                + " ST_X(point::geometry) AS lng FROM fidju.vehicle_positions WHERE vehicle_id = ?", V1);
        assertThat((Double) stored.get("lat")).isEqualTo(INSIDE[0], org.assertj.core.api.Assertions.offset(1e-9));
        assertThat((Double) stored.get("lng")).isEqualTo(INSIDE[1], org.assertj.core.api.Assertions.offset(1e-9));
    }

    /** Isolement par service : aucun point du service précédent n'est pris comme point précédent. */
    @Test
    void aNewShiftIsIndependentOfThePreviousOne() throws Exception {
        submit(point(60, INSIDE), point(120, OUTSIDE));
        assertThat(count()).isEqualTo(1);
        jdbc.update("UPDATE fidju.shifts SET status = 'CLOSED', closed_by_role = 'DRIVER', ended_at = ?::timestamptz, end_odometer_km = 10"
                + " WHERE id = ?", t0.plusSeconds(150).toString(), shift);
        UUID second = UUID.randomUUID();
        jdbc.update("INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                        + " VALUES (?, ?, ?, 'OPEN', ?::timestamptz, 0)",
                second, AWA, V1, t0.plusSeconds(200).toString());

        // Le service 1 a fini hors zone, le service 2 commence dans la zone : aucune alerte.
        submit(second, point(260, INSIDE));
        assertThat(count()).isEqualTo(1);

        submit(second, point(320, OUTSIDE));

        assertThat(count()).isEqualTo(2);
        Map<String, Object> alert = jdbc.queryForMap("SELECT position_recorded_at, ST_Y(position::geometry) AS lat"
                + " FROM fidju.alerts WHERE shift_id = ?", second);
        assertThat(instant(alert.get("position_recorded_at"))).isEqualTo(t0.plusSeconds(320));
        assertThat((Double) alert.get("lat")).isEqualTo(OUTSIDE[0], org.assertj.core.api.Assertions.offset(1e-9));
    }

    /**
     * Cas discriminant de l'isolement : le service 1 finit hors zone et le premier point du service 2 est lui aussi hors
     * zone. Une lecture du point précédent dans le service 1 y verrait un point hors zone et ne créerait aucune alerte ;
     * dans le service 2, il n'y a pas de point précédent, c'est une sortie.
     */
    @Test
    void aFirstPointOutsideInANewShiftRaisesOneAlertOfThatShift() throws Exception {
        submit(point(60, INSIDE), point(120, OUTSIDE));
        assertThat(count()).isEqualTo(1);
        jdbc.update("UPDATE fidju.shifts SET status = 'CLOSED', closed_by_role = 'DRIVER', ended_at = ?::timestamptz, end_odometer_km = 10"
                + " WHERE id = ?", t0.plusSeconds(150).toString(), shift);
        UUID second = UUID.randomUUID();
        jdbc.update("INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                        + " VALUES (?, ?, ?, 'OPEN', ?::timestamptz, 0)",
                second, AWA, V1, t0.plusSeconds(200).toString());

        submit(second, point(260, OUTSIDE));

        assertThat(count()).isEqualTo(2);
        List<Map<String, Object>> ofSecond = jdbc.queryForList("SELECT position_recorded_at,"
                + " ST_Y(position::geometry) AS lat, ST_X(position::geometry) AS lng"
                + " FROM fidju.alerts WHERE shift_id = ?", second);
        assertThat(ofSecond).hasSize(1);
        assertThat(instant(ofSecond.get(0).get("position_recorded_at"))).isEqualTo(t0.plusSeconds(260));
        assertThat((Double) ofSecond.get(0).get("lat"))
                .isEqualTo(OUTSIDE[0], org.assertj.core.api.Assertions.offset(1e-9));
        assertThat((Double) ofSecond.get(0).get("lng"))
                .isEqualTo(OUTSIDE[1], org.assertj.core.api.Assertions.offset(1e-9));
        assertThat(count()).isEqualTo(2);
    }

    @Test
    void theAlertAddsNothingToTheModulithPublicationRegistry() throws Exception {
        int before = jdbc.queryForObject("SELECT count(*) FROM fidju.event_publication", Integer.class);

        submit(point(60, INSIDE), point(120, OUTSIDE));

        assertThat(count()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.event_publication", Integer.class))
                .isEqualTo(before);
    }

    /** Deux lots identiques du même véhicule envoyés en même temps : une seule alerte. */
    @Test
    void twoConcurrentIdenticalBatchesRaiseASingleAlert() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<Void> send = () -> {
                submit(point(60, INSIDE), point(120, OUTSIDE));
                return null;
            };
            Future<Void> first = pool.submit(send);
            Future<Void> second = pool.submit(send);
            first.get(30, TimeUnit.SECONDS);
            second.get(30, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertThat(count()).isEqualTo(1);
        assertThat(published()).hasSize(1);
    }

    /** Deux lots différents du même service, chacun avec sa sortie, envoyés en même temps : une seule alerte ouverte. */
    @Test
    void twoConcurrentBatchesWithDifferentExitsRaiseASingleOpenAlert() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Void> first = pool.submit(() -> {
                submit(point(60, INSIDE), point(120, OUTSIDE));
                return null;
            });
            Future<Void> second = pool.submit(() -> {
                submit(point(180, INSIDE), point(240, OUTSIDE));
                return null;
            });
            first.get(30, TimeUnit.SECONDS);
            second.get(30, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertThat(count()).isEqualTo(1);
        assertThat(count("status = 'OPEN'")).isEqualTo(1);
        assertThat(published()).hasSize(1);
    }

    /**
     * Sortie mesurée avant le dernier accusé (+200 s), arrivée après lui : pas d'alerte. Cas du point plus ancien de la
     * même excursion : alerte à +180 s (premier point du service, hors zone), accusée à +200 s, puis lot tardif dans la
     * zone à +60 s et hors zone à +120 s.
     */
    @Test
    void anOlderPointOfTheSameExcursionArrivingAfterTheAcknowledgementRaisesNothing() throws Exception {
        submit(point(180, OUTSIDE));
        assertThat(count()).isEqualTo(1);
        acknowledgeTheOpenAlert(200);

        submit(point(60, INSIDE), point(120, OUTSIDE));

        assertThat(alertTimes()).containsExactly(t0.plusSeconds(180));
        assertThat(raised()).hasSize(1);
    }

    /** Lot tardif dont la sortie (+180 s) est mesurée avant l'accusé (+200 s) : aucune alerte de plus. */
    @Test
    void aLateExitMeasuredBeforeTheAcknowledgementRaisesNothing() throws Exception {
        submit(point(60, OUTSIDE), point(180, OUTSIDE));
        acknowledgeTheOpenAlert(200);

        submit(point(120, INSIDE));

        assertThat(alertTimes()).containsExactly(t0.plusSeconds(60));
        assertThat(raised()).hasSize(1);
    }

    /** Vraie nouvelle sortie après l'accusé : nouvelle alerte, même arrivée dans un lot tardif et en désordre. */
    @Test
    void aNewExitMeasuredAfterTheAcknowledgementRaisesANewAlertEvenInALateBatch() throws Exception {
        submit(point(60, INSIDE), point(120, OUTSIDE));
        acknowledgeTheOpenAlert(150);

        submit(point(300, OUTSIDE), point(240, INSIDE), point(180, OUTSIDE));

        // +180 s suit +120 s hors zone : pas une sortie ; +300 s suit +240 s dans la zone : sortie après l'accusé.
        assertThat(alertTimes()).containsExactly(t0.plusSeconds(120), t0.plusSeconds(300));
        assertThat(raised()).hasSize(2);
    }

    private void closeShift(long secondsAfterStart) {
        jdbc.update("UPDATE fidju.shifts SET status = 'CLOSED', closed_by_role = 'DRIVER', ended_at = ?::timestamptz, end_odometer_km = 10"
                + " WHERE id = ?", t0.plusSeconds(secondsAfterStart).toString(), shift);
    }

    /** Service clos : des points mesurés pendant le service et reçus après sa fermeture créent une alerte. */
    @Test
    void positionsReceivedAfterTheClosingOfTheShiftRaiseOneAlert() throws Exception {
        closeShift(200);

        submit(point(60, INSIDE), point(120, OUTSIDE));

        assertThat(alertTimes()).containsExactly(t0.plusSeconds(120));
        assertThat(raised()).hasSize(1);
    }

    /** Service clos, alerte déjà créée par un premier lot : un second lot hors zone ne crée rien, même après un retour. */
    @Test
    void aSecondBatchAfterTheClosingRaisesNoSecondAlert() throws Exception {
        closeShift(300);
        submit(point(60, INSIDE), point(120, OUTSIDE));
        assertThat(count()).isEqualTo(1);

        submit(point(180, INSIDE), point(240, OUTSIDE));

        assertThat(alertTimes()).containsExactly(t0.plusSeconds(120));
        assertThat(raised()).hasSize(1);
    }

    /** Deux sorties dans un même lot reçu après la fermeture : une alerte. */
    @Test
    void twoExitsInOneBatchAfterTheClosingRaiseASingleAlert() throws Exception {
        closeShift(400);

        submit(point(60, INSIDE), point(120, OUTSIDE), point(180, INSIDE), point(240, OUTSIDE));

        assertThat(alertTimes()).containsExactly(t0.plusSeconds(120));
    }

    /** Service clos, alerte accusée avant la fermeture : une vraie nouvelle sortie mesurée après l'accusé alerte. */
    @Test
    void aNewExitMeasuredAfterTheAcknowledgementRaisesAnAlertEvenWhenTheShiftIsClosed() throws Exception {
        submit(point(60, INSIDE), point(120, OUTSIDE));
        acknowledgeTheOpenAlert(150);
        closeShift(200);

        submit(point(160, INSIDE), point(190, OUTSIDE));

        assertThat(alertTimes()).containsExactly(t0.plusSeconds(120), t0.plusSeconds(190));
        assertThat(raised()).hasSize(2);
    }

    /** Service clos dont l'alerte est restée ouverte : aucune nouvelle alerte. */
    @Test
    void aClosedShiftWithAnOpenAlertRaisesNothing() throws Exception {
        submit(point(60, INSIDE), point(120, OUTSIDE));
        closeShift(200);

        submit(point(160, INSIDE), point(190, OUTSIDE));

        assertThat(count()).isEqualTo(1);
        assertThat(count("status = 'OPEN'")).isEqualTo(1);
    }

    /**
     * Fermeture du service (même verrous que {@code closeShift} : véhicule puis service) et envoi de positions en même
     * temps, répété : jamais d'interblocage ni d'erreur, et une seule alerte, que le lot passe avant ou après la
     * fermeture.
     */
    @Test
    void closingTheShiftWhileThePositionsAreStoredNeitherDeadlocksNorDuplicates() throws Exception {
        org.springframework.transaction.support.TransactionTemplate tx =
                new org.springframework.transaction.support.TransactionTemplate(transactions);
        for (int round = 0; round < 8; round++) {
            emptyAlertsAndPositions();
            jdbc.update("UPDATE fidju.shifts SET status = 'OPEN', closed_by_role = NULL, ended_at = NULL, end_odometer_km = NULL WHERE id = ?",
                    shift);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
            try {
                Future<Void> positions = pool.submit(() -> {
                    go.await();
                    submit(point(60, INSIDE), point(120, OUTSIDE));
                    return null;
                });
                Future<Void> closing = pool.submit(() -> {
                    go.await();
                    tx.executeWithoutResult(status -> {
                        closingLocks();
                        jdbc.update("UPDATE fidju.shifts SET status = 'CLOSED', closed_by_role = 'DRIVER', ended_at = now(),"
                                + " end_odometer_km = 10 WHERE id = ?", shift);
                    });
                    return null;
                });
                go.countDown();
                positions.get(30, TimeUnit.SECONDS);
                closing.get(30, TimeUnit.SECONDS);
            } finally {
                pool.shutdownNow();
            }
            assertThat(count()).as("tour %d", round).isEqualTo(1);
        }
    }

    /**
     * Croisement accusé non validé / insertion : l'accusé de l'alerte (transaction A) n'est pas encore validé quand un
     * lot tardif (transaction B) arrive avec une sortie mesurée avant l'accusé. L'accusé prend le verrou du véhicule de
     * la création : B attend la validation de A, puis réévalue ses conditions sur l'alerte accusée et n'ouvre rien.
     */
    @Test
    void anAcknowledgementNotYetCommittedHoldsBackAnExitMeasuredBeforeIt() throws Exception {
        submit(point(60, INSIDE), point(120, OUTSIDE));
        UUID alertId = jdbc.queryForObject(
                "SELECT id FROM fidju.alerts WHERE type = 'OUT_OF_ZONE'", UUID.class);
        org.springframework.transaction.support.TransactionTemplate tx =
                new org.springframework.transaction.support.TransactionTemplate(transactions);
        java.util.concurrent.CountDownLatch acknowledged = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Void> acknowledging = pool.submit(() -> {
                tx.executeWithoutResult(status -> {
                    alertService.acknowledge(
                            new AlertReader(UUID.randomUUID(), java.util.Set.of(sn.fidju.account.Role.OPERATOR)),
                            alertId, AlertAcknowledgement.NONE);
                    acknowledged.countDown();
                    try {
                        release.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });
                return null;
            });
            assertThat(acknowledged.await(30, TimeUnit.SECONDS)).isTrue();
            Future<Void> late = pool.submit(() -> {
                submit(point(150, INSIDE), point(180, OUTSIDE));
                return null;
            });
            Thread.sleep(1500);
            // L'insertion attend la validation de l'accusé.
            assertThat(late.isDone()).isFalse();
            release.countDown();
            acknowledging.get(30, TimeUnit.SECONDS);
            late.get(30, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }

        assertThat(alertTimes()).containsExactly(t0.plusSeconds(120));
        assertThat(count("status = 'ACKNOWLEDGED'")).isEqualTo(1);
        assertThat(count("status = 'OPEN'")).isZero();
        assertThat(raised()).hasSize(1);
    }

    /** Même croisement sur un service clos : l'alerte existe déjà, rien n'est créé quel que soit l'ordre. */
    @Test
    void anAcknowledgementNotYetCommittedOnAClosedShiftHoldsBackTheCreation() throws Exception {
        submit(point(60, INSIDE), point(120, OUTSIDE));
        closeShift(300);
        UUID alertId = jdbc.queryForObject(
                "SELECT id FROM fidju.alerts WHERE type = 'OUT_OF_ZONE'", UUID.class);
        org.springframework.transaction.support.TransactionTemplate tx =
                new org.springframework.transaction.support.TransactionTemplate(transactions);
        java.util.concurrent.CountDownLatch acknowledged = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Void> acknowledging = pool.submit(() -> {
                tx.executeWithoutResult(status -> {
                    alertService.acknowledge(
                            new AlertReader(UUID.randomUUID(), java.util.Set.of(sn.fidju.account.Role.OPERATOR)),
                            alertId, AlertAcknowledgement.NONE);
                    acknowledged.countDown();
                    try {
                        release.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });
                return null;
            });
            assertThat(acknowledged.await(30, TimeUnit.SECONDS)).isTrue();
            Future<Void> late = pool.submit(() -> {
                submit(point(150, INSIDE), point(180, OUTSIDE));
                return null;
            });
            Thread.sleep(1500);
            assertThat(late.isDone()).isFalse();
            release.countDown();
            acknowledging.get(30, TimeUnit.SECONDS);
            late.get(30, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }

        assertThat(count()).isEqualTo(1);
        assertThat(count("status = 'ACKNOWLEDGED'")).isEqualTo(1);
    }

    /** L'accusé attend la création en cours (verrou du véhicule tenu), puis passe : l'ordre inverse du croisement. */
    @Test
    void anAcknowledgementWaitsForAnInFlightCreation() throws Exception {
        submit(point(60, INSIDE), point(120, OUTSIDE));
        org.springframework.transaction.support.TransactionTemplate tx =
                new org.springframework.transaction.support.TransactionTemplate(transactions);
        java.util.concurrent.CountDownLatch locked = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Void> creating = pool.submit(() -> {
                tx.executeWithoutResult(status -> {
                    alertRepository.lockOutOfZone(V1);
                    locked.countDown();
                    try {
                        release.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });
                return null;
            });
            assertThat(locked.await(30, TimeUnit.SECONDS)).isTrue();
            Future<Void> acknowledging = pool.submit(() -> {
                acknowledgeTheOpenAlert();
                return null;
            });
            Thread.sleep(1500);
            assertThat(acknowledging.isDone()).isFalse();
            release.countDown();
            creating.get(30, TimeUnit.SECONDS);
            acknowledging.get(30, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }

        assertThat(count("status = 'ACKNOWLEDGED'")).isEqualTo(1);
    }

    /**
     * Accusé, lot tardif et fermeture du service en même temps, répété : jamais d'interblocage ni d'erreur, et une seule
     * alerte, accusée (la sortie du lot tardif est mesurée avant l'accusé), quel que soit l'ordre.
     */
    @Test
    void acknowledgementPositionsAndClosingTogetherNeitherDeadlockNorDuplicate() throws Exception {
        org.springframework.transaction.support.TransactionTemplate tx =
                new org.springframework.transaction.support.TransactionTemplate(transactions);
        for (int round = 0; round < 8; round++) {
            emptyAlertsAndPositions();
            jdbc.update("UPDATE fidju.shifts SET status = 'OPEN', closed_by_role = NULL, ended_at = NULL, end_odometer_km = NULL WHERE id = ?",
                    shift);
            submit(point(60, INSIDE), point(120, OUTSIDE));
            ExecutorService pool = Executors.newFixedThreadPool(3);
            java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
            try {
                Future<Void> acknowledging = pool.submit(() -> {
                    go.await();
                    acknowledgeTheOpenAlert();
                    return null;
                });
                Future<Void> positions = pool.submit(() -> {
                    go.await();
                    submit(point(150, INSIDE), point(180, OUTSIDE));
                    return null;
                });
                Future<Void> closing = pool.submit(() -> {
                    go.await();
                    tx.executeWithoutResult(status -> {
                        closingLocks();
                        jdbc.update("UPDATE fidju.shifts SET status = 'CLOSED', closed_by_role = 'DRIVER', ended_at = now(),"
                                + " end_odometer_km = 10 WHERE id = ?", shift);
                    });
                    return null;
                });
                go.countDown();
                acknowledging.get(30, TimeUnit.SECONDS);
                positions.get(30, TimeUnit.SECONDS);
                closing.get(30, TimeUnit.SECONDS);
            } finally {
                pool.shutdownNow();
            }
            assertThat(count()).as("tour %d", round).isEqualTo(1);
            assertThat(count("status = 'ACKNOWLEDGED'")).as("tour %d", round).isEqualTo(1);
        }
    }

    /**
     * Verrous de la fermeture réelle ({@code ShiftService#close}) : véhicule par {@code FleetService#lockVehicle}
     * ({@code FOR NO KEY UPDATE}, mode d'Hibernate pour {@code PESSIMISTIC_WRITE}), puis service par
     * {@code ShiftQueries#lockShift} ; pas de {@code FOR UPDATE} brut sur le véhicule, qui entrerait en conflit avec le
     * {@code FOR KEY SHARE} des insertions de positions et d'alertes (clé étrangère) et créerait un cycle.
     */
    private void closingLocks() {
        fleet.lockVehicle(V1);
        shiftQueries.lockShift(shift);
    }

    /**
     * Ordre « lot d'abord » : le lot tient la ligne du service puis le {@code FOR KEY SHARE} du véhicule que prennent
     * ses insertions, avant que la fermeture ne démarre ; la fermeture prend le véhicule sans attendre (modes
     * compatibles), attend le service, puis passe à la validation du lot : pas d'interblocage.
     */
    @Test
    void aBatchHoldingTheShiftFirstDoesNotDeadlockWithTheClosing() throws Exception {
        org.springframework.transaction.support.TransactionTemplate tx =
                new org.springframework.transaction.support.TransactionTemplate(transactions);
        java.util.concurrent.CountDownLatch holding = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Void> batch = pool.submit(() -> {
                tx.executeWithoutResult(status -> {
                    shiftQueries.lockShift(shift);
                    jdbc.queryForObject("SELECT id FROM fidju.vehicles WHERE id = ? FOR KEY SHARE", UUID.class, V1);
                    holding.countDown();
                    try {
                        release.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });
                return null;
            });
            assertThat(holding.await(30, TimeUnit.SECONDS)).isTrue();
            Future<Void> closing = pool.submit(() -> {
                tx.executeWithoutResult(status -> {
                    closingLocks();
                    jdbc.update("UPDATE fidju.shifts SET status = 'CLOSED', closed_by_role = 'DRIVER', ended_at = now(),"
                            + " end_odometer_km = 10 WHERE id = ?", shift);
                });
                return null;
            });
            Thread.sleep(1500);
            assertThat(closing.isDone()).isFalse();
            release.countDown();
            batch.get(30, TimeUnit.SECONDS);
            closing.get(30, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }

        assertThat(jdbc.queryForObject("SELECT status FROM fidju.shifts WHERE id = ?", String.class, shift))
                .isEqualTo("CLOSED");
    }

    private void emptyAlertsAndPositions() {
        jdbc.update("DELETE FROM fidju.alerts");
        jdbc.update("DELETE FROM fidju.vehicle_positions WHERE vehicle_id = ?", V1);
        jdbc.update("DELETE FROM fidju.tracking_idempotent_requests");
    }

    /** Le filet de la base, sans passer par la détection : une seconde alerte ouverte du service est refusée. */
    @Test
    void theDatabaseRefusesASecondOpenAlertOfTheSameShift() {
        String insert = "INSERT INTO fidju.alerts (id, type, status, vehicle_id, driver_id, shift_id, created_at)"
                + " VALUES (?, 'OUT_OF_ZONE', ?, ?, ?, ?, now())";
        jdbc.update(insert, UUID.randomUUID(), "OPEN", V1, AWA, shift);

        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> jdbc.update(insert, UUID.randomUUID(), "OPEN", V1, AWA, shift))
                .isInstanceOf(org.springframework.dao.DuplicateKeyException.class);
    }

    /** Une alerte « sortie de zone » sans service n'existe pas. */
    @Test
    void anOutOfZoneAlertWithoutShiftIsRefusedByTheDatabase() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO fidju.alerts (id, type, status, vehicle_id, driver_id, created_at)"
                                + " VALUES (?, 'OUT_OF_ZONE', 'OPEN', ?, ?, now())", UUID.randomUUID(), V1, AWA))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    /** Messages {@code ALERT_RAISED} seulement : l'accusé de réception publie {@code ALERT_UPDATED} sur le même sujet. */
    private List<RealtimeMessage> raised() {
        return published().stream().filter(message -> "ALERT_RAISED".equals(message.type())).toList();
    }

    private List<RealtimeMessage> published() {
        ArgumentCaptor<RealtimeMessage> captor = ArgumentCaptor.forClass(RealtimeMessage.class);
        verify(broker, atLeast(0)).convertAndSend(eq(ALERTS_TOPIC), captor.capture());
        return captor.getAllValues();
    }

    private void insertServiceZone() {
        jdbc.update("INSERT INTO fidju.zones (id, name, type, geometry, created_at, updated_at)"
                + " VALUES (?, 'Zone de test', 'SERVICE', ST_MakeEnvelope(-1, -1, 1, 1, 4326)::geography,"
                + " now(), now())", ZONE);
    }

    /** Lot envoyé par le chauffeur depuis la tablette du véhicule, avec une nouvelle clé d'idempotence. */
    private void submit(String... points) throws Exception {
        submit(shift, points);
    }

    private void submit(UUID shiftId, String... points) throws Exception {
        String body = "{\"shiftId\":\"" + shiftId + "\",\"points\":[" + String.join(",", points) + "]}";
        mvc.perform(post("/api/v1/tracking/positions")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.driverOn(T1).subject(AWA.toString()).bearer())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());
    }

    private String point(long secondsAfterStart, double[] latLng) {
        return "{\"recordedAt\":\"" + t0.plusSeconds(secondsAfterStart) + "\",\"point\":{\"lat\":" + latLng[0]
                + ",\"lng\":" + latLng[1] + "},\"source\":\"TABLET\"}";
    }

    private int count() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.alerts WHERE type = 'OUT_OF_ZONE'", Integer.class);
    }

    private int count(String condition) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM fidju.alerts WHERE type = 'OUT_OF_ZONE' AND " + condition, Integer.class);
    }

    /** Heures de mesure du point de sortie des alertes, de la plus ancienne à la plus récente. */
    private List<Instant> alertTimes() {
        return jdbc.queryForList(
                        "SELECT position_recorded_at FROM fidju.alerts WHERE type = 'OUT_OF_ZONE'"
                                + " ORDER BY position_recorded_at", Timestamp.class)
                .stream().map(Timestamp::toInstant).toList();
    }

    /**
     * Accusé de réception par un opérateur, par l'API, de l'unique alerte « sortie de zone » ouverte, puis daté de
     * {@code secondsAfterStart} secondes après le début du service (l'horloge des tests est celle du serveur, les
     * positions sont mesurées une heure plus tôt) ; la création de l'alerte est ramenée à cet instant au plus tard
     * (contrainte {@code alerts_acknowledged_at_ck}).
     */
    private void acknowledgeTheOpenAlert(long secondsAfterStart) throws Exception {
        UUID id = acknowledgeTheOpenAlert();
        Instant at = t0.plusSeconds(secondsAfterStart);
        jdbc.update("UPDATE fidju.alerts SET created_at = LEAST(created_at, ?::timestamptz),"
                + " acknowledged_at = ?::timestamptz WHERE id = ?", at.toString(), at.toString(), id);
    }

    /** Accusé de réception par un opérateur, par l'API, de l'unique alerte « sortie de zone » ouverte. */
    private UUID acknowledgeTheOpenAlert() throws Exception {
        UUID id = jdbc.queryForObject(
                "SELECT id FROM fidju.alerts WHERE type = 'OUT_OF_ZONE' AND status = 'OPEN'", UUID.class);
        mvc.perform(post("/api/v1/alerts/" + id + "/acknowledge")
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.tokenFor("OPERATOR").subject(UUID.randomUUID().toString()).bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"comment\":\"Pris en charge\"}"))
                .andExpect(status().isOk());
        return id;
    }

    private static Instant instant(Object value) {
        return value instanceof Timestamp timestamp ? timestamp.toInstant() : ((OffsetDateTime) value).toInstant();
    }
}
