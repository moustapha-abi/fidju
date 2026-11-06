package sn.fidju.fleet;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;

/**
 * Reprise des relevés existants par la migration V25, sur une base neuve du même conteneur : migrée jusqu'à V24, remplie
 * de services et d'un entretien comme une base de recette existante, puis migrée en V25.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class OdometerReadingMigrationIntegrationTests {

    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-0000000025a1");
    private static final UUID IDLE_VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-0000000025a2");
    private static final UUID DRIVER = UUID.fromString("5d1f0a8e-0000-4000-8000-0000000025b1");
    private static final UUID MANAGER = UUID.fromString("5d1f0a8e-0000-4000-8000-0000000025b2");
    private static final UUID CLOSED_SHIFT = UUID.fromString("0190d0a0-0000-7000-8000-0000000025c1");
    private static final UUID OPEN_SHIFT = UUID.fromString("0190d0a0-0000-7000-8000-0000000025c2");
    private static final UUID RECORD = UUID.fromString("0190d0a0-0000-7000-8000-0000000025d1");

    @Test
    void migrationV25TurnsShiftsAndMaintenanceRecordsIntoValidReadings() {
        PostgreSQLContainer<?> container = TestDatabase.container();
        String database = "fidju_v25_" + Long.toHexString(System.nanoTime());
        JdbcTemplate superuser = new JdbcTemplate(new DriverManagerDataSource(
                container.getJdbcUrl(), container.getUsername(), container.getPassword()));
        superuser.execute("CREATE DATABASE " + database);
        try {
            String url = "jdbc:postgresql://" + container.getHost() + ":" + container.getMappedPort(5432) + "/"
                    + database;
            JdbcTemplate fresh =
                    new JdbcTemplate(new DriverManagerDataSource(url, container.getUsername(), container.getPassword()));
            // Comme infra/postgres/initdb/100-fidju.sh et roles-coeur.sh pour la base fidju.
            fresh.execute("CREATE EXTENSION IF NOT EXISTS timescaledb");
            fresh.execute("CREATE EXTENSION IF NOT EXISTS postgis");
            fresh.execute("CREATE SCHEMA fidju AUTHORIZATION fidju_migration");

            migrate(url, "24");
            JdbcTemplate migration = new JdbcTemplate(
                    new DriverManagerDataSource(url, TestDatabase.MIGRATION_USER, TestDatabase.MIGRATION_PASSWORD));
            String vehicle = "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status,"
                    + " created_at) VALUES (?, ?, 'Bajaj', 3, ?, 'ACTIVE', '2026-10-01T00:00:00Z')";
            migration.update(vehicle, VEHICLE, "ZG-251", 1_000);
            migration.update(vehicle, IDLE_VEHICLE, "ZG-252", 700);
            migration.update("INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at,"
                    + " start_odometer_km, ended_at, end_odometer_km) VALUES (?, ?, ?, 'CLOSED',"
                    + " '2026-11-01T07:00:00Z', 1100, '2026-11-01T18:00:00Z', 1200)", CLOSED_SHIFT, DRIVER, VEHICLE);
            migration.update("INSERT INTO fidju.maintenance_records (id, vehicle_id, performed_at, odometer_km,"
                    + " description, recorded_by_user_id, recorded_by_role, created_at) VALUES (?, ?,"
                    + " '2026-11-02T10:00:00Z', 1250, 'Vidange', ?, 'FLEET_MANAGER', '2026-11-02T11:00:00Z')",
                    RECORD, VEHICLE, MANAGER);
            migration.update("INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at,"
                    + " start_odometer_km) VALUES (?, ?, ?, 'OPEN', '2026-11-03T07:00:00Z', 1300)",
                    OPEN_SHIFT, DRIVER, VEHICLE);

            migrate(url, "25");

            List<Map<String, Object>> readings = migration.queryForList("SELECT source, status, odometer_km,"
                    + " shift_id, maintenance_record_id, recorded_by_user_id, recorded_by_role"
                    + " FROM fidju.odometer_readings ORDER BY recorded_at, source");
            assertThat(readings).extracting(row -> row.get("source"))
                    .containsExactly("SHIFT_START", "SHIFT_END", "MAINTENANCE", "SHIFT_START");
            assertThat(readings).extracting(row -> ((Number) row.get("odometer_km")).longValue())
                    .containsExactly(1_100L, 1_200L, 1_250L, 1_300L);
            assertThat(readings).extracting(row -> row.get("status")).containsOnly("VALID");
            // Clé d'ordre des relevés repris : leur identifiant.
            assertThat(migration.queryForObject(
                            "SELECT count(*) FROM fidju.odometer_readings WHERE order_key <> id", Integer.class))
                    .isZero();
            assertThat(readings).extracting(row -> row.get("shift_id"))
                    .containsExactly(CLOSED_SHIFT, CLOSED_SHIFT, null, OPEN_SHIFT);
            assertThat(readings.get(2).get("maintenance_record_id")).isEqualTo(RECORD);
            assertThat(readings).extracting(row -> row.get("recorded_by_user_id"))
                    .containsExactly(DRIVER, DRIVER, MANAGER, DRIVER);
            assertThat(readings).extracting(row -> row.get("recorded_by_role"))
                    .containsExactly("DRIVER", "DRIVER", "FLEET_MANAGER", "DRIVER");

            // Vehicle.odometerKm = dernier relevé valide ; un véhicule sans relevé garde son kilométrage.
            assertThat(migration.queryForObject(
                            "SELECT odometer_km FROM fidju.vehicles WHERE id = ?", Long.class, VEHICLE))
                    .isEqualTo(1_300L);
            assertThat(migration.queryForObject(
                            "SELECT odometer_km FROM fidju.vehicles WHERE id = ?", Long.class, IDLE_VEHICLE))
                    .isEqualTo(700L);
        } finally {
            superuser.execute("DROP DATABASE " + database + " WITH (FORCE)");
        }
    }

    private static void migrate(String url, String target) {
        Flyway.configure()
                .dataSource(url, TestDatabase.MIGRATION_USER, TestDatabase.MIGRATION_PASSWORD)
                .schemas("fidju")
                .defaultSchema("fidju")
                .createSchemas(false)
                .locations("classpath:db/migration")
                .target(target)
                .load()
                .migrate();
    }
}
