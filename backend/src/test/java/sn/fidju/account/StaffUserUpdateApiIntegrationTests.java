package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.sql.Timestamp;
import java.time.Duration;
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
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Modification d'un compte (L1-ACC-02, {@code updateUser}, {@code PATCH /api/v1/admin/users/{userId}}) de bout en bout
 * dans le cœur : jetons signés localement et contrôles réels de la sécurité, contrôleur, idempotence, service, journal
 * d'audit Keycloak, journal des modifications (V30) et vraie base PostgreSQL (Testcontainers). Keycloak est simulé par
 * {@link ScriptedKeycloakAdmin}. {@code fidju_app} ne pouvant pas supprimer de ligne du journal des modifications, il
 * est vidé sous le rôle propriétaire {@code fidju_migration}.
 *
 * <p><strong>Données de test fictives</strong> : numéros, courriels, noms, matricules et permis inventés.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({
    TestJwtDecoderConfiguration.class,
    TestDatabaseConfiguration.class,
    StaffUserUpdateApiIntegrationTests.KeycloakAndClock.class
})
@ExtendWith(OutputCaptureExtension.class)
class StaffUserUpdateApiIntegrationTests {

    private static final String USERS = "/api/v1/admin/users";
    private static final String KEY = "Idempotency-Key";
    private static final Instant START = Instant.parse("2026-11-10T06:00:00.123Z");

    private static final String DRIVER_BODY = """
            {"phoneNumber":"+221770000401","email":"chauffeur.u4@fidju.test","firstName":"PrenomU4",
             "lastName":"NomU4","language":"fr","roles":["DRIVER"],
             "driverProfile":{"employeeNumber":"FDJ-U401","licenseNumber":"ZG-PERMIS-U401"}}""";
    private static final String OPERATOR_BODY = """
            {"phoneNumber":"+221770000402","email":"operateur.u4@fidju.test","firstName":"AutreU4",
             "lastName":"FictiveU4","roles":["OPERATOR"]}""";
    private static final String OTHER_DRIVER_BODY = """
            {"phoneNumber":"+221770000403","firstName":"TroisiemeU4","lastName":"FictifU4","roles":["DRIVER"],
             "driverProfile":{"employeeNumber":"FDJ-U403","licenseNumber":"ZG-PERMIS-U403"}}""";

    @TestConfiguration(proxyBeanMethods = false)
    static class KeycloakAndClock {

        private final MutableClock clock = new MutableClock(START);

        @Bean
        @Primary
        ScriptedKeycloakAdmin scriptedKeycloakAdmin() {
            return new ScriptedKeycloakAdmin(clock);
        }

        @Bean
        @Primary
        MutableClock updateTestClock() {
            return clock;
        }
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ScriptedKeycloakAdmin keycloak;

    @Autowired
    private MutableClock clock;

    private JdbcTemplate owner;
    private UUID admin;

    @BeforeEach
    void emptyTables() {
        owner = new JdbcTemplate(new DriverManagerDataSource(
                TestDatabase.container().getJdbcUrl(), TestDatabase.MIGRATION_USER, TestDatabase.MIGRATION_PASSWORD));
        deleteAll();
        keycloak.reset();
        clock.set(START);
        admin = UUID.randomUUID();
        TestTablets.ensureRoleTablet(jdbc);
    }

    @AfterEach
    void cleanUp() {
        deleteAll();
        keycloak.reset();
    }

    private void deleteAll() {
        owner.update("DELETE FROM fidju.staff_user_changes");
        jdbc.update("DELETE FROM fidju.keycloak_admin_calls");
        jdbc.update("DELETE FROM fidju.account_idempotent_requests");
        jdbc.update("DELETE FROM fidju.user_driver_profiles");
        jdbc.update("DELETE FROM fidju.users");
    }

    // ---------------------------------------------------------------- rôles (x-roles du contrat : ADMIN seul)

