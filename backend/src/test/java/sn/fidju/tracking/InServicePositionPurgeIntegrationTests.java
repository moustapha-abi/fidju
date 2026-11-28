package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.Period;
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
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;

/**
 * Conservation des points bruts en service (ADR 0022), sur la vraie base PostgreSQL et sous le rôle d'exécution
 * {@code fidju_app} : un point en service de plus de 3 mois est supprimé, un point à 3 mois pile ou plus récent est
 * gardé, une position hors service n'est jamais supprimée par cette purge, aussi ancienne soit-elle, et une deuxième
 * passe ne change rien. Coordonnées de test fictives.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class InServicePositionPurgeIntegrationTests {

    /**
     * Dans un futur lointain : les contextes Spring des autres classes de test restent vivants dans la même machine
     * virtuelle, sur la même base, avec leur propre purge à l'horloge réelle ; aucune position de ce test ne doit leur
     * paraître ancienne.
     */
    private static final Instant NOW = Instant.parse("2099-01-31T10:00:00Z");

    /** NOW moins 3 mois calendaires. */
    private static final Instant CUTOFF = Instant.parse("2098-10-31T10:00:00Z");

    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-0000000008a1");
    private static final UUID OTHER_VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-0000000008a2");
    private static final UUID SHIFT = UUID.fromString("0190d0a0-0000-7000-8000-0000000008f1");
    private static final UUID OTHER_SHIFT = UUID.fromString("0190d0a0-0000-7000-8000-0000000008f2");

    @Autowired
    private InServicePositionPurge runningPurge;

    @Autowired
    private InServicePositionRetentionProperties properties;

    @Autowired
    private NamedParameterJdbcTemplate namedJdbc;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void vehiclesAndShifts() {
        empty();
        for (UUID vehicle : new UUID[] {VEHICLE, OTHER_VEHICLE}) {
            jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status,"
                            + " created_at) VALUES (?, ?, 'Bajaj', 3, 0, 'ACTIVE', now())",
                    vehicle, "ZG-" + vehicle.toString().substring(31));
        }
        jdbc.update("INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                + " VALUES (?, ?, ?, 'OPEN', now(), 0)", SHIFT, UUID.randomUUID(), VEHICLE);
        jdbc.update("INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                + " VALUES (?, ?, ?, 'OPEN', now(), 0)", OTHER_SHIFT, UUID.randomUUID(), OTHER_VEHICLE);
    }

    @AfterEach
    void empty() {
        jdbc.update("DELETE FROM fidju.vehicle_positions WHERE vehicle_id IN (?, ?)", VEHICLE, OTHER_VEHICLE);
        jdbc.update("DELETE FROM fidju.alerts WHERE vehicle_id IN (?, ?)", VEHICLE, OTHER_VEHICLE);
        jdbc.update("DELETE FROM fidju.shifts WHERE vehicle_id IN (?, ?)", VEHICLE, OTHER_VEHICLE);
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings WHERE vehicle_id IN (?, ?)", VEHICLE,
                OTHER_VEHICLE);
        jdbc.update("DELETE FROM fidju.vehicles WHERE id IN (?, ?)", VEHICLE, OTHER_VEHICLE);
    }

    @Test
    void theDefaultRetentionIsThreeMonthsAndTheTaskRunsUnderTheAppRole() {
        assertThat(properties.retention()).isEqualTo(Period.ofMonths(3));
        assertThat(jdbc.queryForObject("SELECT current_user", String.class)).isEqualTo("fidju_app");
        assertThat(runningPurge.cutoff(NOW)).isEqualTo(CUTOFF);
    }

    @Test
    void anOnDutyPositionOlderThanThreeMonthsIsDeletedAndTheOthersAreKept() {
        Instant old = CUTOFF.minusSeconds(1);
        Instant veryOld = CUTOFF.minus(Duration.ofDays(400));
        Instant atTheLimit = CUTOFF;
        Instant recent = NOW.minus(Duration.ofDays(2));
        insertOnDuty(VEHICLE, old);
        insertOnDuty(VEHICLE, veryOld);
        insertOnDuty(VEHICLE, atTheLimit);
        insertOnDuty(VEHICLE, recent);

        assertThat(purgeAt(NOW)).isEqualTo(2);

        assertThat(remaining()).containsExactlyInAnyOrder(atTheLimit, recent);
    }

    @Test
    void theBoundaryIsExactOneMillisecondBeforeIsDeletedOneAtTheLimitAndOneMillisecondAfterAreKept() {
        Instant justBefore = CUTOFF.minusMillis(1);
        Instant justAfter = CUTOFF.plusMillis(1);
        insertOnDuty(VEHICLE, justBefore);
        insertOnDuty(VEHICLE, CUTOFF);
        insertOnDuty(VEHICLE, justAfter);

        assertThat(purgeAt(NOW)).isEqualTo(1);

        assertThat(remaining()).containsExactlyInAnyOrder(CUTOFF, justAfter);
    }

    @Test
    void theThresholdIsThreeCalendarMonthsNotNinetyDays() {
        // 2099-05-31 moins 3 mois = 2099-02-28 : un point du 28 février à 00:00:00 est gardé, un point de la veille part.
        Instant now = Instant.parse("2099-05-31T00:00:00Z");
        Instant atTheLimit = Instant.parse("2099-02-28T00:00:00Z");
        insertOnDuty(VEHICLE, atTheLimit);
        insertOnDuty(VEHICLE, atTheLimit.minusSeconds(1));

        assertThat(purgeAt(now)).isEqualTo(1);

        assertThat(remaining()).containsExactly(atTheLimit);
    }

    @Test
    void anOffDutyPositionIsNeverDeletedByThisPurgeHoweverOldItIs() {
        Instant veryOld = NOW.minus(Duration.ofDays(900));
        Instant eightDays = NOW.minus(Duration.ofDays(8));
        insertOffDuty(VEHICLE, veryOld);
        insertOffDuty(VEHICLE, eightDays);
        insertOffDuty(OTHER_VEHICLE, CUTOFF.minusSeconds(1));
        // Un point en service de la même période est supprimé : la purge ne confond pas les catégories.
        insertOnDuty(VEHICLE, CUTOFF.minusSeconds(1));

        assertThat(purgeAt(NOW.plus(Duration.ofDays(1000)))).isEqualTo(1);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.vehicle_positions WHERE NOT on_duty AND vehicle_id IN (?, ?)",
                        Integer.class, VEHICLE, OTHER_VEHICLE))
                .isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.vehicle_positions WHERE on_duty AND vehicle_id IN (?, ?)",
                        Integer.class, VEHICLE, OTHER_VEHICLE))
                .isZero();
    }

    @Test
    void anOffDutyPositionSharingAChunkWithADeletedOnDutyOneSurvives() {
        // Même instant ancien, même morceau de l'hypertable, deux véhicules : seul le point en service part.
        Instant old = CUTOFF.minus(Duration.ofHours(1));
        insertOnDuty(VEHICLE, old);
        insertOffDuty(OTHER_VEHICLE, old);

        assertThat(purgeAt(NOW)).isEqualTo(1);

        assertThat(remaining(VEHICLE)).isEmpty();
        assertThat(remaining(OTHER_VEHICLE)).containsExactly(old);
    }

    @Test
    void aSecondPassDeletesNothingMore() {
        insertOnDuty(VEHICLE, CUTOFF.minusSeconds(1));
        insertOnDuty(VEHICLE, CUTOFF.minus(Duration.ofDays(30)));
        insertOnDuty(OTHER_VEHICLE, CUTOFF.plusSeconds(1));

        assertThat(purgeAt(NOW)).isEqualTo(2);
        assertThat(purgeAt(NOW)).isZero();

        assertThat(remaining()).containsExactly(CUTOFF.plusSeconds(1));
    }

    @Test
    void severalBatchesDeleteEverythingDueAndOnlyThat() {
        Instant first = CUTOFF.minus(Duration.ofDays(10));
        for (int i = 0; i < 7; i++) {
            insertOnDuty(VEHICLE, first.plusSeconds(i));
        }
        // Un point, deux sources, même véhicule et même instant : la clé complète désigne chaque ligne.
        insertPosition(OTHER_VEHICLE, "TABLET", first, true, OTHER_SHIFT);
        insertPosition(OTHER_VEHICLE, "GPS_DEVICE", first, true, OTHER_SHIFT);
        Instant keptOnDuty = CUTOFF.plusSeconds(5);
        insertOnDuty(VEHICLE, keptOnDuty);
        Instant keptOffDuty = first.minusSeconds(100);
        insertOffDuty(VEHICLE, keptOffDuty);

        // 9 points dus, lots de 4 : 4, 4, puis 1 (incomplet).
        assertThat(purgeAt(NOW, 4)).isEqualTo(9);

        assertThat(remaining()).containsExactlyInAnyOrder(keptOnDuty, keptOffDuty);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.vehicle_positions WHERE on_duty AND vehicle_id IN (?, ?)",
                        Integer.class, VEHICLE, OTHER_VEHICLE))
                .isEqualTo(1);
    }

    @Test
    void theOldestPointsGoFirstWhenABatchIsSmallerThanTheBacklog() {
        Instant oldest = CUTOFF.minus(Duration.ofDays(30));
        Instant middle = CUTOFF.minus(Duration.ofDays(20));
        Instant newest = CUTOFF.minus(Duration.ofDays(10));
        insertOnDuty(VEHICLE, newest);
        insertOnDuty(VEHICLE, oldest);
        insertOnDuty(VEHICLE, middle);
        InServicePositionPurge oneByOne = purgeWithBatch(NOW, 1);

        // Une passe complète, lot par lot : tout est supprimé, la requête d'un lot supprime exactement une ligne.
        assertThat(namedJdbc.update(
                        InServicePositionPurge.DELETE_BATCH,
                        new MapSqlParameterSource("cutoff", CUTOFF.atOffset(ZoneOffset.UTC))
                                .addValue("batch", 1)))
                .isEqualTo(1);
        assertThat(remaining()).containsExactlyInAnyOrder(middle, newest);
        assertThat(oneByOne.purge()).isEqualTo(2);
        assertThat(remaining()).isEmpty();
    }

    @Test
    void theScheduledTaskDeletesOnlyOldOnDutyPositionsWithTheRealClock() {
        Instant fourMonthsOld = Instant.now().minus(Duration.ofDays(125)).truncatedTo(ChronoUnit.MICROS);
        Instant twoMonthsOld = Instant.now().minus(Duration.ofDays(60)).truncatedTo(ChronoUnit.MICROS);
        Instant offDutyVeryOld = Instant.now().minus(Duration.ofDays(200)).truncatedTo(ChronoUnit.MICROS);
        insertOnDuty(VEHICLE, fourMonthsOld);
        insertOnDuty(VEHICLE, twoMonthsOld);
        insertOffDuty(VEHICLE, offDutyVeryOld);

        runningPurge.purgeOnSchedule();

        // Le nettoyage de fin de test (@AfterEach) supprime les lignes des véhicules de test même si une assertion échoue.
        assertThat(remaining()).containsExactlyInAnyOrder(twoMonthsOld, offDutyVeryOld);
    }

    @Test
    void theJournalHoldsNeitherAnIdentifierNorACoordinate(CapturedOutput output) {
        insertOnDuty(VEHICLE, CUTOFF.minus(Duration.ofDays(3)));
        insertOnDuty(OTHER_VEHICLE, CUTOFF.minus(Duration.ofDays(4)));

        assertThat(purgeAt(NOW)).isEqualTo(2);

        assertThat(output.getAll())
                .contains("2 position(s) en service supprimée(s) en 1 lot(s)")
                .contains("2098-10-31T10:00:00Z")
                .containsPattern("durée \\d+ ms")
                .doesNotContain(VEHICLE.toString())
                .doesNotContain(OTHER_VEHICLE.toString())
                .doesNotContain(SHIFT.toString())
                .doesNotContain("ZG-")
                .doesNotContainIgnoringCase("POINT(");
    }

    private int purgeAt(Instant now) {
        return purgeWithBatch(now, properties.batchSize()).purge();
    }

    private int purgeAt(Instant now, int batchSize) {
        return purgeWithBatch(now, batchSize).purge();
    }

    private InServicePositionPurge purgeWithBatch(Instant now, int batchSize) {
        return new InServicePositionPurge(
                namedJdbc,
                new InServicePositionRetentionProperties(properties.retention(), batchSize),
                Clock.fixed(now, ZoneOffset.UTC));
    }

    private List<Instant> remaining() {
        return jdbc.queryForList("SELECT recorded_at FROM fidju.vehicle_positions WHERE vehicle_id IN (?, ?)", Timestamp.class,
                        VEHICLE, OTHER_VEHICLE).stream()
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
        insertPosition(vehicle, "TABLET", recordedAt, false, null);
    }

    private void insertOnDuty(UUID vehicle, Instant recordedAt) {
        insertPosition(vehicle, "TABLET", recordedAt, true, vehicle.equals(VEHICLE) ? SHIFT : OTHER_SHIFT);
    }

    private void insertPosition(UUID vehicle, String source, Instant recordedAt, boolean onDuty, UUID shift) {
        jdbc.update(
                "INSERT INTO fidju.vehicle_positions (vehicle_id, source, recorded_at, received_at, point, on_duty,"
                        + " shift_id) VALUES (?, ?, ?, now(), ST_SetSRID(ST_MakePoint(0.25, 0.5), 4326)::geography,"
                        + " ?, ?)",
                vehicle,
                source,
                Timestamp.from(recordedAt),
                onDuty,
                shift);
    }
}
