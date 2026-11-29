package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import java.time.Instant;
import java.util.List;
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
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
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
 * Paramètres de suivi ({@code getTrackingSettings}, {@code updateTrackingSettings}, L1-TRK-01, partie 1) de bout en
 * bout dans le cœur : jetons signés localement et contrôles réels de la sécurité, contrôleur, idempotence, service,
 * journal et vraie base PostgreSQL (Testcontainers). Chaque test part d'une base sans paramètres saisis. Les valeurs
 * sont celles du test, pas des valeurs de départ du produit : le contrat n'en fixe aucune.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
class TrackingSettingsApiIntegrationTests {

    private static final String PATH = "/api/v1/admin/tracking/settings";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final String HOURS = hours(slot("[\"MONDAY\",\"FRIDAY\"]", "06:00", "22:30"));
    private static final String BODY = body(11, 12, 13, HOURS, 14, 15, 16);
    private static final String BODY_OTHER =
            body(21, 22, 23, hours(slot("[\"SATURDAY\"]", "22:00", "04:00"), slot("[\"SUNDAY\"]", "08:00", "12:00")), 24, 25, 26);

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");
    private static final Set<String> READERS = Set.of("FLEET_MANAGER", "ADMIN");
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

    @AfterEach
    void leaveNoSettings() {
        clean();
    }

    private void clean() {
        JdbcTemplate owner = TestDatabase.owner();
        owner.update("DELETE FROM fidju.tracking_settings");
        owner.update("DELETE FROM fidju.tracking_settings_changes");
        owner.update("DELETE FROM fidju.tracking_idempotent_requests WHERE operation = 'updateTrackingSettings'");
    }

    private static String slot(String days, String opensAt, String closesAt) {
        return "{\"daysOfWeek\":" + days + ",\"opensAt\":\"" + opensAt + "\",\"closesAt\":\"" + closesAt + "\"}";
    }

    private static String hours(String... slots) {
        return "{\"timeZone\":\"Africa/Dakar\",\"slots\":[" + String.join(",", slots) + "]}";
    }

    private static String body(
            int idle, int onRide, int offDuty, String operatingHours, int threshold, int silent, int batch) {
        return "{\"reportingIntervals\":{\"idleSeconds\":" + idle + ",\"onRideSeconds\":" + onRide
                + ",\"offDutySeconds\":" + offDuty + "},\"operatingHours\":" + operatingHours
                + ",\"offDutyMovementThresholdMeters\":" + threshold + ",\"silentTabletThresholdSeconds\":" + silent
                + ",\"maxBatchSize\":" + batch + "}";
    }

    private static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // ---------------------------------------------------------------- jamais saisis

    @Test
    void beforeAnyEntryTheAnswerIsNotFoundForEveryReader() throws Exception {
        for (String role : READERS) {
            mvc.perform(get(role))
                    .andExpect(status().isNotFound())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.code").value("TRACKING_SETTINGS_NOT_SET"))
                    .andExpect(jsonPath("$.status").value(404));
        }
        assertThat(settingsRows()).isZero();
        assertThat(journalRows()).isZero();
    }

    /** Aucune valeur par défaut en base : ni ligne posée par la migration, ni DEFAULT sur une colonne. */
    @Test
    void theSchemaCarriesNoDefaultValue() {
        List<String> defaults = jdbc.queryForList(
                "SELECT table_name || '.' || column_name FROM information_schema.columns"
                        + " WHERE table_schema = 'fidju'"
                        + " AND table_name IN ('tracking_settings', 'tracking_settings_changes')"
                        + " AND column_default IS NOT NULL",
                String.class);
        assertThat(defaults).isEmpty();
        assertThat(settingsRows()).isZero();
        assertThat(journalRows()).isZero();
    }

    // ---------------------------------------------------------------- saisie et lecture