    /** Refusé au filtre, avant toute lecture du corps ou de la clé : rien n'est changé, appelé ni mémorisé. */
    @ParameterizedTest(name = "refusé à {0}")
    @ValueSource(strings = {"PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "TABLET"})
    void updateIsReservedToAdmin(String role) throws Exception {
        UUID driver = createdId(DRIVER_BODY);
        int callsBefore = auditTrail().size();
        for (String body : List.of("{\"firstName\":\"Pirate\",\"roles\":[\"ADMIN\"]}", "illisible")) {
            mvc.perform(patch(USERS + "/" + driver)
                            .header(HttpHeaders.AUTHORIZATION, bearer(role, UUID.randomUUID()))
                            .header(KEY, UUID.randomUUID().toString())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isForbidden())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }
        assertThat(firstName(driver)).isEqualTo("PrenomU4");
        assertThat(keycloak.rolesOf(driver)).containsExactly(Role.DRIVER);
        assertThat(keycloak.technicalRolesOf(driver)).isEmpty();
        assertThat(auditTrail()).hasSize(callsBefore);
        assertThat(changes()).isEmpty();
        assertThat(storedResponses()).isZero();
    }

    @Test
    void updateRequiresAToken() throws Exception {
        mvc.perform(patch(USERS + "/" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"firstName\":\"Nouveau\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    // ---------------------------------------------------------------- modification partielle

    /**
     * Seuls les champs présents changent : prénom modifié, courriel effacé ; numéro, nom, langue, rôles, profil
     * chauffeur, état et date de création gardés. Keycloak suit ; une ligne au journal des modifications, sans valeur.
     */
    @Test
    void onlyThePresentFieldsAreChanged(CapturedOutput output) throws Exception {
        UUID driver = createdId(DRIVER_BODY);
        Instant at = START.plus(Duration.ofMinutes(5));
        clock.set(at);

        asAdmin(patch(USERS + "/" + driver)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"firstName\":\"NouveauU4\",\"email\":null}"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andExpect(jsonPath("$.id").value(driver.toString()))
                .andExpect(jsonPath("$.firstName").value("NouveauU4"))
                .andExpect(jsonPath("$.email").doesNotExist())
                .andExpect(jsonPath("$.lastName").value("NomU4"))
                .andExpect(jsonPath("$.phoneNumber").value("+221770000401"))
                .andExpect(jsonPath("$.language").value("fr"))
                .andExpect(jsonPath("$.roles[0]").value("DRIVER"))
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.driverProfile.employeeNumber").value("FDJ-U401"))
                .andExpect(jsonPath("$.driverProfile.licenseNumber").value("ZG-PERMIS-U401"))
                .andExpect(jsonPath("$.createdAt").value("2026-11-10T06:00:00.123Z"));

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT first_name, last_name, email, phone_number, language, updated_at, updated_by_id, created_at"
                        + " FROM fidju.users WHERE id = ?", driver);
        assertThat(row.get("first_name")).isEqualTo("NouveauU4");
        assertThat(row.get("email")).isNull();
        assertThat(row.get("last_name")).isEqualTo("NomU4");
        assertThat(row.get("phone_number")).isEqualTo("+221770000401");
        assertThat(row.get("language")).isEqualTo("fr");
        assertThat(((Timestamp) row.get("updated_at")).toInstant()).isEqualTo(at);
        assertThat(row.get("updated_by_id")).isEqualTo(admin);
        assertThat(((Timestamp) row.get("created_at")).toInstant()).isEqualTo(START);
        // Keycloak : prénom changé, courriel effacé, nom d'utilisateur (matricule) gardé.
        assertThat(keycloak.identityOf(driver)).contains("NouveauU4|NomU4|null");
        assertThat(keycloak.usernameOf(driver)).contains("fdj-u401");
        // Journal des modifications : qui, quand, compte, noms des champs.
        assertThat(changes()).containsExactly(driver + "|" + admin + "|" + at + "|{email,firstName}");
        assertThat(auditTrail()).endsWith("UPDATE_USER|SUCCEEDED|" + driver + "|" + admin + "|" + at + "|null");
        // Journaux : identifiants et noms de champs seulement.
        assertThat(output.getAll())
                .contains("Compte " + driver + " modifié par " + admin)
                .doesNotContain("+221770000401", "chauffeur.u4@fidju.test", "NouveauU4", "PrenomU4", "NomU4",
                        "FDJ-U401", "ZG-PERMIS-U401");
    }

    /** Numéro de permis seul : rien n'est envoyé à Keycloak, qui ne le porte pas. */
    @Test
    void theLicenseNumberIsChangedWithoutCallingKeycloak() throws Exception {
        UUID driver = createdId(DRIVER_BODY);
        int callsBefore = auditTrail().size();

        asAdmin(patch(USERS + "/" + driver)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"driverProfile\":{\"employeeNumber\":\"FDJ-U401\",\"licenseNumber\":\"ZG-NEUF\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.driverProfile.licenseNumber").value("ZG-NEUF"));

        assertThat(jdbc.queryForObject(
                        "SELECT license_number FROM fidju.user_driver_profiles WHERE user_id = ?", String.class, driver))
                .isEqualTo("ZG-NEUF");
        assertThat(auditTrail()).hasSize(callsBefore);
        assertThat(changes()).singleElement().asString().endsWith("|{driverProfile.licenseNumber}");
    }

    // ---------------------------------------------------------------- matricule et unicité

    /** Le matricule est l'identifiant de connexion du chauffeur (ADR 0010) : il change aussi dans Keycloak. */
    @Test
    void changingTheEmployeeNumberChangesTheLoginInKeycloak() throws Exception {
        UUID driver = createdId(DRIVER_BODY);

        asAdmin(patch(USERS + "/" + driver)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"driverProfile\":{\"employeeNumber\":\"FDJ-U499\","
                                + "\"licenseNumber\":\"ZG-PERMIS-U401\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.driverProfile.employeeNumber").value("FDJ-U499"));

        assertThat(jdbc.queryForObject(
                        "SELECT employee_number FROM fidju.user_driver_profiles WHERE user_id = ?", String.class, driver))
                .isEqualTo("FDJ-U499");
        assertThat(keycloak.usernameOf(driver)).contains("fdj-u499");
        assertThat(changes()).singleElement().asString().endsWith("|{driverProfile.employeeNumber}");
    }

    /** Matricule d'un autre chauffeur, sans tenir compte de la casse : {@code 409}, rien n'est changé ni appelé. */
    @Test
    void anEmployeeNumberAlreadyTakenIsRefused() throws Exception {
        UUID driver = createdId(DRIVER_BODY);
        createdId(OTHER_DRIVER_BODY);
        int callsBefore = auditTrail().size();

        asAdmin(patch(USERS + "/" + driver)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"firstName\":\"NouveauU4\","
                                + "\"driverProfile\":{\"employeeNumber\":\"fdj-u403\",\"licenseNumber\":\"ZG-1\"}}"))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("EMPLOYEE_NUMBER_ALREADY_EXISTS"))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.instance").value(USERS + "/" + driver));

        assertThat(firstName(driver)).isEqualTo("PrenomU4");
        assertThat(keycloak.usernameOf(driver)).contains("fdj-u401");
        assertThat(auditTrail()).hasSize(callsBefore);
        assertThat(changes()).isEmpty();
    }

    /** Matricule pris dans Keycloak seul (compte hors de l'annuaire local) : même refus, rien n'est écrit. */
    @Test
    void anEmployeeNumberTakenInKeycloakOnlyIsRefused() throws Exception {
        UUID driver = createdId(DRIVER_BODY);
        keycloak.createUser(new KeycloakAdmin.NewKeycloakUser("FDJ-U477", "Hors", "Annuaire", null));

        asAdmin(patch(USERS + "/" + driver)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"driverProfile\":{\"employeeNumber\":\"FDJ-U477\","
                                + "\"licenseNumber\":\"ZG-PERMIS-U401\"}}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMPLOYEE_NUMBER_ALREADY_EXISTS"));

        assertThat(jdbc.queryForObject(
                        "SELECT employee_number FROM fidju.user_driver_profiles WHERE user_id = ?", String.class, driver))
                .isEqualTo("FDJ-U401");
        assertThat(auditTrail()).anyMatch(line -> line.startsWith("UPDATE_USER|FAILED|" + driver));
        assertThat(changes()).isEmpty();
    }

