package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.shared.PhoneNumber;

/**
 * Nom d'utilisateur Keycloak opaque du passager (L1-ACC-01, partie 3, ADR 0086 ; migration V55) sur la vraie base,
 * sous le rôle d'exécution {@code fidju_app} : nom tiré au hasard et sans lien avec le numéro, retenu dans une
 * transaction validée à part, relu à la reprise, supprimé avec la transaction de l'appelante ; contraintes et droits de la
 * table.
 *
 * <p><strong>Données de test fictives</strong> : numéros inventés, de la forme {@code +2217700016xx}.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class PassengerUsernamesIntegrationTests {

    private static final PhoneNumber PHONE = PhoneNumber.of("+221770001601");
    private static final PhoneNumber OTHER_PHONE = PhoneNumber.of("+221770001602");

    @Autowired
    private PassengerUsernames usernames;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    @AfterEach
    void emptyTable() {
        jdbc.update("DELETE FROM fidju.passenger_keycloak_usernames");
    }

    /** Un UUID v4 : 122 bits aléatoires, aucun chiffre du numéro, et un autre nom pour un autre numéro. */
    @Test
    void theNameIsRandomAndHasNoLinkWithTheNumber() {
        String name = usernames.reserve(PHONE);
        String other = usernames.reserve(OTHER_PHONE);

        assertThat(UUID.fromString(name).version()).isEqualTo(4);
        assertThat(UUID.fromString(name).variant()).isEqualTo(2);
        assertThat(name).isEqualTo(name.toLowerCase()).doesNotContain("221770001601", "770001601");
        assertThat(other).isNotEqualTo(name);
    }

    /** Le nom n'est pas une fonction du numéro : le même numéro, réservé de nouveau après suppression, reçoit un autre nom. */
    @Test
    void theNameIsNotAFunctionOfTheNumber() {
        Set<String> names = new HashSet<>();
        for (int i = 0; i < 5; i++) {
            names.add(usernames.reserve(PHONE));
            usernames.release(PHONE);
        }

        assertThat(names).hasSize(5);
    }

    /** Relu à la reprise : le même numéro retrouve le même nom, une seule ligne. */
    @Test
    void theSameNumberGetsTheSameNameUntilItIsReleased() {
        String first = usernames.reserve(PHONE);

        assertThat(usernames.reserve(PHONE)).isEqualTo(first);
        assertThat(usernames.reserve(PHONE)).isEqualTo(first);
        assertThat(rows()).isEqualTo(1);
    }

    /** La réservation est validée avant le retour, même si la transaction de l'appelante est annulée ensuite. */
    @Test
    void theReservationSurvivesTheRollbackOfTheCallersTransaction() {
        TransactionTemplate caller = new TransactionTemplate(transactionManager);
        String[] reserved = new String[1];

        assertThatThrownBy(() -> caller.executeWithoutResult(status -> {
                    reserved[0] = usernames.reserve(PHONE);
                    throw new IllegalStateException("échec après la réservation");
                }))
                .isInstanceOf(IllegalStateException.class);

        assertThat(rows()).isEqualTo(1);
        assertThat(usernames.reserve(PHONE)).isEqualTo(reserved[0]);
    }

    /** La suppression suit la transaction de l'appelante : annulée avec elle, validée avec elle. */
    @Test
    void theReleaseFollowsTheCallersTransaction() {
        usernames.reserve(PHONE);
        TransactionTemplate caller = new TransactionTemplate(transactionManager);

        assertThatThrownBy(() -> caller.executeWithoutResult(status -> {
                    usernames.release(PHONE);
                    throw new IllegalStateException("échec avant la validation");
                }))
                .isInstanceOf(IllegalStateException.class);
        assertThat(rows()).as("suppression annulée avec la transaction").isEqualTo(1);

        caller.executeWithoutResult(status -> usernames.release(PHONE));
        assertThat(rows()).as("suppression validée avec la transaction").isZero();
    }

    /** Pendant la transaction de l'appelante, la réservation est déjà visible des autres connexions. */
    @Test
    void theReservationIsVisibleToOtherConnectionsBeforeTheCallerCommits() {
        TransactionTemplate caller = new TransactionTemplate(transactionManager);

        caller.executeWithoutResult(status -> {
            usernames.reserve(PHONE);
            assertThat(TestDatabase.owner().queryForObject(
                            "SELECT count(*) FROM fidju.passenger_keycloak_usernames WHERE phone_number = ?",
                            Long.class,
                            PHONE.value()))
                    .isEqualTo(1);
        });
    }

    @Test
    void theTableKeepsOneNamePerNumberAndOneNumberPerName() {
        UUID name = UUID.randomUUID();
        insert(PHONE.value(), name);

        assertViolates(() -> insert(PHONE.value(), UUID.randomUUID()), "passenger_keycloak_usernames_pk");
        assertViolates(() -> insert(OTHER_PHONE.value(), name), "passenger_keycloak_usernames_username_uk");
        assertViolates(() -> insert("+33000000000", UUID.randomUUID()), "passenger_keycloak_usernames_phone_number_ck");
    }

    /** Droits de {@code fidju_app} : le nom réservé ne se réécrit pas ; il s'écrit, se lit et se supprime. */
    @Test
    void theAppRoleCannotRewriteOrTruncateAReservation() {
        assertPrivileges();
    }

    /** Le déploiement rejoue roles-coeur.sh, qui redonne UPDATE sur toute la table ; le démarrage du cœur le retire. */
    @Test
    void theReducedPrivilegesAreRestoredAfterEachDeployment() {
        TestDatabase.replayRolesScript();
        assertThat(jdbc.queryForObject(
                        "SELECT has_table_privilege('fidju.passenger_keycloak_usernames', 'UPDATE')", Boolean.class))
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

        assertPrivileges();
    }

    private void assertPrivileges() {
        for (String privilege : new String[] {"SELECT", "INSERT", "DELETE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.passenger_keycloak_usernames', ?)",
                            Boolean.class,
                            privilege))
                    .as("%s sur fidju.passenger_keycloak_usernames", privilege)
                    .isTrue();
        }
        for (String privilege : new String[] {"UPDATE", "TRUNCATE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.passenger_keycloak_usernames', ?)",
                            Boolean.class,
                            privilege))
                    .as("%s sur fidju.passenger_keycloak_usernames", privilege)
                    .isFalse();
        }
        insert(PHONE.value(), UUID.randomUUID());
        assertThatThrownBy(() -> jdbc.update("UPDATE fidju.passenger_keycloak_usernames SET username = ?",
                        UUID.randomUUID()))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining("permission denied");
        assertThatThrownBy(() -> jdbc.execute("TRUNCATE fidju.passenger_keycloak_usernames"))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining("permission denied");
        assertThat(jdbc.update("DELETE FROM fidju.passenger_keycloak_usernames")).isEqualTo(1);
    }

    private void insert(String phone, UUID name) {
        jdbc.update(
                "INSERT INTO fidju.passenger_keycloak_usernames (phone_number, username, reserved_at)"
                        + " VALUES (?, ?, now())",
                phone,
                name);
    }

    private long rows() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.passenger_keycloak_usernames", Long.class);
    }

    private static void assertViolates(Runnable statement, String constraint) {
        assertThatThrownBy(statement::run)
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(constraint);
    }
}
