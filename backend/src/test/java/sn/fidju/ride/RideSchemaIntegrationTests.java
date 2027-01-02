package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;

/**
 * Migration V10 et contraintes des tables {@code rides} et {@code ride_events}, éprouvées en SQL sous le rôle
 * d'exécution {@code fidju_app}, sans passer par le service : la base refuse seule ce que le service refuse. Le journal
 * des transitions est en ajout seul : {@code afterMigrate.sql} retire à {@code fidju_app} la modification et le vidage.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class RideSchemaIntegrationTests {

    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-0000000002e1");
    private static final String PERMISSION_DENIED = "permission denied";

    @Autowired
    private JdbcTemplate jdbc;

    private UUID driver;
    private UUID shift;
    private UUID fare;

    @BeforeEach
    void oneOpenShift() {
        emptyRideTables();
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
        // Les créneaux planifiés (V12) référencent les véhicules et les services : supprimés d'abord.
        jdbc.update("DELETE FROM fidju.planned_shift_changes");
        jdbc.update("DELETE FROM fidju.planned_shifts");
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status, created_at)"
                        + " VALUES (?, 'ZG-301', 'Modèle fictif', 3, 0, 'ACTIVE', now())",
                VEHICLE);
        driver = UUID.randomUUID();
        shift = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                        + " VALUES (?, ?, ?, 'OPEN', now(), 0)",
                shift,
                driver,
                VEHICLE);
        fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
    }

    @AfterEach
    void leaveNoRide() {
        emptyRideTables();
    }

    private void emptyRideTables() {
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        jdbc.update("DELETE FROM fidju.ride_idempotent_requests");
    }

    // ---------------------------------------------------------------- migration et droits

    @Test
    void migrationV10IsAppliedByTheMigrationRole() {
        assertThat(asMigrationRole().queryForObject(
                        "SELECT installed_by FROM fidju.flyway_schema_history WHERE version = '10' AND success",
                        String.class))
                .isEqualTo("fidju_migration");
        for (String table : new String[] {"rides", "ride_events", "ride_idempotent_requests"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT tableowner FROM pg_tables WHERE schemaname = 'fidju' AND tablename = ?",
                            String.class,
                            table))
                    .as(table)
                    .isEqualTo("fidju_migration");
        }
        assertThat(jdbc.queryForObject(
                        "SELECT format_type(atttypid, atttypmod) FROM pg_attribute"
                                + " WHERE attrelid = 'fidju.rides'::regclass AND attname = 'pickup_point'",
                        String.class))
                .isEqualTo("geography(Point,4326)");
    }

    @Test
    void theRideJournalIsAppendOnlyForTheAppRole() {
        assertThat(jdbc.queryForObject("SELECT current_user", String.class)).isEqualTo("fidju_app");
        assertJournalPrivileges();
        // Les courses elles-mêmes changent de statut : fidju_app garde UPDATE sur rides.
        assertThat(jdbc.queryForObject("SELECT has_table_privilege('fidju.rides', 'UPDATE')", Boolean.class))
                .isTrue();

        UUID ride = insertHailedRide(driver);
        insertCreationEvent(ride);

        assertThatThrownBy(() -> jdbc.update("UPDATE fidju.ride_events SET to_status = 'TERMINEE'"))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining(PERMISSION_DENIED);
        assertThatThrownBy(() -> jdbc.update("UPDATE fidju.ride_events SET actor_role = 'SYSTEM'"))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining(PERMISSION_DENIED);
        // Depuis V80 (L1-ACC-03), fidju_app peut seulement retirer un passager auteur : le déclencheur refuse le reste.
        assertThatThrownBy(() -> jdbc.update("UPDATE fidju.ride_events SET actor_user_id = NULL"))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining("ride_events_actor_guard");
        assertThat(jdbc.queryForObject("SELECT actor_user_id FROM fidju.ride_events", UUID.class))
                .isEqualTo(driver);
        assertThatThrownBy(() -> jdbc.execute("TRUNCATE fidju.ride_events"))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining(PERMISSION_DENIED);
        assertThat(jdbc.queryForObject("SELECT to_status FROM fidju.ride_events", String.class))
                .isEqualTo("EN_COURSE");
    }

    /** Le déploiement rejoue roles-coeur.sh, qui redonne UPDATE ; le démarrage du cœur le retire de nouveau. */
    @Test
    void journalPrivilegesAreReducedAgainAfterEachDeployment() {
        TestDatabase.replayRolesScript();
        assertThat(jdbc.queryForObject("SELECT has_table_privilege('fidju.ride_events', 'UPDATE')", Boolean.class))
                .isTrue();

        Flyway.configure()
                .dataSource(TestDatabase.container().getJdbcUrl(), TestDatabase.MIGRATION_USER,
                        TestDatabase.MIGRATION_PASSWORD)
                .schemas("fidju")
                .defaultSchema("fidju")
                .createSchemas(false)
                .locations("classpath:db/migration")
                .load()
                .migrate();

        assertJournalPrivileges();
    }

    // ---------------------------------------------------------------- contraintes

    @Test
    void aDriverHasAtMostOneActiveRide() {
        insertHailedRide(driver);

        assertThatThrownBy(() -> insertHailedRide(driver))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("rides_active_driver_uk");
    }

    @Test
    void theAmountDueIsTheAnnouncedPriceMinusTheDiscount() {
        assertThatThrownBy(() -> insertRide("HELEE", 500, 0, 450, 1, 1))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("rides_amounts_ck");
        assertThatThrownBy(() -> insertRide("APP", 500, 600, -100, 1, 1))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("rides_amounts_ck");
    }

    @Test
    void aHailedRideHasNoDiscount() {
        assertThatThrownBy(() -> insertRide("HELEE", 500, 100, 400, 1, 1))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("rides_hailed_ck");
    }

    @Test
    void versionAndRevisionStartAtOneAndRevisionNeverLagsBehind() {
        assertThatThrownBy(() -> insertRide("HELEE", 500, 0, 500, 0, 1))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("rides_version_ck");
        assertThatThrownBy(() -> insertRide("HELEE", 500, 0, 500, 2, 1))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("rides_revision_ck");
    }

    @Test
    void onlyTheCreationEventHasNoPreviousStatus() {
        UUID ride = insertHailedRide(driver);
        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO fidju.ride_events (id, ride_id, sequence, from_status, to_status, actor_user_id,"
                                + " actor_role, recorded_at) VALUES (?, ?, 2, NULL, 'TERMINEE', ?, 'DRIVER', now())",
                        UUID.randomUUID(),
                        ride,
                        driver))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ride_events_creation_ck");
        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO fidju.ride_events (id, ride_id, sequence, from_status, to_status, actor_user_id,"
                                + " actor_role, recorded_at) VALUES (?, ?, 1, NULL, 'EN_COURSE', NULL, 'DRIVER', now())",
                        UUID.randomUUID(),
                        ride))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ride_events_actor_ck");
    }

    // ---------------------------------------------------------------- outils

    private void assertJournalPrivileges() {
        for (String granted : new String[] {"SELECT", "INSERT", "DELETE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.ride_events', ?)", Boolean.class, granted))
                    .as(granted)
                    .isTrue();
        }
        for (String revoked : new String[] {"UPDATE", "TRUNCATE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.ride_events', ?)", Boolean.class, revoked))
                    .as(revoked)
                    .isFalse();
        }
    }

    private UUID insertHailedRide(UUID rideDriver) {
        return insertRide("HELEE", 500, 0, 500, 1, 1, rideDriver);
    }

    private UUID insertRide(String origin, long price, long discount, long due, long version, long revision) {
        return insertRide(origin, price, discount, due, version, revision, driver);
    }

    private UUID insertRide(
            String origin, long price, long discount, long due, long version, long revision, UUID rideDriver) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, fare_id, announced_price_xof, discount_xof, amount_due_xof, payment_method,"
                        + " created_at, started_at) VALUES (?, ?, 'EN_COURSE', ?, ?, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography, ?, ?, ?, ?, 'CASH', now(), now())",
                id,
                origin,
                version,
                revision,
                rideDriver,
                VEHICLE,
                shift,
                fare,
                price,
                discount,
                due);
        return id;
    }

    private void insertCreationEvent(UUID ride) {
        jdbc.update(
                "INSERT INTO fidju.ride_events (id, ride_id, sequence, from_status, to_status, actor_user_id,"
                        + " actor_role, recorded_at) VALUES (?, ?, 1, NULL, 'EN_COURSE', ?, 'DRIVER', now())",
                UUID.randomUUID(),
                ride,
                driver);
    }

    private static JdbcTemplate asMigrationRole() {
        return new JdbcTemplate(new DriverManagerDataSource(
                TestDatabase.container().getJdbcUrl(), TestDatabase.MIGRATION_USER, TestDatabase.MIGRATION_PASSWORD));
    }
}
