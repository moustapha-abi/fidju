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
 * Migration V23 sur la vraie base (Testcontainers) : table {@code cash_handovers}, droits de {@code fidju_app} réduits
 * par {@code afterMigrate.sql}, et contraintes essayées en SQL sous le rôle d'exécution.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class CashHandoverSchemaIntegrationTests {

    private static final String PERMISSION_DENIED = "permission denied";

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000008d1");
    private static final UUID DRIVER_A = UUID.fromString("5d1f0a8e-0000-4000-8000-00000000080a");
    private static final UUID DRIVER_B = UUID.fromString("5d1f0a8e-0000-4000-8000-00000000080b");
    private static final UUID MANAGER = UUID.fromString("5d1f0a8e-0000-4000-8000-0000000008ff");

    @Autowired
    private JdbcTemplate jdbc;

    private UUID shift;

    @BeforeEach
    void oneClosedShift() {
        emptyTables();
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
        jdbc.update("DELETE FROM fidju.planned_shift_changes");
        jdbc.update("DELETE FROM fidju.planned_shifts");
        jdbc.update("DELETE FROM fidju.payments");
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status, created_at)"
                        + " VALUES (?, 'ZG-H01', 'Modèle fictif', 3, 0, 'ACTIVE', now())",
                V1);
        shift = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km, ended_at,"
                        + " end_odometer_km, closed_by_role) VALUES (?, ?, ?, 'CLOSED', now() - interval '10 hours', 100, now(), 110, 'DRIVER')",
                shift,
                DRIVER_A,
                V1);
    }

    @AfterEach
    void emptyTables() {
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
    }

    @Test
    void migrationV23IsAppliedByTheMigrationRole() {
        assertThat(asMigrationRole().queryForObject(
                        "SELECT installed_by FROM fidju.flyway_schema_history WHERE version = '23' AND success",
                        String.class))
                .isEqualTo("fidju_migration");
        assertThat(jdbc.queryForObject(
                        "SELECT tableowner FROM pg_tables WHERE schemaname = 'fidju' AND tablename = 'cash_handovers'",
                        String.class))
                .isEqualTo("fidju_migration");
    }

    @Test
    void columnsUseUuidTimestamptzAndBigintWithoutDefaultIdentifier() {
        assertThat(jdbc.queryForList(
                        "SELECT column_name || ':' || data_type FROM information_schema.columns"
                                + " WHERE table_schema = 'fidju' AND table_name = 'cash_handovers' ORDER BY column_name",
                        String.class))
                .containsExactly(
                        "cash_ride_count:integer",
                        "comment:character varying",
                        "created_at:timestamp with time zone",
                        "declared_amount_xof:bigint",
                        "discrepancy_xof:bigint",
                        "driver_id:uuid",
                        "expected_amount_xof:bigint",
                        "id:uuid",
                        "received_amount_xof:bigint",
                        "shift_id:uuid",
                        "status:character varying",
                        "validated_at:timestamp with time zone",
                        "validated_by_role:character varying",
                        "validated_by_user_id:uuid");
        assertThat(jdbc.queryForObject(
                        "SELECT column_default FROM information_schema.columns WHERE table_schema = 'fidju'"
                                + " AND table_name = 'cash_handovers' AND column_name = 'id'",
                        String.class))
                .isNull();
    }

    // ---------------------------------------------------------------- droits de fidju_app

    @Test
    void theAppRoleCannotRewriteTheShiftTheDriverOrTheCreationOfAHandover() {
        assertNarrowedPrivileges();
        UUID handover = insertPending(shift, DRIVER_A, 0, 0, 0);

        assertThatThrownBy(() -> jdbc.update("UPDATE fidju.cash_handovers SET created_at = now() WHERE id = ?", handover))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining(PERMISSION_DENIED);
        assertThatThrownBy(() -> jdbc.update("UPDATE fidju.cash_handovers SET driver_id = ? WHERE id = ?",
                        DRIVER_B, handover))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining(PERMISSION_DENIED);
        assertThatThrownBy(() -> jdbc.execute("TRUNCATE fidju.cash_handovers"))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining(PERMISSION_DENIED);
        // Le recalcul du montant attendu (partie 2) reste possible.
        assertThatCode(() -> jdbc.update(
                        "UPDATE fidju.cash_handovers SET cash_ride_count = 1, expected_amount_xof = 500,"
                                + " declared_amount_xof = 500 WHERE id = ?",
                        handover))
                .doesNotThrowAnyException();
    }

    /** Le déploiement rejoue roles-coeur.sh, qui redonne UPDATE ; le démarrage du cœur le retire de nouveau. */
    @Test
    void narrowedPrivilegesAreRestoredAfterEachDeployment() {
        TestDatabase.replayRolesScript();
        assertThat(jdbc.queryForObject("SELECT has_table_privilege('fidju.cash_handovers', 'UPDATE')", Boolean.class))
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

        assertNarrowedPrivileges();
    }

    // ---------------------------------------------------------------- contraintes

    @Test
    void oneHandoverPerShiftForTheDriverOfTheShift() {
        insertPending(shift, DRIVER_A, 0, 0, 0);
        assertViolates(() -> insertPending(shift, DRIVER_A, 0, 0, 0), "cash_handovers_shift_uk");
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        // Un autre chauffeur que celui du service, ou un service inconnu.
        assertViolates(() -> insertPending(shift, DRIVER_B, 0, 0, 0), "cash_handovers_shift_fk");
        assertViolates(() -> insertPending(UUID.randomUUID(), DRIVER_A, 0, 0, 0), "cash_handovers_shift_fk");
    }

    @Test
    void statusAndAmountsAreChecked() {
        assertViolates(
                () -> insert("REFUSED", 0, 0, 0, null, null, null, null, null, null), "cash_handovers_status_ck");
        assertViolates(() -> insertPending(shift, DRIVER_A, -1, 0, 0), "cash_handovers_amounts_ck");
        assertViolates(() -> insertPending(shift, DRIVER_A, 0, -1, 0), "cash_handovers_amounts_ck");
        assertViolates(() -> insertPending(shift, DRIVER_A, 0, 0, -1), "cash_handovers_amounts_ck");
        assertViolates(
                () -> insert("VALIDATED", 1, 500, 500, -1L, -501L, "Commentaire fictif", MANAGER, "FLEET_MANAGER",
                        "now()"),
                "cash_handovers_amounts_ck");
    }

    @Test
    void aPendingHandoverHasNoValidationAndAValidatedOneHasItAll() {
        // À valider, avec un montant remis.
        assertViolates(
                () -> insert("PENDING_VALIDATION", 1, 500, 500, 500L, 0L, null, null, null, null),
                "cash_handovers_validation_ck");
        // Validée sans valideur ni heure.
        assertViolates(
                () -> insert("VALIDATED", 1, 500, 500, 500L, 0L, null, null, null, null),
                "cash_handovers_validation_ck");
        // Validée sans montant remis.
        assertViolates(
                () -> insert("VALIDATED", 1, 500, 500, null, null, null, MANAGER, "FLEET_MANAGER", "now()"),
                "cash_handovers_validation_ck");
        assertThatCode(() -> insert("VALIDATED", 1, 500, 500, 500L, 0L, null, MANAGER, "FLEET_MANAGER", "now()"))
                .doesNotThrowAnyException();
    }

    @Test
    void theDiscrepancyIsReceivedMinusExpectedAndANonZeroOneNeedsAComment() {
        assertViolates(
                () -> insert("VALIDATED", 1, 500, 500, 450L, 50L, "Commentaire fictif", MANAGER, "FLEET_MANAGER",
                        "now()"),
                "cash_handovers_discrepancy_ck");
        assertViolates(
                () -> insert("VALIDATED", 1, 500, 500, 450L, -50L, null, MANAGER, "FLEET_MANAGER", "now()"),
                "cash_handovers_comment_required_ck");
        assertViolates(
                () -> insert("VALIDATED", 1, 500, 500, 450L, -50L, "", MANAGER, "FLEET_MANAGER", "now()"),
                "cash_handovers_comment_ck");
        // Au-delà de 1000 caractères : refusé par la taille de la colonne.
        assertThatThrownBy(() -> insert("VALIDATED", 1, 500, 500, 450L, -50L, "x".repeat(1001), MANAGER,
                        "FLEET_MANAGER", "now()"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatCode(() -> insert("VALIDATED", 1, 500, 500, 450L, -50L, "Commentaire fictif", MANAGER,
                        "FLEET_MANAGER", "now()"))
                .doesNotThrowAnyException();
    }

    @Test
    void onlyAFleetManagerValidatesAndNeverBeforeTheCreation() {
        assertViolates(
                () -> insert("VALIDATED", 1, 500, 500, 500L, 0L, null, MANAGER, "ADMIN", "now()"),
                "cash_handovers_validated_by_role_ck");
        assertViolates(
                () -> insert("VALIDATED", 1, 500, 500, 500L, 0L, null, MANAGER, "FLEET_MANAGER",
                        "now() - interval '1 day'"),
                "cash_handovers_validated_after_created_ck");
    }

    // ---------------------------------------------------------------- outils

    private void assertNarrowedPrivileges() {
        for (String kept : new String[] {"SELECT", "INSERT", "DELETE"}) {
            assertThat(jdbc.queryForObject("SELECT has_table_privilege('fidju.cash_handovers', ?)", Boolean.class, kept))
                    .as(kept)
                    .isTrue();
        }
        for (String revoked : new String[] {"UPDATE", "TRUNCATE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.cash_handovers', ?)", Boolean.class, revoked))
                    .as(revoked)
                    .isFalse();
        }
        for (String column : new String[] {"status", "cash_ride_count", "expected_amount_xof", "declared_amount_xof",
            "received_amount_xof", "discrepancy_xof", "comment", "validated_by_user_id", "validated_by_role",
            "validated_at"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_column_privilege('fidju.cash_handovers', ?, 'UPDATE')", Boolean.class, column))
                    .as("UPDATE de %s", column)
                    .isTrue();
        }
        for (String column : new String[] {"id", "shift_id", "driver_id", "created_at"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_column_privilege('fidju.cash_handovers', ?, 'UPDATE')", Boolean.class, column))
                    .as("UPDATE de %s", column)
                    .isFalse();
        }
    }

    private UUID insertPending(UUID shiftId, UUID driver, int count, long expected, long declared) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.cash_handovers (id, shift_id, driver_id, status, cash_ride_count,"
                        + " expected_amount_xof, declared_amount_xof, created_at)"
                        + " VALUES (?, ?, ?, 'PENDING_VALIDATION', ?, ?, ?, now())",
                id,
                shiftId,
                driver,
                count,
                expected,
                declared);
        return id;
    }

    /**
     * Remise du service de test écrite avec toutes ses colonnes ; {@code validatedAtSql} est une expression SQL fixe du
     * test (jamais une donnée reçue), ou {@code null}.
     */
    private void insert(
            String status,
            int count,
            long expected,
            long declared,
            Long received,
            Long discrepancy,
            String comment,
            UUID validatedBy,
            String validatedByRole,
            String validatedAtSql) {
        String validatedAt = validatedAtSql == null ? "NULL" : validatedAtSql;
        jdbc.update(
                "INSERT INTO fidju.cash_handovers (id, shift_id, driver_id, status, cash_ride_count,"
                        + " expected_amount_xof, declared_amount_xof, received_amount_xof, discrepancy_xof, comment,"
                        + " validated_by_user_id, validated_by_role, validated_at, created_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, " + validatedAt + ", now())",
                UUID.randomUUID(),
                shift,
                DRIVER_A,
                status,
                count,
                expected,
                declared,
                received,
                discrepancy,
                comment,
                validatedBy,
                validatedByRole);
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
