package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withCreatedEntity;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withNoContent;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.net.SocketTimeoutException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * Client d'administration Keycloak face à un Keycloak simulé ({@link MockRestServiceServer}) : requêtes envoyées
 * (adresses, jeton du compte de service, corps), lecture des réponses, traduction des refus, et absence du secret, du
 * jeton et de tout mot de passe dans les requêtes d'administration, les messages d'erreur et les journaux (C22).
 */
@ExtendWith(OutputCaptureExtension.class)
class KeycloakHttpAdminTests {

    private static final String SECRET = "secret-de-test-a-ne-jamais-journaliser";
    private static final String TOKEN = "jeton-de-test-du-compte-de-service";
    private static final String BASE = "http://keycloak.test/auth";
    private static final String TOKEN_URL = BASE + "/realms/fidju/protocol/openid-connect/token";
    private static final String USERS_URL = BASE + "/admin/realms/fidju/users";
    private static final UUID USER = UUID.fromString("5f0c2a7e-3b1d-4c2a-9e8f-0a1b2c3d4e5f");
    /** Nom d'utilisateur opaque d'un passager : un UUID tiré au hasard, sans lien avec son numéro. */
    private static final String OPAQUE = "0c3e9a52-7b6d-4f1a-9d0e-5a8b2c4d6e01";

