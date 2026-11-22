package sn.fidju.fleet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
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
 * Migration V14 (entretiens réalisés) et contraintes de la base, éprouvées en SQL sous le rôle d'exécution
 * {@code fidju_app}, sans passer par le service : la base refuse seule ce que le service refuse.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class MaintenanceRecordSchemaIntegrationTests {

    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-000000000001");
    private static final UUID OTHER_VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-000000000002");
    private static final UUID PLAN = UUID.fromString("0190d0a0-0000-7000-8000-0000000000e1");
    private static final UUID RECORD = UUID.fromString("0190d0a0-0000-7000-8000-0000000000f1");
    private static final UUID USER = UUID.fromString("0190d0a0-0000-7000-8000-0000000000a1");
    private static final String PERMISSION_DENIED = "permission denied";

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void twoVehiclesAndAPlan() {
        emptyTables();
        jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status,"
                + " created_at) VALUES (?, 'DK-1', 'Bajaj', 3, 0, 'ACTIVE', now())", VEHICLE);
        jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status,"
                + " created_at) VALUES (?, 'DK-2', 'Bajaj', 3, 0, 'ACTIVE', now())", OTHER_VEHICLE);
        jdbc.update("INSERT INTO fidju.maintenance_plans (id, vehicle_id, label, due_odometer_km, active, created_at)"
                + " VALUES (?, ?, 'Vidange', 5000, true, now())", PLAN, VEHICLE);
    }

    @AfterEach
    void emptyTables() {
        jdbc.update("UPDATE fidju.maintenance_plans SET last_maintenance_record_id = NULL, completed_at = NULL");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.maintenance_records");
        // Les services (module driver) référencent aussi les véhicules (shifts_vehicle_fk) : supprimés d'abord.
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        jdbc.update("DELETE FROM fidju.vehicles");
    }

    @Test
    void migrationV14IsAppliedByTheMigrationRoleAndTheAppRoleCanOnlyAppend() {
        JdbcTemplate migration = new JdbcTemplate(new DriverManagerDataSource(
                TestDatabase.container().getJdbcUrl(), TestDatabase.MIGRATION_USER, TestDatabase.MIGRATION_PASSWORD));
        assertThat(migration.queryForObject(
                        "SELECT installed_by FROM fidju.flyway_schema_history WHERE version = '14' AND success",
                        String.class))
                .isEqualTo("fidju_migration");
        assertThat(jdbc.queryForObject(
                        "SELECT tableowner FROM pg_tables WHERE schemaname = 'fidju' AND tablename = 'maintenance_records'",
                        String.class))
                .isEqualTo("fidju_migration");
        assertHistoryPrivileges();
    }

    /**
     * Défense en profondeur (revue conformité) : sous fidju_app, un entretien enregistré ne se réécrit pas, sauf son
     * kilométrage, que la correction de son relevé met à jour ({@code correctOdometerReading}, V25).
     */
    @Test
    void theMaintenanceHistoryIsAppendOnlyForTheAppRoleExceptTheCorrectedOdometer() {
        assertThat(jdbc.queryForObject("SELECT current_user", String.class)).isEqualTo("fidju_app");
        insertRecord(RECORD, VEHICLE, PLAN, "1000", "'Vidange'", "'FLEET_MANAGER'");

        assertThat(jdbc.update("UPDATE fidju.maintenance_records SET odometer_km = 2000 WHERE id = ?", RECORD))
                .isEqualTo(1);
        assertThatThrownBy(() -> jdbc.update("UPDATE fidju.maintenance_records SET performed_at = now()"))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining(PERMISSION_DENIED);
        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE fidju.maintenance_records SET description = 'Autre', recorded_by_user_id = ?",
                        UUID.randomUUID()))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining(PERMISSION_DENIED);
        assertThatThrownBy(() -> jdbc.execute("TRUNCATE fidju.maintenance_records"))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining(PERMISSION_DENIED);
        assertThat(jdbc.queryForObject(
                        "SELECT description FROM fidju.maintenance_records WHERE id = ?", String.class, RECORD))
                .isEqualTo("Vidange");
        assertThat(jdbc.queryForObject(
                        "SELECT recorded_by_user_id FROM fidju.maintenance_records WHERE id = ?", UUID.class, RECORD))
                .isEqualTo(USER);
    }

    /** Le déploiement rejoue roles-coeur.sh, qui redonne UPDATE ; le démarrage du cœur le retire de nouveau. */
    @Test
    void historyPrivilegesAreReducedAgainAfterEachDeployment() {
        TestDatabase.replayRolesScript();
        assertThat(jdbc.queryForObject(
                        "SELECT has_table_privilege('fidju.maintenance_records', 'UPDATE')", Boolean.class))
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

        assertHistoryPrivileges();
    }

    private void assertHistoryPrivileges() {
        for (String granted : new String[] {"SELECT", "INSERT", "DELETE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.maintenance_records', ?)", Boolean.class, granted))
                    .as(granted)
                    .isTrue();
        }
        for (String revoked : new String[] {"UPDATE", "TRUNCATE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.maintenance_records', ?)", Boolean.class, revoked))
                    .as(revoked)
                    .isFalse();
        }
    }

    @Test
    void columnTypesFollowAdr0015AndNothingHasADefault() {
        Map<String, String> types = Map.of(
                "id", "uuid",
                "vehicle_id", "uuid",
                "maintenance_plan_id", "uuid",
                "performed_at", "timestamp with time zone",
                "odometer_km", "bigint",
                "description", "character varying",
                "recorded_by_user_id", "uuid",
                "created_at", "timestamp with time zone");
        types.forEach((column, type) -> assertThat(jdbc.queryForObject(
                        "SELECT data_type FROM information_schema.columns WHERE table_schema = 'fidju'"
                                + " AND table_name = 'maintenance_records' AND column_name = ?",
                        String.class, column))
                .as(column)
                .isEqualTo(type));
        assertThat(jdbc.queryForObject(
                        "SELECT character_maximum_length FROM information_schema.columns WHERE table_schema = 'fidju'"
                                + " AND table_name = 'maintenance_records' AND column_name = 'description'",
                        Integer.class))
                .isEqualTo(2_000);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM information_schema.columns WHERE table_schema = 'fidju'"
                                + " AND table_name IN ('maintenance_records', 'maintenance_plans')"
                                + " AND column_default IS NOT NULL",
                        Integer.class))
                .isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT data_type FROM information_schema.columns WHERE table_schema = 'fidju'"
                                + " AND table_name = 'maintenance_plans' AND column_name = 'completed_at'",
                        String.class))
                .isEqualTo("timestamp with time zone");
    }

    @Test
    void aValidRecordWithOrWithoutPlanIsStoredAndBecomesThePlansLastRecord() {
        insertRecord(RECORD, VEHICLE, PLAN, "1000", "'Vidange'", "'FLEET_MANAGER'");
        insertRecord(UUID.randomUUID(), VEHICLE, null, "1000", "'Réparation'", "'ADMIN'");
        jdbc.update("UPDATE fidju.maintenance_plans SET last_maintenance_record_id = ?, completed_at = now()"
                + " WHERE id = ?", RECORD, PLAN);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.maintenance_records", Integer.class)).isEqualTo(2);
    }

    @Test
    void aPlanOfAnotherVehicleIsRefusedByTheDatabase() {
        assertThatThrownBy(() -> insertRecord(RECORD, OTHER_VEHICLE, PLAN, "1000", "'Vidange'", "'FLEET_MANAGER'"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("maintenance_records_plan_fk");
    }

    @Test
    void invalidRecordsAreRefusedByTheDatabase() {
        assertThatThrownBy(() -> insertRecord(RECORD, VEHICLE, null, "-1", "'Vidange'", "'FLEET_MANAGER'"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("maintenance_records_odometer_km_ck");
        assertThatThrownBy(() -> insertRecord(RECORD, VEHICLE, null, "1", "'  '", "'FLEET_MANAGER'"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("maintenance_records_description_not_blank_ck");
        assertThatThrownBy(() -> insertRecord(RECORD, VEHICLE, null, "1", "'Vidange'", "'OPERATOR'"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("maintenance_records_recorded_by_role_ck");
        assertThatThrownBy(() -> insertRecord(RECORD, UUID.randomUUID(), null, "1", "'Vidange'", "'ADMIN'"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("maintenance_records_vehicle_fk");
    }

    @Test
    void aPlanIsOnlyCompletedByARecordThatExists() {
        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE fidju.maintenance_plans SET completed_at = now() WHERE id = ?", PLAN))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("maintenance_plans_completed_ck");
        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE fidju.maintenance_plans SET last_maintenance_record_id = ? WHERE id = ?",
                        UUID.randomUUID(), PLAN))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("maintenance_plans_last_record_fk");
    }

    @Test
    void aVehicleOrAPlanWithRecordsCannotBeDeleted() {
        insertRecord(RECORD, VEHICLE, PLAN, "1000", "'Vidange'", "'FLEET_MANAGER'");

        assertThatThrownBy(() -> jdbc.update("DELETE FROM fidju.maintenance_plans WHERE id = ?", PLAN))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("maintenance_records_plan_fk");
        jdbc.update("DELETE FROM fidju.maintenance_records WHERE maintenance_plan_id IS NOT NULL");
        insertRecord(RECORD, VEHICLE, null, "1000", "'Vidange'", "'FLEET_MANAGER'");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM fidju.vehicles WHERE id = ?", VEHICLE))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("maintenance_records_vehicle_fk");
    }

    /** Valeurs SQL littérales, fixées par le test (aucune saisie extérieure). */
    private void insertRecord(
            UUID id, UUID vehicleId, UUID planId, String odometerKm, String description, String role) {
        jdbc.update("INSERT INTO fidju.maintenance_records (id, vehicle_id, maintenance_plan_id, performed_at,"
                        + " odometer_km, description, recorded_by_user_id, recorded_by_role, created_at)"
                        + " VALUES (?, ?, ?, now(), " + odometerKm + ", " + description + ", ?, " + role + ", now())",
                id, vehicleId, planId, USER);
    }
}
