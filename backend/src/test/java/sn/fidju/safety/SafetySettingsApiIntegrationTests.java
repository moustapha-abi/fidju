package sn.fidju.safety;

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
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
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
 * Paramètres d'escalade des alertes de sécurité ({@code getSafetySettings}, {@code updateSafetySettings}, L1-SAF-01,
 * partie 2b-1) de bout en bout dans le cœur : jetons signés localement et contrôles réels de la sécurité, contrôleur,
 * idempotence, service, journal et vraie base PostgreSQL (Testcontainers). Chaque test part d'une base sans paramètres
 * saisis. Les valeurs sont celles du test, pas des valeurs de départ du produit : le contrat ne fixe aucun délai.
 *
 * <p><strong>Données de test fictives</strong> : numéros {@code +22177000000x}, identifiants aléatoires.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class SafetySettingsApiIntegrationTests {

    private static final String PATH = "/api/v1/admin/safety/settings";

    private static final String P1 = "+221770000001";
    private static final String P2 = "+221770000002";
    private static final String P3 = "+221770000003";
    private static final String P4 = "+221770000004";
    private static final Set<String> ALL_NUMBERS = Set.of(P1, P2, P3, P4);

    private static final String BODY = body(45, P1);
    private static final String BODY_THREE = body(60, P2, P3, P1);

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");
    private static final Set<String> READERS = Set.of("OPERATOR", "ADMIN");
    private static final Set<String> WRITERS = Set.of("ADMIN");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private SafetyEscalationSettingsService publicApi;

    @BeforeEach
    void startWithoutSettings() {
        clean();
        TestTablets.ensureRoleTablet(jdbc);
    }

    @AfterEach
    void leaveNoSettings() {
        clean();
    }

    private void clean() {
        JdbcTemplate owner = TestDatabase.owner();
        owner.update("DELETE FROM fidju.safety_escalation_settings");
        owner.update("DELETE FROM fidju.safety_escalation_settings_changes");
        owner.update("DELETE FROM fidju.safety_idempotent_requests");
    }

    private static String body(int timeout, String... numbers) {
        return "{\"acknowledgementTimeoutSeconds\":" + timeout + ",\"escalationPhoneNumbers\":["
                + String.join(",", Stream.of(numbers).map(n -> "\"" + n + "\"").toList()) + "]}";
    }

    // ---------------------------------------------------------------- jamais saisis

    @Test
    void beforeAnyEntryTheAnswerIsNotFoundForEveryReader() throws Exception {
        for (String role : READERS) {
            mvc.perform(get(role))
                    .andExpect(status().isNotFound())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.code").value("SAFETY_SETTINGS_NOT_SET"))
                    .andExpect(jsonPath("$.status").value(404));
        }
        assertThat(settingsRows()).isZero();
        assertThat(journalRows()).isZero();
        assertThat(publicApi.current()).isEmpty();
    }

    /** Aucune valeur par défaut en base : ni ligne posée par la migration, ni DEFAULT sur une colonne. */
    @Test
    void theSchemaCarriesNoDefaultValue() {
        List<Map<String, Object>> defaults = jdbc.queryForList("SELECT table_name, column_name, column_default"
                + " FROM information_schema.columns WHERE table_schema = 'fidju'"
                + " AND table_name IN ('safety_escalation_settings', 'safety_escalation_settings_changes')"
                + " AND column_default IS NOT NULL");
        assertThat(defaults).isEmpty();
        assertThat(settingsRows()).isZero();
    }

    // ---------------------------------------------------------------- saisie et lecture

    @Test
    void aSaveIsReadBackAsSavedByEveryReader() throws Exception {
        mvc.perform(put(BODY, "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.acknowledgementTimeoutSeconds").value(45))
                .andExpect(jsonPath("$.escalationPhoneNumbers.length()").value(1))
                .andExpect(jsonPath("$.escalationPhoneNumbers[0]").value(P1))
                .andExpect(jsonPath("$.length()").value(2));

        for (String role : READERS) {
            mvc.perform(get(role))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.acknowledgementTimeoutSeconds").value(45))
                    .andExpect(jsonPath("$.escalationPhoneNumbers[0]").value(P1))
                    .andExpect(jsonPath("$.length()").value(2));
        }
        assertThat(settingsRows()).isEqualTo(1);
    }

    @Test
    void aLaterSaveReplacesBothValuesAndKeepsTheOrder() throws Exception {
        mvc.perform(put(BODY, "ADMIN")).andExpect(status().isOk());

        mvc.perform(put(BODY_THREE, "ADMIN")).andExpect(status().isOk());

        mvc.perform(get("OPERATOR"))
                .andExpect(jsonPath("$.acknowledgementTimeoutSeconds").value(60))
                .andExpect(jsonPath("$.escalationPhoneNumbers.length()").value(3))
                .andExpect(jsonPath("$.escalationPhoneNumbers[0]").value(P2))
                .andExpect(jsonPath("$.escalationPhoneNumbers[1]").value(P3))
                .andExpect(jsonPath("$.escalationPhoneNumbers[2]").value(P1));

        // Retour à un seul numéro, autre que le précédent : la liste est remplacée, pas complétée.
        mvc.perform(put(body(60, P4), "ADMIN")).andExpect(status().isOk());
        mvc.perform(get("ADMIN"))
                .andExpect(jsonPath("$.escalationPhoneNumbers.length()").value(1))
                .andExpect(jsonPath("$.escalationPhoneNumbers[0]").value(P4));
        assertThat(settingsRows()).isEqualTo(1);
    }

    @Test
    void thePublicReadGivesTheSettingsInForce() throws Exception {
        mvc.perform(put(BODY_THREE, "ADMIN")).andExpect(status().isOk());

        SafetyEscalationSettings settings = publicApi.current().orElseThrow();

        assertThat(settings.acknowledgementTimeoutSeconds()).isEqualTo(60);
        assertThat(settings.phoneNumbers().stream().map(n -> n.value()).toList()).containsExactly(P2, P3, P1);
        // Aucun numéro en clair dans la forme texte de l'objet.
        assertThat(settings.toString()).doesNotContain("770000001", "770000002", "770000003");
    }

    @Test
    void theLimitsOfTheContractAreAccepted() throws Exception {
        mvc.perform(put(body(1, P1), "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acknowledgementTimeoutSeconds").value(1));
        mvc.perform(put(body(2147483647, P1, P2, P3), "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acknowledgementTimeoutSeconds").value(2147483647))
                .andExpect(jsonPath("$.escalationPhoneNumbers.length()").value(3));
    }

    // ---------------------------------------------------------------- validation : 400, rien d'enregistré

    static Stream<Arguments> invalidBodies() {
        return Stream.of(
                Arguments.of("{}", "acknowledgementTimeoutSeconds"),
                Arguments.of("{\"escalationPhoneNumbers\":[\"+221770000001\"]}", "acknowledgementTimeoutSeconds"),
                Arguments.of(
                        "{\"acknowledgementTimeoutSeconds\":null,\"escalationPhoneNumbers\":[\"+221770000001\"]}",
                        "acknowledgementTimeoutSeconds"),
                Arguments.of(body(0, P1), "acknowledgementTimeoutSeconds"),
                Arguments.of(body(-5, P1), "acknowledgementTimeoutSeconds"),
                Arguments.of(
                        "{\"acknowledgementTimeoutSeconds\":1.5,\"escalationPhoneNumbers\":[\"+221770000001\"]}",
                        "acknowledgementTimeoutSeconds"),
                Arguments.of(
                        "{\"acknowledgementTimeoutSeconds\":\"45\",\"escalationPhoneNumbers\":[\"+221770000001\"]}",
                        "acknowledgementTimeoutSeconds"),
                Arguments.of(
                        "{\"acknowledgementTimeoutSeconds\":2147483648,\"escalationPhoneNumbers\":[\"+221770000001\"]}",
                        "acknowledgementTimeoutSeconds"),
                Arguments.of("{\"acknowledgementTimeoutSeconds\":45}", "escalationPhoneNumbers"),
                Arguments.of("{\"acknowledgementTimeoutSeconds\":45,\"escalationPhoneNumbers\":null}", "escalationPhoneNumbers"),
                Arguments.of("{\"acknowledgementTimeoutSeconds\":45,\"escalationPhoneNumbers\":[]}", "escalationPhoneNumbers"),
                Arguments.of(
                        "{\"acknowledgementTimeoutSeconds\":45,\"escalationPhoneNumbers\":\"+221770000001\"}",
                        "escalationPhoneNumbers"),
                // Quatre numéros : règle 66 A.
                Arguments.of(body(45, P1, P2, P3, P4), "escalationPhoneNumbers"),
                // Doublon.
                Arguments.of(body(45, P1, P1), "escalationPhoneNumbers"),
                Arguments.of(body(45, P1, P2, P1), "escalationPhoneNumbers"),
                // Mauvais format : position du numéro en cause, jamais sa valeur.
                Arguments.of(body(45, "+22177000000"), "escalationPhoneNumbers[0]"),
                Arguments.of(body(45, P1, "+2217700000099"), "escalationPhoneNumbers[1]"),
                Arguments.of(body(45, "221770000001"), "escalationPhoneNumbers[0]"),
                Arguments.of(body(45, "+221 77 000 00 05"), "escalationPhoneNumbers[0]"),
                Arguments.of(body(45, "+33612345678"), "escalationPhoneNumbers[0]"),
                Arguments.of(
                        "{\"acknowledgementTimeoutSeconds\":45,\"escalationPhoneNumbers\":[770000001]}",
                        "escalationPhoneNumbers[0]"),
                Arguments.of(
                        "{\"acknowledgementTimeoutSeconds\":45,\"escalationPhoneNumbers\":[null]}",
                        "escalationPhoneNumbers[0]"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidBodies")
    void anInvalidBodyIsRefusedWithoutTheValueAndWritesNothing(String body, String field, CapturedOutput output)
            throws Exception {
        String response = mvc.perform(put(body, "ADMIN"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.errors[0].field").value(field))
                .andReturn()
                .getResponse()
                .getContentAsString();

        // La valeur refusée n'est recopiée ni dans la réponse ni dans les journaux techniques.
        assertThat(response).doesNotContain("77000000", "33612345678", "221 77", "000 00 05");
        assertThat(output.getAll()).doesNotContain("77000000", "33612345678", "221 77", "000 00 05");
        assertThat(settingsRows()).isZero();
        assertThat(journalRows()).isZero();
        assertThat(idempotentRows()).isZero();
    }

    /** Un refus n'efface rien : les valeurs en vigueur restent inchangées, le journal aussi. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidBodies")
    void aRefusedSaveKeepsTheValuesInForce(String body, String field) throws Exception {
        mvc.perform(put(BODY_THREE, "ADMIN")).andExpect(status().isOk());

        mvc.perform(put(body, "ADMIN")).andExpect(status().isBadRequest());

        mvc.perform(get("ADMIN"))
                .andExpect(jsonPath("$.acknowledgementTimeoutSeconds").value(60))
                .andExpect(jsonPath("$.escalationPhoneNumbers.length()").value(3));
        assertThat(journalRows()).isEqualTo(1);
    }

    @ParameterizedTest(name = "[{index}] corps {0}")
    @ValueSource(strings = {"", "not json", "[]", "\"text\"", "{\"acknowledgementTimeoutSeconds\":"})
    void anUnreadableBodyIsRefused(String body) throws Exception {
        mvc.perform(put(body, "ADMIN"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertThat(settingsRows()).isZero();
        assertThat(journalRows()).isZero();
    }

    // ---------------------------------------------------------------- rôles (x-roles du contrat)

    record Route(String operation, HttpMethod method, Set<String> allowed) {

        @Override
        public String toString() {
            return operation;
        }
    }

    static List<Route> routes() {
        return List.of(
                new Route("getSafetySettings", HttpMethod.GET, READERS),
                new Route("updateSafetySettings", HttpMethod.PUT, WRITERS));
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

    /** Pour GET, un administrateur a d'abord saisi des valeurs : un rôle autorisé reçoit 200, les autres 403. */
    @ParameterizedTest(name = "{0} en {1}")
    @MethodSource("routesAndRoles")
    void everyRouteAcceptsExactlyTheRolesOfTheContract(Route route, String role) throws Exception {
        mvc.perform(put(BODY, "ADMIN")).andExpect(status().isOk());

        var response = mvc.perform(request(route)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.tokenFor(role).subject(UUID.randomUUID().toString()).bearer()))
                .andReturn()
                .getResponse();

        if (route.allowed().contains(role)) {
            assertThat(response.getStatus()).as("%s en %s", route, role).isEqualTo(200);
        } else {
            assertThat(response.getStatus()).as("%s en %s", route, role).isEqualTo(403);
            assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("FORBIDDEN");
            // Un refus ne dévoile aucun numéro.
            assertThat(response.getContentAsString()).doesNotContain("77000000");
        }
    }

    /** L'opérateur lit mais ne modifie pas ; les autres rôles ne font ni l'un ni l'autre. */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"OPERATOR", "FLEET_MANAGER", "SUPPORT", "PASSENGER", "DRIVER", "TABLET"})
    void aRoleOtherThanAdminCannotChangeAnything(String role) throws Exception {
        mvc.perform(put(BODY, role)).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));

        assertThat(settingsRows()).isZero();
        assertThat(journalRows()).isZero();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"FLEET_MANAGER", "SUPPORT", "PASSENGER", "DRIVER", "TABLET"})
    void aRoleOtherThanOperatorOrAdminCannotRead(String role) throws Exception {
        mvc.perform(get(role)).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    /** Un rôle refusé reçoit 403 avant toute lecture de la requête : un corps illisible ne donne pas 400. */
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
    void theFirstSaveIsJournaledWithoutPreviousValuesAndWithMaskedNumbers() throws Exception {
        UUID admin = UUID.randomUUID();
        Instant before = Instant.now();

        mvc.perform(put(body(45, P1, P2), "ADMIN", admin)).andExpect(status().isOk());

        Instant after = Instant.now();
        List<Map<String, Object>> journal = journal();
        assertThat(journal).hasSize(1);
        Map<String, Object> line = journal.get(0);
        assertThat(line.get("changed_by_user_id")).isEqualTo(admin);
        assertThat(line.get("previous_timeout_seconds")).isNull();
        assertThat(line.get("new_timeout_seconds")).isEqualTo(45);
        assertThat(line.get("previous_phone_count")).isEqualTo(0);
        assertThat(line.get("new_phone_count")).isEqualTo(2);
        assertThat(maskedNumbers("previous_masked_numbers")).isEmpty();
        assertThat(maskedNumbers("new_masked_numbers")).containsExactly("+22177*****01", "+22177*****02");
        assertThat(changedAt(line)).isBetween(before.minusSeconds(1), after.plusSeconds(1));
        assertThat(jdbc.queryForObject("SELECT updated_by_user_id FROM fidju.safety_escalation_settings", UUID.class))
                .isEqualTo(admin);
    }

    @Test
    void aLaterSaveIsJournaledWithOldAndNewValuesAndItsOwnAuthor() throws Exception {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        mvc.perform(put(body(45, P1, P2), "ADMIN", first)).andExpect(status().isOk());

        mvc.perform(put(body(90, P3), "ADMIN", second)).andExpect(status().isOk());

        List<Map<String, Object>> journal = journal();
        assertThat(journal).hasSize(2);
        Map<String, Object> line = journal.get(1);
        assertThat(line.get("changed_by_user_id")).isEqualTo(second);
        assertThat(line.get("previous_timeout_seconds")).isEqualTo(45);
        assertThat(line.get("new_timeout_seconds")).isEqualTo(90);
        assertThat(line.get("previous_phone_count")).isEqualTo(2);
        assertThat(line.get("new_phone_count")).isEqualTo(1);
        assertThat(maskedNumbers("previous_masked_numbers", 1)).containsExactly("+22177*****01", "+22177*****02");
        assertThat(maskedNumbers("new_masked_numbers", 1)).containsExactly("+22177*****03");
        assertThat(changedAt(line)).isAfterOrEqualTo(changedAt(journal.get(0)));
    }

    /** Aucun numéro en clair dans le journal, quelle que soit la colonne. */
    @Test
    void noClearNumberIsInTheJournal() throws Exception {
        mvc.perform(put(body(45, P1, P2, P3), "ADMIN")).andExpect(status().isOk());
        mvc.perform(put(body(50, P4), "ADMIN")).andExpect(status().isOk());

        String all = jdbc.queryForList("SELECT t::text FROM fidju.safety_escalation_settings_changes t", String.class)
                .toString();
        for (String number : ALL_NUMBERS) {
            assertThat(all).doesNotContain(number).doesNotContain(number.substring(1));
        }
        // La base refuse elle-même un numéro en clair dans le journal.
        assertThatThrownBy(() -> TestDatabase.owner()
                        .update("INSERT INTO fidju.safety_escalation_settings_changes (id, changed_by_user_id,"
                                + " changed_at, previous_timeout_seconds, new_timeout_seconds, previous_phone_count,"
                                + " new_phone_count, previous_masked_numbers, new_masked_numbers)"
                                + " VALUES (?, ?, now(), NULL, 5, 0, 1, '{}', ARRAY[?])",
                                UUID.randomUUID(), UUID.randomUUID(), P1))
                .hasMessageContaining("safety_escalation_settings_changes_masked_ck");
    }

    /** Ni les journaux techniques, ni les réponses d'erreur ne portent un numéro en clair, même à l'occasion d'une saisie. */
    @Test
    void noClearNumberIsInTheTechnicalLogsOrTheErrorResponses(CapturedOutput output) throws Exception {
        UUID admin = UUID.randomUUID();
        UUID key = UUID.randomUUID();
        mvc.perform(putKeyed(body(45, P1, P2), admin, key)).andExpect(status().isOk());
        mvc.perform(putKeyed(body(45, P1, P2), admin, key)).andExpect(status().isOk());
        mvc.perform(put(body(45, P3), "ADMIN")).andExpect(status().isOk());
        String conflict = mvc.perform(putKeyed(body(45, P4), admin, key))
                .andExpect(status().isUnprocessableEntity())
                .andReturn()
                .getResponse()
                .getContentAsString();
        mvc.perform(put(body(45, P1, P1), "ADMIN")).andExpect(status().isBadRequest());
        mvc.perform(put("{\"acknowledgementTimeoutSeconds\":45,\"escalationPhoneNumbers\":[\"+221770000009x\"]}", "ADMIN"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("OPERATOR")).andExpect(status().isOk());

        assertThat(conflict).doesNotContain("77000000");
        for (String number : ALL_NUMBERS) {
            assertThat(output.getAll()).doesNotContain(number).doesNotContain(number.substring(1));
        }
        assertThat(output.getAll()).doesNotContain("770000009");
        // Le journal technique dit qui, les délais et le nombre de numéros.
        assertThat(output.getAll()).contains("Paramètres d'escalade des alertes modifiés par le compte");
    }

    /** Valeurs identiques à celles en vigueur : même 200, aucune nouvelle ligne de journal. */
    @Test
    void identicalValuesChangeNothingAndAreNotJournaled() throws Exception {
        mvc.perform(put(BODY, "ADMIN")).andExpect(status().isOk());

        mvc.perform(put(BODY, "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acknowledgementTimeoutSeconds").value(45));

        assertThat(journalRows()).isEqualTo(1);
    }

    /** Le même ensemble dans un autre ordre est une modification : l'ordre est celui de la saisie. */
    @Test
    void anotherOrderIsAChange() throws Exception {
        mvc.perform(put(body(45, P1, P2), "ADMIN")).andExpect(status().isOk());

        mvc.perform(put(body(45, P2, P1), "ADMIN")).andExpect(status().isOk());

        assertThat(journalRows()).isEqualTo(2);
    }

    @Test
    void aRefusedSaveIsNotJournaled() throws Exception {
        mvc.perform(put(BODY, "ADMIN")).andExpect(status().isOk());
        mvc.perform(put(body(0, P1), "ADMIN")).andExpect(status().isBadRequest());
        mvc.perform(put(BODY_THREE, "OPERATOR")).andExpect(status().isForbidden());

        assertThat(journalRows()).isEqualTo(1);
    }

    /** Aucune route n'expose le journal. */
    @Test
    void noRouteExposesTheJournal() throws Exception {
        mvc.perform(put(BODY, "ADMIN")).andExpect(status().isOk());

        for (String path : List.of(
                PATH + "/changes", PATH + "/journal", PATH + "/history", "/api/v1/admin/safety/settings-changes")) {
            var response = mvc.perform(MockMvcRequestBuilders.get(path)
                            .header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor("ADMIN").bearer()))
                    .andReturn()
                    .getResponse();
            assertThat(response.getStatus()).as(path).isIn(403, 404, 405);
            assertThat(response.getContentAsString()).as(path).doesNotContain("masked").doesNotContain("+22177");
        }
    }

    /** {@code fidju_app} : SELECT et INSERT seuls sur le journal ; la table des paramètres reste modifiable. */
    @Test
    void theAppRoleCanOnlyReadAndAppendTheJournal() {
        for (String kept : new String[] {"SELECT", "INSERT"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.safety_escalation_settings_changes', ?)",
                            Boolean.class,
                            kept))
                    .as(kept)
                    .isTrue();
        }
        for (String revoked : new String[] {"UPDATE", "DELETE", "TRUNCATE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.safety_escalation_settings_changes', ?)",
                            Boolean.class,
                            revoked))
                    .as(revoked)
                    .isFalse();
        }
        for (String kept : new String[] {"SELECT", "INSERT", "UPDATE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.safety_escalation_settings', ?)", Boolean.class, kept))
                    .as(kept)
                    .isTrue();
        }
        for (String revoked : new String[] {"DELETE", "TRUNCATE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.safety_escalation_settings', ?)",
                            Boolean.class,
                            revoked))
                    .as(revoked)
                    .isFalse();
        }
    }

    // ---------------------------------------------------------------- une seule ligne en vigueur

    @Test
    void theDatabaseAdmitsASingleRowAndTheContractBounds() {
        String insert = "INSERT INTO fidju.safety_escalation_settings (id, acknowledgement_timeout_seconds,"
                + " escalation_phone_numbers, updated_by_user_id, updated_at)"
                + " VALUES (?, ?, string_to_array(?, ','), ?, now())";
        UUID author = UUID.randomUUID();
        JdbcTemplate owner = TestDatabase.owner();
        assertThatThrownBy(() -> owner.update(insert, 2, 45, P1, author))
                .hasMessageContaining("safety_escalation_settings_single_row_ck");
        assertThatThrownBy(() -> owner.update(insert, 1, 0, P1, author))
                .hasMessageContaining("safety_escalation_settings_timeout_ck");
        assertThatThrownBy(() -> owner.update(insert, 1, 45, "", author))
                .hasMessageContaining("safety_escalation_settings_numbers_ck");
        assertThatThrownBy(() -> owner.update(insert, 1, 45, P1 + "," + P2 + "," + P3 + "," + P4, author))
                .hasMessageContaining("safety_escalation_settings_numbers_ck");
        assertThatThrownBy(() -> owner.update(insert, 1, 45, "+22177000000", author))
                .hasMessageContaining("safety_escalation_settings_numbers_ck");

        owner.update(insert, 1, 45, P1, author);
        assertThatThrownBy(() -> owner.update(insert, 1, 46, P1, author))
                .hasMessageContaining("safety_escalation_settings_pk");
    }

    // ---------------------------------------------------------------- idempotence (Idempotency-Key facultatif)

    @Test
    void aReplayedRequestGetsTheStoredResponseAndNoDuplicate() throws Exception {
        UUID admin = UUID.randomUUID();
        UUID key = UUID.randomUUID();

        mvc.perform(putKeyed(BODY, admin, key))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andExpect(jsonPath("$.acknowledgementTimeoutSeconds").value(45));

        mvc.perform(putKeyed(BODY, admin, key))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.acknowledgementTimeoutSeconds").value(45))
                .andExpect(jsonPath("$.escalationPhoneNumbers[0]").value(P1));

        assertThat(journalRows()).isEqualTo(1);
        assertThat(idempotentRows()).isEqualTo(1);
    }

    /** Le renvoi tardif d'une ancienne requête n'efface pas une saisie plus récente. */
    @Test
    void aLateReplayDoesNotUndoALaterSave() throws Exception {
        UUID admin = UUID.randomUUID();
        UUID key = UUID.randomUUID();
        mvc.perform(putKeyed(BODY, admin, key)).andExpect(status().isOk());
        mvc.perform(put(BODY_THREE, "ADMIN", admin)).andExpect(status().isOk());

        mvc.perform(putKeyed(BODY, admin, key))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.acknowledgementTimeoutSeconds").value(45));

        mvc.perform(get("ADMIN"))
                .andExpect(jsonPath("$.acknowledgementTimeoutSeconds").value(60))
                .andExpect(jsonPath("$.escalationPhoneNumbers.length()").value(3));
        assertThat(journalRows()).isEqualTo(2);
    }

    @Test
    void theSameKeyWithAnotherBodyIsRefused() throws Exception {
        UUID admin = UUID.randomUUID();
        UUID key = UUID.randomUUID();
        mvc.perform(putKeyed(BODY, admin, key)).andExpect(status().isOk());

        mvc.perform(putKeyed(BODY_THREE, admin, key))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        // Un seul numéro de plus ou de moins, ou un autre délai, est un autre corps.
        mvc.perform(putKeyed(body(46, P1), admin, key))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        mvc.perform(putKeyed(body(45, P2), admin, key))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));

        mvc.perform(get("ADMIN")).andExpect(jsonPath("$.acknowledgementTimeoutSeconds").value(45));
        assertThat(journalRows()).isEqualTo(1);
    }

    @Test
    void theSameKeyFromAnotherCallerIsAnotherRequest() throws Exception {
        UUID key = UUID.randomUUID();
        mvc.perform(putKeyed(BODY, UUID.randomUUID(), key)).andExpect(status().isOk());

        mvc.perform(putKeyed(BODY_THREE, UUID.randomUUID(), key))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andExpect(jsonPath("$.acknowledgementTimeoutSeconds").value(60));
        assertThat(idempotentRows()).isEqualTo(2);
    }

    @Test
    void anInvalidKeyIsRefusedAndWritesNothing() throws Exception {
        mvc.perform(put(BODY, "ADMIN").header("Idempotency-Key", "pas-un-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertThat(settingsRows()).isZero();
        assertThat(idempotentRows()).isZero();
    }

    /** Une requête invalide avec clé n'est pas mémorisée : la clé reste utilisable avec un corps valide. */
    @Test
    void anInvalidBodyWithAKeyIsNotStored() throws Exception {
        UUID admin = UUID.randomUUID();
        UUID key = UUID.randomUUID();

        mvc.perform(putKeyed(body(0, P1), admin, key)).andExpect(status().isBadRequest());
        assertThat(idempotentRows()).isZero();

        mvc.perform(putKeyed(BODY, admin, key)).andExpect(status().isOk());
        assertThat(journalRows()).isEqualTo(1);
    }

    /** Sans en-tête, rien n'est mémorisé. */
    @Test
    void withoutAKeyNothingIsStored() throws Exception {
        mvc.perform(put(BODY, "ADMIN")).andExpect(status().isOk());
        mvc.perform(put(BODY_THREE, "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Idempotent-Replayed"));

        assertThat(idempotentRows()).isZero();
    }

    /** Deux premières saisies en même temps : l'une après l'autre, jamais d'erreur ni de ligne en double. */
    @Test
    void concurrentFirstSavesAreSerialized() throws Exception {
        var pool = java.util.concurrent.Executors.newFixedThreadPool(4);
        try {
            List<java.util.concurrent.Future<Integer>> results = new java.util.ArrayList<>();
            for (int i = 0; i < 8; i++) {
                String body = i % 2 == 0 ? BODY : BODY_THREE;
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
        List<Map<String, Object>> journal = journal();
        assertThat(journal).isNotEmpty();
        assertThat(journal.get(0).get("previous_timeout_seconds")).isNull();
        for (int i = 1; i < journal.size(); i++) {
            assertThat(journal.get(i).get("previous_timeout_seconds"))
                    .isEqualTo(journal.get(i - 1).get("new_timeout_seconds"));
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
        return jdbc.queryForObject("SELECT count(*) FROM fidju.safety_idempotent_requests", Integer.class);
    }

    private int settingsRows() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.safety_escalation_settings", Integer.class);
    }

    private int journalRows() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.safety_escalation_settings_changes", Integer.class);
    }

    private List<Map<String, Object>> journal() {
        return jdbc.queryForList("SELECT * FROM fidju.safety_escalation_settings_changes ORDER BY changed_at, id");
    }

    /** Numéros masqués de la première ligne de journal (ou de la ligne donnée), dans l'ordre saisi. */
    private List<String> maskedNumbers(String column) {
        return maskedNumbers(column, 0);
    }

    private List<String> maskedNumbers(String column, int line) {
        String joined = jdbc.queryForList(
                        "SELECT array_to_string(" + column + ", ',') FROM fidju.safety_escalation_settings_changes"
                                + " ORDER BY changed_at, id",
                        String.class)
                .get(line);
        return joined.isEmpty() ? List.of() : List.of(joined.split(","));
    }

    private static Instant changedAt(Map<String, Object> line) {
        Object value = line.get("changed_at");
        return value instanceof java.sql.Timestamp timestamp
                ? timestamp.toInstant()
                : ((java.time.OffsetDateTime) value).toInstant();
    }
}
