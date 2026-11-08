package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Journal des consultations de {@code getUser} (L1-ACC-02 ; ADR 0041, point 7 ; migration V28), sur la vraie base
 * PostgreSQL (Testcontainers), sous le rôle d'exécution {@code fidju_app}, avec les contrôles réels de la sécurité : une
 * ligne par réponse {@code 200} ; aucune ligne pour {@code 401}, {@code 403} ou {@code 404} ; contenu limité aux
 * identifiants ; échec d'écriture rendu en erreur serveur, sans compte ; droits de {@code fidju_app} (SELECT et INSERT
 * seuls, aucune purge) ; pas de clé étrangère vers {@code users}.
 *
 * <p>Sur un vrai port HTTP, pour que l'échec d'écriture soit rendu par le conteneur de servlets comme en recette ; les
 * autres requêtes passent par MockMvc. {@code fidju_app} ne pouvant pas supprimer de ligne du journal, les tables sont
 * vidées sous le rôle propriétaire {@code fidju_migration}.
 *
 * <p><strong>Données de test fictives</strong> : numéro, courriel, noms, matricule et permis inventés, qui ne désignent
 * personne.
 */
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class StaffUserAccessTraceIntegrationTests {

    private static final String USERS = "/api/v1/admin/users";
    private static final String PHONE = "+221770000881";
    private static final String EMAIL = "compte.fictif.t8@fidju.test";
    private static final String FIRST_NAME = "PrenomFictifT8";
    private static final String LAST_NAME = "NomFictifT8";
    private static final String EMPLOYEE_NUMBER = "FDJ-T881";
    private static final String LICENSE = "ZG-PERMIS-T881";
    private static final List<String> PERSONAL_VALUES =
            List.of(PHONE, EMAIL, FIRST_NAME, LAST_NAME, EMPLOYEE_NUMBER, LICENSE);

    @Autowired
    private MockMvc mvc;

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbc;

    private JdbcTemplate owner;
    private UUID account;

    @BeforeEach
    void oneDriverAccount() {
        owner = new JdbcTemplate(new DriverManagerDataSource(
                TestDatabase.container().getJdbcUrl(), TestDatabase.MIGRATION_USER, TestDatabase.MIGRATION_PASSWORD));
        emptyTables();
        TestTablets.ensureRoleTablet(jdbc);
        account = UUID.randomUUID();
        Timestamp at = Timestamp.from(Instant.parse("2026-11-01T08:00:00Z"));
        jdbc.update("INSERT INTO fidju.users (id, phone_number, email, first_name, last_name, language, roles, enabled,"
                        + " created_at, created_by_id, updated_at, updated_by_id)"
                        + " VALUES (?, ?, ?, ?, ?, 'fr', ARRAY['DRIVER']::varchar(20)[], true, ?, ?, ?, ?)",
                account, PHONE, EMAIL, FIRST_NAME, LAST_NAME, at, account, at, account);
        jdbc.update("INSERT INTO fidju.user_driver_profiles (user_id, employee_number, license_number) VALUES (?, ?, ?)",
                account, EMPLOYEE_NUMBER, LICENSE);
    }

    @AfterEach
    void leaveNoTraceNorAccount() {
        emptyTables();
    }

    private void emptyTables() {
        owner.update("DELETE FROM fidju.staff_user_access_traces");
        jdbc.update("DELETE FROM fidju.user_driver_profiles");
        jdbc.update("DELETE FROM fidju.users");
    }

    // ---------------------------------------------------------------- une ligne par réponse 200

    /**
     * Chaque compte rendu écrit sa ligne : compte consulté, appelant ({@code sub}), heure du cœur. Aucun regroupement :
     * le même compte relu en écrit une autre. Aucune valeur consultée dans les journaux applicatifs.
     */
    @Test
    void eachServedAccountWritesOneLine(CapturedOutput output) throws Exception {
        UUID admin = UUID.randomUUID();
        UUID otherAdmin = UUID.randomUUID();
        Instant before = Instant.now().minusSeconds(1);

        asAdmin(admin, USERS + "/" + account)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.phoneNumber").value(PHONE))
                .andExpect(jsonPath("$.driverProfile.licenseNumber").value(LICENSE));
        assertThat(traces()).hasSize(1);
        asAdmin(admin, USERS + "/" + account).andExpect(status().isOk());
        asAdmin(otherAdmin, USERS + "/" + account).andExpect(status().isOk());
        Instant after = Instant.now().plusSeconds(1);

        List<Map<String, Object>> rows = traces();
        assertThat(rows).hasSize(3);
        assertThat(rows).allSatisfy(row -> {
            assertThat(row.get("user_id")).isEqualTo(account);
            assertThat(((Timestamp) row.get("accessed_at")).toInstant()).isBetween(before, after);
        });
        assertThat(rows)
                .extracting(row -> row.get("accessed_by_user_id"))
                .containsExactlyInAnyOrder(admin, admin, otherAdmin);
        PERSONAL_VALUES.forEach(value -> assertThat(output.getAll()).doesNotContain(value));
    }

    // ---------------------------------------------------------------- aucune ligne pour une requête refusée

    /** Rôles hors des {@code x-roles} ({@code ADMIN} seul) : {@code 403} sur un compte existant, aucune ligne. */
    @ParameterizedTest
    @ValueSource(strings = {"PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "TABLET"})
    void aForbiddenRequestWritesNoLine(String role) throws Exception {
        mvc.perform(get(USERS + "/" + account).header(HttpHeaders.AUTHORIZATION, bearer(role, UUID.randomUUID())))
                .andExpect(status().isForbidden());

        assertThat(traces()).isEmpty();
    }

    /** {@code 401} et {@code 404} (compte inconnu, passager seul, identifiant illisible) : aucune ligne. */
    @Test
    void unauthenticatedOrUnknownRequestsWriteNoLine() throws Exception {
        UUID passenger = UUID.randomUUID();
        Timestamp at = Timestamp.from(Instant.parse("2026-11-01T08:00:00Z"));
        jdbc.update("INSERT INTO fidju.users (id, phone_number, first_name, last_name, roles, enabled, created_at,"
                        + " created_by_id, updated_at, updated_by_id)"
                        + " VALUES (?, '+221770000882', 'Passager', 'Fictif', ARRAY['PASSENGER']::varchar(20)[], true,"
                        + " ?, ?, ?, ?)",
                passenger, at, passenger, at, passenger);

        mvc.perform(get(USERS + "/" + account)).andExpect(status().isUnauthorized());
        asAdmin(UUID.randomUUID(), USERS + "/" + UUID.randomUUID()).andExpect(status().isNotFound());
        asAdmin(UUID.randomUUID(), USERS + "/" + passenger).andExpect(status().isNotFound());
        asAdmin(UUID.randomUUID(), USERS + "/pas-un-uuid").andExpect(status().isNotFound());

        assertThat(traces()).isEmpty();
    }

    // ---------------------------------------------------------------- contenu limité aux identifiants

    /**
     * La table n'a que l'identifiant de la ligne (UUID v7 du cœur), le compte consulté, l'appelant et l'heure ; la ligne
     * écrite ne contient aucune des valeurs consultées.
     */
    @Test
    void aLineHoldsTheIdentifiersOnly() throws Exception {
        UUID admin = UUID.randomUUID();
        asAdmin(admin, USERS + "/" + account).andExpect(status().isOk());

        assertThat(jdbc.queryForList(
                        "SELECT column_name FROM information_schema.columns WHERE table_schema = 'fidju'"
                                + " AND table_name = 'staff_user_access_traces'",
                        String.class))
                .containsExactlyInAnyOrder("id", "user_id", "accessed_by_user_id", "accessed_at");
        assertThat(jdbc.queryForObject("SELECT id FROM fidju.staff_user_access_traces", UUID.class).version())
                .isEqualTo(7);
        List<String> lines =
                jdbc.queryForList("SELECT row_to_json(t)::text FROM fidju.staff_user_access_traces t", String.class);
        assertThat(lines).hasSize(1).allSatisfy(line -> {
            assertThat(line).contains(account.toString()).contains(admin.toString());
            PERSONAL_VALUES.forEach(value -> assertThat(line).doesNotContain(value));
        });
    }

    // ---------------------------------------------------------------- échec d'écriture

    /**
     * Écriture de la ligne refusée par la base (droit {@code INSERT} retiré à {@code fidju_app} le temps du test) : la
     * lecture échoue en erreur serveur, sans aucune valeur du compte dans la réponse, et aucune ligne n'est écrite.
     */
    @Test
    void aTraceWriteFailureFailsTheReadWithoutTheAccount(CapturedOutput output) {
        owner.execute("REVOKE INSERT ON TABLE fidju.staff_user_access_traces FROM fidju_app");
        ResponseEntity<String> response;
        try {
            response = http.exchange(
                    USERS + "/" + account,
                    HttpMethod.GET,
                    new HttpEntity<>(headers(bearer("ADMIN", UUID.randomUUID()))),
                    String.class);
        } finally {
            owner.execute("GRANT INSERT ON TABLE fidju.staff_user_access_traces TO fidju_app");
        }

        assertThat(response.getStatusCode().is5xxServerError()).as("statut %s", response.getStatusCode()).isTrue();
        String body = String.valueOf(response.getBody());
        PERSONAL_VALUES.forEach(value -> assertThat(body).doesNotContain(value));
        assertThat(body).doesNotContain("driverProfile").doesNotContain("phoneNumber");
        assertThat(traces()).isEmpty();
        PERSONAL_VALUES.forEach(value -> assertThat(output.getAll()).doesNotContain(value));

        // Droit rendu : la lecture suivante est servie et journalisée.
        assertThat(http.exchange(
                                USERS + "/" + account,
                                HttpMethod.GET,
                                new HttpEntity<>(headers(bearer("ADMIN", UUID.randomUUID()))),
                                String.class)
                        .getStatusCode()
                        .value())
                .isEqualTo(200);
        assertThat(traces()).hasSize(1);
    }

    // ---------------------------------------------------------------- schéma et droits

    /** {@code fidju_app} : SELECT et INSERT seuls ; ni UPDATE (même de colonne), ni DELETE, ni TRUNCATE (aucune purge). */
    @Test
    void theAppRoleCanOnlyReadAndAppend() {
        for (String kept : new String[] {"SELECT", "INSERT"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.staff_user_access_traces', ?)", Boolean.class, kept))
                    .as(kept)
                    .isTrue();
        }
        for (String revoked : new String[] {"UPDATE", "DELETE", "TRUNCATE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.staff_user_access_traces', ?)", Boolean.class, revoked))
                    .as(revoked)
                    .isFalse();
        }
        assertThat(jdbc.queryForObject(
                        "SELECT has_any_column_privilege('fidju.staff_user_access_traces', 'UPDATE')", Boolean.class))
                .isFalse();
    }

    /**
     * Aucune clé étrangère : la ligne d'une consultation survit au compte consulté (et à celui de l'auteur) ; la table
     * appartient à {@code fidju_migration} ; aucune durée de conservation n'est fixée (commentaire de la table).
     */
    @Test
    void theTraceOutlivesTheAccountAndHasNoRetention() throws Exception {
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM information_schema.table_constraints WHERE table_schema = 'fidju'"
                                + " AND table_name = 'staff_user_access_traces' AND constraint_type = 'FOREIGN KEY'",
                        Integer.class))
                .isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT tableowner FROM pg_tables WHERE schemaname = 'fidju'"
                                + " AND tablename = 'staff_user_access_traces'",
                        String.class))
                .isEqualTo(TestDatabase.MIGRATION_USER);
        assertThat(jdbc.queryForObject(
                        "SELECT obj_description('fidju.staff_user_access_traces'::regclass, 'pg_class')",
                        String.class))
                .contains("non fixée")
                .contains("aucune purge");

        asAdmin(UUID.randomUUID(), USERS + "/" + account).andExpect(status().isOk());
        jdbc.update("DELETE FROM fidju.user_driver_profiles");
        jdbc.update("DELETE FROM fidju.users");

        assertThat(traces()).extracting(row -> row.get("user_id")).containsExactly(account);
    }

    // ---------------------------------------------------------------- outils

    private ResultActions asAdmin(UUID subject, String path) throws Exception {
        return mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, bearer("ADMIN", subject)));
    }

    private static String bearer(String role, UUID subject) {
        return TestTokens.tokenFor(role).subject(subject.toString()).bearer();
    }

    private static HttpHeaders headers(String authorization) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.AUTHORIZATION, authorization);
        return headers;
    }

    private List<Map<String, Object>> traces() {
        return jdbc.queryForList("SELECT user_id, accessed_by_user_id, accessed_at"
                + " FROM fidju.staff_user_access_traces ORDER BY accessed_at, id");
    }
}
