package sn.fidju.payment;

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
 * Paramètres de paiement (L1-PAY-02, partie 3b) de bout en bout dans le cœur : jetons signés localement et contrôles
 * réels de la sécurité, contrôleur, service, journal et vraie base PostgreSQL (Testcontainers). Chaque test part d'une
 * base sans paramètres saisis. Les valeurs de ces tests sont celles du test, pas des valeurs de départ du produit : le
 * contrat ne fixe aucun délai.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
class PaymentSettingsApiIntegrationTests {

    private static final String PATH = "/api/v1/admin/payment/settings";
    private static final String BODY = "{\"mobilePaymentTimeoutSeconds\":45}";
    private static final String BODY_WITH_DAYS = "{\"mobilePaymentTimeoutSeconds\":60,\"unpaidRideListingDays\":30}";

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");
    private static final Set<String> READERS = Set.of("OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN");
    private static final Set<String> WRITERS = Set.of("ADMIN");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void startWithoutSettings() {
        clean();
        TestTablets.ensureRoleTablet(jdbc);
    }

    /** Les paramètres saisis par un test ne doivent pas rester pour les suivants (même base). */
    @AfterEach
    void leaveNoSettings() {
        clean();
    }

    private void clean() {
        JdbcTemplate owner = TestDatabase.owner();
        owner.update("DELETE FROM fidju.payment_settings");
        owner.update("DELETE FROM fidju.payment_settings_changes");
        owner.update("DELETE FROM fidju.payment_idempotent_requests");
    }

    // ---------------------------------------------------------------- jamais saisis

    @Test
    void beforeAnyEntryTheTimeoutIsNullAndTheListingDurationIsNinety() throws Exception {
        for (String role : READERS) {
            mvc.perform(get(role))
                    .andExpect(status().isOk())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                    .andExpect(jsonPath("$.mobilePaymentTimeoutSeconds").value((Object) null))
                    .andExpect(jsonPath("$.unpaidRideListingDays").value(90))
                    // Les deux champs du schéma sont présents, le délai à null.
                    .andExpect(jsonPath("$.length()").value(2));
        }
        // Lire ne crée rien.
        assertThat(settingsRows()).isZero();
        assertThat(journalRows()).isZero();
    }

    /** Aucune valeur par défaut du délai en base : ni ligne posée par la migration, ni DEFAULT sur une colonne. */
    @Test
    void theSchemaCarriesNoDefaultValue() {
        List<Map<String, Object>> defaults = jdbc.queryForList("SELECT table_name, column_name, column_default"
                + " FROM information_schema.columns WHERE table_schema = 'fidju'"
                + " AND table_name IN ('payment_settings', 'payment_settings_changes')"
                + " AND column_default IS NOT NULL");
        assertThat(defaults).isEmpty();
        assertThat(settingsRows()).isZero();
    }

    // ---------------------------------------------------------------- saisie et lecture

    @Test
    void aFirstSaveReturnsTheValuesAndKeepsTheDecidedListingDuration() throws Exception {
        mvc.perform(put(BODY, "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.mobilePaymentTimeoutSeconds").value(45))
                .andExpect(jsonPath("$.unpaidRideListingDays").value(90))
                .andExpect(jsonPath("$.length()").value(2));

        for (String role : READERS) {
            mvc.perform(get(role))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.mobilePaymentTimeoutSeconds").value(45))
                    .andExpect(jsonPath("$.unpaidRideListingDays").value(90));
        }
        assertThat(settingsRows()).isEqualTo(1);
    }

    @Test
    void aSaveWithBothValuesIsReadBackAsSaved() throws Exception {
        mvc.perform(put(BODY_WITH_DAYS, "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mobilePaymentTimeoutSeconds").value(60))
                .andExpect(jsonPath("$.unpaidRideListingDays").value(30));

        mvc.perform(get("OPERATOR"))
                .andExpect(jsonPath("$.mobilePaymentTimeoutSeconds").value(60))
                .andExpect(jsonPath("$.unpaidRideListingDays").value(30));
    }

