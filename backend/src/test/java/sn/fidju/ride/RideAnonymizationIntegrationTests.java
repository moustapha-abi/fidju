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
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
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
import org.springframework.mock.env.MockEnvironment;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.account.Role;
import sn.fidju.shared.GeoPoint;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;

/**
 * Anonymisation des courses à 12 mois (L1-RID-05 parties 2 et 3, issue #322), sur la vraie base PostgreSQL
 * (Testcontainers), sous le rôle d'exécution {@code fidju_app}, avec une horloge simulée : client, lieux et motif
 * effacés ensemble, bornes, idempotence, lots, verrou d'une autre transaction, invariants, journal et planification.
 *
 * <p>La tâche est appelée directement, sauf le test de planification. <strong>Données de test fictives</strong> : numéros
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
    private static final String REASON = "Motif fictif de test";

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private NamedParameterJdbcTemplate namedJdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private Environment environment;

    @Autowired
    private RideRepository rideRepository;

    @Autowired
    private RideAnonymization scheduledBean;

    @Autowired
    private RideService rideService;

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
        jdbc.update("DELETE FROM fidju.ride_idempotent_requests");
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
                environment,
                new SimpleMeterRegistry());
    }

    // ---------------------------------------------------------------- démarrage et planification

    @Autowired
    private List<ScheduledTaskHolder> scheduledTasks;

    @Test
    void theTaskIsScheduledOncePerHourWithAFirstPassOneHourAfterStartup() throws NoSuchMethodException {
        assertThat(scheduledBean).isNotNull();
        java.lang.reflect.Method method = RideAnonymization.class.getMethod("anonymizeOnSchedule");
        Scheduled scheduled = method.getAnnotation(Scheduled.class);
        assertThat(scheduled).isNotNull();
        assertThat(scheduled.initialDelay()).isEqualTo(1);
        assertThat(scheduled.fixedDelay()).isEqualTo(1);
        assertThat(scheduled.timeUnit()).isEqualTo(TimeUnit.HOURS);
        assertThat(scheduled.cron()).isEmpty();
        // Une seule méthode planifiée dans la classe, et elle est bien enregistrée auprès du planificateur du contexte.
        assertThat(java.util.Arrays.stream(RideAnonymization.class.getDeclaredMethods())
                        .filter(m -> m.isAnnotationPresent(Scheduled.class))
                        .count())
                .isEqualTo(1);
        // Depuis Spring Framework 6.2, le planificateur enveloppe le ScheduledMethodRunnable dans un
        // OutcomeTrackingRunnable : on ne dépend donc pas du type, seulement de la représentation textuelle,
        // que l'enveloppe délègue au ScheduledMethodRunnable (classe déclarante + nom de méthode).
        assertThat(scheduledTasks.stream()
                        .flatMap(holder -> holder.getScheduledTasks().stream())
                        .map(task -> task.getTask().getRunnable().toString())
                        .anyMatch(name -> name.equals(RideAnonymization.class.getName() + ".anonymizeOnSchedule")))
                .isTrue();
    }

    @Test
    void theScheduledEntryPointRunsAPass() {
        UUID due = insert(LIMIT.minusSeconds(5), "TERMINEE");

        task(10).anonymizeOnSchedule();

        assertThat(isAnonymized(due)).isTrue();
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
    void customerPlacesLandmarksAndReasonAreErasedTogetherAndTheMarkerIsTheCoreTime() {
        UUID id = insert(LIMIT.minusSeconds(1), "ANNULEE");

        task(10).anonymize();

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT customer_phone, customer_name, customer_language, driver_note, pickup_landmark_id,"
                        + " dropoff_landmark_id, pickup_point, pickup_label, dropoff_point, dropoff_label,"
                        + " cancellation_reason, anonymized_at, revision FROM fidju.rides WHERE id = ?",
                id);
        for (String column : List.of(
                "customer_phone", "customer_name", "customer_language", "driver_note", "pickup_landmark_id",
                "dropoff_landmark_id", "pickup_point", "pickup_label", "dropoff_point", "dropoff_label",
                "cancellation_reason")) {
            assertThat(row.get(column)).as(column).isNull();
        }
        assertThat(((java.sql.Timestamp) row.get("anonymized_at")).toInstant()).isEqualTo(NOW);
        assertThat(row.get("revision")).isEqualTo(3L);
    }

    @Test
    void noRideIsEverMarkedAnonymizedWhileKeepingAPreciseOrPersonalColumn() {
        for (int i = 0; i < 5; i++) {
            insert(LIMIT.minusSeconds(100 - i), i % 2 == 0 ? "TERMINEE" : "ANNULEE");
        }
        insert(LIMIT.plusSeconds(60), "TERMINEE");

        // Lots de 2 : trois transactions, chacune effaçant tout ensemble.
        assertThat(task(2).anonymize().batches()).isEqualTo(3);

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.rides WHERE anonymized_at IS NOT NULL AND (pickup_point IS NOT NULL"
                                + " OR pickup_label IS NOT NULL OR dropoff_point IS NOT NULL OR dropoff_label IS NOT NULL"
                                + " OR pickup_landmark_id IS NOT NULL OR dropoff_landmark_id IS NOT NULL"
                                + " OR cancellation_reason IS NOT NULL OR customer_phone IS NOT NULL"
                                + " OR customer_name IS NOT NULL OR customer_language IS NOT NULL"
                                + " OR driver_note IS NOT NULL)",
                        Integer.class))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.rides WHERE anonymized_at IS NOT NULL", Integer.class))
                .isEqualTo(5);
        // La course récente garde tout.
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.rides WHERE anonymized_at IS NULL AND pickup_point IS NOT NULL"
                                + " AND customer_phone IS NOT NULL",
                        Integer.class))
                .isEqualTo(1);
    }

    @Test
    void aCancelledRideLosesItsReasonOnlyAndKeepsTheRestOfItsCancellation() {
        UUID id = insert(LIMIT.minusSeconds(1), "ANNULEE");
        String columns = "cancelled_at, cancelled_by_user_id, cancelled_by_role, cancelled_from_status, status, version";
        Map<String, Object> before = jdbc.queryForMap("SELECT " + columns + " FROM fidju.rides WHERE id = ?", id);
        assertThat(jdbc.queryForObject("SELECT cancellation_reason FROM fidju.rides WHERE id = ?", String.class, id))
                .isEqualTo(REASON);

        task(10).anonymize();

        assertThat(jdbc.queryForObject("SELECT cancellation_reason FROM fidju.rides WHERE id = ?", String.class, id))
                .isNull();
        assertThat(jdbc.queryForMap("SELECT " + columns + " FROM fidju.rides WHERE id = ?", id)).isEqualTo(before);
    }

    @Test
    void aHailedRideWithoutDestinationIsAnonymized() {
        insertCashHandover();
        UUID id = insert(LIMIT.minusSeconds(1), "TERMINEE", Kind.HAILED_WITHOUT_DESTINATION);

        assertThat(task(10).anonymize().rides()).isEqualTo(1);

        assertThat(isAnonymized(id)).isTrue();
        assertThat(jdbc.queryForObject(
                        "SELECT pickup_point IS NULL AND pickup_label IS NULL AND dropoff_point IS NULL"
                                + " AND dropoff_label IS NULL AND dropoff_landmark_id IS NULL"
                                + " AND pickup_landmark_id IS NULL FROM fidju.rides WHERE id = ?",
                        Boolean.class,
                        id))
                .isTrue();
        // Chauffeur, véhicule et service ne bougent pas.
        assertThat(jdbc.queryForObject(
                        "SELECT driver_id = ? AND vehicle_id = ? AND shift_id = ? FROM fidju.rides WHERE id = ?",
                        Boolean.class,
                        DRIVER,
                        VEHICLE,
                        SHIFT,
                        id))
                .isTrue();
    }

    @Test
    void aRideWithAndWithoutLandmarksIsAnonymized() {
        UUID withLandmarks = insert(LIMIT.minusSeconds(2), "TERMINEE");
        UUID withoutLandmarks = insert(LIMIT.minusSeconds(1), "TERMINEE", Kind.NO_LANDMARK);
        assertThat(jdbc.queryForObject(
                        "SELECT pickup_landmark_id IS NOT NULL FROM fidju.rides WHERE id = ?", Boolean.class, withLandmarks))
                .isTrue();
        assertThat(jdbc.queryForObject(
                        "SELECT pickup_landmark_id IS NULL AND dropoff_landmark_id IS NULL FROM fidju.rides WHERE id = ?",
                        Boolean.class,
                        withoutLandmarks))
                .isTrue();

        assertThat(task(10).anonymize().rides()).isEqualTo(2);

        for (UUID id : List.of(withLandmarks, withoutLandmarks)) {
            assertThat(isAnonymized(id)).isTrue();
            assertThat(jdbc.queryForObject(
                            "SELECT pickup_point IS NULL AND pickup_label IS NULL AND dropoff_point IS NULL"
                                    + " AND dropoff_label IS NULL AND pickup_landmark_id IS NULL"
                                    + " AND dropoff_landmark_id IS NULL FROM fidju.rides WHERE id = ?",
                            Boolean.class,
                            id))
                    .isTrue();
        }
    }

    @Test
    void aNonTerminalRideOlderThanTwelveMonthsIsAnonymizedWithItsPlaces() {
        UUID id = insert(LIMIT.minus(Duration.ofDays(40)), "RECHERCHE");

        assertThat(task(10).anonymize().rides()).isEqualTo(1);

        assertThat(jdbc.queryForObject(
                        "SELECT status = 'RECHERCHE' AND pickup_point IS NULL AND dropoff_point IS NULL"
                                + " AND anonymized_at IS NOT NULL FROM fidju.rides WHERE id = ?",
                        Boolean.class,
                        id))
                .isTrue();
    }

    @Autowired
    private RideQueries rideQueries;

    @Test
    void theNumberOfAnOperatorRideIsReadFromTheDatabaseWhileItIsNotAnonymized() {
        UUID id = insert(LIMIT.plusSeconds(60), "RECHERCHE");

        assertThat(rideQueries.findOperatorCustomerPhone(id))
                .contains(sn.fidju.shared.PhoneNumber.of(PHONE));
    }

    @Test
    void theNumberOfAnAnonymizedOperatorRideIsNoLongerAvailableForSms() {
        UUID id = insert(LIMIT.minusSeconds(1), "RECHERCHE");
        assertThat(rideQueries.findOperatorCustomerPhone(id)).isPresent();

        assertThat(task(10).anonymize().rides()).isEqualTo(1);

        assertThat(isAnonymized(id)).isTrue();
        assertThat(rideQueries.findOperatorCustomerPhone(id)).isEmpty();
    }

    @Test
    void anAnonymizedRideIsReadWithoutErrorAndWithoutAFakePoint() {
        UUID id = insert(LIMIT.minusSeconds(1), "ANNULEE");
        task(10).anonymize();

        StoredRide ride = rideRepository.findById(id).orElseThrow();

        assertThat(ride.pickup()).isNull();
        assertThat(ride.dropoff()).isNull();
        assertThat(ride.customer()).isNull();
        assertThat(ride.cancellation()).isNotNull();
        assertThat(ride.cancellation().reason()).isNull();
    }

    /**
     * Course commandée depuis l'app (L1-RID-01, V39) : l'anonymisation efface les lieux et garde le compte du passager,
     * comme le dit le schéma {@code Ride} du contrat (« passenger.id est gardé ») ; nom et numéro restent nuls.
     */
    @Test
    void anAppRideKeepsItsPassengerAccountWhenAnonymized() {
        UUID passenger = UUID.randomUUID();
        UUID id = insertAppRide(LIMIT.minusSeconds(1), passenger);

        task(10).anonymize();

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT passenger_id, anonymized_at, pickup_point, pickup_label, dropoff_point, dropoff_label"
                        + " FROM fidju.rides WHERE id = ?",
                id);
        assertThat(row.get("passenger_id")).isEqualTo(passenger);
        assertThat(row.get("anonymized_at")).isNotNull();
        for (String column : List.of("pickup_point", "pickup_label", "dropoff_point", "dropoff_label")) {
            assertThat(row.get(column)).as(column).isNull();
        }

        StoredRide ride = rideRepository.findById(id).orElseThrow();
        assertThat(ride.passengerId()).isEqualTo(passenger);
        RideViews.PassengerSummary summary = RideViews.RideView.of(ride, null, RideReader.FLEET_RIDES_AUDIENCE)
                .passenger();
        assertThat(summary).isNotNull();
        assertThat(summary.id()).isEqualTo(passenger);
        assertThat(summary.displayName()).isNull();
        assertThat(summary.phoneNumber()).isNull();
        // Une seconde passe ne touche plus à la course : le compte est toujours là.
        task(10).anonymize();
        assertThat(jdbc.queryForObject("SELECT passenger_id FROM fidju.rides WHERE id = ?", UUID.class, id))
                .isEqualTo(passenger);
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
     * Empreinte de tout ce que l'anonymisation ne doit pas toucher : toutes les colonnes de la course sauf les onze
     * effacées, {@code anonymized_at} et {@code revision} (liste lue dans {@code information_schema}, donc complète
     * aussi pour les colonnes ajoutées plus tard), journal des transitions, paiements, remises de caisse.
     */
    private String untouchedSnapshot() {
        List<String> columns = jdbc.queryForList(
                "SELECT column_name FROM information_schema.columns WHERE table_schema = 'fidju'"
                        + " AND table_name = 'rides' AND column_name NOT IN ('customer_phone', 'customer_name',"
                        + " 'customer_language', 'driver_note', 'pickup_landmark_id', 'dropoff_landmark_id',"
                        + " 'pickup_point', 'pickup_label', 'dropoff_point', 'dropoff_label', 'cancellation_reason',"
                        + " 'anonymized_at', 'revision') ORDER BY column_name",
                String.class);
        assertThat(columns)
                .contains("version", "final_price_xof", "payment_status", "status", "cancelled_at", "cancelled_by_role")
                .doesNotContain("pickup_point", "pickup_label", "dropoff_point", "cancellation_reason");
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
        // Course annulée : le motif existe avant l'effacement ; départ et arrivée ont des libellés.
        UUID id = insert(LIMIT.minus(Duration.ofDays(2)), "ANNULEE");

        task(10).anonymize();

        String all = output.getAll();
        String line = all.lines().filter(l -> l.contains("anonymisée(s)")).findFirst().orElseThrow();
        assertThat(line).contains("1 course(s) anonymisée(s)").contains(LIMIT.toString());
        for (String text : List.of(line, all)) {
            assertThat(text)
                    .doesNotContain(PHONE)
                    .doesNotContain(NAME)
                    .doesNotContain(NOTE)
                    .doesNotContain(REASON)
                    .doesNotContain("Départ fictif de test")
                    .doesNotContain("Arrivée fictive de test")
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

    @Test
    void theFailedBatchIsRolledBackWholeAndTheNextPassResumesIt() {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            ids.add(insert(LIMIT.minusSeconds(100 - i), "TERMINEE"));
        }
        JdbcTemplate owner = TestDatabase.owner();
        // Contrainte temporaire : seule la troisième course, donc le second lot de deux, est refusée.
        owner.execute("ALTER TABLE fidju.rides ADD CONSTRAINT rides_test_refuse_ck CHECK (anonymized_at IS NULL OR id <> '"
                + ids.get(2) + "') NOT VALID");
        try {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> task(2).anonymize())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("rides_test_refuse_ck");

            // Le premier lot reste acquis ; aucune course du lot refusé n'est touchée, pas même la quatrième.
            assertThat(ids).extracting(this::isAnonymized).containsExactly(true, true, false, false);
            assertThat(ids).extracting(this::revision).containsExactly(3L, 3L, 2L, 2L);
            assertThat(ids.subList(2, 4)).extracting(this::phone).containsExactly(PHONE, PHONE);
        } finally {
            owner.execute("ALTER TABLE fidju.rides DROP CONSTRAINT rides_test_refuse_ck");
        }

        RideAnonymization.Outcome resumed = task(2).anonymize();

        assertThat(resumed.rides()).isEqualTo(2);
        assertThat(resumed.batches()).isEqualTo(1);
        assertThat(ids).extracting(this::isAnonymized).containsOnly(true);
        assertThat(ids).extracting(this::revision).containsOnly(3L);
    }

    // ------------------------------------------------------- réponses mémorisées : tables réelles du schéma

    /**
     * Modèle §5.6 : les tables sont lues dans le schéma migré, et non dans une liste tenue à la main. Une table de
     * réponses mémorisées se reconnaît à sa colonne {@code response_body} ; chacune doit suivre le nom {@code
     * <module>_idempotent_requests} et voir sa durée contrôlée au démarrage.
     */
    @Test
    void everyMemorizedResponseTableOfTheSchemaIsCoveredByTheStartupCheck() {
        List<String> tables = jdbc.queryForList(
                "SELECT table_name FROM information_schema.columns"
                        + " WHERE table_schema = 'fidju' AND column_name = 'response_body'",
                String.class);

        assertThat(tables).contains(
                "ride_idempotent_requests",
                "payment_idempotent_requests",
                "pricing_idempotent_requests",
                "safety_idempotent_requests");
        assertThat(tables).allSatisfy(table -> {
            assertThat(table).endsWith("_idempotent_requests");
            String module = table.substring(0, table.length() - "_idempotent_requests".length());
            assertThat(RideAnonymization.KNOWN_IDEMPOTENT_MODULES).contains(module);

            String property = "fidju." + module + ".idempotent-responses.retention";
            MockEnvironment tooLong = new MockEnvironment().withProperty(property, "366d");
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> RideAnonymization.checkStartup(
                            new RideAnonymizationProperties(Period.ofMonths(12), 500),
                            NOW,
                            RideAnonymization.idempotentRetentions(tooLong)))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining(property);
        });
    }

    // ---------------------------------------------------------------- aides

    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-0000000009a1");
    private static final UUID SHIFT = UUID.fromString("0190d0a0-0000-7000-8000-0000000009a2");
    private static final UUID DRIVER = UUID.fromString("5d1f0a8e-0000-4000-8000-0000000009a3");

    // ------------------------------------------- écriture sur une course déjà anonymisée : rien n'est réécrit

    private static final UUID OPERATOR_USER = UUID.fromString("5d1f0a8e-0000-4000-8000-0000000009b1");

    @Test
    void anAnonymizedSearchingOrOperatorDispatchRideIsStillCancelledByTheOperatorWithoutItsReason() {
        for (String status : List.of("RECHERCHE", "DISPATCH_OPERATEUR")) {
            UUID id = insert(LIMIT.minus(Duration.ofDays(40)), status);
            assertThat(task(10).anonymize().rides()).isEqualTo(1);
            assertThat(isAnonymized(id)).isTrue();

            new TransactionTemplate(transactionManager).executeWithoutResult(transaction -> rideService.cancel(
                    id,
                    new RideReader(OPERATOR_USER, Set.of(Role.OPERATOR)),
                    new RideCancellationOrder("Motif fictif réécrit", null, null)));

            Map<String, Object> ride = jdbc.queryForMap(
                    "SELECT status, cancellation_reason, cancelled_by_user_id, cancelled_by_role,"
                            + " cancelled_from_status, cancelled_at IS NOT NULL AS has_time,"
                            + " anonymized_at IS NOT NULL AS anonymized FROM fidju.rides WHERE id = ?",
                    id);
            assertThat(ride.get("status")).isEqualTo("ANNULEE");
            assertThat(ride.get("cancellation_reason")).isNull();
            assertThat(ride.get("cancelled_by_user_id")).isEqualTo(OPERATOR_USER);
            assertThat(ride.get("cancelled_by_role")).isEqualTo("OPERATOR");
            assertThat(ride.get("cancelled_from_status")).isEqualTo(status);
            assertThat(ride.get("has_time")).isEqualTo(true);
            assertThat(ride.get("anonymized")).isEqualTo(true);
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM fidju.ride_events WHERE ride_id = ? AND to_status = 'ANNULEE'"
                                    + " AND from_status = ? AND actor_role = 'OPERATOR'",
                            Integer.class,
                            id,
                            status))
                    .isEqualTo(1);
        }
    }

    @Test
    void aCancellationOfARideNotYetAnonymizedStillWritesItsReason() {
        UUID id = insert(NOW.minus(Duration.ofDays(2)), "RECHERCHE");

        new TransactionTemplate(transactionManager).executeWithoutResult(transaction -> rideService.cancel(
                id,
                new RideReader(OPERATOR_USER, Set.of(Role.OPERATOR)),
                new RideCancellationOrder("Motif fictif conservé", null, null)));

        assertThat(jdbc.queryForObject("SELECT cancellation_reason FROM fidju.rides WHERE id = ?", String.class, id))
                .isEqualTo("Motif fictif conservé");
    }

    @Test
    void anAnonymizedHailedRideStillEndsWithoutItsDestinationBeingWrittenBack() {
        insertCashHandover();
        Instant createdAt = LIMIT.minus(Duration.ofDays(40));
        UUID id = insert(createdAt, "ACCEPTEE", Kind.HAILED_WITHOUT_DESTINATION);
        jdbc.update(
                "UPDATE fidju.rides SET status = 'EN_COURSE', started_at = ? WHERE id = ?",
                createdAt.plusSeconds(5).atOffset(ZoneOffset.UTC),
                id);
        assertThat(task(10).anonymize().rides()).isEqualTo(1);
        assertThat(isAnonymized(id)).isTrue();

        new TransactionTemplate(transactionManager).executeWithoutResult(transaction -> rideService.complete(
                id,
                new RideReader(DRIVER, Set.of(Role.DRIVER), VEHICLE),
                new RideCompletionOrder(
                        new Place(new GeoPoint(12.59021, -16.26654), "Arrivée fictive de test", null), null, null)));

        assertThat(jdbc.queryForObject("SELECT status FROM fidju.rides WHERE id = ?", String.class, id))
                .isEqualTo("TERMINEE");
        assertThat(jdbc.queryForObject(
                        "SELECT dropoff_point IS NULL AND dropoff_label IS NULL AND dropoff_landmark_id IS NULL"
                                + " AND pickup_point IS NULL FROM fidju.rides WHERE id = ?",
                        Boolean.class,
                        id))
                .isTrue();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.ride_events WHERE ride_id = ? AND to_status = 'TERMINEE'",
                        Integer.class,
                        id))
                .isEqualTo(1);
    }

    // ------------- réponse, réponse mémorisée et objet publié : l'état enregistré, sans motif ni destination

    @Autowired
    private RideIdempotency idempotency;

    @Test
    void theCancellationOfAnAnonymizedRideIsReturnedAndRememberedWithoutItsReason() {
        UUID id = insert(LIMIT.minus(Duration.ofDays(40)), "RECHERCHE");
        assertThat(task(10).anonymize().rides()).isEqualTo(1);
        UUID caller = UUID.randomUUID();
        UUID key = UUID.randomUUID();

        RideViews.RideView[] returned = new RideViews.RideView[1];
        var response = idempotency.execute(
                new RideIdempotency.Call(caller, key, "cancelRide", "empreinte fictive", 200, "/api/v1/rides/" + id),
                () -> {
                    returned[0] = rideService.cancel(
                            id,
                            new RideReader(OPERATOR_USER, Set.of(Role.OPERATOR)),
                            new RideCancellationOrder("Motif fictif réécrit", null, null));
                    return returned[0];
                });

        assertThat(returned[0].status()).isEqualTo(RideStatus.ANNULEE);
        assertThat(returned[0].cancellation()).isNotNull();
        assertThat(returned[0].cancellation().reason()).isNull();
        assertThat(response.getBody().toString()).doesNotContain("Motif fictif réécrit");
        String remembered = jdbc.queryForObject(
                "SELECT response_body FROM fidju.ride_idempotent_requests WHERE caller_id = ? AND idempotency_key = ?",
                String.class,
                caller,
                key);
        assertThat(remembered).contains("ANNULEE").doesNotContain("Motif fictif réécrit");
    }

    @Test
    void theHailedCompletionOfAnAnonymizedRideIsReturnedAndRememberedWithoutItsDestination() {
        insertCashHandover();
        Instant createdAt = LIMIT.minus(Duration.ofDays(40));
        UUID id = insert(createdAt, "ACCEPTEE", Kind.HAILED_WITHOUT_DESTINATION);
        jdbc.update(
                "UPDATE fidju.rides SET status = 'EN_COURSE', started_at = ? WHERE id = ?",
                createdAt.plusSeconds(5).atOffset(ZoneOffset.UTC),
                id);
        assertThat(task(10).anonymize().rides()).isEqualTo(1);
        UUID caller = UUID.randomUUID();
        UUID key = UUID.randomUUID();

        RideViews.RideView[] returned = new RideViews.RideView[1];
        var response = idempotency.execute(
                new RideIdempotency.Call(caller, key, "completeRide", "empreinte fictive", 200, "/api/v1/rides/" + id),
                () -> {
                    returned[0] = rideService.complete(
                            id,
                            new RideReader(DRIVER, Set.of(Role.DRIVER), VEHICLE),
                            new RideCompletionOrder(
                                    new Place(new GeoPoint(12.59021, -16.26654), "Arrivée fictive de test", null),
                                    null,
                                    null));
                    return returned[0];
                });

        assertThat(returned[0].status()).isEqualTo(RideStatus.TERMINEE);
        assertThat(returned[0].dropoff()).isNull();
        assertThat(response.getBody().toString())
                .doesNotContain("Arrivée fictive de test")
                .doesNotContain("12.59021")
                .doesNotContain("-16.26654");
        String remembered = jdbc.queryForObject(
                "SELECT response_body FROM fidju.ride_idempotent_requests WHERE caller_id = ? AND idempotency_key = ?",
                String.class,
                caller,
                key);
        assertThat(remembered)
                .contains("TERMINEE")
                .doesNotContain("Arrivée fictive de test")
                .doesNotContain("12.59021")
                .doesNotContain("-16.26654");
    }

    @Test
    void theStoredRideHandedBackByTheRepositoryForAnAnonymizedRideHasNoReasonNorDestination() {
        UUID id = insert(LIMIT.minus(Duration.ofDays(40)), "RECHERCHE");
        assertThat(task(10).anonymize().rides()).isEqualTo(1);

        StoredRide written = new TransactionTemplate(transactionManager).execute(transaction -> {
            StoredRide ride = rideRepository.lockById(id).orElseThrow();
            return rideRepository.updateStatus(
                    ride,
                    ride.cancelled(OPERATOR_USER, Role.OPERATOR, "Motif fictif réécrit", NOW));
        });

        assertThat(written.cancellation().reason()).isNull();
        assertThat(written.dropoff()).isNull();
    }

    @Test
    void theStoredRideHandedBackByTheRepositoryForARideNotYetAnonymizedKeepsItsReason() {
        UUID id = insert(NOW.minus(Duration.ofDays(2)), "RECHERCHE");

        StoredRide written = new TransactionTemplate(transactionManager).execute(transaction -> {
            StoredRide ride = rideRepository.lockById(id).orElseThrow();
            return rideRepository.updateStatus(
                    ride,
                    ride.cancelled(OPERATOR_USER, Role.OPERATOR, "Motif fictif conservé", NOW));
        });

        assertThat(written.cancellation().reason()).isEqualTo("Motif fictif conservé");
    }

    /** Véhicule, service fermé et remise de caisse à valider : ils ne doivent pas bouger. */
    private void insertCashHandover() {
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status, created_at)"
                        + " VALUES (?, 'ZG-AN1', 'Modèle fictif', 3, 0, 'ACTIVE', now())",
                VEHICLE);
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km, ended_at,"
                        + " end_odometer_km, closed_by_role) VALUES (?, ?, ?, 'CLOSED', now() - interval '10 hours', 100, now(), 110, 'DRIVER')",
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

    /** Forme de la course insérée. */
    private enum Kind {
        /** Course saisie par l'opérateur, avec le client, départ, arrivée (libellés) et deux repères. */
        OPERATOR_FULL,
        /** Idem, sans repère. */
        NO_LANDMARK,
        /** Course hélée : chauffeur, véhicule et service du test, sans client ni destination. */
        HAILED_WITHOUT_DESTINATION
    }

    private UUID insert(Instant createdAt, String status) {
        return insert(createdAt, status, Kind.OPERATOR_FULL);
    }

    /** Course d'origine {@code APP} du passager {@code passenger}, avec départ et arrivée (libellés), sans client. */
    private UUID insertAppRide(Instant createdAt, UUID passenger) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, pickup_point, pickup_label,"
                        + " dropoff_point, dropoff_label, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, price_estimate_id, passenger_id, created_at)"
                        + " VALUES (?, 'APP', 'RECHERCHE', 2, 2,"
                        + " ST_SetSRID(ST_MakePoint(-16.27311, 12.58337), 4326)::geography, 'Départ fictif de test',"
                        + " ST_SetSRID(ST_MakePoint(-16.26654, 12.59021), 4326)::geography, 'Arrivée fictive de test',"
                        + " ?, 500, 0, 500, 'CASH', ?, ?, ?)",
                id,
                fare,
                UUID.randomUUID(),
                passenger,
                createdAt.atOffset(ZoneOffset.UTC));
        return id;
    }

    /** Course créée à l'instant donné, avec toutes les données visées par l'anonymisation selon la forme. */
    private UUID insert(Instant createdAt, String status, Kind kind) {
        UUID id = UUID.randomUUID();
        boolean hailed = kind == Kind.HAILED_WITHOUT_DESTINATION;
        boolean operator = !hailed;
        boolean landmarks = kind == Kind.OPERATOR_FULL;
        boolean cancelled = status.equals("ANNULEE");
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, pickup_label, dropoff_point, dropoff_label, fare_id, announced_price_xof,"
                        + " discount_xof, amount_due_xof, payment_method, customer_phone, customer_name,"
                        + " customer_language, price_estimate_id, driver_note, pickup_landmark_id, dropoff_landmark_id,"
                        + " cancelled_at, cancelled_by_user_id, cancelled_by_role, cancelled_from_status,"
                        + " cancellation_reason, created_at)"
                        + " VALUES (?, ?, ?, 2, 2, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(-16.27311, 12.58337), 4326)::geography, ?,"
                        + " CASE WHEN ? THEN ST_SetSRID(ST_MakePoint(-16.26654, 12.59021), 4326)::geography END, ?,"
                        + " ?, 500, 0, 500, 'CASH', ?, ?, ?, ?, ?, ?, ?,"
                        + " CASE WHEN ? THEN CAST(? AS timestamptz) END, CASE WHEN ? THEN CAST(? AS uuid) END, CASE WHEN ? THEN 'OPERATOR' END,"
                        + " CASE WHEN ? THEN 'RECHERCHE' END, CASE WHEN ? THEN CAST(? AS varchar) END, ?)",
                id,
                hailed ? "HELEE" : "OPERATEUR",
                status,
                hailed ? DRIVER : null,
                hailed ? VEHICLE : null,
                hailed ? SHIFT : null,
                "Départ fictif de test",
                operator,
                operator ? "Arrivée fictive de test" : null,
                fare,
                operator ? PHONE : null,
                operator ? NAME : null,
                operator ? "fr" : null,
                operator ? UUID.randomUUID() : null,
                operator ? NOTE : null,
                landmarks ? UUID.randomUUID() : null,
                landmarks ? UUID.randomUUID() : null,
                cancelled,
                createdAt.plusSeconds(1).atOffset(ZoneOffset.UTC),
                cancelled,
                UUID.randomUUID(),
                cancelled,
                cancelled,
                cancelled,
                REASON,
                createdAt.atOffset(ZoneOffset.UTC));
        return id;
    }
}