    @Test
    void aSaveIsReadBackAsSavedByEveryReader() throws Exception {
        mvc.perform(put(BODY, "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.length()").value(5))
                .andExpect(jsonPath("$.reportingIntervals.idleSeconds").value(11))
                .andExpect(jsonPath("$.reportingIntervals.onRideSeconds").value(12))
                .andExpect(jsonPath("$.reportingIntervals.offDutySeconds").value(13))
                .andExpect(jsonPath("$.operatingHours.timeZone").value("Africa/Dakar"))
                .andExpect(jsonPath("$.operatingHours.slots.length()").value(1))
                .andExpect(jsonPath("$.operatingHours.slots[0].daysOfWeek[0]").value("MONDAY"))
                .andExpect(jsonPath("$.operatingHours.slots[0].daysOfWeek[1]").value("FRIDAY"))
                .andExpect(jsonPath("$.operatingHours.slots[0].opensAt").value("06:00"))
                .andExpect(jsonPath("$.operatingHours.slots[0].closesAt").value("22:30"))
                .andExpect(jsonPath("$.offDutyMovementThresholdMeters").value(14))
                .andExpect(jsonPath("$.silentTabletThresholdSeconds").value(15))
                .andExpect(jsonPath("$.maxBatchSize").value(16));

        for (String role : READERS) {
            String response = mvc.perform(get(role))
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsString();
            assertThat(json(response)).isEqualTo(json(BODY));
        }
        assertThat(settingsRows()).isEqualTo(1);
    }

