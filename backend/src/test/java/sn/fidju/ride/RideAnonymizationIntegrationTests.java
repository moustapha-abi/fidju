package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.Period;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;

/**
 * Anonymisation des courses à 12 mois, partie client (L1-RID-05 partie 2, issue #322), sur la vraie base PostgreSQL
 * (Testcontainers), sous le rôle d'exécution {@code fidju_app}, avec une horloge simulée : bornes, idempotence, lots,
 * verrou d'une autre transaction, invariants et journal.
 *
 * <p>Aucune planification : la tâche est appelée directement. <strong>Données de test fictives</strong> : numéros
 * {@code +22170000000x}, noms et indications inventés, points de Ziguinchor fictifs ({@code -16.27311}, {@code -16.26654}).
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class RideAnonymizationIntegrationTests {

    private static final Instant NOW = Instant.parse("2027-03-15T10:00:00.000Z");
    /** NOW moins 12 mois. */
    private static final Instant LIMIT = Instant.parse("2026-03-15T10:00:00.000Z");

    private static final String PHONE = "+221700000007";
    private static final String NAME = "Nom fictif de test";
    private static final String NOTE = "Indication fictive de test";

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private NamedParameterJdbcTemplate namedJdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private Environment environment;

    @Autowired
    private RideAnonymization schedulerFreeBean;

    private UUID fare;

    @BeforeEach
    void noRide() {
        emptyTables();
        fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
    }

    @AfterEach
    void leaveNoRide() {
        emptyTables();
    }

    private void emptyTables() {
        jdbc.update("DELETE FROM fidju.payments");
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations WHERE shift_id = ?", SHIFT);
        jdbc.update("DELETE FROM fidju.cash_handovers WHERE shift_id = ?", SHIFT);
        jdbc.update("DELETE FROM fidju.shifts WHERE id = ?", SHIFT);
        jdbc.update("DELETE FROM fidju.vehicles WHERE id = ?", VEHICLE);
    }

    private RideAnonymization task(int batchSize) {
        return new RideAnonymization(
                namedJdbc,
                transactionManager,
                new RideAnonymizationProperties(Period.ofMonths(12), batchSize),
                Clock.fixed(NOW, ZoneOffset.UTC),
                environment);
    }

    // ---------------------------------------------------------------- démarrage, pas de planification

    @Test
    void theBeanStartsWithTheDefaultsAndIsNeverScheduled() {
        assertThat(schedulerFreeBean).isNotNull();
        assertThat(java.util.Arrays.stream(RideAnonymization.class.getDeclaredMethods())
                        .anyMatch(m -> m.isAnnotationPresent(org.springframework.scheduling.annotation.Scheduled.class)))
                .isFalse();
    }

    // ---------------------------------------------------------------- bornes

    @Test
    void theTwelveMonthLimitIsExactToTheMillisecond() {
        UUID kept = insert(LIMIT.plusMillis(1), "RECHERCHE");
        UUID onTheLimit = insert(LIMIT, "TERMINEE");
        UUID due = insert(LIMIT.minusMillis(1), "TERMINEE");

        RideAnonymization.Outcome outcome = task(10).anonymize();

        assertThat(outcome.rides()).isEqualTo(1);
        assertThat(outcome.cutoff()).isEqualTo(LIMIT);
        assertThat(isAnonymized(due)).isTrue();
        // Une course créée exactement à la limite est gardée (comparaison stricte), comme celle qui la suit.
        assertThat(isAnonymized(onTheLimit)).isFalse();
        assertThat(isAnonymized(kept)).isFalse();
        assertThat(phone(kept)).isEqualTo(PHONE);
    }

    @Test
    void everyStatusIsConcernedNonTerminalOnesIncluded() {
        UUID searching = insert(LIMIT.minusSeconds(5), "RECHERCHE");
        UUID handedOver = insert(LIMIT.minusSeconds(5), "DISPATCH_OPERATEUR");
        UUID finished = insert(LIMIT.minusSeconds(5), "TERMINEE");

        assertThat(task(10).anonymize().rides()).isEqualTo(3);

        for (UUID id : List.of(searching, handedOver, finished)) {
            assertThat(isAnonymized(id)).isTrue();
        }
    }

    @Test
    void theCustomerColumnsAndLandmarksAreErasedAndTheMarkerIsTheCoreTime() {
        UUID id = insert(LIMIT.minusSeconds(1), "TERMINEE");

        task(10).anonymize();

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT customer_phone, customer_name, customer_language, driver_note, pickup_landmark_id,"
                        + " dropoff_landmark_id, anonymized_at, revision FROM fidju.rides WHERE id = ?",
                id);
        assertThat(row.get("customer_phone")).isNull();
        assertThat(row.get("customer_name")).isNull();
        assertThat(row.get("customer_language")).isNull();
        assertThat(row.get("driver_note")).isNull();
        assertThat(row.get("pickup_landmark_id")).isNull();
        assertThat(row.get("dropoff_landmark_id")).isNull();
        assertThat(((java.sql.Timestamp) row.get("anonymized_at")).toInstant()).isEqualTo(NOW);
        assertThat(row.get("revision")).isEqualTo(3L);
    }

    // ---------------------------------------------------------------- idempotence

    @Test
    void aSecondPassDoesNothingAndTheRevisionAdvancesOnce() {
        UUID id = insert(LIMIT.minus(Duration.ofDays(30)), "TERMINEE");
        RideAnonymization task = task(10);

        assertThat(task.anonymize().rides()).isEqualTo(1);
        assertThat(revision(id)).isEqualTo(3L);

        RideAnonymization.Outcome second = task.anonymize();
        assertThat(second.rides()).isZero();
        assertThat(second.batches()).isZero();
        assertThat(revision(id)).isEqualTo(3L);
    }

    // ---------------------------------------------------------------- lots

    @Test
    void batchSizePlusOneRidesAreProcessedInTwoTransactions() {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            ids.add(insert(LIMIT.minusSeconds(100 - i), "TERMINEE"));
        }

        RideAnonymization.Outcome outcome = task(3).anonymize();

        assertThat(outcome.rides()).isEqualTo(4);
        assertThat(outcome.batches()).isEqualTo(2);
        ids.forEach(id -> assertThat(isAnonymized(id)).isTrue());
    }

    // ---------------------------------------------------------------- concurrence

    @Test
    void aRideLockedByAnotherTransactionIsSkippedThenProcessedOnTheNextPass() throws SQLException {
        UUID locked = insert(LIMIT.minusSeconds(10), "TERMINEE");
        UUID free = insert(LIMIT.minusSeconds(9), "TERMINEE");

        DriverManagerDataSource owner = new DriverManagerDataSource(
                TestDatabase.container().getJdbcUrl(), TestDatabase.MIGRATION_USER, TestDatabase.MIGRATION_PASSWORD);
        try (Connection other = owner.getConnection()) {
            other.setAutoCommit(false);
            try (PreparedStatement lock = other.prepareStatement("SELECT id FROM fidju.rides WHERE id = ? FOR UPDATE")) {
                lock.setObject(1, locked);
                lock.executeQuery().close();

                // Aucune attente : la passe rend la main aussitôt, la course verrouillée est laissée de côté.
                assertThat(task(10).anonymize().rides()).isEqualTo(1);
                assertThat(isAnonymized(free)).isTrue();
                assertThat(isAnonymized(locked)).isFalse();
            } finally {
                other.rollback();
            }
        }

        assertThat(task(10).anonymize().rides()).isEqualTo(1);
        assertThat(isAnonymized(locked)).isTrue();
        assertThat(revision(locked)).isEqualTo(3L);
    }

    // ---------------------------------------------------------------- invariants

    @Test
    void versionEventsAmountsPaymentsAndHandoversAreUntouched() {
        UUID id = insert(LIMIT.minus(Duration.ofDays(1)), "TERMINEE");
        insertCashHandover();
        jdbc.update(
                "INSERT INTO fidju.ride_events (id, ride_id, sequence, from_status, to_status, actor_role, recorded_at)"
                        + " VALUES (?, ?, 1, NULL, 'TERMINEE', 'SYSTEM', now())",
                UUID.randomUUID(),
                id);
        jdbc.update(
                "INSERT INTO fidju.payments (id, ride_id, method, status, revision, amount_xof, announced_price_xof,"
                        + " amount_due_xof, created_at, completed_at) VALUES (?, ?, 'WAVE', 'SUCCEEDED', 1, 500, 500,"
                        + " 500, now(), now())",
                UUID.randomUUID(),
                id);
        String before = untouchedSnapshot();

        assertThat(task(10).anonymize().rides()).isEqualTo(1);

        assertThat(untouchedSnapshot()).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.ride_events", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.payments", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT version FROM fidju.rides WHERE id = ?", Long.class, id)).isEqualTo(2L);
    }

    /**
     * Empreinte de tout ce que l'anonymisation ne doit pas toucher : toutes les colonnes de la course sauf les six
     * effacées, {@code anonymized_at} et {@code revision} (liste lue dans {@code information_schema}, donc complète
     * aussi pour les colonnes ajoutées plus tard), journal des transitions, paiements, remises de caisse.
     */
    private String untouchedSnapshot() {
        List<String> columns = jdbc.queryForList(
                "SELECT column_name FROM information_schema.columns WHERE table_schema = 'fidju'"
                        + " AND table_name = 'rides' AND column_name NOT IN ('customer_phone', 'customer_name',"
                        + " 'customer_language', 'driver_note', 'pickup_landmark_id', 'dropoff_landmark_id',"
                        + " 'anonymized_at', 'revision') ORDER BY column_name",
                String.class);
        assertThat(columns).contains("version", "final_price_xof", "payment_status", "pickup_point", "status");
        String rideRow = String.join(
                " || '|' || ", columns.stream().map(c -> "coalesce(r." + c + "::text, '~')").toList());
        return jdbc.queryForObject(
                "SELECT (SELECT coalesce(string_agg(" + rideRow + ", ';' ORDER BY r.id), '') FROM fidju.rides r)"
                        + " || '#' || (SELECT coalesce(string_agg(t::text, ';' ORDER BY id), '') FROM fidju.ride_events t)"
                        + " || '#' || (SELECT coalesce(string_agg(t::text, ';' ORDER BY id), '') FROM fidju.payments t)"
                        + " || '#' || (SELECT coalesce(string_agg(t::text, ';' ORDER BY id), '')"
                        + " FROM fidju.cash_handovers t)",
                String.class);
    }

    // ---------------------------------------------------------------- journal

    @Test
    void theLogCarriesOnlyTheCountAndTheLimit(CapturedOutput output) {
        UUID id = insert(LIMIT.minus(Duration.ofDays(2)), "TERMINEE");

        task(10).anonymize();

        String all = output.getAll();
        String line = all.lines().filter(l -> l.contains("anonymisée(s)")).findFirst().orElseThrow();
        assertThat(line).contains("1 course(s) anonymisée(s)").contains(LIMIT.toString());
        for (String text : List.of(line, all)) {
            assertThat(text)
                    .doesNotContain(PHONE)
                    .doesNotContain(NAME)
                    .doesNotContain(NOTE)
                    .doesNotContain(id.toString())
                    .doesNotContain("-16.27311")
                    .doesNotContain("-16.26654")
                    .doesNotContain("POINT");
        }
    }

    @Test
    void nothingIsLoggedWhenNoRideWasProcessed(CapturedOutput output) {
        insert(LIMIT.plus(Duration.ofDays(1)), "TERMINEE");
        int before = output.getAll().length();

        assertThat(task(10).anonymize().rides()).isZero();

        assertThat(output.getAll().substring(before)).doesNotContain("anonymisée");
    }

    // ---------------------------------------------------------------- échec

    @Test
    void aRefusedUpdateIsLoggedAndThrownWithTheConstraintNameOnly(CapturedOutput output) {
        UUID id = insert(LIMIT.minus(Duration.ofDays(1)), "TERMINEE");
        JdbcTemplate owner = TestDatabase.owner();
        // Contrainte temporaire, non validée sur l'existant : elle refuse toute ligne écrite avec un marqueur.
        owner.execute("ALTER TABLE fidju.rides ADD CONSTRAINT rides_test_refuse_ck CHECK (anonymized_at IS NULL)"
                + " NOT VALID");
        try {
            org.assertj.core.api.ThrowableAssert.ThrowingCallable call = () -> task(10).anonymize();
            Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(call);

            assertThat(thrown).isInstanceOf(IllegalStateException.class).hasNoCause();
            assertThat(thrown.getMessage()).contains("rides_test_refuse_ck");
            String all = output.getAll();
            assertThat(all).contains("contrainte rides_test_refuse_ck");
            for (String text : List.of(thrown.getMessage(), all)) {
                assertThat(text)
                        .doesNotContain(PHONE)
                        .doesNotContain(NAME)
                        .doesNotContain(NOTE)
                        .doesNotContain(id.toString())
                        .doesNotContain("-16.27311")
                        .doesNotContain("Failing row")
                        .doesNotContain("Detail");
            }
        } finally {
            owner.execute("ALTER TABLE fidju.rides DROP CONSTRAINT rides_test_refuse_ck");
        }
        // Le lot refusé est annulé en entier : la course garde ses données et sa révision.
        assertThat(isAnonymized(id)).isFalse();
        assertThat(phone(id)).isEqualTo(PHONE);
        assertThat(revision(id)).isEqualTo(2L);
    }

    // ---------------------------------------------------------------- aides

    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-0000000009a1");
    private static final UUID SHIFT = UUID.fromString("0190d0a0-0000-7000-8000-0000000009a2");
    private static final UUID DRIVER = UUID.fromString("5d1f0a8e-0000-4000-8000-0000000009a3");

    /** Véhicule, service fermé et remise de caisse à valider : ils ne doivent pas bouger. */
    private void insertCashHandover() {
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status, created_at)"
                        + " VALUES (?, 'ZG-AN1', 'Modèle fictif', 3, 0, 'ACTIVE', now())",
                VEHICLE);
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km, ended_at,"
                        + " end_odometer_km) VALUES (?, ?, ?, 'CLOSED', now() - interval '10 hours', 100, now(), 110)",
                SHIFT,
                DRIVER,
                VEHICLE);
        jdbc.update(
                "INSERT INTO fidju.cash_handovers (id, shift_id, driver_id, status, cash_ride_count,"
                        + " expected_amount_xof, declared_amount_xof, created_at)"
                        + " VALUES (?, ?, ?, 'PENDING_VALIDATION', 1, 500, 500, now())",
                UUID.randomUUID(),
                SHIFT,
                DRIVER);
    }

    private boolean isAnonymized(UUID id) {
        return Boolean.TRUE.equals(
                jdbc.queryForObject("SELECT anonymized_at IS NOT NULL FROM fidju.rides WHERE id = ?", Boolean.class, id));
    }

    private String phone(UUID id) {
        return jdbc.queryForObject("SELECT customer_phone FROM fidju.rides WHERE id = ?", String.class, id);
    }

    private long revision(UUID id) {
        return jdbc.queryForObject("SELECT revision FROM fidju.rides WHERE id = ?", Long.class, id);
    }

    /** Course saisie par l'opérateur, avec toutes les données du client et deux repères, créée à l'instant donné. */
    private UUID insert(Instant createdAt, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, pickup_point, dropoff_point, fare_id,"
                        + " announced_price_xof, discount_xof, amount_due_xof, payment_method, customer_phone,"
                        + " customer_name, customer_language, price_estimate_id, driver_note, pickup_landmark_id,"
                        + " dropoff_landmark_id, created_at)"
                        + " VALUES (?, 'OPERATEUR', ?, 2, 2, ST_SetSRID(ST_MakePoint(-16.27311, 12.58337), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(-16.26654, 12.59021), 4326)::geography, ?, 500, 0, 500, 'CASH', ?, ?, 'fr', ?,"
                        + " ?, ?, ?, ?)",
                id,
                status,
                fare,
                PHONE,
                NAME,
                UUID.randomUUID(),
                NOTE,
                UUID.randomUUID(),
                UUID.randomUUID(),
                createdAt.atOffset(ZoneOffset.UTC));
        return id;
    }
}
