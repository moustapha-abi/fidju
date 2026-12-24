package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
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
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Routes des services (L1-DRV-01, partie 1) de bout en bout dans le cœur : jetons signés localement et contrôles réels
 * de la sécurité, contrôleur, idempotence, service, module Flotte et vraie base PostgreSQL (Testcontainers). Chaque test
 * part de tables vides, avec deux véhicules actifs.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@RecordApplicationEvents
class ShiftApiIntegrationTests {

    private static final String SHIFTS = "/api/v1/driver/shifts";
    private static final String CURRENT = "/api/v1/driver/shifts/current";
    private static final String LIST = "/api/v1/shifts";
    private static final String KEY = "Idempotency-Key";
    private static final String UUID_V7 = "[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[0-9a-f]{4}-[0-9a-f]{12}";
    private static final String UTC_INSTANT = "\\d{4}-\\d{2}-\\d{2}T[0-9:.]+Z";

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000000e1");
    private static final UUID V2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000000e2");
    private static final UUID V3 = UUID.fromString("0190d0a0-0000-7000-8000-0000000000e3");

    /** Tablettes des véhicules V1, V2 et V3 (ADR 0040 : le véhicule du service est celui de la tablette appelante). */
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000000f1");
    private static final UUID T2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000000f2");
    private static final UUID T3 = UUID.fromString("0190d0a0-0000-7000-8000-0000000000f3");

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");
    private static final Set<String> DRIVER_ONLY = Set.of("DRIVER");
    private static final Set<String> LIST_ROLES = Set.of("OPERATOR", "FLEET_MANAGER", "ADMIN");
    private static final Set<String> SUMMARY_ROLES = Set.of("DRIVER", "FLEET_MANAGER", "ADMIN");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationEvents events;

    private String driverA;
    private String driverB;

    /**
     * Chaque fermeture crée une remise de caisse (V23), qui référence son service : supprimées après chaque test, pour que
     * les autres classes de tests puissent vider la table des services.
     */
    @AfterEach
    void removeCashHandovers() {
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
    }

    @BeforeEach
    void emptyTables() {
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
        // Les créneaux planifiés (V12) référencent les véhicules et les services : supprimés d'abord.
        jdbc.update("DELETE FROM fidju.planned_shift_changes");
        jdbc.update("DELETE FROM fidju.planned_shifts");
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.shifts");
        // Les plans d'entretien (module fleet) référencent les véhicules (maintenance_plans_vehicle_fk).
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
        insertVehicle(V1, "ZG-101", "T1", 1_000, "ACTIVE");
        insertVehicle(V2, "ZG-102", null, 2_000, "ACTIVE");
        TestTablets.insert(jdbc, T1, V1);
        TestTablets.insert(jdbc, T2, V2);
        driverA = UUID.randomUUID().toString();
        driverB = UUID.randomUUID().toString();
    }

    // ---------------------------------------------------------------- rôles (x-roles du contrat)

    /** Une route du contrat, appelée avec un corps valide pour que seul le rôle décide du refus. */
    record Route(String operation, HttpMethod method, String path, String body, Set<String> allowed) {

        MockHttpServletRequestBuilder toRequest() {
            MockHttpServletRequestBuilder builder = request(method, path).header(KEY, UUID.randomUUID().toString());
            return body == null ? builder : builder.contentType(MediaType.APPLICATION_JSON).content(body);
        }

        @Override
        public String toString() {
            return operation;
        }
    }

    static List<Route> routes() {
        return List.of(
                new Route("openShift", HttpMethod.POST, SHIFTS, openBody(0), DRIVER_ONLY),
                new Route("getCurrentShift", HttpMethod.GET, CURRENT, null, DRIVER_ONLY),
                new Route("closeShift", HttpMethod.POST, SHIFTS + "/" + UUID.randomUUID() + "/close", closeBody(0),
                        DRIVER_ONLY),
                new Route("listShifts", HttpMethod.GET, LIST, null, LIST_ROLES),
                new Route("getShiftSummary", HttpMethod.GET, LIST + "/" + UUID.randomUUID() + "/summary", null,
                        SUMMARY_ROLES));
    }

    static Stream<Arguments> routesAndRoles() {
        return routes().stream().flatMap(route -> ALL_ROLES.stream().sorted().map(role -> Arguments.of(route, role)));
    }

    @ParameterizedTest(name = "{0} sans jeton")
    @MethodSource("routes")
    void everyRouteRequiresAToken(Route route) throws Exception {
        mvc.perform(route.toRequest())
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        assertShiftCount(0);
    }

