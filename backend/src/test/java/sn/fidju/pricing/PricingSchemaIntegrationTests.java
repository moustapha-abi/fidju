package sn.fidju.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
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
 * Migration V3 et contraintes de la table {@code fares}, éprouvées en SQL sous le rôle d'exécution {@code fidju_app},
 * sans passer par le service : la base refuse seule ce que le service refuse.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class PricingSchemaIntegrationTests {

    static final UUID INITIAL_FARE = UUID.fromString("01a15bc1-f400-7000-8000-000000000500");

    private static final UUID F1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000000f1");
    private static final UUID F2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000000f2");
    private static final UUID ADMIN = UUID.fromString("0190d0a0-0000-7000-8000-0000000000ad");

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void keepOnlyTheInitialFare() {
        resetToInitialFare(jdbc);
    }

    /** Remet la table dans l'état laissé par la migration : le tarif initial seul, en vigueur. */
    static void resetToInitialFare(JdbcTemplate jdbc) {
        jdbc.update("DELETE FROM fidju.fares WHERE id <> ?", INITIAL_FARE);
        jdbc.update("UPDATE fidju.fares SET effective_until = NULL WHERE id = ?", INITIAL_FARE);
    }

    // ---------------------------------------------------------------- migration et droits

    @Test
    void migrationV3IsAppliedByTheMigrationRole() {
        assertThat(asMigrationRole().queryForObject(
                        "SELECT installed_by FROM fidju.flyway_schema_history WHERE version = '3' AND success",
                        String.class))
                .isEqualTo("fidju_migration");
        assertThat(jdbc.queryForObject(
                        "SELECT tableowner FROM pg_tables WHERE schemaname = 'fidju' AND tablename = 'fares'",
                        String.class))
                .isEqualTo("fidju_migration");
    }

    @Test
    void appRoleCanReadAndWriteFaresButNotChangeTheSchema() {
        assertThat(jdbc.queryForObject("SELECT current_user", String.class)).isEqualTo("fidju_app");
        for (String privilege : new String[] {"SELECT", "INSERT", "UPDATE", "DELETE"}) {
            assertThat(jdbc.queryForObject("SELECT has_table_privilege('fidju.fares', ?)", Boolean.class, privilege))
                    .as("%s sur fidju.fares", privilege)
                    .isTrue();
        }
        assertThatThrownBy(() -> jdbc.execute("ALTER TABLE fidju.fares ADD COLUMN intrus integer"))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.execute("DROP INDEX fidju.fares_current_uk"))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void initialFareIs500XofBySystem() {
        Map<String, Object> initial = jdbc.queryForMap("SELECT * FROM fidju.fares");

        assertThat(initial)
                .containsEntry("id", INITIAL_FARE)
                .containsEntry("price_xof", 500L)
                .containsEntry("currency", "XOF")
                .containsEntry("effective_until", null)
                .containsEntry("created_by_user_id", null)
                .containsEntry("created_by_role", "SYSTEM");
        assertThat(initial.get("effective_from")).isNotNull();
    }

    @Test
    void amountsAreBigintAndDatesAreTimestamptz() {
        assertThat(jdbc.queryForMap(
                        "SELECT"
                                + " max(data_type) FILTER (WHERE column_name = 'price_xof') AS price,"
                                + " max(data_type) FILTER (WHERE column_name = 'effective_from') AS effective_from,"
                                + " max(data_type) FILTER (WHERE column_name = 'effective_until') AS effective_until"
                                + " FROM information_schema.columns"
                                + " WHERE table_schema = 'fidju' AND table_name = 'fares'"))
                .containsEntry("price", "bigint")
                .containsEntry("effective_from", "timestamp with time zone")
                .containsEntry("effective_until", "timestamp with time zone");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM information_schema.columns WHERE table_schema = 'fidju'"
                                + " AND table_name = 'fares' AND data_type IN ('real', 'double precision', 'numeric')",
                        Integer.class))
                .isZero();
    }

    // ---------------------------------------------------------------- contraintes

    @Test
    void onlyOneFareIsInForceAtATime() {
        assertViolates(() -> insert(F1, 600, "XOF", Instant.now(), null, ADMIN, "ADMIN"), "fares_current_uk");

        // Après clôture du tarif initial, une nouvelle version peut entrer en vigueur, et une seule.
        Instant from = Instant.now().plusSeconds(1);
        jdbc.update("UPDATE fidju.fares SET effective_until = ? WHERE id = ?", Timestamp.from(from), INITIAL_FARE);
        insert(F1, 600, "XOF", from, null, ADMIN, "ADMIN");
        assertViolates(() -> insert(F2, 700, "XOF", from.plusSeconds(1), null, ADMIN, "ADMIN"), "fares_current_uk");
        assertViolates(
                () -> jdbc.update("UPDATE fidju.fares SET effective_until = NULL WHERE id = ?", INITIAL_FARE),
                "fares_current_uk");
    }

    @Test
    void priceIsAtLeastOneXof() {
        Instant from = Instant.now();
        assertViolates(() -> insert(F1, 0, "XOF", from, from.plusSeconds(1), ADMIN, "ADMIN"), "fares_price_xof_ck");
        assertViolates(() -> insert(F1, -500, "XOF", from, from.plusSeconds(1), ADMIN, "ADMIN"), "fares_price_xof_ck");
    }

    @Test
    void currencyIsXof() {
        Instant from = Instant.now();
        assertViolates(() -> insert(F1, 500, "EUR", from, from.plusSeconds(1), ADMIN, "ADMIN"), "fares_currency_ck");
    }

    @Test
    void aClosedFareEndsAfterItsEffectiveDate() {
        Instant from = Instant.now();
        assertViolates(() -> insert(F1, 500, "XOF", from, from, ADMIN, "ADMIN"), "fares_validity_ck");
        assertViolates(() -> insert(F1, 500, "XOF", from, from.minusSeconds(60), ADMIN, "ADMIN"), "fares_validity_ck");
    }

    @Test
    void authorIsAnAdministratorOrTheSystemWithoutAccount() {
        Instant from = Instant.now();
        assertViolates(
                () -> insert(F1, 500, "XOF", from, from.plusSeconds(1), ADMIN, "OPERATOR"), "fares_created_by_role_ck");
        assertViolates(
                () -> insert(F1, 500, "XOF", from, from.plusSeconds(1), ADMIN, "SYSTEM"), "fares_system_author_ck");
        insert(F1, 500, "XOF", from, from.plusSeconds(1), null, "SYSTEM");
        insert(F2, 500, "XOF", from, from.plusSeconds(1), ADMIN, "ADMIN");
    }

    @Test
    void identifierHasNoDatabaseDefault() {
        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO fidju.fares"
                                + " (price_xof, currency, effective_from, effective_until, created_by_role)"
                                + " VALUES (500, 'XOF', now(), now() + interval '1 second', 'SYSTEM')"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    // ---------------------------------------------------------------- outils

    private void insert(
            UUID id, long price, String currency, Instant from, Instant until, UUID userId, String role) {
        jdbc.update(
                "INSERT INTO fidju.fares"
                        + " (id, price_xof, currency, effective_from, effective_until, created_by_user_id,"
                        + " created_by_role)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?)",
                id,
                price,
                currency,
                Timestamp.from(from),
                until == null ? null : Timestamp.from(until),
                userId,
                role);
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
