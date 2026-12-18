package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
 * Migration V56 (auteur de la fermeture d'un service, issue #735) sur une base neuve du même conteneur : migrée jusqu'à
 * V55, remplie de services ouverts et fermés comme une base de recette existante, puis migrée en V56. Les services déjà
 * fermés sont repris à {@code DRIVER} sans compte ; les contraintes de cohérence sont ensuite éprouvées.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class ShiftClosedByMigrationIntegrationTests {

    private static final UUID VEHICLE_A = UUID.fromString("0190d0a0-0000-7000-8000-0000000056a1");
    private static final UUID VEHICLE_B = UUID.fromString("0190d0a0-0000-7000-8000-0000000056a2");
    private static final UUID VEHICLE_C = UUID.fromString("0190d0a0-0000-7000-8000-0000000056a3");
    private static final UUID DRIVER = UUID.fromString("5d1f0a8e-0000-4000-8000-0000000056b1");
    private static final UUID MANAGER = UUID.fromString("5d1f0a8e-0000-4000-8000-0000000056b2");
    private static final UUID CLOSED_SHIFT = UUID.fromString("0190d0a0-0000-7000-8000-0000000056c1");
    private static final UUID OPEN_SHIFT = UUID.fromString("0190d0a0-0000-7000-8000-0000000056c2");

    @Test
    void migrationV56TakesUpTheClosedShiftsAndChecksTheClosingAuthor() {
        PostgreSQLContainer<?> container = TestDatabase.container();
        String database = "fidju_v56_" + Long.toHexString(System.nanoTime());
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

            migrate(url, "55");
            JdbcTemplate migration = new JdbcTemplate(
                    new DriverManagerDataSource(url, TestDatabase.MIGRATION_USER, TestDatabase.MIGRATION_PASSWORD));
            String vehicle = "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status,"
                    + " created_at) VALUES (?, ?, 'Bajaj', 3, 1000, 'ACTIVE', '2026-10-01T00:00:00Z')";
            migration.update(vehicle, VEHICLE_A, "ZG-561");
            migration.update(vehicle, VEHICLE_B, "ZG-562");
            migration.update(vehicle, VEHICLE_C, "ZG-563");
            migration.update("INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at,"
                    + " start_odometer_km, ended_at, end_odometer_km) VALUES (?, ?, ?, 'CLOSED',"
                    + " '2026-11-01T07:00:00Z', 1000, '2026-11-01T18:00:00Z', 1100)", CLOSED_SHIFT, DRIVER, VEHICLE_A);
            migration.update("INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at,"
                    + " start_odometer_km) VALUES (?, ?, ?, 'OPEN', '2026-11-03T07:00:00Z', 1100)",
                    OPEN_SHIFT, DRIVER, VEHICLE_A);

            migrate(url, "56");

            // Reprise : un service déjà fermé l'a été par son chauffeur, sans compte de gestionnaire ; un service
            // ouvert n'a pas d'auteur de fermeture.
            assertThat(migration.queryForObject(
                            "SELECT closed_by_role FROM fidju.shifts WHERE id = ?", String.class, CLOSED_SHIFT))
                    .isEqualTo("DRIVER");
            assertThat(migration.queryForObject(
                            "SELECT closed_by_user_id FROM fidju.shifts WHERE id = ?", UUID.class, CLOSED_SHIFT))
                    .isNull();
            assertThat(migration.queryForObject(
                            "SELECT closed_by_role FROM fidju.shifts WHERE id = ?", String.class, OPEN_SHIFT))
                    .isNull();
            assertThat(migration.queryForObject(
                            "SELECT closed_by_user_id FROM fidju.shifts WHERE id = ?", UUID.class, OPEN_SHIFT))
                    .isNull();

            // Contraintes de cohérence.
            String insertClosed = "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at,"
                    + " start_odometer_km, ended_at, end_odometer_km, closed_by_role, closed_by_user_id)"
                    + " VALUES (?, ?, ?, 'CLOSED', '2026-11-01T07:00:00Z', 1000, '2026-11-01T18:00:00Z', 1100, ?, ?)";
            String insertOpen = "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at,"
                    + " start_odometer_km, closed_by_role, closed_by_user_id)"
                    + " VALUES (?, ?, ?, 'OPEN', '2026-11-01T07:00:00Z', 1000, ?, ?)";
            // Un service fermé a son auteur.
            assertViolates(
                    () -> migration.update(insertClosed, UUID.randomUUID(), DRIVER, VEHICLE_B, null, null),
                    "shifts_closed_by_status_ck");
            // Un rôle hors du contrat.
            assertViolates(
                    () -> migration.update(insertClosed, UUID.randomUUID(), DRIVER, VEHICLE_B, "ADMIN", null),
                    "shifts_closed_by_role_ck");
            // Un service ouvert n'a ni rôle ni compte de fermeture.
            assertViolates(
                    () -> migration.update(insertOpen, UUID.randomUUID(), UUID.randomUUID(), VEHICLE_B, "DRIVER", null),
                    "shifts_closed_by_status_ck");
            assertViolates(
                    () -> migration.update(insertOpen, UUID.randomUUID(), UUID.randomUUID(), VEHICLE_B, null, MANAGER),
                    "shifts_closed_by_user_ck");
            // Le compte du gestionnaire est connu si et seulement si la fermeture est celle d'un gestionnaire.
            assertViolates(
                    () -> migration.update(
                            insertClosed, UUID.randomUUID(), DRIVER, VEHICLE_B, "FLEET_MANAGER", null),
                    "shifts_closed_by_user_ck");
            assertViolates(
                    () -> migration.update(insertClosed, UUID.randomUUID(), DRIVER, VEHICLE_B, "DRIVER", MANAGER),
                    "shifts_closed_by_user_ck");
            // Les deux fermetures valides.
            assertThat(migration.update(
                            insertClosed, UUID.randomUUID(), DRIVER, VEHICLE_B, "DRIVER", null))
                    .isEqualTo(1);
            assertThat(migration.update(
                            insertClosed, UUID.randomUUID(), DRIVER, VEHICLE_C, "FLEET_MANAGER", MANAGER))
                    .isEqualTo(1);
            assertThat(migration.queryForObject(
                            "SELECT count(*) FROM fidju.shifts WHERE closed_by_role = 'FLEET_MANAGER'"
                                    + " AND closed_by_user_id = ?",
                            Integer.class,
                            MANAGER))
                    .isEqualTo(1);
            // Rouvrir un service sans effacer l'auteur de sa fermeture est refusé.
            assertViolates(
                    () -> migration.update(
                            "UPDATE fidju.shifts SET status = 'OPEN', ended_at = NULL, end_odometer_km = NULL"
                                    + " WHERE id = ?",
                            CLOSED_SHIFT),
                    "shifts_closed_by_status_ck");
        } finally {
            superuser.execute("DROP DATABASE " + database + " WITH (FORCE)");
        }
    }

    private static void assertViolates(Runnable statement, String constraint) {
        assertThatThrownBy(statement::run).hasMessageContaining(constraint);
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
