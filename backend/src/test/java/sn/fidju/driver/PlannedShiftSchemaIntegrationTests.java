package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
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
 * Migration V12 sur la vraie base PostgreSQL avec PostGIS et TimescaleDB (Testcontainers) : tables
 * {@code planned_shifts} et {@code planned_shift_changes}, types, droits de {@code fidju_app} et contraintes, essayées
 * en SQL sous le rôle d'exécution. Le journal est en ajout seul : {@code afterMigrate.sql} retire à {@code fidju_app}
 * la modification et le vidage.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class PlannedShiftSchemaIntegrationTests {

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000004a1");
    private static final UUID DRIVER = UUID.fromString("5d1f0a8e-0000-4000-8000-0000000004a1");
    private static final UUID AUTHOR = UUID.fromString("5d1f0a8e-0000-4000-8000-0000000004b1");
    private static final String PERMISSION_DENIED = "permission denied";

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void oneVehicle() {
        deleteAll();
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status, created_at)"
                        + " VALUES (?, 'ZG-PS1', 'Modèle fictif', 3, 0, 'ACTIVE', now())",
                V1);
    }

    /** Les autres classes de test vident {@code vehicles} : aucun créneau ne doit rester derrière. */
    @AfterEach
    void leaveNothing() {
        deleteAll();
    }

    private void deleteAll() {
        jdbc.update("DELETE FROM fidju.planned_shift_changes");
        jdbc.update("DELETE FROM fidju.planned_shifts");
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
    }

    // ---------------------------------------------------------------- migration, types et droits

    @Test
    void migrationV12IsAppliedByTheMigrationRole() {
        assertThat(asMigrationRole().queryForObject(
                        "SELECT installed_by FROM fidju.flyway_schema_history WHERE version = '12' AND success",
                        String.class))
                .isEqualTo("fidju_migration");
        assertThat(jdbc.queryForList(
                        "SELECT tableowner FROM pg_tables WHERE schemaname = 'fidju'"
                                + " AND tablename IN ('planned_shifts', 'planned_shift_changes')",
                        String.class))
                .containsOnly("fidju_migration")
                .hasSize(2);
        for (String privilege : new String[] {"SELECT", "INSERT", "UPDATE", "DELETE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.planned_shifts', ?)", Boolean.class, privilege))
                    .as(privilege)
                    .isTrue();
        }
    }

    @Test
    void columnsUseUuidTimestamptzAndNoDefaultValue() {
        assertThat(jdbc.queryForList(
                        "SELECT column_name || ':' || data_type FROM information_schema.columns"
                                + " WHERE table_schema = 'fidju' AND table_name = 'planned_shifts' ORDER BY column_name",
                        String.class))
                .containsExactly(
                        "created_at:timestamp with time zone",
                        "created_by_id:uuid",
                        "created_by_role:character varying",
                        "driver_id:uuid",
                        "ends_at:timestamp with time zone",
                        "id:uuid",
                        "note:character varying",
                        "shift_id:uuid",
                        "starts_at:timestamp with time zone",
                        "status:character varying",
                        "vehicle_id:uuid");
        assertThat(jdbc.queryForList(
                        "SELECT column_name || ':' || data_type FROM information_schema.columns"
                                + " WHERE table_schema = 'fidju' AND table_name = 'planned_shift_changes'"
                                + " ORDER BY column_name",
                        String.class))
                .containsExactly(
                        "action:character varying",
                        "actor_id:uuid",
                        "actor_role:character varying",
                        "after_state:jsonb",
                        "before_state:jsonb",
                        "id:uuid",
                        "note_changed:boolean",
                        "occurred_at:timestamp with time zone",
                        "planned_shift_id:uuid");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM information_schema.columns WHERE table_schema = 'fidju'"
                                + " AND table_name IN ('planned_shifts', 'planned_shift_changes')"
                                + " AND column_default IS NOT NULL",
                        Integer.class))
                .isZero();
    }

    @Test
    void theJournalIsAppendOnlyForTheAppRole() {
        assertThat(jdbc.queryForObject("SELECT current_user", String.class)).isEqualTo("fidju_app");
        assertJournalPrivileges();
        UUID plannedShift = insertPlannedShift(DRIVER, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z", "PLANNED");
        insertChange(plannedShift, "CREATED", null);

        assertThatThrownBy(() -> jdbc.update("UPDATE fidju.planned_shift_changes SET actor_id = ?", UUID.randomUUID()))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining(PERMISSION_DENIED);
        assertThatThrownBy(() -> jdbc.execute("TRUNCATE fidju.planned_shift_changes"))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining(PERMISSION_DENIED);
        assertThat(jdbc.queryForObject("SELECT actor_id FROM fidju.planned_shift_changes", UUID.class))
                .isEqualTo(AUTHOR);
    }

    /** Le déploiement rejoue roles-coeur.sh, qui redonne UPDATE ; le démarrage du cœur le retire de nouveau. */
    @Test
    void journalPrivilegesAreReducedAgainAfterEachDeployment() {
        TestDatabase.replayRolesScript();
        assertThat(jdbc.queryForObject(
                        "SELECT has_table_privilege('fidju.planned_shift_changes', 'UPDATE')", Boolean.class))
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
    void theEndMustFollowTheStart() {
        assertViolates(
                () -> insertPlannedShift(DRIVER, "2026-11-10T12:00:00Z", "2026-11-10T12:00:00Z", "PLANNED"),
                "planned_shifts_period_ck");
        assertViolates(
                () -> insertPlannedShift(DRIVER, "2026-11-10T12:00:00Z", "2026-11-10T08:00:00Z", "PLANNED"),
                "planned_shifts_period_ck");
    }

    @Test
    void onlyPlannedStartedAndCancelledAreStored() {
        assertViolates(
                () -> insertPlannedShift(DRIVER, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z", "MISSED"),
                "planned_shifts_status_ck");
        assertThatCode(() -> insertPlannedShift(DRIVER, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z", "CANCELLED"))
                .doesNotThrowAnyException();
    }

    @Test
    void aStartedSlotAndOnlyItCarriesItsShift() {
        assertViolates(
                () -> insertPlannedShift(DRIVER, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z", "STARTED"),
                "planned_shifts_started_ck");
        UUID shift = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                        + " VALUES (?, ?, ?, 'OPEN', now(), 0)",
                shift,
                DRIVER,
                V1);
        assertViolates(
                () -> jdbc.update(
                        "INSERT INTO fidju.planned_shifts (id, driver_id, vehicle_id, starts_at, ends_at, status,"
                                + " shift_id, created_by_id, created_by_role, created_at)"
                                + " VALUES (?, ?, ?, '2026-11-10T08:00:00Z', '2026-11-10T12:00:00Z', 'PLANNED', ?, ?,"
                                + " 'FLEET_MANAGER', now())",
                        UUID.randomUUID(), DRIVER, V1, shift, AUTHOR),
                "planned_shifts_started_ck");
    }

    @Test
    void theVehicleMustExistAndTheAuthorRoleIsFromTheContract() {
        assertViolates(
                () -> jdbc.update(
                        "INSERT INTO fidju.planned_shifts (id, driver_id, vehicle_id, starts_at, ends_at, status,"
                                + " created_by_id, created_by_role, created_at)"
                                + " VALUES (?, ?, ?, '2026-11-10T08:00:00Z', '2026-11-10T12:00:00Z', 'PLANNED', ?,"
                                + " 'FLEET_MANAGER', now())",
                        UUID.randomUUID(), DRIVER, UUID.randomUUID(), AUTHOR),
                "planned_shifts_vehicle_fk");
        assertViolates(
                () -> jdbc.update(
                        "INSERT INTO fidju.planned_shifts (id, driver_id, vehicle_id, starts_at, ends_at, status,"
                                + " created_by_id, created_by_role, created_at)"
                                + " VALUES (?, ?, ?, '2026-11-10T08:00:00Z', '2026-11-10T12:00:00Z', 'PLANNED', ?,"
                                + " 'OPERATOR', now())",
                        UUID.randomUUID(), DRIVER, V1, AUTHOR),
                "planned_shifts_created_by_role_ck");
    }

    @Test
    void aCreationHasNoPreviousStateAndOtherActionsHaveOne() {
        UUID plannedShift = insertPlannedShift(DRIVER, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z", "PLANNED");

        assertViolates(() -> insertChange(plannedShift, "CREATED", "{}"), "planned_shift_changes_before_ck");
        assertViolates(() -> insertChange(plannedShift, "UPDATED", null), "planned_shift_changes_before_ck");
        assertViolates(() -> insertChange(plannedShift, "DELETED", "{}"), "planned_shift_changes_action_ck");
        assertViolates(() -> insertChange(UUID.randomUUID(), "CREATED", null), "planned_shift_changes_planned_shift_fk");
        assertThatCode(() -> insertChange(plannedShift, "CANCELLED", "{}")).doesNotThrowAnyException();
    }

    /** V18 : indicateur « note modifiée » toujours renseigné, et porté seulement par une modification. */
    @Test
    void onlyAnUpdateMayBeMarkedNoteChanged() {
        UUID plannedShift = insertPlannedShift(DRIVER, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z", "PLANNED");

        assertThatCode(() -> insertChange(plannedShift, "UPDATED", "{}", true)).doesNotThrowAnyException();
        assertViolates(() -> insertChange(plannedShift, "CREATED", null, true), "planned_shift_changes_note_changed_ck");
        assertViolates(() -> insertChange(plannedShift, "CANCELLED", "{}", true), "planned_shift_changes_note_changed_ck");
        assertThatThrownBy(() -> insertChange(plannedShift, "UPDATED", "{}", null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("note_changed");
    }

    // ---------------------------------------------------------------- outils

    private UUID insertPlannedShift(UUID driver, String startsAt, String endsAt, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.planned_shifts (id, driver_id, vehicle_id, starts_at, ends_at, status,"
                        + " created_by_id, created_by_role, created_at)"
                        + " VALUES (?, ?, ?, ?::timestamptz, ?::timestamptz, ?, ?, 'FLEET_MANAGER', now())",
                id,
                driver,
                V1,
                startsAt,
                endsAt,
                status,
                AUTHOR);
        return id;
    }

    private void insertChange(UUID plannedShift, String action, String beforeState) {
        insertChange(plannedShift, action, beforeState, false);
    }

    private void insertChange(UUID plannedShift, String action, String beforeState, Boolean noteChanged) {
        jdbc.update(
                "INSERT INTO fidju.planned_shift_changes (id, planned_shift_id, action, actor_id, actor_role,"
                        + " occurred_at, before_state, after_state, note_changed)"
                        + " VALUES (?, ?, ?, ?, 'FLEET_MANAGER', now(), ?::jsonb, '{}'::jsonb, ?)",
                UUID.randomUUID(),
                plannedShift,
                action,
                AUTHOR,
                beforeState,
                noteChanged);
    }

    private void assertJournalPrivileges() {
        for (String granted : new String[] {"SELECT", "INSERT", "DELETE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.planned_shift_changes', ?)", Boolean.class, granted))
                    .as(granted)
                    .isTrue();
        }
        for (String revoked : new String[] {"UPDATE", "TRUNCATE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.planned_shift_changes', ?)", Boolean.class, revoked))
                    .as(revoked)
                    .isFalse();
        }
    }

    private static void assertViolates(Runnable insert, String constraint) {
        assertThatThrownBy(insert::run)
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(constraint);
    }

    private static JdbcTemplate asMigrationRole() {
        return new JdbcTemplate(new DriverManagerDataSource(
                TestDatabase.container().getJdbcUrl(), TestDatabase.MIGRATION_USER, TestDatabase.MIGRATION_PASSWORD));
    }
}
