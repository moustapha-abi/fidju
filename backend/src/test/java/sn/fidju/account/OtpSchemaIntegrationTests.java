package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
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
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;

/**
 * Migration V4 : contraintes de la base en SQL, sous le rôle d'exécution {@code fidju_app}, et droits de ce rôle sur
 * {@code otp_requests} réduits par {@code afterMigrate.sql} (R104).
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class OtpSchemaIntegrationTests {

    private static final String PHONE = "+221770000401";
    private static final Timestamp CREATED = Timestamp.from(Instant.parse("2026-10-30T09:00:00Z"));
    private static final Timestamp EXPIRES = Timestamp.from(Instant.parse("2026-10-30T09:05:00Z"));

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void emptyTables() {
        jdbc.update("DELETE FROM fidju.otp_requests");
        jdbc.update("DELETE FROM fidju.otp_phone_states");
    }

    @Test
    void onlyOneActiveRequestPerNumber() {
        insertRequest(PHONE, null, null);

        assertViolates(() -> insertRequest(PHONE, null, null), "otp_requests_active_phone_number_uk");

        jdbc.update("UPDATE fidju.otp_requests SET superseded_at = ? WHERE phone_number = ?", CREATED, PHONE);
        insertRequest(PHONE, null, null);
        insertRequest("+221770000402", null, null);
    }

    @Test
    void requestRowsFollowTheContract() {
        assertViolates(() -> insertRequest("+33000000000", null, null), "otp_requests_phone_number_format_ck");
        assertViolates(() -> insertRequest(PHONE, CREATED, CREATED), "otp_requests_single_end_ck");
        assertViolates(
                () -> jdbc.update(
                        "INSERT INTO fidju.otp_requests (id, phone_number, code_salt, code_hash, language, created_at,"
                                + " expires_at) VALUES (?, ?, ?, ?, 'en', ?, ?)",
                        UUID.randomUUID(), PHONE, new byte[16], new byte[32], CREATED, EXPIRES),
                "otp_requests_language_ck");
        assertViolates(
                () -> jdbc.update(
                        "INSERT INTO fidju.otp_requests (id, phone_number, code_salt, code_hash, created_at, expires_at)"
                                + " VALUES (?, ?, ?, ?, ?, ?)",
                        UUID.randomUUID(), PHONE, new byte[8], new byte[32], CREATED, EXPIRES),
                "otp_requests_code_salt_length_ck");
        assertViolates(
                () -> jdbc.update(
                        "INSERT INTO fidju.otp_requests (id, phone_number, code_salt, code_hash, created_at, expires_at)"
                                + " VALUES (?, ?, ?, ?, ?, ?)",
                        UUID.randomUUID(), PHONE, new byte[16], new byte[6], CREATED, EXPIRES),
                "otp_requests_code_hash_length_ck");
        assertViolates(
                () -> jdbc.update(
                        "INSERT INTO fidju.otp_requests (id, phone_number, code_salt, code_hash, created_at, expires_at)"
                                + " VALUES (?, ?, ?, ?, ?, ?)",
                        UUID.randomUUID(), PHONE, new byte[16], new byte[32], EXPIRES, CREATED),
                "otp_requests_expiry_ck");
    }

    @Test
    void phoneStateIsUniquePerNumberAndNeverNegative() {
        insertState(PHONE, 0);

        assertViolates(() -> insertState(PHONE, 0), "otp_phone_states_phone_number_uk");
        assertViolates(() -> insertState("+221770000402", -1), "otp_phone_states_failed_attempts_ck");
        assertViolates(() -> insertState("770000401", 0), "otp_phone_states_phone_number_format_ck");
    }

    @Test
    void identifiersHaveNoDefaultValue() {
        assertThat(jdbc.queryForList(
                        "SELECT column_default FROM information_schema.columns WHERE table_schema = 'fidju'"
                                + " AND table_name IN ('otp_requests', 'otp_phone_states') AND column_name = 'id'",
                        String.class))
                .hasSize(2)
                .containsOnlyNulls();
    }

    // ---------------------------------------------------------------- droits de fidju_app (R104)

    @Test
    void appRoleCanOnlyEndARequestAndKeepsFullRightsOnPhoneStates() {
        assertThat(jdbc.queryForObject("SELECT current_user", String.class)).isEqualTo("fidju_app");
        assertOtpPrivileges();
    }

    @Test
    void appRoleCannotRewriteARequestButCanEndAndDeleteIt() {
        insertRequest(PHONE, null, null);
        insertRequest("+221770000402", null, null);

        for (String assignment : new String[] {
            "id = id",
            "phone_number = '+221770000403'",
            "code_salt = code_salt",
            "code_hash = code_hash",
            "language = 'fr'",
            "created_at = created_at",
            "expires_at = expires_at + interval '1 hour'",
            "consumed_at = now(), expires_at = expires_at + interval '1 hour'"
        }) {
            assertThatThrownBy(() -> jdbc.update("UPDATE fidju.otp_requests SET " + assignment))
                    .as(assignment)
                    .isInstanceOf(DataAccessException.class)
                    .rootCause()
                    .hasMessageContaining("permission denied");
        }
        assertThatThrownBy(() -> jdbc.execute("TRUNCATE fidju.otp_requests"))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining("permission denied");

        // Ce que fait le cœur : remplacer et consommer une demande active, purger.
        assertThat(jdbc.update(
                        "UPDATE fidju.otp_requests SET superseded_at = ? WHERE phone_number = ?"
                                + " AND consumed_at IS NULL AND superseded_at IS NULL",
                        CREATED,
                        PHONE))
                .isEqualTo(1);
        assertThat(jdbc.update(
                        "UPDATE fidju.otp_requests SET consumed_at = ? WHERE phone_number = ?"
                                + " AND consumed_at IS NULL AND superseded_at IS NULL AND expires_at > ?",
                        CREATED,
                        "+221770000402",
                        CREATED))
                .isEqualTo(1);
        assertThat(jdbc.update("DELETE FROM fidju.otp_requests WHERE phone_number = ?", PHONE)).isEqualTo(1);
    }

    /** Le déploiement rejoue roles-coeur.sh, qui redonne UPDATE sur toute la table ; le démarrage du cœur le retire. */
    @Test
    void otpRequestPrivilegesAreReducedAgainAfterEachDeployment() {
        TestDatabase.replayRolesScript();
        assertThat(jdbc.queryForObject(
                        "SELECT has_column_privilege('fidju.otp_requests', 'code_hash', 'UPDATE')", Boolean.class))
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

        assertOtpPrivileges();
    }

    private void assertOtpPrivileges() {
        for (String privilege : new String[] {"SELECT", "INSERT", "DELETE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.otp_requests', ?)", Boolean.class, privilege))
                    .as("%s sur fidju.otp_requests", privilege)
                    .isTrue();
        }
        for (String privilege : new String[] {"UPDATE", "TRUNCATE", "REFERENCES", "TRIGGER"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.otp_requests', ?)", Boolean.class, privilege))
                    .as("%s sur fidju.otp_requests", privilege)
                    .isFalse();
        }
        List<String> columns = jdbc.queryForList(
                "SELECT column_name FROM information_schema.columns"
                        + " WHERE table_schema = 'fidju' AND table_name = 'otp_requests'",
                String.class);
        assertThat(columns).hasSize(9);
        for (String column : columns) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_column_privilege('fidju.otp_requests', ?, 'UPDATE')", Boolean.class, column))
                    .as("UPDATE sur fidju.otp_requests.%s", column)
                    .isEqualTo(column.equals("consumed_at") || column.equals("superseded_at"));
        }
        // L'état par numéro est entièrement mis à jour par le cœur (essais, blocage, horodatage) : droits inchangés.
        for (String privilege : new String[] {"SELECT", "INSERT", "UPDATE", "DELETE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.otp_phone_states', ?)", Boolean.class, privilege))
                    .as("%s sur fidju.otp_phone_states", privilege)
                    .isTrue();
        }
    }

    private void insertRequest(String phone, Timestamp consumedAt, Timestamp supersededAt) {
        jdbc.update(
                "INSERT INTO fidju.otp_requests (id, phone_number, code_salt, code_hash, created_at, expires_at,"
                        + " consumed_at, superseded_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                UUID.randomUUID(),
                phone,
                new byte[16],
                new byte[32],
                CREATED,
                EXPIRES,
                consumedAt,
                supersededAt);
    }

    private void insertState(String phone, int failedAttempts) {
        jdbc.update(
                "INSERT INTO fidju.otp_phone_states (id, phone_number, failed_attempts, updated_at) VALUES (?, ?, ?, ?)",
                UUID.randomUUID(),
                phone,
                failedAttempts,
                CREATED);
    }

    private static void assertViolates(Runnable statement, String constraint) {
        assertThatThrownBy(statement::run)
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(constraint);
    }
}
