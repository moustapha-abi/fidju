package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.TestTrackingSettings;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * {@code getTabletReportingConfig} (L1-TRK-01, issue #123) de bout en bout dans le cœur : jetons signés localement et
 * contrôles réels de la sécurité (tablette identifiée, non révoquée, rôles), contrôleur, API publique du module Flotte
 * et vraie base PostgreSQL (Testcontainers). Les paramètres de suivi sont ceux de {@link TestTrackingSettings} (valeurs
 * d'essai, pas des valeurs décidées). Journaux du cœur en {@code DEBUG} pendant chaque test : ni immatriculation, ni
 * numéro de parc, ni kilométrage ne doivent y apparaître.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class TabletReportingConfigApiIntegrationTests {

    private static final String PATH = "/api/v1/tracking/reporting-config";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-000000000b01");
    private static final UUID VEHICLE_NO_READING = UUID.fromString("0190d0a0-0000-7000-8000-000000000b02");
    private static final UUID TABLET = UUID.fromString("0190d0a0-0000-7000-8000-000000000b11");
    private static final UUID TABLET_NO_READING = UUID.fromString("0190d0a0-0000-7000-8000-000000000b12");
    private static final UUID READING = UUID.fromString("0190d0a0-0000-7000-8000-000000000c01");
    private static final UUID REPLACEMENT = UUID.fromString("0190d0a0-0000-7000-8000-000000000c02");
    private static final UUID FREE_TABLET = UUID.fromString("0190d0a0-0000-7000-8000-000000000b13");
    private static final UUID REVOKED_TABLET = UUID.fromString("0190d0a0-0000-7000-8000-000000000b14");

    /** Valeurs reconnaissables dans les journaux. */
    private static final String PLATE = "ZG-CFG-4242";
    private static final String FLEET_NUMBER = "PARC-77";
    private static final long ODOMETER = 123_457L;

    /** Propriétés du schéma {@code TabletReportingConfig} : rien d'autre ne doit sortir. */
    private static final Set<String> CONTRACT_FIELDS = Set.of(
            "vehicleId", "vehicle", "lastOdometerKm", "reportingIntervals", "operatingHours", "maxBatchSize");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private LoggingSystem loggingSystem;

    @BeforeEach
    void fleet() {
        cleanup();
        jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, fleet_number, model, seat_capacity, odometer_km,"
                + " status, created_at) VALUES (?, ?, ?, 'Bajaj RE', 3, ?, 'ACTIVE', now())",
                VEHICLE, PLATE, FLEET_NUMBER, ODOMETER);
        insertManualReading(READING, VEHICLE, ODOMETER);
        // Véhicule jamais relevé : kilométrage de départ 0, sans numéro de parc.
        jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status,"
                + " created_at) VALUES (?, 'ZG-CFG-0', 'Bajaj RE', 3, 0, 'ACTIVE', now())", VEHICLE_NO_READING);
        TestTablets.insert(jdbc, TABLET, VEHICLE);
        TestTablets.insert(jdbc, TABLET_NO_READING, VEHICLE_NO_READING);
        TestTablets.insert(jdbc, FREE_TABLET, null);
        TestTablets.insert(jdbc, REVOKED_TABLET, null);
        TestTablets.revoke(jdbc, REVOKED_TABLET);
        TestTablets.ensureRoleTablet(jdbc);
        loggingSystem.setLogLevel("sn.fidju", LogLevel.DEBUG);
    }

    private void insertManualReading(UUID id, UUID vehicle, long km) {
        jdbc.update("INSERT INTO fidju.odometer_readings (id, vehicle_id, odometer_km, source, status, recorded_at,"
                + " order_key, created_at) VALUES (?, ?, ?, 'MANUAL', 'VALID', now(), ?, now())", id, vehicle, km, id);
    }

    @AfterEach
    void cleanup() {
        loggingSystem.setLogLevel("sn.fidju", null);
        TestTrackingSettings.clear();
        jdbc.update("DELETE FROM fidju.tablets WHERE id IN (?, ?, ?, ?)", TABLET, TABLET_NO_READING, FREE_TABLET,
                REVOKED_TABLET);
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings WHERE vehicle_id IN (?, ?)", VEHICLE,
                VEHICLE_NO_READING);
        jdbc.update("DELETE FROM fidju.vehicles WHERE id IN (?, ?)", VEHICLE, VEHICLE_NO_READING);
    }

    // ---------------------------------------------------------------- paramètres jamais saisis

    @Test
    void neverEnteredSettingsAreAbsentAndNothingIsInvented() throws Exception {
        ResultActions result = call(TestTokens.driverOn(TABLET).bearer()).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.reportingIntervals").doesNotExist())
                .andExpect(jsonPath("$.operatingHours").doesNotExist())
                .andExpect(jsonPath("$.maxBatchSize").doesNotExist())
                // Véhicule et dernier relevé rendus comme d'habitude.
                .andExpect(jsonPath("$.vehicleId").value(VEHICLE.toString()))
                .andExpect(jsonPath("$.vehicle.plateNumber").value(PLATE))
                .andExpect(jsonPath("$.lastOdometerKm").value(ODOMETER));
        assertThat(fields(result)).containsExactlyInAnyOrder("vehicleId", "vehicle", "lastOdometerKm");

        // Même chose pour le rôle TABLET (écran de connexion), sans le relevé.
        result = call(TestTokens.tabletAccount(TABLET).bearer()).andExpect(status().isOk())
                .andExpect(jsonPath("$.vehicle.plateNumber").value(PLATE));
        assertThat(fields(result)).containsExactlyInAnyOrder("vehicleId", "vehicle");
    }

    // ---------------------------------------------------------------- paramètres saisis

    @Test
    void enteredSettingsAreReturnedAndReadAgainOnEveryCall() throws Exception {
        TestTrackingSettings.set(40);

        ResultActions result = call(TestTokens.driverOn(TABLET).bearer()).andExpect(status().isOk())
                .andExpect(jsonPath("$.reportingIntervals.idleSeconds").value(11))
                .andExpect(jsonPath("$.reportingIntervals.onRideSeconds").value(12))
                .andExpect(jsonPath("$.reportingIntervals.offDutySeconds").value(13))
                .andExpect(jsonPath("$.operatingHours.timeZone").value("Africa/Dakar"))
                .andExpect(jsonPath("$.operatingHours.slots[0].daysOfWeek[0]").value("MONDAY"))
                .andExpect(jsonPath("$.operatingHours.slots[0].opensAt").value("06:00"))
                .andExpect(jsonPath("$.operatingHours.slots[0].closesAt").value("20:00"))
                .andExpect(jsonPath("$.maxBatchSize").value(40));
        // Rien de plus que le contrat : ni seuil hors service, ni délai de la tablette silencieuse.
        assertThat(fields(result)).isSubsetOf(CONTRACT_FIELDS);

        // Une nouvelle saisie vaut à l'appel suivant, sans redémarrage.
        TestTrackingSettings.set(7);
        call(TestTokens.tabletAccount(TABLET).bearer()).andExpect(status().isOk())
                .andExpect(jsonPath("$.maxBatchSize").value(7))
                .andExpect(jsonPath("$.reportingIntervals.idleSeconds").value(11));
    }

    // ---------------------------------------------------------------- véhicule de la tablette

    @Test
    void theVehicleIsTheOneOfTheCallingTablet() throws Exception {
        call(TestTokens.driverOn(TABLET).bearer()).andExpect(status().isOk())
                .andExpect(jsonPath("$.vehicleId").value(VEHICLE.toString()))
                .andExpect(jsonPath("$.vehicle.id").value(VEHICLE.toString()))
                .andExpect(jsonPath("$.vehicle.plateNumber").value(PLATE))
                .andExpect(jsonPath("$.vehicle.fleetNumber").value(FLEET_NUMBER));
        call(TestTokens.tabletAccount(TABLET_NO_READING).bearer()).andExpect(status().isOk())
                .andExpect(jsonPath("$.vehicleId").value(VEHICLE_NO_READING.toString()))
                .andExpect(jsonPath("$.vehicle.plateNumber").value("ZG-CFG-0"))
                .andExpect(jsonPath("$.vehicle.fleetNumber").isEmpty());
    }

    @Test
    void anUnassociatedTabletHasNoVehicle() throws Exception {
        for (String bearer : List.of(
                TestTokens.driverOn(FREE_TABLET).bearer(), TestTokens.tabletAccount(FREE_TABLET).bearer())) {
            call(bearer).andExpect(status().isOk())
                    .andExpect(jsonPath("$.vehicleId").value((Object) null))
                    .andExpect(jsonPath("$.vehicle").value((Object) null));
        }
        // DRIVER : relevé null sans véhicule, clé présente ; TABLET : toujours absent.
        call(TestTokens.driverOn(FREE_TABLET).bearer()).andExpect(jsonPath("$.lastOdometerKm").value((Object) null));
        assertThat(fields(call(TestTokens.driverOn(FREE_TABLET).bearer()))).contains("lastOdometerKm");
        assertThat(fields(call(TestTokens.tabletAccount(FREE_TABLET).bearer()))).doesNotContain("lastOdometerKm");
    }

    // ---------------------------------------------------------------- dernier relevé

    @Test
    void theDriverReadsTheLastValidReadingOfTheVehicle() throws Exception {
        call(TestTokens.driverOn(TABLET).bearer()).andExpect(jsonPath("$.lastOdometerKm").value(ODOMETER));
    }

    @Test
    void aVehicleWithoutAnyValidReadingGivesANullOdometerForTheDriver() throws Exception {
        // Aucun relevé : null (contrat), clé présente, malgré le kilométrage de départ de la fiche du véhicule.
        ResultActions never = call(TestTokens.driverOn(TABLET_NO_READING).bearer()).andExpect(status().isOk())
                .andExpect(jsonPath("$.lastOdometerKm").value((Object) null));
        assertThat(fields(never)).contains("lastOdometerKm");
    }

    /**
     * Une correction invalide le relevé et le remplace : le dernier relevé valide est le remplacement. Un relevé
     * invalidé a toujours un remplacement valide (V25) : « tous invalidés » n'existe pas.
     */
    @Test
    void aCorrectedReadingIsReplacedByItsReplacement() throws Exception {
        jdbc.update("INSERT INTO fidju.odometer_readings (id, vehicle_id, odometer_km, source, status,"
                + " corrects_reading_id, recorded_at, order_key, created_at)"
                + " SELECT ?, vehicle_id, 120000, 'CORRECTION', 'VALID', id, recorded_at, order_key, now()"
                + " FROM fidju.odometer_readings WHERE id = ?", REPLACEMENT, READING);
        TestDatabase.owner().update("UPDATE fidju.odometer_readings SET status = 'INVALIDATED',"
                + " invalidation_reason = 'Erreur de saisie', invalidated_by_user_id = ?,"
                + " invalidated_by_role = 'FLEET_MANAGER', invalidated_at = now(), replacement_reading_id = ?"
                + " WHERE id = ?", UUID.randomUUID(), REPLACEMENT, READING);
        call(TestTokens.driverOn(TABLET).bearer()).andExpect(jsonPath("$.lastOdometerKm").value(120_000));
    }

    @Test
    void theTabletRoleNeverReceivesTheOdometer() throws Exception {
        for (UUID tablet : List.of(TABLET, TABLET_NO_READING, FREE_TABLET)) {
            ResultActions result = call(TestTokens.tabletAccount(tablet).bearer()).andExpect(status().isOk())
                    .andExpect(jsonPath("$.lastOdometerKm").doesNotExist())
                    .andExpect(content().string(not(containsString("lastOdometerKm"))))
                    .andExpect(content().string(not(containsString(String.valueOf(ODOMETER)))));
            assertThat(fields(result)).doesNotContain("lastOdometerKm");
        }
    }

    // ---------------------------------------------------------------- identité de la tablette

    @Test
    void aTokenOfNoTabletOfTheFleetIsRefused() throws Exception {
        call(TestTokens.tabletAccount(UUID.randomUUID()).bearer()).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TABLET_IDENTITY_REQUIRED"));
        call(TestTokens.token("fidju-driver-app", "DRIVER").bearer()).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TABLET_IDENTITY_REQUIRED"));
        call(TestTokens.driverOn(UUID.randomUUID()).bearer()).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TABLET_IDENTITY_REQUIRED"));
    }

    @Test
    void aRevokedTabletIsRefusedForBothRoles() throws Exception {
        call(TestTokens.tabletAccount(REVOKED_TABLET).bearer()).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TABLET_REVOKED"));
        call(TestTokens.driverOn(REVOKED_TABLET).bearer()).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TABLET_REVOKED"));
    }

    @Test
    void aTabletRevokedAfterItsTokenWasIssuedIsRefusedAtOnce() throws Exception {
        String bearer = TestTokens.tabletAccount(TABLET).bearer();
        call(bearer).andExpect(status().isOk());
        TestTablets.revoke(jdbc, TABLET);
        call(bearer).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("TABLET_REVOKED"));
    }

    @Test
    void aTokenCarryingDriverAndTabletIsRefused() throws Exception {
        call(TestTokens.token(TestTokens.tabletClient(TABLET), "DRIVER", "TABLET").bearer())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        // TABLET d'un jeton d'utilisateur (sans la revendication du compte de service).
        call(TestTokens.token(TestTokens.tabletClient(TABLET), "TABLET").bearer())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    // ---------------------------------------------------------------- rôles

    @Test
    void aTokenIsRequired() throws Exception {
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"PASSENGER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN"})
    void everyOtherRoleIsRefused(String role) throws Exception {
        TestTrackingSettings.set(40);
        call(TestTokens.tokenFor(role).bearer()).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(content().string(not(containsString("reportingIntervals"))));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"DRIVER", "TABLET"})
    void bothAdmittedRolesAreServed(String role) throws Exception {
        call(TestTokens.tokenFor(role).bearer()).andExpect(status().isOk());
    }

    // ---------------------------------------------------------------- données personnelles

    @Test
    void nothingIsWrittenToTheLogs(CapturedOutput output) throws Exception {
        TestTrackingSettings.set(40);
        call(TestTokens.driverOn(TABLET).bearer()).andExpect(status().isOk());
        call(TestTokens.tabletAccount(TABLET).bearer()).andExpect(status().isOk());
        assertThat(output.getAll())
                .doesNotContain(PLATE)
                .doesNotContain(FLEET_NUMBER)
                .doesNotContain(String.valueOf(ODOMETER));
    }

    // ---------------------------------------------------------------- outils

    private ResultActions call(String authorization) throws Exception {
        return mvc.perform(get(PATH).header(HttpHeaders.AUTHORIZATION, authorization));
    }

    /** Noms des champs du corps de la réponse. */
    private static List<String> fields(ResultActions result) throws Exception {
        JsonNode body = MAPPER.readTree(result.andReturn().getResponse().getContentAsString());
        List<String> names = new ArrayList<>();
        body.fieldNames().forEachRemaining(names::add);
        return names;
    }
}
