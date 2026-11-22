package sn.fidju.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Paramètres d'attribution (L1-DSP-01, partie 2) de bout en bout dans le cœur : jetons signés localement et contrôles
 * réels de la sécurité, contrôleur, service, journal et vraie base PostgreSQL (Testcontainers). Chaque test part d'une
 * base sans paramètres saisis. Les valeurs de ces tests sont celles du test, pas des valeurs de départ du produit : le
 * contrat n'en fixe aucune.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
class DispatchSettingsApiIntegrationTests {

    private static final String PATH = "/api/v1/admin/dispatch/settings";
    private static final String BODY = "{\"searchRadiusMeters\":1500,\"offerTimeoutSeconds\":20,\"maxAttempts\":3}";
    private static final String OTHER_BODY =
            "{\"searchRadiusMeters\":2500,\"offerTimeoutSeconds\":30,\"maxAttempts\":5}";

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");
    private static final Set<String> READERS = Set.of("OPERATOR", "ADMIN");
    private static final Set<String> WRITERS = Set.of("ADMIN");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void startWithoutSettings() {
        JdbcTemplate owner = TestDatabase.owner();
        owner.update("DELETE FROM fidju.dispatch_settings");
        owner.update("DELETE FROM fidju.dispatch_settings_changes");
        owner.update("DELETE FROM fidju.dispatch_idempotent_requests");
        TestTablets.ensureRoleTablet(jdbc);
    }

    /**
     * Les paramètres saisis par un test ne doivent pas rester pour les suivants : avec des paramètres saisis, une course
     * qui entre en recherche n'est plus basculée aussitôt chez l'opérateur (L1-DSP-01, partie 4a), ce sur quoi comptent
     * les tests de bascule et de courses, qui partagent la même base.
     */
    @AfterEach
    void leaveNoSettings() {
        TestDatabase.owner().update("DELETE FROM fidju.dispatch_settings");
    }

    // ---------------------------------------------------------------- jamais saisis

    @Test
    void settingsNeverSavedAreAnAnsweredNotFoundNotADefault() throws Exception {
        for (String role : READERS) {
            mvc.perform(get(role))
                    .andExpect(status().isNotFound())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.code").value("DISPATCH_SETTINGS_NOT_SET"))
                    .andExpect(jsonPath("$.status").value(404))
                    .andExpect(jsonPath("$.type").value("https://fidju.sn/problems/dispatch-settings-not-set"))
                    .andExpect(jsonPath("$.instance").value(PATH))
                    .andExpect(jsonPath("$.detail").isString());
        }
        // Lire ne crée rien : toujours aucune ligne.
        assertThat(settingsRows()).isZero();
        assertThat(journalRows()).isZero();
    }

    /** Aucune valeur par défaut en base : ni ligne posée par la migration, ni DEFAULT sur une colonne. */
    @Test
    void theSchemaCarriesNoDefaultValue() {
        List<Map<String, Object>> defaults = jdbc.queryForList("SELECT table_name, column_name, column_default"
                + " FROM information_schema.columns WHERE table_schema = 'fidju'"
                + " AND table_name IN ('dispatch_settings', 'dispatch_settings_changes')"
                + " AND column_default IS NOT NULL");
        assertThat(defaults).isEmpty();
        assertThat(settingsRows()).isZero();
    }

    // ---------------------------------------------------------------- saisie et lecture

    @Test
    void aSaveIsReadBackAsSaved() throws Exception {
        mvc.perform(put(BODY, "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.searchRadiusMeters").value(1500))
                .andExpect(jsonPath("$.offerTimeoutSeconds").value(20))
                .andExpect(jsonPath("$.maxAttempts").value(3));

        for (String role : READERS) {
            mvc.perform(get(role))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.searchRadiusMeters").value(1500))
                    .andExpect(jsonPath("$.offerTimeoutSeconds").value(20))
                    .andExpect(jsonPath("$.maxAttempts").value(3))
                    // Exactement les trois champs du schéma DispatchSettings.
                    .andExpect(jsonPath("$.length()").value(3));
        }
        assertThat(settingsRows()).isEqualTo(1);
    }

