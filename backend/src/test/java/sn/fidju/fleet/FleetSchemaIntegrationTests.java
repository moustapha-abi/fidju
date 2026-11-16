package sn.fidju.fleet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.flywaydb.core.Flyway;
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
 * Migration V1 et contraintes de la base, éprouvées en SQL sous le rôle d'exécution {@code fidju_app}, sans passer par
 * le service : la base refuse seule ce que le service refuse.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class FleetSchemaIntegrationTests {

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-000000000001");
    private static final UUID V2 = UUID.fromString("0190d0a0-0000-7000-8000-000000000002");
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000000a1");
    private static final UUID T2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000000a2");

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void emptyTables() {
        // Les services (module driver) et les plans d'entretien référencent les véhicules
        // (shifts_vehicle_fk, maintenance_plans_vehicle_fk) : supprimés d'abord.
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

    // ---------------------------------------------------------------- migration et droits

    @Test
    void migrationV1IsAppliedByTheMigrationRole() {
        // L'historique n'est lisible que par fidju_migration (afterMigrate.sql).
        assertThat(asMigrationRole().queryForObject(
                        "SELECT installed_by FROM fidju.flyway_schema_history WHERE version = '1' AND success",
                        String.class))
                .isEqualTo("fidju_migration");
        assertThat(jdbc.queryForList(
                        "SELECT tableowner FROM pg_tables WHERE schemaname = 'fidju' AND tablename IN ('vehicles', 'tablets')",
                        String.class))
                .containsOnly("fidju_migration")
                .hasSize(2);
    }

    @Test
    void appRoleRunsTheCoreAndCanReadAndWriteButNotChangeTheSchema() {
        assertThat(jdbc.queryForObject("SELECT current_user", String.class)).isEqualTo("fidju_app");
        for (String table : new String[] {"fidju.vehicles", "fidju.tablets"}) {
            for (String privilege : new String[] {"SELECT", "INSERT", "UPDATE", "DELETE"}) {
                assertThat(jdbc.queryForObject("SELECT has_table_privilege(?, ?)", Boolean.class, table, privilege))
                        .as("%s sur %s", privilege, table)
                        .isTrue();
            }
        }
        assertThatThrownBy(() -> jdbc.execute("CREATE TABLE fidju.intrus (id integer)"))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining("permission denied");
        assertThatThrownBy(() -> jdbc.execute("ALTER TABLE fidju.vehicles ADD COLUMN intrus integer"))
                .isInstanceOf(DataAccessException.class);
    }

    /** V19 (ADR 0040, point 9) : une révocation se pose une fois, puis ne s'efface ni ne se réécrit, même en SQL. */
    @Test
    void aRevocationIsFinalEvenForTheAppRole() {
        insertTablet(T1, "350000000000001");
        assertThat(jdbc.queryForObject("SELECT revoked_at FROM fidju.tablets WHERE id = ?", Timestamp.class, T1))
                .isNull();

        jdbc.update("UPDATE fidju.tablets SET revoked_at = '2026-11-02T08:30:00Z' WHERE id = ?", T1);
        // Les autres colonnes restent modifiables.
        jdbc.update("UPDATE fidju.tablets SET app_version = '1.2.0' WHERE id = ?", T1);

        assertThatThrownBy(() -> jdbc.update("UPDATE fidju.tablets SET revoked_at = NULL WHERE id = ?", T1))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE fidju.tablets SET revoked_at = now() WHERE id = ?", T1))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.queryForObject("SELECT revoked_at FROM fidju.tablets WHERE id = ?", Timestamp.class, T1)
                        .toInstant())
                .isEqualTo(Instant.parse("2026-11-02T08:30:00Z"));
        // Une ligne révoquée reste supprimable (aucune route ne le fait ; les tests vident la table).
        jdbc.update("DELETE FROM fidju.tablets WHERE id = ?", T1);
    }

    @Test
    void appRoleCannotReadNorChangeTheFlywayHistory() {
        assertNoPrivilegeOnFlywayHistory();
        assertThatThrownBy(() -> jdbc.update("UPDATE fidju.flyway_schema_history SET checksum = 0"))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining("permission denied");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM fidju.flyway_schema_history"))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining("permission denied");
    }

    @Test
    void flywayHistoryIsClosedAgainAfterEachDeployment() {
        // Déploiement : postgres-roles rejoue roles-coeur.sh, qui réaccorde les droits sur toutes les tables...
        TestDatabase.replayRolesScript();
        assertThat(jdbc.queryForObject(
                        "SELECT has_table_privilege('fidju.flyway_schema_history', 'UPDATE')", Boolean.class))
                .isTrue();

        // ... puis le cœur démarre : Flyway migre (rien en attente) et joue afterMigrate.sql.
        Flyway.configure()
                .dataSource(TestDatabase.container().getJdbcUrl(), TestDatabase.MIGRATION_USER,
                        TestDatabase.MIGRATION_PASSWORD)
                .schemas("fidju")
                .defaultSchema("fidju")
                .createSchemas(false)
                .locations("classpath:db/migration")
                .load()
                .migrate();

        assertNoPrivilegeOnFlywayHistory();
    }

    private void assertNoPrivilegeOnFlywayHistory() {
        for (String privilege : new String[] {"SELECT", "INSERT", "UPDATE", "DELETE", "TRUNCATE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.flyway_schema_history', ?)", Boolean.class, privilege))
                    .as("%s sur l'historique Flyway", privilege)
                    .isFalse();
        }
    }

    private static JdbcTemplate asMigrationRole() {
        return new JdbcTemplate(new DriverManagerDataSource(
                TestDatabase.container().getJdbcUrl(), TestDatabase.MIGRATION_USER, TestDatabase.MIGRATION_PASSWORD));
    }

    // ---------------------------------------------------------------- véhicules

    @Test
    void validVehicleIsStored() {
        insertVehicle(V1, "DK-1234-A", "ACTIVE");

        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.vehicles", Integer.class)).isEqualTo(1);
    }

    @Test
    void plateNumberIsUniqueIgnoringCase() {
        insertVehicle(V1, "DK-1234-A", "ACTIVE");

        assertViolates(() -> insertVehicle(V2, "dk-1234-a", "ACTIVE"), "vehicles_plate_number_uk");
    }

    @Test
    void statusFollowsTheContract() {
        for (String status : new String[] {"ACTIVE", "MAINTENANCE", "RETIRED"}) {
            emptyTables();
            insertVehicle(V1, "DK-1", status);
        }
        emptyTables();

        assertViolates(() -> insertVehicle(V1, "DK-1", "BROKEN"), "vehicles_status_ck");
    }

    @Test
    void capacityAndOdometerBoundsAreEnforced() {
        assertViolates(
                () -> jdbc.update(
                        "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status, created_at)"
                                + " VALUES (?, 'DK-1', 'Bajaj', 0, 0, 'ACTIVE', now())",
                        V1),
                "vehicles_seat_capacity_ck");
        assertViolates(
                () -> jdbc.update(
                        "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status, created_at)"
                                + " VALUES (?, 'DK-1', 'Bajaj', 3, -1, 'ACTIVE', now())",
                        V1),
                "vehicles_odometer_km_ck");
    }

    @Test
    void identifierHasNoDatabaseDefault() {
        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO fidju.vehicles (plate_number, model, seat_capacity, odometer_km, status, created_at)"
                                + " VALUES ('DK-1', 'Bajaj', 3, 0, 'ACTIVE', now())"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    // ---------------------------------------------------------------- tablettes et association

    @Test
    void imeiIsUniqueAndHasFifteenDigits() {
        insertTablet(T1, "356938035643809");

        assertViolates(() -> insertTablet(T2, "356938035643809"), "tablets_imei_uk");
        assertViolates(() -> insertTablet(T2, "35693803564380X"), "tablets_imei_format_ck");
    }

    @Test
    void severalFreeTabletsAreAllowed() {
        insertTablet(T1, "356938035643809");
        insertTablet(T2, "356938035643810");

        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.tablets WHERE vehicle_id IS NULL", Integer.class))
                .isEqualTo(2);
    }

    @Test
    void aVehicleCannotReceiveASecondTablet() {
        insertVehicle(V1, "DK-1", "ACTIVE");
        insertTablet(T1, "356938035643809");
        insertTablet(T2, "356938035643810");
        associate(T1, V1);

        assertViolates(() -> associate(T2, V1), "tablets_vehicle_uk");
    }

    @Test
    void aTabletHasASingleVehicleColumn() {
        // Une tablette n'est associée qu'à un véhicule à la fois : la table n'a qu'une colonne de véhicule.
        assertThat(jdbc.queryForList(
                        "SELECT column_name FROM information_schema.columns"
                                + " WHERE table_schema = 'fidju' AND table_name = 'tablets' AND data_type = 'uuid'"
                                + " ORDER BY column_name",
                        String.class))
                .containsExactly("id", "vehicle_id");
    }

    @Test
    void associationDateGoesWithTheVehicle() {
        insertVehicle(V1, "DK-1", "ACTIVE");
        insertTablet(T1, "356938035643809");

        assertViolates(() -> jdbc.update("UPDATE fidju.tablets SET vehicle_id = ? WHERE id = ?", V1, T1),
                "tablets_association_ck");
        assertViolates(() -> jdbc.update("UPDATE fidju.tablets SET associated_at = now() WHERE id = ?", T1),
                "tablets_association_ck");
    }

    @Test
    void associationRequiresAnExistingVehicle() {
        insertTablet(T1, "356938035643809");

        assertViolates(() -> associate(T1, V2), "tablets_vehicle_fk");
    }

    @Test
    void associatedVehicleCannotBeDeleted() {
        insertVehicle(V1, "DK-1", "ACTIVE");
        insertTablet(T1, "356938035643809");
        associate(T1, V1);

        assertViolates(() -> jdbc.update("DELETE FROM fidju.vehicles WHERE id = ?", V1), "tablets_vehicle_fk");
    }

    // ---------------------------------------------------------------- outils

    private void insertVehicle(UUID id, String plate, String status) {
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status, created_at)"
                        + " VALUES (?, ?, 'Bajaj', 3, 0, ?, now())",
                id,
                plate,
                status);
    }

    private void insertTablet(UUID id, String imei) {
        jdbc.update(
                "INSERT INTO fidju.tablets (id, imei, model, sim_number, created_at) VALUES (?, ?, 'Tab', '770000001', now())",
                id,
                imei);
    }

    private void associate(UUID tablet, UUID vehicle) {
        jdbc.update(
                "UPDATE fidju.tablets SET vehicle_id = ?, associated_at = ? WHERE id = ?",
                vehicle,
                Timestamp.from(Instant.now()),
                tablet);
    }

    private static void assertViolates(Runnable statement, String constraint) {
        assertThatThrownBy(statement::run)
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(constraint);
    }
}
