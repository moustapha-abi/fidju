package sn.fidju.fleet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;

/**
 * Migration V7 (plans d'entretien) et contraintes de la base, éprouvées en SQL sous le rôle d'exécution
 * {@code fidju_app}, sans passer par le service : la base refuse seule ce que le service refuse.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class MaintenancePlanSchemaIntegrationTests {

    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-000000000001");
    private static final UUID PLAN = UUID.fromString("0190d0a0-0000-7000-8000-0000000000e1");

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void oneVehicle() {
        emptyTables();
        jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status, created_at)"
                + " VALUES (?, 'DK-1', 'Bajaj', 3, 0, 'ACTIVE', now())", VEHICLE);
    }

    @AfterEach
    void emptyTables() {
        // Les services (module driver) référencent aussi les véhicules (shifts_vehicle_fk) : supprimés d'abord.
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
    }

    @Test
    void migrationV7IsAppliedByTheMigrationRoleAndTheAppRoleHasDataRightsOnly() {
        JdbcTemplate migration = new JdbcTemplate(new DriverManagerDataSource(
                TestDatabase.container().getJdbcUrl(), TestDatabase.MIGRATION_USER, TestDatabase.MIGRATION_PASSWORD));
        assertThat(migration.queryForObject(
                        "SELECT installed_by FROM fidju.flyway_schema_history WHERE version = '7' AND success",
                        String.class))
                .isEqualTo("fidju_migration");
        assertThat(jdbc.queryForObject(
                        "SELECT tableowner FROM pg_tables WHERE schemaname = 'fidju' AND tablename = 'maintenance_plans'",
                        String.class))
                .isEqualTo("fidju_migration");
        for (String privilege : new String[] {"SELECT", "INSERT", "UPDATE", "DELETE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.maintenance_plans', ?)", Boolean.class, privilege))
                    .as(privilege)
                    .isTrue();
        }
    }

    @Test
    void columnTypesFollowAdr0015AndTheIdentifierHasNoDefault() {
        Map<String, String> types = Map.of(
                "id", "uuid",
                "vehicle_id", "uuid",
                "due_odometer_km", "bigint",
                "due_date", "date",
                "interval_km", "bigint",
                "interval_days", "integer",
                "notice_km", "bigint",
                "notice_days", "integer",
                "created_at", "timestamp with time zone");
        types.forEach((column, type) -> assertThat(jdbc.queryForObject(
                        "SELECT data_type FROM information_schema.columns WHERE table_schema = 'fidju'"
                                + " AND table_name = 'maintenance_plans' AND column_name = ?",
                        String.class, column))
                .as(column)
                .isEqualTo(type));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM information_schema.columns WHERE table_schema = 'fidju'"
                                + " AND table_name = 'maintenance_plans' AND column_default IS NOT NULL",
                        Integer.class))
                .isZero();
    }

    @Test
    void validPlansAreStored() {
        insert("5000", "NULL", "NULL", "NULL", "NULL", "NULL");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        insert("NULL", "DATE '2026-12-01'", "1", "1", "0", "0");

        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.maintenance_plans", Integer.class)).isEqualTo(1);
    }

    @ParameterizedTest(name = "{6}")
    @CsvSource({
        "NULL, NULL, NULL, NULL, NULL, NULL, maintenance_plans_due_ck",
        "-1, NULL, NULL, NULL, NULL, NULL, maintenance_plans_due_odometer_km_ck",
        "5000, NULL, 0, NULL, NULL, NULL, maintenance_plans_interval_km_ck",
        "5000, NULL, NULL, 0, NULL, NULL, maintenance_plans_interval_days_ck",
        "5000, NULL, NULL, NULL, -1, NULL, maintenance_plans_notice_km_ck",
        "5000, NULL, NULL, NULL, NULL, -1, maintenance_plans_notice_days_ck"
    })
    void invalidPlansAreRefusedByTheDatabase(
            String dueKm, String dueDate, String intervalKm, String intervalDays, String noticeKm, String noticeDays,
            String constraint) {
        assertThatThrownBy(() -> insert(dueKm, dueDate, intervalKm, intervalDays, noticeKm, noticeDays))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(constraint);
    }

    @Test
    void blankLabelAndUnknownVehicleAreRefused() {
        assertThatThrownBy(() -> jdbc.update("INSERT INTO fidju.maintenance_plans (id, vehicle_id, label,"
                        + " due_odometer_km, active, created_at) VALUES (?, ?, '  ', 5000, true, now())", PLAN, VEHICLE))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("maintenance_plans_label_not_blank_ck");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO fidju.maintenance_plans (id, vehicle_id, label,"
                        + " due_odometer_km, active, created_at) VALUES (?, ?, 'Vidange', 5000, true, now())", PLAN,
                        UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("maintenance_plans_vehicle_fk");
    }

    @Test
    void aVehicleWithPlansCannotBeDeleted() {
        insert("5000", "NULL", "NULL", "NULL", "NULL", "NULL");

        assertThatThrownBy(() -> jdbc.update("DELETE FROM fidju.vehicles WHERE id = ?", VEHICLE))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("maintenance_plans_vehicle_fk");
    }

    /** Valeurs SQL littérales, fixées par le test (aucune saisie extérieure). */
    private void insert(
            String dueKm, String dueDate, String intervalKm, String intervalDays, String noticeKm, String noticeDays) {
        jdbc.update("INSERT INTO fidju.maintenance_plans (id, vehicle_id, label, due_odometer_km, due_date, interval_km,"
                        + " interval_days, notice_km, notice_days, active, created_at) VALUES (?, ?, 'Vidange', "
                        + dueKm + ", " + dueDate + ", " + intervalKm + ", " + intervalDays + ", " + noticeKm + ", "
                        + noticeDays + ", true, now())",
                PLAN, VEHICLE);
    }
}