    @Test
    void aLaterSaveReplacesAllFiveValuesAndKeepsTheOrderOfSlotsAndDays() throws Exception {
        mvc.perform(put(BODY, "ADMIN")).andExpect(status().isOk());

        mvc.perform(put(BODY_OTHER, "ADMIN")).andExpect(status().isOk());

        String response = mvc.perform(get("FLEET_MANAGER"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(json(response)).isEqualTo(json(BODY_OTHER));
        assertThat(json(response).at("/operatingHours/slots/0/daysOfWeek/0").asText()).isEqualTo("SATURDAY");
        assertThat(json(response).at("/operatingHours/slots/1/daysOfWeek/0").asText()).isEqualTo("SUNDAY");
        assertThat(settingsRows()).isEqualTo(1);
    }

    @Test
    void theLimitsOfTheContractAreAccepted() throws Exception {
        String maxHours = hours(
                slot("[\"MONDAY\",\"TUESDAY\",\"WEDNESDAY\",\"THURSDAY\",\"FRIDAY\",\"SATURDAY\",\"SUNDAY\"]", "00:00", "23:59"));
        mvc.perform(put(body(1, 1, 1, maxHours, 1, 1, 1), "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.maxBatchSize").value(1));

        // Aucune borne haute, aucun ordre entre les cadences : la plus rapide peut être la plus lente.
        mvc.perform(put(body(1, 2147483647, 2147483647, maxHours, 2147483647, 2147483647, 2147483647), "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reportingIntervals.onRideSeconds").value(2147483647))
                .andExpect(jsonPath("$.maxBatchSize").value(2147483647));
    }

    // ---------------------------------------------------------------- validation : 400, rien d'enregistré

    private static final String INTERVALS = "{\"idleSeconds\":11,\"onRideSeconds\":12,\"offDutySeconds\":13}";

    private static String bodyWith(String intervals, String operatingHours, String threshold, String silent, String batch) {
        StringBuilder text = new StringBuilder("{");
        String[][] fields = {
            {"reportingIntervals", intervals},
            {"operatingHours", operatingHours},
            {"offDutyMovementThresholdMeters", threshold},
            {"silentTabletThresholdSeconds", silent},
            {"maxBatchSize", batch}
        };
        for (String[] field : fields) {
            if (field[1] != null) {
                text.append(text.length() > 1 ? "," : "").append('"').append(field[0]).append("\":").append(field[1]);
            }
        }
        return text.append('}').toString();
    }

    static Stream<Arguments> invalidBodies() {
        return Stream.of(
                Arguments.of("{}", "reportingIntervals"),
                Arguments.of(bodyWith(null, HOURS, "14", "15", "16"), "reportingIntervals"),
                Arguments.of(bodyWith("null", HOURS, "14", "15", "16"), "reportingIntervals"),
                Arguments.of(bodyWith(INTERVALS, null, "14", "15", "16"), "operatingHours"),
                Arguments.of(bodyWith(INTERVALS, "null", "14", "15", "16"), "operatingHours"),
                Arguments.of(bodyWith(INTERVALS, HOURS, null, "15", "16"), "offDutyMovementThresholdMeters"),
                Arguments.of(bodyWith(INTERVALS, HOURS, "null", "15", "16"), "offDutyMovementThresholdMeters"),
                Arguments.of(bodyWith(INTERVALS, HOURS, "14", null, "16"), "silentTabletThresholdSeconds"),
                Arguments.of(bodyWith(INTERVALS, HOURS, "14", "null", "16"), "silentTabletThresholdSeconds"),
                Arguments.of(bodyWith(INTERVALS, HOURS, "14", "15", null), "maxBatchSize"),
                Arguments.of(bodyWith(INTERVALS, HOURS, "14", "15", "null"), "maxBatchSize"),
                // Cadences.
                Arguments.of(
                        bodyWith("{\"onRideSeconds\":12,\"offDutySeconds\":13}", HOURS, "14", "15", "16"),
                        "reportingIntervals.idleSeconds"),
                Arguments.of(
                        bodyWith("{\"idleSeconds\":0,\"onRideSeconds\":12,\"offDutySeconds\":13}", HOURS, "14", "15", "16"),
                        "reportingIntervals.idleSeconds"),
                Arguments.of(
                        bodyWith("{\"idleSeconds\":11,\"onRideSeconds\":-1,\"offDutySeconds\":13}", HOURS, "14", "15", "16"),
                        "reportingIntervals.onRideSeconds"),
                Arguments.of(
                        bodyWith("{\"idleSeconds\":11,\"onRideSeconds\":12,\"offDutySeconds\":0}", HOURS, "14", "15", "16"),
                        "reportingIntervals.offDutySeconds"),
                Arguments.of(
                        bodyWith("{\"idleSeconds\":1.5,\"onRideSeconds\":12,\"offDutySeconds\":13}", HOURS, "14", "15", "16"),
                        "reportingIntervals.idleSeconds"),
                // Entiers.
                Arguments.of(bodyWith(INTERVALS, HOURS, "0", "15", "16"), "offDutyMovementThresholdMeters"),
                Arguments.of(bodyWith(INTERVALS, HOURS, "14", "0", "16"), "silentTabletThresholdSeconds"),
                Arguments.of(bodyWith(INTERVALS, HOURS, "14", "15", "0"), "maxBatchSize"),
                Arguments.of(bodyWith(INTERVALS, HOURS, "14", "15", "-4"), "maxBatchSize"),
                Arguments.of(bodyWith(INTERVALS, HOURS, "14", "15", "2147483648"), "maxBatchSize"),
                Arguments.of(bodyWith(INTERVALS, HOURS, "14", "15", "16.5"), "maxBatchSize"),
                Arguments.of(bodyWith(INTERVALS, HOURS, "14", "\"15\"", "16"), "silentTabletThresholdSeconds"),
                // Heures d'ouverture.
                Arguments.of(
                        bodyWith(INTERVALS, "{\"slots\":[" + slot("[\"MONDAY\"]", "06:00", "22:00") + "]}", "14", "15", "16"),
                        "operatingHours.timeZone"),
                Arguments.of(
                        bodyWith(INTERVALS, HOURS.replace("Africa/Dakar", "Europe/Paris"), "14", "15", "16"),
                        "operatingHours.timeZone"),
                Arguments.of(
                        bodyWith(INTERVALS, "{\"timeZone\":\"Africa/Dakar\"}", "14", "15", "16"), "operatingHours.slots"),
                Arguments.of(bodyWith(INTERVALS, hours(), "14", "15", "16"), "operatingHours.slots"),
                Arguments.of(
                        bodyWith(INTERVALS, hours("{\"opensAt\":\"06:00\",\"closesAt\":\"22:00\"}"), "14", "15", "16"),
                        "operatingHours.slots[0].daysOfWeek"),
                Arguments.of(
                        bodyWith(INTERVALS, hours(slot("[]", "06:00", "22:00")), "14", "15", "16"),
                        "operatingHours.slots[0].daysOfWeek"),
                Arguments.of(
                        bodyWith(INTERVALS, hours(slot("[\"MONDAY\",\"MONDAY\"]", "06:00", "22:00")), "14", "15", "16"),
                        "operatingHours.slots[0].daysOfWeek"),
                Arguments.of(
                        bodyWith(INTERVALS, hours(slot("[\"MONDAY\",\"LUNDI\"]", "06:00", "22:00")), "14", "15", "16"),
                        "operatingHours.slots[0].daysOfWeek[1]"),
                Arguments.of(
                        bodyWith(INTERVALS, hours(slot("[\"MONDAY\"]", "6:00", "22:00")), "14", "15", "16"),
                        "operatingHours.slots[0].opensAt"),
                Arguments.of(
                        bodyWith(INTERVALS, hours(slot("[\"MONDAY\"]", "24:00", "22:00")), "14", "15", "16"),
                        "operatingHours.slots[0].opensAt"),
                Arguments.of(
                        bodyWith(INTERVALS, hours(slot("[\"MONDAY\"]", "06:00", "22:60")), "14", "15", "16"),
                        "operatingHours.slots[0].closesAt"),
                Arguments.of(
                        bodyWith(INTERVALS, hours(slot("[\"MONDAY\"]", "06:00", "22h00")), "14", "15", "16"),
                        "operatingHours.slots[0].closesAt"),
                Arguments.of(
                        bodyWith(INTERVALS,
                                hours(slot("[\"MONDAY\"]", "06:00", "22:00"), slot("[\"TUESDAY\"]", "06:00", "99:99")),
                                "14", "15", "16"),
                        "operatingHours.slots[1].closesAt"));
    }

    @ParameterizedTest(name = "{1} : {0}")
    @MethodSource("invalidBodies")
    void anInvalidBodyIsRefusedAndWritesNothing(String body, String field) throws Exception {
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

    /** Un refus n'efface rien : les valeurs en vigueur restent inchangées, le journal aussi. */
    @ParameterizedTest(name = "{1} : {0}")
    @MethodSource("invalidBodies")
    void aRefusedSaveKeepsTheValuesInForce(String body, String field) throws Exception {
        mvc.perform(put(BODY, "ADMIN")).andExpect(status().isOk());

        mvc.perform(put(body, "ADMIN")).andExpect(status().isBadRequest());

        String response = mvc.perform(get("ADMIN")).andReturn().getResponse().getContentAsString();
        assertThat(json(response)).isEqualTo(json(BODY));
        assertThat(journalRows()).isEqualTo(1);
    }

    @ParameterizedTest(name = "[{index}] corps {0}")
    @ValueSource(strings = {"", "not json", "[]", "\"text\"", "{\"reportingIntervals\":"})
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
                new Route("getTrackingSettings", HttpMethod.GET, READERS),
                new Route("updateTrackingSettings", HttpMethod.PUT, WRITERS));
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

    /** Un administrateur a d'abord saisi des valeurs : un rôle autorisé reçoit 200, les autres 403. */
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
        }
    }

