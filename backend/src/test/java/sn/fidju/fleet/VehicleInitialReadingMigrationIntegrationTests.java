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
 * Reprise par la migration V52 des véhicules sans relevé valide (issue #123), sur une base neuve du même conteneur :
 * migrée jusqu'à V51, remplie comme une base de recette existante, puis migrée en V52.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class VehicleInitialReadingMigrationIntegrationTests {

    private static final UUID WITHOUT_READING = UUID.fromString("0190d0a0-0000-7000-8000-0000000052a1");
    private static final UUID WITH_READING = UUID.fromString("0190d0a0-0000-7000-8000-0000000052a2");
    private static final UUID ZERO_KM = UUID.fromString("0190d0a0-0000-7000-8000-0000000052a3");
    private static final UUID READING = UUID.fromString("0190d0a0-0000-7000-8000-0000000052b1");
    private static final UUID SHIFT = UUID.fromString("0190d0a0-0000-7000-8000-0000000052c1");
    private static final UUID DRIVER = UUID.fromString("5d1f0a8e-0000-4000-8000-0000000052d1");

    @Test
    void migrationV52GivesEveryVehicleWithoutValidReadingAManualInitialReading() {
        PostgreSQLContainer<?> container = TestDatabase.container();
        String database = "fidju_v52_" + Long.toHexString(System.nanoTime());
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

            migrate(url, "51");
            JdbcTemplate migration = new JdbcTemplate(
                    new DriverManagerDataSource(url, TestDatabase.MIGRATION_USER, TestDatabase.MIGRATION_PASSWORD));
            String vehicle = "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status,"
                    + " created_at) VALUES (?, ?, 'Bajaj', 3, ?, 'ACTIVE', ?::timestamptz)";
            migration.update(vehicle, WITHOUT_READING, "ZG-521", 700, "2026-10-01T08:00:00Z");
            migration.update(vehicle, WITH_READING, "ZG-522", 950, "2026-10-02T08:00:00Z");
            migration.update(vehicle, ZERO_KM, "ZG-523", 0, "2026-10-03T08:00:00Z");
            migration.update("INSERT INTO fidju.odometer_readings (id, vehicle_id, odometer_km, source, status, shift_id,"
                    + " recorded_by_user_id, recorded_by_role, recorded_at, order_key, created_at) VALUES (?, ?, 950,"
                    + " 'SHIFT_START', 'VALID', ?, ?, 'DRIVER', '2026-10-04T07:00:00Z', ?, '2026-10-04T07:00:00Z')",
                    READING, WITH_READING, SHIFT, DRIVER, READING);

            migrate(url, "52");

            List<Map<String, Object>> initial = migration.queryForList("SELECT vehicle_id, source, status, odometer_km,"
                    + " shift_id, maintenance_record_id, corrects_reading_id, recorded_by_user_id, recorded_by_role,"
                    + " to_char(recorded_at AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS') AS recorded_at,"
                    + " recorded_at = created_at AS same_time, order_key = id AS ordered_by_id"
                    + " FROM fidju.odometer_readings WHERE source = 'MANUAL' ORDER BY recorded_at");
            assertThat(initial).hasSize(2);
            Map<String, Object> first = initial.get(0);
            assertThat(first.get("vehicle_id")).isEqualTo(WITHOUT_READING);
            assertThat(first.get("status")).isEqualTo("VALID");
            assertThat(((Number) first.get("odometer_km")).longValue()).isEqualTo(700L);
            assertThat(first.get("recorded_at")).isEqualTo("2026-10-01T08:00:00");
            assertThat(first.get("same_time")).isEqualTo(true);
            assertThat(first.get("ordered_by_id")).isEqualTo(true);
            // Aucun auteur inventé, aucun rattachement.
            assertThat(first.get("recorded_by_user_id")).isNull();
            assertThat(first.get("recorded_by_role")).isNull();
            assertThat(first.get("shift_id")).isNull();
            assertThat(first.get("maintenance_record_id")).isNull();
            assertThat(first.get("corrects_reading_id")).isNull();
            // Un kilométrage de départ nul est un relevé comme un autre.
            assertThat(initial.get(1).get("vehicle_id")).isEqualTo(ZERO_KM);
            assertThat(((Number) initial.get(1).get("odometer_km")).longValue()).isZero();

            // Un véhicule qui a déjà un relevé valide n'en reçoit pas de second.
            assertThat(migration.queryForObject("SELECT count(*) FROM fidju.odometer_readings WHERE vehicle_id = ?",
                            Integer.class, WITH_READING))
                    .isEqualTo(1);
            // Les fiches ne changent pas.
            assertThat(migration.queryForObject(
                            "SELECT odometer_km FROM fidju.vehicles WHERE id = ?", Long.class, WITHOUT_READING))
                    .isEqualTo(700L);
            assertThat(migration.queryForObject(
                            "SELECT odometer_km FROM fidju.vehicles WHERE id = ?", Long.class, WITH_READING))
                    .isEqualTo(950L);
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