    @Test
    void aPhoneNumberOrAnEmailAlreadyTakenIsRefused() throws Exception {
        UUID driver = createdId(DRIVER_BODY);
        createdId(OPERATOR_BODY);

        for (String body : List.of("{\"phoneNumber\":\"+221770000402\"}", "{\"email\":\"OPERATEUR.u4@fidju.test\"}")) {
            asAdmin(patch(USERS + "/" + driver).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("USER_ALREADY_EXISTS"));
        }
        assertThat(jdbc.queryForMap("SELECT phone_number, email FROM fidju.users WHERE id = ?", driver))
                .containsEntry("phone_number", "+221770000401")
                .containsEntry("email", "chauffeur.u4@fidju.test");
        assertThat(changes()).isEmpty();
    }

    /** Ses propres valeurs, même dans une autre casse : pas un conflit. */
    @Test
    void theAccountsOwnValuesAreNotAConflict() throws Exception {
        UUID driver = createdId(DRIVER_BODY);

        asAdmin(patch(USERS + "/" + driver)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phoneNumber\":\"+221770000401\",\"email\":\"Chauffeur.U4@fidju.test\","
                                + "\"driverProfile\":{\"employeeNumber\":\"fdj-u401\","
                                + "\"licenseNumber\":\"ZG-PERMIS-U401\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("Chauffeur.U4@fidju.test"))
                .andExpect(jsonPath("$.driverProfile.employeeNumber").value("fdj-u401"));
        assertThat(changes()).singleElement().asString().endsWith("|{email,driverProfile.employeeNumber}");
    }

    /** Numéro d'un compte du back-office : son identifiant de connexion provisoire, changé aussi dans Keycloak. */
    @Test
    void thePhoneNumberOfABackOfficeAccountIsItsUsername() throws Exception {
        UUID operator = createdId(OPERATOR_BODY);

        asAdmin(patch(USERS + "/" + operator)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phoneNumber\":\"+221770000499\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.phoneNumber").value("+221770000499"));
        assertThat(keycloak.usernameOf(operator)).contains("+221770000499");
    }

    // ---------------------------------------------------------------- rôles

    /** Rôles remplacés : retrait puis ajout dans Keycloak, chaque appel au journal d'audit avec ses rôles. */
    @Test
    void theRolesAreReplacedInKeycloak() throws Exception {
        UUID operator = createdId(OPERATOR_BODY);
        Instant at = START.plus(Duration.ofMinutes(2));
        clock.set(at);

        asAdmin(patch(USERS + "/" + operator)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roles\":[\"SUPPORT\",\"FLEET_MANAGER\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roles.length()").value(2))
                .andExpect(jsonPath("$.roles[0]").value("FLEET_MANAGER"))
                .andExpect(jsonPath("$.roles[1]").value("SUPPORT"));

        assertThat(keycloak.rolesOf(operator)).containsExactlyInAnyOrder(Role.FLEET_MANAGER, Role.SUPPORT);
        assertThat(jdbc.queryForObject(
                        "SELECT array_to_string(roles, ',') FROM fidju.users WHERE id = ?", String.class, operator))
                .isEqualTo("FLEET_MANAGER,SUPPORT");
        assertThat(auditTrail()).endsWith(
                "REMOVE_REALM_ROLES|SUCCEEDED|" + operator + "|" + admin + "|" + at + "|{OPERATOR}",
                // Rôle du back-office ajouté : sessions révoquées avant l'ajout, puis après (session ouverte entre les
                // deux) ; le rôle n'est obtenu qu'à une nouvelle connexion avec double facteur (ADR 0020).
                "LOGOUT_USER|SUCCEEDED|" + operator + "|" + admin + "|" + at + "|null",
                "ASSIGN_REALM_ROLES|SUCCEEDED|" + operator + "|" + admin + "|" + at + "|{FLEET_MANAGER,SUPPORT}",
                "LOGOUT_USER|SUCCEEDED|" + operator + "|" + admin + "|" + at + "|null");
        assertThat(keycloak.logoutsOf(operator)).isEqualTo(2);
        // Liste filtrée par rôle : à jour.
        asAdmin(get(USERS + "?role=SUPPORT"))
                .andExpect(jsonPath("$.items[0].id").value(operator.toString()));
    }

    /** Rôle {@code DRIVER} ajouté sans profil chauffeur : {@code 422}, rien n'est changé. */
    @Test
    void addingTheDriverRoleWithoutProfileIsRefused() throws Exception {
        UUID operator = createdId(OPERATOR_BODY);

        asAdmin(patch(USERS + "/" + operator)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roles\":[\"OPERATOR\",\"DRIVER\"]}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("DRIVER_PROFILE_REQUIRED"));
        assertThat(keycloak.rolesOf(operator)).containsExactly(Role.OPERATOR);
    }

    /** Rôle {@code DRIVER} ajouté avec son profil : profil écrit, matricule pour identifiant de connexion. */
    @Test
    void addingTheDriverRoleWithAProfileMakesTheEmployeeNumberTheLogin() throws Exception {
        UUID operator = createdId(OPERATOR_BODY);

        asAdmin(patch(USERS + "/" + operator)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roles\":[\"OPERATOR\",\"DRIVER\"],"
                                + "\"driverProfile\":{\"employeeNumber\":\"FDJ-U402\",\"licenseNumber\":\"ZG-U402\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roles[0]").value("DRIVER"))
                .andExpect(jsonPath("$.driverProfile.employeeNumber").value("FDJ-U402"));

        assertThat(keycloak.rolesOf(operator)).containsExactlyInAnyOrder(Role.DRIVER, Role.OPERATOR);
        assertThat(keycloak.usernameOf(operator)).contains("fdj-u402");
        // DRIVER n'est pas un rôle du back-office : une seule révocation, après l'ajout (tout changement de rôles).
        assertThat(keycloak.logoutsOf(operator)).isEqualTo(1);
        assertThat(auditTrail()).endsWith(
                "ASSIGN_REALM_ROLES|SUCCEEDED|" + operator + "|" + admin + "|" + START + "|{DRIVER}",
                "LOGOUT_USER|SUCCEEDED|" + operator + "|" + admin + "|" + START + "|null");
        assertThat(changes()).singleElement().asString()
                .endsWith("|{roles,driverProfile.employeeNumber,driverProfile.licenseNumber}");
    }

