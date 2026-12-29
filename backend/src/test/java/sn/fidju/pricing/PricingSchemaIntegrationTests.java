package sn.fidju.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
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
 * Migration V3 et contraintes de la table {@code fares}, éprouvées en SQL sous le rôle d'exécution {@code fidju_app},
 * sans passer par le service : la base refuse seule ce que le service refuse. L'historique est protégé deux fois
 * (C78) : droits de {@code fidju_app} réduits par {@code afterMigrate.sql}, et déclencheur
 * {@code fares_history_guard}, valable aussi pour le propriétaire de la table.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
public class PricingSchemaIntegrationTests {

    static final UUID INITIAL_FARE = UUID.fromString("01a15bc1-f400-7000-8000-000000000500");

    private static final UUID F1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000000f1");
    private static final UUID F2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000000f2");
    private static final UUID ADMIN = UUID.fromString("0190d0a0-0000-7000-8000-0000000000ad");

    private static final String GUARD = "fares_history_guard";
    private static final String PERMISSION_DENIED = "permission denied";

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void keepOnlyTheInitialFare() {
        resetToInitialFare();
    }

    /**
     * Remet la table dans l'état laissé par la migration : le tarif initial seul, en vigueur.
     *
     * <p>Ni {@code fidju_app} (droits) ni le propriétaire (déclencheur) ne peuvent supprimer une version ou rouvrir le
     * tarif initial. La remise à zéro se fait donc sous {@code fidju_migration}, propriétaire de la table, dans une seule
     * transaction qui désactive le déclencheur, remet les lignes en place et le réactive. {@code ALTER TABLE} est
     * transactionnel dans PostgreSQL et prend un verrou exclusif sur la table jusqu'à la validation : aucune autre
     * session ne voit la table sans déclencheur ; en cas d'échec, la transaction est annulée et le déclencheur reste
     * actif.
     */
    public static void resetToInitialFare() {
        try (Connection connection = DriverManager.getConnection(
                TestDatabase.container().getJdbcUrl(), TestDatabase.MIGRATION_USER, TestDatabase.MIGRATION_PASSWORD)) {
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                // Les estimations référencent une version du tarif (price_estimates_fare_fk, V8).
                statement.execute("DELETE FROM fidju.price_estimates");
                statement.execute("ALTER TABLE fidju.fares DISABLE TRIGGER " + GUARD);
                statement.execute("DELETE FROM fidju.fares WHERE id <> '" + INITIAL_FARE + "'");
                statement.execute("UPDATE fidju.fares SET effective_until = NULL WHERE id = '" + INITIAL_FARE + "'");
                statement.execute("ALTER TABLE fidju.fares ENABLE TRIGGER " + GUARD);
                connection.commit();
            } catch (SQLException e) {
                connection.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Remise à zéro de fidju.fares impossible", e);
        }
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
    void appRoleCanReadInsertAndCloseFaresButNotChangeTheSchema() {
        assertThat(jdbc.queryForObject("SELECT current_user", String.class)).isEqualTo("fidju_app");
        assertFaresPrivileges();
        assertThatThrownBy(() -> jdbc.execute("ALTER TABLE fidju.fares ADD COLUMN intrus integer"))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.execute("DROP INDEX fidju.fares_current_uk"))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.execute("ALTER TABLE fidju.fares DISABLE TRIGGER " + GUARD))
                .isInstanceOf(DataAccessException.class);
    }

    /** Le déploiement rejoue roles-coeur.sh, qui redonne UPDATE et DELETE ; le démarrage du cœur les retire (C78). */
    @Test
    void faresPrivilegesAreReducedAgainAfterEachDeployment() {
        TestDatabase.replayRolesScript();
        assertThat(jdbc.queryForObject("SELECT has_table_privilege('fidju.fares', 'DELETE')", Boolean.class))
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

        assertFaresPrivileges();
    }

    /** Fonction du déclencheur dans le schéma fidju, chemin de recherche figé, déclencheurs actifs. */
    @Test
    void historyGuardIsAFidjuFunctionWithAFixedSearchPath() {
        assertThat(jdbc.queryForObject(
                        "SELECT array_to_string(p.proconfig, ';') FROM pg_proc p"
                                + " JOIN pg_namespace n ON n.oid = p.pronamespace"
                                + " WHERE n.nspname = 'fidju' AND p.proname = ?",
                        String.class,
                        GUARD))
                .isEqualTo("search_path=pg_catalog, pg_temp");
        assertThat(jdbc.queryForList(
                        "SELECT tgname FROM pg_trigger WHERE tgrelid = 'fidju.fares'::regclass"
                                + " AND NOT tgisinternal AND tgenabled = 'O' ORDER BY tgname",
                        String.class))
                .containsExactly(GUARD, "fares_history_no_truncate");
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

    // ---------------------------------------------------------------- historique protégé (C78)

    @Test
    void aVersionInForceCanBeLockedAndClosedByTheAppRole() {
        assertThat(jdbc.queryForList(
                        "SELECT id FROM fidju.fares WHERE effective_until IS NULL FOR UPDATE", UUID.class))
                .containsExactly(INITIAL_FARE);

        Instant until = Instant.now().plusSeconds(1).truncatedTo(ChronoUnit.MILLIS);
        assertThat(jdbc.update(
                        "UPDATE fidju.fares SET effective_until = ? WHERE id = ?", Timestamp.from(until), INITIAL_FARE))
                .isEqualTo(1);

        assertThat(jdbc.queryForObject(
                        "SELECT effective_until FROM fidju.fares WHERE id = ?", Timestamp.class, INITIAL_FARE))
                .isEqualTo(Timestamp.from(until));
    }

    @Test
    void aVersionCannotBeDeleted() {
        assertDenied(() -> jdbc.update("DELETE FROM fidju.fares WHERE id = ?", INITIAL_FARE));
        assertDenied(() -> jdbc.execute("TRUNCATE fidju.fares"));
        // Le propriétaire de la table a le droit de supprimer, le déclencheur l'en empêche.
        assertGuarded(() -> asMigrationRole().update("DELETE FROM fidju.fares WHERE id = ?", INITIAL_FARE));
        // TRUNCATE de fares seule est déjà refusé par la clé étrangère des estimations (price_estimates_fare_fk, V8) ;
        // avec la table qui la référence, le déclencheur refuse à son tour.
        assertGuarded(() -> asMigrationRole().execute("TRUNCATE fidju.fares, fidju.price_estimates"));
        assertOnlyTheInitialFareInForce();
    }

    @Test
    void thePriceDateOrAuthorOfAVersionCannotBeRewritten() {
        assertDenied(() -> jdbc.update("UPDATE fidju.fares SET price_xof = 600 WHERE id = ?", INITIAL_FARE));
        assertDenied(() -> jdbc.update(
                "UPDATE fidju.fares SET effective_from = effective_from - interval '1 day' WHERE id = ?",
                INITIAL_FARE));
        assertDenied(() -> jdbc.update(
                "UPDATE fidju.fares SET created_by_role = 'ADMIN', created_by_user_id = ? WHERE id = ?",
                ADMIN,
                INITIAL_FARE));
        assertGuarded(() -> asMigrationRole().update(
                "UPDATE fidju.fares SET price_xof = 600 WHERE id = ?", INITIAL_FARE));
        assertGuarded(() -> asMigrationRole().update(
                "UPDATE fidju.fares SET price_xof = 600, effective_until = now() + interval '1 second'"
                        + " WHERE id = ?",
                INITIAL_FARE));
        assertOnlyTheInitialFareInForce();
        assertThat(jdbc.queryForObject("SELECT price_xof FROM fidju.fares", Long.class)).isEqualTo(500L);
    }

    @Test
    void aClosedVersionCannotBeReopenedNorClosedAgain() {
        Instant until = Instant.now().plusSeconds(1).truncatedTo(ChronoUnit.MILLIS);
        jdbc.update("UPDATE fidju.fares SET effective_until = ? WHERE id = ?", Timestamp.from(until), INITIAL_FARE);

        assertGuarded(() -> jdbc.update("UPDATE fidju.fares SET effective_until = NULL WHERE id = ?", INITIAL_FARE));
        assertGuarded(() -> jdbc.update(
                "UPDATE fidju.fares SET effective_until = ? WHERE id = ?",
                Timestamp.from(until.plusSeconds(60)),
                INITIAL_FARE));
        // Même une écriture de la même valeur est refusée : une version close ne s'écrit plus.
        assertGuarded(() -> jdbc.update(
                "UPDATE fidju.fares SET effective_until = effective_until WHERE id = ?", INITIAL_FARE));
        assertGuarded(() -> asMigrationRole().update(
                "UPDATE fidju.fares SET effective_until = NULL WHERE id = ?", INITIAL_FARE));

        assertThat(jdbc.queryForObject(
                        "SELECT effective_until FROM fidju.fares WHERE id = ?", Timestamp.class, INITIAL_FARE))
                .isEqualTo(Timestamp.from(until));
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
    void authorIsAnIdentifiedAdministratorOrTheSystemWithoutAccount() {
        Instant from = Instant.now();
        assertViolates(
                () -> insert(F1, 500, "XOF", from, from.plusSeconds(1), ADMIN, "OPERATOR"), "fares_created_by_role_ck");
        assertViolates(
                () -> insert(F1, 500, "XOF", from, from.plusSeconds(1), ADMIN, "SYSTEM"), "fares_system_author_ck");
        // Constat C79 : une modification par un administrateur porte toujours son compte.
        assertViolates(
                () -> insert(F1, 500, "XOF", from, from.plusSeconds(1), null, "ADMIN"), "fares_admin_author_ck");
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

    /** SELECT et INSERT ; UPDATE de la seule fin de validité ; ni DELETE, ni TRUNCATE (C78). */
    private void assertFaresPrivileges() {
        for (String privilege : new String[] {"SELECT", "INSERT"}) {
            assertThat(jdbc.queryForObject("SELECT has_table_privilege('fidju.fares', ?)", Boolean.class, privilege))
                    .as("%s sur fidju.fares", privilege)
                    .isTrue();
        }
        for (String privilege : new String[] {"UPDATE", "DELETE", "TRUNCATE", "REFERENCES", "TRIGGER"}) {
            assertThat(jdbc.queryForObject("SELECT has_table_privilege('fidju.fares', ?)", Boolean.class, privilege))
                    .as("%s sur fidju.fares", privilege)
                    .isFalse();
        }
        for (String column : new String[] {
            "id", "price_xof", "currency", "effective_from", "effective_until", "created_by_user_id", "created_by_role"
        }) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_column_privilege('fidju.fares', ?, 'UPDATE')", Boolean.class, column))
                    .as("UPDATE sur fidju.fares.%s", column)
                    .isEqualTo(column.equals("effective_until"));
        }
    }

    private void assertOnlyTheInitialFareInForce() {
        assertThat(jdbc.queryForList("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class))
                .containsExactly(INITIAL_FARE);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.fares", Integer.class)).isEqualTo(1);
    }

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

    /** Refus par les droits du rôle d'exécution. */
    private static void assertDenied(Runnable statement) {
        assertThatThrownBy(statement::run)
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining(PERMISSION_DENIED);
    }

    /** Refus par le déclencheur fares_history_guard (code 23000, violation d'intégrité). */
    private static void assertGuarded(Runnable statement) {
        assertThatThrownBy(statement::run)
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .isInstanceOf(SQLException.class)
                .hasMessageContaining(GUARD)
                .extracting(cause -> ((SQLException) cause).getSQLState())
                .isEqualTo("23000");
    }

    private static void assertViolates(Runnable statement, String constraint) {
        assertThatThrownBy(statement::run)
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(constraint);
    }
}
