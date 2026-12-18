package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;
import sn.fidju.shared.WaveQrPaymentSetting;

/**
 * {@code Shift.waveQrPaymentEnabled} (ADR 0089, issue #634, contrat 3.26.0) de bout en bout : rendu par {@code
 * openShift} et {@code getCurrentShift} avec la valeur du réglage « paiement Wave par QR fixe actif », absent de {@code
 * closeShift}, {@code getShiftSummary} et {@code listShifts}. Le contexte ne porte aucune valeur de réglage : la valeur
 * par défaut, inactif, est celle qui est lue, sauf quand le test active le réglage (espion de {@code
 * WaveQrPaymentSetting}).
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
class ShiftWaveQrPaymentEnabledApiIntegrationTests {

    private static final String SHIFTS = "/api/v1/driver/shifts";
    private static final String KEY = "Idempotency-Key";
    private static final String OPEN_BODY = "{\"startOdometerKm\":1000}";

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000009e7");
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000009f7");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoSpyBean
    private WaveQrPaymentSetting setting;

    private UUID driver;

    @BeforeEach
    void aVehicleAndNoShift() {
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.alerts WHERE vehicle_id = ?", V1);
        jdbc.update("DELETE FROM fidju.planned_shift_changes");
        jdbc.update("DELETE FROM fidju.planned_shifts");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status, created_at)"
                        + " VALUES (?, 'ZG-957', 'Modèle fictif', 3, 1000, 'ACTIVE', now())",
                V1);
        TestTablets.insert(jdbc, T1, V1);
        TestTablets.ensureRoleTablet(jdbc);
        driver = UUID.randomUUID();
    }

    // ---------------------------------------------------------------- openShift

    @Test
    void openShiftRendersFalseWhenTheSettingIsInactive() throws Exception {
        open(UUID.randomUUID())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.waveQrPaymentEnabled").value(false));
    }

    @Test
    void openShiftRendersTrueWhenTheSettingIsActive() throws Exception {
        doReturn(true).when(setting).isEnabled();

        open(UUID.randomUUID())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.waveQrPaymentEnabled").value(true));
    }

    @Test
    void anOpenShiftReplayGivesTheValueOfTheFirstExecution() throws Exception {
        UUID key = UUID.randomUUID();
        String first = open(key)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.waveQrPaymentEnabled").value(false))
                .andReturn()
                .getResponse()
                .getContentAsString();

        doReturn(true).when(setting).isEnabled();

        String replay = open(key)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.waveQrPaymentEnabled").value(false))
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(replay).isEqualTo(first);
    }

    // ---------------------------------------------------------------- getCurrentShift

    @Test
    void theCurrentShiftRendersTheValueAtTheTimeOfTheRequest() throws Exception {
        open(UUID.randomUUID()).andExpect(status().isCreated());

        as(get(SHIFTS + "/current"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.waveQrPaymentEnabled").value(false));

        doReturn(true).when(setting).isEnabled();

        as(get(SHIFTS + "/current"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.waveQrPaymentEnabled").value(true));
    }

    // ---------------------------------------------------------------- absent des autres opérations

    @Test
    void theFieldIsAbsentFromEveryOtherOperationWhenTheSettingIsInactive() throws Exception {
        assertAbsentFromTheOtherOperations(false);
    }

    @Test
    void theFieldIsAbsentFromEveryOtherOperationWhenTheSettingIsActive() throws Exception {
        assertAbsentFromTheOtherOperations(true);
    }

    private void assertAbsentFromTheOtherOperations(boolean enabled) throws Exception {
        doReturn(enabled).when(setting).isEnabled();
        String opened = open(UUID.randomUUID())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.waveQrPaymentEnabled").value(enabled))
                .andReturn()
                .getResponse()
                .getContentAsString();
        UUID shift = UUID.fromString(JsonPath.read(opened, "$.id"));

        // Service ouvert : récapitulatif et liste.
        as(get("/api/v1/shifts/" + shift + "/summary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shift.waveQrPaymentEnabled").doesNotExist());
        mvc.perform(get("/api/v1/shifts")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor("FLEET_MANAGER").bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].waveQrPaymentEnabled").doesNotExist());

        // Fermeture, puis récapitulatif du service fermé.
        as(post(SHIFTS + "/" + shift + "/close")
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"endOdometerKm\":1010}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shift.status").value("CLOSED"))
                .andExpect(jsonPath("$.shift.waveQrPaymentEnabled").doesNotExist());
        as(get("/api/v1/shifts/" + shift + "/summary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shift.waveQrPaymentEnabled").doesNotExist());
    }

    // ---------------------------------------------------------------- outils

    private ResultActions open(UUID key) throws Exception {
        return as(post(SHIFTS)
                .header(KEY, key.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(OPEN_BODY));
    }

    private ResultActions as(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(
                HttpHeaders.AUTHORIZATION, TestTokens.driverOn(T1).subject(driver.toString()).bearer()));
    }
}