    /**
     * Rôle {@code DRIVER} retiré : le contrat ne modifie que les champs présents, le profil chauffeur est gardé
     * (décision du product owner du 12 novembre 2026, option A). Le changement de rôles révoque les sessions.
     */
    @Test
    void removingTheDriverRoleKeepsTheDriverProfile() throws Exception {
        UUID driver = createdId(DRIVER_BODY);

        asAdmin(patch(USERS + "/" + driver)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roles\":[\"SUPPORT\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roles.length()").value(1))
                .andExpect(jsonPath("$.roles[0]").value("SUPPORT"))
                .andExpect(jsonPath("$.driverProfile.employeeNumber").value("FDJ-U401"));
        assertThat(keycloak.rolesOf(driver)).containsExactly(Role.SUPPORT);
        assertThat(keycloak.usernameOf(driver)).contains("fdj-u401");
        assertThat(keycloak.logoutsOf(driver)).isEqualTo(2);
    }

    /**
     * Sessions révoquées à tout changement de rôles (décision du product owner du 12 novembre 2026), jamais sans
     * changement de rôles : rien pour un changement d'identité ; rôle du back-office ajouté à un chauffeur (connecté
     * sur la tablette sans double facteur) : avant et après l'ajout ; retrait seul : une révocation après le retrait.
     */
    @Test
    void anyChangeOfRolesRevokesTheSessionsAndNothingElseDoes() throws Exception {
        UUID driver = createdId(DRIVER_BODY);

        asAdmin(patch(USERS + "/" + driver)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lastName\":\"ChangeU4\"}"))
                .andExpect(status().isOk());
        assertThat(keycloak.logoutsOf(driver)).isZero();

        asAdmin(patch(USERS + "/" + driver)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roles\":[\"DRIVER\"]}"))
                .andExpect(status().isOk());
        assertThat(keycloak.logoutsOf(driver)).isZero();

        asAdmin(patch(USERS + "/" + driver)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roles\":[\"DRIVER\",\"OPERATOR\"]}"))
                .andExpect(status().isOk());
        assertThat(keycloak.logoutsOf(driver)).isEqualTo(2);
        assertThat(auditTrail()).last().asString().startsWith("LOGOUT_USER|SUCCEEDED|" + driver + "|" + admin);

        // Retrait seul : retrait, puis une révocation.
        Instant at = START.plus(Duration.ofMinutes(4));
        clock.set(at);
        asAdmin(patch(USERS + "/" + driver)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roles\":[\"DRIVER\"]}"))
                .andExpect(status().isOk());
        assertThat(keycloak.rolesOf(driver)).containsExactly(Role.DRIVER);
        assertThat(keycloak.logoutsOf(driver)).isEqualTo(3);
        assertThat(auditTrail()).endsWith(
                "REMOVE_REALM_ROLES|SUCCEEDED|" + driver + "|" + admin + "|" + at + "|{OPERATOR}",
                "LOGOUT_USER|SUCCEEDED|" + driver + "|" + admin + "|" + at + "|null");
        assertThat(auditTrail()).filteredOn(line -> line.startsWith("LOGOUT_USER")).hasSize(3);
    }

    /**
     * Révocation en échec après un retrait seul : erreur serveur, rien d'écrit dans le cœur ni mémorisé ; le rôle
     * retiré dans Keycloak n'est pas rétabli (aucune compensation) ; le renvoi avec la même clé refait le retrait
     * (sans effet), révoque les sessions et répond {@code 200}.
     */
    @Test
    void aFailureOfTheLogoutAfterARemovalIsNotCompensatedAndTheRetryConverges() throws Exception {
        UUID driver = createdId(DRIVER_BODY);
        asAdmin(patch(USERS + "/" + driver)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roles\":[\"DRIVER\",\"OPERATOR\"]}"))
                .andExpect(status().isOk());
        int logoutsBefore = keycloak.logoutsOf(driver);
        int assignmentsBefore = assignments();
        UUID key = UUID.randomUUID();
        String body = "{\"roles\":[\"DRIVER\"]}";
        keycloak.failLogout(true);

        assertThatThrownBy(() -> asAdmin(patch(USERS + "/" + driver).header(KEY, key.toString())
                        .contentType(MediaType.APPLICATION_JSON).content(body)))
                .hasRootCauseInstanceOf(KeycloakAdminException.class);
        // Le rôle est retiré dans Keycloak (moins de droits), jamais rétabli ; le cœur garde l'ancien état.
        assertThat(keycloak.rolesOf(driver)).containsExactly(Role.DRIVER);
        assertThat(rolesInTable(driver)).contains("OPERATOR");
        assertThat(keycloak.logoutsOf(driver)).isEqualTo(logoutsBefore);
        assertThat(assignments()).isEqualTo(assignmentsBefore);
        assertThat(auditTrail()).last().asString().startsWith("LOGOUT_USER|FAILED|" + driver);
        assertThat(auditTrail()).filteredOn(line -> line.startsWith("REMOVE_REALM_ROLES")).hasSize(1);
        assertThat(changes()).hasSize(1);
        assertThat(storedResponses()).isZero();

        keycloak.failLogout(false);
        asAdmin(patch(USERS + "/" + driver).header(KEY, key.toString())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andExpect(jsonPath("$.roles.length()").value(1));
        assertThat(keycloak.logoutsOf(driver)).isEqualTo(logoutsBefore + 1);
        assertThat(rolesInTable(driver)).isEqualTo("DRIVER");
        assertThat(changes()).hasSize(2);
        assertThat(storedResponses()).isEqualTo(1);
        assertThat(auditTrail()).last().asString().startsWith("LOGOUT_USER|SUCCEEDED|" + driver);
    }

    /**
     * Première révocation des sessions en échec, avant l'ajout d'un rôle du back-office : erreur serveur, aucun rôle
     * ajouté dans Keycloak, rien d'écrit dans le cœur ni mémorisé ; le renvoi avec la même clé révoque, ajoute,
     * révoque de nouveau et répond {@code 200}.
     */
    @Test
    void aFailureOfTheFirstLogoutAddsNoRoleAndTheRetryConverges() throws Exception {
        UUID driver = createdId(DRIVER_BODY);
        UUID key = UUID.randomUUID();
        String body = "{\"roles\":[\"DRIVER\",\"ADMIN\"]}";
        int assignmentsBefore = assignments();
        keycloak.failLogout(true);

        assertThatThrownBy(() -> asAdmin(patch(USERS + "/" + driver).header(KEY, key.toString())
                        .contentType(MediaType.APPLICATION_JSON).content(body)))
                .hasRootCauseInstanceOf(KeycloakAdminException.class);
        assertThat(rolesInTable(driver)).isEqualTo("DRIVER");
        assertThat(changes()).isEmpty();
        assertThat(storedResponses()).isZero();
        assertThat(keycloak.logoutsOf(driver)).isZero();
        assertThat(keycloak.rolesOf(driver)).containsExactly(Role.DRIVER);
        assertThat(assignments()).isEqualTo(assignmentsBefore);
        assertThat(auditTrail()).noneMatch(line -> line.startsWith("REMOVE_REALM_ROLES"));
        assertThat(auditTrail()).last().asString().startsWith("LOGOUT_USER|FAILED|" + driver);

        keycloak.failLogout(false);
        asAdmin(patch(USERS + "/" + driver).header(KEY, key.toString())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andExpect(jsonPath("$.roles[1]").value("ADMIN"));
        assertThat(keycloak.logoutsOf(driver)).isEqualTo(2);
        assertThat(keycloak.rolesOf(driver)).containsExactlyInAnyOrder(Role.DRIVER, Role.ADMIN);
        assertThat(storedResponses()).isEqualTo(1);
    }

    /**
     * Seconde révocation en échec, après l'ajout : le rôle du back-office ajouté est retiré par compensation
     * ({@code REMOVE_REALM_ROLES}), rien n'est écrit ni mémorisé ; le renvoi avec la même clé converge ({@code 200},
     * rôle en place, sessions révoquées après l'ajout).
     */
    @Test
    void aFailureOfTheSecondLogoutRemovesTheAddedRoleAndTheRetryConverges() throws Exception {
        UUID driver = createdId(DRIVER_BODY);
        UUID key = UUID.randomUUID();
        String body = "{\"roles\":[\"DRIVER\",\"ADMIN\"]}";
        Instant at = START.plus(Duration.ofMinutes(3));
        clock.set(at);
        keycloak.failLogoutFromCall(2);

        assertThatThrownBy(() -> asAdmin(patch(USERS + "/" + driver).header(KEY, key.toString())
                        .contentType(MediaType.APPLICATION_JSON).content(body)))
                .hasRootCauseInstanceOf(KeycloakAdminException.class);
        assertThat(keycloak.rolesOf(driver)).containsExactly(Role.DRIVER);
        assertThat(keycloak.logoutsOf(driver)).isEqualTo(1);
        assertThat(auditTrail()).endsWith(
                "LOGOUT_USER|SUCCEEDED|" + driver + "|" + admin + "|" + at + "|null",
                "ASSIGN_REALM_ROLES|SUCCEEDED|" + driver + "|" + admin + "|" + at + "|{ADMIN}",
                "LOGOUT_USER|FAILED|" + driver + "|" + admin + "|" + at + "|null",
                "REMOVE_REALM_ROLES|SUCCEEDED|" + driver + "|" + admin + "|" + at + "|{ADMIN}");
        assertThat(rolesInTable(driver)).isEqualTo("DRIVER");
        assertThat(changes()).isEmpty();
        assertThat(storedResponses()).isZero();

        keycloak.failLogoutFromCall(0);
        clock.advance(Duration.ofMinutes(1));
        asAdmin(patch(USERS + "/" + driver).header(KEY, key.toString())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andExpect(jsonPath("$.roles[1]").value("ADMIN"));
        assertThat(keycloak.rolesOf(driver)).containsExactlyInAnyOrder(Role.DRIVER, Role.ADMIN);
        assertThat(keycloak.logoutsOf(driver)).isEqualTo(3);
        assertThat(auditTrail()).last().asString().startsWith("LOGOUT_USER|SUCCEEDED|" + driver);
        assertThat(rolesInTable(driver)).isEqualTo("DRIVER,ADMIN");
        assertThat(changes()).singleElement().asString().endsWith("|{roles}");
        assertThat(storedResponses()).isEqualTo(1);
    }

    /**
     * Compensation en échec à son tour : erreur serveur, rien d'écrit ni mémorisé, journal {@code ERROR} avec les
     * identifiants et les noms des rôles à retirer à la main (aucune donnée personnelle) ; le renvoi converge.
     */
    @Test
    void aFailedCompensationIsLoggedForManualFollowUp(CapturedOutput output) throws Exception {
        UUID driver = createdId(DRIVER_BODY);
        UUID key = UUID.randomUUID();
        String body = "{\"roles\":[\"DRIVER\",\"ADMIN\"]}";
        keycloak.failLogoutFromCall(2);
        keycloak.failRoleRemoval(true);

        assertThatThrownBy(() -> asAdmin(patch(USERS + "/" + driver).header(KEY, key.toString())
                        .contentType(MediaType.APPLICATION_JSON).content(body)))
                .hasRootCauseInstanceOf(KeycloakAdminException.class);
        // Risque résiduel : le rôle reste dans Keycloak, sessions non révoquées après l'ajout.
        assertThat(keycloak.rolesOf(driver)).containsExactlyInAnyOrder(Role.DRIVER, Role.ADMIN);
        assertThat(auditTrail()).last().asString().startsWith("REMOVE_REALM_ROLES|FAILED|" + driver);
        assertThat(rolesInTable(driver)).isEqualTo("DRIVER");
        assertThat(changes()).isEmpty();
        assertThat(storedResponses()).isZero();
        assertThat(output.getAll())
                .contains("Compensation impossible : le compte Keycloak " + driver + " (modification par " + admin)
                .contains("back-office [ADMIN]")
                .doesNotContain("+221770000401", "chauffeur.u4@fidju.test", "PrenomU4", "NomU4", "FDJ-U401");

        keycloak.failLogoutFromCall(0);
        keycloak.failRoleRemoval(false);
        asAdmin(patch(USERS + "/" + driver).header(KEY, key.toString())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
        assertThat(keycloak.rolesOf(driver)).containsExactlyInAnyOrder(Role.DRIVER, Role.ADMIN);
        assertThat(auditTrail()).last().asString().startsWith("LOGOUT_USER|SUCCEEDED|" + driver);
        assertThat(storedResponses()).isEqualTo(1);
    }

    /** Le contrat ne refuse pas la modification d'un compte désactivé : elle passe, le compte reste désactivé. */
    @Test
    void aDisabledAccountCanBeUpdatedAndStaysDisabled() throws Exception {
        UUID operator = createdId(OPERATOR_BODY);
        asAdmin(post(USERS + "/" + operator + "/deactivate")).andExpect(status().isOk());

        asAdmin(patch(USERS + "/" + operator)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lastName\":\"ChangeU4\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lastName").value("ChangeU4"))
                .andExpect(jsonPath("$.enabled").value(false));
        assertThat(keycloak.isEnabled(operator)).isFalse();
    }

    // ---------------------------------------------------------------- 404 et validation

    /** Compte inconnu, passager seul, ou identifiant qui n'est pas un UUID : {@code 404}, comme {@code getUser}. */
    @Test
    void anUnknownAccountIsNotFound() throws Exception {
        UUID passenger = insertPassenger("+221770000404");
        for (String id : List.of(UUID.randomUUID().toString(), passenger.toString(), "pas-un-uuid")) {
            asAdmin(patch(USERS + "/" + id)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"firstName\":\"Nouveau\"}"))
                    .andExpect(status().isNotFound())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        }
        assertThat(firstName(passenger)).isEqualTo("Passager");
        assertThat(auditTrail()).isEmpty();
        assertThat(changes()).isEmpty();
    }

    /** Corps invalide : {@code 400} avec le champ en cause, avant la clé (rien de mémorisé), rien n'est changé. */
    @Test
    void anInvalidBodyIsRefusedWithoutStoringAnything() throws Exception {
        UUID driver = createdId(DRIVER_BODY);
        Map<String, String> bodies = Map.of(
                "{}", "",
                "{\"phoneNumber\":\"770000401\"}", "phoneNumber",
                "{\"firstName\":null}", "firstName",
                "{\"roles\":[\"PASSENGER\"]}", "roles[0]",
                "{\"email\":\"pas-un-courriel\"}", "email",
                "[1]", "");
        for (Map.Entry<String, String> body : bodies.entrySet()) {
            ResultActions result = asAdmin(patch(USERS + "/" + driver)
                            .header(KEY, UUID.randomUUID().toString())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body.getKey()))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
            if (!body.getValue().isEmpty()) {
                result.andExpect(jsonPath("$.errors[0].field").value(body.getValue()));
            }
        }
        asAdmin(patch(USERS + "/" + driver).contentType(MediaType.APPLICATION_JSON).content("pas du json"))
                .andExpect(status().isBadRequest());
        asAdmin(patch(USERS + "/" + driver).contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest());
        asAdmin(patch(USERS + "/" + driver).header(KEY, "pas-un-uuid")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"firstName\":\"Nouveau\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertThat(firstName(driver)).isEqualTo("PrenomU4");
        assertThat(storedResponses()).isZero();
        assertThat(changes()).isEmpty();
    }

    // ---------------------------------------------------------------- idempotence (Idempotency-Key facultatif)

    @Test
    void aReplayWithTheSameKeyReturnsTheStoredResponseWithoutUpdatingAgain() throws Exception {
        UUID driver = createdId(DRIVER_BODY);
        UUID key = UUID.randomUUID();
        String body = "{\"firstName\":\"NouveauU4\",\"roles\":[\"DRIVER\",\"SUPPORT\"]}";

        String first = asAdmin(patch(USERS + "/" + driver).header(KEY, key.toString())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andReturn().getResponse().getContentAsString();
        clock.advance(Duration.ofMinutes(1));
        String replay = asAdmin(patch(USERS + "/" + driver).header(KEY, key.toString())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andReturn().getResponse().getContentAsString();

        assertThat(replay).isEqualTo(first);
        assertThat(JsonPath.<String>read(replay, "$.firstName")).isEqualTo("NouveauU4");
        assertThat(changes()).hasSize(1);
        assertThat(auditTrail()).filteredOn(line -> line.startsWith("UPDATE_USER")).hasSize(1);
        assertThat(auditTrail()).filteredOn(line -> line.startsWith("ASSIGN_REALM_ROLES")).hasSize(2);
    }

    /** Même clé, autre corps ou autre compte : {@code 422}, rien n'est traité. */
    @Test
    void aKeyReusedForAnotherBodyOrAnotherAccountIsRefused() throws Exception {
        UUID driver = createdId(DRIVER_BODY);
        UUID operator = createdId(OPERATOR_BODY);
        UUID key = UUID.randomUUID();
        asAdmin(patch(USERS + "/" + driver).header(KEY, key.toString())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"lastName\":\"ChangeU4\"}"))
                .andExpect(status().isOk());

        asAdmin(patch(USERS + "/" + driver).header(KEY, key.toString())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"lastName\":\"AutreU4\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        asAdmin(patch(USERS + "/" + operator).header(KEY, key.toString())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"lastName\":\"ChangeU4\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        // Courriel effacé et champ absent : deux requêtes différentes.
        UUID other = UUID.randomUUID();
        asAdmin(patch(USERS + "/" + operator).header(KEY, other.toString())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"email\":null}"))
                .andExpect(status().isOk());
        asAdmin(patch(USERS + "/" + operator).header(KEY, other.toString())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"inconnu\":null}"))
                .andExpect(status().isUnprocessableEntity());
        assertThat(jdbc.queryForObject("SELECT last_name FROM fidju.users WHERE id = ?", String.class, operator))
                .isEqualTo("FictiveU4");
    }

    /** Refus métier mémorisé avec la clé ({@code 409}) et rejoué, même quand la cause a disparu. */
    @Test
    void aBusinessRefusalIsStoredWithTheKey() throws Exception {
        UUID driver = createdId(DRIVER_BODY);
        UUID other = createdId(OTHER_DRIVER_BODY);
        UUID key = UUID.randomUUID();
        String body = "{\"driverProfile\":{\"employeeNumber\":\"FDJ-U403\",\"licenseNumber\":\"ZG-1\"}}";
        asAdmin(patch(USERS + "/" + driver).header(KEY, key.toString())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMPLOYEE_NUMBER_ALREADY_EXISTS"));

        jdbc.update("UPDATE fidju.user_driver_profiles SET employee_number = 'FDJ-U403-LIBRE' WHERE user_id = ?", other);

        asAdmin(patch(USERS + "/" + driver).header(KEY, key.toString())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict())
                .andExpect(header().string("Idempotent-Replayed", "true"));
        assertThat(storedResponses()).isEqualTo(1);
    }

    // ---------------------------------------------------------------- échec de Keycloak

    /**
     * Retrait des rôles en échec après la modification de l'identité dans Keycloak : erreur serveur, rien d'écrit dans
     * le cœur (transaction annulée) ni mémorisé ; Keycloak a déjà la nouvelle identité, jamais plus de rôles. Le renvoi
     * avec la même clé refait tous les appels et répond {@code 200}.
     */
    @Test
    void aKeycloakFailureWritesNothingLocallyAndTheRetryCompletesTheUpdate() throws Exception {
        UUID driver = createdId(DRIVER_BODY);
        UUID key = UUID.randomUUID();
        String body = "{\"firstName\":\"NouveauU4\",\"roles\":[\"SUPPORT\"]}";
        Instant failedAt = START.plus(Duration.ofMinutes(5));
        clock.set(failedAt);
        keycloak.failRoleRemoval(true);

        assertThatThrownBy(() -> asAdmin(patch(USERS + "/" + driver).header(KEY, key.toString())
                        .contentType(MediaType.APPLICATION_JSON).content(body)))
                .hasRootCauseInstanceOf(KeycloakAdminException.class);
        assertThat(firstName(driver)).isEqualTo("PrenomU4");
        assertThat(jdbc.queryForObject(
                        "SELECT array_to_string(roles, ',') FROM fidju.users WHERE id = ?", String.class, driver))
                .isEqualTo("DRIVER");
        assertThat(changes()).isEmpty();
        assertThat(storedResponses()).isZero();
        assertThat(keycloak.rolesOf(driver)).containsExactly(Role.DRIVER);
        assertThat(keycloak.identityOf(driver))
                .hasValueSatisfying(identity -> assertThat(identity).startsWith("NouveauU4|"));
        assertThat(auditTrail()).endsWith(
                "UPDATE_USER|SUCCEEDED|" + driver + "|" + admin + "|" + failedAt + "|null",
                "REMOVE_REALM_ROLES|FAILED|" + driver + "|" + admin + "|" + failedAt + "|{DRIVER}");

        keycloak.failRoleRemoval(false);
        clock.advance(Duration.ofMinutes(1));
        asAdmin(patch(USERS + "/" + driver).header(KEY, key.toString())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andExpect(jsonPath("$.firstName").value("NouveauU4"))
                .andExpect(jsonPath("$.roles[0]").value("SUPPORT"));
        assertThat(keycloak.rolesOf(driver)).containsExactly(Role.SUPPORT);
        assertThat(changes()).singleElement().asString().endsWith("|{firstName,roles}");
        assertThat(storedResponses()).isEqualTo(1);
    }

    /** Modification de l'identité en échec dans Keycloak : rien n'est écrit, aucun rôle n'est touché. */
    @Test
    void aKeycloakUpdateFailureTouchesNoRole() throws Exception {
        UUID driver = createdId(DRIVER_BODY);
        keycloak.failUpdate(true);

        assertThatThrownBy(() -> asAdmin(patch(USERS + "/" + driver)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lastName\":\"ChangeU4\",\"roles\":[\"SUPPORT\"]}")))
                .hasRootCauseInstanceOf(KeycloakAdminException.class);
        assertThat(jdbc.queryForObject("SELECT last_name FROM fidju.users WHERE id = ?", String.class, driver))
                .isEqualTo("NomU4");
        assertThat(keycloak.rolesOf(driver)).containsExactly(Role.DRIVER);
        assertThat(auditTrail()).noneMatch(line -> line.startsWith("REMOVE_REALM_ROLES"));
        // Seule l'attribution de la création.
        assertThat(auditTrail()).filteredOn(line -> line.startsWith("ASSIGN_REALM_ROLES")).hasSize(1);
        assertThat(auditTrail()).anyMatch(line -> line.startsWith("UPDATE_USER|FAILED|" + driver));
        assertThat(changes()).isEmpty();
    }

    // ---------------------------------------------------------------- schéma (V30) et droits

    /** {@code fidju_app} : SELECT et INSERT seuls sur le journal des modifications ; ni UPDATE, ni DELETE, ni TRUNCATE. */
    @Test
    void theAppRoleCanOnlyReadAndAppendTheChangeJournal() {
        for (String kept : new String[] {"SELECT", "INSERT"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.staff_user_changes', ?)", Boolean.class, kept))
                    .as(kept)
                    .isTrue();
        }
        for (String revoked : new String[] {"UPDATE", "DELETE", "TRUNCATE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.staff_user_changes', ?)", Boolean.class, revoked))
                    .as(revoked)
                    .isFalse();
        }
        assertThat(jdbc.queryForObject(
                        "SELECT has_any_column_privilege('fidju.staff_user_changes', 'UPDATE')", Boolean.class))
                .isFalse();
    }

    /** Seuls des noms de champs du contrat entrent dans le journal ; un retrait de rôles porte ses rôles. */
    @Test
    void theChangeJournalOnlyAcceptsFieldNamesAndRoleRemovalsCarryTheirRoles() {
        UUID id = UUID.randomUUID();
        assertThatThrownBy(() -> jdbc.update("INSERT INTO fidju.staff_user_changes (id, user_id, changed_by_user_id,"
                        + " changed_at, changed_fields) VALUES (?, ?, ?, now(), ARRAY['+221770000401']::varchar(40)[])",
                id, id, id))
                .hasMessageContaining("staff_user_changes_fields_ck");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO fidju.keycloak_admin_calls (id, occurred_at, actor_id,"
                        + " action, target_user_id, outcome) VALUES (?, now(), ?, 'REMOVE_REALM_ROLES', ?, 'SUCCEEDED')",
                id, id, id))
                .hasMessageContaining("keycloak_admin_calls_roles_ck");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO fidju.keycloak_admin_calls (id, occurred_at, actor_id,"
                        + " action, target_user_id, roles, outcome) VALUES (?, now(), ?, 'UPDATE_USER', ?,"
                        + " ARRAY['ADMIN']::varchar(20)[], 'SUCCEEDED')",
                id, id, id))
                .hasMessageContaining("keycloak_admin_calls_roles_ck");
    }

    // ---------------------------------------------------------------- outils

    private ResultActions asAdmin(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer("ADMIN", admin)));
    }

    private UUID createdId(String body) throws Exception {
        String response = asAdmin(post(USERS).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return UUID.fromString(JsonPath.read(response, "$.id"));
    }

    private static String bearer(String role, UUID subject) {
        return TestTokens.tokenFor(role).subject(subject.toString()).bearer();
    }

    private String firstName(UUID id) {
        return jdbc.queryForObject("SELECT first_name FROM fidju.users WHERE id = ?", String.class, id);
    }

    private String rolesInTable(UUID id) {
        return jdbc.queryForObject(
                "SELECT array_to_string(roles, ',') FROM fidju.users WHERE id = ?", String.class, id);
    }

    /** Lignes {@code ASSIGN_REALM_ROLES} du journal d'audit, réussies ou non. */
    private int assignments() {
        return jdbc.queryForObject(
                "SELECT count(*) FROM fidju.keycloak_admin_calls WHERE action = 'ASSIGN_REALM_ROLES'", Integer.class);
    }

    private int storedResponses() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.account_idempotent_requests", Integer.class);
    }

    /** Lignes du journal des modifications : compte|auteur|heure|champs, dans l'ordre d'écriture. */
    private List<String> changes() {
        return jdbc.query(
                "SELECT user_id, changed_by_user_id, changed_at, changed_fields::text AS fields"
                        + " FROM fidju.staff_user_changes ORDER BY changed_at, id",
                (rs, row) -> rs.getString("user_id") + "|" + rs.getString("changed_by_user_id") + "|"
                        + rs.getTimestamp("changed_at").toInstant() + "|" + rs.getString("fields"));
    }

    /** Lignes du journal d'audit : action|résultat|cible|auteur|heure|rôles, dans l'ordre d'écriture. */
    private List<String> auditTrail() {
        return jdbc.query(
                "SELECT action, outcome, target_user_id, actor_id, occurred_at, roles::text AS roles"
                        + " FROM fidju.keycloak_admin_calls ORDER BY occurred_at, id",
                (rs, row) -> rs.getString("action") + "|" + rs.getString("outcome") + "|"
                        + rs.getString("target_user_id") + "|" + rs.getString("actor_id") + "|"
                        + rs.getTimestamp("occurred_at").toInstant() + "|" + rs.getString("roles"));
    }

    /** Un compte passager seul, écrit directement. */
    private UUID insertPassenger(String phone) {
        UUID id = UUID.randomUUID();
        Timestamp at = Timestamp.from(START.minus(Duration.ofDays(1)));
        jdbc.update("INSERT INTO fidju.users (id, phone_number, first_name, last_name, roles, enabled, created_at,"
                        + " created_by_id, updated_at, updated_by_id)"
                        + " VALUES (?, ?, 'Passager', 'Fictif', ARRAY['PASSENGER']::varchar(20)[], true, ?, ?, ?, ?)",
                id, phone, at, id, at, id);
        return id;
    }
}