    private MockRestServiceServer server;
    private MutableClock clock;
    private KeycloakHttpAdmin admin;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        clock = new MutableClock(Instant.parse("2026-11-10T06:00:00Z"));
        admin = new KeycloakHttpAdmin(builder.build(), properties("keycloak", BASE + "/", SECRET), clock);
    }

    @Test
    void createsAUserWithoutPasswordUnderTheServiceAccountToken() {
        expectToken(TOKEN);
        server.expect(requestTo(USERS_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer " + TOKEN))
                .andExpect(jsonPath("$.username").value("FDJ-0101"))
                .andExpect(jsonPath("$.firstName").value("Moussa"))
                .andExpect(jsonPath("$.lastName").value("Sané"))
                .andExpect(jsonPath("$.email").doesNotExist())
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.credentials").doesNotExist())
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.requiredActions").doesNotExist())
                .andRespond(withCreatedEntity(URI.create(USERS_URL + "/" + USER)));

        UUID id = admin.createUser(new KeycloakAdmin.NewKeycloakUser("FDJ-0101", "Moussa", "Sané", null));

        assertThat(id).isEqualTo(USER);
        server.verify();
    }

    @Test
    void sendsTheEmailUnverified() {
        expectToken(TOKEN);
        server.expect(requestTo(USERS_URL))
                .andExpect(jsonPath("$.email").value("awa@fidju.test"))
                .andExpect(jsonPath("$.emailVerified").value(false))
                .andRespond(withCreatedEntity(URI.create(USERS_URL + "/" + USER)));

        admin.createUser(new KeycloakAdmin.NewKeycloakUser("+221770000202", "Awa", "Diatta", "awa@fidju.test"));
        server.verify();
    }

    @Test
    void translatesAConflictOnTheUsernameOrTheEmail() {
        expectToken(TOKEN);
        server.expect(requestTo(USERS_URL))
                .andRespond(withStatus(HttpStatus.CONFLICT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"errorMessage\":\"User exists with same username\"}"));
        server.expect(requestTo(USERS_URL))
                .andRespond(withStatus(HttpStatus.CONFLICT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"errorMessage\":\"User exists with same email\"}"));

        KeycloakAdmin.NewKeycloakUser user = new KeycloakAdmin.NewKeycloakUser("FDJ-0101", "Moussa", "Sané", "m@x.sn");
        assertThat(failure(() -> admin.createUser(user)).conflict())
                .isEqualTo(KeycloakAdminException.Conflict.USERNAME);
        assertThat(failure(() -> admin.createUser(user)).conflict())
                .isEqualTo(KeycloakAdminException.Conflict.EMAIL);
        server.verify();
    }

    @Test
    void reportsACreationWithoutTheIdentifierOfTheAccountAsAnUnknownOutcome() {
        expectToken(TOKEN);
        server.expect(requestTo(USERS_URL)).andRespond(withStatus(HttpStatus.CREATED));

        KeycloakAdminException failure =
                failure(() -> admin.createUser(new KeycloakAdmin.NewKeycloakUser("u", "A", "B", null)));
        assertThat(failure.outcomeUnknown()).isTrue();
        assertThat(failure.httpStatus()).isEqualTo(201);
        server.verify();
    }

    /** Réponse perdue (délai de lecture, connexion coupée) ou 5xx : Keycloak a pu créer le compte. */
    @Test
    void reportsALostResponseOrAServerErrorAsAnUnknownOutcome() {
        expectToken(TOKEN);
        server.expect(requestTo(USERS_URL)).andRespond(request -> {
            throw new SocketTimeoutException("Read timed out");
        });
        server.expect(requestTo(USERS_URL)).andRespond(withStatus(HttpStatus.BAD_GATEWAY).body("trace " + TOKEN));
        KeycloakAdmin.NewKeycloakUser user = new KeycloakAdmin.NewKeycloakUser("FDJ-0101", "Moussa", "Sané", null);

        KeycloakAdminException timeout = failure(() -> admin.createUser(user));
        KeycloakAdminException serverError = failure(() -> admin.createUser(user));

        assertThat(timeout.outcomeUnknown()).isTrue();
        assertThat(timeout.httpStatus()).isNull();
        assertThat(timeout.conflict()).isNull();
        assertThat(serverError.outcomeUnknown()).isTrue();
        assertThat(serverError.httpStatus()).isEqualTo(502);
        assertThat(serverError.getMessage()).doesNotContain(TOKEN);
        assertThat(serverError.getCause()).isNull();
        server.verify();
    }

    /** Refus 4xx (409 compris) ou jeton refusé : rien n'a été créé, pas de réconciliation. */
    @Test
    void keepsARefusalAsADeterminedOutcome() {
        expectToken(TOKEN);
        server.expect(requestTo(USERS_URL))
                .andRespond(withStatus(HttpStatus.CONFLICT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"errorMessage\":\"User exists with same username\"}"));
        server.expect(requestTo(USERS_URL)).andRespond(withStatus(HttpStatus.BAD_REQUEST));
        KeycloakAdmin.NewKeycloakUser user = new KeycloakAdmin.NewKeycloakUser("FDJ-0101", "Moussa", "Sané", null);

        KeycloakAdminException conflict = failure(() -> admin.createUser(user));
        KeycloakAdminException badRequest = failure(() -> admin.createUser(user));

        assertThat(conflict.conflict()).isEqualTo(KeycloakAdminException.Conflict.USERNAME);
        assertThat(conflict.outcomeUnknown()).isFalse();
        assertThat(badRequest.outcomeUnknown()).isFalse();
        assertThat(badRequest.httpStatus()).isEqualTo(400);
        server.verify();

        // Jeton refusé : la création n'est pas envoyée.
        server.reset();
        clock.advance(Duration.ofHours(1));
        server.expect(requestTo(TOKEN_URL)).andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        assertThat(failure(() -> admin.createUser(user)).outcomeUnknown()).isFalse();
        server.verify();
    }

    @Test
    void findsAUserByExactUsernameWithItsContractRoles() {
        expectToken(TOKEN);
        server.expect(requestTo(USERS_URL + "?exact=true&username=%2B221770000202"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer " + TOKEN))
                .andRespond(withSuccess(
                        "[{\"id\":\"" + USER + "\",\"username\":\"+221770000202\",\"createdTimestamp\":1794290400000,"
                                + "\"firstName\":\"Awa\",\"lastName\":\"Diatta\",\"email\":\"awa@fidju.test\","
                                + "\"enabled\":true,\"access\":{}}]",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo(USERS_URL + "/" + USER + "/role-mappings/realm/composite"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer " + TOKEN))
                .andRespond(withSuccess(
                        "[{\"id\":\"r-default\",\"name\":\"default-roles-fidju\"},"
                                + "{\"id\":\"r-offline\",\"name\":\"offline_access\"},"
                                + "{\"id\":\"r-operator\",\"name\":\"OPERATOR\"}]",
                        MediaType.APPLICATION_JSON));

        KeycloakAdmin.ExistingKeycloakUser found = admin.findUserByUsername("+221770000202").orElseThrow();

        assertThat(found.id()).isEqualTo(USER);
        assertThat(found.createdAt()).isEqualTo(Instant.ofEpochMilli(1794290400000L));
        assertThat(found.firstName()).isEqualTo("Awa");
        assertThat(found.lastName()).isEqualTo("Diatta");
        assertThat(found.email()).isEqualTo("awa@fidju.test");
        assertThat(found.realmRoles()).containsExactly(Role.OPERATOR);
        // Rôle technique lu à part des rôles du contrat ; default-roles-fidju est ignoré.
        assertThat(found.technicalRoles()).containsExactly(TechnicalRole.OFFLINE_ACCESS);
        assertThat(found.enabled()).isTrue();
        assertThat(found.toString()).doesNotContain("Awa", "Diatta", "awa@fidju.test");
        server.verify();
    }

    /** Un compte désactivé, ou dont l'état n'est pas donné, est lu comme inactif (jamais actif par défaut). */
    @Test
    void readsADisabledUserOrAnUnknownStateAsNotEnabled() {
        expectToken(TOKEN);
        for (String state : new String[] {"\"enabled\":false,", ""}) {
            server.expect(requestTo(USERS_URL + "?exact=true&username=%2B221770000203"))
                    .andRespond(withSuccess(
                            "[{\"id\":\"" + USER + "\"," + state + "\"username\":\"+221770000203\"}]",
                            MediaType.APPLICATION_JSON));
            server.expect(requestTo(USERS_URL + "/" + USER + "/role-mappings/realm/composite"))
                    .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));

            assertThat(admin.findUserByUsername("+221770000203").orElseThrow().enabled()).as(state).isFalse();
            server.verify();
            // Nouvelles attentes pour l'état suivant ; le jeton du compte de service est gardé.
            server.reset();
        }
    }

    /**
     * Compte passager : nom d'utilisateur opaque (jamais le numéro), ni prénom, ni nom, ni courriel dans la requête (le
     * passager les renseigne ensuite).
     */
    @Test
    void createsAPassengerAccountWithoutNameNorEmail() {
        expectToken(TOKEN);
        server.expect(requestTo(USERS_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.username").value(OPAQUE))
                .andExpect(content().string(not(containsString("221"))))
                .andExpect(jsonPath("$.firstName").doesNotExist())
                .andExpect(jsonPath("$.lastName").doesNotExist())
                .andExpect(jsonPath("$.email").doesNotExist())
                .andExpect(jsonPath("$.enabled").value(true))
                .andRespond(withCreatedEntity(URI.create(USERS_URL + "/" + USER)));

        UUID id = admin.createUser(new KeycloakAdmin.NewKeycloakUser(OPAQUE, null, null, null));

        assertThat(id).isEqualTo(USER);
        server.verify();
    }

    @Test
    void findsNoUserWhenKeycloakHasNoneWithThatExactUsername() {
        expectToken(TOKEN);
        server.expect(requestTo(USERS_URL + "?exact=true&username=FDJ-0101"))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));
        // Un compte renvoyé sous un autre nom n'est pas retenu.
        server.expect(requestTo(USERS_URL + "?exact=true&username=FDJ-0101"))
                .andRespond(withSuccess(
                        "[{\"id\":\"" + USER + "\",\"username\":\"fdj-01010\"}]", MediaType.APPLICATION_JSON));

        assertThat(admin.findUserByUsername("FDJ-0101")).isEmpty();
        assertThat(admin.findUserByUsername("FDJ-0101")).isEmpty();
        server.verify();
    }

    /**
     * Échec sans réponse (L1-ACC-01, issue #653) : le message de l'exception d'origine reprend l'adresse appelée, donc le
     * numéro cherché. La cause gardée est réduite à des noms de classes, avec la trace de la cause racine ; le conteneur
     * l'écrirait sinon avec la trace d'une exception non traitée.
     */
    @Test
    void keepsNoAddressOrPhoneNumberInTheCauseOfAFailureWithoutResponse() {
        expectToken(TOKEN);
        server.expect(requestTo(USERS_URL + "?exact=true&username=%2B221770001601")).andRespond(request -> {
            throw new java.io.IOException("connexion coupée vers " + request.getURI());
        });

        KeycloakAdminException failure = failure(() -> admin.findUserByUsername("+221770001601"));

        assertThat(failure.httpStatus()).isNull();
        assertThat(failure.getCause()).isNotNull();
        for (Throwable t = failure; t != null; t = t.getCause()) {
            assertThat(String.valueOf(t.getMessage())).doesNotContain("221770001601", "username=", "/users");
        }
        assertThat(failure.getCause().getMessage())
                .contains("ResourceAccessException")
                .contains("java.io.IOException");
        java.io.StringWriter trace = new java.io.StringWriter();
        failure.printStackTrace(new java.io.PrintWriter(trace));
        assertThat(trace.toString()).doesNotContain("221770001601");
        server.verify();
    }

    @Test
    void reportsAFailedSearchWithoutTheResponseBody() {
        expectToken(TOKEN);
        server.expect(requestTo(USERS_URL + "?exact=true&username=FDJ-0101"))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE).body("trace " + TOKEN));

        KeycloakAdminException failure = failure(() -> admin.findUserByUsername("FDJ-0101"));

        assertThat(failure.httpStatus()).isEqualTo(503);
        assertThat(failure.outcomeUnknown()).isFalse();
        assertThat(failure.getMessage()).contains("recherche du compte").doesNotContain(TOKEN, "FDJ-0101");
        assertThat(failure.getCause()).isNull();
        server.verify();
    }

    @Test
    void assignsTheRequestedRealmRolesFromTheAssignableOnes() {
        expectToken(TOKEN);
        String mappings = USERS_URL + "/" + USER + "/role-mappings/realm";
        server.expect(requestTo(mappings + "/available"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer " + TOKEN))
                .andRespond(withSuccess(
                        "[{\"id\":\"r-driver\",\"name\":\"DRIVER\",\"composite\":false},"
                                + "{\"id\":\"r-admin\",\"name\":\"ADMIN\",\"composite\":false},"
                                + "{\"id\":\"r-operator\",\"name\":\"OPERATOR\"}]",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo(mappings))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].id").value("r-driver"))
                .andExpect(jsonPath("$[0].name").value("DRIVER"))
                .andExpect(jsonPath("$[1].id").value("r-operator"))
                .andRespond(withNoContent());

        admin.assignRealmRoles(USER, EnumSet.of(Role.DRIVER, Role.OPERATOR));
        server.verify();
    }

    /** Compte passager : {@code PASSENGER} et {@code offline_access} partent ensemble, en une seule requête. */
    @Test
    void assignsPassengerAndOfflineAccessTogetherInASingleRequest() {
        expectToken(TOKEN);
        String mappings = USERS_URL + "/" + USER + "/role-mappings/realm";
        server.expect(requestTo(mappings + "/available"))
                .andRespond(withSuccess(
                        "[{\"id\":\"r-offline\",\"name\":\"offline_access\"},"
                                + "{\"id\":\"r-passenger\",\"name\":\"PASSENGER\"},"
                                + "{\"id\":\"r-driver\",\"name\":\"DRIVER\"}]",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo(mappings))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer " + TOKEN))
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].id").value("r-passenger"))
                .andExpect(jsonPath("$[0].name").value("PASSENGER"))
                .andExpect(jsonPath("$[1].id").value("r-offline"))
                .andExpect(jsonPath("$[1].name").value("offline_access"))
                .andRespond(withNoContent());

        admin.assignRealmRoles(USER, Set.of(Role.PASSENGER), Set.of(TechnicalRole.OFFLINE_ACCESS));
        server.verify();
    }

    /**
     * Rôle {@code offline_access} absent du royaume : échec qui le nomme, <b>aucune écriture</b> (pas même
     * {@code PASSENGER}) : le test échouerait sur toute requête {@code POST} non attendue.
     */
    @Test
    void refusesEverythingWhenOfflineAccessIsMissingFromTheRealm() {
        expectToken(TOKEN);
        String mappings = USERS_URL + "/" + USER + "/role-mappings/realm";
        server.expect(requestTo(mappings + "/available"))
                .andRespond(withSuccess("[{\"id\":\"r-passenger\",\"name\":\"PASSENGER\"}]",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo(mappings))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() ->
                        admin.assignRealmRoles(USER, Set.of(Role.PASSENGER), Set.of(TechnicalRole.OFFLINE_ACCESS)))
                .isInstanceOf(KeycloakAdminException.class)
                .hasMessageContaining("offline_access")
                .hasMessageNotContaining(USER.toString());
        server.verify();
    }

    /** Compte repris qui a déjà {@code PASSENGER} : seul {@code offline_access} est écrit. */
    @Test
    void assignsOnlyTheMissingRoleOfAResumedPassenger() {
        expectToken(TOKEN);
        String mappings = USERS_URL + "/" + USER + "/role-mappings/realm";
        server.expect(requestTo(mappings + "/available"))
                .andRespond(withSuccess("[{\"id\":\"r-offline\",\"name\":\"offline_access\"}]",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo(mappings))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].name").value("offline_access"))
                .andRespond(withNoContent());

        admin.assignRealmRoles(USER, Set.of(), Set.of(TechnicalRole.OFFLINE_ACCESS));
        server.verify();
    }

    /** Un compte lu sans {@code offline_access} (ni autre rôle technique du royaume) n'a aucun rôle technique. */
    @Test
    void readsNoTechnicalRoleWhenTheAccountHasNone() {
        expectToken(TOKEN);
        server.expect(requestTo(USERS_URL + "?exact=true&username=" + OPAQUE))
                .andRespond(withSuccess(
                        "[{\"id\":\"" + USER + "\",\"username\":\"" + OPAQUE + "\",\"enabled\":true}]",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo(USERS_URL + "/" + USER + "/role-mappings/realm/composite"))
                .andRespond(withSuccess(
                        "[{\"id\":\"r-passenger\",\"name\":\"PASSENGER\"},"
                                + "{\"id\":\"r-uma\",\"name\":\"uma_authorization\"}]",
                        MediaType.APPLICATION_JSON));

        KeycloakAdmin.ExistingKeycloakUser found = admin.findUserByUsername(OPAQUE).orElseThrow();

        assertThat(found.realmRoles()).containsExactly(Role.PASSENGER);
        assertThat(found.technicalRoles()).isEmpty();
        server.verify();
    }

    @Test
    void refusesARoleThatKeycloakDoesNotOffer() {
        expectToken(TOKEN);
        server.expect(requestTo(USERS_URL + "/" + USER + "/role-mappings/realm/available"))
                .andRespond(withSuccess("[{\"id\":\"r-driver\",\"name\":\"DRIVER\"}]", MediaType.APPLICATION_JSON));
        server.expect(requestTo(USERS_URL + "/" + USER + "/role-mappings/realm"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> admin.assignRealmRoles(USER, Set.of(Role.ADMIN)))
                .isInstanceOf(KeycloakAdminException.class)
                .hasMessageContaining("ADMIN");
        server.verify();
    }

    /**
     * Rôle déjà attribué (renvoi d'une modification interrompue) : absent des rôles attribuables, trouvé parmi les rôles
     * attribués, il est ignoré ; les autres sont attribués. Tous déjà attribués : aucune écriture.
     */
    @Test
    void ignoresARoleAlreadyAssigned() {
        String mappings = USERS_URL + "/" + USER + "/role-mappings/realm";
        expectToken(TOKEN);
        server.expect(requestTo(mappings + "/available"))
                .andRespond(withSuccess("[{\"id\":\"r-support\",\"name\":\"SUPPORT\"}]", MediaType.APPLICATION_JSON));
        server.expect(requestTo(mappings))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("[{\"id\":\"r-operator\",\"name\":\"OPERATOR\"}]", MediaType.APPLICATION_JSON));
        server.expect(requestTo(mappings))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].name").value("SUPPORT"))
                .andRespond(withNoContent());
        server.expect(requestTo(mappings + "/available"))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));
        server.expect(requestTo(mappings))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("[{\"id\":\"r-operator\",\"name\":\"OPERATOR\"}]", MediaType.APPLICATION_JSON));

        admin.assignRealmRoles(USER, EnumSet.of(Role.OPERATOR, Role.SUPPORT));
        admin.assignRealmRoles(USER, EnumSet.of(Role.OPERATOR));
        server.verify();
    }

    /** Retrait des rôles : rôles attribués lus, puis seuls ceux demandés et portés envoyés en {@code DELETE}. */
    @Test
    void removesOnlyTheRequestedRolesTheAccountHas() {
        String mappings = USERS_URL + "/" + USER + "/role-mappings/realm";
        expectToken(TOKEN);
        server.expect(requestTo(mappings))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer " + TOKEN))
                .andRespond(withSuccess("[{\"id\":\"r-driver\",\"name\":\"DRIVER\"},"
                        + "{\"id\":\"r-default\",\"name\":\"default-roles-fidju\"},"
                        + "{\"id\":\"r-support\",\"name\":\"SUPPORT\"}]", MediaType.APPLICATION_JSON));
        server.expect(requestTo(mappings))
                .andExpect(method(HttpMethod.DELETE))
                .andExpect(header("Authorization", "Bearer " + TOKEN))
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value("r-driver"))
                .andExpect(jsonPath("$[0].name").value("DRIVER"))
                .andRespond(withNoContent());
        // Aucun des rôles demandés n'est porté : aucune écriture.
        server.expect(requestTo(mappings))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("[{\"id\":\"r-support\",\"name\":\"SUPPORT\"}]", MediaType.APPLICATION_JSON));
        server.expect(requestTo(mappings))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withStatus(HttpStatus.NOT_FOUND).body("trace " + TOKEN));

        admin.removeRealmRoles(USER, EnumSet.of(Role.DRIVER, Role.ADMIN));
        admin.removeRealmRoles(USER, EnumSet.of(Role.ADMIN));
        KeycloakAdminException unknown = failure(() -> admin.removeRealmRoles(USER, EnumSet.of(Role.ADMIN)));
        assertThat(unknown.httpStatus()).isEqualTo(404);
        assertThat(unknown.getMessage()).doesNotContain(TOKEN);
        server.verify();
    }

    /**
     * Modification (L1-ACC-02, {@code updateUser}) : le compte est lu, puis renvoyé entier avec les seuls champs
     * demandés changés ; l'état actif et les attributs restent ; aucun mot de passe n'est envoyé. Le nom d'utilisateur
     * changé est relu.
     */
    @Test
    void updatesAUserBySendingBackItsWholeRepresentationAndChecksTheUsername() {
        expectToken(TOKEN);
        server.expect(requestTo(USERS_URL + "/" + USER))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"id\":\"" + USER + "\",\"username\":\"fdj-0101\",\"firstName\":\"Moussa\","
                        + "\"lastName\":\"Sané\",\"email\":\"m@fidju.test\",\"emailVerified\":true,\"enabled\":false,"
                        + "\"attributes\":{\"cle\":[\"valeur\"]}}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(USERS_URL + "/" + USER))
                .andExpect(method(HttpMethod.PUT))
                .andExpect(header("Authorization", "Bearer " + TOKEN))
                .andExpect(jsonPath("$.username").value("FDJ-0199"))
                .andExpect(jsonPath("$.firstName").value("Moussa"))
                .andExpect(jsonPath("$.lastName").value("Diatta"))
                .andExpect(jsonPath("$.email").value("m@fidju.test"))
                .andExpect(jsonPath("$.emailVerified").value(true))
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.attributes.cle[0]").value("valeur"))
                .andExpect(jsonPath("$.credentials").doesNotExist())
                .andExpect(jsonPath("$.password").doesNotExist())
                .andRespond(withNoContent());
        server.expect(requestTo(USERS_URL + "/" + USER))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"id\":\"" + USER + "\",\"username\":\"fdj-0199\"}",
                        MediaType.APPLICATION_JSON));

        admin.updateUser(USER, new KeycloakAdmin.UserChange("FDJ-0199", null, "Diatta", false, null));
        server.verify();
    }

    /** Courriel effacé : envoyé vide (Keycloak ignore un champ nul) et non vérifié ; aucune relecture sans nom changé. */
    @Test
    void clearsTheEmailWithAnEmptyValue() {
        expectToken(TOKEN);
        server.expect(requestTo(USERS_URL + "/" + USER))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"id\":\"" + USER + "\",\"username\":\"+221770000202\","
                        + "\"email\":\"a@fidju.test\",\"emailVerified\":true}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(USERS_URL + "/" + USER))
                .andExpect(method(HttpMethod.PUT))
                .andExpect(jsonPath("$.email").value(""))
                .andExpect(jsonPath("$.emailVerified").value(false))
                .andExpect(jsonPath("$.username").value("+221770000202"))
                .andRespond(withNoContent());

        admin.updateUser(USER, new KeycloakAdmin.UserChange(null, null, null, true, null));
        admin.updateUser(USER, new KeycloakAdmin.UserChange(null, null, null, false, null));
        server.verify();
    }

    /**
     * Royaume qui n'autorise pas la modification du nom d'utilisateur ({@code editUsernameAllowed}) : Keycloak garde
     * l'ancien sans erreur ; la relecture le voit et l'appel échoue.
     */
    @Test
    void failsWhenKeycloakKeepsTheOldUsername() {
        expectToken(TOKEN);
        server.expect(requestTo(USERS_URL + "/" + USER))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"id\":\"" + USER + "\",\"username\":\"fdj-0101\"}",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo(USERS_URL + "/" + USER))
                .andExpect(method(HttpMethod.PUT))
                .andRespond(withNoContent());
        server.expect(requestTo(USERS_URL + "/" + USER))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"id\":\"" + USER + "\",\"username\":\"fdj-0101\"}",
                        MediaType.APPLICATION_JSON));

        KeycloakAdminException failure =
                failure(() -> admin.updateUser(USER, new KeycloakAdmin.UserChange("FDJ-0199", null, null, false, null)));
        assertThat(failure.getMessage()).contains("editUsernameAllowed").doesNotContain("0199", "0101");
        assertThat(failure.conflict()).isNull();
        server.verify();
    }

    @Test
    void translatesAConflictOnUpdateAndReportsOtherFailuresWithoutTheResponseBody() {
        expectToken(TOKEN);
        for (String message : new String[] {"User exists with same username", "User exists with same email"}) {
            server.expect(requestTo(USERS_URL + "/" + USER))
                    .andExpect(method(HttpMethod.GET))
                    .andRespond(withSuccess("{\"id\":\"" + USER + "\"}", MediaType.APPLICATION_JSON));
            server.expect(requestTo(USERS_URL + "/" + USER))
                    .andExpect(method(HttpMethod.PUT))
                    .andRespond(withStatus(HttpStatus.CONFLICT)
                            .contentType(MediaType.APPLICATION_JSON)
                            .body("{\"errorMessage\":\"" + message + "\"}"));
        }
        server.expect(requestTo(USERS_URL + "/" + USER))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"id\":\"" + USER + "\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(USERS_URL + "/" + USER))
                .andExpect(method(HttpMethod.PUT))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE).body("trace " + TOKEN));

        KeycloakAdmin.UserChange change = new KeycloakAdmin.UserChange("x", null, null, true, "x@fidju.test");
        assertThat(failure(() -> admin.updateUser(USER, change)).conflict())
                .isEqualTo(KeycloakAdminException.Conflict.USERNAME);
        assertThat(failure(() -> admin.updateUser(USER, change)).conflict())
                .isEqualTo(KeycloakAdminException.Conflict.EMAIL);
        KeycloakAdminException unavailable = failure(() -> admin.updateUser(USER, change));
        assertThat(unavailable.httpStatus()).isEqualTo(503);
        assertThat(unavailable.getMessage()).doesNotContain(TOKEN);
        server.verify();
    }

    @Test
    void deletesAUserAndToleratesAnAccountAlreadyGone() {
        expectToken(TOKEN);
        server.expect(requestTo(USERS_URL + "/" + USER)).andExpect(method(HttpMethod.DELETE)).andRespond(withNoContent());
        server.expect(requestTo(USERS_URL + "/" + USER))
                .andExpect(method(HttpMethod.DELETE))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));
        server.expect(requestTo(USERS_URL + "/" + USER))
                .andExpect(method(HttpMethod.DELETE))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

        admin.deleteUser(USER);
        admin.deleteUser(USER);
        KeycloakAdminException failure = failure(() -> admin.deleteUser(USER));
        assertThat(failure.httpStatus()).isEqualTo(503);
        server.verify();
    }

    /**
     * Désactivation (L1-ACC-02) : le compte est lu, puis renvoyé entier avec le seul champ {@code enabled} changé, pour
     * qu'aucun autre champ (nom, courriel, attributs) ne soit effacé ; aucun mot de passe n'est envoyé.
     */
    @Test
    void disablesAUserBySendingBackItsWholeRepresentation() {
        expectToken(TOKEN);
        server.expect(requestTo(USERS_URL + "/" + USER))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer " + TOKEN))
                .andRespond(withSuccess("{\"id\":\"" + USER + "\",\"username\":\"fdj-0101\",\"firstName\":\"Moussa\","
                        + "\"lastName\":\"Sané\",\"enabled\":true,\"attributes\":{\"cle\":[\"valeur\"]}}",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo(USERS_URL + "/" + USER))
                .andExpect(method(HttpMethod.PUT))
                .andExpect(header("Authorization", "Bearer " + TOKEN))
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.username").value("fdj-0101"))
                .andExpect(jsonPath("$.firstName").value("Moussa"))
                .andExpect(jsonPath("$.lastName").value("Sané"))
                .andExpect(jsonPath("$.attributes.cle[0]").value("valeur"))
                .andExpect(jsonPath("$.credentials").doesNotExist())
                .andExpect(jsonPath("$.password").doesNotExist())
                .andRespond(withNoContent());

        admin.setEnabled(USER, false);
        server.verify();
    }

    /** Compte déjà dans l'état demandé : aucune écriture. */
    @Test
    void doesNotWriteAUserAlreadyInTheRequestedState() {
        expectToken(TOKEN);
        server.expect(requestTo(USERS_URL + "/" + USER))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"id\":\"" + USER + "\",\"enabled\":true}", MediaType.APPLICATION_JSON));

        admin.setEnabled(USER, true);
        server.verify();
    }

    /** Réactivation : même lecture, {@code enabled} remis à vrai. */
    @Test
    void enablesAUser() {
        expectToken(TOKEN);
        server.expect(requestTo(USERS_URL + "/" + USER))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"id\":\"" + USER + "\",\"enabled\":false}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(USERS_URL + "/" + USER))
                .andExpect(method(HttpMethod.PUT))
                .andExpect(jsonPath("$.enabled").value(true))
                .andRespond(withNoContent());

        admin.setEnabled(USER, true);
        server.verify();
    }

    /** Compte inconnu de Keycloak, ou échec de l'écriture : refus avec le statut, sans le corps de la réponse. */
    @Test
    void reportsAnUnknownAccountOrAFailedUpdateWithoutTheResponseBody() {
        expectToken(TOKEN);
        server.expect(requestTo(USERS_URL + "/" + USER))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withStatus(HttpStatus.NOT_FOUND).body("trace " + TOKEN));
        server.expect(requestTo(USERS_URL + "/" + USER))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"id\":\"" + USER + "\",\"enabled\":true}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(USERS_URL + "/" + USER))
                .andExpect(method(HttpMethod.PUT))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE).body("trace " + TOKEN));

        KeycloakAdminException unknown = failure(() -> admin.setEnabled(USER, false));
        assertThat(unknown.httpStatus()).isEqualTo(404);
        assertThat(unknown.getMessage()).doesNotContain(TOKEN);
        KeycloakAdminException failed = failure(() -> admin.setEnabled(USER, false));
        assertThat(failed.httpStatus()).isEqualTo(503);
        assertThat(failed.getMessage()).doesNotContain(TOKEN);
        server.verify();
    }

    /** Révocation des sessions : {@code POST .../users/{id}/logout}, sans corps. */
    @Test
    void logsOutAllSessionsOfAUser() {
        expectToken(TOKEN);
        server.expect(requestTo(USERS_URL + "/" + USER + "/logout"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer " + TOKEN))
                .andRespond(withNoContent());
        server.expect(requestTo(USERS_URL + "/" + USER + "/logout"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        admin.logout(USER);
        assertThat(failure(() -> admin.logout(USER)).httpStatus()).isEqualTo(404);
        server.verify();
    }

    @Test
    void keepsTheTokenUntilShortlyBeforeItExpiresAndForgetsItOnA401() {
        expectToken(TOKEN);
        expectDelete();
        expectDelete();
        // 300 s de validité, renouvelé 30 s avant.
        expectToken("jeton-2");
        server.expect(requestTo(USERS_URL + "/" + USER))
                .andExpect(header("Authorization", "Bearer jeton-2"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        expectToken("jeton-3");
        server.expect(requestTo(USERS_URL + "/" + USER))
                .andExpect(header("Authorization", "Bearer jeton-3"))
                .andRespond(withNoContent());

        admin.deleteUser(USER);
        clock.advance(Duration.ofSeconds(269));
        admin.deleteUser(USER);
        clock.advance(Duration.ofSeconds(1));
        assertThatThrownBy(() -> admin.deleteUser(USER)).isInstanceOf(KeycloakAdminException.class);
        admin.deleteUser(USER);
        server.verify();
    }

    @Test
    void neverRevealsTheSecretOrTheToken(CapturedOutput output) {
        server.expect(requestTo(TOKEN_URL))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"error\":\"unauthorized_client\",\"error_description\":\"Invalid client credentials\"}"));
        expectToken(TOKEN);
        server.expect(requestTo(USERS_URL))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR).body("trace " + TOKEN));

        KeycloakAdminException tokenFailure =
                failure(() -> admin.createUser(new KeycloakAdmin.NewKeycloakUser("u", "A", "B", null)));
        KeycloakAdminException callFailure =
                failure(() -> admin.createUser(new KeycloakAdmin.NewKeycloakUser("u", "A", "B", null)));

        assertThat(tokenFailure.httpStatus()).isEqualTo(401);
        assertThat(callFailure.httpStatus()).isEqualTo(500);
        for (KeycloakAdminException failure : new KeycloakAdminException[] {tokenFailure, callFailure}) {
            assertThat(failure.getMessage()).doesNotContain(SECRET, TOKEN, "unauthorized_client");
            assertThat(failure.getCause()).isNull();
        }
        KeycloakAdminProperties properties = properties("keycloak", BASE, SECRET);
        assertThat(properties.toString()).doesNotContain(SECRET).contains("clientSecret=***");
        assertThat(new KeycloakHttpAdmin.TokenResponse(TOKEN, 300).toString()).doesNotContain(TOKEN);
        assertThat(output.getAll()).doesNotContain(SECRET, TOKEN);
        server.verify();
    }

    @Test
    void choosesTheProviderAndRefusesAnIncompleteConfiguration() {
        KeycloakAdminConfiguration configuration = new KeycloakAdminConfiguration();

        assertThat(configuration.keycloakAdmin(properties("fake", null, null), clock))
                .isInstanceOf(FakeKeycloakAdmin.class);
        assertThat(configuration.keycloakAdmin(properties("keycloak", BASE, SECRET), clock))
                .isInstanceOf(KeycloakHttpAdmin.class);
        assertThatThrownBy(() -> configuration.keycloakAdmin(properties(null, BASE, SECRET), clock))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("FIDJU_KC_ADMIN_PROVIDER");
        assertThatThrownBy(() -> configuration.keycloakAdmin(properties(" ", BASE, SECRET), clock))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("fidju.account.keycloak-admin.provider");
        assertThatThrownBy(() -> configuration.keycloakAdmin(properties("autre", BASE, SECRET), clock))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("fidju.account.keycloak-admin.provider");
        assertThatThrownBy(() -> configuration.keycloakAdmin(properties("keycloak", BASE, " "), clock))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("FIDJU_KC_BACKEND_CLIENT_SECRET");
        assertThatThrownBy(() -> configuration.keycloakAdmin(properties("keycloak", null, SECRET), clock))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("FIDJU_KC_ADMIN_SERVER_URL");
    }

    private static KeycloakAdminException failure(ThrowingCallable call) {
        Throwable thrown = catchThrowable(call);
        assertThat(thrown).isInstanceOf(KeycloakAdminException.class);
        return (KeycloakAdminException) thrown;
    }

    private void expectToken(String token) {
        server.expect(requestTo(TOKEN_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_FORM_URLENCODED))
                .andExpect(content().formDataContains(Map.of(
                        "grant_type", "client_credentials", "client_id", "fidju-backend", "client_secret", SECRET)))
                .andRespond(withSuccess(
                        "{\"access_token\":\"" + token + "\",\"expires_in\":300,\"token_type\":\"Bearer\"}",
                        MediaType.APPLICATION_JSON));
    }

    private void expectDelete() {
        server.expect(requestTo(USERS_URL + "/" + USER))
                .andExpect(method(HttpMethod.DELETE))
                .andExpect(header("Authorization", "Bearer " + TOKEN))
                .andRespond(withNoContent());
    }

    private static KeycloakAdminProperties properties(String provider, String serverUrl, String secret) {
        return new KeycloakAdminProperties(
                provider, serverUrl, "fidju", "fidju-backend", secret, Duration.ofSeconds(2), Duration.ofSeconds(10));
    }
}
