package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.offset;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Vue « Flotte en direct » ({@code listLatestVehiclePositions} et {@code getLatestVehiclePosition}, L1-TRK-01, partie
 * 2a) de bout en bout dans le cœur : jetons signés localement et contrôles réels de la sécurité, contrôleur, service,
 * API publiques des modules Flotte, Chauffeurs (et, par sa SPI, Courses) et Comptes, et vraie base PostgreSQL avec
 * TimescaleDB et PostGIS (Testcontainers).
 *
 * <p>Jeu de données de chaque test, véhicules insérés dans le désordre de leurs immatriculations :
 *
 * <ul>
 *   <li>{@link #V_A} ({@code ACTIVE}) : service ouvert de Awa, course {@code EN_COURSE} ; deux positions en service et
 *       une position hors service plus récente, qui ne doit jamais sortir ;
 *   <li>{@link #V_B} ({@code ACTIVE}) : service ouvert de Binta, sans course ; positions hors service seulement ;
 *   <li>{@link #V_C} ({@code MAINTENANCE}) : service fermé, position en service de ce service ;
 *   <li>{@link #V_D} ({@code ACTIVE}) : ni service, ni position ;
 *   <li>{@link #V_R} ({@code RETIRED}) : sorti de la flotte, absent de la liste.
 * </ul>
 *
 * <p>Journaux du cœur, de Spring MVC et de Spring JDBC en {@code DEBUG} pendant chaque test : ni coordonnée, ni nom,
 * ni numéro ne doit y apparaître. Coordonnées, noms et numéros fictifs, reconnaissables.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class LiveStatusApiIntegrationTests {

    private static final String LIST = "/api/v1/tracking/vehicles/positions/latest";

    private static String one(UUID vehicleId) {
        return "/api/v1/tracking/vehicles/" + vehicleId + "/positions/latest";
    }

    private static final List<String> DEBUG_LOGGERS =
            List.of("sn.fidju", "org.springframework.web", "org.springframework.jdbc");

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");
    private static final Set<String> READERS = Set.of("OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN");

    private static final UUID V_A = UUID.fromString("0190d0a0-0000-7000-8000-000000001a01");
    private static final UUID V_B = UUID.fromString("0190d0a0-0000-7000-8000-000000001a02");
    private static final UUID V_C = UUID.fromString("0190d0a0-0000-7000-8000-000000001a03");
    private static final UUID V_D = UUID.fromString("0190d0a0-0000-7000-8000-000000001a04");
    private static final UUID V_R = UUID.fromString("0190d0a0-0000-7000-8000-000000001a05");
    private static final UUID T_A = UUID.fromString("0190d0a0-0000-7000-8000-000000001b01");

    private static final UUID AWA = UUID.fromString("0190d0a0-0000-7000-8000-000000001c01");
    private static final UUID BINTA = UUID.fromString("0190d0a0-0000-7000-8000-000000001c02");
    private static final UUID CHEIKH = UUID.fromString("0190d0a0-0000-7000-8000-000000001c03");
    private static final String AWA_PHONE = "+221770001234";
    private static final String BINTA_PHONE = "+221770005678";

    /** Position en service la plus récente de V_A : ses décimales ne doivent apparaître dans aucun journal. */
    private static final double LAT = 12.5678901;
    private static final double LNG = -16.2345678;
    /** Position hors service de V_A et V_B : ses décimales ne doivent apparaître ni dans un journal ni en réponse. */
    private static final double OFF_DUTY_LAT = 12.9876543;
    private static final double OFF_DUTY_LNG = -16.8765432;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private LoggingSystem loggingSystem;

    private Instant now;
    private UUID shiftA;
    private UUID shiftB;
    private UUID shiftC;
    private UUID rideA;

    @BeforeEach
    void fleet() {
        emptyTables();
        now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        // Insérés dans le désordre : la liste est triée par immatriculation.
        insertVehicle(V_C, "ZG-LIVE-C", "MAINTENANCE", "T3");
        insertVehicle(V_A, "ZG-LIVE-A", "ACTIVE", "T1");
        insertVehicle(V_R, "ZG-LIVE-0", "RETIRED", null);
        insertVehicle(V_D, "ZG-LIVE-D", "ACTIVE", null);
        insertVehicle(V_B, "ZG-LIVE-B", "ACTIVE", "T2");
        TestTablets.insert(jdbc, T_A, V_A);
        TestTablets.ensureRoleTablet(jdbc);
        insertDriver(AWA, "Awa", "Diop", AWA_PHONE);
        insertDriver(BINTA, "Binta", "Sané", BINTA_PHONE);

        shiftA = insertShift(AWA, V_A, now.minusSeconds(3600), null);
        shiftB = insertShift(BINTA, V_B, now.minusSeconds(3600), null);
        shiftC = insertShift(CHEIKH, V_C, now.minusSeconds(7200), now.minusSeconds(5400));
        rideA = insertRideInProgress(AWA, V_A, shiftA);

        // V_A : deux positions en service, puis une position hors service plus récente.
        insertPosition(V_A, now.minusSeconds(120), now.minusSeconds(118), 12.1, -16.1, shiftA);
        insertPosition(V_A, now.minusSeconds(60), now.minusSeconds(55), LAT, LNG, shiftA);
        insertPosition(V_A, now.minusSeconds(10), now.minusSeconds(9), OFF_DUTY_LAT, OFF_DUTY_LNG, null);
        // V_B : positions hors service seulement.
        insertPosition(V_B, now.minusSeconds(30), now.minusSeconds(29), OFF_DUTY_LAT, OFF_DUTY_LNG, null);
        // V_C : position en service d'un service fermé, puis hors service.
        insertPosition(V_C, now.minusSeconds(6000), now.minusSeconds(5990), 12.4, -16.4, shiftC);
        insertPosition(V_C, now.minusSeconds(100), now.minusSeconds(99), OFF_DUTY_LAT, OFF_DUTY_LNG, null);
    }

    @BeforeEach
    void debugLogs() {
        DEBUG_LOGGERS.forEach(logger -> loggingSystem.setLogLevel(logger, LogLevel.DEBUG));
    }

    @AfterEach
    void restoreLogLevels() {
        DEBUG_LOGGERS.forEach(logger -> loggingSystem.setLogLevel(logger, null));
    }

    @AfterEach
    void emptyTables() {
        // Courses et positions référencent véhicules et services : supprimées d'abord, pour les tests des autres modules.
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        jdbc.update("DELETE FROM fidju.vehicle_positions");
        jdbc.update("DELETE FROM fidju.planned_shift_changes");
        jdbc.update("DELETE FROM fidju.planned_shifts");
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
        jdbc.update("DELETE FROM fidju.users WHERE id IN (?, ?)", AWA, BINTA);
    }

    // ---------------------------------------------------------------- rôles (x-roles du contrat)

    static List<String> routes() {
        return List.of(LIST, one(V_A));
    }

    static Stream<Arguments> routesAndRoles() {
        return routes().stream().flatMap(route -> ALL_ROLES.stream().sorted().map(role -> Arguments.of(route, role)));
    }

    @ParameterizedTest(name = "{0} sans jeton")
    @MethodSource("routes")
    void aTokenIsRequired(String route) throws Exception {
        mvc.perform(get(route))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    /** Rôles du back-office seulement : {@code DRIVER}, {@code TABLET} et {@code PASSENGER} reçoivent 403. */
    @ParameterizedTest(name = "{0} en {1}")
    @MethodSource("routesAndRoles")
    void onlyBackOfficeRolesCanRead(String route, String role) throws Exception {
        var response = mvc.perform(get(route).header(HttpHeaders.AUTHORIZATION, bearer(role)))
                .andReturn()
                .getResponse();

        if (READERS.contains(role)) {
            assertThat(response.getStatus()).as("%s en %s", route, role).isEqualTo(200);
        } else {
            assertThat(response.getStatus()).as("%s en %s", route, role).isEqualTo(403);
            assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("FORBIDDEN");
            assertThat(response.getContentAsString()).doesNotContain("ZG-LIVE", "Awa");
        }
    }

    /** Refus au filtre, avant toute lecture des paramètres : un identifiant ou un curseur invalide reçoit aussi 403. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("refusedRoles")
    void refusedRolesAreRefusedBeforeTheParametersAreRead(String role) throws Exception {
        for (String path : List.of(
                "/api/v1/tracking/vehicles/pas-un-uuid/positions/latest",
                "/api/v1/tracking/vehicles/" + UUID.randomUUID() + "/positions/latest",
                LIST + "?limit=0",
                LIST + "?cursor=%25%25")) {
            expectProblem(mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, bearer(role))), 403, "FORBIDDEN");
        }
    }

    static Stream<String> refusedRoles() {
        return Stream.of("DRIVER", "TABLET", "PASSENGER");
    }

    // ---------------------------------------------------------------- liste, tri et pagination

    @Test
    void theListIsSortedByPlateAndLeavesRetiredVehiclesOut() throws Exception {
        asOperator(get(LIST))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.items[*].vehicle.plateNumber")
                        .value(contains("ZG-LIVE-A", "ZG-LIVE-B", "ZG-LIVE-C", "ZG-LIVE-D")))
                .andExpect(jsonPath("$.items[*].vehicle.fleetNumber").value(contains("T1", "T2", "T3", null)))
                .andExpect(jsonPath("$.items[*].availability")
                        .value(contains("ON_RIDE", "AVAILABLE", "OFF_DUTY", "OFF_DUTY")))
                .andExpect(jsonPath("$.items[*].silent").value(contains(false, false, false, false)))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
    }

    @Test
    void pagesFollowEachOtherWithTheCursor() throws Exception {
        String first = asOperator(get(LIST).param("limit", "3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].vehicle.plateNumber")
                        .value(contains("ZG-LIVE-A", "ZG-LIVE-B", "ZG-LIVE-C")))
                .andExpect(jsonPath("$.nextCursor").value(notNullValue()))
                .andReturn().getResponse().getContentAsString();
        String cursor = JsonPath.read(first, "$.nextCursor");

        asOperator(get(LIST).param("limit", "3").param("cursor", cursor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].vehicle.plateNumber").value("ZG-LIVE-D"))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));

        String single = asOperator(get(LIST).param("limit", "1"))
                .andExpect(jsonPath("$.items[*].vehicle.plateNumber").value(contains("ZG-LIVE-A")))
                .andReturn().getResponse().getContentAsString();
        asOperator(get(LIST).param("limit", "1").param("cursor", (String) JsonPath.read(single, "$.nextCursor")))
                .andExpect(jsonPath("$.items[*].vehicle.plateNumber").value(contains("ZG-LIVE-B")));
    }

    @Test
    void invalidPaginationParametersAreRefused() throws Exception {
        expectProblem(asOperator(get(LIST).param("limit", "0")), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("limit"));
        expectProblem(asOperator(get(LIST).param("limit", "101")), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("limit"));
        expectProblem(asOperator(get(LIST).param("limit", "dix")), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("limit"));
        expectProblem(asOperator(get(LIST).param("cursor", "pas-un-curseur")), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("cursor"));
    }

    // ---------------------------------------------------------------- état d'un véhicule

    @Test
    void aVehicleOnShiftWithARideInProgressShowsItsDriverRideAndLastOnDutyPosition() throws Exception {
        String body = asOperator(get(one(V_A)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.vehicle.id").value(V_A.toString()))
                .andExpect(jsonPath("$.vehicle.plateNumber").value("ZG-LIVE-A"))
                .andExpect(jsonPath("$.vehicle.fleetNumber").value("T1"))
                .andExpect(jsonPath("$.driver.id").value(AWA.toString()))
                .andExpect(jsonPath("$.driver.firstName").value("Awa"))
                .andExpect(jsonPath("$.driver.lastName").value("Diop"))
                .andExpect(jsonPath("$.shiftId").value(shiftA.toString()))
                .andExpect(jsonPath("$.availability").value("ON_RIDE"))
                .andExpect(jsonPath("$.currentRideId").value(rideA.toString()))
                // Dernière position EN SERVICE : la position hors service, plus récente, n'en sort pas.
                .andExpect(jsonPath("$.lastPosition.recordedAt").value(now.minusSeconds(60).toString()))
                .andExpect(jsonPath("$.lastPosition.source").value("TABLET"))
                .andExpect(jsonPath("$.lastPosition.speedMetersPerSecond").value(4.5))
                .andExpect(jsonPath("$.lastPosition.headingDegrees").value(90.0))
                .andExpect(jsonPath("$.lastPosition.accuracyMeters").value(8.0))
                .andExpect(jsonPath("$.receivedAt").value(now.minusSeconds(55).toString()))
                .andExpect(jsonPath("$.silent").value(false))
                .andReturn().getResponse().getContentAsString();

        assertThat(((Number) JsonPath.read(body, "$.lastPosition.point.lat")).doubleValue())
                .isCloseTo(LAT, offset(1e-9));
        assertThat(((Number) JsonPath.read(body, "$.lastPosition.point.lng")).doubleValue())
                .isCloseTo(LNG, offset(1e-9));
        assertThat(body).doesNotContain("9876543", "8765432");
    }

    /** Ni la note du chauffeur (L1-RID-04, ADR 0033), ni son numéro, ni aucun champ hors du contrat. */
    @Test
    void theDriverRatingAndPhoneNumberAreNeverReturned() throws Exception {
        for (String path : List.of(LIST, one(V_A))) {
            for (String role : READERS) {
                String body = mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, bearer(role)))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString();
                assertThat(body).as("%s en %s", path, role)
                        .doesNotContain("averageRating", "Rating", "contactPhoneNumber", "phoneNumber",
                                AWA_PHONE, BINTA_PHONE, "770001234", "770005678", "employeeNumber");
            }
        }
        String body = asFleetManager(get(one(V_A))).andReturn().getResponse().getContentAsString();
        Object driver = JsonPath.read(body, "$.driver");
        assertThat(driver).asInstanceOf(InstanceOfAssertFactories.MAP)
                .containsOnlyKeys("id", "firstName", "lastName");
        Object root = JsonPath.read(body, "$");
        assertThat(root).asInstanceOf(InstanceOfAssertFactories.MAP)
                .containsOnlyKeys("vehicle", "driver", "shiftId", "availability", "currentRideId", "lastPosition",
                        "receivedAt", "silent");
    }

    @Test
    void offDutyPositionsAreIgnored() throws Exception {
        String body = asOperator(get(one(V_B)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.driver.firstName").value("Binta"))
                .andExpect(jsonPath("$.shiftId").value(shiftB.toString()))
                .andExpect(jsonPath("$.availability").value("AVAILABLE"))
                .andExpect(jsonPath("$.currentRideId").value(nullValue()))
                .andExpect(jsonPath("$.lastPosition").value(nullValue()))
                .andExpect(jsonPath("$.receivedAt").value(nullValue()))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("9876543", "8765432");
    }

    @Test
    void aVehicleOffDutyKeepsItsLastOnDutyPositionWithoutDriverOrShift() throws Exception {
        String body = asOperator(get(one(V_C)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.driver").value(nullValue()))
                .andExpect(jsonPath("$.shiftId").value(nullValue()))
                .andExpect(jsonPath("$.availability").value("OFF_DUTY"))
                .andExpect(jsonPath("$.currentRideId").value(nullValue()))
                .andExpect(jsonPath("$.lastPosition.recordedAt").value(now.minusSeconds(6000).toString()))
                .andExpect(jsonPath("$.receivedAt").value(now.minusSeconds(5990).toString()))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("9876543", "8765432");
    }

    @Test
    void aVehicleWithoutPositionNorShift() throws Exception {
        asOperator(get(one(V_D)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.vehicle.plateNumber").value("ZG-LIVE-D"))
                .andExpect(jsonPath("$.vehicle.fleetNumber").value(nullValue()))
                .andExpect(jsonPath("$.driver").value(nullValue()))
                .andExpect(jsonPath("$.shiftId").value(nullValue()))
                .andExpect(jsonPath("$.availability").value("OFF_DUTY"))
                .andExpect(jsonPath("$.currentRideId").value(nullValue()))
                .andExpect(jsonPath("$.lastPosition").value(nullValue()))
                .andExpect(jsonPath("$.receivedAt").value(nullValue()))
                .andExpect(jsonPath("$.silent").value(false));
    }

    /** Chauffeur absent de l'annuaire des comptes : {@code DriverSummary.firstName} est requis, le chauffeur est nul. */
    @Test
    void aDriverUnknownToTheDirectoryIsNullButTheShiftIsShown() throws Exception {
        UUID unknown = UUID.randomUUID();
        UUID shift = insertShift(unknown, V_D, now.minusSeconds(60), null);

        asOperator(get(one(V_D)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.driver").value(nullValue()))
                .andExpect(jsonPath("$.shiftId").value(shift.toString()))
                .andExpect(jsonPath("$.availability").value("AVAILABLE"));
    }

    /** Un véhicule retiré n'est pas listé, mais reste lisible : il n'est pas inconnu. */
    @Test
    void aRetiredVehicleIsReadableOnItsOwn() throws Exception {
        asOperator(get(one(V_R)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.vehicle.plateNumber").value("ZG-LIVE-0"))
                .andExpect(jsonPath("$.availability").value("OFF_DUTY"));
    }

    @Test
    void anUnknownVehicleIsNotFound() throws Exception {
        expectProblem(asOperator(get(one(UUID.randomUUID()))), 404, "RESOURCE_NOT_FOUND")
                .andExpect(jsonPath("$.errors").doesNotExist());
        expectProblem(asOperator(get("/api/v1/tracking/vehicles/pas-un-uuid/positions/latest")), 404,
                "RESOURCE_NOT_FOUND");
    }

    @Test
    void noCoordinateNameNorPhoneNumberIsLogged(CapturedOutput output) throws Exception {
        asOperator(get(LIST)).andExpect(status().isOk());
        asOperator(get(one(V_A))).andExpect(status().isOk());

        assertThat(output.getAll())
                .doesNotContain("5678901", "2345678", "9876543", "8765432", "Diop", "Sané", "770001234", "770005678");
    }

    // ---------------------------------------------------------------- outils

    private static String bearer(String role) {
        return TestTokens.tokenFor(role).subject(UUID.randomUUID().toString()).bearer();
    }

    private ResultActions asOperator(
            MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer("OPERATOR")));
    }

    private ResultActions asFleetManager(
            MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer("FLEET_MANAGER")));
    }

    private static ResultActions expectProblem(ResultActions actions, int status, String code) throws Exception {
        return actions.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.type").value(
                        "https://fidju.sn/problems/" + code.toLowerCase(Locale.ROOT).replace('_', '-')))
                .andExpect(jsonPath("$.title").value(notNullValue()));
    }

    private void insertVehicle(UUID id, String plate, String status, String fleetNumber) {
        jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, fleet_number, model, seat_capacity, odometer_km,"
                + " status, created_at) VALUES (?, ?, ?, 'Bajaj RE', 3, 0, ?, now())", id, plate, fleetNumber, status);
    }

    private void insertDriver(UUID id, String firstName, String lastName, String phone) {
        Timestamp at = Timestamp.from(Instant.now().minus(1, ChronoUnit.DAYS));
        jdbc.update("INSERT INTO fidju.users (id, phone_number, first_name, last_name, roles, enabled, created_at,"
                        + " created_by_id, updated_at, updated_by_id)"
                        + " VALUES (?, ?, ?, ?, ARRAY['DRIVER']::varchar(20)[], true, ?, ?, ?, ?)",
                id, phone, firstName, lastName, at, id, at, id);
    }

    /** Service inséré directement, pour fixer ses heures ; fermé si {@code endedAt} est donné. */
    private UUID insertShift(UUID driver, UUID vehicle, Instant startedAt, Instant endedAt) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km, ended_at,"
                        + " end_odometer_km, closed_by_role)"
                        + " VALUES (?, ?, ?, ?, ?::timestamptz, 0, ?::timestamptz, ?, ?)",
                id,
                driver,
                vehicle,
                endedAt == null ? "OPEN" : "CLOSED",
                startedAt.toString(),
                endedAt == null ? null : endedAt.toString(),
                endedAt == null ? null : 10L,
                endedAt == null ? null : "DRIVER");
        return id;
    }

    /** Course hélée en cours du chauffeur ({@code EN_COURSE}), au tarif en vigueur. */
    private UUID insertRideInProgress(UUID driver, UUID vehicle, UUID shift) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, fare_id, announced_price_xof, discount_xof, amount_due_xof, payment_method,"
                        + " created_at, started_at) VALUES (?, 'HELEE', 'EN_COURSE', 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography, ?, 500, 0, 500, 'CASH',"
                        + " ?::timestamptz, ?::timestamptz)",
                id,
                driver,
                vehicle,
                shift,
                fare,
                now.minusSeconds(300).toString(),
                now.minusSeconds(300).toString());
        return id;
    }

    /** Position insérée directement ; en service si {@code shiftId} est donné, hors service sinon. */
    private void insertPosition(
            UUID vehicle, Instant recordedAt, Instant receivedAt, double lat, double lng, UUID shiftId) {
        jdbc.update(
                "INSERT INTO fidju.vehicle_positions (vehicle_id, source, recorded_at, received_at, point, speed_mps,"
                        + " heading_degrees, accuracy_meters, on_duty, shift_id) VALUES (?, 'TABLET', ?::timestamptz,"
                        + " ?::timestamptz, ST_SetSRID(ST_MakePoint(?, ?), 4326)::geography, 4.5, 90.0, 8.0, ?, ?)",
                vehicle,
                recordedAt.toString(),
                receivedAt.toString(),
                lng,
                lat,
                shiftId != null,
                shiftId);
    }
}
