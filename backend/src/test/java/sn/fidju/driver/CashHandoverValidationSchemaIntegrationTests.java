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
 * Migration V24 sur la vraie base (Testcontainers) : journal {@code cash_handover_validations}, droits de
 * {@code fidju_app} réduits par {@code afterMigrate.sql}, contraintes essayées en SQL sous le rôle d'exécution, et garde
 * {@code cash_handovers_validated_guard} qui refuse toute modification d'une remise validée, à tous les rôles.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class CashHandoverValidationSchemaIntegrationTests {

    private static final String PERMISSION_DENIED = "permission denied";

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-000000000bd1");
    private static final UUID DRIVER = UUID.fromString("5d1f0a8e-0000-4000-8000-000000000b0a");
    private static final UUID OTHER_DRIVER = UUID.fromString("5d1f0a8e-0000-4000-8000-000000000b0b");
    private static final UUID MANAGER = UUID.fromString("5d1f0a8e-0000-4000-8000-000000000bff");

    @Autowired
    private JdbcTemplate jdbc;

    private UUID shift;
    private UUID handover;

    @BeforeEach
    void oneClosedShiftWithAValidatedHandover() {
        emptyTables();
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
        jdbc.update("DELETE FROM fidju.planned_shift_changes");
        jdbc.update("DELETE FROM fidju.planned_shifts");
        jdbc.update("DELETE FROM fidju.payments");
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status, created_at)"
                        + " VALUES (?, 'ZG-V01', 'Modèle fictif', 3, 0, 'ACTIVE', now())",
                V1);
        shift = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km, ended_at,"
                        + " end_odometer_km, closed_by_role) VALUES (?, ?, ?, 'CLOSED', now() - interval '10 hours', 100, now(), 110, 'DRIVER')",
                shift,
                DRIVER,
                V1);
        handover = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.cash_handovers (id, shift_id, driver_id, status, cash_ride_count,"
                        + " expected_amount_xof, declared_amount_xof, received_amount_xof, discrepancy_xof, comment,"
                        + " validated_by_user_id, validated_by_role, validated_at, created_at)"
                        + " VALUES (?, ?, ?, 'VALIDATED', 1, 500, 500, 450, -50, 'Commentaire fictif', ?,"
                        + " 'FLEET_MANAGER', now(), now() - interval '1 hour')",
                handover,
                shift,
                DRIVER,
                MANAGER);
    }

    @AfterEach
    void emptyTables() {
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
    }

    @Test
    void migrationV24IsAppliedByTheMigrationRole() {
        assertThat(asMigrationRole().queryForObject(
                        "SELECT installed_by FROM fidju.flyway_schema_history WHERE version = '24' AND success",
                        String.class))
                .isEqualTo("fidju_migration");
        assertThat(jdbc.queryForObject(
                        "SELECT tableowner FROM pg_tables WHERE schemaname = 'fidju'"
                                + " AND tablename = 'cash_handover_validations'",
                        String.class))
                .isEqualTo("fidju_migration");
    }

    @Test
    void columnsUseUuidTimestamptzAndBigintWithoutDefaultIdentifier() {
        assertThat(jdbc.queryForList(
                        "SELECT column_name || ':' || data_type FROM information_schema.columns WHERE table_schema ="
                                + " 'fidju' AND table_name = 'cash_handover_validations' ORDER BY column_name",
                        String.class))
                .containsExactly(
                        "cash_handover_id:uuid",
                        "cash_ride_count:integer",
                        "comment:character varying",
                        "declared_amount_xof:bigint",
                        "discrepancy_xof:bigint",
                        "driver_id:uuid",
                        "expected_amount_xof:bigint",
                        "id:uuid",
                        "received_amount_xof:bigint",
                        "shift_id:uuid",
                        "validated_at:timestamp with time zone",
                        "validated_by_role:character varying",
                        "validated_by_user_id:uuid");
        assertThat(jdbc.queryForObject(
                        "SELECT column_default FROM information_schema.columns WHERE table_schema = 'fidju'"
                                + " AND table_name = 'cash_handover_validations' AND column_name = 'id'",
                        String.class))
                .isNull();
    }

    // ---------------------------------------------------------------- droits de fidju_app

    @Test
    void theAppRoleWritesAJournalLineOnceAndNeverRewritesIt() {
        assertNarrowedPrivileges();
        UUID entry = insertEntry(handover, shift, DRIVER, 450, -50, "Commentaire fictif");

        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE fidju.cash_handover_validations SET received_amount_xof = 500, discrepancy_xof = 0"
                                + " WHERE id = ?",
                        entry))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining(PERMISSION_DENIED);
        assertThatThrownBy(() -> jdbc.execute("TRUNCATE fidju.cash_handover_validations"))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining(PERMISSION_DENIED);
        // Issue #216 : fidju_app ne supprime aucune ligne du journal, ni par identifiant ni en bloc.
        assertThatThrownBy(() -> jdbc.update("DELETE FROM fidju.cash_handover_validations WHERE id = ?", entry))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining(PERMISSION_DENIED);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM fidju.cash_handover_validations"))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining(PERMISSION_DENIED);
        // La ligne écrite reste telle quelle.
        assertThat(jdbc.queryForObject(
                        "SELECT received_amount_xof FROM fidju.cash_handover_validations WHERE id = ?", Long.class, entry))
                .isEqualTo(450L);
    }

    /** Le déploiement rejoue roles-coeur.sh, qui redonne UPDATE ; le démarrage du cœur le retire de nouveau. */
    @Test
    void narrowedPrivilegesAreRestoredAfterEachDeployment() {
        TestDatabase.replayRolesScript();
        assertThat(jdbc.queryForObject(
                        "SELECT has_table_privilege('fidju.cash_handover_validations', 'UPDATE')", Boolean.class))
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

    // ---------------------------------------------------------------- contraintes du journal

    @Test
    void oneJournalLinePerHandoverForTheShiftAndDriverOfTheHandover() {
        insertEntry(handover, shift, DRIVER, 450, -50, "Commentaire fictif");
        assertViolates(
                () -> insertEntry(handover, shift, DRIVER, 450, -50, "Commentaire fictif"),
                "cash_handover_validations_handover_uk");
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        assertViolates(
                () -> insertEntry(UUID.randomUUID(), shift, DRIVER, 450, -50, "Commentaire fictif"),
                "cash_handover_validations_handover_fk");
        assertViolates(
                () -> insertEntry(handover, shift, OTHER_DRIVER, 450, -50, "Commentaire fictif"),
                "cash_handover_validations_shift_fk");
    }

    @Test
    void theDiscrepancyIsReceivedMinusExpectedAndANonZeroOneNeedsAComment() {
        assertViolates(
                () -> insertEntry(handover, shift, DRIVER, 450, 50, "Commentaire fictif"),
                "cash_handover_validations_discrepancy_ck");
        assertViolates(
                () -> insertEntry(handover, shift, DRIVER, 450, -50, null),
                "cash_handover_validations_comment_required_ck");
        assertViolates(
                () -> insertEntry(handover, shift, DRIVER, 450, -50, ""),
                "cash_handover_validations_comment_ck");
        assertViolates(
                () -> insertEntry(handover, shift, DRIVER, -1, -501, "Commentaire fictif"),
                "cash_handover_validations_amounts_ck");
        assertThatCode(() -> insertEntry(handover, shift, DRIVER, 500, 0, null)).doesNotThrowAnyException();
    }

    @Test
    void onlyAFleetManagerValidates() {
        assertViolates(
                () -> jdbc.update(
                        "INSERT INTO fidju.cash_handover_validations (id, cash_handover_id, shift_id, driver_id,"
                                + " validated_by_user_id, validated_by_role, validated_at, cash_ride_count,"
                                + " expected_amount_xof, declared_amount_xof, received_amount_xof, discrepancy_xof)"
                                + " VALUES (?, ?, ?, ?, ?, 'ADMIN', now(), 1, 500, 500, 500, 0)",
                        UUID.randomUUID(),
                        handover,
                        shift,
                        DRIVER,
                        MANAGER),
                "cash_handover_validations_role_ck");
    }

    // ---------------------------------------------------------------- garde de la remise validée

    /** Une remise validée ne se modifie plus : ni sous fidju_app, ni sous le propriétaire de la table. */
    @Test
    void aValidatedHandoverIsNeverRewritten() {
        assertViolates(
                () -> jdbc.update(
                        "UPDATE fidju.cash_handovers SET expected_amount_xof = 900, received_amount_xof = 900,"
                                + " discrepancy_xof = 0 WHERE id = ?",
                        handover),
                "cash_handovers_validated_guard");
        assertViolates(
                () -> jdbc.update(
                        "UPDATE fidju.cash_handovers SET status = 'PENDING_VALIDATION', received_amount_xof = NULL,"
                                + " discrepancy_xof = NULL, comment = NULL, validated_by_user_id = NULL,"
                                + " validated_by_role = NULL, validated_at = NULL WHERE id = ?",
                        handover),
                "cash_handovers_validated_guard");
        assertThatThrownBy(() -> asMigrationRole().update(
                        "UPDATE fidju.cash_handovers SET comment = 'Autre commentaire fictif' WHERE id = ?", handover))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("cash_handovers_validated_guard");
        assertThat(jdbc.queryForObject(
                        "SELECT expected_amount_xof FROM fidju.cash_handovers WHERE id = ?", Long.class, handover))
                .isEqualTo(500L);
    }

    /** Une remise à valider reste recalculable et validable. */
    @Test
    void aPendingHandoverCanStillBeRecalculatedAndValidated() {
        jdbc.update("DELETE FROM fidju.cash_handovers");
        UUID pending = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.cash_handovers (id, shift_id, driver_id, status, cash_ride_count,"
                        + " expected_amount_xof, declared_amount_xof, created_at)"
                        + " VALUES (?, ?, ?, 'PENDING_VALIDATION', 0, 0, 0, now() - interval '1 hour')",
                pending,
                shift,
                DRIVER);

        assertThatCode(() -> jdbc.update(
                        "UPDATE fidju.cash_handovers SET cash_ride_count = 1, expected_amount_xof = 500,"
                                + " declared_amount_xof = 500 WHERE id = ?",
                        pending))
                .doesNotThrowAnyException();
        assertThatCode(() -> jdbc.update(
                        "UPDATE fidju.cash_handovers SET status = 'VALIDATED', received_amount_xof = 500,"
                                + " discrepancy_xof = 0, validated_by_user_id = ?, validated_by_role = 'FLEET_MANAGER',"
                                + " validated_at = now() WHERE id = ?",
                        MANAGER,
                        pending))
                .doesNotThrowAnyException();
        assertViolates(
                () -> jdbc.update("UPDATE fidju.cash_handovers SET cash_ride_count = 2 WHERE id = ?", pending),
                "cash_handovers_validated_guard");
    }

    // ---------------------------------------------------------------- outils

    private void assertNarrowedPrivileges() {
        for (String kept : new String[] {"SELECT", "INSERT"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.cash_handover_validations', ?)", Boolean.class, kept))
                    .as(kept)
                    .isTrue();
        }
        for (String revoked : new String[] {"UPDATE", "DELETE", "TRUNCATE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.cash_handover_validations', ?)", Boolean.class, revoked))
                    .as(revoked)
                    .isFalse();
        }
        // Aucun droit UPDATE de colonne non plus : aucune colonne du journal ne se réécrit.
        assertThat(jdbc.queryForObject(
                        "SELECT has_any_column_privilege('fidju.cash_handover_validations', 'UPDATE')", Boolean.class))
                .isFalse();
    }

    private UUID insertEntry(UUID handoverId, UUID shiftId, UUID driver, long received, long discrepancy,
            String comment) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.cash_handover_validations (id, cash_handover_id, shift_id, driver_id,"
                        + " validated_by_user_id, validated_by_role, validated_at, cash_ride_count, expected_amount_xof,"
                        + " declared_amount_xof, received_amount_xof, discrepancy_xof, comment)"
                        + " VALUES (?, ?, ?, ?, ?, 'FLEET_MANAGER', now(), 1, 500, 500, ?, ?, ?)",
                id,
                handoverId,
                shiftId,
                driver,
                MANAGER,
                received,
                discrepancy,
                comment);
        return id;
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