    /** Une durée de séjour absente laisse la valeur en vigueur, y compris une valeur saisie auparavant. */
    @Test
    void anAbsentListingDurationLeavesTheValueInForce() throws Exception {
        mvc.perform(put(BODY_WITH_DAYS, "ADMIN")).andExpect(status().isOk());

        mvc.perform(put(BODY, "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mobilePaymentTimeoutSeconds").value(45))
                .andExpect(jsonPath("$.unpaidRideListingDays").value(30));
        assertThat(settingsRows()).isEqualTo(1);
    }

    @Test
    void theLimitsOfTheContractAreAccepted() throws Exception {
        mvc.perform(put("{\"mobilePaymentTimeoutSeconds\":1,\"unpaidRideListingDays\":1}", "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mobilePaymentTimeoutSeconds").value(1))
                .andExpect(jsonPath("$.unpaidRideListingDays").value(1));
        mvc.perform(put("{\"mobilePaymentTimeoutSeconds\":2147483647,\"unpaidRideListingDays\":364}", "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mobilePaymentTimeoutSeconds").value(2147483647))
                .andExpect(jsonPath("$.unpaidRideListingDays").value(364));
    }

    // ---------------------------------------------------------------- validation : 400, rien d'enregistré

    static Stream<Arguments> invalidBodies() {
        return Stream.of(
                Arguments.of("{}", "mobilePaymentTimeoutSeconds"),
                Arguments.of("{\"unpaidRideListingDays\":30}", "mobilePaymentTimeoutSeconds"),
                Arguments.of("{\"mobilePaymentTimeoutSeconds\":null}", "mobilePaymentTimeoutSeconds"),
                Arguments.of("{\"mobilePaymentTimeoutSeconds\":null,\"unpaidRideListingDays\":30}", "mobilePaymentTimeoutSeconds"),
                Arguments.of("{\"mobilePaymentTimeoutSeconds\":0}", "mobilePaymentTimeoutSeconds"),
                Arguments.of("{\"mobilePaymentTimeoutSeconds\":-5}", "mobilePaymentTimeoutSeconds"),
                Arguments.of("{\"mobilePaymentTimeoutSeconds\":1.5}", "mobilePaymentTimeoutSeconds"),
                Arguments.of("{\"mobilePaymentTimeoutSeconds\":\"45\"}", "mobilePaymentTimeoutSeconds"),
                Arguments.of("{\"mobilePaymentTimeoutSeconds\":true}", "mobilePaymentTimeoutSeconds"),
                Arguments.of("{\"mobilePaymentTimeoutSeconds\":2147483648}", "mobilePaymentTimeoutSeconds"),
                Arguments.of("{\"mobilePaymentTimeoutSeconds\":45,\"unpaidRideListingDays\":null}", "unpaidRideListingDays"),
                Arguments.of("{\"mobilePaymentTimeoutSeconds\":45,\"unpaidRideListingDays\":0}", "unpaidRideListingDays"),
                Arguments.of("{\"mobilePaymentTimeoutSeconds\":45,\"unpaidRideListingDays\":365}", "unpaidRideListingDays"),
                Arguments.of("{\"mobilePaymentTimeoutSeconds\":45,\"unpaidRideListingDays\":-1}", "unpaidRideListingDays"),
                Arguments.of("{\"mobilePaymentTimeoutSeconds\":45,\"unpaidRideListingDays\":30.5}", "unpaidRideListingDays"),
                Arguments.of("{\"mobilePaymentTimeoutSeconds\":45,\"unpaidRideListingDays\":\"30\"}", "unpaidRideListingDays"));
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
        assertThat(idempotentRows()).isZero();
    }

