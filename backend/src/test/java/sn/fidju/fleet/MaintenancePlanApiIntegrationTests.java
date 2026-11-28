package sn.fidju.fleet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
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
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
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
 * Plans d'entretien (L1-FLT-02, partie 1) de bout en bout dans le cœur : jetons signés localement et contrôles réels de
 * la sécurité, contrôleur, service et vraie base PostgreSQL (Testcontainers). L'horloge est réglable pour éprouver les
 * échéances par date ; le fuseau métier est celui de {@code application.yml} ({@code Africa/Dakar}).
 *
 * <p>Critère d'acceptation couvert : « Étant donné un véhicule, quand le gestionnaire planifie un entretien, alors il en
 * fixe la nature et l'échéance, par seuil de kilométrage ou par date. »
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class MaintenancePlanApiIntegrationTests {

    private static final String PLANS = "/api/v1/maintenance-plans";
    private static final String VEHICLES = "/api/v1/vehicles";
    private static final String PROBLEMS = "https://fidju.sn/problems/";
    private static final String UUID_V7 = "[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[0-9a-f]{4}-[0-9a-f]{12}";

    /** 10 novembre 2026, 9 h à Dakar. */
    private static final Instant NOW = Instant.parse("2026-11-10T09:00:00Z");

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");
    private static final Set<String> PLAN_ROLES = Set.of("FLEET_MANAGER", "ADMIN");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private SettableClock clock;

    @BeforeEach
    void emptyTables() {
        clock.set(NOW);
        deleteAll();
        TestTablets.ensureRoleTablet(jdbc);
    }

    /** Les autres classes de test vident {@code vehicles} : aucun plan ne doit rester derrière. */
    @AfterEach
    void removePlans() {
        deleteAll();
    }

    private void deleteAll() {
        // Alertes « entretien dû » créées après la validation par le module tracking (V26) : supprimées d'abord.
        TestMaintenanceDueAlerts.awaitDeliveriesAndClear(jdbc);
        // Les services (module driver) référencent aussi les véhicules (shifts_vehicle_fk) : supprimés d'abord.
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

    // ---------------------------------------------------------------- rôles (x-roles du contrat)

    /** Une route du contrat, appelée avec un corps valide pour que seul le rôle décide du refus. */
    record Route(String operation, HttpMethod method, String path, String body) {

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
        String planId = UUID.randomUUID().toString();
        String vehicleId = UUID.randomUUID().toString();
        return List.of(
                new Route("listMaintenancePlans", HttpMethod.GET, PLANS, null),
                new Route("createMaintenancePlan", HttpMethod.POST, PLANS, planJson(vehicleId, 5_000L, null)),
                new Route("getMaintenancePlan", HttpMethod.GET, PLANS + "/" + planId, null),
                new Route("updateMaintenancePlan", HttpMethod.PATCH, PLANS + "/" + planId, "{\"label\":\"Freins\"}"));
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
    void everyRouteAcceptsExactlyFleetManagerAndAdmin(Route route, String role) throws Exception {
        var response = mvc.perform(route.toRequest().header(HttpHeaders.AUTHORIZATION, bearer(role)))
                .andReturn()
                .getResponse();

        if (PLAN_ROLES.contains(role)) {
            assertThat(response.getStatus()).as("%s en %s", route, role).isNotIn(401, 403);
        } else {
            assertThat(response.getStatus()).as("%s en %s", route, role).isEqualTo(403);
            assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("FORBIDDEN");
        }
    }

    /** Refus au filtre (C57), avant la lecture du corps : même un corps illisible reçoit 403, pas 400. */
    @ParameterizedTest
    @ValueSource(strings = {"OPERATOR", "SUPPORT", "PASSENGER", "DRIVER", "TABLET"})
    void otherRolesAreRefusedBeforeTheBodyIsRead(String role) throws Exception {
        expectForbidden(as(role, post(PLANS).contentType(MediaType.APPLICATION_JSON).content("{illisible")));
        expectForbidden(as(role, patch(PLANS + "/pas-un-uuid").contentType(MediaType.APPLICATION_JSON)
                .content("{illisible")));
        expectForbidden(as(role, get(PLANS).param("limit", "0")));
    }

    // ---------------------------------------------------------------- création (critère d'acceptation)

    @Test
    void theFleetManagerPlansAMaintenanceByOdometerThreshold() throws Exception {
        String vehicle = createVehicle("ZG-001", 1_200);

        String created = as("FLEET_MANAGER", postJson(planJson(vehicle, 5_000L, null)))
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.id").value(matchesPattern(UUID_V7)))
                .andExpect(jsonPath("$.vehicleId").value(vehicle))
                .andExpect(jsonPath("$.label").value("Vidange"))
                .andExpect(jsonPath("$.dueOdometerKm").value(5_000))
                .andExpect(jsonPath("$.dueDate").value(nullValue()))
                .andExpect(jsonPath("$.intervalKm").value(nullValue()))
                .andExpect(jsonPath("$.intervalDays").value(nullValue()))
                .andExpect(jsonPath("$.noticeKm").value(nullValue()))
                .andExpect(jsonPath("$.noticeDays").value(nullValue()))
                .andExpect(jsonPath("$.remainingKm").value(3_800))
                .andExpect(jsonPath("$.dueStatus").value("UPCOMING"))
                .andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.lastMaintenanceRecordId").value(nullValue()))
                .andExpect(jsonPath("$.createdAt").value("2026-11-10T09:00:00Z"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String id = JsonPath.read(created, "$.id");

        for (String reader : PLAN_ROLES) {
            as(reader, get(PLANS + "/" + id))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(id))
                    .andExpect(jsonPath("$.label").value("Vidange"))
                    .andExpect(jsonPath("$.remainingKm").value(3_800))
                    .andExpect(jsonPath("$.dueStatus").value("UPCOMING"));
        }
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.maintenance_plans WHERE id = ?::uuid AND vehicle_id = ?::uuid"
                                + " AND due_odometer_km = 5000 AND due_date IS NULL AND notice_km IS NULL"
                                + " AND notice_days IS NULL AND interval_km IS NULL AND interval_days IS NULL AND active",
                        Integer.class, id, vehicle))
                .isEqualTo(1);
    }

    @Test
    void theAdminPlansAPeriodicMaintenanceByDateWithItsNotice() throws Exception {
        String vehicle = createVehicle("ZG-001", 1_200);
        String body = """
                {"vehicleId":"%s","label":"Freins","dueDate":"2026-12-01","intervalDays":90,"noticeDays":7}"""
                .formatted(vehicle);

        as("ADMIN", postJson(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.label").value("Freins"))
                .andExpect(jsonPath("$.dueDate").value("2026-12-01"))
                .andExpect(jsonPath("$.dueOdometerKm").value(nullValue()))
                .andExpect(jsonPath("$.intervalDays").value(90))
                .andExpect(jsonPath("$.noticeDays").value(7))
                .andExpect(jsonPath("$.remainingKm").value(nullValue()))
                .andExpect(jsonPath("$.dueStatus").value("UPCOMING"));
    }

    @Test
    void bothDuesCanBeSetTogether() throws Exception {
        String vehicle = createVehicle("ZG-001", 1_200);
        String body = """
                {"vehicleId":"%s","label":"Révision","dueOdometerKm":10000,"dueDate":"2027-05-01",\
                "intervalKm":10000,"intervalDays":180,"noticeKm":500,"noticeDays":15}""".formatted(vehicle);

        as("FLEET_MANAGER", postJson(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.dueOdometerKm").value(10_000))
                .andExpect(jsonPath("$.dueDate").value("2027-05-01"))
                .andExpect(jsonPath("$.intervalKm").value(10_000))
                .andExpect(jsonPath("$.intervalDays").value(180))
                .andExpect(jsonPath("$.noticeKm").value(500))
                .andExpect(jsonPath("$.noticeDays").value(15))
                .andExpect(jsonPath("$.remainingKm").value(8_800))
                .andExpect(jsonPath("$.dueStatus").value("UPCOMING"));
    }

    @Test
    void aPlanWithoutAnyDueIsRefused() throws Exception {
        String vehicle = createVehicle("ZG-001", 1_200);
        String body = """
                {"vehicleId":"%s","label":"Vidange","intervalKm":5000,"noticeKm":500}""".formatted(vehicle);

        expectProblem(as("FLEET_MANAGER", postJson(body)), 400, "VALIDATION_ERROR");
        expectProblem(as("FLEET_MANAGER", postJson(planJson(vehicle, null, null))), 400, "VALIDATION_ERROR");
        assertThat(planCount()).isZero();
    }

    @Test
    void anUnknownVehicleIsNotFound() throws Exception {
        expectProblem(as("FLEET_MANAGER", postJson(planJson(UUID.randomUUID().toString(), 5_000L, null))), 404,
                "RESOURCE_NOT_FOUND");
        assertThat(planCount()).isZero();
    }

    @Test
    void aRetiredVehicleIsNotAvailable() throws Exception {
        String vehicle = createVehicle("ZG-001", 1_200);
        as("FLEET_MANAGER", patch(VEHICLES + "/" + vehicle).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"RETIRED\"}"))
                .andExpect(status().isOk());

        expectProblem(as("FLEET_MANAGER", postJson(planJson(vehicle, 5_000L, null))), 409, "VEHICLE_NOT_AVAILABLE");
        assertThat(planCount()).isZero();
    }

    @Test
    void aVehicleInMaintenanceCanReceiveAPlan() throws Exception {
        String vehicle = createVehicle("ZG-001", 1_200);
        as("FLEET_MANAGER", patch(VEHICLES + "/" + vehicle).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"MAINTENANCE\"}"))
                .andExpect(status().isOk());

        as("FLEET_MANAGER", postJson(planJson(vehicle, 5_000L, null))).andExpect(status().isCreated());
    }

    static Stream<Arguments> invalidCreations() {
        String v = "\"vehicleId\":\"%s\"";
        return Stream.of(
                Arguments.of("{\"label\":\"Vidange\",\"dueOdometerKm\":5000}", "vehicleId"),
                Arguments.of("{\"vehicleId\":\"pas-un-uuid\",\"label\":\"Vidange\",\"dueOdometerKm\":5000}",
                        "vehicleId"),
                Arguments.of("{" + v + ",\"dueOdometerKm\":5000}", "label"),
                Arguments.of("{" + v + ",\"label\":\" \",\"dueOdometerKm\":5000}", "label"),
                Arguments.of("{" + v + ",\"label\":\"" + "x".repeat(101) + "\",\"dueOdometerKm\":5000}", "label"),
                Arguments.of("{" + v + ",\"label\":\"Vidange\",\"dueOdometerKm\":-1}", "dueOdometerKm"),
                Arguments.of("{" + v + ",\"label\":\"Vidange\",\"dueOdometerKm\":5000.5}", "dueOdometerKm"),
                Arguments.of("{" + v + ",\"label\":\"Vidange\",\"dueOdometerKm\":\"cinq mille\"}", "dueOdometerKm"),
                Arguments.of("{" + v + ",\"label\":\"Vidange\",\"dueDate\":\"2026-13-01\"}", "dueDate"),
                Arguments.of("{" + v + ",\"label\":\"Vidange\",\"dueOdometerKm\":5000,\"intervalKm\":0}",
                        "intervalKm"),
                Arguments.of("{" + v + ",\"label\":\"Vidange\",\"dueOdometerKm\":5000,\"intervalDays\":0}",
                        "intervalDays"),
                Arguments.of("{" + v + ",\"label\":\"Vidange\",\"dueOdometerKm\":5000,\"noticeKm\":-1}", "noticeKm"),
                Arguments.of("{" + v + ",\"label\":\"Vidange\",\"dueDate\":\"2026-12-01\",\"noticeDays\":-1}",
                        "noticeDays"));
    }

    @ParameterizedTest(name = "{1} : {0}")
    @MethodSource("invalidCreations")
    void invalidCreationsAreRefusedWithTheField(String template, String field) throws Exception {
        String vehicle = createVehicle("ZG-001", 1_200);

        expectValidationError(as("FLEET_MANAGER", postJson(template.formatted(vehicle))), field);
        assertThat(planCount()).isZero();
    }

    @Test
    void unreadableBodyAndMalformedIdempotencyKeyAreRefused() throws Exception {
        expectProblem(as("FLEET_MANAGER", postJson("{illisible")), 400, "VALIDATION_ERROR");
        String vehicle = createVehicle("ZG-001", 1_200);
        expectValidationError(as("FLEET_MANAGER", postJson(planJson(vehicle, 5_000L, null))
                        .header("Idempotency-Key", "pas-un-uuid")),
                "Idempotency-Key");
        assertThat(planCount()).isZero();
    }

    @Test
    void identifiersImposedByTheClientAreIgnored() throws Exception {
        String vehicle = createVehicle("ZG-001", 1_200);
        String forced = UUID.randomUUID().toString();
        String body = """
                {"id":"%s","vehicleId":"%s","label":"Vidange","dueOdometerKm":5000,\
                "lastMaintenanceRecordId":"%s","dueStatus":"OVERDUE","remainingKm":0,"active":false}"""
                .formatted(forced, vehicle, forced);

        as("FLEET_MANAGER", postJson(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(not(forced)))
                .andExpect(jsonPath("$.lastMaintenanceRecordId").value(nullValue()))
                .andExpect(jsonPath("$.dueStatus").value("UPCOMING"))
                .andExpect(jsonPath("$.remainingKm").value(3_800))
                .andExpect(jsonPath("$.active").value(true));
    }

    // ---------------------------------------------------------------- état de l'échéance

    @Test
    void odometerDueStatusFollowsTheLastKnownOdometerOfTheVehicle() throws Exception {
        String vehicle = createVehicle("ZG-001", 4_600);

        expectDue(createPlan(planJson(vehicle, 6_000L, null)), 1_400, "UPCOMING");
        expectDue(createPlan(planJson(vehicle, 5_000L, 500L)), 400, "DUE_SOON");
        // Seuil atteint, sans préavis : OVERDUE.
        expectDue(createPlan(planJson(vehicle, 4_600L, null)), 0, "OVERDUE");
        expectDue(createPlan(planJson(vehicle, 4_000L, null)), -600, "OVERDUE");
    }

    @Test
    void dateDueStatusFollowsTheDayInDakar() throws Exception {
        String vehicle = createVehicle("ZG-001", 0);
        String noNotice = createPlan(dateJson(vehicle, "2026-11-30", null));
        String withNotice = createPlan(dateJson(vehicle, "2026-11-30", 7));

        clock.set(Instant.parse("2026-11-22T23:59:59.999Z"));
        expectStatus(noNotice, "UPCOMING");
        expectStatus(withNotice, "UPCOMING");

        clock.set(Instant.parse("2026-11-23T00:00:00Z"));
        expectStatus(noNotice, "UPCOMING");
        expectStatus(withNotice, "DUE_SOON");

        clock.set(Instant.parse("2026-11-29T23:59:59.999Z"));
        expectStatus(noNotice, "UPCOMING");
        expectStatus(withNotice, "DUE_SOON");

        // Le jour de l'échéance à Dakar : échéance atteinte.
        clock.set(Instant.parse("2026-11-30T00:00:00Z"));
        expectStatus(noNotice, "OVERDUE");
        expectStatus(withNotice, "OVERDUE");
    }

    // ---------------------------------------------------------------- modification et désactivation

    @Test
    void onlyPresentFieldsAreUpdated() throws Exception {
        String vehicle = createVehicle("ZG-001", 1_200);
        String plan = createPlan(planJson(vehicle, 5_000L, null));

        patchJson(plan, "{\"label\":\"Vidange moteur\",\"noticeKm\":4000,\"dueDate\":\"2027-01-15\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.label").value("Vidange moteur"))
                .andExpect(jsonPath("$.dueOdometerKm").value(5_000))
                .andExpect(jsonPath("$.dueDate").value("2027-01-15"))
                .andExpect(jsonPath("$.noticeKm").value(4_000))
                .andExpect(jsonPath("$.remainingKm").value(3_800))
                .andExpect(jsonPath("$.dueStatus").value("DUE_SOON"));

        as("ADMIN", get(PLANS + "/" + plan))
                .andExpect(jsonPath("$.label").value("Vidange moteur"))
                .andExpect(jsonPath("$.noticeKm").value(4_000));
    }

    @Test
    void nullClearsAnOptionalFieldButNotTheLastDue() throws Exception {
        String vehicle = createVehicle("ZG-001", 1_200);
        String plan = createPlan("""
                {"vehicleId":"%s","label":"Vidange","dueOdometerKm":5000,"dueDate":"2027-01-15","noticeKm":500}"""
                .formatted(vehicle));

        patchJson(plan, "{\"dueDate\":null,\"noticeKm\":null}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dueDate").value(nullValue()))
                .andExpect(jsonPath("$.noticeKm").value(nullValue()))
                .andExpect(jsonPath("$.dueOdometerKm").value(5_000));

        expectProblem(patchJson(plan, "{\"dueOdometerKm\":null}"), 400, "VALIDATION_ERROR");
        as("ADMIN", get(PLANS + "/" + plan)).andExpect(jsonPath("$.dueOdometerKm").value(5_000));
    }

    @Test
    void deactivationMakesThePlanInactive() throws Exception {
        String vehicle = createVehicle("ZG-001", 6_000);
        String plan = createPlan(planJson(vehicle, 5_000L, null));
        expectStatus(plan, "OVERDUE");

        patchJson(plan, "{\"active\":false}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false))
                .andExpect(jsonPath("$.dueStatus").value("INACTIVE"))
                .andExpect(jsonPath("$.remainingKm").value(-1_000));
        expectStatus(plan, "INACTIVE");

        patchJson(plan, "{\"active\":true}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dueStatus").value("OVERDUE"));
    }

    @Test
    void theVehicleOfAPlanDoesNotChange() throws Exception {
        String vehicle = createVehicle("ZG-001", 1_200);
        String other = createVehicle("ZG-002", 0);
        String plan = createPlan(planJson(vehicle, 5_000L, null));

        patchJson(plan, "{\"vehicleId\":\"" + other + "\",\"label\":\"Freins\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.vehicleId").value(vehicle))
                .andExpect(jsonPath("$.label").value("Freins"));
        // Seul champ hors du schéma : aucun champ à modifier.
        expectProblem(patchJson(plan, "{\"vehicleId\":\"" + other + "\"}"), 400, "VALIDATION_ERROR");
    }

    @Test
    void invalidUpdatesAreRefused() throws Exception {
        String vehicle = createVehicle("ZG-001", 1_200);
        String plan = createPlan(planJson(vehicle, 5_000L, null));

        expectProblem(patchJson(plan, "{}"), 400, "VALIDATION_ERROR");
        expectValidationError(patchJson(plan, "{\"label\":null}"), "label");
        expectValidationError(patchJson(plan, "{\"active\":null}"), "active");
        expectValidationError(patchJson(plan, "{\"label\":\"\"}"), "label");
        expectValidationError(patchJson(plan, "{\"intervalKm\":0}"), "intervalKm");
        expectValidationError(patchJson(plan, "{\"active\":\"non\"}"), "active");
        as("ADMIN", get(PLANS + "/" + plan)).andExpect(jsonPath("$.label").value("Vidange"));
    }

    @Test
    void unknownPlansAreNotFound() throws Exception {
        String unknown = UUID.randomUUID().toString();

        expectProblem(as("ADMIN", get(PLANS + "/" + unknown)), 404, "RESOURCE_NOT_FOUND");
        expectProblem(as("ADMIN", get(PLANS + "/pas-un-uuid")), 404, "RESOURCE_NOT_FOUND");
        expectProblem(patchJson(unknown, "{\"label\":\"Freins\"}"), 404, "RESOURCE_NOT_FOUND");
    }

    // ---------------------------------------------------------------- liste : tri, filtres, pagination

    @Test
    void listIsSortedByNearestDueAndPaginated() throws Exception {
        String near = createVehicle("ZG-001", 4_900);
        String far = createVehicle("ZG-002", 0);
        String overdue = createPlan(planJson(near, 4_800L, null));
        String dueSoonKm = createPlan(planJson(near, 5_000L, 500L));
        String dueSoonDate = createPlan(dateJson(far, "2026-11-12", 7));
        String upcomingKm = createPlan(planJson(far, 3_000L, null));
        String upcomingDate = createPlan(dateJson(far, "2027-01-01", null));
        String inactive = createPlan(planJson(near, 4_000L, null));
        patchJson(inactive, "{\"active\":false}").andExpect(status().isOk());

        List<String> expected = List.of(overdue, dueSoonKm, dueSoonDate, upcomingKm, upcomingDate, inactive);

        as("FLEET_MANAGER", get(PLANS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id").value(contains(expected.toArray())))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));

        List<String> paged = new ArrayList<>();
        String cursor = null;
        int pages = 0;
        do {
            MockHttpServletRequestBuilder page = get(PLANS).param("limit", "4");
            if (cursor != null) {
                page.param("cursor", cursor);
            }
            String body = as("ADMIN", page).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            paged.addAll(JsonPath.read(body, "$.items[*].id"));
            cursor = JsonPath.read(body, "$.nextCursor");
            pages++;
        } while (cursor != null);
        assertThat(paged).containsExactlyElementsOf(expected);
        assertThat(pages).isEqualTo(2);
    }

    @Test
    void listFilters() throws Exception {
        String near = createVehicle("ZG-001", 4_900);
        String far = createVehicle("ZG-002", 0);
        String overdue = createPlan(planJson(near, 4_800L, null));
        String dueSoon = createPlan(planJson(near, 5_000L, 500L));
        String upcoming = createPlan(planJson(far, 3_000L, null));
        String inactive = createPlan(planJson(far, 4_000L, null));
        patchJson(inactive, "{\"active\":false}").andExpect(status().isOk());

        expectIds(get(PLANS).param("vehicleId", near), overdue, dueSoon);
        expectIds(get(PLANS).param("vehicleId", far), upcoming, inactive);
        expectIds(get(PLANS).param("vehicleId", UUID.randomUUID().toString()));
        expectIds(get(PLANS).param("active", "true"), overdue, dueSoon, upcoming);
        expectIds(get(PLANS).param("active", "false"), inactive);
        expectIds(get(PLANS).param("vehicleId", far).param("active", "true"), upcoming);
        expectIds(get(PLANS).param("dueStatus", "OVERDUE"), overdue);
        expectIds(get(PLANS).param("dueStatus", "OVERDUE").param("dueStatus", "DUE_SOON"), overdue, dueSoon);
        expectIds(get(PLANS).param("dueStatus", "INACTIVE"), inactive);
        expectIds(get(PLANS).param("dueStatus", "COMPLETED"));
        expectIds(get(PLANS).param("dueStatus", "UPCOMING").param("vehicleId", near));
    }

    @Test
    void invalidListParametersAreRefused() throws Exception {
        expectValidationError(as("ADMIN", get(PLANS).param("limit", "0")), "limit");
        expectValidationError(as("ADMIN", get(PLANS).param("limit", "101")), "limit");
        expectValidationError(as("ADMIN", get(PLANS).param("cursor", "%%%")), "cursor");
        expectValidationError(as("ADMIN", get(PLANS).param("cursor", FleetCursor.vehicle("ZG-001", UUID.randomUUID()))),
                "cursor");
        expectValidationError(as("ADMIN", get(PLANS).param("dueStatus", "LATE")), "dueStatus");
        expectValidationError(as("ADMIN", get(PLANS).param("vehicleId", "pas-un-uuid")), "vehicleId");
        expectValidationError(as("ADMIN", get(PLANS).param("active", "peut-etre")), "active");
    }

    @Test
    void emptyListHasNoItemsAndNoCursor() throws Exception {
        as("ADMIN", get(PLANS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").value(empty()))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
    }

    // ---------------------------------------------------------------- journal

    /** Journal applicatif (C59) : {@code sub} du compte et noms des champs modifiés, jamais leurs valeurs. */
    @Test
    void creationsAndUpdatesAreLoggedWithTheAccountSubAndFieldNamesOnly(CapturedOutput output) throws Exception {
        String sub = UUID.randomUUID().toString();
        String token = TestTokens.token("fidju-backoffice", "FLEET_MANAGER").subject(sub).bearer();
        String vehicle = createVehicle("ZG-001", 1_200);

        String plan = idOf(mvc.perform(post(PLANS).header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON).content(planJson(vehicle, 5_000L, null)))
                .andExpect(status().isCreated()));
        mvc.perform(patch(PLANS + "/" + plan).header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"label\":\"Courroie secrète\",\"noticeKm\":321,\"intervalKm\":5000}"))
                .andExpect(status().isOk());
        mvc.perform(patch(PLANS + "/" + plan).header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}"))
                .andExpect(status().isOk());

        assertThat(output.getAll())
                .contains("Plan d'entretien " + plan + " créé pour le véhicule " + vehicle + " par le compte " + sub)
                .contains("Plan d'entretien " + plan + " du véhicule " + vehicle + " modifié par le compte " + sub
                        + " : [label, intervalKm, noticeKm]")
                .contains("Plan d'entretien " + plan + " du véhicule " + vehicle + " désactivé par le compte " + sub)
                .doesNotContain("Courroie secrète");
    }

    // ---------------------------------------------------------------- outils

    private static String bearer(String role) {
        return TestTokens.tokenFor(role).bearer();
    }

    private ResultActions as(String role, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer(role)));
    }

    private static MockHttpServletRequestBuilder postJson(String body) {
        return post(PLANS).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private ResultActions patchJson(String planId, String body) throws Exception {
        return as("FLEET_MANAGER", patch(PLANS + "/" + planId).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private String createVehicle(String plate, long odometerKm) throws Exception {
        String body = """
                {"plateNumber":"%s","model":"Bajaj RE","seatCapacity":3,"odometerKm":%d}"""
                .formatted(plate, odometerKm);
        return idOf(as("FLEET_MANAGER", post(VEHICLES).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()));
    }

    private String createPlan(String body) throws Exception {
        return idOf(as("FLEET_MANAGER", postJson(body)).andExpect(status().isCreated()));
    }

    private static String planJson(String vehicleId, Long dueOdometerKm, Long noticeKm) {
        StringBuilder json = new StringBuilder("{\"vehicleId\":\"" + vehicleId + "\",\"label\":\"Vidange\"");
        if (dueOdometerKm != null) {
            json.append(",\"dueOdometerKm\":").append(dueOdometerKm);
        }
        if (noticeKm != null) {
            json.append(",\"noticeKm\":").append(noticeKm);
        }
        return json.append('}').toString();
    }

    private static String dateJson(String vehicleId, String dueDate, Integer noticeDays) {
        return "{\"vehicleId\":\"" + vehicleId + "\",\"label\":\"Freins\",\"dueDate\":\"" + dueDate + "\""
                + (noticeDays == null ? "" : ",\"noticeDays\":" + noticeDays) + "}";
    }

    private void expectDue(String planId, int remainingKm, String dueStatus) throws Exception {
        as("FLEET_MANAGER", get(PLANS + "/" + planId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.remainingKm").value(remainingKm))
                .andExpect(jsonPath("$.dueStatus").value(dueStatus));
    }

    private void expectStatus(String planId, String dueStatus) throws Exception {
        as("FLEET_MANAGER", get(PLANS + "/" + planId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dueStatus").value(dueStatus));
    }

    private void expectIds(MockHttpServletRequestBuilder request, String... ids) throws Exception {
        ResultActions actions = as("FLEET_MANAGER", request).andExpect(status().isOk());
        if (ids.length == 0) {
            actions.andExpect(jsonPath("$.items").value(empty()));
        } else {
            actions.andExpect(jsonPath("$.items", hasSize(ids.length)))
                    .andExpect(jsonPath("$.items[*].id").value(contains((Object[]) ids)));
        }
    }

    private int planCount() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.maintenance_plans", Integer.class);
    }

    private static String idOf(ResultActions actions) throws Exception {
        return JsonPath.read(actions.andReturn().getResponse().getContentAsString(), "$.id");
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

    private static ResultActions expectValidationError(ResultActions actions, String field) throws Exception {
        return expectProblem(actions, 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value(field))
                .andExpect(jsonPath("$.errors[0].message").value(notNullValue()));
    }

    private static void expectForbidden(ResultActions actions) throws Exception {
        actions.andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    // ---------------------------------------------------------------- horloge réglable

    /** Horloge de test en UTC, réglée par le test ; prioritaire sur celle du cœur dans ce contexte. */
    static final class SettableClock extends Clock {

        private final AtomicReference<Instant> now = new AtomicReference<>(NOW);

        void set(Instant instant) {
            now.set(instant);
        }

        @Override
        public Instant instant() {
            return now.get();
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ClockConfiguration {

        @Bean
        @Primary
        SettableClock maintenanceTestClock() {
            return new SettableClock();
        }
    }
}
