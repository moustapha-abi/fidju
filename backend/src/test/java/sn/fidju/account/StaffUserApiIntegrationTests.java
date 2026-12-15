package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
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
import org.springframework.http.HttpMethod;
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
import sn.fidju.shared.Language;

/**
 * Comptes chauffeurs et back-office (L1-ACC-02, partie 2a) de bout en bout dans le cœur : jetons signés localement et
 * contrôles réels de la sécurité, contrôleur, idempotence, service, journal d'audit Keycloak et vraie base PostgreSQL
 * (Testcontainers). Keycloak est simulé par {@link ScriptedKeycloakAdmin} (le faux fournisseur du cœur, avec des échecs
 * à la demande). Chaque test part de tables vides et d'un faux Keycloak vide.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({
    TestJwtDecoderConfiguration.class,
    TestDatabaseConfiguration.class,
    StaffUserApiIntegrationTests.KeycloakAndClock.class
})
@ExtendWith(OutputCaptureExtension.class)
class StaffUserApiIntegrationTests {

    private static final String USERS = "/api/v1/admin/users";
    private static final String KEY = "Idempotency-Key";
    private static final Instant START = Instant.parse("2026-11-10T06:00:00.123Z");

    private static final String DRIVER_PHONE = "+221770000201";
    private static final String DRIVER_LICENSE = "ZG-PERMIS-4521";
    private static final String DRIVER_BODY = """
            {"phoneNumber":"+221770000201","firstName":"Moussa","lastName":"Sané","language":"wo",
             "roles":["DRIVER"],"driverProfile":{"employeeNumber":"FDJ-0101","licenseNumber":"ZG-PERMIS-4521"}}""";
    private static final String STAFF_BODY = """
            {"phoneNumber":"+221770000202","email":"awa.diatta@fidju.test","firstName":"Awa","lastName":"Diatta",
             "roles":["SUPPORT","OPERATOR"]}""";

    @TestConfiguration(proxyBeanMethods = false)
    static class KeycloakAndClock {

        private final MutableClock clock = new MutableClock(START);

        @Bean
        @Primary
        ScriptedKeycloakAdmin scriptedKeycloakAdmin() {
            // Même horloge que le cœur : l'heure de création des comptes du faux Keycloak suit celle des tests.
            return new ScriptedKeycloakAdmin(clock);
        }

        @Bean
        @Primary
        MutableClock staffUserTestClock() {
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

    @Autowired
    private UserDirectory directory;

    private UUID admin;

    @BeforeEach
    void emptyTables() {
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
        // Journal des consultations de getUser (V28) : fidju_app n'y a pas DELETE, il est vidé sous le propriétaire.
        new JdbcTemplate(new DriverManagerDataSource(
                        TestDatabase.container().getJdbcUrl(),
                        TestDatabase.MIGRATION_USER,
                        TestDatabase.MIGRATION_PASSWORD))
                .update("DELETE FROM fidju.staff_user_access_traces");
        jdbc.update("DELETE FROM fidju.keycloak_admin_calls");
        jdbc.update("DELETE FROM fidju.account_idempotent_requests");
        jdbc.update("DELETE FROM fidju.user_driver_profiles");
        jdbc.update("DELETE FROM fidju.users");
    }

    // ---------------------------------------------------------------- rôles (x-roles du contrat : ADMIN seul)

    record Route(String operation, HttpMethod method, String path, String body) {

        MockHttpServletRequestBuilder toRequest() {
            MockHttpServletRequestBuilder builder = request(method, path);
            return body == null ? builder : builder.contentType(MediaType.APPLICATION_JSON).content(body);
        }

        @Override
        public String toString() {
            return operation;
        }
    }

    static List<Route> routes() {
        return List.of(
                new Route("listUsers", HttpMethod.GET, USERS, null),
                new Route("createUser", HttpMethod.POST, USERS, DRIVER_BODY),
                new Route("getUser", HttpMethod.GET, USERS + "/" + UUID.randomUUID(), null));
    }

    static Stream<Arguments> routesAndOtherRoles() {
        return routes().stream().flatMap(route -> Stream.of(
                        "PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "TABLET")
                .map(role -> Arguments.of(route, role)));
    }

    @ParameterizedTest(name = "{0} sans jeton")
    @MethodSource("routes")
    void everyRouteRequiresAToken(Route route) throws Exception {
        mvc.perform(route.toRequest())
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        assertNothingCreated();
    }

    @ParameterizedTest(name = "{0} refusé à {1}")
    @MethodSource("routesAndOtherRoles")
    void everyRouteIsReservedToAdmin(Route route, String role) throws Exception {
        mvc.perform(route.toRequest().header(HttpHeaders.AUTHORIZATION, bearer(role, UUID.randomUUID())))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        assertNothingCreated();
    }

    // ---------------------------------------------------------------- createUser

    @Test
    void createsADriverInKeycloakAndInTheDirectory(CapturedOutput output) throws Exception {
        String body = createAsAdmin(DRIVER_BODY)
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.phoneNumber").value(DRIVER_PHONE))
                .andExpect(jsonPath("$.email").value(nullValue()))
                .andExpect(jsonPath("$.firstName").value("Moussa"))
                .andExpect(jsonPath("$.lastName").value("Sané"))
                .andExpect(jsonPath("$.language").value("wo"))
                .andExpect(jsonPath("$.roles", contains("DRIVER")))
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.driverProfile.employeeNumber").value("FDJ-0101"))
                .andExpect(jsonPath("$.driverProfile.licenseNumber").value(DRIVER_LICENSE))
                .andExpect(jsonPath("$.createdAt").value("2026-11-10T06:00:00.123Z"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        UUID id = UUID.fromString(JsonPath.read(body, "$.id"));

        // Keycloak : compte créé avec le rôle de royaume demandé.
        assertThat(keycloak.exists(id)).isTrue();
        assertThat(keycloak.rolesOf(id)).containsExactly(Role.DRIVER);
        // Aucun rôle technique pour le personnel (ADR 0086 : offline_access pour les seuls passagers).
        assertThat(keycloak.technicalRolesOf(id)).isEmpty();

        // Table locale : identifiant Keycloak, auteur, horodatages UTC.
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT array_to_string(roles, ',') AS roles, enabled, created_at, created_by_id, updated_at,"
                        + " updated_by_id FROM fidju.users WHERE id = ?",
                id);
        assertThat(row.get("roles")).isEqualTo("DRIVER");
        assertThat(row.get("enabled")).isEqualTo(true);
        assertThat(((Timestamp) row.get("created_at")).toInstant()).isEqualTo(START);
        assertThat(((Timestamp) row.get("updated_at")).toInstant()).isEqualTo(START);
        assertThat(row.get("created_by_id")).isEqualTo(admin);
        assertThat(row.get("updated_by_id")).isEqualTo(admin);

        // Journal d'audit : création puis attribution des rôles, par l'administrateur.
        assertThat(auditTrail()).containsExactly(
                "CREATE_USER|SUCCEEDED|" + id + "|null|" + admin,
                "ASSIGN_REALM_ROLES|SUCCEEDED|" + id + "|DRIVER|" + admin);

        // Annuaire public du module.
        DirectoryUser user = directory.findById(id).orElseThrow();
        assertThat(user.phoneNumber().value()).isEqualTo(DRIVER_PHONE);
        assertThat(user.firstName()).isEqualTo("Moussa");
        assertThat(user.lastName()).isEqualTo("Sané");
        assertThat(user.language()).isEqualTo(Language.WO);
        assertThat(user.roles()).containsExactly(Role.DRIVER);
        assertThat(user.enabled()).isTrue();
        assertThat(user.employeeNumber()).isEqualTo("FDJ-0101");
        assertThat(directory.findById(UUID.randomUUID())).isEmpty();

        // Journaux : ni numéro, ni nom, ni permis, ni matricule ; l'identifiant du compte, oui. (Aucun mot de passe ne
        // transite : voir KeycloakHttpAdminTests.)
        assertThat(output.getAll())
                .contains(id.toString())
                .doesNotContain(DRIVER_PHONE, DRIVER_LICENSE, "FDJ-0101", "Moussa", "Sané");
    }

    @Test
    void createsABackOfficeAccountWithoutDriverProfile() throws Exception {
        String body = createAsAdmin(STAFF_BODY)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value("awa.diatta@fidju.test"))
                .andExpect(jsonPath("$.language").doesNotExist())
                .andExpect(jsonPath("$.roles", contains("OPERATOR", "SUPPORT")))
                .andExpect(jsonPath("$.driverProfile").value(nullValue()))
                .andReturn()
                .getResponse()
                .getContentAsString();
        UUID id = UUID.fromString(JsonPath.read(body, "$.id"));
        assertThat(keycloak.rolesOf(id)).containsExactlyInAnyOrder(Role.OPERATOR, Role.SUPPORT);
        assertThat(keycloak.technicalRolesOf(id)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.user_driver_profiles", Integer.class)).isZero();
        assertThat(directory.findById(id).orElseThrow().employeeNumber()).isNull();

        // Lecture groupée (issue #149) : les comptes connus, quels que soient leurs rôles ; un inconnu est absent.
        String driverBody = createAsAdmin(DRIVER_BODY).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        UUID driverId = UUID.fromString(JsonPath.read(driverBody, "$.id"));
        assertThat(directory.findAllById(List.of(id, driverId, UUID.randomUUID())))
                .extracting(DirectoryUser::id, DirectoryUser::lastName, DirectoryUser::employeeNumber)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple(id, "Diatta", null),
                        org.assertj.core.groups.Tuple.tuple(driverId, "Sané", "FDJ-0101"));
        assertThat(directory.findAllById(List.of())).isEmpty();
        assertThat(directory.findAllById(Set.of(UUID.randomUUID()))).isEmpty();
    }

    static Stream<Arguments> invalidBodies() {
        return Stream.of(
                Arguments.of("{\"firstName\":\"A\",\"lastName\":\"B\",\"roles\":[\"OPERATOR\"]}", "phoneNumber"),
                Arguments.of(staff("\"phoneNumber\":\"771234567\""), "phoneNumber"),
                Arguments.of(staff("\"email\":\"pas-un-courriel\""), "email"),
                Arguments.of(staff("\"firstName\":\"   \""), "firstName"),
                Arguments.of(staff("\"lastName\":\"" + "x".repeat(101) + "\""), "lastName"),
                Arguments.of(staff("\"language\":\"en\""), "language"),
                Arguments.of(staff("\"roles\":[]"), "roles"),
                Arguments.of(staff("\"roles\":[\"PASSENGER\"]"), "roles[0]"),
                Arguments.of(staff("\"roles\":[\"TABLET\"]"), "roles[0]"),
                Arguments.of(staff("\"roles\":[\"OPERATOR\",\"OPERATOR\"]"), "roles[1]"),
                Arguments.of(staff("\"roles\":\"OPERATOR\""), "roles"),
                Arguments.of(staff("\"driverProfile\":{\"employeeNumber\":\"FDJ-1\",\"licenseNumber\":\"P-1\"}"),
                        "driverProfile"),
                Arguments.of(driver("{\"licenseNumber\":\"P-1\"}"), "driverProfile.employeeNumber"),
                Arguments.of(driver("{\"employeeNumber\":\" FDJ-1\",\"licenseNumber\":\"P-1\"}"),
                        "driverProfile.employeeNumber"),
                Arguments.of(driver("{\"employeeNumber\":\"FDJ-1\",\"licenseNumber\":\"" + "9".repeat(51) + "\"}"),
                        "driverProfile.licenseNumber"));
    }

    @ParameterizedTest(name = "{1} invalide")
    @MethodSource("invalidBodies")
    void rejectsAnInvalidBodyWithoutCallingKeycloak(String body, String field) throws Exception {
        createAsAdmin(body)
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors[0].field").value(field));
        assertNothingCreated();
    }

    @Test
    void rejectsAnUnreadableBody() throws Exception {
        createAsAdmin("{").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertNothingCreated();
    }

    @Test
    void requiresADriverProfileForTheDriverRole() throws Exception {
        createAsAdmin("""
                        {"phoneNumber":"+221770000203","firstName":"Ibou","lastName":"Badji","roles":["DRIVER"]}""")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("DRIVER_PROFILE_REQUIRED"));
        assertNothingCreated();
    }

    @Test
    void refusesAnEmployeeNumberAlreadyUsedWhateverItsCase() throws Exception {
        createAsAdmin(DRIVER_BODY).andExpect(status().isCreated());

        createAsAdmin("""
                        {"phoneNumber":"+221770000204","firstName":"Ibou","lastName":"Badji","roles":["DRIVER"],
                         "driverProfile":{"employeeNumber":"fdj-0101","licenseNumber":"ZG-1"}}""")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMPLOYEE_NUMBER_ALREADY_EXISTS"));
        assertThat(keycloak.size()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.users", Integer.class)).isEqualTo(1);
    }

    @Test
    void refusesAPhoneNumberOrEmailAlreadyUsed() throws Exception {
        createAsAdmin(STAFF_BODY).andExpect(status().isCreated());

        createAsAdmin("""
                        {"phoneNumber":"+221770000202","firstName":"Ibou","lastName":"Badji","roles":["ADMIN"]}""")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("USER_ALREADY_EXISTS"));
        createAsAdmin("""
                        {"phoneNumber":"+221770000205","email":"AWA.DIATTA@fidju.test","firstName":"Ibou",
                         "lastName":"Badji","roles":["ADMIN"]}""")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("USER_ALREADY_EXISTS"));
        assertThat(keycloak.size()).isEqualTo(1);
    }

    /** Un nom d'utilisateur déjà pris dans Keycloak seul (compte créé hors du cœur) donne le même refus. */
    @Test
    void translatesAKeycloakConflictOnTheEmployeeNumber() throws Exception {
        keycloak.createUser(new KeycloakAdmin.NewKeycloakUser("fdj-0101", "Compte", "Ancien", null));

        createAsAdmin(DRIVER_BODY)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMPLOYEE_NUMBER_ALREADY_EXISTS"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.users", Integer.class)).isZero();
        assertThat(auditTrail()).containsExactly("CREATE_USER|FAILED|null|null|" + admin);
    }

    // ---------------------------------------------------------------- compensation

    @Test
    void deletesTheKeycloakAccountWhenRoleAssignmentFails() throws Exception {
        keycloak.failRoleAssignment(true);

        assertThatThrownBy(() -> createAsAdmin(DRIVER_BODY)).hasRootCauseInstanceOf(KeycloakAdminException.class);

        assertNothingCreated();
        List<String> trail = auditTrail();
        assertThat(trail).hasSize(3);
        String id = trail.get(0).split("\\|")[2];
        assertThat(trail).containsExactly(
                "CREATE_USER|SUCCEEDED|" + id + "|null|" + admin,
                "ASSIGN_REALM_ROLES|FAILED|" + id + "|DRIVER|" + admin,
                "DELETE_USER|SUCCEEDED|" + id + "|null|" + admin);
    }

    @Test
    void reportsACompensationThatFails(CapturedOutput output) throws Exception {
        keycloak.failRoleAssignment(true);
        keycloak.failDeletion(true);

        assertThatThrownBy(() -> createAsAdmin(DRIVER_BODY)).hasRootCauseInstanceOf(KeycloakAdminException.class);

        // Rien côté cœur ; le compte reste dans Keycloak, signalé au journal pour une suppression à la main.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.users", Integer.class)).isZero();
        assertThat(keycloak.size()).isEqualTo(1);
        List<String> trail = auditTrail();
        assertThat(trail.get(trail.size() - 1)).startsWith("DELETE_USER|FAILED|");
        assertThat(output.getAll()).contains("reste à supprimer à la main");
    }

    // ---------------------------------------------------------------- création à l'issue inconnue (réserve R7)

    /** Keycloak crée le compte mais la réponse est perdue : le compte est retrouvé et la création se termine. */
    @Test
    void recoversACreationWhoseResponseWasLost(CapturedOutput output) throws Exception {
        keycloak.loseCreation(ScriptedKeycloakAdmin.LostCreation.AFTER_KEYCLOAK);

        UUID id = UUID.fromString(JsonPath.read(
                createAsAdmin(DRIVER_BODY)
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.driverProfile.employeeNumber").value("FDJ-0101"))
                        .andReturn()
                        .getResponse()
                        .getContentAsString(),
                "$.id"));

        assertThat(keycloak.size()).isEqualTo(1);
        assertThat(keycloak.rolesOf(id)).containsExactly(Role.DRIVER);
        assertThat(directory.findById(id)).isPresent();
        assertThat(auditTrail()).containsExactly(
                "CREATE_USER|FAILED|null|null|" + admin,
                "FIND_USER|SUCCEEDED|" + id + "|null|" + admin,
                "ASSIGN_REALM_ROLES|SUCCEEDED|" + id + "|DRIVER|" + admin);
        assertThat(output.getAll())
                .contains("retrouvé et repris", id.toString())
                .doesNotContain(DRIVER_PHONE, DRIVER_LICENSE, "FDJ-0101", "Moussa", "Sané");
    }

    /** Un compte repris garde la compensation : un échec ensuite le supprime de Keycloak. */
    @Test
    void deletesARecoveredAccountWhenTheCreationFailsAfterwards() throws Exception {
        keycloak.loseCreation(ScriptedKeycloakAdmin.LostCreation.AFTER_KEYCLOAK);
        keycloak.failRoleAssignment(true);

        assertThatThrownBy(() -> createAsAdmin(DRIVER_BODY)).hasRootCauseInstanceOf(KeycloakAdminException.class);

        assertNothingCreated();
        assertThat(auditTrail().get(auditTrail().size() - 1)).startsWith("DELETE_USER|SUCCEEDED|");
    }

    /** Renvoi avec la même clé après une réponse perdue reprise : la réponse mémorisée, un seul compte. */
    @Test
    void replaysARecoveredCreationWithTheSameKey() throws Exception {
        UUID key = UUID.randomUUID();
        keycloak.loseCreation(ScriptedKeycloakAdmin.LostCreation.AFTER_KEYCLOAK);
        String first = createAsAdmin(DRIVER_BODY, key)
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();

        keycloak.loseCreation(ScriptedKeycloakAdmin.LostCreation.NONE);
        String second = createAsAdmin(DRIVER_BODY, key)
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat((String) JsonPath.read(second, "$.id")).isEqualTo(JsonPath.read(first, "$.id"));
        assertThat(keycloak.size()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.users", Integer.class)).isEqualTo(1);
    }

    /**
     * Requête perdue avant Keycloak : la recherche ne trouve rien, l'échec remonte sans être mémorisé, et le renvoi
     * avec la même clé crée le compte.
     */
    @Test
    void retriesWithTheSameKeyACreationThatNeverReachedKeycloak() throws Exception {
        UUID key = UUID.randomUUID();
        keycloak.loseCreation(ScriptedKeycloakAdmin.LostCreation.BEFORE_KEYCLOAK);
        assertThatThrownBy(() -> createAsAdmin(DRIVER_BODY, key))
                .hasRootCauseInstanceOf(KeycloakAdminException.class);
        assertNothingCreated();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.account_idempotent_requests", Integer.class))
                .isZero();
        assertThat(auditTrail()).containsExactly(
                "CREATE_USER|FAILED|null|null|" + admin, "FIND_USER|SUCCEEDED|null|null|" + admin);

        keycloak.loseCreation(ScriptedKeycloakAdmin.LostCreation.NONE);
        createAsAdmin(DRIVER_BODY, key)
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist("Idempotent-Replayed"));
        assertThat(keycloak.size()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.users", Integer.class)).isEqualTo(1);
    }

    /**
     * Vrai conflit de nom d'utilisateur dont le refus 409 est perdu : le compte préexistant (déjà doté d'un rôle, ou
     * créé avant la requête) n'est jamais repris ; sans perte, le refus reste 409.
     */
    @Test
    void neverTakesOverAnExistingAccountAndKeepsTheConflict() throws Exception {
        UUID withRole = keycloak.createUser(new KeycloakAdmin.NewKeycloakUser("fdj-0101", "Moussa", "Sané", null));
        keycloak.assignRealmRoles(withRole, Set.of(Role.OPERATOR));
        clock.advance(Duration.ofSeconds(5));
        keycloak.loseCreation(ScriptedKeycloakAdmin.LostCreation.AFTER_KEYCLOAK);

        assertThatThrownBy(() -> createAsAdmin(DRIVER_BODY)).hasRootCauseInstanceOf(KeycloakAdminException.class);
        assertThat(keycloak.rolesOf(withRole)).containsExactly(Role.OPERATOR);
        assertThat(keycloak.size()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.users", Integer.class)).isZero();
        assertThat(auditTrail()).containsExactly(
                "CREATE_USER|FAILED|null|null|" + admin, "FIND_USER|SUCCEEDED|" + withRole + "|null|" + admin);

        // Compte de passager ou de tablette, récent : jamais repris, aucun rôle du personnel ajouté.
        for (Role role : List.of(Role.PASSENGER, Role.TABLET)) {
            keycloak.reset();
            UUID other = keycloak.createUser(new KeycloakAdmin.NewKeycloakUser("FDJ-0101", "Moussa", "Sané", null));
            keycloak.assignRealmRoles(other, Set.of(role));
            clock.advance(Duration.ofSeconds(5));
            keycloak.loseCreation(ScriptedKeycloakAdmin.LostCreation.AFTER_KEYCLOAK);
            assertThatThrownBy(() -> createAsAdmin(DRIVER_BODY)).hasRootCauseInstanceOf(KeycloakAdminException.class);
            assertThat(keycloak.rolesOf(other)).containsExactly(role);
            assertThat(keycloak.size()).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.users", Integer.class)).isZero();
        }

        // Sans rôle, mais créé plus d'une minute avant la requête : pas davantage repris.
        keycloak.reset();
        UUID older = keycloak.createUser(new KeycloakAdmin.NewKeycloakUser("FDJ-0101", "Moussa", "Sané", null));
        clock.advance(Duration.ofMinutes(2));
        keycloak.loseCreation(ScriptedKeycloakAdmin.LostCreation.AFTER_KEYCLOAK);
        assertThatThrownBy(() -> createAsAdmin(DRIVER_BODY)).hasRootCauseInstanceOf(KeycloakAdminException.class);
        assertThat(keycloak.rolesOf(older)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.users", Integer.class)).isZero();

        // Réponse lue : le conflit reste 409, sans recherche.
        keycloak.loseCreation(ScriptedKeycloakAdmin.LostCreation.NONE);
        createAsAdmin(DRIVER_BODY)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMPLOYEE_NUMBER_ALREADY_EXISTS"));
        assertThat(keycloak.rolesOf(older)).isEmpty();
        assertThat(auditTrail().get(auditTrail().size() - 1)).isEqualTo("CREATE_USER|FAILED|null|null|" + admin);
    }

    /** Réponse perdue et recherche en échec : erreur serveur, aucun compte local, signalement pour vérification. */
    @Test
    void failsWithoutLocalAccountWhenTheSearchFailsToo(CapturedOutput output) throws Exception {
        UUID key = UUID.randomUUID();
        keycloak.loseCreation(ScriptedKeycloakAdmin.LostCreation.AFTER_KEYCLOAK);
        keycloak.failSearch(true);

        Throwable thrown = catchThrowable(() -> createAsAdmin(DRIVER_BODY, key));

        assertThat(thrown).hasRootCauseInstanceOf(KeycloakAdminException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.users", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.account_idempotent_requests", Integer.class))
                .isZero();
        // Le compte reste dans Keycloak, sans rôle : procédure de la réserve R7 (README).
        assertThat(keycloak.size()).isEqualTo(1);
        assertThat(auditTrail()).containsExactly(
                "CREATE_USER|FAILED|null|null|" + admin, "FIND_USER|FAILED|null|null|" + admin);
        assertThat(output.getAll())
                .contains("recherche impossible")
                .doesNotContain(DRIVER_PHONE, "FDJ-0101", "Moussa", "Sané");
    }

    // ---------------------------------------------------------------- idempotence

    @Test
    void replaysTheSameCreationWithoutCreatingASecondAccount() throws Exception {
        UUID key = UUID.randomUUID();
        String first = createAsAdmin(DRIVER_BODY, key)
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        clock.advance(Duration.ofMinutes(1));
        String second = createAsAdmin(DRIVER_BODY, key)
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat((String) JsonPath.read(second, "$.id")).isEqualTo(JsonPath.read(first, "$.id"));
        assertThat((String) JsonPath.read(second, "$.createdAt")).isEqualTo("2026-11-10T06:00:00.123Z");
        assertThat(keycloak.size()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.users", Integer.class)).isEqualTo(1);
        assertThat(auditTrail()).hasSize(2);
    }

    @Test
    void refusesAKeyReusedForAnotherBody() throws Exception {
        UUID key = UUID.randomUUID();
        createAsAdmin(DRIVER_BODY, key).andExpect(status().isCreated());

        createAsAdmin(STAFF_BODY, key)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        assertThat(keycloak.size()).isEqualTo(1);
    }

    @Test
    void memorizesABusinessRefusal() throws Exception {
        createAsAdmin(DRIVER_BODY).andExpect(status().isCreated());
        UUID key = UUID.randomUUID();
        String duplicate = DRIVER_BODY.replace("+221770000201", "+221770000209");

        createAsAdmin(duplicate, key)
                .andExpect(status().isConflict())
                .andExpect(header().doesNotExist("Idempotent-Replayed"));
        createAsAdmin(duplicate, key)
                .andExpect(status().isConflict())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.code").value("EMPLOYEE_NUMBER_ALREADY_EXISTS"));
    }

    @Test
    void doesNotMemorizeAKeycloakFailure() throws Exception {
        UUID key = UUID.randomUUID();
        keycloak.failRoleAssignment(true);
        assertThatThrownBy(() -> createAsAdmin(DRIVER_BODY, key))
                .hasRootCauseInstanceOf(KeycloakAdminException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.account_idempotent_requests", Integer.class))
                .isZero();

        keycloak.failRoleAssignment(false);
        createAsAdmin(DRIVER_BODY, key)
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist("Idempotent-Replayed"));
        assertThat(keycloak.size()).isEqualTo(1);
    }

    @Test
    void rejectsAKeyThatIsNotAUuid() throws Exception {
        mvc.perform(post(USERS)
                        .header(HttpHeaders.AUTHORIZATION, bearer("ADMIN", admin))
                        .header(KEY, "pas-un-uuid")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(DRIVER_BODY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertNothingCreated();
    }

    // ---------------------------------------------------------------- getUser et listUsers

    @Test
    void readsAnAccount() throws Exception {
        UUID id = createdId(DRIVER_BODY);

        getAsAdmin(USERS + "/" + id)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.driverProfile.employeeNumber").value("FDJ-0101"));
    }

    @Test
    void doesNotFindAnUnknownAccountNorAPassenger() throws Exception {
        UUID passenger = insertPassenger("+221770000299");

        getAsAdmin(USERS + "/" + UUID.randomUUID())
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        getAsAdmin(USERS + "/" + passenger).andExpect(status().isNotFound());
        getAsAdmin(USERS + "/pas-un-uuid")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    void listsStaffAccountsNewestFirstWithACursor() throws Exception {
        insertPassenger("+221770000299");
        UUID driver = createdId(DRIVER_BODY);
        clock.advance(Duration.ofMinutes(1));
        UUID staff = createdId(STAFF_BODY);
        clock.advance(Duration.ofMinutes(1));
        UUID admin2 = createdId("""
                {"phoneNumber":"+221770000206","firstName":"Fatou","lastName":"Coly","roles":["ADMIN"]}""");

        String first = getAsAdmin(USERS + "?limit=2")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.items[0].id").value(admin2.toString()))
                .andExpect(jsonPath("$.items[1].id").value(staff.toString()))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String cursor = JsonPath.read(first, "$.nextCursor");
        assertThat(cursor).isNotBlank();

        getAsAdmin(USERS + "?limit=2&cursor=" + cursor)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].id").value(driver.toString()))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));

        getAsAdmin(USERS + "?role=DRIVER")
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].id").value(driver.toString()));
        getAsAdmin(USERS + "?role=OPERATOR&enabled=true")
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].id").value(staff.toString()));
        getAsAdmin(USERS + "?enabled=false").andExpect(jsonPath("$.items", hasSize(0)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidListParameters")
    void rejectsInvalidListParameters(String query, String field) throws Exception {
        getAsAdmin(USERS + query)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors[0].field").value(field));
    }

    static Stream<Arguments> invalidListParameters() {
        return Stream.of(
                Arguments.of("?role=PASSENGER", "role"),
                Arguments.of("?role=inconnu", "role"),
                Arguments.of("?limit=0", "limit"),
                Arguments.of("?limit=101", "limit"),
                Arguments.of("?limit=abc", "limit"),
                Arguments.of("?enabled=peut-etre", "enabled"),
                Arguments.of("?cursor=pas-un-curseur", "cursor"));
    }

    // ---------------------------------------------------------------- outils

    private static String staff(String override) {
        String key = override.substring(1, override.indexOf('"', 1));
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("phoneNumber", "\"+221770000202\"");
        fields.put("firstName", "\"Awa\"");
        fields.put("lastName", "\"Diatta\"");
        fields.put("roles", "[\"OPERATOR\"]");
        fields.put(key, override.substring(override.indexOf(':') + 1));
        StringBuilder json = new StringBuilder("{");
        fields.forEach((name, value) -> json.append(json.length() > 1 ? "," : "")
                .append('"').append(name).append("\":").append(value));
        return json.append('}').toString();
    }

    private static String driver(String driverProfile) {
        return "{\"phoneNumber\":\"+221770000203\",\"firstName\":\"Ibou\",\"lastName\":\"Badji\","
                + "\"roles\":[\"DRIVER\"],\"driverProfile\":" + driverProfile + "}";
    }

    private ResultActions createAsAdmin(String body) throws Exception {
        return createAsAdmin(body, null);
    }

    private ResultActions createAsAdmin(String body, UUID key) throws Exception {
        MockHttpServletRequestBuilder request = post(USERS)
                .header(HttpHeaders.AUTHORIZATION, bearer("ADMIN", admin))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
        if (key != null) {
            request.header(KEY, key.toString());
        }
        return mvc.perform(request);
    }

    private UUID createdId(String body) throws Exception {
        String response = createAsAdmin(body)
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return UUID.fromString(JsonPath.read(response, "$.id"));
    }

    private ResultActions getAsAdmin(String path) throws Exception {
        return mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, bearer("ADMIN", admin)));
    }

    private static String bearer(String role, UUID subject) {
        return TestTokens.tokenFor(role).subject(subject.toString()).bearer();
    }

    /** Un compte passager seul, écrit directement (aucune route de cette partie ne crée de passager). */
    private UUID insertPassenger(String phone) {
        UUID id = UUID.randomUUID();
        Timestamp at = Timestamp.from(START.minus(Duration.ofDays(1)));
        jdbc.update("INSERT INTO fidju.users (id, phone_number, first_name, last_name, roles, enabled, created_at,"
                        + " created_by_id, updated_at, updated_by_id)"
                        + " VALUES (?, ?, 'Passager', 'Test', ARRAY['PASSENGER']::varchar(20)[], true, ?, ?, ?, ?)",
                id, phone, at, id, at, id);
        return id;
    }

    /** Lignes du journal d'audit : action|résultat|cible|rôles|auteur, dans l'ordre d'écriture. */
    private List<String> auditTrail() {
        return jdbc.query(
                "SELECT action, outcome, target_user_id, array_to_string(roles, ',') AS roles, actor_id"
                        + " FROM fidju.keycloak_admin_calls ORDER BY occurred_at, id",
                (rs, row) -> rs.getString("action") + "|" + rs.getString("outcome") + "|"
                        + rs.getString("target_user_id") + "|" + rs.getString("roles") + "|"
                        + rs.getString("actor_id"));
    }

    private void assertNothingCreated() {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.users", Integer.class)).isZero();
        assertThat(keycloak.size()).isZero();
    }
}