    /** Un refus n'efface rien : les deux valeurs en vigueur restent inchangées, le journal aussi. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidBodies")
    void aRefusedSaveKeepsTheValuesInForce(String body, String field) throws Exception {
        mvc.perform(put(BODY_WITH_DAYS, "ADMIN")).andExpect(status().isOk());

        mvc.perform(put(body, "ADMIN")).andExpect(status().isBadRequest());

        mvc.perform(get("ADMIN"))
                .andExpect(jsonPath("$.mobilePaymentTimeoutSeconds").value(60))
                .andExpect(jsonPath("$.unpaidRideListingDays").value(30));
        assertThat(journalRows()).isEqualTo(1);
    }

    @ParameterizedTest(name = "[{index}] corps {0}")
    @ValueSource(strings = {"", "not json", "[]", "\"text\"", "{\"mobilePaymentTimeoutSeconds\":"})
    void anUnreadableBodyIsRefused(String body) throws Exception {
        mvc.perform(put(body, "ADMIN"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertThat(settingsRows()).isZero();
        assertThat(journalRows()).isZero();
    }

    /** Le délai ne peut jamais être remis à null : ni par une requête, ni par la base. */
    @Test
    void theTimeoutIsNeverResetToNull() throws Exception {
        mvc.perform(put(BODY, "ADMIN")).andExpect(status().isOk());

        mvc.perform(put("{\"mobilePaymentTimeoutSeconds\":null}", "ADMIN")).andExpect(status().isBadRequest());
        mvc.perform(put("{\"unpaidRideListingDays\":20}", "ADMIN")).andExpect(status().isBadRequest());

        mvc.perform(get("ADMIN")).andExpect(jsonPath("$.mobilePaymentTimeoutSeconds").value(45));
        assertThatThrownBy(() -> TestDatabase.owner()
                        .update("UPDATE fidju.payment_settings SET mobile_payment_timeout_seconds = NULL"))
                .hasMessageContaining("mobile_payment_timeout_seconds");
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
                new Route("getPaymentSettings", HttpMethod.GET, READERS),
                new Route("updatePaymentSettings", HttpMethod.PUT, WRITERS));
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
        }
    }

    /** Un rôle non {@code ADMIN} reçoit 403 au PUT, sans rien écrire. */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"OPERATOR", "FLEET_MANAGER", "SUPPORT", "PASSENGER", "DRIVER", "TABLET"})
    void aRoleOtherThanAdminCannotChangeAnything(String role) throws Exception {
        mvc.perform(put(BODY, role)).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));

        assertThat(settingsRows()).isZero();
        assertThat(journalRows()).isZero();
    }

    /**
     * Un rôle refusé reçoit 403 avant toute lecture de la requête (même principe que la flotte, C57) : un corps
     * illisible ou un en-tête {@code Idempotency-Key} invalide ne donnent pas 400.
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
    void theFirstSaveIsJournaledWithAnAbsentPreviousTimeout() throws Exception {
        UUID admin = UUID.randomUUID();
        Instant before = Instant.now();

        mvc.perform(put(BODY, "ADMIN", admin)).andExpect(status().isOk());

        Instant after = Instant.now();
        List<Map<String, Object>> journal = journal();
        assertThat(journal).hasSize(1);
        Map<String, Object> line = journal.get(0);
        assertThat(line.get("changed_by_user_id")).isEqualTo(admin);
        assertThat(line.get("previous_timeout_seconds")).isNull();
        assertThat(line.get("previous_unpaid_ride_listing_days")).isEqualTo(90);
        assertThat(line.get("new_timeout_seconds")).isEqualTo(45);
        assertThat(line.get("new_unpaid_ride_listing_days")).isEqualTo(90);
        assertThat(changedAt(line)).isBetween(before.minusSeconds(1), after.plusSeconds(1));
        assertThat(jdbc.queryForObject("SELECT updated_by_user_id FROM fidju.payment_settings", UUID.class))
                .isEqualTo(admin);
    }

    @Test
    void aLaterSaveIsJournaledWithOldAndNewValuesAndItsOwnAuthor() throws Exception {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        mvc.perform(put(BODY, "ADMIN", first)).andExpect(status().isOk());

        mvc.perform(put(BODY_WITH_DAYS, "ADMIN", second)).andExpect(status().isOk());

        List<Map<String, Object>> journal = journal();
        assertThat(journal).hasSize(2);
        Map<String, Object> line = journal.get(1);
        assertThat(line.get("changed_by_user_id")).isEqualTo(second);
        assertThat(line.get("previous_timeout_seconds")).isEqualTo(45);
        assertThat(line.get("previous_unpaid_ride_listing_days")).isEqualTo(90);
        assertThat(line.get("new_timeout_seconds")).isEqualTo(60);
        assertThat(line.get("new_unpaid_ride_listing_days")).isEqualTo(30);
        assertThat(changedAt(line)).isAfterOrEqualTo(changedAt(journal.get(0)));
    }

    /** Valeurs identiques à celles en vigueur : même 200, aucune nouvelle ligne de journal. */
    @Test
    void identicalValuesChangeNothingAndAreNotJournaled() throws Exception {
        mvc.perform(put(BODY, "ADMIN")).andExpect(status().isOk());

        mvc.perform(put(BODY, "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mobilePaymentTimeoutSeconds").value(45))
                .andExpect(jsonPath("$.unpaidRideListingDays").value(90));

        assertThat(journalRows()).isEqualTo(1);
    }

    @Test
    void aRefusedSaveIsNotJournaled() throws Exception {
        mvc.perform(put(BODY, "ADMIN")).andExpect(status().isOk());
        mvc.perform(put("{\"mobilePaymentTimeoutSeconds\":0}", "ADMIN")).andExpect(status().isBadRequest());
        mvc.perform(put(BODY_WITH_DAYS, "OPERATOR")).andExpect(status().isForbidden());

        assertThat(journalRows()).isEqualTo(1);
    }

    /** {@code fidju_app} : SELECT et INSERT seuls sur le journal ; la table des paramètres reste modifiable. */
    @Test
    void theAppRoleCanOnlyReadAndAppendTheJournal() {
        for (String kept : new String[] {"SELECT", "INSERT"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.payment_settings_changes', ?)", Boolean.class, kept))
                    .as(kept)
                    .isTrue();
        }
        for (String revoked : new String[] {"UPDATE", "DELETE", "TRUNCATE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.payment_settings_changes', ?)", Boolean.class, revoked))
                    .as(revoked)
                    .isFalse();
        }
        for (String kept : new String[] {"SELECT", "INSERT", "UPDATE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.payment_settings', ?)", Boolean.class, kept))
                    .as(kept)
                    .isTrue();
        }
        for (String revoked : new String[] {"DELETE", "TRUNCATE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.payment_settings', ?)", Boolean.class, revoked))
                    .as(revoked)
                    .isFalse();
        }
    }

    // ---------------------------------------------------------------- une seule ligne en vigueur

    @Test
    void theDatabaseAdmitsASingleRowAndTheContractBounds() {
        String insert = "INSERT INTO fidju.payment_settings (id, mobile_payment_timeout_seconds,"
                + " unpaid_ride_listing_days, updated_by_user_id, updated_at) VALUES (?, ?, ?, ?, now())";
        UUID author = UUID.randomUUID();
        JdbcTemplate owner = TestDatabase.owner();
        assertThatThrownBy(() -> owner.update(insert, 2, 45, 90, author))
                .hasMessageContaining("payment_settings_single_row_ck");
        assertThatThrownBy(() -> owner.update(insert, 1, 0, 90, author))
                .hasMessageContaining("payment_settings_timeout_ck");
        assertThatThrownBy(() -> owner.update(insert, 1, 45, 0, author))
                .hasMessageContaining("payment_settings_listing_days_ck");
        assertThatThrownBy(() -> owner.update(insert, 1, 45, 365, author))
                .hasMessageContaining("payment_settings_listing_days_ck");

        owner.update(insert, 1, 45, 90, author);
        assertThatThrownBy(() -> owner.update(insert, 1, 46, 90, author)).hasMessageContaining("payment_settings_pk");
    }

    // ---------------------------------------------------------------- idempotence (Idempotency-Key facultatif)

    @Test
    void aReplayedRequestGetsTheStoredResponseAndNoDuplicate() throws Exception {
        UUID admin = UUID.randomUUID();
        UUID key = UUID.randomUUID();

        mvc.perform(putKeyed(BODY, admin, key))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andExpect(jsonPath("$.mobilePaymentTimeoutSeconds").value(45));

        mvc.perform(putKeyed(BODY, admin, key))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.mobilePaymentTimeoutSeconds").value(45))
                .andExpect(jsonPath("$.unpaidRideListingDays").value(90));

        assertThat(journalRows()).isEqualTo(1);
        assertThat(idempotentRows()).isEqualTo(1);
    }

    /** Le renvoi tardif d'une ancienne requête n'efface pas une saisie plus récente. */
    @Test
    void aLateReplayDoesNotUndoALaterSave() throws Exception {
        UUID admin = UUID.randomUUID();
        UUID key = UUID.randomUUID();
        mvc.perform(putKeyed(BODY, admin, key)).andExpect(status().isOk());
        mvc.perform(put(BODY_WITH_DAYS, "ADMIN", admin)).andExpect(status().isOk());

        mvc.perform(putKeyed(BODY, admin, key))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.mobilePaymentTimeoutSeconds").value(45));

        mvc.perform(get("ADMIN"))
                .andExpect(jsonPath("$.mobilePaymentTimeoutSeconds").value(60))
                .andExpect(jsonPath("$.unpaidRideListingDays").value(30));
        assertThat(journalRows()).isEqualTo(2);
    }

    @Test
    void theSameKeyWithAnotherRequestIsRefused() throws Exception {
        UUID admin = UUID.randomUUID();
        UUID key = UUID.randomUUID();
        mvc.perform(putKeyed(BODY, admin, key)).andExpect(status().isOk());

        mvc.perform(putKeyed(BODY_WITH_DAYS, admin, key))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));

        mvc.perform(get("ADMIN")).andExpect(jsonPath("$.mobilePaymentTimeoutSeconds").value(45));
        assertThat(journalRows()).isEqualTo(1);
    }

    /** Une durée de séjour absente et la même durée écrite explicitement sont deux requêtes différentes. */
    @Test
    void anAbsentListingDurationIsNotTheSameRequestAsTheDecidedOne() throws Exception {
        UUID admin = UUID.randomUUID();
        UUID key = UUID.randomUUID();
        mvc.perform(putKeyed(BODY, admin, key)).andExpect(status().isOk());

        mvc.perform(putKeyed("{\"mobilePaymentTimeoutSeconds\":45,\"unpaidRideListingDays\":90}", admin, key))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
    }

    @Test
    void theSameKeyFromAnotherCallerIsAnotherRequest() throws Exception {
        UUID key = UUID.randomUUID();
        mvc.perform(putKeyed(BODY, UUID.randomUUID(), key)).andExpect(status().isOk());

        mvc.perform(putKeyed(BODY_WITH_DAYS, UUID.randomUUID(), key))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andExpect(jsonPath("$.mobilePaymentTimeoutSeconds").value(60));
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

        mvc.perform(putKeyed("{\"mobilePaymentTimeoutSeconds\":0}", admin, key)).andExpect(status().isBadRequest());
        assertThat(idempotentRows()).isZero();

        mvc.perform(putKeyed(BODY, admin, key)).andExpect(status().isOk());
        assertThat(journalRows()).isEqualTo(1);
    }

    /** Sans en-tête, rien n'est mémorisé. */
    @Test
    void withoutAKeyNothingIsStored() throws Exception {
        mvc.perform(put(BODY, "ADMIN")).andExpect(status().isOk());
        mvc.perform(put(BODY_WITH_DAYS, "ADMIN"))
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
                String body = i % 2 == 0 ? BODY : BODY_WITH_DAYS;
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
        return jdbc.queryForObject("SELECT count(*) FROM fidju.payment_idempotent_requests", Integer.class);
    }

    private int settingsRows() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.payment_settings", Integer.class);
    }

    private int journalRows() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.payment_settings_changes", Integer.class);
    }

    private List<Map<String, Object>> journal() {
        return jdbc.queryForList("SELECT * FROM fidju.payment_settings_changes ORDER BY changed_at, id");
    }

    private static Instant changedAt(Map<String, Object> line) {
        Object value = line.get("changed_at");
        return value instanceof java.sql.Timestamp timestamp
                ? timestamp.toInstant()
                : ((java.time.OffsetDateTime) value).toInstant();
    }
}
