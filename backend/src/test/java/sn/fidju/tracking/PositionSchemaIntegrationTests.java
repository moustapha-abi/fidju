package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
 * Migration V9 (positions et réponses mémorisées du module) et contraintes de la base, éprouvées en SQL sous le rôle
 * d'exécution {@code fidju_app}, sans passer par le service. Coordonnées de test fictives.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class PositionSchemaIntegrationTests {

    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-0000000009e1");
    private static final UUID SHIFT = UUID.fromString("0190d0a0-0000-7000-8000-0000000009f1");

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void oneVehicleAndOneShift() {
        emptyTables();
        jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status, created_at)"
                + " VALUES (?, 'ZG-POS-1', 'Bajaj', 3, 0, 'ACTIVE', now())", VEHICLE);
        jdbc.update("INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                + " VALUES (?, ?, ?, 'OPEN', now(), 0)", SHIFT, UUID.randomUUID(), VEHICLE);
    }

    @AfterEach
    void emptyTables() {
        // Les positions référencent véhicules et services : supprimées d'abord.
        jdbc.update("DELETE FROM fidju.vehicle_positions");
        jdbc.update("DELETE FROM fidju.tracking_idempotent_requests");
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
    void migrationV9IsAppliedByTheMigrationRoleAndPositionsAreAHypertable() {
        JdbcTemplate migration = migrationRole();
        assertThat(migration.queryForObject(
                        "SELECT installed_by FROM fidju.flyway_schema_history WHERE version = '9' AND success",
                        String.class))
                .isEqualTo("fidju_migration");
        for (String table : new String[] {"vehicle_positions", "tracking_idempotent_requests"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT tableowner FROM pg_tables WHERE schemaname = 'fidju' AND tablename = ?",
                            String.class, table))
                    .as(table)
                    .isEqualTo("fidju_migration");
        }
        assertThat(migration.queryForObject(
                        "SELECT count(*) FROM timescaledb_information.dimensions WHERE hypertable_schema = 'fidju'"
                                + " AND hypertable_name = 'vehicle_positions' AND column_name = 'recorded_at'",
                        Integer.class))
                .isEqualTo(1);
    }

    @Test
    void columnTypesFollowAdr0015AndNothingHasADefault() {
        Map<String, String> types = Map.of(
                "vehicle_id", "uuid",
                "shift_id", "uuid",
                "recorded_at", "timestamp with time zone",
                "received_at", "timestamp with time zone",
                "on_duty", "boolean",
                "speed_mps", "double precision");
        types.forEach((column, type) -> assertThat(jdbc.queryForObject(
                        "SELECT data_type FROM information_schema.columns WHERE table_schema = 'fidju'"
                                + " AND table_name = 'vehicle_positions' AND column_name = ?",
                        String.class, column))
                .as(column)
                .isEqualTo(type));
        assertThat(jdbc.queryForObject(
                        "SELECT format_type(atttypid, atttypmod) FROM pg_attribute"
                                + " WHERE attrelid = 'fidju.vehicle_positions'::regclass AND attname = 'point'",
                        String.class))
                .isEqualTo("geography(Point,4326)");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM information_schema.columns WHERE table_schema = 'fidju'"
                                + " AND table_name IN ('vehicle_positions', 'tracking_idempotent_requests')"
                                + " AND column_default IS NOT NULL",
                        Integer.class))
                .isZero();
    }

    @Test
    void theAppRoleInsertsReadsAndDeletesPositionsButNeverRewritesThem() {
        insert("TABLET", "2026-10-30T09:00:00Z", 1.5, 2.5, true, SHIFT);
        assertThat(jdbc.queryForObject(
                        "SELECT round(ST_Y(point::geometry)::numeric, 1) || ',' || round(ST_X(point::geometry)::numeric, 1)"
                                + " FROM fidju.vehicle_positions",
                        String.class))
                .isEqualTo("1.5,2.5");

        for (String privilege : new String[] {"SELECT", "INSERT", "DELETE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.vehicle_positions', ?)", Boolean.class, privilege))
                    .as(privilege)
                    .isTrue();
        }
        for (String privilege : new String[] {"UPDATE", "TRUNCATE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.vehicle_positions', ?)", Boolean.class, privilege))
                    .as(privilege)
                    .isFalse();
        }
        assertThatThrownBy(() -> jdbc.update("UPDATE fidju.vehicle_positions SET on_duty = on_duty"))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining("permission denied");
        assertThatThrownBy(() -> jdbc.execute("TRUNCATE fidju.vehicle_positions"))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining("permission denied");

        assertThat(jdbc.update("DELETE FROM fidju.vehicle_positions WHERE vehicle_id = ?", VEHICLE)).isEqualTo(1);
    }

    @Test
    void rightsAreReducedAgainAfterADeployment() {
        // roles-coeur.sh réaccorde UPDATE et TRUNCATE sur toutes les tables ; Flyway (afterMigrate) les retire.
        TestDatabase.replayRolesScript();
        assertThat(jdbc.queryForObject(
                        "SELECT has_table_privilege('fidju.vehicle_positions', 'UPDATE')", Boolean.class))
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

        assertThat(jdbc.queryForObject(
                        "SELECT has_table_privilege('fidju.vehicle_positions', 'UPDATE')", Boolean.class))
                .isFalse();
    }

    /**
     * Les droits retirés le sont aussi sur chaque morceau de l'hypertable, y compris après un déploiement : un morceau
     * est une table à part, que fidju_app pourrait sinon modifier directement.
     */
    @Test
    void rightsAreReducedOnEveryChunkAfterADeployment() {
        // Deux points éloignés dans le temps : au moins deux morceaux.
        insert("TABLET", "2026-01-05T09:00:00Z", 1.5, 2.5, true, SHIFT);
        insert("TABLET", "2026-10-30T09:00:00Z", 1.5, 2.5, true, SHIFT);
        TestDatabase.replayRolesScript();
        Flyway.configure()
                .dataSource(TestDatabase.container().getJdbcUrl(), TestDatabase.MIGRATION_USER,
                        TestDatabase.MIGRATION_PASSWORD)
                .schemas("fidju")
                .defaultSchema("fidju")
                .createSchemas(false)
                .locations("classpath:db/migration")
                .load()
                .migrate();

        List<String> chunks = migrationRole().queryForList(
                "SELECT show_chunks('fidju.vehicle_positions')::text", String.class);
        assertThat(chunks).hasSizeGreaterThanOrEqualTo(2);
        for (String chunk : chunks) {
            for (String privilege : new String[] {"UPDATE", "TRUNCATE"}) {
                assertThat(jdbc.queryForObject(
                                "SELECT has_table_privilege('fidju_app', ?::regclass, ?)", Boolean.class, chunk,
                                privilege))
                        .as("%s sur %s", privilege, chunk)
                        .isFalse();
            }
            assertThatThrownBy(() -> jdbc.update("UPDATE " + chunk + " SET on_duty = on_duty"))
                    .as("UPDATE direct sur %s", chunk)
                    .isInstanceOf(DataAccessException.class)
                    .rootCause()
                    .hasMessageContaining("permission denied");
        }
    }

    @Test
    void theNaturalKeyRefusesASecondPositionOfTheSameVehicleSourceAndMeasureTime() {
        insert("TABLET", "2026-10-30T09:00:00Z", 1.5, 2.5, true, SHIFT);

        assertThatThrownBy(() -> insert("TABLET", "2026-10-30T09:00:00Z", 1.6, 2.6, true, SHIFT))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("vehicle_positions_vehicle_source_recorded_at_uk");
        // Autre source ou autre heure : une autre position.
        insert("GPS_DEVICE", "2026-10-30T09:00:00Z", 1.5, 2.5, true, SHIFT);
        insert("TABLET", "2026-10-30T09:00:00.001Z", 1.5, 2.5, true, SHIFT);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.vehicle_positions", Integer.class)).isEqualTo(3);
    }

    /** Une valeur hors des règles du schéma, et la contrainte qui la refuse. */
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
        "vehicle_positions_source_ck | source | PHONE",
        "vehicle_positions_speed_mps_ck | speed_mps | -1",
        "vehicle_positions_heading_degrees_ck | heading_degrees | 360",
        "vehicle_positions_heading_degrees_ck | heading_degrees | -0.5",
        "vehicle_positions_accuracy_meters_ck | accuracy_meters | -1"
    })
    void invalidPositionsAreRefusedByTheDatabase(String constraint, String column, String value) {
        String source = "source".equals(column) ? value : "TABLET";
        String speed = "speed_mps".equals(column) ? value : null;
        String heading = "heading_degrees".equals(column) ? value : null;
        String accuracy = "accuracy_meters".equals(column) ? value : null;

        assertThatThrownBy(() -> jdbc.update("INSERT INTO fidju.vehicle_positions (vehicle_id, source, recorded_at,"
                        + " received_at, point, on_duty, shift_id, speed_mps, heading_degrees, accuracy_meters)"
                        + " VALUES (?, ?, now(), now(), ST_SetSRID(ST_MakePoint(2.5, 1.5), 4326)::geography, true, ?,"
                        + " ?::double precision, ?::double precision, ?::double precision)",
                        VEHICLE, source, SHIFT, speed, heading, accuracy))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(constraint);
    }

    @Test
    void anOnDutyPositionNeedsAShiftAndAnOffDutyPositionHasNone() {
        assertThatThrownBy(() -> insert("TABLET", "2026-10-30T09:00:00Z", 1.5, 2.5, true, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("vehicle_positions_on_duty_shift_ck");
        assertThatThrownBy(() -> insert("TABLET", "2026-10-30T09:00:00Z", 1.5, 2.5, false, SHIFT))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("vehicle_positions_on_duty_shift_ck");
    }

    @Test
    void anOffDutyPositionIsStoredWithoutShiftAndUnknownVehiclesOrShiftsAreRefused() {
        insert("TABLET", "2026-10-30T09:00:00Z", 1.5, 2.5, false, null);

        assertThatThrownBy(() -> jdbc.update("INSERT INTO fidju.vehicle_positions (vehicle_id, source, recorded_at,"
                        + " received_at, point, on_duty) VALUES (?, 'TABLET', now(), now(),"
                        + " 'SRID=4326;POINT(2.5 1.5)'::geography, false)", UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("vehicle_positions_vehicle_fk");
        assertThatThrownBy(() -> insert("TABLET", "2026-10-30T10:00:00Z", 1.5, 2.5, true, UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("vehicle_positions_shift_fk");
    }

    @Test
    void oneStoredResponsePerCallerAndKey() {
        UUID caller = UUID.randomUUID();
        UUID key = UUID.randomUUID();
        storeResponse(caller, key, 32, 200);

        assertThatThrownBy(() -> storeResponse(caller, key, 32, 200))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("tracking_idempotent_requests_caller_key_uk");
        assertThatThrownBy(() -> storeResponse(caller, UUID.randomUUID(), 16, 200))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("tracking_idempotent_requests_request_hash_ck");
        assertThatThrownBy(() -> storeResponse(caller, UUID.randomUUID(), 32, 500))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("tracking_idempotent_requests_response_status_ck");
    }

    // ---------------------------------------------------------------- outils

    private void insert(String source, String recordedAt, double lat, double lng, boolean onDuty, UUID shift) {
        jdbc.update("INSERT INTO fidju.vehicle_positions (vehicle_id, source, recorded_at, received_at, point, on_duty,"
                        + " shift_id) VALUES (?, ?, ?::timestamptz, now(), ST_SetSRID(ST_MakePoint(?, ?), 4326)::geography,"
                        + " ?, ?)",
                VEHICLE, source, recordedAt, lng, lat, onDuty, shift);
    }

    private void storeResponse(UUID caller, UUID key, int hashLength, int status) {
        jdbc.update("INSERT INTO fidju.tracking_idempotent_requests (id, caller_id, idempotency_key, operation,"
                        + " request_hash, response_status, response_body, created_at) VALUES (?, ?, ?, 'submitPositions',"
                        + " ?, ?, '{}', now())",
                UUID.randomUUID(), caller, key, new byte[hashLength], status);
    }

    private static JdbcTemplate migrationRole() {
        return new JdbcTemplate(new DriverManagerDataSource(
                TestDatabase.container().getJdbcUrl(), TestDatabase.MIGRATION_USER, TestDatabase.MIGRATION_PASSWORD));
    }
}