    @Test
    void aLaterSaveReplacesTheWholeSetAndLeavesASingleRow() throws Exception {
        mvc.perform(put(BODY, "ADMIN")).andExpect(status().isOk());
        mvc.perform(put(OTHER_BODY, "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.searchRadiusMeters").value(2500))
                .andExpect(jsonPath("$.offerTimeoutSeconds").value(30))
                .andExpect(jsonPath("$.maxAttempts").value(5));

        mvc.perform(get("OPERATOR"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.searchRadiusMeters").value(2500))
                .andExpect(jsonPath("$.offerTimeoutSeconds").value(30))
                .andExpect(jsonPath("$.maxAttempts").value(5));
        assertThat(settingsRows()).isEqualTo(1);
    }

    /** Aucune mise à jour partielle : un champ manquant refuse tout, les valeurs en vigueur ne bougent pas. */
    @Test
    void aPartialSaveIsRefusedAndKeepsTheCurrentValues() throws Exception {
        mvc.perform(put(BODY, "ADMIN")).andExpect(status().isOk());

        mvc.perform(put("{\"searchRadiusMeters\":9999}", "ADMIN")).andExpect(status().isBadRequest());

        mvc.perform(get("ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.searchRadiusMeters").value(1500))
                .andExpect(jsonPath("$.offerTimeoutSeconds").value(20))
                .andExpect(jsonPath("$.maxAttempts").value(3));
    }

    // ---------------------------------------------------------------- validation

    static Stream<Arguments> invalidBodies() {
        return Stream.of(
                Arguments.of("{\"searchRadiusMeters\":0,\"offerTimeoutSeconds\":20,\"maxAttempts\":3}", "searchRadiusMeters"),
                Arguments.of("{\"searchRadiusMeters\":1500,\"offerTimeoutSeconds\":0,\"maxAttempts\":3}", "offerTimeoutSeconds"),
                Arguments.of("{\"searchRadiusMeters\":1500,\"offerTimeoutSeconds\":20,\"maxAttempts\":0}", "maxAttempts"),
                Arguments.of("{\"searchRadiusMeters\":-1,\"offerTimeoutSeconds\":20,\"maxAttempts\":3}", "searchRadiusMeters"),
                Arguments.of("{\"searchRadiusMeters\":1500,\"offerTimeoutSeconds\":-20,\"maxAttempts\":3}", "offerTimeoutSeconds"),
                Arguments.of("{\"searchRadiusMeters\":1500,\"offerTimeoutSeconds\":20,\"maxAttempts\":-3}", "maxAttempts"),
                Arguments.of("{\"offerTimeoutSeconds\":20,\"maxAttempts\":3}", "searchRadiusMeters"),
                Arguments.of("{\"searchRadiusMeters\":1500,\"maxAttempts\":3}", "offerTimeoutSeconds"),
                Arguments.of("{\"searchRadiusMeters\":1500,\"offerTimeoutSeconds\":20}", "maxAttempts"),
                Arguments.of("{\"searchRadiusMeters\":null,\"offerTimeoutSeconds\":20,\"maxAttempts\":3}", "searchRadiusMeters"),
                Arguments.of("{\"searchRadiusMeters\":1500.5,\"offerTimeoutSeconds\":20,\"maxAttempts\":3}", "searchRadiusMeters"),
                Arguments.of("{\"searchRadiusMeters\":1500,\"offerTimeoutSeconds\":\"20\",\"maxAttempts\":3}", "offerTimeoutSeconds"),
                Arguments.of("{\"searchRadiusMeters\":1500,\"offerTimeoutSeconds\":20,\"maxAttempts\":true}", "maxAttempts"),
                Arguments.of("{\"searchRadiusMeters\":2147483648,\"offerTimeoutSeconds\":20,\"maxAttempts\":3}", "searchRadiusMeters"),
                Arguments.of("{}", "searchRadiusMeters"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidBodies")
    void anInvalidBodyIsRefusedInTheContractFormatAndWritesNothing(String body, String field) throws Exception {
        mvc.perform(put(body, "ADMIN"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.errors[0].field").value(field));

        assertThat(settingsRows()).isZero();
        assertThat(journalRows()).isZero();
    }

    @ParameterizedTest(name = "[{index}] corps {0}")
    @ValueSource(strings = {"", "not json", "[]", "\"text\"", "{\"searchRadiusMeters\":"})
    void anUnreadableBodyIsRefused(String body) throws Exception {
        mvc.perform(put(body, "ADMIN"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertThat(settingsRows()).isZero();
    }

    @Test
    void theLimitsOfTheContractAreAccepted() throws Exception {
        mvc.perform(put(
                        "{\"searchRadiusMeters\":1,\"offerTimeoutSeconds\":1,\"maxAttempts\":2147483647}", "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.searchRadiusMeters").value(1))
                .andExpect(jsonPath("$.maxAttempts").value(2147483647));
    }

    // ---------------------------------------------------------------- rôles (x-roles du contrat)

    /** Une route du contrat, appelée avec un corps valide pour que seul le rôle décide du refus. */
    record Route(String operation, HttpMethod method, Set<String> allowed) {

        @Override
        public String toString() {
            return operation;
        }
    }

    static List<Route> routes() {
        return List.of(
                new Route("getDispatchSettings", HttpMethod.GET, READERS),
                new Route("updateDispatchSettings", HttpMethod.PUT, WRITERS));
    }

    static Stream<Arguments> routesAndRoles() {
        return routes().stream().flatMap(route -> ALL_ROLES.stream().sorted().map(role -> Arguments.of(route, role)));
    }

    private MockHttpServletRequestBuilder request(Route route) {
        MockHttpServletRequestBuilder builder = MockMvcRequestBuilders.request(route.method(), PATH);
        return route.method() == HttpMethod.PUT ? builder.contentType(MediaType.APPLICATION_JSON).content(BODY) : builder;
    }

    @ParameterizedTest(name = "{0} sans jeton")
    @MethodSource("routes")
    void everyRouteRequiresAToken(Route route) throws Exception {
        mvc.perform(request(route))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        assertThat(settingsRows()).isZero();
        assertThat(journalRows()).isZero();
    }

    @ParameterizedTest(name = "{0} en {1}")
    @MethodSource("routesAndRoles")
    void everyRouteAcceptsExactlyTheRolesOfTheContract(Route route, String role) throws Exception {
        // Des paramètres saisis, pour que la lecture autorisée réponde 200 et non 404.
        TestDatabase.owner().update("INSERT INTO fidju.dispatch_settings (id, search_radius_meters,"
                + " offer_timeout_seconds, max_attempts, updated_by_user_id, updated_at)"
                + " VALUES (1, 1500, 20, 3, ?, now())", UUID.randomUUID());
        var response = mvc.perform(request(route)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).bearer()))
                .andReturn()
                .getResponse();

        if (route.allowed().contains(role)) {
            assertThat(response.getStatus()).as("%s en %s", route, role).isEqualTo(200);
        } else {
            assertThat(response.getStatus()).as("%s en %s", route, role).isEqualTo(403);
            assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("FORBIDDEN");
        }
        assertThat(journalRows()).isZero();
    }

    /**
     * Un rôle refusé reçoit 403 avant toute lecture de la requête (même principe que la flotte, C57) : un corps
     * illisible ou un en-tête {@code Idempotency-Key} invalide ne donnent pas 400. Rien n'est écrit.
     */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"OPERATOR", "FLEET_MANAGER", "SUPPORT", "PASSENGER", "DRIVER", "TABLET"})
    void aRefusedRoleIsRefusedBeforeTheRequestIsRead(String role) throws Exception {
        mvc.perform(MockMvcRequestBuilders.put(PATH)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).bearer())
                        .header("Idempotency-Key", "pas-un-uuid")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("pas du json"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        assertThat(settingsRows()).isZero();
        assertThat(journalRows()).isZero();
    }

    @Test
    void anOperatorReadsButCannotChange() throws Exception {
        mvc.perform(put(BODY, "ADMIN")).andExpect(status().isOk());

        mvc.perform(put(OTHER_BODY, "OPERATOR")).andExpect(status().isForbidden());

        mvc.perform(get("OPERATOR"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.searchRadiusMeters").value(1500));
        assertThat(journalRows()).isEqualTo(1);
    }

    /** Sans {@code sub} en UUID, pas d'auteur à journaliser : refus 403, rien d'écrit. */
    @Test
    void anAdministratorTokenWithoutAUuidSubjectIsRefusedAndWritesNothing() throws Exception {
        mvc.perform(MockMvcRequestBuilders.put(PATH)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor("ADMIN").subject("770000999").bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        assertThat(settingsRows()).isZero();
        assertThat(journalRows()).isZero();
    }

    // ---------------------------------------------------------------- journal

    @Test
    void theFirstSaveIsJournaledWithoutPreviousValues() throws Exception {
        UUID admin = UUID.randomUUID();
        Instant before = Instant.now();

        mvc.perform(put(BODY, "ADMIN", admin)).andExpect(status().isOk());

        Instant after = Instant.now();
        List<Map<String, Object>> journal = journal();
        assertThat(journal).hasSize(1);
        Map<String, Object> line = journal.get(0);
        assertThat(line.get("changed_by_user_id")).isEqualTo(admin);
        assertThat(line.get("previous_radius_meters")).isNull();
        assertThat(line.get("previous_timeout_seconds")).isNull();
        assertThat(line.get("previous_max_attempts")).isNull();
        assertThat(line.get("new_radius_meters")).isEqualTo(1500);
        assertThat(line.get("new_timeout_seconds")).isEqualTo(20);
        assertThat(line.get("new_max_attempts")).isEqualTo(3);
        // Quand : horloge du cœur, en UTC.
        Instant changedAt = changedAt(line);
        assertThat(changedAt).isBetween(before.minusSeconds(1), after.plusSeconds(1));
        assertThat(jdbc.queryForObject("SELECT updated_by_user_id FROM fidju.dispatch_settings", UUID.class))
                .isEqualTo(admin);
    }

    @Test
    void aLaterSaveIsJournaledWithOldAndNewValuesAndItsOwnAuthor() throws Exception {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        mvc.perform(put(BODY, "ADMIN", first)).andExpect(status().isOk());

        mvc.perform(put(OTHER_BODY, "ADMIN", second)).andExpect(status().isOk());

        List<Map<String, Object>> journal = journal();
        assertThat(journal).hasSize(2);
        Map<String, Object> line = journal.get(1);
        assertThat(line.get("changed_by_user_id")).isEqualTo(second);
        assertThat(line.get("previous_radius_meters")).isEqualTo(1500);
        assertThat(line.get("previous_timeout_seconds")).isEqualTo(20);
        assertThat(line.get("previous_max_attempts")).isEqualTo(3);
        assertThat(line.get("new_radius_meters")).isEqualTo(2500);
        assertThat(line.get("new_timeout_seconds")).isEqualTo(30);
        assertThat(line.get("new_max_attempts")).isEqualTo(5);
        assertThat(changedAt(line)).isAfterOrEqualTo(changedAt(journal.get(0)));
    }

    @Test
    void aRefusedSaveIsNotJournaled() throws Exception {
        mvc.perform(put(BODY, "ADMIN")).andExpect(status().isOk());
        mvc.perform(put("{\"searchRadiusMeters\":0,\"offerTimeoutSeconds\":1,\"maxAttempts\":1}", "ADMIN"))
                .andExpect(status().isBadRequest());
        mvc.perform(put(OTHER_BODY, "OPERATOR")).andExpect(status().isForbidden());

        assertThat(journalRows()).isEqualTo(1);
    }

    /** {@code fidju_app} : SELECT et INSERT seuls sur le journal ; la table des paramètres reste modifiable. */
    @Test
    void theAppRoleCanOnlyReadAndAppendTheJournal() {
        for (String kept : new String[] {"SELECT", "INSERT"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.dispatch_settings_changes', ?)", Boolean.class, kept))
                    .as(kept)
                    .isTrue();
        }
        for (String revoked : new String[] {"UPDATE", "DELETE", "TRUNCATE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.dispatch_settings_changes', ?)", Boolean.class, revoked))
                    .as(revoked)
                    .isFalse();
        }
        for (String kept : new String[] {"SELECT", "INSERT", "UPDATE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.dispatch_settings', ?)", Boolean.class, kept))
                    .as(kept)
                    .isTrue();
        }
    }

    // ---------------------------------------------------------------- une seule ligne en vigueur

    @Test
    void theDatabaseAdmitsASingleRowAndValuesFromOne() {
        String insert = "INSERT INTO fidju.dispatch_settings (id, search_radius_meters, offer_timeout_seconds,"
                + " max_attempts, updated_by_user_id, updated_at) VALUES (?, ?, ?, ?, ?, now())";
        UUID author = UUID.randomUUID();
        assertThatThrownBy(() -> jdbc.update(insert, 2, 1500, 20, 3, author))
                .hasMessageContaining("dispatch_settings_single_row_ck");
        assertThatThrownBy(() -> jdbc.update(insert, 1, 0, 20, 3, author))
                .hasMessageContaining("dispatch_settings_radius_ck");
        assertThatThrownBy(() -> jdbc.update(insert, 1, 1500, 0, 3, author))
                .hasMessageContaining("dispatch_settings_timeout_ck");
        assertThatThrownBy(() -> jdbc.update(insert, 1, 1500, 20, 0, author))
                .hasMessageContaining("dispatch_settings_attempts_ck");
        assertThat(jdbc.update(insert, 1, 1500, 20, 3, author)).isEqualTo(1);
        assertThatThrownBy(() -> jdbc.update(insert, 1, 2500, 30, 5, author))
                .hasMessageContaining("dispatch_settings_pk");
    }

    // ---------------------------------------------------------------- idempotence

    @Test
    void aMalformedIdempotencyKeyIsRefusedAndAValidOneIsAccepted() throws Exception {
        mvc.perform(MockMvcRequestBuilders.put(PATH)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor("ADMIN").bearer())
                        .header("Idempotency-Key", "pas-un-uuid")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors[0].field").value("Idempotency-Key"));
        assertThat(settingsRows()).isZero();

        mvc.perform(MockMvcRequestBuilders.put(PATH)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor("ADMIN").bearer())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isOk());
        assertThat(settingsRows()).isEqualTo(1);
    }

    /** Un renvoi de la même requête, avec ou sans clé, ne crée ni ligne de journal en double ni nouvelle date. */
    @Test
    void replayingTheSameRequestChangesNothingMore() throws Exception {
        String key = UUID.randomUUID().toString();
        UUID admin = UUID.randomUUID();
        for (int attempt = 0; attempt < 3; attempt++) {
            mvc.perform(MockMvcRequestBuilders.put(PATH)
                            .header(HttpHeaders.AUTHORIZATION,
                                    TestTokens.tokenFor("ADMIN").subject(admin.toString()).bearer())
                            .header("Idempotency-Key", key)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(BODY))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.searchRadiusMeters").value(1500))
                    .andExpect(jsonPath("$.offerTimeoutSeconds").value(20))
                    .andExpect(jsonPath("$.maxAttempts").value(3));
        }
        mvc.perform(put(BODY, "ADMIN", admin)).andExpect(status().isOk());

        assertThat(settingsRows()).isEqualTo(1);
        assertThat(journalRows()).isEqualTo(1);
    }

    /** Même clé, même corps : la réponse mémorisée est rejouée telle quelle, une seule ligne de journal. */
    @Test
    void aKeyedReplayGetsTheStoredResponseWithTheReplayedHeader() throws Exception {
        UUID admin = UUID.randomUUID();
        UUID key = UUID.randomUUID();

        String first = mvc.perform(putKeyed(BODY, admin, key))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String second = mvc.perform(putKeyed(BODY, admin, key))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(second).isEqualTo(first);
        assertThat(JsonPath.<Integer>read(second, "$.searchRadiusMeters")).isEqualTo(1500);
        assertThat(JsonPath.<Integer>read(second, "$.offerTimeoutSeconds")).isEqualTo(20);
        assertThat(JsonPath.<Integer>read(second, "$.maxAttempts")).isEqualTo(3);
        assertThat(settingsRows()).isEqualTo(1);
        assertThat(journalRows()).isEqualTo(1);
        assertThat(idempotentRows()).isEqualTo(1);
    }

    /**
     * Scénario de la revue : A avec la clé K, puis une saisie B (sans clé), puis le renvoi tardif de A avec K. Le renvoi
     * reçoit la réponse mémorisée de A, les paramètres en vigueur restent B, le journal ne bouge pas.
     */
    @Test
    void aLateReplayOfAnOlderRequestDoesNotOverwriteALaterSave() throws Exception {
        UUID admin = UUID.randomUUID();
        UUID key = UUID.randomUUID();
        mvc.perform(putKeyed(BODY, admin, key)).andExpect(status().isOk());
        mvc.perform(put(OTHER_BODY, "ADMIN", admin)).andExpect(status().isOk());
        assertThat(journalRows()).isEqualTo(2);

        mvc.perform(putKeyed(BODY, admin, key))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.searchRadiusMeters").value(1500))
                .andExpect(jsonPath("$.offerTimeoutSeconds").value(20))
                .andExpect(jsonPath("$.maxAttempts").value(3));

        mvc.perform(get("ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.searchRadiusMeters").value(2500))
                .andExpect(jsonPath("$.offerTimeoutSeconds").value(30))
                .andExpect(jsonPath("$.maxAttempts").value(5));
        assertThat(journalRows()).isEqualTo(2);
        assertThat(settingsRows()).isEqualTo(1);
    }

    /** Idem quand B porte sa propre clé. */
    @Test
    void aLateReplayAfterASaveWithAnotherKeyDoesNotOverwriteIt() throws Exception {
        UUID admin = UUID.randomUUID();
        UUID keyA = UUID.randomUUID();
        mvc.perform(putKeyed(BODY, admin, keyA)).andExpect(status().isOk());
        mvc.perform(putKeyed(OTHER_BODY, admin, UUID.randomUUID())).andExpect(status().isOk());

        mvc.perform(putKeyed(BODY, admin, keyA))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"));

        mvc.perform(get("ADMIN")).andExpect(jsonPath("$.searchRadiusMeters").value(2500));
        assertThat(journalRows()).isEqualTo(2);
        assertThat(idempotentRows()).isEqualTo(2);
    }

    /** Même clé, autres valeurs : 422, rien n'est traité ni mémorisé. */
    @Test
    void theSameKeyWithAnotherBodyIsRefusedAndWritesNothing() throws Exception {
        UUID admin = UUID.randomUUID();
        UUID key = UUID.randomUUID();
        mvc.perform(putKeyed(BODY, admin, key)).andExpect(status().isOk());

        mvc.perform(putKeyed(OTHER_BODY, admin, key))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"))
                .andExpect(jsonPath("$.status").value(422))
                .andExpect(jsonPath("$.type").value("https://fidju.sn/problems/idempotency-key-reused"))
                .andExpect(jsonPath("$.instance").value(PATH));

        mvc.perform(get("ADMIN")).andExpect(jsonPath("$.searchRadiusMeters").value(1500));
        assertThat(journalRows()).isEqualTo(1);
        assertThat(idempotentRows()).isEqualTo(1);
    }

    /** La clé est rattachée à l'appelant : un autre administrateur qui envoie la même clé fait une autre requête. */
    @Test
    void theSameKeyFromAnotherAdministratorIsAnotherRequest() throws Exception {
        UUID key = UUID.randomUUID();
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        mvc.perform(putKeyed(BODY, first, key)).andExpect(status().isOk());

        mvc.perform(putKeyed(OTHER_BODY, second, key))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andExpect(jsonPath("$.searchRadiusMeters").value(2500));

        mvc.perform(get("ADMIN")).andExpect(jsonPath("$.searchRadiusMeters").value(2500));
        assertThat(journalRows()).isEqualTo(2);
        assertThat(idempotentRows()).isEqualTo(2);
    }

    /** Une requête invalide est refusée avant la clé : rien n'est mémorisé, la clé reste utilisable. */
    @Test
    void anInvalidKeyedBodyIsRefusedAndNotStored() throws Exception {
        UUID admin = UUID.randomUUID();
        UUID key = UUID.randomUUID();

        mvc.perform(putKeyed("{\"searchRadiusMeters\":0,\"offerTimeoutSeconds\":20,\"maxAttempts\":3}", admin, key))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertThat(idempotentRows()).isZero();

        mvc.perform(putKeyed(BODY, admin, key))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Idempotent-Replayed"));
        assertThat(journalRows()).isEqualTo(1);
    }

    /** Sans en-tête, rien n'est mémorisé. */
    @Test
    void withoutAKeyNothingIsStored() throws Exception {
        mvc.perform(put(BODY, "ADMIN")).andExpect(status().isOk());
        mvc.perform(put(OTHER_BODY, "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Idempotent-Replayed"));

        assertThat(idempotentRows()).isZero();
    }

    /** Valeurs identiques à celles en vigueur, avec une autre clé : 200, rien au journal, nouvelle clé mémorisée. */
    @Test
    void identicalValuesWithANewKeyChangeNothingButStoreTheKey() throws Exception {
        UUID admin = UUID.randomUUID();
        mvc.perform(put(BODY, "ADMIN", admin)).andExpect(status().isOk());

        mvc.perform(putKeyed(BODY, admin, UUID.randomUUID()))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andExpect(jsonPath("$.searchRadiusMeters").value(1500));

        assertThat(journalRows()).isEqualTo(1);
        assertThat(idempotentRows()).isEqualTo(1);
    }

    /** Requête de même clé en cours de traitement (verrou tenu) : 409, rien n'est mémorisé ni écrit. */
    @Test
    void aRequestWhoseKeyIsBeingProcessedGetsConflict() throws Exception {
        UUID admin = UUID.randomUUID();
        UUID key = UUID.randomUUID();
        try (java.sql.Connection holder = jdbc.getDataSource().getConnection()) {
            holder.setAutoCommit(false);
            try (java.sql.PreparedStatement lock = holder.prepareStatement("SELECT pg_advisory_xact_lock(?)")) {
                lock.setLong(1, DispatchIdempotency.lockKey(admin, key));
                lock.execute();
            }
            try {
                mvc.perform(putKeyed(BODY, admin, key))
                        .andExpect(status().isConflict())
                        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                        .andExpect(jsonPath("$.code").value("IDEMPOTENCY_REQUEST_IN_PROGRESS"))
                        .andExpect(jsonPath("$.status").value(409))
                        .andExpect(jsonPath("$.instance").value(PATH));
                assertThat(settingsRows()).isZero();
                assertThat(idempotentRows()).isZero();
            } finally {
                holder.rollback();
            }
        }

        // Verrou libéré : la même clé est traitée.
        mvc.perform(putKeyed(BODY, admin, key)).andExpect(status().isOk());
        assertThat(journalRows()).isEqualTo(1);
    }

    /** Deux premières saisies en même temps : l'une après l'autre, jamais d'erreur ni de ligne en double. */
    @Test
    void concurrentFirstSavesAreSerialized() throws Exception {
        var pool = java.util.concurrent.Executors.newFixedThreadPool(4);
        try {
            List<java.util.concurrent.Future<Integer>> results = new java.util.ArrayList<>();
            for (int i = 0; i < 8; i++) {
                String body = i % 2 == 0 ? BODY : OTHER_BODY;
                results.add(pool.submit(() -> mvc.perform(put(body, "ADMIN"))
                        .andReturn()
                        .getResponse()
                        .getStatus()));
            }
            for (var result : results) {
                assertThat(result.get(30, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo(200);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(settingsRows()).isEqualTo(1);
        // Une ligne de journal par modification effective : la première saisie n'a pas d'anciennes valeurs, chaque
        // suivante part des valeurs laissées par la précédente.
        List<Map<String, Object>> journal = journal();
        assertThat(journal).isNotEmpty();
        assertThat(journal.get(0).get("previous_radius_meters")).isNull();
        for (int i = 1; i < journal.size(); i++) {
            assertThat(journal.get(i).get("previous_radius_meters"))
                    .isEqualTo(journal.get(i - 1).get("new_radius_meters"));
            assertThat(journal.get(i).get("new_radius_meters"))
                    .isNotEqualTo(journal.get(i).get("previous_radius_meters"));
        }
    }

    // ---------------------------------------------------------------- aides

    private MockHttpServletRequestBuilder get(String role) {
        return MockMvcRequestBuilders.get(PATH).header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).bearer());
    }

    private MockHttpServletRequestBuilder put(String body, String role) {
        return put(body, role, UUID.randomUUID());
    }

    private MockHttpServletRequestBuilder put(String body, String role, UUID subject) {
        return MockMvcRequestBuilders.put(PATH)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).subject(subject.toString()).bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    private MockHttpServletRequestBuilder putKeyed(String body, UUID subject, UUID key) {
        return put(body, "ADMIN", subject).header("Idempotency-Key", key.toString());
    }

    private int idempotentRows() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.dispatch_idempotent_requests", Integer.class);
    }

    private int settingsRows() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.dispatch_settings", Integer.class);
    }

    private int journalRows() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.dispatch_settings_changes", Integer.class);
    }

    private List<Map<String, Object>> journal() {
        return jdbc.queryForList("SELECT * FROM fidju.dispatch_settings_changes ORDER BY changed_at, id");
    }

    private static Instant changedAt(Map<String, Object> line) {
        Object value = line.get("changed_at");
        return value instanceof java.sql.Timestamp timestamp
                ? timestamp.toInstant()
                : ((java.time.OffsetDateTime) value).toInstant();
    }
}