    @ParameterizedTest(name = "{0} en {1}")
    @MethodSource("routesAndRoles")
    void everyRouteAcceptsExactlyTheRolesOfTheContract(Route route, String role) throws Exception {
        var response = mvc.perform(route.toRequest().header(HttpHeaders.AUTHORIZATION, bearer(role)))
                .andReturn()
                .getResponse();

        if (route.allowed().contains(role)) {
            // Kilométrage sous celui du véhicule de la tablette (V1) : 422 ; service inconnu : 404 ; aucun service
            // ouvert : 204 ; liste : 200.
            assertThat(response.getStatus()).as("%s en %s", route, role).isIn(200, 204, 404, 422);
        } else {
            assertThat(response.getStatus()).as("%s en %s", route, role).isEqualTo(403);
            assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("FORBIDDEN");
        }
        assertShiftCount(0);
    }

    @Test
    void aDriverWhoseSubjectIsNotAnAccountIdentifierIsRefused() throws Exception {
        String bearer = TestTokens.driverOn(T1).subject("chauffeur-42").bearer();
        mvc.perform(post(SHIFTS).header(HttpHeaders.AUTHORIZATION, bearer).header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(openBody(1_000)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("chauffeur-42"))));
        mvc.perform(get(CURRENT).header(HttpHeaders.AUTHORIZATION, bearer)).andExpect(status().isForbidden());
        assertShiftCount(0);
        assertStoredResponseCount(0);
    }

    // ---------------------------------------------------------------- ouverture

    @Test
    void aDriverOpensAShiftOnAnActiveVehicle() throws Exception {
        String body = "{\"startOdometerKm\":1042,\"occurredAt\":\"2026-10-30T06:58:12.345678Z\"}";
        String shift = open(driverA, V1, UUID.randomUUID(), body)
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(header().doesNotExist(ShiftIdempotency.REPLAYED_HEADER))
                .andExpect(jsonPath("$.id").value(matchesPattern(UUID_V7)))
                .andExpect(jsonPath("$.driverId").value(driverA))
                .andExpect(jsonPath("$.vehicle.id").value(V1.toString()))
                .andExpect(jsonPath("$.vehicle.plateNumber").value("ZG-101"))
                .andExpect(jsonPath("$.vehicle.fleetNumber").value("T1"))
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.startedAt").value(matchesPattern(UTC_INSTANT)))
                .andExpect(jsonPath("$.startOdometerKm").value(1042))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("\"endedAt\":null")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("\"endOdometerKm\":null")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("\"plannedShiftId\":null")))
                .andExpect(jsonPath("$.offSchedule").value(false))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String shiftId = JsonPath.read(shift, "$.id");

        // Heure de l'appareil conservée, tronquée à la milliseconde, à côté de l'heure de réception.
        assertThat(jdbc.queryForObject(
                        "SELECT start_occurred_at FROM fidju.shifts WHERE id = ?::uuid", Timestamp.class, shiftId)
                .toInstant())
                .isEqualTo(Instant.parse("2026-10-30T06:58:12.345Z"));

        // Événement de module publié une fois (evenements-modules.md, 3.3).
        List<ShiftOpened> opened = events.stream(ShiftOpened.class).toList();
        assertThat(opened).hasSize(1);
        assertThat(opened.get(0).shiftId()).hasToString(shiftId);
        assertThat(opened.get(0).driverId()).hasToString(driverA);
        assertThat(opened.get(0).vehicleId()).isEqualTo(V1);
        assertThat(opened.get(0).plannedShiftId()).isNull();
        assertThat(opened.get(0).offSchedule()).isFalse();
        assertThat(opened.get(0).occurredAt()).isNotNull();

        // La tablette retrouve le service ; un autre chauffeur n'en a pas.
        as(driverA, V1, get(CURRENT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(shiftId))
                .andExpect(jsonPath("$.status").value("OPEN"));
        as(driverB, V1, get(CURRENT)).andExpect(status().isNoContent()).andExpect(content().string(""));
    }

    @Test
    void aDriverHasOnlyOneOpenShift() throws Exception {
        open(driverA, V1, UUID.randomUUID(), openBody(1_000)).andExpect(status().isCreated());
        expectProblem(open(driverA, V2, UUID.randomUUID(), openBody(2_000)), 409, "SHIFT_ALREADY_OPEN");
        // Même véhicule, nouvelle clé (réponse perdue puis nouvelle action) : toujours SHIFT_ALREADY_OPEN.
        expectProblem(open(driverA, V1, UUID.randomUUID(), openBody(1_000)), 409, "SHIFT_ALREADY_OPEN");
        assertShiftCount(1);
    }

    @Test
    void aVehicleHasOnlyOneOpenShift() throws Exception {
        open(driverA, V1, UUID.randomUUID(), openBody(1_000)).andExpect(status().isCreated());
        expectProblem(open(driverB, V1, UUID.randomUUID(), openBody(1_000)), 409, "VEHICLE_IN_SHIFT");
        assertShiftCount(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"MAINTENANCE", "RETIRED"})
    void aVehicleThatIsNotActiveCannotReceiveAShift(String status) throws Exception {
        insertVehicle(V3, "ZG-103", null, 0, status);
        TestTablets.insert(jdbc, T3, V3);
        expectProblem(open(driverA, V3, UUID.randomUUID(), openBody(0)), 409, "VEHICLE_NOT_AVAILABLE");
        assertShiftCount(0);
    }

    @Test
    void theVehicleSentInTheBodyIsIgnored() throws Exception {
        // Ancienne version de l'app : vehicleId encore envoyé (V2), mais l'appel vient de la tablette de V1.
        String body = "{\"vehicleId\":\"" + V2 + "\",\"startOdometerKm\":1000}";
        open(driverA, V1, UUID.randomUUID(), body)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.vehicle.id").value(V1.toString()));
        assertThat(jdbc.queryForObject("SELECT vehicle_id FROM fidju.shifts", UUID.class)).isEqualTo(V1);
    }

    @Test
    void aTabletWithoutVehicleCannotOpenAShiftAndTheRefusalIsStored() throws Exception {
        UUID free = TestTablets.insertFree(jdbc);
        UUID key = UUID.randomUUID();
        expectProblem(openFrom(free, driverA, key, openBody(0)), 409, "TABLET_NOT_ASSOCIATED");
        // Erreur métier : mémorisée avec la clé, rejouée telle quelle.
        expectProblem(openFrom(free, driverA, key, openBody(0)), 409, "TABLET_NOT_ASSOCIATED")
                .andExpect(header().string(ShiftIdempotency.REPLAYED_HEADER, "true"));
        assertShiftCount(0);
        assertStoredResponseCount(1);
    }

    @Test
    void theStartOdometerCannotFallBelowTheVehicleOdometer() throws Exception {
        expectProblem(open(driverA, V1, UUID.randomUUID(), openBody(999)), 422, "ODOMETER_INVALID");
        open(driverA, V1, UUID.randomUUID(), openBody(1_000)).andExpect(status().isCreated());
    }

    @Test
    void theStartOdometerCannotFallBelowTheEndOfTheLastShiftOfTheVehicle() throws Exception {
        String shiftId = openAndGetId(driverA, V1, 1_000);
        close(driverA, shiftId, UUID.randomUUID(), closeBody(1_080)).andExpect(status().isOk());

        expectProblem(open(driverB, V1, UUID.randomUUID(), openBody(1_079)), 422, "ODOMETER_INVALID");
        open(driverB, V1, UUID.randomUUID(), openBody(1_080)).andExpect(status().isCreated());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "{}|startOdometerKm",
        "{\"startOdometerKm\":null}|startOdometerKm",
        "{\"startOdometerKm\":-1}|startOdometerKm",
        "{\"startOdometerKm\":10.5}|startOdometerKm",
        "{\"startOdometerKm\":1000,\"occurredAt\":\"2026-10-30T07:00:00\"}|occurredAt"
    })
    void invalidOpeningIsRefusedWithTheFieldInError(String body, String field) throws Exception {
        expectProblem(open(driverA, V1, UUID.randomUUID(), body), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value(field));
        assertShiftCount(0);
        assertStoredResponseCount(0);
    }

    @Test
    void unreadableBodyOrOtherContentTypeIsAValidationError() throws Exception {
        expectProblem(as(driverA, V1, post(SHIFTS).header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content("{")), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors").doesNotExist());
        expectProblem(as(driverA, V1, post(SHIFTS).header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.TEXT_PLAIN).content("x")), 400, "VALIDATION_ERROR");
        expectProblem(as(driverA, V1, post(SHIFTS).header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)), 400, "VALIDATION_ERROR");
        assertShiftCount(0);
    }

    // ---------------------------------------------------------------- fermeture

    @Test
    void aDriverClosesHisShiftAndGetsTheSummary() throws Exception {
        String shiftId = openAndGetId(driverA, V1, 1_000);
        close(driverA, shiftId, UUID.randomUUID(),
                        "{\"endOdometerKm\":1063,\"occurredAt\":\"2026-10-30T18:02:00Z\"}")
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.shift.id").value(shiftId))
                .andExpect(jsonPath("$.shift.status").value("CLOSED"))
                .andExpect(jsonPath("$.shift.endedAt").value(matchesPattern(UTC_INSTANT)))
                .andExpect(jsonPath("$.shift.startOdometerKm").value(1000))
                .andExpect(jsonPath("$.shift.endOdometerKm").value(1063))
                .andExpect(jsonPath("$.shift.vehicle.plateNumber").value("ZG-101"))
                // Aucune course sur le service : compteurs à zéro (avec des courses : ShiftSummaryApiIntegrationTests).
                // Aucune course payée en espèces : espèces à remettre nulles ; remise de caisse créée (ADR 0012).
                .andExpect(jsonPath("$.rideCount").value(0))
                .andExpect(jsonPath("$.ridesByOrigin.APP").value(0))
                .andExpect(jsonPath("$.ridesByOrigin.OPERATEUR").value(0))
                .andExpect(jsonPath("$.ridesByOrigin.HELEE").value(0))
                .andExpect(jsonPath("$.cancelledRideCount").value(0))
                .andExpect(jsonPath("$.cashCollectedXof").value(0))
                .andExpect(jsonPath("$.mobileMoneyCollectedXof").value(0))
                .andExpect(jsonPath("$.unpaidRideCount").value(0))
                .andExpect(jsonPath("$.cashHandoverId").value(matchesPattern(UUID_V7)));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.cash_handovers WHERE shift_id = ?::uuid", Integer.class, shiftId))
                .isEqualTo(1);

        assertThat(jdbc.queryForObject(
                        "SELECT end_occurred_at FROM fidju.shifts WHERE id = ?::uuid", Timestamp.class, shiftId)
                .toInstant())
                .isEqualTo(Instant.parse("2026-10-30T18:02:00Z"));
        as(driverA, V1, get(CURRENT)).andExpect(status().isNoContent());
        // Le chauffeur peut rouvrir un service, sur le même véhicule ou un autre.
        open(driverA, V2, UUID.randomUUID(), openBody(2_000)).andExpect(status().isCreated());
    }

    @Test
    void aDriverClosesOnlyHisOwnShift() throws Exception {
        String shiftId = openAndGetId(driverA, V1, 1_000);
        expectProblem(close(driverB, shiftId, UUID.randomUUID(), closeBody(1_010)), 404, "RESOURCE_NOT_FOUND");
        expectProblem(close(driverA, UUID.randomUUID().toString(), UUID.randomUUID(), closeBody(1_010)), 404,
                "RESOURCE_NOT_FOUND");
        expectProblem(close(driverA, "pas-un-uuid", UUID.randomUUID(), closeBody(1_010)), 404,
                "RESOURCE_NOT_FOUND");
        as(driverA, V1, get(CURRENT)).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("OPEN"));
    }

    @Test
    void theEndOdometerCannotFallBelowTheStart() throws Exception {
        String shiftId = openAndGetId(driverA, V1, 1_000);
        expectProblem(close(driverA, shiftId, UUID.randomUUID(), closeBody(999)), 422, "ODOMETER_INVALID");
        close(driverA, shiftId, UUID.randomUUID(), closeBody(1_000)).andExpect(status().isOk());
    }

    @Test
    void aClosedShiftCannotBeClosedAgain() throws Exception {
        String shiftId = openAndGetId(driverA, V1, 1_000);
        close(driverA, shiftId, UUID.randomUUID(), closeBody(1_010)).andExpect(status().isOk());
        expectProblem(close(driverA, shiftId, UUID.randomUUID(), closeBody(1_020)), 409, "NO_OPEN_SHIFT");
        assertThat(jdbc.queryForObject(
                        "SELECT end_odometer_km FROM fidju.shifts WHERE id = ?::uuid", Long.class, shiftId))
                .isEqualTo(1_010L);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "{}|endOdometerKm",
        "{\"endOdometerKm\":-5}|endOdometerKm",
        "{\"endOdometerKm\":\"beaucoup\"}|endOdometerKm",
        "{\"endOdometerKm\":1010,\"occurredAt\":\"hier\"}|occurredAt"
    })
    void invalidClosingIsRefusedWithTheFieldInError(String body, String field) throws Exception {
        String shiftId = openAndGetId(driverA, V1, 1_000);
        expectProblem(close(driverA, shiftId, UUID.randomUUID(), body), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value(field));
        as(driverA, V1, get(CURRENT)).andExpect(jsonPath("$.status").value("OPEN"));
    }

    @Test
    void aVehicleInShiftCannotGoToMaintenanceUntilTheShiftIsClosed() throws Exception {
        String shiftId = openAndGetId(driverA, V1, 1_000);
        String toMaintenance = "{\"status\":\"MAINTENANCE\"}";
        expectProblem(mvc.perform(patch("/api/v1/vehicles/" + V1)
                        .header(HttpHeaders.AUTHORIZATION, bearer("FLEET_MANAGER"))
                        .contentType(MediaType.APPLICATION_JSON).content(toMaintenance)), 409, "VEHICLE_IN_SHIFT");

        close(driverA, shiftId, UUID.randomUUID(), closeBody(1_010)).andExpect(status().isOk());
        mvc.perform(patch("/api/v1/vehicles/" + V1)
                        .header(HttpHeaders.AUTHORIZATION, bearer("FLEET_MANAGER"))
                        .contentType(MediaType.APPLICATION_JSON).content(toMaintenance))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("MAINTENANCE"));
    }

    // ---------------------------------------------------------------- idempotence

    @Test
    void theIdempotencyKeyIsRequiredAndMustBeAUuid() throws Exception {
        expectProblem(as(driverA, V1, post(SHIFTS).contentType(MediaType.APPLICATION_JSON).content(openBody(1_000))),
                400, "IDEMPOTENCY_KEY_MISSING");
        expectProblem(as(driverA, V1, post(SHIFTS).header(KEY, "pas-un-uuid")
                        .contentType(MediaType.APPLICATION_JSON).content(openBody(1_000))), 400,
                "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value(KEY));
        expectProblem(as(driverA, V1, post(SHIFTS + "/" + UUID.randomUUID() + "/close")
                        .contentType(MediaType.APPLICATION_JSON).content(closeBody(1))), 400,
                "IDEMPOTENCY_KEY_MISSING");
        assertShiftCount(0);
    }

    @Test
    void replayingAnOpeningReturnsTheSameResponseWithoutADuplicate() throws Exception {
        UUID key = UUID.randomUUID();
        String first = open(driverA, V1, key, openBody(1_000))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        String replayed = open(driverA, V1, key, openBody(1_000))
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(header().string(ShiftIdempotency.REPLAYED_HEADER, "true"))
                .andReturn().getResponse().getContentAsString();

        assertThat(replayed).isEqualTo(first);
        assertShiftCount(1);
        assertThat(events.stream(ShiftOpened.class)).hasSize(1);
    }

    @Test
    void theSameKeyWithAnotherBodyIsRefusedWithoutProcessing() throws Exception {
        UUID key = UUID.randomUUID();
        open(driverA, V1, key, openBody(1_000)).andExpect(status().isCreated());
        expectProblem(open(driverA, V1, key, openBody(1_001)), 422, "IDEMPOTENCY_KEY_REUSED");
        // Même clé sur une autre opération.
        String shiftId = jdbc.queryForObject("SELECT id::text FROM fidju.shifts", String.class);
        expectProblem(close(driverA, shiftId, key, closeBody(1_010)), 422, "IDEMPOTENCY_KEY_REUSED");
        as(driverA, V1, get(CURRENT)).andExpect(jsonPath("$.status").value("OPEN"));
    }

    @Test
    void aBusinessErrorIsStoredAndReplayed() throws Exception {
        insertVehicle(V3, "ZG-103", null, 0, "MAINTENANCE");
        TestTablets.insert(jdbc, T3, V3);
        UUID key = UUID.randomUUID();
        String refused = expectProblem(open(driverA, V3, key, openBody(0)), 409, "VEHICLE_NOT_AVAILABLE")
                .andReturn().getResponse().getContentAsString();

        // Le véhicule revient en service : le rejeu de la même requête reçoit pourtant la réponse mémorisée.
        jdbc.update("UPDATE fidju.vehicles SET status = 'ACTIVE' WHERE id = ?", V3);
        String replayed = expectProblem(open(driverA, V3, key, openBody(0)), 409, "VEHICLE_NOT_AVAILABLE")
                .andExpect(header().string(ShiftIdempotency.REPLAYED_HEADER, "true"))
                .andReturn().getResponse().getContentAsString();
        assertThat(replayed).isEqualTo(refused);
        assertShiftCount(0);

        // Une nouvelle action (nouvelle clé) est traitée.
        open(driverA, V3, UUID.randomUUID(), openBody(0)).andExpect(status().isCreated());
    }

    @Test
    void replayingAClosingReturnsTheSameSummary() throws Exception {
        String shiftId = openAndGetId(driverA, V1, 1_000);
        UUID key = UUID.randomUUID();
        String first = close(driverA, shiftId, key, closeBody(1_010))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String replayed = close(driverA, shiftId, key, closeBody(1_010))
                .andExpect(status().isOk())
                .andExpect(header().string(ShiftIdempotency.REPLAYED_HEADER, "true"))
                .andReturn().getResponse().getContentAsString();
        assertThat(replayed).isEqualTo(first);
    }

    @Test
    void aKeyBelongsToItsCaller() throws Exception {
        UUID key = UUID.randomUUID();
        open(driverA, V1, key, openBody(1_000)).andExpect(status().isCreated());
        // Même clé, autre chauffeur : une autre action, traitée.
        open(driverB, V2, key, openBody(2_000))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist(ShiftIdempotency.REPLAYED_HEADER))
                .andExpect(jsonPath("$.driverId").value(driverB));
        assertShiftCount(2);
    }

    @Test
    void aReplayDuringTheFirstProcessingIsRefusedUntilItEnds() throws Exception {
        UUID key = UUID.randomUUID();
        long lockKey = ShiftIdempotency.lockKey(UUID.fromString(driverA), key);
        // Une autre session tient le verrou de (appelant, clé), comme une requête de même clé en cours.
        try (Connection other = DriverManager.getConnection(
                TestDatabase.container().getJdbcUrl(), TestDatabase.APP_USER, TestDatabase.APP_PASSWORD)) {
            try (PreparedStatement lock = other.prepareStatement("SELECT pg_advisory_lock(?)")) {
                lock.setLong(1, lockKey);
                lock.execute();
            }
            expectProblem(open(driverA, V1, key, openBody(1_000)), 409, "IDEMPOTENCY_REQUEST_IN_PROGRESS");
            assertShiftCount(0);
            assertStoredResponseCount(0);
        }
        // Le traitement « en cours » s'est terminé sans réponse : le renvoi est traité.
        open(driverA, V1, key, openBody(1_000)).andExpect(status().isCreated());
    }

    @Test
    void concurrentOpeningsOfTheSameDriverOpenOnlyOneShift() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Callable<MvcResult>> calls = List.of(
                    () -> {
                        start.await();
                        return open(driverA, V1, UUID.randomUUID(), openBody(1_000)).andReturn();
                    },
                    () -> {
                        start.await();
                        return open(driverA, V2, UUID.randomUUID(), openBody(2_000)).andReturn();
                    });
            List<Future<MvcResult>> futures = new ArrayList<>();
            for (Callable<MvcResult> call : calls) {
                futures.add(pool.submit(call));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<MvcResult> future : futures) {
                statuses.add(future.get().getResponse().getStatus());
            }
            assertThat(statuses).containsExactlyInAnyOrder(201, 409);
        } finally {
            pool.shutdownNow();
        }
        assertShiftCount(1);
    }

    // ---------------------------------------------------------------- tablette appelante (ADR 0040, contrat 3.2.0)

    @Test
    void aShiftIsSeenAndClosedOnlyFromTheTabletOfItsVehicle() throws Exception {
        String shiftId = openAndGetId(driverA, V1, 1_000);

        // Depuis la tablette d'un autre véhicule : le service est inconnu, et aucun service n'est ouvert pour elle.
        expectProblem(closeFrom(T2, driverA, shiftId, UUID.randomUUID(), closeBody(1_010)), 404,
                "RESOURCE_NOT_FOUND");
        asFrom(T2, driverA, get(CURRENT)).andExpect(status().isNoContent());
        // Un service ouvert sur un autre véhicule bloque quand même une ouverture (arbitrage 34-A, 36-A).
        expectProblem(openFrom(T2, driverA, UUID.randomUUID(), openBody(2_000)), 409, "SHIFT_ALREADY_OPEN");

        asFrom(T1, driverA, get(CURRENT)).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(shiftId));
        closeFrom(T1, driverA, shiftId, UUID.randomUUID(), closeBody(1_010)).andExpect(status().isOk());
    }

    @Test
    void theSameKeyReplayedFromAnotherTabletIsAReusedKey() throws Exception {
        UUID key = UUID.randomUUID();
        String shiftId = JsonPath.read(open(driverA, V1, key, openBody(1_000))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.id");
        close(driverA, shiftId, UUID.randomUUID(), closeBody(1_010)).andExpect(status().isOk());

        // Même chauffeur, même clé, même corps, autre tablette : la réponse de la première n'est pas réémise.
        expectProblem(openFrom(T2, driverA, key, openBody(1_000)), 422, "IDEMPOTENCY_KEY_REUSED")
                .andExpect(header().doesNotExist(ShiftIdempotency.REPLAYED_HEADER))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString(shiftId))));
        assertShiftCount(1);
    }

    @Test
    void aRevokedTabletIsRefusedBeforeTheIdempotencyKeyIsRead() throws Exception {
        UUID key = UUID.randomUUID();
        String shiftId = JsonPath.read(open(driverA, V1, key, openBody(1_000))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.id");
        int stored = jdbc.queryForObject("SELECT count(*) FROM fidju.driver_idempotent_requests", Integer.class);

        TestTablets.revoke(jdbc, T1);

        // Le même jeton et la même clé : refus, sans la réponse mémorisée ; le refus n'est pas mémorisé.
        expectProblem(open(driverA, V1, key, openBody(1_000)), 403, "TABLET_REVOKED")
                .andExpect(header().doesNotExist(ShiftIdempotency.REPLAYED_HEADER))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString(shiftId))));
        expectProblem(as(driverA, V1, get(CURRENT)), 403, "TABLET_REVOKED");
        expectProblem(close(driverA, shiftId, UUID.randomUUID(), closeBody(1_010)), 403, "TABLET_REVOKED");
        assertStoredResponseCount(stored);
        // Le service ouvert n'est pas fermé par la révocation (arbitrage 34-A).
        assertThat(jdbc.queryForObject("SELECT status FROM fidju.shifts", String.class)).isEqualTo("OPEN");
    }

    @Test
    void aDriverTokenThatIdentifiesNoTabletOfTheFleetIsRefusedOnEveryDriverRoute() throws Exception {
        List<String> bearers = List.of(
                // Ancien client public de l'app chauffeur, client de tablette de développement, tablette sans fiche.
                TestTokens.token("fidju-driver-app", "DRIVER").subject(driverA).bearer(),
                TestTokens.token("fidju-tablette-zg-001", "DRIVER").subject(driverA).bearer(),
                TestTokens.driverOn(UUID.randomUUID()).subject(driverA).bearer());
        for (String bearer : bearers) {
            expectProblem(mvc.perform(post(SHIFTS).header(HttpHeaders.AUTHORIZATION, bearer)
                            .header(KEY, UUID.randomUUID().toString())
                            .contentType(MediaType.APPLICATION_JSON).content(openBody(1_000))),
                    403, "TABLET_IDENTITY_REQUIRED");
            expectProblem(mvc.perform(get(CURRENT).header(HttpHeaders.AUTHORIZATION, bearer)), 403,
                    "TABLET_IDENTITY_REQUIRED");
            expectProblem(mvc.perform(post(SHIFTS + "/" + UUID.randomUUID() + "/close")
                            .header(HttpHeaders.AUTHORIZATION, bearer).header(KEY, UUID.randomUUID().toString())
                            .contentType(MediaType.APPLICATION_JSON).content(closeBody(1_010))),
                    403, "TABLET_IDENTITY_REQUIRED");
        }
        assertShiftCount(0);
        assertStoredResponseCount(0);
    }

    // ---------------------------------------------------------------- liste

    @Test
    void shiftListIsNewestFirstFilteredAndPaginated() throws Exception {
        UUID a = UUID.fromString(driverA);
        UUID b = UUID.fromString(driverB);
        String s1 = insertShift(a, V1, "2026-10-28T07:00:00Z", "2026-10-28T18:00:00Z");
        String s2 = insertShift(b, V2, "2026-10-29T07:00:00Z", "2026-10-29T18:00:00Z");
        String s3 = insertShift(a, V1, "2026-10-30T07:00:00Z", null);
        String s4 = insertShift(b, V2, "2026-10-30T08:00:00Z", null);

        String firstPage = asRole("OPERATOR", get(LIST).param("limit", "3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id").value(contains(s4, s3, s2)))
                .andExpect(jsonPath("$.items[0].vehicle.plateNumber").value("ZG-102"))
                .andExpect(jsonPath("$.items[0].vehicle.fleetNumber").value(nullValue()))
                .andExpect(jsonPath("$.nextCursor").value(notNullValue()))
                .andReturn().getResponse().getContentAsString();
        asRole("ADMIN", get(LIST).param("limit", "3").param("cursor", (String) JsonPath.read(firstPage, "$.nextCursor")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id").value(contains(s1)))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));

        asRole("FLEET_MANAGER", get(LIST).param("status", "OPEN"))
                .andExpect(jsonPath("$.items[*].id").value(contains(s4, s3)));
        asRole("FLEET_MANAGER", get(LIST).param("status", "CLOSED"))
                .andExpect(jsonPath("$.items[*].id").value(contains(s2, s1)))
                .andExpect(jsonPath("$.items[0].endOdometerKm").value(110))
                .andExpect(jsonPath("$.items[0].endedAt").value("2026-10-29T18:00:00Z"));
        asRole("FLEET_MANAGER", get(LIST).param("driverId", driverA))
                .andExpect(jsonPath("$.items[*].id").value(contains(s3, s1)));
        asRole("FLEET_MANAGER", get(LIST).param("vehicleId", V2.toString()))
                .andExpect(jsonPath("$.items[*].id").value(contains(s4, s2)));
        // from inclus, to exclu, sur l'heure d'ouverture.
        asRole("FLEET_MANAGER", get(LIST).param("from", "2026-10-29T07:00:00Z").param("to", "2026-10-30T08:00:00Z"))
                .andExpect(jsonPath("$.items[*].id").value(contains(s3, s2)));
        asRole("FLEET_MANAGER", get(LIST).param("driverId", driverB).param("status", "OPEN"))
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].id").value(s4));
        asRole("FLEET_MANAGER", get(LIST).param("driverId", UUID.randomUUID().toString()))
                .andExpect(jsonPath("$.items", hasSize(0)))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "limit|0", "limit|101", "limit|dix", "cursor|pas un curseur !", "status|PAUSE", "driverId|pas-un-uuid",
        "vehicleId|42", "from|hier", "to|2026-10-30T07:00:00"
    })
    void invalidListParametersAreRefused(String parameter, String value) throws Exception {
        expectProblem(asRole("OPERATOR", get(LIST).param(parameter, value)), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value(parameter));
    }

    // ---------------------------------------------------------------- outils

    private static String openBody(long km) {
        return "{\"startOdometerKm\":" + km + "}";
    }

    private static String closeBody(long km) {
        return "{\"endOdometerKm\":" + km + "}";
    }

    /**
     * Jeton du rôle : {@code DRIVER} d'un chauffeur connecté sur la tablette de V1, {@code TABLET} du compte de service de
     * cette tablette (tous deux passent les contrôles d'entrée), les autres rôles de leur client habituel.
     */
    private static String bearer(String role) {
        return switch (role) {
            case "PASSENGER" -> TestTokens.token("fidju-passenger-app", role).bearer();
            case "DRIVER" -> TestTokens.driverOn(T1).bearer();
            case "TABLET" -> TestTokens.tabletAccount(T1).bearer();
            default -> TestTokens.token("fidju-backoffice", role).bearer();
        };
    }

    /** Tablette du véhicule (V1, V2 ou V3) ; la tablette de V1 pour tout autre véhicule. */
    private static UUID tabletOf(UUID vehicle) {
        if (V2.equals(vehicle)) {
            return T2;
        }
        return V3.equals(vehicle) ? T3 : T1;
    }

    /** Appel du chauffeur depuis la tablette du véhicule. */
    private ResultActions as(String driverSub, UUID vehicle, MockHttpServletRequestBuilder request) throws Exception {
        return asFrom(tabletOf(vehicle), driverSub, request);
    }

    /** Appel du chauffeur depuis la tablette désignée. */
    private ResultActions asFrom(UUID tablet, String driverSub, MockHttpServletRequestBuilder request)
            throws Exception {
        String bearer = TestTokens.driverOn(tablet).subject(driverSub).bearer();
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer));
    }

    private ResultActions asRole(String role, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer(role)));
    }

    /** Ouverture depuis la tablette du véhicule. */
    private ResultActions open(String driverSub, UUID vehicle, UUID key, String body) throws Exception {
        return openFrom(tabletOf(vehicle), driverSub, key, body);
    }

    private ResultActions openFrom(UUID tablet, String driverSub, UUID key, String body) throws Exception {
        return asFrom(tablet, driverSub, post(SHIFTS).header(KEY, key.toString())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private String openAndGetId(String driverSub, UUID vehicleId, long km) throws Exception {
        String body = open(driverSub, vehicleId, UUID.randomUUID(), openBody(km))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    /** Fermeture depuis la tablette du véhicule du service (celle de V1 pour un service inconnu). */
    private ResultActions close(String driverSub, String shiftId, UUID key, String body) throws Exception {
        return closeFrom(tabletOf(vehicleOfShift(shiftId)), driverSub, shiftId, key, body);
    }

    private ResultActions closeFrom(UUID tablet, String driverSub, String shiftId, UUID key, String body)
            throws Exception {
        return asFrom(tablet, driverSub, post(SHIFTS + "/" + shiftId + "/close").header(KEY, key.toString())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private UUID vehicleOfShift(String shiftId) {
        return jdbc.query(
                        "SELECT vehicle_id FROM fidju.shifts WHERE id::text = ?",
                        (row, index) -> row.getObject(1, UUID.class),
                        shiftId)
                .stream()
                .findFirst()
                .orElse(null);
    }

    private static ResultActions expectProblem(ResultActions actions, int status, String code) throws Exception {
        return actions.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.type").value(
                        "https://fidju.sn/problems/" + code.toLowerCase(java.util.Locale.ROOT).replace('_', '-')))
                .andExpect(jsonPath("$.title").value(notNullValue()))
                .andExpect(jsonPath("$.detail").value(notNullValue()));
    }

    private void insertVehicle(UUID id, String plate, String fleetNumber, long odometerKm, String status) {
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, fleet_number, model, seat_capacity, odometer_km, status,"
                        + " created_at) VALUES (?, ?, ?, 'Bajaj RE', 3, ?, ?, now())",
                id,
                plate,
                fleetNumber,
                odometerKm,
                status);
    }

    /** Service inséré directement, pour fixer l'heure d'ouverture ; fermé à 110 km si {@code endedAt} est donné. */
    private String insertShift(UUID driver, UUID vehicle, String startedAt, String endedAt) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km, ended_at,"
                        + " end_odometer_km, closed_by_role)"
                        + " VALUES (?, ?, ?, ?, ?::timestamptz, 100, ?::timestamptz, ?, ?)",
                id,
                driver,
                vehicle,
                endedAt == null ? "OPEN" : "CLOSED",
                startedAt,
                endedAt,
                endedAt == null ? null : 110L,
                endedAt == null ? null : "DRIVER");
        return id.toString();
    }

    private void assertShiftCount(int expected) {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.shifts", Integer.class)).isEqualTo(expected);
    }

    private void assertStoredResponseCount(int expected) {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.driver_idempotent_requests", Integer.class))
                .isEqualTo(expected);
    }
}
