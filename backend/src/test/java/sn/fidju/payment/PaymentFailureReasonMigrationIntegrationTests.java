package sn.fidju.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;

/**
 * Migration V83 (causes d'échec normalisées, contrat 3.45.0) sur une base neuve du même conteneur : migrée jusqu'à V82,
 * remplie de paiements et de remboursements écrits comme avant, puis migrée en V83.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class PaymentFailureReasonMigrationIntegrationTests {

    @Test
    void migrationV83NormalisesTheCausesAlreadyWrittenAndRefusesAnyOtherValue() {
        PostgreSQLContainer<?> container = TestDatabase.container();
        String database = "fidju_v83_" + Long.toHexString(System.nanoTime());
        JdbcTemplate superuser = new JdbcTemplate(new DriverManagerDataSource(
                container.getJdbcUrl(), container.getUsername(), container.getPassword()));
        superuser.execute("CREATE DATABASE " + database);
        try {
            String url = "jdbc:postgresql://" + container.getHost() + ":" + container.getMappedPort(5432) + "/"
                    + database;
            JdbcTemplate fresh =
                    new JdbcTemplate(new DriverManagerDataSource(url, container.getUsername(), container.getPassword()));
            fresh.execute("CREATE EXTENSION IF NOT EXISTS timescaledb");
            fresh.execute("CREATE EXTENSION IF NOT EXISTS postgis");
            fresh.execute("CREATE SCHEMA fidju AUTHORIZATION fidju_migration");
            migrate(url, "82");

            SingleConnectionDataSource seeding =
                    new SingleConnectionDataSource(url, container.getUsername(), container.getPassword(), true);
            UUID named;
            UUID generic;
            UUID unknown;
            UUID without;
            UUID succeeded;
            UUID refused;
            UUID notSent;
            UUID reported;
            UUID unknownText;
            try {
                JdbcTemplate seed = new JdbcTemplate(seeding);
                // Sans courses ni services : clés étrangères ignorées, contraintes CHECK maintenues.
                seed.execute("SET session_replication_role = replica");
                named = payment(seed, "FAILED", "insufficient-funds");
                generic = payment(seed, "FAILED", "payment-failure");
                unknown = payment(seed, "FAILED", "code-inconnu-fictif");
                without = payment(seed, "FAILED", null);
                succeeded = payment(seed, "SUCCEEDED", null);
                refused = refund(seed, succeeded, "Remboursement refusé par Wave.", false);
                notSent = refund(seed, succeeded, "La demande n'est pas partie chez Wave.", false);
                reported = refund(seed, succeeded, "SUPPORT_REPORTED", true);
                unknownText = refund(seed, succeeded, "Texte inconnu fictif.", false);
            } finally {
                seeding.destroy();
            }

            migrate(url, "83");

            JdbcTemplate migration = new JdbcTemplate(
                    new DriverManagerDataSource(url, TestDatabase.MIGRATION_USER, TestDatabase.MIGRATION_PASSWORD));
            assertThat(cause(migration, "payments", named)).isEqualTo("PROVIDER_DECLINED");
            assertThat(cause(migration, "payments", generic)).isEqualTo("PROVIDER_ERROR");
            assertThat(cause(migration, "payments", unknown)).isEqualTo("PROVIDER_ERROR");
            assertThat(cause(migration, "payments", without)).isEqualTo("PROVIDER_ERROR");
            assertThat(cause(migration, "payments", succeeded)).isNull();
            // Révision avancée de un sur les seuls paiements dont la cause change (semés à 2).
            assertThat(revision(migration, named)).isEqualTo(3);
            assertThat(revision(migration, generic)).isEqualTo(3);
            assertThat(revision(migration, unknown)).isEqualTo(3);
            assertThat(revision(migration, without)).isEqualTo(3);
            assertThat(revision(migration, succeeded)).isEqualTo(2);
            assertThat(cause(migration, "payment_refunds", refused)).isEqualTo("PROVIDER_DECLINED");
            assertThat(cause(migration, "payment_refunds", notSent)).isEqualTo("NOT_SENT");
            assertThat(cause(migration, "payment_refunds", reported)).isEqualTo("SUPPORT_REPORTED");
            assertThat(cause(migration, "payment_refunds", unknownText)).isEqualTo("PROVIDER_DECLINED");

            assertViolates(migration, "UPDATE fidju.payments SET failure_reason = 'insufficient-funds' WHERE id = ?",
                    named, "payments_failure_reason_value_ck");
            assertViolates(migration, "UPDATE fidju.payments SET failure_reason = NULL WHERE id = ?",
                    named, "payments_failure_reason_ck");
            assertViolates(migration, "UPDATE fidju.payments SET failure_reason = 'PROVIDER_ERROR' WHERE id = ?",
                    succeeded, "payments_failure_reason_ck");
            assertViolates(migration, "UPDATE fidju.payment_refunds SET failure_reason = 'autre' WHERE id = ?",
                    refused, "payment_refunds_failure_reason_value_ck");
        } finally {
            superuser.execute("DROP DATABASE " + database + " WITH (FORCE)");
        }
    }

    private static UUID payment(JdbcTemplate jdbc, String status, String failureReason) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.payments (id, ride_id, shift_id, method, status, revision, amount_xof,"
                        + " announced_price_xof, amount_due_xof, created_at, completed_at, failure_reason)"
                        + " VALUES (?, ?, ?, 'WAVE', ?, 2, 500, 500, 500, now(),"
                        + " CASE WHEN ? = 'SUCCEEDED' THEN now() END, ?)",
                id,
                UUID.randomUUID(),
                UUID.randomUUID(),
                status,
                status,
                failureReason);
        return id;
    }

    /** Remboursement {@code FAILED} tel que V74 et V79 l'écrivaient. */
    private static UUID refund(JdbcTemplate jdbc, UUID payment, String failureReason, boolean bySupport) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.payment_refunds (id, payment_id, ride_id, method, mode, status, amount_xof, reason,"
                        + " failure_reason, provider_answered, requested_by_user_id, requested_by_role, created_at,"
                        + " completed_at, support_check_required_at, outcome_recorded_by_user_id,"
                        + " outcome_recorded_by_role, outcome_comment) VALUES (?, ?, ?, 'WAVE', 'PROVIDER', 'FAILED',"
                        + " 500, 'Motif fictif', ?, true, ?, 'SUPPORT', now(), now(),"
                        + " CASE WHEN ? THEN now() END, CASE WHEN ? THEN ?::uuid END, CASE WHEN ? THEN 'SUPPORT' END,"
                        + " CASE WHEN ? THEN 'Commentaire fictif' END)",
                id,
                payment,
                UUID.randomUUID(),
                failureReason,
                UUID.randomUUID(),
                bySupport,
                bySupport,
                UUID.randomUUID().toString(),
                bySupport,
                bySupport);
        return id;
    }

    private static String cause(JdbcTemplate jdbc, String table, UUID id) {
        return jdbc.queryForObject("SELECT failure_reason FROM fidju." + table + " WHERE id = ?", String.class, id);
    }

    private static Long revision(JdbcTemplate jdbc, UUID payment) {
        return jdbc.queryForObject("SELECT revision FROM fidju.payments WHERE id = ?", Long.class, payment);
    }

    private static void assertViolates(JdbcTemplate jdbc, String sql, UUID id, String constraint) {
        assertThatThrownBy(() -> jdbc.update(sql, id)).hasMessageContaining('"' + constraint + '"');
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
