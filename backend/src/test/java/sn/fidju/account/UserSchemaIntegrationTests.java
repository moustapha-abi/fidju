package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import sn.fidju.TestDatabaseConfiguration;

/**
 * Migrations V17 et V54 sur la vraie base PostgreSQL (Testcontainers), sous le rôle d'exécution {@code fidju_app} : tables de
 * l'annuaire, contraintes, et journal d'audit Keycloak en ajout seul ({@code afterMigrate.sql}).
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class UserSchemaIntegrationTests {

    private static final String PERMISSION_DENIED = "permission denied";

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    @AfterEach
    void deleteAll() {
        jdbc.update("DELETE FROM fidju.keycloak_admin_calls");
        jdbc.update("DELETE FROM fidju.user_driver_profiles");
        jdbc.update("DELETE FROM fidju.users");
    }

    @Test
    void tablesBelongToTheMigrationRoleWithoutDefaultValues() {
        assertThat(jdbc.queryForObject("SELECT current_user", String.class)).isEqualTo("fidju_app");
        assertThat(jdbc.queryForList(
                        "SELECT tableowner FROM pg_tables WHERE schemaname = 'fidju' AND tablename IN ('users',"
                                + " 'user_driver_profiles', 'keycloak_admin_calls', 'account_idempotent_requests')",
                        String.class))
                .containsOnly("fidju_migration")
                .hasSize(4);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM information_schema.columns WHERE table_schema = 'fidju' AND table_name IN"
                                + " ('users', 'user_driver_profiles', 'keycloak_admin_calls',"
                                + " 'account_idempotent_requests') AND column_default IS NOT NULL",
                        Integer.class))
                .isZero();
    }

    @Test
    void theEmployeeNumberIsUniqueWhateverItsCase() {
        UUID first = insertUser("+221770000301", "{DRIVER}");
        UUID second = insertUser("+221770000302", "{DRIVER}");
        jdbc.update("INSERT INTO fidju.user_driver_profiles VALUES (?, 'FDJ-0301', 'P-1')", first);

        assertThatThrownBy(() ->
                        jdbc.update("INSERT INTO fidju.user_driver_profiles VALUES (?, 'fdj-0301', 'P-2')", second))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void rolesArePassengerOrStaffRolesAndThePhoneNumberIsUnique() {
        insertUser("+221770000303", "{OPERATOR,SUPPORT}");

        assertThatThrownBy(() -> insertUser("+221770000303", "{ADMIN}"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insertUser("+221770000304", "{TABLET}"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insertUser("+221770000305", "{}"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insertUser("770000306", "{ADMIN}"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    /** V54 : un compte passager seul peut n'avoir ni prénom ni nom (l'un des deux ou les deux) ; le personnel garde les deux. */
    @Test
    void onlyAPassengerMayHaveNoNameAndAnyNamePresentIsNotBlank() {
        insertNamed("+221770000311", null, null, "{PASSENGER}");
        insertNamed("+221770000312", "Seul", null, "{PASSENGER}");
        insertNamed("+221770000313", null, "Seul", "{PASSENGER}");
        insertNamed("+221770000314", "Awa", "Diatta", "{DRIVER}");

        for (String roles : new String[] {"{DRIVER}", "{PASSENGER,DRIVER}", "{OPERATOR}", "{ADMIN,SUPPORT}"}) {
            assertThatThrownBy(() -> insertNamed("+221770000315", null, null, roles))
                    .as("sans nom, rôles %s", roles)
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> insertNamed("+221770000315", "Awa", null, roles))
                    .as("sans nom de famille, rôles %s", roles)
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
        assertThatThrownBy(() -> insertNamed("+221770000316", " ", "Diatta", "{DRIVER}"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insertNamed("+221770000317", "Awa", "", "{PASSENGER}"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insertNamed("+221770000318", "  ", null, "{PASSENGER}"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void theKeycloakAuditTrailIsAppendOnlyForTheAppRole() {
        jdbc.update("INSERT INTO fidju.keycloak_admin_calls (id, occurred_at, actor_id, action, target_user_id,"
                        + " roles, outcome, http_status) VALUES (?, now(), ?, 'ASSIGN_REALM_ROLES', ?,"
                        + " '{DRIVER}', 'SUCCEEDED', NULL)",
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());

        assertThatThrownBy(() -> jdbc.update("UPDATE fidju.keycloak_admin_calls SET outcome = 'FAILED'"))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining(PERMISSION_DENIED);
        assertThatThrownBy(() -> jdbc.execute("TRUNCATE fidju.keycloak_admin_calls"))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining(PERMISSION_DENIED);
        // Une création réussie a toujours un compte visé ; les rôles ne vont qu'avec une attribution.
        assertThatThrownBy(() -> jdbc.update("INSERT INTO fidju.keycloak_admin_calls (id, occurred_at, actor_id,"
                                + " action, outcome) VALUES (?, now(), ?, 'CREATE_USER', 'SUCCEEDED')",
                        UUID.randomUUID(), UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO fidju.keycloak_admin_calls (id, occurred_at, actor_id,"
                                + " action, target_user_id, roles, outcome) VALUES (?, now(), ?, 'DELETE_USER', ?,"
                                + " '{DRIVER}', 'SUCCEEDED')",
                        UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
        // Une recherche peut ne viser aucun compte (aucun trouvé, ou échec) ; une suppression, jamais.
        jdbc.update("INSERT INTO fidju.keycloak_admin_calls (id, occurred_at, actor_id, action, outcome)"
                        + " VALUES (?, now(), ?, 'FIND_USER', 'SUCCEEDED')",
                UUID.randomUUID(), UUID.randomUUID());
        assertThatThrownBy(() -> jdbc.update("INSERT INTO fidju.keycloak_admin_calls (id, occurred_at, actor_id,"
                                + " action, outcome) VALUES (?, now(), ?, 'DELETE_USER', 'FAILED')",
                        UUID.randomUUID(), UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private UUID insertNamed(String phone, String firstName, String lastName, String roles) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO fidju.users (id, phone_number, first_name, last_name, roles, enabled, created_at,"
                        + " created_by_id, updated_at, updated_by_id)"
                        + " VALUES (?, ?, ?, ?, CAST(? AS varchar(20)[]), true, now(), ?, now(), ?)",
                id, phone, firstName, lastName, roles, id, id);
        return id;
    }

    private UUID insertUser(String phone, String roles) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO fidju.users (id, phone_number, first_name, last_name, roles, enabled, created_at,"
                        + " created_by_id, updated_at, updated_by_id)"
                        + " VALUES (?, ?, 'Prénom', 'Nom', CAST(? AS varchar(20)[]), true, now(), ?, now(), ?)",
                id, phone, roles, id, id);
        return id;
    }
}
