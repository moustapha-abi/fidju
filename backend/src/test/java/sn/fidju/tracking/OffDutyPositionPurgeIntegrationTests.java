package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;

/**
 * Conservation des positions hors service (ADR 0022), sur la vraie base PostgreSQL et sous le rôle d'exécution
 * {@code fidju_app} : une position hors service de plus de 7 jours est supprimée, une position à 7 jours pile ou plus
 * récente est gardée, une position en service n'est jamais supprimée, aussi ancienne soit-elle, et les positions d'un
 * véhicule ayant une alerte {@code OFF_DUTY_MOVEMENT} non fermée ou fermée depuis moins de 30 jours sont gardées.
 * Coordonnées de test fictives.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class OffDutyPositionPurgeIntegrationTests {

    /**
     * Dans un futur lointain : les contextes Spring des autres classes de test restent vivants dans la même machine
     * virtuelle, sur la même base, avec leur propre purge à l'horloge réelle ; aucune position de ce test ne doit leur
     * paraître ancienne.
     */
    private static final Instant NOW = Instant.parse("2099-01-31T10:00:00Z");

    /** NOW moins 7 jours. */
    private static final Instant CUTOFF = Instant.parse("2099-01-24T10:00:00Z");

    /** NOW moins 30 jours. */
    private static final Instant ALERT_CUTOFF = Instant.parse("2099-01-01T10:00:00Z");

    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-0000000007a1");
    private static final UUID OTHER_VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-0000000007a2");
    private static final UUID SHIFT = UUID.fromString("0190d0a0-0000-7000-8000-0000000007f1");

    @Autowired
    private OffDutyPositionPurge runningPurge;

    @Autowired
    private OffDutyPositionRetentionProperties properties;

    @Autowired
    private NamedParameterJdbcTemplate namedJdbc;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void vehiclesAndAShift() {
        empty();
        for (UUID vehicle : new UUID[] {VEHICLE, OTHER_VEHICLE}) {
            jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status,"
                            + " created_at) VALUES (?, ?, 'Bajaj', 3, 0, 'ACTIVE', now())",
                    vehicle, "ZG-" + vehicle.toString().substring(31));
        }
        jdbc.update("INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                + " VALUES (?, ?, ?, 'OPEN', now(), 0)", SHIFT, UUID.randomUUID(), VEHICLE);
    }

    @AfterEach
    void empty() {
        jdbc.update("DELETE FROM fidju.vehicle_positions");
        jdbc.update("DELETE FROM fidju.alerts WHERE vehicle_id IN (?, ?)", VEHICLE, OTHER_VEHICLE);
        jdbc.update("DELETE FROM fidju.shifts WHERE vehicle_id IN (?, ?)", VEHICLE, OTHER_VEHICLE);
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings WHERE vehicle_id IN (?, ?)", VEHICLE,
                OTHER_VEHICLE);
        jdbc.update("DELETE FROM fidju.vehicles WHERE id IN (?, ?)", VEHICLE, OTHER_VEHICLE);
    }

    @Test
    void theDefaultRetentionsAreSevenAndThirtyDaysAndTheTaskRunsUnderTheAppRole() {
        assertThat(properties.retention()).isEqualTo(Duration.ofDays(7));
        assertThat(properties.alertRetention()).isEqualTo(Duration.ofDays(30));
        assertThat(jdbc.queryForObject("SELECT current_user", String.class)).isEqualTo("fidju_app");
        assertThat(runningPurge.cutoff(NOW)).isEqualTo(CUTOFF);
        assertThat(runningPurge.alertCutoff(NOW)).isEqualTo(ALERT_CUTOFF);
    }

    @Test
    void anOffDutyPositionOlderThanSevenDaysIsDeletedAndTheOthersAreKept() {
        Instant old = CUTOFF.minusSeconds(1);
        Instant veryOld = CUTOFF.minus(Duration.ofDays(90));
        Instant atTheLimit = CUTOFF;
        Instant recent = NOW.minus(Duration.ofDays(2));
        insertOffDuty(VEHICLE, old);
        insertOffDuty(VEHICLE, veryOld);
        insertOffDuty(VEHICLE, atTheLimit);
        insertOffDuty(VEHICLE, recent);

        assertThat(purgeAt(NOW)).isEqualTo(2);

        assertThat(remaining()).containsExactlyInAnyOrder(atTheLimit, recent);
        // Rien de plus à supprimer : la purge rejouée ne change rien.
        assertThat(purgeAt(NOW)).isZero();
        assertThat(remaining()).hasSize(2);
    }

    @Test
    void anOffDutyPositionOneMicrosecondBeforeTheLimitIsDeletedAndOneAtTheLimitIsKept() {
        insertOffDuty(VEHICLE, CUTOFF.minusNanos(1_000));
        insertOffDuty(VEHICLE, CUTOFF);
        insertOffDuty(VEHICLE, CUTOFF.plusNanos(1_000));

        assertThat(purgeAt(NOW)).isEqualTo(1);

        assertThat(remaining()).containsExactlyInAnyOrder(CUTOFF, CUTOFF.plusNanos(1_000));
    }

    @Test
    void anOnDutyPositionIsNeverDeletedHoweverOldItIs() {
        Instant threeMonthsAndMore = NOW.minus(Duration.ofDays(400));
        insertOnDuty(VEHICLE, threeMonthsAndMore);
        insertOnDuty(VEHICLE, CUTOFF.minusSeconds(1));
        insertOnDuty(VEHICLE, NOW.minus(Duration.ofDays(2)));
        // Une position hors service de la même période, elle, est supprimée : la purge ne confond pas les catégories.
        insertOffDuty(VEHICLE, CUTOFF.minusSeconds(2));
        // Les points en service restent, même longtemps après la limite des 7 jours.
        assertThat(purgeAt(NOW.plus(Duration.ofDays(1000)))).isEqualTo(1);

        assertThat(remaining())
                .containsExactlyInAnyOrder(threeMonthsAndMore, CUTOFF.minusSeconds(1), NOW.minus(Duration.ofDays(2)));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.vehicle_positions WHERE on_duty", Integer.class))
                .isEqualTo(3);
    }

    @Test
    void anOnDutyPositionSharingAChunkWithADeletedOffDutyOneSurvives() {
        // Même instant ancien, même morceau de l'hypertable, deux véhicules : seul le point hors service part.
        Instant old = CUTOFF.minus(Duration.ofHours(1));
        insertOnDuty(VEHICLE, old);
        insertOffDuty(OTHER_VEHICLE, old);

        assertThat(purgeAt(NOW)).isEqualTo(1);

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.vehicle_positions WHERE on_duty AND vehicle_id = ?",
                        Integer.class, VEHICLE))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.vehicle_positions WHERE vehicle_id = ?", Integer.class,
                        OTHER_VEHICLE))
                .isZero();
    }

    @Test
    void offDutyPositionsOfAVehicleWithAnUnresolvedOffDutyMovementAlertAreNeverDeleted() {
        Instant old = NOW.minus(Duration.ofDays(200));
        insertOffDuty(VEHICLE, old);
        insertOffDuty(OTHER_VEHICLE, old);
        insertAlert(VEHICLE, "OFF_DUTY_MOVEMENT", "OPEN", NOW.minus(Duration.ofDays(199)), null);

        // Alerte ouverte, puis prise en charge (non fermée) : les positions du véhicule restent dans les deux cas.
        assertThat(purgeAt(NOW)).isEqualTo(1);
        assertThat(remaining(VEHICLE)).containsExactly(old);
        jdbc.update("UPDATE fidju.alerts SET status = 'ACKNOWLEDGED', acknowledged_at = created_at + interval '1 hour',"
                + " acknowledged_by_id = ?, acknowledged_by_role = 'FLEET_MANAGER' WHERE vehicle_id = ?",
                UUID.randomUUID(), VEHICLE);
        assertThat(purgeAt(NOW.plus(Duration.ofDays(500)))).isZero();
        assertThat(remaining(VEHICLE)).containsExactly(old);
        assertThat(remaining(OTHER_VEHICLE)).isEmpty();
    }

    @Test
    void offDutyPositionsAreKeptThirtyDaysAfterTheAlertIsClosedThenDeleted() {
        Instant old = NOW.minus(Duration.ofDays(60));
        Instant closedAt = ALERT_CUTOFF;
        insertOffDuty(VEHICLE, old);
        insertAlert(VEHICLE, "OFF_DUTY_MOVEMENT", "RESOLVED", old.plusSeconds(60), closedAt);

        // Fermée exactement 30 jours plus tôt : limite gardée.
        assertThat(purgeAt(NOW)).isZero();
        assertThat(remaining(VEHICLE)).containsExactly(old);
        // Fermée depuis plus de 30 jours : la position retombe dans la règle des 7 jours.
        assertThat(purgeAt(NOW.plusSeconds(1))).isEqualTo(1);
        assertThat(remaining(VEHICLE)).isEmpty();
    }

    @Test
    void aPositionMeasuredAfterTheAlertWasClosedIsNotProtectedByIt() {
        Instant beforeClosure = NOW.minus(Duration.ofDays(20));
        Instant closedAt = NOW.minus(Duration.ofDays(15));
        Instant afterClosure = NOW.minus(Duration.ofDays(10));
        insertOffDuty(VEHICLE, beforeClosure);
        insertOffDuty(VEHICLE, afterClosure);
        insertAlert(VEHICLE, "OFF_DUTY_MOVEMENT", "RESOLVED", beforeClosure.minusSeconds(60), closedAt);

        assertThat(purgeAt(NOW)).isEqualTo(1);

        assertThat(remaining(VEHICLE)).containsExactly(beforeClosure);
    }

    @Test
    void anAlertOfAnotherTypeDoesNotProtectOffDutyPositions() {
        Instant old = NOW.minus(Duration.ofDays(20));
        insertOffDuty(VEHICLE, old);
        insertAlert(VEHICLE, "OUT_OF_ZONE", "OPEN", old.plusSeconds(60), null, true);
        insertAlert(VEHICLE, "TABLET_SILENT", "RESOLVED", old.plusSeconds(120), NOW.minus(Duration.ofDays(1)), true);

        assertThat(purgeAt(NOW)).isEqualTo(1);

        assertThat(remaining(VEHICLE)).isEmpty();
    }

    @Test
    void theSimulatedClockDecidesNotTheSystemClock() {
        Instant measured = NOW;
        insertOffDuty(VEHICLE, measured);

        assertThat(purgeAt(NOW.plus(Duration.ofDays(7)))).isZero();
        assertThat(purgeAt(NOW.plus(Duration.ofDays(7)).plusNanos(1_000))).isEqualTo(1);
    }

    @Test
    void theScheduledTaskKeepsRecentOffDutyPositionsAndOnDutyOnes() {
        Instant recent = Instant.now().minus(Duration.ofDays(1)).truncatedTo(ChronoUnit.MICROS);
        Instant onDuty = Instant.now().minus(Duration.ofDays(60)).truncatedTo(ChronoUnit.MICROS);
        // Mesurée il y a 8 jours : la tâche déployée (bean, horloge et propriétés réels) la supprime.
        Instant eightDaysOld = Instant.now().minus(Duration.ofDays(8)).truncatedTo(ChronoUnit.MICROS);
        insertOffDuty(VEHICLE, recent);
        insertOnDuty(VEHICLE, onDuty);
        insertOffDuty(VEHICLE, eightDaysOld);

        runningPurge.purgeOnSchedule();

        // Le nettoyage de fin de test (@AfterEach) vide la table même si une assertion échoue.
        assertThat(remaining()).containsExactlyInAnyOrder(recent, onDuty).doesNotContain(eightDaysOld);
    }

    @Test
    void anOldOffDutyPositionMeasuredAfterAnOpenOffDutyMovementAlertWasCreatedIsKept() {
        Instant alertCreatedAt = NOW.minus(Duration.ofDays(40));
        Instant measuredAfterCreation = NOW.minus(Duration.ofDays(30));
        insertAlert(VEHICLE, "OFF_DUTY_MOVEMENT", "OPEN", alertCreatedAt, null);
        insertOffDuty(VEHICLE, measuredAfterCreation);

        // Alerte non fermée : aucune borne haute (COALESCE), la position de plus de 7 jours est gardée.
        assertThat(purgeAt(NOW)).isZero();

        assertThat(remaining(VEHICLE)).containsExactly(measuredAfterCreation);
    }

    @Test
    void theJournalHoldsNeitherAVehicleIdentifierNorACoordinate(CapturedOutput output) {
        insertOffDuty(VEHICLE, CUTOFF.minus(Duration.ofDays(3)));

        assertThat(purgeAt(NOW)).isEqualTo(1);

        assertThat(output.getAll())
                .contains("1 position(s) hors service supprimée(s)")
                .contains("2099-01-24T10:00:00Z")
                .doesNotContain(VEHICLE.toString())
                .doesNotContain(OTHER_VEHICLE.toString())
                .doesNotContain("ZG-")
                .doesNotContainIgnoringCase("POINT(");
    }

    private int purgeAt(Instant now) {
        return new OffDutyPositionPurge(namedJdbc, properties, Clock.fixed(now, ZoneOffset.UTC)).purge();
    }

    private List<Instant> remaining() {
        return jdbc.queryForList("SELECT recorded_at FROM fidju.vehicle_positions", Timestamp.class).stream()
                .map(Timestamp::toInstant)
                .toList();
    }

    private List<Instant> remaining(UUID vehicle) {
        return jdbc.queryForList(
                        "SELECT recorded_at FROM fidju.vehicle_positions WHERE vehicle_id = ?", Timestamp.class,
                        vehicle)
                .stream()
                .map(Timestamp::toInstant)
                .toList();
    }

    private void insertOffDuty(UUID vehicle, Instant recordedAt) {
        insertPosition(vehicle, recordedAt, false, null);
    }

    private void insertOnDuty(UUID vehicle, Instant recordedAt) {
        insertPosition(vehicle, recordedAt, true, SHIFT);
    }

    private void insertPosition(UUID vehicle, Instant recordedAt, boolean onDuty, UUID shift) {
        jdbc.update(
                "INSERT INTO fidju.vehicle_positions (vehicle_id, source, recorded_at, received_at, point, on_duty,"
                        + " shift_id) VALUES (?, 'TABLET', ?, now(), ST_SetSRID(ST_MakePoint(0.25, 0.5), 4326)::geography,"
                        + " ?, ?)",
                vehicle,
                Timestamp.from(recordedAt),
                onDuty,
                shift);
    }

    private void insertAlert(UUID vehicle, String type, String status, Instant createdAt, Instant resolvedAt) {
        insertAlert(vehicle, type, status, createdAt, resolvedAt, false);
    }

    private void insertAlert(
            UUID vehicle, String type, String status, Instant createdAt, Instant resolvedAt, boolean withShift) {
        jdbc.update(
                "INSERT INTO fidju.alerts (id, type, status, vehicle_id, driver_id, shift_id, created_at, resolved_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                UUID.randomUUID(),
                type,
                status,
                vehicle,
                withShift ? UUID.randomUUID() : null,
                withShift ? SHIFT : null,
                Timestamp.from(createdAt),
                resolvedAt == null ? null : Timestamp.from(resolvedAt));
    }
}
