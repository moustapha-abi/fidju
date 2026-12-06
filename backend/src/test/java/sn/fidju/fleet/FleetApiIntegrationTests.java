package sn.fidju.fleet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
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
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Routes du module Flotte (L1-FLT-01, partie 3) de bout en bout dans le cœur : jetons signés localement et contrôles
 * réels de la sécurité, contrôleurs, service et vraie base PostgreSQL (Testcontainers). Chaque test part de tables
 * vides.
 *
 * <p>IMEI et numéros de SIM fictifs.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class FleetApiIntegrationTests {

    private static final String VEHICLES = "/api/v1/vehicles";
    private static final String TABLETS = "/api/v1/tablets";
    private static final String PROBLEMS = "https://fidju.sn/problems/";
    private static final String SPRING_WEB = "org.springframework.web";
    private static final String UUID_V7 = "[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[0-9a-f]{4}-[0-9a-f]{12}";

    private static final String IMEI = "356938035643801";
    private static final String OTHER_IMEI = "356938035643802";
    private static final String THIRD_IMEI = "356938035643803";
    private static final String SIM = "779990001";
    private static final String NEW_SIM = "779990002";

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");
    private static final Set<String> VEHICLE_READERS = Set.of("OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN");
    private static final Set<String> TABLET_READERS = Set.of("FLEET_MANAGER", "SUPPORT", "ADMIN");
    private static final Set<String> WRITERS = Set.of("FLEET_MANAGER", "ADMIN");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private SwitchableShiftGuard shiftGuard;

    @Autowired
    private LoggingSystem loggingSystem;

    @BeforeEach
    void emptyTables() {
        // Les services (module driver) et les plans d'entretien référencent les véhicules
        // (shifts_vehicle_fk, maintenance_plans_vehicle_fk) : supprimés d'abord.
        // Les créneaux planifiés (V12) référencent les véhicules et les services : supprimés d'abord.
        jdbc.update("DELETE FROM fidju.planned_shift_changes");
        jdbc.update("DELETE FROM fidju.planned_shifts");
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
    }

    @AfterEach
    void closeShifts() {
        shiftGuard.vehiclesInShift.clear();
        // Chaque véhicule créé par l'API a son relevé initial (issue #123) : il ne doit pas rester après la classe, il
        // bloquerait la suppression des véhicules des autres classes de test (odometer_readings_vehicle_fk).
        emptyTables();
    }

    // ---------------------------------------------------------------- rôles (x-roles du contrat)

    /** Une route du contrat, appelée avec un corps valide pour que seul le rôle décide du refus. */
    record Route(String operation, HttpMethod method, String path, String body, Set<String> allowed) {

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
        String vehicleId = UUID.randomUUID().toString();
        String tabletId = UUID.randomUUID().toString();
        return List.of(
                new Route("listVehicles", HttpMethod.GET, VEHICLES, null, VEHICLE_READERS),
                new Route("createVehicle", HttpMethod.POST, VEHICLES, vehicleJson("ZG-001"), WRITERS),
                new Route("getVehicle", HttpMethod.GET, VEHICLES + "/" + vehicleId, null, VEHICLE_READERS),
                new Route("updateVehicle", HttpMethod.PATCH, VEHICLES + "/" + vehicleId, "{\"model\":\"TVS King\"}",
                        WRITERS),
                new Route("listTablets", HttpMethod.GET, TABLETS, null, TABLET_READERS),
                new Route("createTablet", HttpMethod.POST, TABLETS, tabletJson(IMEI), WRITERS),
                new Route("getTablet", HttpMethod.GET, TABLETS + "/" + tabletId, null, TABLET_READERS),
                new Route("updateTablet", HttpMethod.PATCH, TABLETS + "/" + tabletId, "{\"model\":\"Galaxy Tab A9+\"}",
                        WRITERS),
                new Route("assignTabletToVehicle", HttpMethod.PUT, TABLETS + "/" + tabletId + "/vehicle",
                        "{\"vehicleId\":\"" + vehicleId + "\"}", WRITERS),
                new Route("unassignTabletFromVehicle", HttpMethod.DELETE, TABLETS + "/" + tabletId + "/vehicle", null,
                        WRITERS),
                new Route("revokeTablet", HttpMethod.POST, TABLETS + "/" + tabletId + "/revoke", null, WRITERS));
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
    }

    @ParameterizedTest(name = "{0} en {1}")
    @MethodSource("routesAndRoles")
    void everyRouteAcceptsExactlyTheRolesOfTheContract(Route route, String role) throws Exception {
        // Tablette des jetons DRIVER et TABLET posée ici seulement : les autres tests comptent les tablettes.
        TestTablets.ensureRoleTablet(jdbc);
        var response = mvc.perform(route.toRequest().header(HttpHeaders.AUTHORIZATION, bearer(role)))
                .andReturn()
                .getResponse();

        if (route.allowed().contains(role)) {
            assertThat(response.getStatus()).as("%s en %s", route, role).isNotIn(401, 403);
        } else {
            assertThat(response.getStatus()).as("%s en %s", route, role).isEqualTo(403);
            assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("FORBIDDEN");
        }
    }

    // ---------------------------------------------------------------- véhicules

    @Test
    void aVehicleHasAPlateAModelACapacityAndAStatus() throws Exception {
        String body = """
                {"plateNumber":"ZG-001","fleetNumber":"T1","model":"Bajaj RE","seatCapacity":3,"odometerKm":1200}""";
        String created = as("FLEET_MANAGER", post(VEHICLES).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.id").value(matchesPattern(UUID_V7)))
                .andExpect(jsonPath("$.plateNumber").value("ZG-001"))
                .andExpect(jsonPath("$.fleetNumber").value("T1"))
                .andExpect(jsonPath("$.model").value("Bajaj RE"))
                .andExpect(jsonPath("$.seatCapacity").value(3))
                .andExpect(jsonPath("$.odometerKm").value(1200))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.tabletId").value(nullValue()))
                .andExpect(jsonPath("$.createdAt").value(matchesPattern("\\d{4}-\\d{2}-\\d{2}T[0-9:.]+Z")))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String id = JsonPath.read(created, "$.id");

        for (String reader : VEHICLE_READERS) {
            as(reader, get(VEHICLES + "/" + id))
                    .andExpect(status().isOk())
                    .andExpect(content().json(created, true));
        }
    }

    @Test
    void aVehicleCanBeCreatedWithAStatusAndWithoutFleetNumber() throws Exception {
        String body = """
                {"plateNumber":"ZG-002","model":"Bajaj RE","seatCapacity":3,"odometerKm":0,"status":"MAINTENANCE"}""";
        as("ADMIN", post(VEHICLES).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("MAINTENANCE"))
                .andExpect(jsonPath("$.fleetNumber").value(nullValue()));
    }

    @ParameterizedTest(name = "{1} : {0}")
    @CsvSource(delimiter = '|', textBlock = """
            {"model":"Bajaj RE","seatCapacity":3,"odometerKm":0}                                       | plateNumber
            {"plateNumber":"   ","model":"Bajaj RE","seatCapacity":3,"odometerKm":0}                   | plateNumber
            {"plateNumber":"ZG-001-ZG-001-ZG-001-","model":"Bajaj RE","seatCapacity":3,"odometerKm":0} | plateNumber
            {"plateNumber":"ZG-001","fleetNumber":"T1234567890","model":"M","seatCapacity":3,"odometerKm":0} | fleetNumber
            {"plateNumber":"ZG-001","seatCapacity":3,"odometerKm":0}                                   | model
            {"plateNumber":"ZG-001","model":"Bajaj RE","odometerKm":0}                                 | seatCapacity
            {"plateNumber":"ZG-001","model":"Bajaj RE","seatCapacity":0,"odometerKm":0}                | seatCapacity
            {"plateNumber":"ZG-001","model":"Bajaj RE","seatCapacity":2.5,"odometerKm":0}              | seatCapacity
            {"plateNumber":"ZG-001","model":"Bajaj RE","seatCapacity":"trois","odometerKm":0}          | seatCapacity
            {"plateNumber":"ZG-001","model":"Bajaj RE","seatCapacity":3}                               | odometerKm
            {"plateNumber":"ZG-001","model":"Bajaj RE","seatCapacity":3,"odometerKm":-1}               | odometerKm
            {"plateNumber":"ZG-001","model":"Bajaj RE","seatCapacity":3,"odometerKm":0,"status":"EN_PANNE"} | status
            {"plateNumber":"ZG\\u0000001","model":"Bajaj RE","seatCapacity":3,"odometerKm":0}          | plateNumber
            {"plateNumber":"ZG-001\\n","model":"Bajaj RE","seatCapacity":3,"odometerKm":0}             | plateNumber
            {"plateNumber":"ZG-001","model":"Bajaj\\nRE","seatCapacity":3,"odometerKm":0}              | model
            """)
    void invalidVehicleIsRefusedWithTheFieldInError(String body, String field) throws Exception {
        expectValidationError(as("FLEET_MANAGER", post(VEHICLES).contentType(MediaType.APPLICATION_JSON).content(body)),
                field);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.vehicles", Integer.class)).isZero();
    }

    @Test
    void aPlateIsRegisteredOnlyOnceWhateverItsCase() throws Exception {
        createVehicle("ZG-001");

        expectProblem(as("FLEET_MANAGER", post(VEHICLES).contentType(MediaType.APPLICATION_JSON)
                        .content(vehicleJson("zg-001"))),
                409, "VEHICLE_PLATE_ALREADY_EXISTS");
    }

    @Test
    void unknownVehicleIsNotFound() throws Exception {
        String unknown = UUID.randomUUID().toString();

        expectProblem(as("OPERATOR", get(VEHICLES + "/" + unknown)), 404, "RESOURCE_NOT_FOUND");
        expectProblem(as("OPERATOR", get(VEHICLES + "/pas-un-uuid")), 404, "RESOURCE_NOT_FOUND");
        expectProblem(as("FLEET_MANAGER", patch(VEHICLES + "/" + unknown).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"model\":\"TVS King\"}")),
                404, "RESOURCE_NOT_FOUND");
    }

    @Test
    void vehicleUpdateChangesOnlyThePresentFields() throws Exception {
        String id = createVehicle("ZG-001");

        as("FLEET_MANAGER", patch(VEHICLES + "/" + id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"model\":\"TVS King\",\"status\":\"MAINTENANCE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.plateNumber").value("ZG-001"))
                .andExpect(jsonPath("$.fleetNumber").value("T1"))
                .andExpect(jsonPath("$.model").value("TVS King"))
                .andExpect(jsonPath("$.seatCapacity").value(3))
                .andExpect(jsonPath("$.odometerKm").value(1200))
                .andExpect(jsonPath("$.status").value("MAINTENANCE"));

        as("ADMIN", patch(VEHICLES + "/" + id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fleetNumber\":null,\"status\":\"ACTIVE\",\"seatCapacity\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fleetNumber").value(nullValue()))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.seatCapacity").value(2))
                .andExpect(jsonPath("$.model").value("TVS King"));
    }

    @Test
    void invalidVehicleUpdateIsRefused() throws Exception {
        String id = createVehicle("ZG-001");
        createVehicle("ZG-002");

        expectProblem(patchJson(VEHICLES + "/" + id, "{}"), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors").doesNotExist());
        // Le kilométrage ne se modifie pas ici (relevés de L1-FLT-02) : le corps n'a aucun champ de VehicleUpdate.
        expectProblem(patchJson(VEHICLES + "/" + id, "{\"odometerKm\":5000}"), 400, "VALIDATION_ERROR");
        expectValidationError(patchJson(VEHICLES + "/" + id, "{\"plateNumber\":null}"), "plateNumber");
        expectValidationError(patchJson(VEHICLES + "/" + id, "{\"model\":null}"), "model");
        expectValidationError(patchJson(VEHICLES + "/" + id, "{\"status\":null}"), "status");
        expectValidationError(patchJson(VEHICLES + "/" + id, "{\"seatCapacity\":0}"), "seatCapacity");
        expectProblem(patchJson(VEHICLES + "/" + id, "{\"plateNumber\":\"zg-002\"}"), 409,
                "VEHICLE_PLATE_ALREADY_EXISTS");

        as("FLEET_MANAGER", get(VEHICLES + "/" + id))
                .andExpect(jsonPath("$.plateNumber").value("ZG-001"))
                .andExpect(jsonPath("$.odometerKm").value(1200));
    }

    @Test
    void aVehicleInShiftCannotLeaveService() throws Exception {
        String id = createVehicle("ZG-001");
        shiftGuard.vehiclesInShift.add(UUID.fromString(id));

        expectProblem(patchJson(VEHICLES + "/" + id, "{\"status\":\"MAINTENANCE\"}"), 409, "VEHICLE_IN_SHIFT");
        expectProblem(patchJson(VEHICLES + "/" + id, "{\"status\":\"RETIRED\"}"), 409, "VEHICLE_IN_SHIFT");
        patchJson(VEHICLES + "/" + id, "{\"model\":\"TVS King\"}").andExpect(status().isOk());
    }

    @Test
    void vehicleListIsSortedByPlateFilteredByStatusAndPaginated() throws Exception {
        createVehicle("ZG-003");
        createVehicle("ZG-001");
        String retired = createVehicle("ZG-002");
        patchJson(VEHICLES + "/" + retired, "{\"status\":\"RETIRED\"}").andExpect(status().isOk());

        as("OPERATOR", get(VEHICLES))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].plateNumber").value(contains("ZG-001", "ZG-002", "ZG-003")))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));

        String firstPage = as("SUPPORT", get(VEHICLES).param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].plateNumber").value(contains("ZG-001", "ZG-002")))
                .andExpect(jsonPath("$.nextCursor").value(notNullValue()))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String cursor = JsonPath.read(firstPage, "$.nextCursor");
        as("SUPPORT", get(VEHICLES).param("limit", "2").param("cursor", cursor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].plateNumber").value(contains("ZG-003")))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));

        as("ADMIN", get(VEHICLES).param("status", "ACTIVE"))
                .andExpect(jsonPath("$.items[*].plateNumber").value(contains("ZG-001", "ZG-003")));
        as("ADMIN", get(VEHICLES).param("status", "MAINTENANCE"))
                .andExpect(jsonPath("$.items").value(empty()));
    }

    @Test
    void invalidListParametersAreRefused() throws Exception {
        expectValidationError(as("ADMIN", get(VEHICLES).param("limit", "0")), "limit");
        expectValidationError(as("ADMIN", get(VEHICLES).param("limit", "101")), "limit");
        expectValidationError(as("ADMIN", get(VEHICLES).param("limit", "dix")), "limit");
        expectValidationError(as("ADMIN", get(VEHICLES).param("cursor", "pas un curseur !")), "cursor");
        expectValidationError(as("ADMIN", get(VEHICLES).param("status", "EN_PANNE")), "status");
        expectValidationError(as("ADMIN", get(TABLETS).param("associated", "peut-etre")), "associated");
        String vehicleCursor = FleetCursor.vehicle("ZG-001", UUID.randomUUID());
        expectValidationError(as("ADMIN", get(TABLETS).param("cursor", vehicleCursor)), "cursor");
    }

    // ---------------------------------------------------------------- tablettes

    @Test
    void aTabletHasAnImeiASimNumberAndAnAssociatedVehicle() throws Exception {
        String created = as("FLEET_MANAGER", post(TABLETS).contentType(MediaType.APPLICATION_JSON)
                        .content(tabletJson(IMEI)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(notNullValue()))
                .andExpect(jsonPath("$.imei").value(IMEI))
                .andExpect(jsonPath("$.model").value("Galaxy Tab A9"))
                .andExpect(jsonPath("$.simNumber").value(SIM))
                .andExpect(jsonPath("$.appVersion").value("1.0.0"))
                .andExpect(jsonPath("$.vehicleId").value(nullValue()))
                .andExpect(jsonPath("$.associatedAt").value(nullValue()))
                .andExpect(jsonPath("$.createdAt").value(matchesPattern("\\d{4}-\\d{2}-\\d{2}T[0-9:.]+Z")))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String tabletId = JsonPath.read(created, "$.id");
        String vehicleId = createVehicle("ZG-001");

        assign(tabletId, vehicleId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.vehicleId").value(vehicleId))
                .andExpect(jsonPath("$.associatedAt").value(matchesPattern("\\d{4}-\\d{2}-\\d{2}T[0-9:.]+Z")))
                .andExpect(jsonPath("$.imei").value(IMEI));

        for (String reader : TABLET_READERS) {
            as(reader, get(TABLETS + "/" + tabletId))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.vehicleId").value(vehicleId))
                    .andExpect(jsonPath("$.simNumber").value(SIM));
        }
        as("OPERATOR", get(VEHICLES + "/" + vehicleId)).andExpect(jsonPath("$.tabletId").value(tabletId));
    }

    @Test
    void aTabletIsAssociatedWithOnlyOneVehicleAtATime() throws Exception {
        String tablet = createTablet(IMEI);
        String otherTablet = createTablet(OTHER_IMEI);
        String vehicleA = createVehicle("ZG-001");
        String vehicleB = createVehicle("ZG-002");

        String associatedAt = JsonPath.read(
                assign(tablet, vehicleA).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(),
                "$.associatedAt");

        // Associer au véhicule déjà associé est sans effet.
        assign(tablet, vehicleA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.vehicleId").value(vehicleA))
                .andExpect(jsonPath("$.associatedAt").value(associatedAt));

        // Déjà associée à un autre véhicule : la dissocier d'abord.
        expectProblem(assign(tablet, vehicleB), 409, "TABLET_ALREADY_ASSOCIATED");
        // Le véhicule A porte déjà une tablette.
        expectProblem(assign(otherTablet, vehicleA), 409, "TABLET_ALREADY_ASSOCIATED");

        as("ADMIN", get(TABLETS + "/" + tablet)).andExpect(jsonPath("$.vehicleId").value(vehicleA));
        as("ADMIN", get(VEHICLES + "/" + vehicleB)).andExpect(jsonPath("$.tabletId").value(nullValue()));
        as("ADMIN", get(TABLETS + "/" + otherTablet)).andExpect(jsonPath("$.vehicleId").value(nullValue()));

        as("FLEET_MANAGER", delete(TABLETS + "/" + tablet + "/vehicle"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.vehicleId").value(nullValue()))
                .andExpect(jsonPath("$.associatedAt").value(nullValue()));
        assign(tablet, vehicleB).andExpect(status().isOk()).andExpect(jsonPath("$.vehicleId").value(vehicleB));
        assign(otherTablet, vehicleA).andExpect(status().isOk());

        // Dissocier une tablette libre est sans effet.
        as("ADMIN", delete(TABLETS + "/" + otherTablet + "/vehicle")).andExpect(status().isOk());
        as("ADMIN", delete(TABLETS + "/" + otherTablet + "/vehicle"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.vehicleId").value(nullValue()));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.tablets WHERE vehicle_id IS NOT NULL", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void assignmentRequestsAreChecked() throws Exception {
        String tablet = createTablet(IMEI);
        String unknown = UUID.randomUUID().toString();

        expectValidationError(as("ADMIN", put(TABLETS + "/" + tablet + "/vehicle")
                        .contentType(MediaType.APPLICATION_JSON).content("{}")),
                "vehicleId");
        expectValidationError(as("ADMIN", put(TABLETS + "/" + tablet + "/vehicle")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"vehicleId\":\"pas-un-uuid\"}")),
                "vehicleId");
        expectProblem(assign(tablet, unknown), 404, "RESOURCE_NOT_FOUND");
        expectProblem(assign(unknown, createVehicle("ZG-001")), 404, "RESOURCE_NOT_FOUND");
        expectProblem(as("ADMIN", delete(TABLETS + "/" + unknown + "/vehicle")), 404, "RESOURCE_NOT_FOUND");
    }

    @Test
    void associationCannotChangeDuringAShift() throws Exception {
        String tablet = createTablet(IMEI);
        String freeTablet = createTablet(OTHER_IMEI);
        String vehicleA = createVehicle("ZG-001");
        String vehicleB = createVehicle("ZG-002");
        assign(tablet, vehicleA).andExpect(status().isOk());
        shiftGuard.vehiclesInShift.add(UUID.fromString(vehicleA));
        shiftGuard.vehiclesInShift.add(UUID.fromString(vehicleB));

        expectProblem(as("FLEET_MANAGER", delete(TABLETS + "/" + tablet + "/vehicle")), 409, "VEHICLE_IN_SHIFT");
        expectProblem(assign(freeTablet, vehicleB), 409, "VEHICLE_IN_SHIFT");
        as("ADMIN", get(TABLETS + "/" + tablet)).andExpect(jsonPath("$.vehicleId").value(vehicleA));
    }

    @ParameterizedTest(name = "{1} : {0}")
    @CsvSource(delimiter = '|', textBlock = """
            {"model":"Galaxy Tab A9","simNumber":"779990001"}                                  | imei
            {"imei":"35693803564380","model":"Galaxy Tab A9","simNumber":"779990001"}          | imei
            {"imei":"35693803564380A","model":"Galaxy Tab A9","simNumber":"779990001"}         | imei
            {"imei":"356938035643801","simNumber":"779990001"}                                 | model
            {"imei":"356938035643801","model":"Galaxy Tab A9"}                                 | simNumber
            {"imei":"356938035643801","model":"Galaxy Tab A9","simNumber":"779990001779990001779"} | simNumber
            {"imei":"356938035643801","model":"Galaxy Tab A9","simNumber":"779990001","appVersion":"1.0.0-1.0.0-1.0.0-1.0.0-1.0.0-1"} | appVersion
            {"imei":"356938035643801","model":"Galaxy Tab A9","simNumber":"77999\\u00000001"}          | simNumber
            {"imei":"356938035643801","model":"Galaxy Tab A9","simNumber":"779990001\\n"}              | simNumber
            {"imei":"356938035643801\\n","model":"Galaxy Tab A9","simNumber":"779990001"}              | imei
            """)
    void invalidTabletIsRefusedWithTheFieldInError(String body, String field) throws Exception {
        expectValidationError(as("ADMIN", post(TABLETS).contentType(MediaType.APPLICATION_JSON).content(body)), field);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.tablets", Integer.class)).isZero();
    }

    @Test
    void anImeiIsRegisteredOnlyOnce() throws Exception {
        createTablet(IMEI);

        expectProblem(as("FLEET_MANAGER", post(TABLETS).contentType(MediaType.APPLICATION_JSON)
                        .content(tabletJson(IMEI))),
                409, "TABLET_IMEI_ALREADY_EXISTS");
    }

    /** {@code revokedAt} (contrat 3.2.0, ADR 0040, point 9) : lu sur la fiche, jamais modifié par {@code TabletUpdate}. */
    @Test
    void theRevocationIsReadOnTheTabletAndNeverChangedByAnUpdate() throws Exception {
        String tablet = createTablet(IMEI);
        as("SUPPORT", get(TABLETS + "/" + tablet))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("\"revokedAt\":null")));

        as("FLEET_MANAGER", patch(TABLETS + "/" + tablet).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"model\":\"Galaxy Tab A9+\",\"revokedAt\":\"2026-11-01T10:00:00Z\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revokedAt").value(nullValue()));
        assertThat(jdbc.queryForObject(
                        "SELECT revoked_at IS NULL FROM fidju.tablets WHERE id = ?::uuid", Boolean.class, tablet))
                .isTrue();

        // Révocation posée en base à une date choisie : lue telle quelle, jamais réécrite par une modification.
        jdbc.update("UPDATE fidju.tablets SET revoked_at = '2026-11-02T08:30:00Z' WHERE id = ?::uuid", tablet);
        as("FLEET_MANAGER", get(TABLETS + "/" + tablet))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revokedAt").value("2026-11-02T08:30:00Z"));
        as("FLEET_MANAGER", patch(TABLETS + "/" + tablet).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"appVersion\":\"1.2.0\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revokedAt").value("2026-11-02T08:30:00Z"));
    }

    // ---------------------------------------------------------------- révocation (revokeTablet, ADR 0040 point 9, ADR 0041)

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"FLEET_MANAGER", "ADMIN"})
    void revocationMarksTheTabletAndChangesNothingElse(String role) throws Exception {
        String vehicle = createVehicle("ZG-001");
        String tablet = createTablet(IMEI);
        assign(tablet, vehicle).andExpect(status().isOk());
        String before = as("ADMIN", get(TABLETS + "/" + tablet)).andReturn().getResponse().getContentAsString();
        // Service ouvert sur le véhicule : la révocation reste admise et ne le touche pas (ADR 0041, point 3).
        shiftGuard.vehiclesInShift.add(UUID.fromString(vehicle));

        java.time.Instant start = java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        String revoked = as(role, post(TABLETS + "/" + tablet + "/revoke")
                        .header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.id").value(tablet))
                .andExpect(jsonPath("$.vehicleId").value(vehicle))
                .andExpect(jsonPath("$.revokedAt").value(notNullValue()))
                .andReturn()
                .getResponse()
                .getContentAsString();

        java.time.Instant revokedAt = java.time.Instant.parse(JsonPath.read(revoked, "$.revokedAt"));
        assertThat(revokedAt).isBetween(start, java.time.Instant.now());
        for (String field : List.of("$.imei", "$.model", "$.simNumber", "$.appVersion", "$.vehicleId",
                "$.associatedAt", "$.createdAt")) {
            assertThat((Object) JsonPath.read(revoked, field)).as(field).isEqualTo(JsonPath.read(before, field));
        }
        assertThat(jdbc.queryForObject("SELECT revoked_at FROM fidju.tablets WHERE id = ?::uuid",
                        java.sql.Timestamp.class, tablet).toInstant())
                .isEqualTo(revokedAt);
        as("SUPPORT", get(TABLETS + "/" + tablet))
                .andExpect(jsonPath("$.revokedAt").value(revokedAt.toString()));
        assertThat(shiftGuard.vehiclesInShift).contains(UUID.fromString(vehicle));
    }

    @Test
    void revokingTwiceKeepsTheDateOfTheFirstRevocation() throws Exception {
        String tablet = createTablet(IMEI);
        String first = JsonPath.read(as("FLEET_MANAGER", post(TABLETS + "/" + tablet + "/revoke"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$.revokedAt");

        Thread.sleep(5);
        as("ADMIN", post(TABLETS + "/" + tablet + "/revoke"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revokedAt").value(first));
    }

    @Test
    void concurrentRevocationsKeepASingleDate() throws Exception {
        String tablet = createTablet(IMEI);
        int calls = 6;
        var ready = new java.util.concurrent.CountDownLatch(calls);
        var executor = java.util.concurrent.Executors.newFixedThreadPool(calls);
        try {
            List<java.util.concurrent.Future<String>> results = new java.util.ArrayList<>();
            for (int i = 0; i < calls; i++) {
                results.add(executor.submit(() -> {
                    ready.countDown();
                    ready.await();
                    var response = as("FLEET_MANAGER", post(TABLETS + "/" + tablet + "/revoke"))
                            .andReturn().getResponse();
                    assertThat(response.getStatus()).isEqualTo(200);
                    return (String) JsonPath.read(response.getContentAsString(), "$.revokedAt");
                }));
            }
            Set<String> dates = new java.util.HashSet<>();
            for (var result : results) {
                dates.add(result.get(30, java.util.concurrent.TimeUnit.SECONDS));
            }
            assertThat(dates).hasSize(1);
            assertThat(jdbc.queryForObject("SELECT revoked_at FROM fidju.tablets WHERE id = ?::uuid",
                            java.sql.Timestamp.class, tablet).toInstant().toString())
                    .isEqualTo(dates.iterator().next());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void revokingAnUnknownTabletIsNotFound() throws Exception {
        expectProblem(as("FLEET_MANAGER", post(TABLETS + "/" + UUID.randomUUID() + "/revoke")), 404,
                "RESOURCE_NOT_FOUND");
        expectProblem(as("ADMIN", post(TABLETS + "/pas-un-uuid/revoke")), 404, "RESOURCE_NOT_FOUND");
        expectValidationError(as("ADMIN", post(TABLETS + "/" + createTablet(IMEI) + "/revoke")
                        .header("Idempotency-Key", "pas-un-uuid")),
                "Idempotency-Key");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.tablets WHERE revoked_at IS NOT NULL", Integer.class))
                .isZero();
    }

    /** Journal (contrat, {@code revokeTablet}) : auteur, heure, tablette ; aucune donnée du chauffeur ni de la fiche. */
    @Test
    void revocationIsLoggedWithTheAuthorTheTimeAndTheTabletOnly(CapturedOutput output) throws Exception {
        String sub = UUID.randomUUID().toString();
        String token = TestTokens.token("fidju-backoffice", "ADMIN").subject(sub).bearer();
        String vehicle = createVehicle("ZG-001");
        String tablet = createTablet(IMEI);
        assign(tablet, vehicle).andExpect(status().isOk());

        String revokedAt = JsonPath.read(mvc.perform(post(TABLETS + "/" + tablet + "/revoke")
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$.revokedAt");
        mvc.perform(post(TABLETS + "/" + tablet + "/revoke").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk());

        assertThat(output.getAll())
                .contains("Tablette " + tablet + " révoquée le " + revokedAt + " par le compte " + sub)
                .contains("Tablette " + tablet + " déjà révoquée le " + revokedAt + " : demande du compte " + sub
                        + " sans effet")
                .doesNotContain(IMEI)
                .doesNotContain(SIM);
    }

    @Test
    void aRevokedTabletCannotBeAssociatedButCanBeUnassigned() throws Exception {
        String vehicle = createVehicle("ZG-001");
        String other = createVehicle("ZG-002");
        String tablet = createTablet(IMEI);
        String free = createTablet(OTHER_IMEI);
        assign(tablet, vehicle).andExpect(status().isOk());
        as("FLEET_MANAGER", post(TABLETS + "/" + tablet + "/revoke")).andExpect(status().isOk());
        as("FLEET_MANAGER", post(TABLETS + "/" + free + "/revoke")).andExpect(status().isOk());

        // Quel que soit le véhicule, y compris le sien, et avant VEHICLE_IN_SHIFT et TABLET_ALREADY_ASSOCIATED.
        shiftGuard.vehiclesInShift.add(UUID.fromString(other));
        expectProblem(assign(tablet, vehicle), 409, "TABLET_REVOKED_NOT_ASSIGNABLE");
        expectProblem(assign(tablet, other), 409, "TABLET_REVOKED_NOT_ASSIGNABLE");
        expectProblem(assign(free, other), 409, "TABLET_REVOKED_NOT_ASSIGNABLE");
        // Véhicule inconnu : 409 avant le 404.
        expectProblem(assign(free, UUID.randomUUID().toString()), 409, "TABLET_REVOKED_NOT_ASSIGNABLE");
        shiftGuard.vehiclesInShift.clear();
        expectProblem(as("ADMIN", put(TABLETS + "/" + free + "/vehicle").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"vehicleId\":\"" + other + "\"}")),
                409, "TABLET_REVOKED_NOT_ASSIGNABLE");

        // Dissociation admise, pour poser la tablette de rechange (ADR 0041, point 4).
        as("ADMIN", delete(TABLETS + "/" + tablet + "/vehicle"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.vehicleId").value(nullValue()))
                .andExpect(jsonPath("$.revokedAt").value(notNullValue()));
        String spare = createTablet(THIRD_IMEI);
        assign(spare, vehicle).andExpect(status().isOk());
        expectProblem(assign(tablet, other), 409, "TABLET_REVOKED_NOT_ASSIGNABLE");
    }

    /**
     * Effet immédiat (ADR 0040, point 9) : les jetons {@code DRIVER} et {@code TABLET} déjà émis par le client de la
     * tablette, encore valides, sont refusés dès la requête qui suit la révocation par la route.
     */
    @Test
    void tokensOfTheTabletAreRefusedRightAfterTheRevocation() throws Exception {
        String vehicle = createVehicle("ZG-001");
        String tablet = createTablet(IMEI);
        assign(tablet, vehicle).andExpect(status().isOk());
        String driver = TestTokens.driverOn(UUID.fromString(tablet)).bearer();
        String account = TestTokens.tabletAccount(UUID.fromString(tablet)).bearer();
        String currentShift = "/api/v1/driver/shifts/current";

        int admitted = mvc.perform(get(currentShift).header(HttpHeaders.AUTHORIZATION, driver))
                .andReturn().getResponse().getStatus();
        assertThat(admitted).isNotIn(401, 403);
        // Compte de service : passe les contrôles d'entrée, refusé ensuite par le rôle de la route.
        expectForbidden(mvc.perform(get(currentShift).header(HttpHeaders.AUTHORIZATION, account)));

        as("FLEET_MANAGER", post(TABLETS + "/" + tablet + "/revoke")).andExpect(status().isOk());

        for (String token : List.of(driver, account)) {
            mvc.perform(get(currentShift).header(HttpHeaders.AUTHORIZATION, token))
                    .andExpect(status().isForbidden())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.code").value("TABLET_REVOKED"));
        }
        // Les jetons du back-office ne sont pas touchés.
        as("FLEET_MANAGER", get(TABLETS + "/" + tablet)).andExpect(status().isOk());
    }

    @Test
    void tabletUpdateChangesOnlyThePresentFieldsAndNeverTheImei() throws Exception {
        String tablet = createTablet(IMEI);

        as("FLEET_MANAGER", patch(TABLETS + "/" + tablet).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"simNumber\":\"" + NEW_SIM + "\",\"imei\":\"" + OTHER_IMEI + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.simNumber").value(NEW_SIM))
                .andExpect(jsonPath("$.imei").value(IMEI))
                .andExpect(jsonPath("$.model").value("Galaxy Tab A9"))
                .andExpect(jsonPath("$.appVersion").value("1.0.0"));
        as("ADMIN", patch(TABLETS + "/" + tablet).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"model\":\"Galaxy Tab A9+\",\"appVersion\":\"1.1.0\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.model").value("Galaxy Tab A9+"))
                .andExpect(jsonPath("$.appVersion").value("1.1.0"))
                .andExpect(jsonPath("$.simNumber").value(NEW_SIM));

        expectProblem(patchJson(TABLETS + "/" + tablet, "{}"), 400, "VALIDATION_ERROR");
        expectProblem(patchJson(TABLETS + "/" + tablet, "{\"imei\":\"" + OTHER_IMEI + "\"}"), 400, "VALIDATION_ERROR");
        expectValidationError(patchJson(TABLETS + "/" + tablet, "{\"simNumber\":null}"), "simNumber");
        expectValidationError(patchJson(TABLETS + "/" + tablet, "{\"model\":\"\"}"), "model");
        expectProblem(patchJson(TABLETS + "/" + UUID.randomUUID(), "{\"model\":\"Galaxy\"}"), 404,
                "RESOURCE_NOT_FOUND");
    }

    @Test
    void tabletListIsNewestFirstFilteredByAssociationAndPaginated() throws Exception {
        String first = createTablet(IMEI);
        String second = createTablet(OTHER_IMEI);
        String third = createTablet(THIRD_IMEI);
        assign(second, createVehicle("ZG-001")).andExpect(status().isOk());

        String firstPage = as("SUPPORT", get(TABLETS).param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id").value(contains(third, second)))
                .andExpect(jsonPath("$.nextCursor").value(notNullValue()))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String cursor = JsonPath.read(firstPage, "$.nextCursor");
        as("SUPPORT", get(TABLETS).param("limit", "2").param("cursor", cursor))
                .andExpect(jsonPath("$.items[*].id").value(contains(first)))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));

        as("FLEET_MANAGER", get(TABLETS).param("associated", "true"))
                .andExpect(jsonPath("$.items[*].id").value(contains(second)));
        as("FLEET_MANAGER", get(TABLETS).param("associated", "false"))
                .andExpect(jsonPath("$.items[*].id").value(contains(third, first)));
        as("ADMIN", get(TABLETS)).andExpect(jsonPath("$.items", hasSize(3)));
    }

    // ---------------------------------------------------------------- requêtes mal formées, idempotence, journaux

    @Test
    void unreadableBodyIsAValidationError() throws Exception {
        expectProblem(as("ADMIN", post(VEHICLES).contentType(MediaType.APPLICATION_JSON).content("{")), 400,
                "VALIDATION_ERROR");
        expectProblem(as("ADMIN", post(VEHICLES).contentType(MediaType.APPLICATION_JSON)), 400, "VALIDATION_ERROR");
        expectProblem(as("ADMIN", post(TABLETS).contentType(MediaType.TEXT_PLAIN).content("imei")), 400,
                "VALIDATION_ERROR");
    }

    @Test
    void idempotencyKeyMustBeAUuidWhenPresent() throws Exception {
        expectValidationError(as("ADMIN", post(VEHICLES).header("Idempotency-Key", "pas-un-uuid")
                        .contentType(MediaType.APPLICATION_JSON).content(vehicleJson("ZG-001"))),
                "Idempotency-Key");
        as("ADMIN", post(VEHICLES).header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(vehicleJson("ZG-001")))
                .andExpect(status().isCreated());
    }

    @Test
    void imeiAndSimNumberNeverAppearInLogsNorInErrors(CapturedOutput output) throws Exception {
        List<String> errorBodies = exerciseTabletScenario();

        assertThat(errorBodies).allSatisfy(body ->
                assertThat(body).doesNotContain(IMEI).doesNotContain(SIM).doesNotContain(NEW_SIM));
        assertThat(output.getAll()).doesNotContain(IMEI).doesNotContain(SIM).doesNotContain(NEW_SIM);
    }

    /**
     * Même scénario avec {@code org.springframework.web} en DEBUG (R66), niveau qui écrit les corps lus et écrits par
     * Spring MVC sous la forme de leur {@code toString()} : les corps de requête et la vue {@code Tablet} masquent
     * l'IMEI et le numéro de SIM.
     */
    @Test
    void imeiAndSimNumberStayOutOfSpringWebDebugLogs(CapturedOutput output) throws Exception {
        loggingSystem.setLogLevel(SPRING_WEB, LogLevel.DEBUG);
        List<String> errorBodies;
        try {
            errorBodies = exerciseTabletScenario();
            as("SUPPORT", get(TABLETS)).andExpect(status().isOk());
            as("SUPPORT", get(TABLETS).param("associated", "false")).andExpect(status().isOk());
        } finally {
            loggingSystem.setLogLevel(SPRING_WEB, null);
        }

        // Preuve que le niveau DEBUG était actif : Spring MVC a journalisé les corps écrits.
        assertThat(output.getAll()).contains("Writing [").contains("imei=***");
        assertThat(errorBodies).allSatisfy(body ->
                assertThat(body).doesNotContain(IMEI).doesNotContain(SIM).doesNotContain(NEW_SIM));
        assertThat(output.getAll()).doesNotContain(IMEI).doesNotContain(SIM).doesNotContain(NEW_SIM);
    }

    /** Écritures d'une tablette, réussies et refusées ; rend les corps des réponses d'erreur. */
    private List<String> exerciseTabletScenario() throws Exception {
        String tablet = createTablet(IMEI);
        String vehicle = createVehicle("ZG-001");

        String duplicate = expectProblem(as("ADMIN", post(TABLETS).contentType(MediaType.APPLICATION_JSON)
                        .content(tabletJson(IMEI))), 409, "TABLET_IMEI_ALREADY_EXISTS")
                .andReturn().getResponse().getContentAsString();
        String badImei = expectValidationError(as("ADMIN", post(TABLETS).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"imei\":\"" + IMEI + "9\",\"model\":\"Galaxy Tab A9\",\"simNumber\":\"" + SIM
                                + "\"}")), "imei")
                .andReturn().getResponse().getContentAsString();
        String badSim = expectValidationError(as("ADMIN", patch(TABLETS + "/" + tablet)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"simNumber\":[\"" + NEW_SIM + "\"]}")),
                "simNumber")
                .andReturn().getResponse().getContentAsString();
        patchJson(TABLETS + "/" + tablet, "{\"simNumber\":\"" + NEW_SIM + "\"}").andExpect(status().isOk());
        as("ADMIN", get(TABLETS + "/" + tablet)).andExpect(status().isOk());
        assign(tablet, vehicle).andExpect(status().isOk());
        as("ADMIN", delete(TABLETS + "/" + tablet + "/vehicle")).andExpect(status().isOk());
        return List.of(duplicate, badImei, badSim);
    }

    /** Journal applicatif (C59) : {@code sub} du compte et noms des champs modifiés, jamais leurs valeurs. */
    @Test
    void modificationsAreLoggedWithTheAccountSubAndFieldNamesOnly(CapturedOutput output) throws Exception {
        String sub = UUID.randomUUID().toString();
        String token = TestTokens.token("fidju-backoffice", "FLEET_MANAGER").subject(sub).bearer();

        String vehicle = idOf(mvc.perform(post(VEHICLES).header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON).content(vehicleJson("ZG-001")))
                .andExpect(status().isCreated()));
        String tablet = idOf(mvc.perform(post(TABLETS).header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON).content(tabletJson(IMEI)))
                .andExpect(status().isCreated()));
        mvc.perform(patch(TABLETS + "/" + tablet).header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"simNumber\":\"" + NEW_SIM
                                + "\",\"appVersion\":\"1.1.0\",\"model\":\"Galaxy Tab A9\"}"))
                .andExpect(status().isOk());
        mvc.perform(patch(VEHICLES + "/" + vehicle).header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"plateNumber\":\"ZG-909\",\"status\":\"MAINTENANCE\"}"))
                .andExpect(status().isOk());
        mvc.perform(put(TABLETS + "/" + tablet + "/vehicle").header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"vehicleId\":\"" + vehicle + "\"}"))
                .andExpect(status().isOk());
        mvc.perform(delete(TABLETS + "/" + tablet + "/vehicle").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk());

        assertThat(output.getAll())
                .contains("Véhicule " + vehicle + " enregistré par le compte " + sub)
                .contains("Tablette " + tablet + " enregistrée par le compte " + sub)
                // Le modèle, inchangé, n'est pas cité.
                .contains("Tablette " + tablet + " modifiée par le compte " + sub + " : [simNumber, appVersion]")
                .contains("Véhicule " + vehicle + " modifié par le compte " + sub + " : [plateNumber, status]")
                .contains("Tablette " + tablet + " associée au véhicule " + vehicle + " par le compte " + sub)
                .contains("Tablette " + tablet + " dissociée du véhicule " + vehicle + " par le compte " + sub)
                .doesNotContain(IMEI)
                .doesNotContain(SIM)
                .doesNotContain(NEW_SIM)
                .doesNotContain("ZG-909");
    }

    @Test
    void aSubjectThatIsNotAnAccountIdentifierIsNotLogged(CapturedOutput output) throws Exception {
        String token = TestTokens.token("fidju-backoffice", "ADMIN").subject("770000999").bearer();

        int vehiclesBefore = jdbc.queryForObject("SELECT count(*) FROM fidju.vehicles", Integer.class);
        int readingsBefore = jdbc.queryForObject("SELECT count(*) FROM fidju.odometer_readings", Integer.class);

        // Auteur obligatoire (relevé initial signé) : un sujet qui n'est pas un UUID est refusé, rien n'est écrit.
        String response = mvc.perform(post(VEHICLES).header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON).content(vehicleJson("ZG-001")))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.vehicles", Integer.class)).isEqualTo(vehiclesBefore);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.odometer_readings", Integer.class))
                .isEqualTo(readingsBefore);
        assertThat(response).doesNotContain("770000999");
        assertThat(output.getAll()).doesNotContain("770000999");
    }

    // ---------------------------------------------------------------- filtre de sécurité (C57)

    /**
     * Les rôles sans aucune route de la flotte sont refusés par le filtre de sécurité, avant toute lecture de la
     * requête : un corps illisible, un identifiant qui n'est pas un UUID ou un paramètre invalide reçoivent 403, pas
     * 400 ni 404.
     */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"PASSENGER", "DRIVER", "TABLET"})
    void rolesWithoutAnyFleetRouteAreRefusedBeforeTheRequestIsRead(String role) throws Exception {
        TestTablets.ensureRoleTablet(jdbc);
        expectForbidden(as(role, post(VEHICLES).contentType(MediaType.APPLICATION_JSON).content("{")));
        expectForbidden(as(role, post(TABLETS).contentType(MediaType.TEXT_PLAIN).content("imei")));
        expectForbidden(as(role, get(VEHICLES + "/pas-un-uuid")));
        expectForbidden(as(role, get(TABLETS + "/pas-un-uuid")));
        expectForbidden(as(role, patch(VEHICLES + "/pas-un-uuid").contentType(MediaType.APPLICATION_JSON)
                .content("{")));
        expectForbidden(as(role, put(TABLETS + "/pas-un-uuid/vehicle").contentType(MediaType.APPLICATION_JSON)
                .content("{\"vehicleId\":\"pas-un-uuid\"}")));
        expectForbidden(as(role, delete(TABLETS + "/pas-un-uuid/vehicle")));
        expectForbidden(as(role, post(TABLETS + "/pas-un-uuid/revoke").header("Idempotency-Key", "pas-un-uuid")));
        expectForbidden(as(role, get(VEHICLES).param("limit", "dix").param("cursor", "pas un curseur !")));
        expectForbidden(as(role, get(TABLETS).param("associated", "peut-etre")));
        // Chemin sans route sous le préfixe de la flotte : refusé lui aussi par le filtre.
        expectForbidden(as(role, get(VEHICLES + "/" + UUID.randomUUID() + "/inconnu")));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.vehicles", Integer.class)).isZero();
    }

    // ---------------------------------------------------------------- identifiants imposés par le client (R67)

    @Test
    void identifiersInCreationBodiesAreIgnored() throws Exception {
        String vehicle = createVehicle("ZG-001");
        String forcedTabletId = UUID.randomUUID().toString();

        String tabletBody = """
                {"id":"%s","vehicleId":"%s","imei":"%s","model":"Galaxy Tab A9","simNumber":"%s"}"""
                .formatted(forcedTabletId, vehicle, IMEI, SIM);
        String tablet = idOf(as("FLEET_MANAGER", post(TABLETS).contentType(MediaType.APPLICATION_JSON)
                        .content(tabletBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(not(forcedTabletId)))
                .andExpect(jsonPath("$.vehicleId").value(nullValue()))
                .andExpect(jsonPath("$.associatedAt").value(nullValue())));
        as("ADMIN", get(VEHICLES + "/" + vehicle)).andExpect(jsonPath("$.tabletId").value(nullValue()));

        String forcedVehicleId = UUID.randomUUID().toString();
        String vehicleBody = """
                {"id":"%s","tabletId":"%s","plateNumber":"ZG-002","model":"Bajaj RE","seatCapacity":3,\
                "odometerKm":0}""".formatted(forcedVehicleId, tablet);
        String other = idOf(as("FLEET_MANAGER", post(VEHICLES).contentType(MediaType.APPLICATION_JSON)
                        .content(vehicleBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(not(forcedVehicleId)))
                .andExpect(jsonPath("$.tabletId").value(nullValue())));

        as("ADMIN", get(TABLETS + "/" + tablet)).andExpect(jsonPath("$.vehicleId").value(nullValue()));
        as("ADMIN", get(VEHICLES + "/" + other)).andExpect(jsonPath("$.tabletId").value(nullValue()));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.tablets WHERE id = ?::uuid OR vehicle_id IS NOT NULL",
                        Integer.class, forcedTabletId))
                .isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.vehicles WHERE id = ?::uuid", Integer.class, forcedVehicleId))
                .isZero();
    }

    // ---------------------------------------------------------------- outils

    private static String bearer(String role) {
        return TestTokens.tokenFor(role).bearer();
    }

    private ResultActions as(String role, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer(role)));
    }

    private ResultActions patchJson(String path, String body) throws Exception {
        return as("FLEET_MANAGER", patch(path).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions assign(String tabletId, String vehicleId) throws Exception {
        return as("FLEET_MANAGER", put(TABLETS + "/" + tabletId + "/vehicle")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"vehicleId\":\"" + vehicleId + "\"}"));
    }

    private String createVehicle(String plate) throws Exception {
        String body = as("FLEET_MANAGER", post(VEHICLES).contentType(MediaType.APPLICATION_JSON)
                        .content(vehicleJson(plate)))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    private String createTablet(String imei) throws Exception {
        String body = as("FLEET_MANAGER", post(TABLETS).contentType(MediaType.APPLICATION_JSON)
                        .content(tabletJson(imei)))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    private static String vehicleJson(String plate) {
        return """
                {"plateNumber":"%s","fleetNumber":"T1","model":"Bajaj RE","seatCapacity":3,"odometerKm":1200}"""
                .formatted(plate);
    }

    private static String tabletJson(String imei) {
        return """
                {"imei":"%s","model":"Galaxy Tab A9","simNumber":"%s","appVersion":"1.0.0"}""".formatted(imei, SIM);
    }

    private static ResultActions expectProblem(ResultActions actions, int status, String code) throws Exception {
        return actions.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.type").value(PROBLEMS + code.toLowerCase().replace('_', '-')))
                .andExpect(jsonPath("$.title").value(notNullValue()))
                .andExpect(jsonPath("$.detail").value(notNullValue()));
    }

    private static ResultActions expectForbidden(ResultActions actions) throws Exception {
        return actions.andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    private static String idOf(ResultActions actions) throws Exception {
        return JsonPath.read(actions.andReturn().getResponse().getContentAsString(), "$.id");
    }

    private static ResultActions expectValidationError(ResultActions actions, String field) throws Exception {
        return expectProblem(actions, 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value(field))
                .andExpect(jsonPath("$.errors[0].message").value(notNullValue()));
    }

    // ---------------------------------------------------------------- service ouvert simulé

    static class SwitchableShiftGuard implements VehicleShiftGuard {

        final Set<UUID> vehiclesInShift = ConcurrentHashMap.newKeySet();

        @Override
        public boolean hasOpenShift(UUID vehicleId) {
            return vehiclesInShift.contains(vehicleId);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ShiftGuardConfiguration {

        @Bean
        SwitchableShiftGuard switchableShiftGuard() {
            return new SwitchableShiftGuard();
        }
    }
}
