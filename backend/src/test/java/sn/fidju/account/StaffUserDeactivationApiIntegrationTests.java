package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Désactivation et réactivation d'un compte (L1-ACC-02, {@code deactivateUser} et {@code activateUser}) de bout en bout
 * dans le cœur : jetons signés localement et contrôles réels de la sécurité, contrôleur, idempotence, service, journal
 * d'audit Keycloak, refus des jetons d'un compte désactivé ({@code 403 ACCOUNT_DISABLED}) et vraie base PostgreSQL
 * (Testcontainers). Le chauffeur en course est lu par les vrais modules Chauffeurs et Courses (service et course écrits
 * directement en base). Keycloak est simulé par {@link ScriptedKeycloakAdmin}.
 *
 * <p><strong>Données de test fictives</strong> : numéros, noms, matricules et permis inventés.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({
    TestJwtDecoderConfiguration.class,
    TestDatabaseConfiguration.class,
    StaffUserDeactivationApiIntegrationTests.KeycloakAndClock.class
})
@ExtendWith(OutputCaptureExtension.class)
class StaffUserDeactivationApiIntegrationTests {

    private static final String USERS = "/api/v1/admin/users";
    private static final String KEY = "Idempotency-Key";
    private static final Instant START = Instant.parse("2026-11-10T06:00:00.123Z");

    private static final String DRIVER_BODY = """
            {"phoneNumber":"+221770000301","firstName":"Prénom","lastName":"Fictif","language":"fr",
             "roles":["DRIVER"],"driverProfile":{"employeeNumber":"FDJ-0301","licenseNumber":"ZG-PERMIS-0301"}}""";
    private static final String ADMIN_BODY = """
            {"phoneNumber":"+221770000302","firstName":"Autre","lastName":"Fictive","roles":["ADMIN"]}""";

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
        MutableClock deactivationTestClock() {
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

    private final List<UUID> rides = new ArrayList<>();
    private final List<UUID> shifts = new ArrayList<>();
    private final List<UUID> vehicles = new ArrayList<>();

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
        for (UUID ride : rides) {
            jdbc.update("DELETE FROM fidju.ride_events WHERE ride_id = ?", ride);
            jdbc.update("DELETE FROM fidju.rides WHERE id = ?", ride);
        }
        for (UUID shift : shifts) {
            jdbc.update("DELETE FROM fidju.cash_handovers WHERE shift_id = ?", shift);
            jdbc.update("DELETE FROM fidju.shifts WHERE id = ?", shift);
        }
        for (UUID vehicle : vehicles) {
            TestDatabase.owner().update("DELETE FROM fidju.odometer_readings WHERE vehicle_id = ?", vehicle);
            jdbc.update("DELETE FROM fidju.vehicles WHERE id = ?", vehicle);
        }
        deleteAll();
        keycloak.reset();
    }

    private void deleteAll() {
        jdbc.update("DELETE FROM fidju.keycloak_admin_calls");
        jdbc.update("DELETE FROM fidju.account_idempotent_requests");
        jdbc.update("DELETE FROM fidju.user_driver_profiles");
        jdbc.update("DELETE FROM fidju.users");
    }

    // ---------------------------------------------------------------- rôles (x-roles du contrat : ADMIN seul)

