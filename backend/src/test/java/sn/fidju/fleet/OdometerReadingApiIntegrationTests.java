package sn.fidju.fleet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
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
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestMaintenanceDueAlerts;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Relevés de kilométrage et correction journalisée (L1-FLT-02, partie 5a) de bout en bout dans le cœur : jetons signés
 * localement et contrôles réels de la sécurité, contrôleurs des modules Flotte et Chauffeurs, services et vraie base
 * PostgreSQL (Testcontainers).
 *
 * <p>Critères d'acceptation couverts : « quand il saisit le kilométrage sur la tablette, alors le relevé est enregistré
 * sur le service et sur le véhicule » ; « étant donné un kilométrage saisi inférieur au dernier relevé du véhicule,
 * quand le chauffeur valide, alors la saisie est refusée avec un message ; seul le gestionnaire peut corriger un relevé
 * au back-office, et la correction est journalisée (qui, quand, ancienne et nouvelle valeur) ».
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class OdometerReadingApiIntegrationTests {

    private static final String VEHICLES = "/api/v1/vehicles";
    private static final String RECORDS = "/api/v1/maintenance-records";
    private static final String PLANS = "/api/v1/maintenance-plans";
    private static final String SHIFTS = "/api/v1/driver/shifts";
    private static final String PROBLEMS = "https://fidju.sn/problems/";
    private static final String UUID_V7 = "[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[0-9a-f]{4}-[0-9a-f]{12}";

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");
    private static final Set<String> READ_AND_RECORD_ROLES = Set.of("FLEET_MANAGER", "ADMIN");
    private static final Set<String> CORRECTION_ROLES = Set.of("FLEET_MANAGER");

    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-0000000000c1");
    private static final UUID OTHER_VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-0000000000c2");
    private static final UUID TABLET = UUID.fromString("0190d0a0-0000-7000-8000-0000000000d1");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    private String driver;

    @BeforeEach
    void twoVehicles() {
        deleteAll();
        TestTablets.ensureRoleTablet(jdbc);
        insertVehicle(VEHICLE, "ZG-201", 1_000);
        insertVehicle(OTHER_VEHICLE, "ZG-202", 5_000);
        TestTablets.insert(jdbc, TABLET, VEHICLE);
        driver = UUID.randomUUID().toString();
    }

    @AfterEach
    void emptyTables() {
        deleteAll();
    }

    /** Les relevés référencent leur véhicule et leur entretien (V25) : supprimés d'abord. */
    private void deleteAll() {
        // Alertes « entretien dû » créées après la validation par le module tracking (V26) : supprimées d'abord.
        TestMaintenanceDueAlerts.awaitDeliveriesAndClear(jdbc);
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
        jdbc.update("DELETE FROM fidju.planned_shift_changes");
        jdbc.update("DELETE FROM fidju.planned_shifts");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("UPDATE fidju.maintenance_plans SET last_maintenance_record_id = NULL, completed_at = NULL");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.maintenance_records");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        jdbc.update("DELETE FROM fidju.vehicles");
    }

    // ---------------------------------------------------------------- rôles (x-roles du contrat)

    /** Une route du contrat, appelée avec un corps valide pour que seul le rôle décide du refus. */
    record Route(String operation, HttpMethod method, String path, String body, Set<String> roles) {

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
        String readings = VEHICLES + "/" + VEHICLE + "/odometer-readings";
        return List.of(
                new Route("listOdometerReadings", HttpMethod.GET, readings, null, READ_AND_RECORD_ROLES),
                new Route("recordOdometerReading", HttpMethod.POST, readings, "{\"odometerKm\":1000}",
                        READ_AND_RECORD_ROLES),
                new Route("correctOdometerReading", HttpMethod.POST,
                        readings + "/" + UUID.randomUUID() + "/correction",
                        "{\"odometerKm\":1000,\"reason\":\"Erreur de saisie\"}", CORRECTION_ROLES));
    }

    static Stream<Arguments> routesAndRoles() {
        return routes().stream().flatMap(route -> ALL_ROLES.stream().sorted().map(role -> Arguments.of(route, role)));
    }

    @ParameterizedTest(name = "{0} sans jeton")
    @MethodSource("routes")
    void everyRouteRequiresAToken(Route route) throws Exception {
        mvc.perform(route.toRequest())
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @ParameterizedTest(name = "{0} en {1}")
    @MethodSource("routesAndRoles")
    void everyRouteAcceptsExactlyTheRolesOfTheContract(Route route, String role) throws Exception {
        var response = mvc.perform(route.toRequest().header(HttpHeaders.AUTHORIZATION, bearer(role)))
                .andReturn()
                .getResponse();

        if (route.roles().contains(role)) {
            assertThat(response.getStatus()).as("%s en %s", route, role).isNotIn(401, 403);
        } else {
            assertThat(response.getStatus()).as("%s en %s", route, role).isEqualTo(403);
            assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("FORBIDDEN");
        }
    }

    /** Auteur obligatoire : un jeton dont le {@code sub} n'est pas un UUID n'écrit rien (C79). */
    @Test
    void aTokenWhoseSubjectIsNotAUuidCannotRecordOrCorrect() throws Exception {
        String token = TestTokens.token("fidju-backoffice", "FLEET_MANAGER").subject("gestionnaire-1").bearer();
        String reading = recordReading("FLEET_MANAGER", VEHICLE, 1_100);

        expectForbidden(mvc.perform(post(readings(VEHICLE)).header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"odometerKm\":1200}")));
        expectForbidden(mvc.perform(post(correction(VEHICLE, reading)).header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON).content(correctionJson(1_050, "Erreur"))));
        assertThat(readingCount()).isEqualTo(1);
    }

    // ---------------------------------------------------------------- relevé manuel (recordOdometerReading)

    @Test
    void theFleetManagerRecordsAReadingThatBecomesTheVehicleOdometer() throws Exception {
        String sub = UUID.randomUUID().toString();
        mvc.perform(post(readings(VEHICLE))
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.token("fidju-backoffice", "FLEET_MANAGER").subject(sub).bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"odometerKm\":1250,\"note\":\"Contrôle au garage\","
                                + "\"recordedAt\":\"2026-11-06T09:30:00.123456Z\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(matchesPattern(UUID_V7)))
                .andExpect(jsonPath("$.vehicleId").value(VEHICLE.toString()))
                .andExpect(jsonPath("$.odometerKm").value(1_250))
                .andExpect(jsonPath("$.source").value("MANUAL"))
                .andExpect(jsonPath("$.status").value("VALID"))
                .andExpect(jsonPath("$.shiftId").value(nullValue()))
                .andExpect(jsonPath("$.maintenanceRecordId").value(nullValue()))
                .andExpect(jsonPath("$.correctsReadingId").value(nullValue()))
                .andExpect(jsonPath("$.invalidation").value(nullValue()))
                .andExpect(jsonPath("$.note").value("Contrôle au garage"))
                .andExpect(jsonPath("$.recordedBy.userId").value(sub))
                .andExpect(jsonPath("$.recordedBy.role").value("FLEET_MANAGER"))
                // Tronquée à la milliseconde (ADR 0015).
                .andExpect(jsonPath("$.recordedAt").value("2026-11-06T09:30:00.123Z"));

        expectVehicleOdometer(VEHICLE, 1_250);
        expectVehicleOdometer(OTHER_VEHICLE, 5_000);
    }

    @Test
    void aReadingBelowTheLastValidReadingIsRefusedAndAnEqualOneIsAccepted() throws Exception {
        expectProblem(as("ADMIN", postJson(readings(VEHICLE), "{\"odometerKm\":999}")), 422, "ODOMETER_INVALID")
                .andExpect(jsonPath("$.detail").value(containsString("dernier relevé valide")));
        recordReading("ADMIN", VEHICLE, 1_000);
        recordReading("ADMIN", VEHICLE, 1_300);
        expectProblem(as("FLEET_MANAGER", postJson(readings(VEHICLE), "{\"odometerKm\":1299}")),
                422, "ODOMETER_INVALID");
        assertThat(readingCount()).isEqualTo(2);
        expectVehicleOdometer(VEHICLE, 1_300);
    }

    @Test
    void anUnknownVehicleIsNotFound() throws Exception {
        String unknown = UUID.randomUUID().toString();
        expectProblem(as("FLEET_MANAGER", postJson(VEHICLES + "/" + unknown + "/odometer-readings",
                "{\"odometerKm\":1}")), 404, "RESOURCE_NOT_FOUND");
        expectProblem(as("FLEET_MANAGER", get(VEHICLES + "/" + unknown + "/odometer-readings")),
                404, "RESOURCE_NOT_FOUND");
        expectProblem(as("FLEET_MANAGER", get(VEHICLES + "/pas-un-uuid/odometer-readings")),
                404, "RESOURCE_NOT_FOUND");
    }

    @Test
    void missingOrInvalidFieldsAreRefusedWithTheirName() throws Exception {
        String path = readings(VEHICLE);
        expectValidationError(as("FLEET_MANAGER", postJson(path, "{}")), "odometerKm");
        expectValidationError(as("FLEET_MANAGER", postJson(path, "{\"odometerKm\":-1}")), "odometerKm");
        expectValidationError(as("FLEET_MANAGER", postJson(path, "{\"odometerKm\":10.5}")), "odometerKm");
        expectValidationError(as("FLEET_MANAGER", postJson(path, "{\"odometerKm\":\"mille\"}")), "odometerKm");
        expectValidationError(as("FLEET_MANAGER", postJson(path,
                "{\"odometerKm\":1000,\"note\":\"" + "x".repeat(501) + "\"}")), "note");
        expectValidationError(as("FLEET_MANAGER", postJson(path,
                "{\"odometerKm\":1000,\"note\":\"a\\u0000b\"}")), "note");
        // Heure sans fuseau (ADR 0015) : refusée, pas interprétée.
        expectValidationError(as("FLEET_MANAGER", postJson(path,
                "{\"odometerKm\":1000,\"recordedAt\":\"2026-11-06T09:30:00\"}")), "recordedAt");
        expectValidationError(as("FLEET_MANAGER", postJson(path, "{\"odometerKm\":1000}")
                .header("Idempotency-Key", "pas-un-uuid")), "Idempotency-Key");
        expectProblem(as("FLEET_MANAGER", postJson(path, "{")), 400, "VALIDATION_ERROR");
        assertThat(readingCount()).isZero();
    }

    // ---------------------------------------------------------------- relevés de service (L1-DRV-01)

    /** Critère : le kilométrage saisi sur la tablette est enregistré sur le service et sur le véhicule. */
    @Test
    void shiftOpeningAndClosingRecordTheirReadings() throws Exception {
        String shift = openShift(1_010);
        expectVehicleOdometer(VEHICLE, 1_010);
        closeShift(shift, 1_075).andExpect(status().isOk());
        expectVehicleOdometer(VEHICLE, 1_075);

        as("FLEET_MANAGER", get(readings(VEHICLE)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].source").value(contains("SHIFT_END", "SHIFT_START")))
                .andExpect(jsonPath("$.items[*].odometerKm").value(contains(1_075, 1_010)))
                .andExpect(jsonPath("$.items[*].shiftId").value(contains(shift, shift)))
                .andExpect(jsonPath("$.items[0].recordedBy.userId").value(driver))
                .andExpect(jsonPath("$.items[0].recordedBy.role").value("DRIVER"));
    }

    /** Critère : un kilométrage inférieur au dernier relevé est refusé à la tablette, avec un message. */
    @Test
    void aShiftCannotStartOrEndBelowTheLastValidReadingIncludingAManualOne() throws Exception {
        recordReading("FLEET_MANAGER", VEHICLE, 1_200);
        expectProblem(open(1_199), 422, "ODOMETER_INVALID")
                .andExpect(jsonPath("$.detail").value(notNullValue()));
        String shift = openShift(1_200);
        // Relevé saisi pendant le service : la fin ne peut pas descendre dessous.
        recordReading("FLEET_MANAGER", VEHICLE, 1_250);
        expectProblem(closeShift(shift, 1_249), 422, "ODOMETER_INVALID");
        closeShift(shift, 1_250).andExpect(status().isOk());
    }

    /**
     * Revue de la PR #215 : un relevé daté dans le futur reste le dernier relevé valide, plus bas que le début d'un
     * service ouvert ensuite. Une fin entre les deux est refusée par {@code 422 ODOMETER_INVALID} (et non par la
     * contrainte {@code shifts_end_odometer_km_ck}, en 500) ; le service reste ouvert et se ferme ensuite normalement.
     */
    @Test
    void aShiftCannotEndBelowItsStartEvenAboveAFutureDatedLastReading() throws Exception {
        recordReadingAt(VEHICLE, 1_000, "2099-01-01T00:00:00Z");
        String shift = openShift(1_500);
        // Le relevé de 2099 reste le dernier relevé valide : 1 000 km, sous le début du service.
        expectVehicleOdometer(VEHICLE, 1_000);

        expectProblem(closeShift(shift, 1_200), 422, "ODOMETER_INVALID")
                .andExpect(jsonPath("$.detail").value(containsString("début du service")));
        assertThat(jdbc.queryForObject("SELECT status FROM fidju.shifts WHERE id = ?::uuid", String.class, shift))
                .isEqualTo("OPEN");
        assertThat(readingCount()).isEqualTo(2);

        closeShift(shift, 1_500).andExpect(status().isOk());
        assertThat(shiftOdometer(shift, "end_odometer_km")).isEqualTo(1_500L);
    }

    // ---------------------------------------------------------------- correction (correctOdometerReading)

    /**
     * Revue de la PR #215 : un relevé daté dans le futur peut s'intercaler entre le début et la fin d'un service, plus
     * bas que le début. Corriger la fin entre ce relevé et le début respecte les voisins, mais mettrait la fin sous le
     * début : {@code 422 ODOMETER_INVALID} (et non une erreur 500), sans rien écrire.
     */
    @Test
    void correctingAShiftEndBelowItsStartIsRefusedEvenAboveThePreviousReading() throws Exception {
        Instant between = Instant.now().plusSeconds(2).truncatedTo(ChronoUnit.MILLIS);
        String manual = recordReadingAt(VEHICLE, 1_000, between.toString());
        String shift = openShift(1_500);
        while (!Instant.now().isAfter(between.plusMillis(50))) {
            Thread.sleep(Duration.ofMillis(50));
        }
        closeShift(shift, 1_600).andExpect(status().isOk());
        String start = readingIdOf(shift, "SHIFT_START");
        String end = readingIdOf(shift, "SHIFT_END");
        // Ordre de l'historique : début (1 500), relevé daté (1 000), fin (1 600).
        as("FLEET_MANAGER", get(readings(VEHICLE)))
                .andExpect(jsonPath("$.items[*].id").value(contains(end, manual, start)));

        expectProblem(correct(end, 1_200), 422, "ODOMETER_INVALID")
                .andExpect(jsonPath("$.detail").value(containsString("début du service")));
        assertThat(readingCount()).isEqualTo(3);
        assertThat(shiftOdometer(shift, "end_odometer_km")).isEqualTo(1_600L);
        expectVehicleOdometer(VEHICLE, 1_600);

        // Égale au début : acceptée.
        expectCreated(correct(end, 1_500));
        assertThat(shiftOdometer(shift, "end_odometer_km")).isEqualTo(1_500L);
        expectVehicleOdometer(VEHICLE, 1_500);
    }

    /**
     * Revue de la PR #215 : relevés A (1 000 km) puis B (1 100 km) à la même heure. Le remplacement de A prend la place
     * de A (clé d'ordre héritée), avant B : B reste le dernier relevé valide, le véhicule reste à 1 100 km, et la liste
     * et son curseur gardent cet ordre.
     */
    @Test
    void aReplacementKeepsThePlaceOfTheCorrectedReadingAmongReadingsOfTheSameInstant() throws Exception {
        String sameInstant = "2026-11-01T08:00:00Z";
        String a = recordReadingAt(VEHICLE, 1_000, sameInstant);
        String b = recordReadingAt(VEHICLE, 1_100, sameInstant);
        expectVehicleOdometer(VEHICLE, 1_100);

        String replacement = JsonPath.read(correct(a, 1_050)
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.vehicleOdometerKm").value(1_100))
                        .andReturn().getResponse().getContentAsString(),
                "$.replacementReading.id");
        expectVehicleOdometer(VEHICLE, 1_100);
        // Les voisins du remplacement sont ceux de A : B le suit.
        expectProblem(correct(replacement, 1_101), 422, "ODOMETER_INVALID");
        expectProblem(as("FLEET_MANAGER", postJson(readings(VEHICLE), "{\"odometerKm\":1099}")),
                422, "ODOMETER_INVALID");

        as("FLEET_MANAGER", get(readings(VEHICLE)))
                .andExpect(jsonPath("$.items[*].id").value(contains(b, replacement, a)));
        // Pages d'un relevé : le curseur garde le même ordre.
        String cursor = null;
        for (String expected : List.of(b, replacement, a)) {
            MockHttpServletRequestBuilder page = get(readings(VEHICLE)).param("limit", "1");
            if (cursor != null) {
                page.param("cursor", cursor);
            }
            String body = as("FLEET_MANAGER", page)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[*].id").value(contains(expected)))
                    .andReturn().getResponse().getContentAsString();
            cursor = JsonPath.read(body, "$.nextCursor");
            if (expected.equals(a)) {
                assertThat(cursor).isNull();
            } else {
                assertThat(cursor).isNotNull();
            }
        }
    }

    /**
     * Exemple du contrat : un kilométrage de fin trop élevé ferait refuser toutes les prises de service suivantes ; sa
     * correction les débloque. La correction est journalisée : relevé invalidé (ancienne valeur, motif, auteur, heure)
     * et relevé de remplacement (nouvelle valeur), et le service est mis à jour.
     */
    @Test
    void correctingATooHighEndOfShiftUnblocksTheNextShift() throws Exception {
        String shift = openShift(1_000);
        closeShift(shift, 99_999).andExpect(status().isOk());
        expectProblem(open(1_100), 422, "ODOMETER_INVALID");
        String wrong = readingIdOf(shift, "SHIFT_END");

        String sub = UUID.randomUUID().toString();
        String response = mvc.perform(post(correction(VEHICLE, wrong))
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.token("fidju-backoffice", "FLEET_MANAGER").subject(sub).bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(correctionJson(1_080, "Un chiffre de trop à la fin de service")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.invalidatedReading.id").value(wrong))
                .andExpect(jsonPath("$.invalidatedReading.status").value("INVALIDATED"))
                .andExpect(jsonPath("$.invalidatedReading.odometerKm").value(99_999))
                .andExpect(jsonPath("$.invalidatedReading.source").value("SHIFT_END"))
                .andExpect(jsonPath("$.invalidatedReading.invalidation.reason")
                        .value("Un chiffre de trop à la fin de service"))
                .andExpect(jsonPath("$.invalidatedReading.invalidation.invalidatedBy.userId").value(sub))
                .andExpect(jsonPath("$.invalidatedReading.invalidation.invalidatedBy.role").value("FLEET_MANAGER"))
                .andExpect(jsonPath("$.invalidatedReading.invalidation.invalidatedAt").value(notNullValue()))
                .andExpect(jsonPath("$.replacementReading.id").value(matchesPattern(UUID_V7)))
                .andExpect(jsonPath("$.replacementReading.status").value("VALID"))
                .andExpect(jsonPath("$.replacementReading.source").value("CORRECTION"))
                .andExpect(jsonPath("$.replacementReading.odometerKm").value(1_080))
                .andExpect(jsonPath("$.replacementReading.correctsReadingId").value(wrong))
                .andExpect(jsonPath("$.replacementReading.shiftId").value(shift))
                .andExpect(jsonPath("$.replacementReading.recordedBy.userId").value(sub))
                .andExpect(jsonPath("$.vehicleOdometerKm").value(1_080))
                .andReturn().getResponse().getContentAsString();
        String replacement = JsonPath.read(response, "$.replacementReading.id");
        assertThat((String) JsonPath.read(response, "$.invalidatedReading.invalidation.replacementReadingId"))
                .isEqualTo(replacement);
        // Même heure de relevé que le relevé corrigé.
        assertThat((String) JsonPath.read(response, "$.replacementReading.recordedAt"))
                .isEqualTo(JsonPath.read(response, "$.invalidatedReading.recordedAt"));

        expectVehicleOdometer(VEHICLE, 1_080);
        assertThat(shiftOdometer(shift, "end_odometer_km")).isEqualTo(1_080L);
        // Rien n'est supprimé : le relevé invalidé reste dans l'historique.
        String start = readingIdOf(shift, "SHIFT_START");
        as("FLEET_MANAGER", get(readings(VEHICLE)))
                .andExpect(jsonPath("$.items[*].id").value(contains(replacement, wrong, start)))
                .andExpect(jsonPath("$.items[*].status").value(contains("VALID", "INVALIDATED", "VALID")));
        open(1_100).andExpect(status().isCreated());
    }

    /** Un relevé de prise de service corrigé met à jour le service, même encore ouvert. */
    @Test
    void correctingTheStartOfAnOpenShiftUpdatesTheShift() throws Exception {
        String shift = openShift(10_000);
        String start = readingIdOf(shift, "SHIFT_START");

        expectCreated(correct(start, 1_020));
        assertThat(shiftOdometer(shift, "start_odometer_km")).isEqualTo(1_020L);
        mvc.perform(get(SHIFTS + "/current")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.driverOn(TABLET).subject(driver).bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.startOdometerKm").value(1_020));
        closeShift(shift, 1_030).andExpect(status().isOk());
        expectVehicleOdometer(VEHICLE, 1_030);
    }

    /** Le remplacement d'un relevé de service se corrige à son tour : le service suit toujours le relevé valide. */
    @Test
    void aReplacementReadingCanItselfBeCorrected() throws Exception {
        String shift = openShift(1_000);
        closeShift(shift, 1_500).andExpect(status().isOk());
        String first = JsonPath.read(expectCreated(correct(readingIdOf(shift, "SHIFT_END"), 1_400)),
                "$.replacementReading.id");

        expectCreated(correct(first, 1_300));
        assertThat(shiftOdometer(shift, "end_odometer_km")).isEqualTo(1_300L);
        expectVehicleOdometer(VEHICLE, 1_300);
    }

    /** La nouvelle valeur reste entre le relevé valide qui précède et celui qui suit, bornes comprises. */
    @Test
    void theNewValueMustStayBetweenTheNeighbouringValidReadings() throws Exception {
        recordReadingAt(VEHICLE, 1_100, "2026-11-01T08:00:00Z");
        String middle = recordReadingAt(VEHICLE, 1_500, "2026-11-02T08:00:00Z");
        recordReadingAt(VEHICLE, 1_600, "2026-11-03T08:00:00Z");

        expectProblem(correct(middle, 1_099), 422, "ODOMETER_INVALID");
        expectProblem(correct(middle, 1_601), 422, "ODOMETER_INVALID")
                .andExpect(jsonPath("$.detail").value(containsString("plus anciens")));
        assertThat(readingCount()).isEqualTo(3);
        expectCreated(correct(middle, 1_600));
        expectVehicleOdometer(VEHICLE, 1_600);
    }

    /** Le relevé le plus récent n'a pas de borne haute : sa correction peut abaisser le kilométrage du véhicule. */
    @Test
    void correctingTheLatestReadingLowersTheVehicleOdometer() throws Exception {
        recordReadingAt(VEHICLE, 1_100, "2026-11-01T08:00:00Z");
        String latest = recordReadingAt(VEHICLE, 9_999, "2026-11-02T08:00:00Z");

        expectCreated(correct(latest, 1_150));
        expectVehicleOdometer(VEHICLE, 1_150);
        recordReading("FLEET_MANAGER", VEHICLE, 1_160);
    }

    @Test
    void anInvalidatedReadingCannotBeCorrectedAgain() throws Exception {
        String reading = recordReading("FLEET_MANAGER", VEHICLE, 1_200);
        expectCreated(correct(reading, 1_150));

        expectProblem(correct(reading, 1_120), 409, "ODOMETER_READING_ALREADY_INVALIDATED");
        assertThat(readingCount()).isEqualTo(2);
    }

    @Test
    void aReadingOfAnotherVehicleOrAnUnknownReadingIsNotFound() throws Exception {
        String other = recordReading("FLEET_MANAGER", OTHER_VEHICLE, 5_100);

        expectProblem(as("FLEET_MANAGER", postJson(correction(VEHICLE, other), correctionJson(5_050, "Erreur"))),
                404, "RESOURCE_NOT_FOUND");
        expectProblem(correct(UUID.randomUUID().toString(), 1_000), 404, "RESOURCE_NOT_FOUND");
        expectProblem(as("FLEET_MANAGER", postJson(VEHICLES + "/" + VEHICLE + "/odometer-readings/pas-un-uuid"
                + "/correction", correctionJson(1_000, "Erreur"))), 404, "RESOURCE_NOT_FOUND");
        expectVehicleOdometer(OTHER_VEHICLE, 5_100);
    }

    @Test
    void theReasonIsRequiredAndBounded() throws Exception {
        String reading = recordReading("FLEET_MANAGER", VEHICLE, 1_200);
        String path = correction(VEHICLE, reading);

        expectValidationError(as("FLEET_MANAGER", postJson(path, "{\"odometerKm\":1100}")), "reason");
        expectValidationError(as("FLEET_MANAGER", postJson(path, correctionJson(1_100, "   "))), "reason");
        expectValidationError(as("FLEET_MANAGER", postJson(path, correctionJson(1_100, "x".repeat(501)))), "reason");
        expectValidationError(as("FLEET_MANAGER", postJson(path, "{\"reason\":\"Erreur\"}")), "odometerKm");
        expectValidationError(as("FLEET_MANAGER", postJson(path, "{\"odometerKm\":-5,\"reason\":\"Erreur\"}")),
                "odometerKm");
        assertThat(readingCount()).isEqualTo(1);
    }

    /**
     * Un relevé d'entretien corrigé met à jour {@code MaintenanceRecord.odometerKm} et l'échéance suivante du plan
     * périodique dont c'est le dernier entretien.
     */
    @Test
    void correctingAMaintenanceReadingUpdatesTheRecordAndThePeriodicPlan() throws Exception {
        String plan = idOf(as("FLEET_MANAGER", postJson(PLANS, "{\"vehicleId\":\"" + VEHICLE
                        + "\",\"label\":\"Vidange\",\"dueOdometerKm\":1500,\"intervalKm\":1000}"))
                .andExpect(status().isCreated()));
        String record = idOf(as("FLEET_MANAGER", postJson(RECORDS, "{\"vehicleId\":\"" + VEHICLE
                        + "\",\"maintenancePlanId\":\"" + plan + "\",\"performedAt\":\"2026-11-05T10:00:00Z\","
                        + "\"odometerKm\":15100,\"description\":\"Vidange\"}"))
                .andExpect(status().isCreated()));
        as("FLEET_MANAGER", get(PLANS + "/" + plan)).andExpect(jsonPath("$.dueOdometerKm").value(16_100));
        String reading = jdbc.queryForObject(
                "SELECT id::text FROM fidju.odometer_readings WHERE maintenance_record_id = ?::uuid", String.class,
                record);

        correct(reading, 1_510)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.replacementReading.maintenanceRecordId").value(record));

        as("FLEET_MANAGER", get(RECORDS).param("vehicleId", VEHICLE.toString()))
                .andExpect(jsonPath("$.items[0].odometerKm").value(1_510));
        as("FLEET_MANAGER", get(PLANS + "/" + plan))
                .andExpect(jsonPath("$.dueOdometerKm").value(2_510))
                .andExpect(jsonPath("$.remainingKm").value(1_000));
        expectVehicleOdometer(VEHICLE, 1_510);
    }

    // ---------------------------------------------------------------- historique (listOdometerReadings)

    @Test
    void theHistoryIsSortedByRecordedAtDescendingFilteredAndPagedByCursor() throws Exception {
        String first = recordReadingAt(VEHICLE, 1_100, "2026-11-01T08:00:00Z");
        String second = recordReadingAt(VEHICLE, 1_200, "2026-11-02T08:00:00Z");
        String third = recordReadingAt(VEHICLE, 1_300, "2026-11-03T08:00:00Z");
        recordReading("FLEET_MANAGER", OTHER_VEHICLE, 5_000);

        String page1 = as("ADMIN", get(readings(VEHICLE)).param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id").value(contains(third, second)))
                .andExpect(jsonPath("$.nextCursor").value(notNullValue()))
                .andReturn().getResponse().getContentAsString();
        String cursor = JsonPath.read(page1, "$.nextCursor");
        as("ADMIN", get(readings(VEHICLE)).param("limit", "2").param("cursor", cursor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id").value(contains(first)))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
        // from inclus, to exclu.
        as("FLEET_MANAGER", get(readings(VEHICLE))
                        .param("from", "2026-11-02T08:00:00Z").param("to", "2026-11-03T08:00:00Z"))
                .andExpect(jsonPath("$.items[*].id").value(contains(second)));
    }

    @Test
    void anEmptyHistoryHasNoItemsAndNoCursor() throws Exception {
        as("FLEET_MANAGER", get(readings(VEHICLE)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").value(empty()))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
    }

    @Test
    void invalidListParametersAreRefused() throws Exception {
        expectValidationError(as("FLEET_MANAGER", get(readings(VEHICLE)).param("limit", "0")), "limit");
        expectValidationError(as("FLEET_MANAGER", get(readings(VEHICLE)).param("limit", "101")), "limit");
        expectValidationError(as("FLEET_MANAGER", get(readings(VEHICLE)).param("cursor", "illisible!")), "cursor");
        expectValidationError(as("FLEET_MANAGER", get(readings(VEHICLE))
                .param("cursor", FleetCursor.maintenanceRecord(java.time.Instant.EPOCH, UUID.randomUUID()))), "cursor");
        expectValidationError(as("FLEET_MANAGER", get(readings(VEHICLE)).param("from", "hier")), "from");
    }

    // ---------------------------------------------------------------- journal

    /** Journal applicatif : identifiants, valeurs et {@code sub} de l'auteur, jamais la note ni le motif. */
    @Test
    void readingsAndCorrectionsAreLoggedWithoutNoteOrReason(CapturedOutput output) throws Exception {
        String sub = UUID.randomUUID().toString();
        String bearer = TestTokens.token("fidju-backoffice", "FLEET_MANAGER").subject(sub).bearer();
        String note = "Relevé noté par Moussa au garage Diatta";
        String reason = "Erreur signalée par le chauffeur Diallo";

        String reading = idOf(mvc.perform(post(readings(VEHICLE)).header(HttpHeaders.AUTHORIZATION, bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"odometerKm\":1900,\"note\":\"" + note + "\"}"))
                .andExpect(status().isCreated()));
        String replacement = JsonPath.read(mvc.perform(post(correction(VEHICLE, reading))
                        .header(HttpHeaders.AUTHORIZATION, bearer)
                        .contentType(MediaType.APPLICATION_JSON).content(correctionJson(1_090, reason)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.replacementReading.id");

        assertThat(output.getAll())
                .contains("Relevé de kilométrage " + reading + " (1900 km) saisi pour le véhicule " + VEHICLE
                        + " par le compte " + sub)
                .contains("Relevé de kilométrage " + reading + " du véhicule " + VEHICLE + " corrigé par le compte "
                        + sub + " : 1900 km -> 1090 km (relevé de remplacement " + replacement + ")")
                .doesNotContain(note)
                .doesNotContain(reason);
    }

    // ---------------------------------------------------------------- relevé initial d'un véhicule créé (issue #123)

    /**
     * Décision du 6 décembre 2026 : un relevé daté avant la création du véhicule (donc avant son relevé initial) est
     * refusé en 422 {@code ODOMETER_RECORDED_BEFORE_VEHICLE_CREATION}, avant toute écriture ; daté de l'heure exacte de la création ou après, il
     * est accepté.
     */
    @Test
    void aReadingDatedBeforeTheVehicleCreationIsRefusedAndOneDatedAtOrAfterIsAccepted() throws Exception {
        // Véhicule d'avant le relevé initial, créé le 1er octobre 2026 à minuit (UTC) : 1 000 km, aucun relevé.
        String beforeCreation = "{\"odometerKm\":1200,\"recordedAt\":\"2026-09-30T23:59:59.999Z\"}";

        expectProblem(as("FLEET_MANAGER", postJson(readings(VEHICLE), beforeCreation)), 422, "ODOMETER_RECORDED_BEFORE_VEHICLE_CREATION")
                .andExpect(jsonPath("$.detail").value(
                        "La date du relevé est antérieure à l'enregistrement du véhicule dans FIDJU."));
        assertThat(readingCount()).isZero();
        expectVehicleOdometer(VEHICLE, 1_000);

        // Exactement à l'heure de création : accepté.
        recordReadingAt(VEHICLE, 1_200, "2026-10-01T00:00:00Z");
        assertThat(readingCount()).isEqualTo(1);
        expectVehicleOdometer(VEHICLE, 1_200);
    }

    /** Même règle sur un véhicule créé par l'API : le relevé initial, daté de la création, ne peut être précédé. */
    @Test
    void aReadingDatedBeforeTheInitialReadingOfAnApiCreatedVehicleIsRefused() throws Exception {
        String created = createVehicle(UUID.randomUUID().toString(), "FLEET_MANAGER", "ZG-204", 2_000);
        UUID vehicle = UUID.fromString(JsonPath.read(created, "$.id"));
        Instant createdAt = Instant.parse(JsonPath.read(created, "$.createdAt"));
        int initialReadings = readingCount();

        expectProblem(as("FLEET_MANAGER", postJson(readings(vehicle),
                        "{\"odometerKm\":2100,\"recordedAt\":\"" + createdAt.minusMillis(1) + "\"}")),
                422, "ODOMETER_RECORDED_BEFORE_VEHICLE_CREATION");
        assertThat(readingCount()).isEqualTo(initialReadings);
        expectVehicleOdometer(vehicle, 2_000);

        recordReadingAt(vehicle, 2_100, createdAt.toString());
        recordReadingAt(vehicle, 2_200, createdAt.plusSeconds(60).toString());
        assertThat(readingCount()).isEqualTo(initialReadings + 2);
        expectVehicleOdometer(vehicle, 2_200);
    }

    /**
     * Décision du product owner (option A) : le kilométrage de départ saisi à la création est le premier relevé valide,
     * d'origine {@code MANUAL}, signé par le compte qui crée le véhicule et daté de la création ; il figure dans
     * l'historique.
     */
    @Test
    void aVehicleCreatedThroughTheApiStartsWithItsInitialReadingInTheHistory() throws Exception {
        String sub = UUID.randomUUID().toString();

        String created = createVehicle(sub, "FLEET_MANAGER", "ZG-203", 2_000);

        String vehicle = JsonPath.read(created, "$.id");
        String createdAt = JsonPath.read(created, "$.createdAt");
        as("FLEET_MANAGER", get(readings(UUID.fromString(vehicle))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()))
                .andExpect(jsonPath("$.items[0].id").value(matchesPattern(UUID_V7)))
                .andExpect(jsonPath("$.items[0].vehicleId").value(vehicle))
                .andExpect(jsonPath("$.items[0].odometerKm").value(2_000))
                .andExpect(jsonPath("$.items[0].source").value("MANUAL"))
                .andExpect(jsonPath("$.items[0].status").value("VALID"))
                .andExpect(jsonPath("$.items[0].shiftId").value(nullValue()))
                .andExpect(jsonPath("$.items[0].maintenanceRecordId").value(nullValue()))
                .andExpect(jsonPath("$.items[0].correctsReadingId").value(nullValue()))
                .andExpect(jsonPath("$.items[0].invalidation").value(nullValue()))
                .andExpect(jsonPath("$.items[0].note").value(nullValue()))
                .andExpect(jsonPath("$.items[0].recordedBy.userId").value(sub))
                .andExpect(jsonPath("$.items[0].recordedBy.role").value("FLEET_MANAGER"))
                .andExpect(jsonPath("$.items[0].recordedAt").value(createdAt));
        expectVehicleOdometer(UUID.fromString(vehicle), 2_000);
    }

    @Test
    void anAdministratorCreatingAVehicleSignsItsInitialReadingAsAdmin() throws Exception {
        String sub = UUID.randomUUID().toString();

        String created = createVehicle(sub, "ADMIN", "ZG-203", 0);

        as("FLEET_MANAGER", get(readings(UUID.fromString(JsonPath.read(created, "$.id")))))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].odometerKm").value(0))
                .andExpect(jsonPath("$.items[0].recordedBy.userId").value(sub))
                .andExpect(jsonPath("$.items[0].recordedBy.role").value("ADMIN"));
    }

    /** Une création refusée (immatriculation prise, champ invalide) n'écrit aucun relevé. */
    @Test
    void aRefusedCreationWritesNoReading() throws Exception {
        int before = readingCount();
        String sub = UUID.randomUUID().toString();

        expectProblem(vehicleCreation(sub, "FLEET_MANAGER", "ZG-201", 3_000), 409, "VEHICLE_PLATE_ALREADY_EXISTS");
        expectProblem(vehicleCreation(sub, "FLEET_MANAGER", "ZG-203", -1), 400, "VALIDATION_ERROR");

        assertThat(readingCount()).isEqualTo(before);
    }

    /**
     * Comportement inchangé de {@code openShift} sur un véhicule neuf : la référence est le kilométrage saisi à la
     * création, désormais premier relevé valide ; en dessous, {@code 422 ODOMETER_INVALID} ; à égalité, accepté.
     */
    @Test
    void openingAShiftOnANewVehicleStillUsesItsStartingOdometerAsTheReference() throws Exception {
        String created = createVehicle(UUID.randomUUID().toString(), "FLEET_MANAGER", "ZG-203", 2_000);
        UUID vehicle = UUID.fromString(JsonPath.read(created, "$.id"));
        UUID newTablet = UUID.fromString("0190d0a0-0000-7000-8000-0000000000d2");
        TestTablets.insert(jdbc, newTablet, vehicle);

        expectProblem(openOn(newTablet, 1_999), 422, "ODOMETER_INVALID")
                .andExpect(jsonPath("$.detail").value(notNullValue()));
        String shift = idOf(openOn(newTablet, 2_000).andExpect(status().isCreated()));

        as("FLEET_MANAGER", get(readings(vehicle)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].source").value(contains("SHIFT_START", "MANUAL")))
                .andExpect(jsonPath("$.items[*].odometerKm").value(contains(2_000, 2_000)))
                .andExpect(jsonPath("$.items[0].shiftId").value(shift));
        expectVehicleOdometer(vehicle, 2_000);
    }

    /** Un relevé saisi ensuite suit la même règle que sur tout véhicule : pas sous le dernier relevé valide. */
    @Test
    void aManualReadingBelowTheInitialOneIsRefusedAndAnEqualOneIsAccepted() throws Exception {
        String created = createVehicle(UUID.randomUUID().toString(), "FLEET_MANAGER", "ZG-203", 2_000);
        UUID vehicle = UUID.fromString(JsonPath.read(created, "$.id"));

        expectProblem(as("FLEET_MANAGER", postJson(readings(vehicle), "{\"odometerKm\":1999}")),
                422, "ODOMETER_INVALID");
        recordReading("FLEET_MANAGER", vehicle, 2_000);
        recordReading("FLEET_MANAGER", vehicle, 2_100);

        as("FLEET_MANAGER", get(readings(vehicle)))
                .andExpect(jsonPath("$.items[*].odometerKm").value(contains(2_100, 2_000, 2_000)));
        expectVehicleOdometer(vehicle, 2_100);
    }

    /** Le relevé initial se corrige comme les autres : le gestionnaire abaisse un kilométrage de départ erroné. */
    @Test
    void theInitialReadingCanBeCorrectedByTheFleetManager() throws Exception {
        String created = createVehicle(UUID.randomUUID().toString(), "FLEET_MANAGER", "ZG-203", 20_000);
        UUID vehicle = UUID.fromString(JsonPath.read(created, "$.id"));
        String initial = JsonPath.read(
                as("FLEET_MANAGER", get(readings(vehicle))).andReturn().getResponse().getContentAsString(),
                "$.items[0].id");

        as("FLEET_MANAGER", postJson(correction(vehicle, initial), correctionJson(2_000, "Faute de frappe")))
                .andExpect(status().isCreated());

        expectVehicleOdometer(vehicle, 2_000);
    }

    // ---------------------------------------------------------------- outils

    private static String bearer(String role) {
        return TestTokens.tokenFor(role).bearer();
    }

    private ResultActions as(String role, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer(role)));
    }

    private static MockHttpServletRequestBuilder postJson(String path, String body) {
        return post(path).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static String readings(UUID vehicle) {
        return VEHICLES + "/" + vehicle + "/odometer-readings";
    }

    private static String correction(UUID vehicle, String reading) {
        return readings(vehicle) + "/" + reading + "/correction";
    }

    private static String correctionJson(long odometerKm, String reason) {
        return "{\"odometerKm\":" + odometerKm + ",\"reason\":\"" + reason + "\"}";
    }

    private ResultActions correct(String reading, long odometerKm) throws Exception {
        return as("FLEET_MANAGER", postJson(correction(VEHICLE, reading), correctionJson(odometerKm, "Erreur")));
    }

    private static String expectCreated(ResultActions actions) throws Exception {
        return actions.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
    }

    private String recordReading(String role, UUID vehicle, long odometerKm) throws Exception {
        return idOf(as(role, postJson(readings(vehicle), "{\"odometerKm\":" + odometerKm + "}"))
                .andExpect(status().isCreated()));
    }

    private String recordReadingAt(UUID vehicle, long odometerKm, String recordedAt) throws Exception {
        return idOf(as("FLEET_MANAGER", postJson(readings(vehicle),
                        "{\"odometerKm\":" + odometerKm + ",\"recordedAt\":\"" + recordedAt + "\"}"))
                .andExpect(status().isCreated()));
    }

    /** {@code createVehicle} par le compte et le rôle donnés ; 201 attendu ; corps de la réponse. */
    private String createVehicle(String sub, String role, String plate, long odometerKm) throws Exception {
        return vehicleCreation(sub, role, plate, odometerKm)
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
    }

    private ResultActions vehicleCreation(String sub, String role, String plate, long odometerKm) throws Exception {
        String body = "{\"plateNumber\":\"" + plate + "\",\"model\":\"Bajaj RE\",\"seatCapacity\":3,"
                + "\"odometerKm\":" + odometerKm + "}";
        return mvc.perform(post(VEHICLES)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.token("fidju-backoffice", role).subject(sub).bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private ResultActions openOn(UUID tablet, long odometerKm) throws Exception {
        return mvc.perform(post(SHIFTS)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.driverOn(tablet).subject(driver).bearer())
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"startOdometerKm\":" + odometerKm + "}"));
    }

    private ResultActions open(long odometerKm) throws Exception {
        return mvc.perform(post(SHIFTS)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.driverOn(TABLET).subject(driver).bearer())
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"startOdometerKm\":" + odometerKm + "}"));
    }

    private String openShift(long odometerKm) throws Exception {
        return idOf(open(odometerKm).andExpect(status().isCreated()));
    }

    private ResultActions closeShift(String shift, long odometerKm) throws Exception {
        return mvc.perform(post(SHIFTS + "/" + shift + "/close")
                .header(HttpHeaders.AUTHORIZATION, TestTokens.driverOn(TABLET).subject(driver).bearer())
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"endOdometerKm\":" + odometerKm + "}"));
    }

    private String readingIdOf(String shift, String source) {
        return jdbc.queryForObject("SELECT id::text FROM fidju.odometer_readings WHERE shift_id = ?::uuid AND source = ?",
                String.class, shift, source);
    }

    private Long shiftOdometer(String shift, String column) {
        return jdbc.queryForObject(
                "SELECT " + column + " FROM fidju.shifts WHERE id = ?::uuid", Long.class, shift);
    }

    private void expectVehicleOdometer(UUID vehicle, long odometerKm) throws Exception {
        as("FLEET_MANAGER", get(VEHICLES + "/" + vehicle))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.odometerKm").value(odometerKm));
    }

    private int readingCount() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.odometer_readings", Integer.class);
    }

    /**
     * Véhicule sans relevé, créé le 1er octobre 2026 : les relevés des scénarios (novembre 2026, heure réelle) sont
     * datés après sa création, qu'aucun relevé ne peut précéder (issue #123).
     */
    private void insertVehicle(UUID id, String plate, long odometerKm) {
        jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status,"
                + " created_at) VALUES (?, ?, 'Bajaj RE', 3, ?, 'ACTIVE', '2026-10-01T00:00:00Z')",
                id, plate, odometerKm);
    }

    private static String idOf(ResultActions actions) throws Exception {
        return JsonPath.read(actions.andReturn().getResponse().getContentAsString(), "$.id");
    }

    private static ResultActions expectProblem(ResultActions actions, int status, String code) throws Exception {
        return actions.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.type").value(PROBLEMS + code.toLowerCase(Locale.ROOT).replace('_', '-')))
                .andExpect(jsonPath("$.title").value(notNullValue()))
                .andExpect(jsonPath("$.detail").value(not(containsString("Exception"))));
    }

    private static ResultActions expectValidationError(ResultActions actions, String field) throws Exception {
        return expectProblem(actions, 400, "VALIDATION_ERROR").andExpect(jsonPath("$.errors[0].field").value(field));
    }

    private static void expectForbidden(ResultActions actions) throws Exception {
        actions.andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }
}
