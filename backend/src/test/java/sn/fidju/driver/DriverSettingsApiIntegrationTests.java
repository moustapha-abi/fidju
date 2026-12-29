package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Paramètres du module chauffeurs de bout en bout : sécurité, contrôleur, journal, idempotence et vraie base. Les
 * valeurs sont celles du test : le contrat n'en fixe aucune.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
class DriverSettingsApiIntegrationTests {

    private static final String PATH = "/api/v1/admin/driver/settings";
    private static final String BODY = "{\"licenseExpiryNoticeDays\":12,\"plannedShiftToleranceMinutes\":0}";
    private static final String OTHER_BODY = "{\"licenseExpiryNoticeDays\":20,\"plannedShiftToleranceMinutes\":7}";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void startWithoutSettings() {
        JdbcTemplate owner = TestDatabase.owner();
        owner.update("DELETE FROM fidju.driver_settings");
        owner.update("DELETE FROM fidju.driver_settings_changes");
        owner.update("DELETE FROM fidju.driver_idempotent_requests");
    }

    @AfterEach
    void leaveNoSettings() {
        TestDatabase.owner().update("DELETE FROM fidju.driver_settings");
    }

    @ParameterizedTest
    @ValueSource(strings = {"FLEET_MANAGER", "ADMIN"})
    void settingsNeverSavedAreNotFoundNotADefault(String role) throws Exception {
        mvc.perform(get(role))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("DRIVER_SETTINGS_NOT_SET"))
                .andExpect(jsonPath("$.type").value("https://fidju.sn/problems/driver-settings-not-set"))
                .andExpect(jsonPath("$.instance").value(PATH));
        assertThat(count("driver_settings")).isZero();
    }

    @Test
    void aSaveIsReadBackAndALaterSaveReplacesIt() throws Exception {
        mvc.perform(put(BODY, "ADMIN", UUID.randomUUID())).andExpect(status().isOk());
        mvc.perform(put(OTHER_BODY, "ADMIN", UUID.randomUUID())).andExpect(status().isOk());

        mvc.perform(get("FLEET_MANAGER"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.licenseExpiryNoticeDays").value(20))
                .andExpect(jsonPath("$.plannedShiftToleranceMinutes").value(7))
                .andExpect(jsonPath("$.length()").value(2));
        assertThat(count("driver_settings")).isEqualTo(1);
    }

    static Stream<Arguments> invalidBodies() {
        return Stream.of(
                Arguments.of("{\"licenseExpiryNoticeDays\":0,\"plannedShiftToleranceMinutes\":0}",
                        "licenseExpiryNoticeDays"),
                Arguments.of("{\"licenseExpiryNoticeDays\":1,\"plannedShiftToleranceMinutes\":-1}",
                        "plannedShiftToleranceMinutes"),
                Arguments.of("{\"licenseExpiryNoticeDays\":1}", "plannedShiftToleranceMinutes"),
                Arguments.of("{\"licenseExpiryNoticeDays\":null,\"plannedShiftToleranceMinutes\":0}",
                        "licenseExpiryNoticeDays"),
                Arguments.of("{\"licenseExpiryNoticeDays\":1.5,\"plannedShiftToleranceMinutes\":0}",
                        "licenseExpiryNoticeDays"),
                Arguments.of("{}", "licenseExpiryNoticeDays"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidBodies")
    void anInvalidBodyIsRefusedAndWritesNothing(String body, String field) throws Exception {
        UUID admin = UUID.randomUUID();
        mvc.perform(putKeyed(body, admin, UUID.randomUUID()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors[0].field").value(field));
        assertThat(count("driver_settings")).isZero();
        assertThat(count("driver_settings_changes")).isZero();
        assertThat(count("driver_idempotent_requests")).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"PASSENGER", "DRIVER", "OPERATOR", "SUPPORT", "TABLET"})
    void otherRolesNeitherReadNorWrite(String role) throws Exception {
        mvc.perform(get(role)).andExpect(status().isForbidden());
        mvc.perform(put(BODY, role, UUID.randomUUID())).andExpect(status().isForbidden());
        assertThat(count("driver_settings")).isZero();
    }

    @Test
    void theFleetManagerCannotWriteAndATokenIsRequired() throws Exception {
        mvc.perform(put(BODY, "FLEET_MANAGER", UUID.randomUUID())).andExpect(status().isForbidden());
        mvc.perform(MockMvcRequestBuilders.get(PATH)).andExpect(status().isUnauthorized());
        assertThat(count("driver_settings")).isZero();
    }

    @Test
    void theJournalKeepsWhoWhenBeforeAndAfter() throws Exception {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        mvc.perform(put(BODY, "ADMIN", first)).andExpect(status().isOk());
        mvc.perform(put(OTHER_BODY, "ADMIN", second)).andExpect(status().isOk());
        // Valeurs identiques, sans clé : aucune ligne de plus.
        mvc.perform(put(OTHER_BODY, "ADMIN", second)).andExpect(status().isOk());

        List<Map<String, Object>> journal =
                jdbc.queryForList("SELECT * FROM fidju.driver_settings_changes ORDER BY changed_at, id");
        assertThat(journal).hasSize(2);
        assertThat(journal.get(0))
                .containsEntry("changed_by_user_id", first)
                .containsEntry("previous_notice_days", null)
                .containsEntry("previous_tolerance_minutes", null)
                .containsEntry("new_notice_days", 12)
                .containsEntry("new_tolerance_minutes", 0);
        assertThat(journal.get(1))
                .containsEntry("changed_by_user_id", second)
                .containsEntry("previous_notice_days", 12)
                .containsEntry("previous_tolerance_minutes", 0)
                .containsEntry("new_notice_days", 20)
                .containsEntry("new_tolerance_minutes", 7);
        assertThat(journal).allSatisfy(line -> assertThat(line.get("changed_at")).isNotNull());
    }

    @Test
    void aKeyedReplayDoesNotOverwriteALaterSaveAndAReusedKeyIsRefused() throws Exception {
        UUID admin = UUID.randomUUID();
        UUID key = UUID.randomUUID();
        mvc.perform(putKeyed(BODY, admin, key)).andExpect(status().isOk());
        mvc.perform(put(OTHER_BODY, "ADMIN", admin)).andExpect(status().isOk());

        mvc.perform(putKeyed(BODY, admin, key))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.licenseExpiryNoticeDays").value(12));
        mvc.perform(putKeyed(OTHER_BODY, admin, key))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));

        mvc.perform(get("ADMIN")).andExpect(jsonPath("$.licenseExpiryNoticeDays").value(20));
        assertThat(count("driver_settings_changes")).isEqualTo(2);
    }

    @Test
    void theAppRoleCannotRewriteTheJournalNorDeleteTheSettings() {
        assertThatThrownBy(() -> jdbc.update("UPDATE fidju.driver_settings_changes SET new_notice_days = 1"))
                .hasStackTraceContaining("permission denied");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM fidju.driver_settings_changes"))
                .hasStackTraceContaining("permission denied");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM fidju.driver_settings"))
                .hasStackTraceContaining("permission denied");
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM fidju." + table, Integer.class);
    }

    private static MockHttpServletRequestBuilder get(String role) {
        return MockMvcRequestBuilders.get(PATH)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).bearer());
    }

    private static MockHttpServletRequestBuilder put(String body, String role, UUID subject) {
        return MockMvcRequestBuilders.put(PATH)
                .header(HttpHeaders.AUTHORIZATION,
                        TestTokens.tokenFor(role).subject(subject.toString()).bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    private static MockHttpServletRequestBuilder putKeyed(String body, UUID admin, UUID key) {
        return put(body, "ADMIN", admin).header("Idempotency-Key", key.toString());
    }
}