    static Stream<Arguments> operationsAndOtherRoles() {
        return Stream.of("deactivate", "activate").flatMap(operation -> Stream.of(
                        "PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "TABLET")
                .map(role -> Arguments.of(operation, role)));
    }

    @ParameterizedTest(name = "{0} refusé à {1}")
    @MethodSource("operationsAndOtherRoles")
    void bothOperationsAreReservedToAdmin(String operation, String role) throws Exception {
        UUID driver = createdId(DRIVER_BODY);
        mvc.perform(post(USERS + "/" + driver + "/" + operation)
                        .header(HttpHeaders.AUTHORIZATION, bearer(role, UUID.randomUUID()))
                        .header(KEY, UUID.randomUUID().toString()))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        assertThat(enabledInDirectory(driver)).isTrue();
        assertThat(keycloak.isEnabled(driver)).isTrue();
        assertThat(storedResponses()).isZero();
    }

    @ParameterizedTest(name = "{0} sans jeton")
    @ValueSource(strings = {"deactivate", "activate"})
    void bothOperationsRequireAToken(String operation) throws Exception {
        mvc.perform(post(USERS + "/" + UUID.randomUUID() + "/" + operation))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    // ---------------------------------------------------------------- désactivation et réactivation

    @Test
    void deactivatesThenReactivatesADriver(CapturedOutput output) throws Exception {
        UUID driver = createdId(DRIVER_BODY);
        clock.advance(Duration.ofMinutes(5));

        asAdmin(post(USERS + "/" + driver + "/deactivate"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.id").value(driver.toString()))
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.roles[0]").value("DRIVER"))
                .andExpect(jsonPath("$.driverProfile.employeeNumber").value("FDJ-0301"))
                .andExpect(jsonPath("$.createdAt").value("2026-11-10T06:00:00.123Z"));

        // Compte local : inactif, avec l'auteur et l'heure de la modification.
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT enabled, updated_at, updated_by_id FROM fidju.users WHERE id = ?", driver);
        assertThat(row.get("enabled")).isEqualTo(false);
        assertThat(((Timestamp) row.get("updated_at")).toInstant()).isEqualTo(START.plus(Duration.ofMinutes(5)));
        assertThat(row.get("updated_by_id")).isEqualTo(admin);
        // Keycloak : compte désactivé et sessions révoquées.
        assertThat(keycloak.isEnabled(driver)).isFalse();
        assertThat(keycloak.logoutsOf(driver)).isEqualTo(1);
        // Liste des comptes inactifs.
        asAdmin(get(USERS + "?enabled=false"))
                .andExpect(jsonPath("$.items[0].id").value(driver.toString()));

        clock.advance(Duration.ofMinutes(5));
        asAdmin(post(USERS + "/" + driver + "/activate"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(driver.toString()))
                .andExpect(jsonPath("$.enabled").value(true));
        assertThat(enabledInDirectory(driver)).isTrue();
        assertThat(keycloak.isEnabled(driver)).isTrue();
        assertThat(keycloak.logoutsOf(driver)).isEqualTo(1);

        // Journal d'audit (qui, quand, compte visé, action) : création, désactivation, révocation, réactivation.
        assertThat(auditTrail()).containsExactly(
                "CREATE_USER|SUCCEEDED|" + driver + "|" + admin + "|" + START,
                "ASSIGN_REALM_ROLES|SUCCEEDED|" + driver + "|" + admin + "|" + START,
                "DISABLE_USER|SUCCEEDED|" + driver + "|" + admin + "|" + START.plus(Duration.ofMinutes(5)),
                "LOGOUT_USER|SUCCEEDED|" + driver + "|" + admin + "|" + START.plus(Duration.ofMinutes(5)),
                "ENABLE_USER|SUCCEEDED|" + driver + "|" + admin + "|" + START.plus(Duration.ofMinutes(10)));

        // Journaux : identifiants seulement ; ni numéro, ni nom, ni matricule, ni permis.
        assertThat(output.getAll())
                .contains(driver.toString())
                .doesNotContain("+221770000301", "FDJ-0301", "ZG-PERMIS-0301", "Fictif");
    }

    /** Compte inconnu, passager seul, ou identifiant qui n'est pas un UUID : {@code 404}, rien n'est appelé. */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"deactivate", "activate"})
    void anUnknownAccountIsNotFound(String operation) throws Exception {
        UUID passenger = insertPassenger("+221770000303");
        for (String id : List.of(UUID.randomUUID().toString(), passenger.toString(), "pas-un-uuid")) {
            asAdmin(post(USERS + "/" + id + "/" + operation))
                    .andExpect(status().isNotFound())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        }
        assertThat(enabledInDirectory(passenger)).isTrue();
        assertThat(auditTrail()).isEmpty();
    }

    /** Chauffeur en course ({@code ACCEPTEE}, {@code SUR_PLACE}, {@code EN_COURSE}) : {@code 409}, rien n'est changé. */
    @ParameterizedTest(name = "course {0}")
    @ValueSource(strings = {"ACCEPTEE", "SUR_PLACE", "EN_COURSE"})
    void aDriverOnARideIsNotDeactivated(String rideStatus) throws Exception {
        UUID driver = createdId(DRIVER_BODY);
        UUID vehicle = insertVehicle();
        insertRide(driver, vehicle, insertShift(driver, vehicle), rideStatus);
        int callsBefore = auditTrail().size();

        asAdmin(post(USERS + "/" + driver + "/deactivate"))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("RIDE_IN_PROGRESS"))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.instance").value(USERS + "/" + driver + "/deactivate"));

        assertThat(enabledInDirectory(driver)).isTrue();
        assertThat(keycloak.isEnabled(driver)).isTrue();
        assertThat(keycloak.logoutsOf(driver)).isZero();
        assertThat(auditTrail()).hasSize(callsBefore);
    }

    /** Course terminée, ou service ouvert sans course : le chauffeur est désactivé. */
    @Test
    void aDriverWhoseRideIsOverIsDeactivated() throws Exception {
        UUID driver = createdId(DRIVER_BODY);
        UUID vehicle = insertVehicle();
        insertRide(driver, vehicle, insertShift(driver, vehicle), "TERMINEE");

        asAdmin(post(USERS + "/" + driver + "/deactivate"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false));
        assertThat(keycloak.isEnabled(driver)).isFalse();
    }

    // ---------------------------------------------------------------- refus des jetons d'un compte désactivé

    /**
     * Jeton encore valable d'un compte désactivé : {@code 403 ACCOUNT_DISABLED} sur toute route, avant le contrôle de la
     * tablette et du rôle ; accepté de nouveau après la réactivation.
     */
    @Test
    void theTokensOfADisabledAccountAreRefusedUntilItIsReactivated() throws Exception {
        UUID otherAdmin = createdId(ADMIN_BODY);
        UUID driver = createdId(DRIVER_BODY);
        mvc.perform(get(USERS).header(HttpHeaders.AUTHORIZATION, bearer("ADMIN", otherAdmin)))
                .andExpect(status().isOk());

        asAdmin(post(USERS + "/" + otherAdmin + "/deactivate")).andExpect(status().isOk());
        asAdmin(post(USERS + "/" + driver + "/deactivate")).andExpect(status().isOk());

        mvc.perform(get(USERS).header(HttpHeaders.AUTHORIZATION, bearer("ADMIN", otherAdmin)))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("ACCOUNT_DISABLED"))
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.instance").value(USERS));
        // Refus avant toute lecture de la clé : rien n'est mémorisé pour l'appelant désactivé.
        mvc.perform(post(USERS + "/" + driver + "/activate")
                        .header(HttpHeaders.AUTHORIZATION, bearer("ADMIN", otherAdmin))
                        .header(KEY, UUID.randomUUID().toString()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCOUNT_DISABLED"));
        assertThat(enabledInDirectory(driver)).isFalse();
        // Chauffeur : refusé avant les contrôles de la tablette appelante.
        mvc.perform(get("/api/v1/driver/shifts/current").header(HttpHeaders.AUTHORIZATION, bearer("DRIVER", driver)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCOUNT_DISABLED"));

        asAdmin(post(USERS + "/" + otherAdmin + "/activate")).andExpect(status().isOk());
        mvc.perform(get(USERS).header(HttpHeaders.AUTHORIZATION, bearer("ADMIN", otherAdmin)))
                .andExpect(status().isOk());
    }

    // ---------------------------------------------------------------- idempotence (Idempotency-Key facultatif)

    @Test
    void aReplayWithTheSameKeyReturnsTheStoredResponseWithoutCallingKeycloakAgain() throws Exception {
        UUID driver = createdId(DRIVER_BODY);
        UUID key = UUID.randomUUID();

        String first = asAdmin(post(USERS + "/" + driver + "/deactivate").header(KEY, key.toString()))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andReturn().getResponse().getContentAsString();
        String replay = asAdmin(post(USERS + "/" + driver + "/deactivate").header(KEY, key.toString()))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andReturn().getResponse().getContentAsString();

        assertThat(JsonPath.<Boolean>read(replay, "$.enabled")).isFalse();
        assertThat(replay).isEqualTo(first);
        assertThat(keycloak.logoutsOf(driver)).isEqualTo(1);
        assertThat(auditTrail()).filteredOn(line -> line.startsWith("DISABLE_USER")).hasSize(1);
    }

    @Test
    void aKeyReusedForAnotherAccountOrAnotherOperationIsRefused() throws Exception {
        UUID driver = createdId(DRIVER_BODY);
        UUID other = createdId(ADMIN_BODY);
        UUID key = UUID.randomUUID();
        asAdmin(post(USERS + "/" + driver + "/deactivate").header(KEY, key.toString())).andExpect(status().isOk());

        asAdmin(post(USERS + "/" + other + "/deactivate").header(KEY, key.toString()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        asAdmin(post(USERS + "/" + driver + "/activate").header(KEY, key.toString()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        assertThat(enabledInDirectory(other)).isTrue();
        assertThat(enabledInDirectory(driver)).isFalse();
    }

    /** Refus métier mémorisé avec la clé ({@code 409}), comme le prévoit le contrat ; une clé neuve est retraitée. */
    @Test
    void aRideInProgressRefusalIsStoredWithTheKey() throws Exception {
        UUID driver = createdId(DRIVER_BODY);
        UUID vehicle = insertVehicle();
        UUID ride = insertRide(driver, vehicle, insertShift(driver, vehicle), "EN_COURSE");
        UUID key = UUID.randomUUID();
        asAdmin(post(USERS + "/" + driver + "/deactivate").header(KEY, key.toString()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RIDE_IN_PROGRESS"));

        jdbc.update("UPDATE fidju.rides SET status = 'TERMINEE' WHERE id = ?", ride);

        asAdmin(post(USERS + "/" + driver + "/deactivate").header(KEY, key.toString()))
                .andExpect(status().isConflict())
                .andExpect(header().string("Idempotent-Replayed", "true"));
        asAdmin(post(USERS + "/" + driver + "/deactivate").header(KEY, UUID.randomUUID().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false));
    }

    @Test
    void anIdempotencyKeyThatIsNotAUuidIsRefused() throws Exception {
        UUID driver = createdId(DRIVER_BODY);
        asAdmin(post(USERS + "/" + driver + "/deactivate").header(KEY, "pas-un-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertThat(enabledInDirectory(driver)).isTrue();
    }

    /**
     * Révocation des sessions en échec après la désactivation dans Keycloak : erreur serveur, rien de mémorisé, mais le
     * compte local est inactif (validé) et ses jetons sont refusés aussitôt ; le renvoi avec la même clé refait la
     * désactivation et la révocation, puis répond {@code 200}.
     */
    @Test
    void aLogoutFailureKeepsTheAccountDisabledAndTheRetryRevokesTheSessions() throws Exception {
        UUID driver = createdId(DRIVER_BODY);
        UUID key = UUID.randomUUID();
        Instant failedAt = START.plus(Duration.ofMinutes(5));
        clock.set(failedAt);
        keycloak.failLogout(true);

        assertThatThrownBy(() -> asAdmin(post(USERS + "/" + driver + "/deactivate").header(KEY, key.toString())))
                .hasRootCauseInstanceOf(KeycloakAdminException.class);
        assertThat(enabledInDirectory(driver)).isFalse();
        assertThat(keycloak.isEnabled(driver)).isFalse();
        assertThat(keycloak.logoutsOf(driver)).isZero();
        assertThat(storedResponses()).isZero();
        assertThat(auditTrail()).endsWith(
                "DISABLE_USER|SUCCEEDED|" + driver + "|" + admin + "|" + failedAt,
                "LOGOUT_USER|FAILED|" + driver + "|" + admin + "|" + failedAt);
        // Jeton encore valable du chauffeur : refusé dès l'échec.
        mvc.perform(get("/api/v1/driver/shifts/current").header(HttpHeaders.AUTHORIZATION, bearer("DRIVER", driver)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCOUNT_DISABLED"));

        keycloak.failLogout(false);
        clock.advance(Duration.ofMinutes(1));
        asAdmin(post(USERS + "/" + driver + "/deactivate").header(KEY, key.toString()))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andExpect(jsonPath("$.enabled").value(false));
        assertThat(keycloak.logoutsOf(driver)).isEqualTo(1);
        assertThat(storedResponses()).isEqualTo(1);
        // Ligne locale non réécrite par le renvoi : heure de la désactivation gardée.
        assertThat(jdbc.queryForObject("SELECT updated_at FROM fidju.users WHERE id = ?", Timestamp.class, driver)
                        .toInstant())
                .isEqualTo(failedAt);
        assertThat(auditTrail()).endsWith(
                "DISABLE_USER|SUCCEEDED|" + driver + "|" + admin + "|" + failedAt.plus(Duration.ofMinutes(1)),
                "LOGOUT_USER|SUCCEEDED|" + driver + "|" + admin + "|" + failedAt.plus(Duration.ofMinutes(1)));
    }

    /** Même échec, sans clé d'idempotence : compte local inactif validé ; un simple renvoi achève la désactivation. */
    @Test
    void aLogoutFailureWithoutAKeyAlsoKeepsTheAccountDisabled() throws Exception {
        UUID driver = createdId(DRIVER_BODY);
        keycloak.failLogout(true);

        assertThatThrownBy(() -> asAdmin(post(USERS + "/" + driver + "/deactivate")))
                .hasRootCauseInstanceOf(KeycloakAdminException.class);
        assertThat(enabledInDirectory(driver)).isFalse();

        keycloak.failLogout(false);
        asAdmin(post(USERS + "/" + driver + "/deactivate"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false));
        assertThat(keycloak.logoutsOf(driver)).isEqualTo(1);
    }

    /**
     * Échec inattendu pendant la révocation des sessions (exception qui n'est pas une
     * {@link KeycloakAdminException}) : traité comme un échec de Keycloak. Erreur serveur, rien de mémorisé, compte
     * local inactif validé et jetons refusés ; le renvoi avec la même clé achève la désactivation.
     */
    @Test
    void anUnexpectedFailureDuringTheKeycloakCallsKeepsTheAccountDisabledAndIsNotStored() throws Exception {
        UUID driver = createdId(DRIVER_BODY);
        UUID key = UUID.randomUUID();
        keycloak.failLogoutUnexpectedly(new IllegalStateException("Échec simulé : erreur inattendue du client."));

        assertThatThrownBy(() -> asAdmin(post(USERS + "/" + driver + "/deactivate").header(KEY, key.toString())))
                .hasStackTraceContaining(IncompleteOperationException.class.getName())
                .hasRootCauseInstanceOf(IllegalStateException.class);
        assertThat(enabledInDirectory(driver)).isFalse();
        assertThat(keycloak.logoutsOf(driver)).isZero();
        assertThat(storedResponses()).isZero();
        assertThat(auditTrail()).anyMatch(line -> line.startsWith("LOGOUT_USER|FAILED|" + driver));
        mvc.perform(get("/api/v1/driver/shifts/current").header(HttpHeaders.AUTHORIZATION, bearer("DRIVER", driver)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCOUNT_DISABLED"));

        keycloak.failLogoutUnexpectedly(null);
        asAdmin(post(USERS + "/" + driver + "/deactivate").header(KEY, key.toString()))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andExpect(jsonPath("$.enabled").value(false));
        assertThat(keycloak.logoutsOf(driver)).isEqualTo(1);
        assertThat(storedResponses()).isEqualTo(1);
    }

    /**
     * Désactivation dans Keycloak en échec (sa réponse a pu être perdue après son traitement) : erreur serveur, rien de
     * mémorisé, compte local inactif gardé, sessions non révoquées ; le renvoi avec la même clé achève la désactivation.
     */
    @Test
    void aKeycloakDisableFailureKeepsTheAccountDisabledLocallyAndIsNotStored() throws Exception {
        UUID driver = createdId(DRIVER_BODY);
        UUID key = UUID.randomUUID();
        keycloak.failEnabledChange(true);

        assertThatThrownBy(() -> asAdmin(post(USERS + "/" + driver + "/deactivate").header(KEY, key.toString())))
                .hasRootCauseInstanceOf(KeycloakAdminException.class);
        assertThat(enabledInDirectory(driver)).isFalse();
        assertThat(keycloak.logoutsOf(driver)).isZero();
        assertThat(storedResponses()).isZero();
        assertThat(auditTrail()).anyMatch(line -> line.startsWith("DISABLE_USER|FAILED|" + driver));
        assertThat(auditTrail()).noneMatch(line -> line.startsWith("LOGOUT_USER"));

        keycloak.failEnabledChange(false);
        asAdmin(post(USERS + "/" + driver + "/deactivate").header(KEY, key.toString()))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andExpect(jsonPath("$.enabled").value(false));
        assertThat(keycloak.isEnabled(driver)).isFalse();
        assertThat(keycloak.logoutsOf(driver)).isEqualTo(1);
    }

    /** Réactivation en échec dans Keycloak : erreur serveur, rien de mémorisé, compte local toujours inactif. */
    @Test
    void aKeycloakFailureOnActivationLeavesTheAccountDisabledAndIsNotStored() throws Exception {
        UUID driver = createdId(DRIVER_BODY);
        asAdmin(post(USERS + "/" + driver + "/deactivate")).andExpect(status().isOk());
        keycloak.failEnabledChange(true);

        assertThatThrownBy(() -> asAdmin(post(USERS + "/" + driver + "/activate")
                        .header(KEY, UUID.randomUUID().toString())))
                .hasRootCauseInstanceOf(KeycloakAdminException.class);
        assertThat(enabledInDirectory(driver)).isFalse();
        assertThat(storedResponses()).isZero();
        assertThat(auditTrail()).anyMatch(line -> line.startsWith("ENABLE_USER|FAILED|" + driver));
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

    private boolean enabledInDirectory(UUID id) {
        return Boolean.TRUE.equals(
                jdbc.queryForObject("SELECT enabled FROM fidju.users WHERE id = ?", Boolean.class, id));
    }

    private int storedResponses() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.account_idempotent_requests", Integer.class);
    }

    /** Lignes du journal d'audit : action|résultat|cible|auteur|heure, dans l'ordre d'écriture. */
    private List<String> auditTrail() {
        return jdbc.query(
                "SELECT action, outcome, target_user_id, actor_id, occurred_at FROM fidju.keycloak_admin_calls"
                        + " ORDER BY occurred_at, id",
                (rs, row) -> rs.getString("action") + "|" + rs.getString("outcome") + "|"
                        + rs.getString("target_user_id") + "|" + rs.getString("actor_id") + "|"
                        + rs.getTimestamp("occurred_at").toInstant());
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

    private UUID insertVehicle() {
        UUID id = UUID.randomUUID();
        String plate = "ZG-D" + ThreadLocalRandom.current().nextInt(100_000, 1_000_000);
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, fleet_number, model, seat_capacity, odometer_km, status,"
                        + " created_at) VALUES (?, ?, NULL, 'Modèle fictif', 3, 1000, 'ACTIVE', now())",
                id,
                plate);
        vehicles.add(id);
        return id;
    }

    /** Service ouvert du chauffeur, écrit directement. */
    private UUID insertShift(UUID driver, UUID vehicle) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                        + " VALUES (?, ?, ?, 'OPEN', '2026-11-10T05:00:00Z'::timestamptz, 1000)",
                id,
                driver,
                vehicle);
        shifts.add(id);
        return id;
    }

    /** Course saisie par l'opérateur, écrite directement (même forme que {@code DriverListApiIntegrationTests}). */
    private UUID insertRide(UUID driver, UUID vehicle, UUID shift, String status) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        boolean started = status.equals("EN_COURSE") || status.equals("TERMINEE");
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, customer_phone, customer_name, customer_language, price_estimate_id,"
                        + " created_at, started_at) VALUES (?, 'OPERATEUR', ?, 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH', ?, ?, 'fr', ?,"
                        + " '2026-11-10T05:30:00Z'::timestamptz, CASE WHEN ? THEN now() END)",
                id,
                status,
                driver,
                vehicle,
                shift,
                fare,
                "+221700000399",
                "Client Fictif",
                UUID.randomUUID(),
                started);
        rides.add(id);
        return id;
    }
}
