package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;

/**
 * Journal des créneaux planifiés, ADR 0038 (point 3), sur la vraie base PostgreSQL (Testcontainers) : migration V18
 * (indicateur « note modifiée » et effacement du texte des notes déjà journalisé) et conservation de 12 mois
 * ({@link PlannedShiftJournalPurge}, sous le rôle d'exécution {@code fidju_app}).
 *
 * <p>La migration est jouée sur une base neuve du même conteneur, migrée d'abord jusqu'à V17 puis remplie de lignes de
 * journal écrites avant V18 (avec le texte des notes), comme une base de recette existante, puis migrée en V18.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class PlannedShiftJournalIntegrationTests {

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000007a1");
    private static final UUID DRIVER = UUID.fromString("5d1f0a8e-0000-4000-8000-0000000007a1");
    private static final UUID AUTHOR = UUID.fromString("5d1f0a8e-0000-4000-8000-0000000007b1");

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlannedShiftJournalPurge purge;

    @BeforeEach
    @AfterEach
    void emptyTables() {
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

    // ---------------------------------------------------------------- conservation de 12 mois

    @Test
    void journalRowsOlderThanTwelveMonthsArePurgedByTheAppRole() {
        assertThat(jdbc.queryForObject("SELECT current_user", String.class)).isEqualTo("fidju_app");
        insertVehicle(jdbc);
        UUID plannedShift = insertPlannedShift(jdbc);
        UUID old = insertChange(jdbc, plannedShift, "CREATED", null, "now() - interval '12 months 1 minute'");
        UUID recent = insertChange(jdbc, plannedShift, "UPDATED", "{}", "now() - interval '11 months'");
        UUID today = insertChange(jdbc, plannedShift, "CANCELLED", "{}", "now()");

        assertThat(purge.purge()).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT id FROM fidju.planned_shift_changes", UUID.class))
                .containsExactlyInAnyOrder(recent, today)
                .doesNotContain(old);
        // Rien de plus à supprimer : la purge rejouée ne change rien.
        assertThat(purge.purge()).isZero();
        // Le créneau lui-même n'est pas touché.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.planned_shifts", Integer.class)).isEqualTo(1);
    }

    // ---------------------------------------------------------------- migration V18

    @Test
    void migrationV18FlagsNoteChangesAndErasesNoteTextsAlreadyJournaled() throws Exception {
        PostgreSQLContainer<?> container = TestDatabase.container();
        String database = "fidju_v18_" + Long.toHexString(System.nanoTime());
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

            migrate(url, "17");
            JdbcTemplate migration = new JdbcTemplate(
                    new DriverManagerDataSource(url, TestDatabase.MIGRATION_USER, TestDatabase.MIGRATION_PASSWORD));
            insertVehicle(migration);
            UUID plannedShift = insertPlannedShift(migration);
            UUID created = insertChange(migration, plannedShift, "CREATED", null, state("Marché central"), "now()");
            UUID noteUpdated = insertChange(
                    migration, plannedShift, "UPDATED", state("Marché central"), state("Gare routière"), "now()");
            UUID noteCleared =
                    insertChange(migration, plannedShift, "UPDATED", state("Gare routière"), state(null), "now()");
            UUID otherUpdate = insertChange(migration, plannedShift, "UPDATED", state(null), state(null), "now()");
            UUID cancelled =
                    insertChange(migration, plannedShift, "CANCELLED", state("Marché"), state("Marché"), "now()");

            migrate(url, "18");

            Map<UUID, Boolean> flags = new HashMap<>();
            List<Map<String, Object>> rows = migration.queryForList(
                    "SELECT id, note_changed, before_state::text AS before_state, after_state::text AS after_state"
                            + " FROM fidju.planned_shift_changes");
            assertThat(rows).hasSize(5);
            for (Map<String, Object> row : rows) {
                flags.put((UUID) row.get("id"), (Boolean) row.get("note_changed"));
                assertThat((String) row.get("after_state"))
                        .doesNotContain("note")
                        .doesNotContain("Marché")
                        .doesNotContain("Gare")
                        .contains("\"driverId\": \"" + DRIVER + "\"")
                        .contains("\"status\": \"PLANNED\"");
                if (row.get("before_state") != null) {
                    assertThat((String) row.get("before_state"))
                            .doesNotContain("note")
                            .doesNotContain("Marché")
                            .doesNotContain("Gare")
                            .contains("\"startsAt\": \"2026-11-10T08:00:00Z\"");
                }
            }
            assertThat(flags)
                    .containsEntry(created, false)
                    .containsEntry(noteUpdated, true)
                    .containsEntry(noteCleared, true)
                    .containsEntry(otherUpdate, false)
                    .containsEntry(cancelled, false);
            assertThat(migration.queryForObject(
                            "SELECT is_nullable || ':' || coalesce(column_default, '-') FROM information_schema.columns"
                                    + " WHERE table_schema = 'fidju' AND table_name = 'planned_shift_changes'"
                                    + " AND column_name = 'note_changed'",
                            String.class))
                    .isEqualTo("NO:-");
            // La note reste sur le créneau lui-même : seul le journal est concerné.
            assertThat(migration.queryForObject("SELECT note FROM fidju.planned_shifts", String.class))
                    .isEqualTo("Marché");
        } finally {
            superuser.execute("DROP DATABASE " + database + " WITH (FORCE)");
        }
    }

    // ---------------------------------------------------------------- outils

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

    /** État d'un créneau tel que le journal l'écrivait avant V18, note comprise. */
    private static String state(String note) {
        return "{\"driverId\":\"" + DRIVER + "\",\"vehicleId\":\"" + V1 + "\",\"startsAt\":\"2026-11-10T08:00:00Z\","
                + "\"endsAt\":\"2026-11-10T12:00:00Z\",\"status\":\"PLANNED\",\"shiftId\":null,\"note\":"
                + (note == null ? "null" : "\"" + note + "\"") + "}";
    }

    private static void insertVehicle(JdbcTemplate jdbc) {
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status, created_at)"
                        + " VALUES (?, 'ZG-PJ1', 'Modèle fictif', 3, 0, 'ACTIVE', now())",
                V1);
    }

    private static UUID insertPlannedShift(JdbcTemplate jdbc) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.planned_shifts (id, driver_id, vehicle_id, starts_at, ends_at, status, note,"
                        + " created_by_id, created_by_role, created_at) VALUES (?, ?, ?, '2026-11-10T08:00:00Z',"
                        + " '2026-11-10T12:00:00Z', 'PLANNED', 'Marché', ?, 'FLEET_MANAGER', now())",
                id,
                DRIVER,
                V1,
                AUTHOR);
        return id;
    }

    /** Ligne écrite après V18 (indicateur renseigné), états vides. */
    private static UUID insertChange(
            JdbcTemplate jdbc, UUID plannedShift, String action, String beforeState, String occurredAt) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.planned_shift_changes (id, planned_shift_id, action, actor_id, actor_role,"
                        + " occurred_at, before_state, after_state, note_changed)"
                        + " VALUES (?, ?, ?, ?, 'FLEET_MANAGER', " + occurredAt + ", ?::jsonb, '{}'::jsonb, false)",
                id,
                plannedShift,
                action,
                AUTHOR,
                beforeState);
        return id;
    }

    /** Ligne écrite avant V18 : sans indicateur, états avec la note. */
    private static UUID insertChange(
            JdbcTemplate jdbc,
            UUID plannedShift,
            String action,
            String beforeState,
            String afterState,
            String occurredAt) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.planned_shift_changes (id, planned_shift_id, action, actor_id, actor_role,"
                        + " occurred_at, before_state, after_state)"
                        + " VALUES (?, ?, ?, ?, 'FLEET_MANAGER', " + occurredAt + ", ?::jsonb, ?::jsonb)",
                id,
                plannedShift,
                action,
                AUTHOR,
                beforeState,
                afterState);
        return id;
    }
}
