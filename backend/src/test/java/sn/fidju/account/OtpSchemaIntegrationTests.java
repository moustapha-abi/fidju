package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import sn.fidju.TestDatabaseConfiguration;

/** Migration V2 : contraintes de la base en SQL, sous le rôle d'exécution {@code fidju_app}. */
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
        assertViolates(() -> insertRequest("+33612345678", null, null), "otp_requests_phone_number_format_ck");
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
        assertViolates(() -> insertState("771234567", 0), "otp_phone_states_phone_number_format_ck");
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
