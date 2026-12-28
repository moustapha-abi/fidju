package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;

/**
 * Migration V5 sur la vraie base (Testcontainers) : tables {@code shifts} et {@code driver_idempotent_requests}, droits
 * de {@code fidju_app} et contraintes, essayées en SQL sous le rôle d'exécution.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class DriverSchemaIntegrationTests {

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000000d1");
    private static final UUID V2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000000d2");
    private static final UUID DRIVER_A = UUID.fromString("5d1f0a8e-0000-4000-8000-00000000000a");
    private static final UUID DRIVER_B = UUID.fromString("5d1f0a8e-0000-4000-8000-00000000000b");

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void emptyTables() {
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
        // Les créneaux planifiés (V12) référencent les véhicules et les services : supprimés d'abord.
        jdbc.update("DELETE FROM fidju.planned_shift_changes");
        jdbc.update("DELETE FROM fidju.planned_shifts");
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.shifts");
        // Les plans d'entretien (module fleet) référencent les véhicules (maintenance_plans_vehicle_fk).
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
        insertVehicle(V1, "ZG-D01");
        insertVehicle(V2, "ZG-D02");
    }

    @Test
    void migrationV5IsAppliedByTheMigrationRoleAndTheAppRoleCanUseTheTables() {
        assertThat(asMigrationRole().queryForObject(
                        "SELECT installed_by FROM fidju.flyway_schema_history WHERE version = '5' AND success",
                        String.class))
                .isEqualTo("fidju_migration");
        assertThat(jdbc.queryForList(
                        "SELECT tableowner FROM pg_tables WHERE schemaname = 'fidju'"
                                + " AND tablename IN ('shifts', 'driver_idempotent_requests')",
                        String.class))
                .containsOnly("fidju_migration")
                .hasSize(2);
        for (String table : new String[] {"fidju.shifts", "fidju.driver_idempotent_requests"}) {
            for (String privilege : new String[] {"SELECT", "INSERT", "UPDATE", "DELETE"}) {
                assertThat(jdbc.queryForObject("SELECT has_table_privilege(?, ?)", Boolean.class, table, privilege))
                        .as("%s sur %s", privilege, table)
                        .isTrue();
            }
        }
    }

    @Test
    void columnsUseUuidTimestamptzAndBigintWithoutDefaultIdentifier() {
        assertThat(jdbc.queryForList(
                        "SELECT column_name || ':' || data_type FROM information_schema.columns"
                                + " WHERE table_schema = 'fidju' AND table_name = 'shifts' ORDER BY column_name",
                        String.class))
                .containsExactly(
                        "closed_by_role:character varying",
                        "closed_by_user_id:uuid",
                        "driver_id:uuid",
                        "end_occurred_at:timestamp with time zone",
                        "end_odometer_km:bigint",
                        "ended_at:timestamp with time zone",
                        "id:uuid",
                        "start_occurred_at:timestamp with time zone",
                        "start_odometer_km:bigint",
                        "started_at:timestamp with time zone",
                        "status:character varying",
                        "vehicle_id:uuid");
        assertThat(jdbc.queryForObject(
                        "SELECT column_default FROM information_schema.columns"
                                + " WHERE table_schema = 'fidju' AND table_name = 'shifts' AND column_name = 'id'",
                        String.class))
                .isNull();
    }

    @Test
    void oneOpenShiftPerDriverAndPerVehicle() {
        insertOpenShift(DRIVER_A, V1, 100);
        assertViolates(() -> insertOpenShift(DRIVER_A, V2, 0), "shifts_open_driver_uk");
        assertViolates(() -> insertOpenShift(DRIVER_B, V1, 100), "shifts_open_vehicle_uk");
        // Le même chauffeur et le même véhicule peuvent avoir autant de services fermés que nécessaire.
        jdbc.update("UPDATE fidju.shifts SET status = 'CLOSED', closed_by_role = 'DRIVER', ended_at = started_at, end_odometer_km = 120");
        assertThatCode(() -> insertOpenShift(DRIVER_A, V1, 120)).doesNotThrowAnyException();
        jdbc.update("UPDATE fidju.shifts SET status = 'CLOSED', closed_by_role = 'DRIVER', ended_at = started_at, end_odometer_km = 130"
                + " WHERE status = 'OPEN'");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.shifts WHERE status = 'CLOSED'", Integer.class))
                .isEqualTo(2);
    }

    @Test
    void statusOdometersAndClosureAreChecked() {
        assertViolates(() -> insertShift(DRIVER_A, V1, "PAUSE", 0), "shifts_status_ck");
        assertViolates(() -> insertShift(DRIVER_A, V1, "OPEN", -1), "shifts_start_odometer_km_ck");
        UUID id = insertOpenShift(DRIVER_A, V1, 100);
        // Fin inférieure au début.
        assertViolates(
                () -> jdbc.update(
                        "UPDATE fidju.shifts SET status = 'CLOSED', closed_by_role = 'DRIVER', ended_at = started_at, end_odometer_km = 99"
                                + " WHERE id = ?",
                        id),
                "shifts_end_odometer_km_ck");
        // Fermé sans heure de fin, ou ouvert avec un kilométrage de fin.
        assertViolates(
                () -> jdbc.update(
                        "UPDATE fidju.shifts SET status = 'CLOSED', closed_by_role = 'DRIVER', end_odometer_km = 120 WHERE id = ?", id),
                "shifts_closure_ck");
        assertViolates(
                () -> jdbc.update("UPDATE fidju.shifts SET end_odometer_km = 120 WHERE id = ?", id),
                "shifts_closure_ck");
        // Fin avant le début.
        assertViolates(
                () -> jdbc.update(
                        "UPDATE fidju.shifts SET status = 'CLOSED', closed_by_role = 'DRIVER', ended_at = started_at - interval '1 second',"
                                + " end_odometer_km = 120 WHERE id = ?",
                        id),
                "shifts_ended_after_started_ck");
    }

    @Test
    void aShiftReferencesAKnownVehicle() {
        assertViolates(() -> insertOpenShift(DRIVER_A, UUID.randomUUID(), 0), "shifts_vehicle_fk");
    }

    @Test
    void oneStoredResponsePerCallerAndKey() {
        UUID key = UUID.randomUUID();
        insertStoredResponse(DRIVER_A, key, 201);
        assertViolates(() -> insertStoredResponse(DRIVER_A, key, 201), "driver_idempotent_requests_caller_key_uk");
        // La même clé d'un autre appelant est une autre clé.
        assertThatCode(() -> insertStoredResponse(DRIVER_B, key, 201)).doesNotThrowAnyException();
        assertViolates(
                () -> insertStoredResponse(DRIVER_A, UUID.randomUUID(), 500),
                "driver_idempotent_requests_response_status_ck");
        assertViolates(
                () -> jdbc.update(
                        "INSERT INTO fidju.driver_idempotent_requests (id, caller_id, idempotency_key, operation,"
                                + " request_hash, response_status, response_body, created_at)"
                                + " VALUES (?, ?, ?, 'openShift', '\\x00'::bytea, 201, '{}', now())",
                        UUID.randomUUID(),
                        DRIVER_A,
                        UUID.randomUUID()),
                "driver_idempotent_requests_request_hash_ck");
    }

    private void insertVehicle(UUID id, String plate) {
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status, created_at)"
                        + " VALUES (?, ?, 'Bajaj', 3, 0, 'ACTIVE', now())",
                id,
                plate);
    }

    private UUID insertOpenShift(UUID driver, UUID vehicle, long startKm) {
        return insertShift(driver, vehicle, "OPEN", startKm);
    }

    private UUID insertShift(UUID driver, UUID vehicle, String status, long startKm) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                        + " VALUES (?, ?, ?, ?, now(), ?)",
                id,
                driver,
                vehicle,
                status,
                startKm);
        return id;
    }

    private void insertStoredResponse(UUID caller, UUID key, int status) {
        jdbc.update(
                "INSERT INTO fidju.driver_idempotent_requests (id, caller_id, idempotency_key, operation, request_hash,"
                        + " response_status, response_body, created_at)"
                        + " VALUES (?, ?, ?, 'openShift', ?, ?, '{}', now())",
                UUID.randomUUID(),
                caller,
                key,
                new byte[32],
                status);
    }

    private static JdbcTemplate asMigrationRole() {
        return new JdbcTemplate(new DriverManagerDataSource(
                TestDatabase.container().getJdbcUrl(), TestDatabase.MIGRATION_USER, TestDatabase.MIGRATION_PASSWORD));
    }

    private static void assertViolates(Runnable statement, String constraint) {
        assertThatThrownBy(statement::run)
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(constraint);
    }
}