    /** Seul l'administrateur modifie : le responsable de flotte lit, sans modifier. */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"OPERATOR", "FLEET_MANAGER", "SUPPORT", "PASSENGER", "DRIVER", "TABLET"})
    void aRoleOtherThanAdminCannotChangeAnything(String role) throws Exception {
        mvc.perform(put(BODY, role)).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));

        assertThat(settingsRows()).isZero();
        assertThat(journalRows()).isZero();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"OPERATOR", "SUPPORT", "PASSENGER", "DRIVER", "TABLET"})
    void aRoleOtherThanFleetManagerOrAdminCannotRead(String role) throws Exception {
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
    void theFirstSaveIsJournaledWithoutPreviousValues() throws Exception {
        UUID admin = UUID.randomUUID();
        Instant before = Instant.now();

        mvc.perform(put(BODY, "ADMIN", admin)).andExpect(status().isOk());

        Instant after = Instant.now();
        assertThat(journalRows()).isEqualTo(1);
        assertThat(journalAuthors()).containsExactly(admin);
        assertThat(previousSettings(0)).isNull();
        assertThat(newSettings(0)).isEqualTo(json(BODY));
        assertThat(journalTimes().get(0)).isBetween(before.minusSeconds(1), after.plusSeconds(1));
        assertThat(jdbc.queryForObject("SELECT updated_by_user_id FROM fidju.tracking_settings", UUID.class))
                .isEqualTo(admin);
    }

    @Test
    void aLaterSaveIsJournaledWithOldAndNewValuesAndItsOwnAuthor() throws Exception {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        mvc.perform(put(BODY, "ADMIN", first)).andExpect(status().isOk());

        mvc.perform(put(BODY_OTHER, "ADMIN", second)).andExpect(status().isOk());

        assertThat(journalRows()).isEqualTo(2);
        assertThat(journalAuthors()).containsExactly(first, second);
        assertThat(previousSettings(1)).isEqualTo(json(BODY));
        assertThat(newSettings(1)).isEqualTo(json(BODY_OTHER));
        assertThat(journalTimes().get(1)).isAfterOrEqualTo(journalTimes().get(0));
        assertThat(jdbc.queryForObject("SELECT updated_by_user_id FROM fidju.tracking_settings", UUID.class))
                .isEqualTo(second);
    }

    /** Valeurs identiques à celles en vigueur : même 200, aucune nouvelle ligne de journal. */
    @Test
    void identicalValuesChangeNothingAndAreNotJournaled() throws Exception {
        mvc.perform(put(BODY, "ADMIN")).andExpect(status().isOk());

        mvc.perform(put(BODY, "ADMIN")).andExpect(status().isOk()).andExpect(jsonPath("$.maxBatchSize").value(16));

        assertThat(journalRows()).isEqualTo(1);
    }

    /** Une seule valeur modifiée est une modification. */
    @Test
    void changingASingleValueIsAChange() throws Exception {
        mvc.perform(put(BODY, "ADMIN")).andExpect(status().isOk());

        mvc.perform(put(body(11, 12, 13, HOURS, 14, 15, 17), "ADMIN")).andExpect(status().isOk());

        assertThat(journalRows()).isEqualTo(2);
        assertThat(newSettings(1).get("maxBatchSize").asInt()).isEqualTo(17);
        assertThat(previousSettings(1).get("maxBatchSize").asInt()).isEqualTo(16);
    }

    @Test
    void aRefusedSaveIsNotJournaled() throws Exception {
        mvc.perform(put(BODY, "ADMIN")).andExpect(status().isOk());
        mvc.perform(put(body(0, 12, 13, HOURS, 14, 15, 16), "ADMIN")).andExpect(status().isBadRequest());
        mvc.perform(put(BODY_OTHER, "FLEET_MANAGER")).andExpect(status().isForbidden());

        assertThat(journalRows()).isEqualTo(1);
    }

    /** Aucune route n'expose le journal. */
    @Test
    void noRouteExposesTheJournal() throws Exception {
        mvc.perform(put(BODY, "ADMIN")).andExpect(status().isOk());

        for (String path : List.of(
                PATH + "/changes", PATH + "/journal", PATH + "/history", "/api/v1/admin/tracking/settings-changes")) {
            var response = mvc.perform(MockMvcRequestBuilders.get(path)
                            .header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor("ADMIN").bearer()))
                    .andReturn()
                    .getResponse();
            assertThat(response.getStatus()).as(path).isIn(403, 404, 405);
            assertThat(response.getContentAsString()).as(path).doesNotContain("previous_settings");
        }
    }

    /** {@code fidju_app} : SELECT et INSERT seuls sur le journal ; la table des paramètres reste modifiable. */
    @Test
    void theAppRoleCanOnlyReadAndAppendTheJournal() {
        for (String kept : new String[] {"SELECT", "INSERT"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.tracking_settings_changes', ?)", Boolean.class, kept))
                    .as(kept)
                    .isTrue();
        }
        for (String revoked : new String[] {"UPDATE", "DELETE", "TRUNCATE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.tracking_settings_changes', ?)", Boolean.class, revoked))
                    .as(revoked)
                    .isFalse();
        }
        for (String kept : new String[] {"SELECT", "INSERT", "UPDATE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.tracking_settings', ?)", Boolean.class, kept))
                    .as(kept)
                    .isTrue();
        }
        for (String revoked : new String[] {"DELETE", "TRUNCATE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.tracking_settings', ?)", Boolean.class, revoked))
                    .as(revoked)
                    .isFalse();
        }
    }

    // ---------------------------------------------------------------- une seule ligne en vigueur

    @Test
    void theDatabaseAdmitsASingleRowAndTheContractBounds() {
        String insert = "INSERT INTO fidju.tracking_settings (id, idle_seconds, on_ride_seconds, off_duty_seconds,"
                + " operating_hours, off_duty_movement_threshold_meters, silent_tablet_threshold_seconds,"
                + " max_batch_size, updated_by_user_id, updated_at)"
                + " VALUES (?, ?, 12, 13, CAST(? AS jsonb), 14, 15, 16, ?, now())";
        UUID author = UUID.randomUUID();
        String validHours = HOURS;
        JdbcTemplate owner = TestDatabase.owner();
        assertThatThrownBy(() -> owner.update(insert, 2, 11, validHours, author))
                .hasMessageContaining("tracking_settings_single_row_ck");
        assertThatThrownBy(() -> owner.update(insert, 1, 0, validHours, author))
                .hasMessageContaining("tracking_settings_intervals_ck");
        assertThatThrownBy(() -> owner.update(insert, 1, 11, validHours.replace("Africa/Dakar", "UTC"), author))
                .hasMessageContaining("tracking_settings_operating_hours_ck");
        assertThatThrownBy(() -> owner.update(insert, 1, 11, hours(), author))
                .hasMessageContaining("tracking_settings_operating_hours_ck");

        owner.update(insert, 1, 11, validHours, author);
        assertThatThrownBy(() -> owner.update(insert, 1, 12, validHours, author))
                .hasMessageContaining("tracking_settings_pk");
    }

    // ---------------------------------------------------------------- idempotence (Idempotency-Key facultatif)

    @Test
    void aReplayedRequestGetsTheStoredResponseAndNoDuplicate() throws Exception {
        UUID admin = UUID.randomUUID();
        UUID key = UUID.randomUUID();

        mvc.perform(putKeyed(BODY, admin, key))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andExpect(jsonPath("$.maxBatchSize").value(16));

        mvc.perform(putKeyed(BODY, admin, key))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.maxBatchSize").value(16))
                .andExpect(jsonPath("$.operatingHours.slots[0].opensAt").value("06:00"));

        assertThat(journalRows()).isEqualTo(1);
        assertThat(idempotentRows()).isEqualTo(1);
    }

    /** Le renvoi tardif d'une ancienne requête n'efface pas une saisie plus récente. */
    @Test
    void aLateReplayDoesNotUndoALaterSave() throws Exception {
        UUID admin = UUID.randomUUID();
        UUID key = UUID.randomUUID();
        mvc.perform(putKeyed(BODY, admin, key)).andExpect(status().isOk());
        mvc.perform(put(BODY_OTHER, "ADMIN", admin)).andExpect(status().isOk());

        mvc.perform(putKeyed(BODY, admin, key))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.maxBatchSize").value(16));

        String response = mvc.perform(get("ADMIN")).andReturn().getResponse().getContentAsString();
        assertThat(json(response)).isEqualTo(json(BODY_OTHER));
        assertThat(journalRows()).isEqualTo(2);
    }

    @Test
    void theSameKeyWithAnotherBodyIsRefused() throws Exception {
        UUID admin = UUID.randomUUID();
        UUID key = UUID.randomUUID();
        mvc.perform(putKeyed(BODY, admin, key)).andExpect(status().isOk());

        mvc.perform(putKeyed(BODY_OTHER, admin, key))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        // Une seule valeur différente, ou une seule heure, est un autre corps.
        mvc.perform(putKeyed(body(11, 12, 13, HOURS, 14, 15, 17), admin, key))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        mvc.perform(putKeyed(body(11, 12, 13, HOURS.replace("22:30", "22:31"), 14, 15, 16), admin, key))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));

        String response = mvc.perform(get("ADMIN")).andReturn().getResponse().getContentAsString();
        assertThat(json(response)).isEqualTo(json(BODY));
        assertThat(journalRows()).isEqualTo(1);
    }

    @Test
    void theSameKeyFromAnotherCallerIsAnotherRequest() throws Exception {
        UUID key = UUID.randomUUID();
        mvc.perform(putKeyed(BODY, UUID.randomUUID(), key)).andExpect(status().isOk());

        mvc.perform(putKeyed(BODY_OTHER, UUID.randomUUID(), key))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andExpect(jsonPath("$.maxBatchSize").value(26));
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

        mvc.perform(putKeyed(body(0, 12, 13, HOURS, 14, 15, 16), admin, key)).andExpect(status().isBadRequest());
        assertThat(idempotentRows()).isZero();

        mvc.perform(putKeyed(BODY, admin, key)).andExpect(status().isOk());
        assertThat(journalRows()).isEqualTo(1);
    }

    /** Sans en-tête, rien n'est mémorisé. */
    @Test
    void withoutAKeyNothingIsStored() throws Exception {
        mvc.perform(put(BODY, "ADMIN")).andExpect(status().isOk());
        mvc.perform(put(BODY_OTHER, "ADMIN"))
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
                String body = i % 2 == 0 ? BODY : BODY_OTHER;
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
        int rows = journalRows();
        assertThat(rows).isGreaterThanOrEqualTo(1);
        assertThat(previousSettings(0)).isNull();
        for (int i = 1; i < rows; i++) {
            assertThat(previousSettings(i)).isEqualTo(newSettings(i - 1));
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
        return jdbc.queryForObject(
                "SELECT count(*) FROM fidju.tracking_idempotent_requests WHERE operation = 'updateTrackingSettings'",
                Integer.class);
    }

    private int settingsRows() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.tracking_settings", Integer.class);
    }

    private int journalRows() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.tracking_settings_changes", Integer.class);
    }

    private List<UUID> journalAuthors() {
        return jdbc.queryForList(
                "SELECT changed_by_user_id FROM fidju.tracking_settings_changes ORDER BY changed_at, id", UUID.class);
    }

    private List<Instant> journalTimes() {
        return jdbc
                .queryForList("SELECT changed_at FROM fidju.tracking_settings_changes ORDER BY changed_at, id",
                        java.time.OffsetDateTime.class)
                .stream()
                .map(java.time.OffsetDateTime::toInstant)
                .toList();
    }

    /** Anciennes valeurs de la ligne de journal de rang donné (dans l'ordre des dates), {@code null} à la première saisie. */
    private JsonNode previousSettings(int line) {
        String text = jdbc.queryForList(
                        "SELECT previous_settings::text FROM fidju.tracking_settings_changes ORDER BY changed_at, id",
                        String.class)
                .get(line);
        return text == null ? null : json(text);
    }

    private JsonNode newSettings(int line) {
        return json(jdbc.queryForList(
                        "SELECT new_settings::text FROM fidju.tracking_settings_changes ORDER BY changed_at, id",
                        String.class)
                .get(line));
    }
}
