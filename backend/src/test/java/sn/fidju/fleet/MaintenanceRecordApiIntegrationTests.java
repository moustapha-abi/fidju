package sn.fidju.fleet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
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
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import javax.sql.DataSource;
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
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.context.TestConfiguration;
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
 * Entretiens réalisés et historique d'un véhicule (L1-FLT-02, partie 3) de bout en bout dans le cœur : jetons signés
 * localement et contrôles réels de la sécurité, contrôleur, service et vraie base PostgreSQL (Testcontainers).
 *
 * <p>Critère d'acceptation couvert : « Étant donné un entretien réalisé, quand le gestionnaire l'enregistre (date,
 * kilométrage, nature, commentaire) et remet le véhicule au statut {@code ACTIVE}, alors l'entretien rejoint
 * l'historique du véhicule, consultable au back-office. »
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class MaintenanceRecordApiIntegrationTests {

    private static final String RECORDS = "/api/v1/maintenance-records";
    private static final String PLANS = "/api/v1/maintenance-plans";
    private static final String VEHICLES = "/api/v1/vehicles";
    private static final String PROBLEMS = "https://fidju.sn/problems/";
    private static final String UUID_V7 = "[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[0-9a-f]{4}-[0-9a-f]{12}";

    /**
     * Heure de création des véhicules du test, avant les dates d'entretien et de relevé des scénarios : le relevé initial
     * est daté de la création, et rien ne peut le précéder (issue #123).
     */
    private static final Instant CREATION = Instant.parse("2026-11-01T08:00:00Z");

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");
    private static final Set<String> RECORD_ROLES = Set.of("FLEET_MANAGER", "ADMIN");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private MaintenancePlanApiIntegrationTests.SettableClock clock;

    @BeforeEach
    void emptyTablesBefore() {
        clock.set(CREATION);
        deleteAll();
        TestTablets.ensureRoleTablet(jdbc);
    }

    /** Les autres classes de test vident les plans et les véhicules : aucun entretien ne doit rester derrière. */
    @AfterEach
    void emptyTablesAfter() {
        deleteAll();
    }

    private void deleteAll() {
        // Alertes « entretien dû » créées après la validation par le module tracking (V26) : supprimées d'abord.
        TestMaintenanceDueAlerts.awaitDeliveriesAndClear(jdbc);
        // Un plan référence son dernier entretien (maintenance_plans_last_record_fk), un entretien son plan et son
        // véhicule, un service (module driver) son véhicule.
        jdbc.update("UPDATE fidju.maintenance_plans SET last_maintenance_record_id = NULL, completed_at = NULL");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.maintenance_records");
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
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
        return List.of(
                new Route("listMaintenanceRecords", HttpMethod.GET, RECORDS, null),
                new Route("recordMaintenance", HttpMethod.POST, RECORDS,
                        recordJson(UUID.randomUUID().toString(), null, 1_000, "Vidange")));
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

        if (RECORD_ROLES.contains(role)) {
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
        expectForbidden(as(role, post(RECORDS).contentType(MediaType.APPLICATION_JSON).content("{illisible")));
        expectForbidden(as(role, get(RECORDS).param("limit", "0")));
        assertThat(recordCount()).isZero();
    }

    /** Auteur obligatoire : un jeton dont le {@code sub} n'est pas un UUID ne peut rien enregistrer (C79). */
    @Test
    void aTokenWhoseSubjectIsNotAUuidCannotRecordAMaintenance() throws Exception {
        String vehicle = createVehicle("ZG-001", 1_000);
        String token = TestTokens.token("fidju-backoffice", "FLEET_MANAGER").subject("gestionnaire-1").bearer();

        expectForbidden(mvc.perform(post(RECORDS).header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON).content(recordJson(vehicle, null, 1_000, "Vidange"))));
        assertThat(recordCount()).isZero();
    }

    // ---------------------------------------------------------------- enregistrement (critère d'acceptation)

    @Test
    void theFleetManagerRecordsAMaintenanceThatJoinsTheVehicleHistory() throws Exception {
        String sub = UUID.randomUUID().toString();
        String vehicle = createVehicle("ZG-001", 1_200);
        String plan = createPlan("{\"vehicleId\":\"" + vehicle + "\",\"label\":\"Vidange\",\"dueOdometerKm\":1500}");
        setVehicleStatus(vehicle, "MAINTENANCE");

        String body = """
                {"vehicleId":"%s","maintenancePlanId":"%s","performedAt":"2026-11-09T15:30:00.123456Z",\
                "odometerKm":1510,"description":"Vidange et filtre à huile"}""".formatted(vehicle, plan);
        String created = mvc.perform(post(RECORDS)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.token("fidju-backoffice", "FLEET_MANAGER").subject(sub).bearer())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.id").value(matchesPattern(UUID_V7)))
                .andExpect(jsonPath("$.vehicleId").value(vehicle))
                .andExpect(jsonPath("$.maintenancePlanId").value(plan))
                .andExpect(jsonPath("$.performedAt").value("2026-11-09T15:30:00.123Z"))
                .andExpect(jsonPath("$.odometerKm").value(1_510))
                .andExpect(jsonPath("$.description").value("Vidange et filtre à huile"))
                .andExpect(jsonPath("$.recordedBy.userId").value(sub))
                .andExpect(jsonPath("$.recordedBy.role").value("FLEET_MANAGER"))
                .andExpect(jsonPath("$.recordedBy.displayName").value(nullValue()))
                .andExpect(jsonPath("$.createdAt").value(notNullValue()))
                .andReturn().getResponse().getContentAsString();
        String record = JsonPath.read(created, "$.id");

        // Le statut du véhicule ne change pas ; son kilométrage devient celui de l'entretien.
        as("FLEET_MANAGER", get(VEHICLES + "/" + vehicle))
                .andExpect(jsonPath("$.status").value("MAINTENANCE"))
                .andExpect(jsonPath("$.odometerKm").value(1_510));
        // Plan ponctuel : terminé, avec son dernier entretien.
        as("FLEET_MANAGER", get(PLANS + "/" + plan))
                .andExpect(jsonPath("$.dueStatus").value("COMPLETED"))
                .andExpect(jsonPath("$.remainingKm").value(nullValue()))
                .andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.lastMaintenanceRecordId").value(record));

        // Le gestionnaire remet le véhicule ACTIVE ; l'entretien est dans l'historique du véhicule.
        setVehicleStatus(vehicle, "ACTIVE");
        as("ADMIN", get(RECORDS).param("vehicleId", vehicle))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].id").value(record))
                .andExpect(jsonPath("$.items[0].description").value("Vidange et filtre à huile"))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
    }

    @Test
    void anUnplannedRepairNeedsNoPlanAndAnAdminCanRecordIt() throws Exception {
        String vehicle = createVehicle("ZG-001", 1_000);

        as("ADMIN", postJson(recordJson(vehicle, null, 1_000, "Réparation du phare")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.maintenancePlanId").value(nullValue()))
                .andExpect(jsonPath("$.recordedBy.role").value("ADMIN"));
    }

    @Test
    void aPeriodicPlanGetsItsNextDueFromTheMaintenance() throws Exception {
        String vehicle = createVehicle("ZG-001", 2_900);
        String plan = createPlan("{\"vehicleId\":\"" + vehicle + "\",\"label\":\"Vidange\",\"dueOdometerKm\":3000,"
                + "\"intervalKm\":3000,\"dueDate\":\"2026-11-01\",\"intervalDays\":90}");

        // 9 novembre, 23 h 30 UTC : 9 novembre à Dakar (UTC+0).
        String record = idOf(as("FLEET_MANAGER", postJson("""
                {"vehicleId":"%s","maintenancePlanId":"%s","performedAt":"2026-11-09T23:30:00Z",\
                "odometerKm":3050,"description":"Vidange"}""".formatted(vehicle, plan)))
                .andExpect(status().isCreated()));

        as("FLEET_MANAGER", get(PLANS + "/" + plan))
                .andExpect(jsonPath("$.dueOdometerKm").value(6_050))
                .andExpect(jsonPath("$.dueDate").value("2027-02-07"))
                .andExpect(jsonPath("$.remainingKm").value(3_000))
                .andExpect(jsonPath("$.dueStatus").value(not("COMPLETED")))
                .andExpect(jsonPath("$.lastMaintenanceRecordId").value(record));

        // Un plan périodique accepte l'entretien suivant.
        String next = idOf(as("FLEET_MANAGER", postJson("""
                {"vehicleId":"%s","maintenancePlanId":"%s","performedAt":"2027-01-20T08:00:00Z",\
                "odometerKm":6000,"description":"Vidange"}""".formatted(vehicle, plan)))
                .andExpect(status().isCreated()));
        as("FLEET_MANAGER", get(PLANS + "/" + plan))
                .andExpect(jsonPath("$.dueOdometerKm").value(9_000))
                .andExpect(jsonPath("$.dueDate").value("2027-04-20"))
                .andExpect(jsonPath("$.lastMaintenanceRecordId").value(next));
    }

    // ---------------------------------------------------------------- refus

    @Test
    void anUnknownVehicleOrPlanIsNotFound() throws Exception {
        String vehicle = createVehicle("ZG-001", 1_000);

        expectProblem(as("FLEET_MANAGER", postJson(recordJson(UUID.randomUUID().toString(), null, 1_000, "Vidange"))),
                404, "RESOURCE_NOT_FOUND");
        expectProblem(as("FLEET_MANAGER", postJson(
                        recordJson(vehicle, UUID.randomUUID().toString(), 1_000, "Vidange"))),
                404, "RESOURCE_NOT_FOUND");
        assertThat(recordCount()).isZero();
    }

    @Test
    void aPlanOfAnotherVehicleAnInactivePlanOrACompletedPlanIsNotApplicable() throws Exception {
        String vehicle = createVehicle("ZG-001", 1_000);
        String other = createVehicle("ZG-002", 1_000);
        String otherPlan = createPlan("{\"vehicleId\":\"" + other + "\",\"label\":\"Vidange\",\"dueOdometerKm\":5000}");
        String inactive = createPlan("{\"vehicleId\":\"" + vehicle + "\",\"label\":\"Freins\",\"dueOdometerKm\":5000}");
        as("FLEET_MANAGER", patch(PLANS + "/" + inactive).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"active\":false}"))
                .andExpect(status().isOk());
        String oneOff = createPlan("{\"vehicleId\":\"" + vehicle + "\",\"label\":\"Pneus\",\"dueOdometerKm\":5000}");
        as("FLEET_MANAGER", postJson(recordJson(vehicle, oneOff, 1_000, "Pneus"))).andExpect(status().isCreated());

        for (String plan : new String[] {otherPlan, inactive, oneOff}) {
            expectProblem(as("FLEET_MANAGER", postJson(recordJson(vehicle, plan, 1_000, "Encore"))),
                    409, "MAINTENANCE_PLAN_NOT_APPLICABLE");
        }
        assertThat(recordCount()).isEqualTo(1);
    }

    @Test
    void anOdometerBelowTheVehicleOdometerIsRefusedAndAnEqualOneIsAccepted() throws Exception {
        String vehicle = createVehicle("ZG-001", 1_000);

        expectProblem(as("FLEET_MANAGER", postJson(recordJson(vehicle, null, 999, "Vidange"))),
                422, "ODOMETER_INVALID");
        as("FLEET_MANAGER", postJson(recordJson(vehicle, null, 1_000, "Vidange"))).andExpect(status().isCreated());
        // Le kilométrage de l'entretien devient le dernier connu : un entretien suivant ne peut pas descendre dessous.
        as("FLEET_MANAGER", postJson(recordJson(vehicle, null, 1_200, "Freins"))).andExpect(status().isCreated());
        expectProblem(as("FLEET_MANAGER", postJson(recordJson(vehicle, null, 1_100, "Pneus"))),
                422, "ODOMETER_INVALID");
        assertThat(recordCount()).isEqualTo(2);
    }

    /**
     * Décision du 6 décembre 2026 : un entretien daté avant la création du véhicule est refusé en 422
     * {@code ODOMETER_RECORDED_BEFORE_VEHICLE_CREATION}, sans aucune écriture (ni entretien, ni relevé, ni changement du kilométrage) ; daté de
     * l'heure exacte de la création ou après, il est accepté.
     */
    @Test
    void aMaintenanceDatedBeforeTheVehicleCreationIsRefusedAndOneDatedAtOrAfterIsAccepted() throws Exception {
        String vehicle = createVehicle("ZG-001", 1_000);
        Integer readingsBefore = jdbc.queryForObject("SELECT count(*) FROM fidju.odometer_readings", Integer.class);

        expectProblem(as("FLEET_MANAGER", postJson(recordJsonAt(vehicle, "2026-11-01T07:59:59.999Z", 1_100))),
                422, "ODOMETER_RECORDED_BEFORE_VEHICLE_CREATION")
                .andExpect(jsonPath("$.detail").value(
                        "La date du relevé est antérieure à l'enregistrement du véhicule dans FIDJU."));
        assertThat(recordCount()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.odometer_readings", Integer.class))
                .isEqualTo(readingsBefore);
        as("FLEET_MANAGER", get(VEHICLES + "/" + vehicle)).andExpect(jsonPath("$.odometerKm").value(1_000));

        // Exactement à l'heure de création : accepté.
        record(vehicle, null, "2026-11-01T08:00:00Z", 1_100);
        assertThat(recordCount()).isEqualTo(1);
        as("FLEET_MANAGER", get(VEHICLES + "/" + vehicle)).andExpect(jsonPath("$.odometerKm").value(1_100));
    }

    /**
     * Tous les relevés valides comptent (V25) : un relevé saisi au back-office, comme un relevé de service, relève le
     * kilométrage du véhicule ; l'entretien devient lui-même un relevé d'origine {@code MAINTENANCE}.
     */
    @Test
    void anOdometerBelowTheLastValidReadingIsRefusedAndTheMaintenanceBecomesAReading() throws Exception {
        String vehicle = createVehicle("ZG-001", 1_000);
        as("FLEET_MANAGER", post(VEHICLES + "/" + vehicle + "/odometer-readings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"odometerKm\":1500,\"recordedAt\":\"2026-11-08T10:00:00Z\"}"))
                .andExpect(status().isCreated());

        expectProblem(as("FLEET_MANAGER", postJson(recordJson(vehicle, null, 1_499, "Vidange"))),
                422, "ODOMETER_INVALID");
        String record = idOf(as("FLEET_MANAGER", postJson(recordJson(vehicle, null, 1_520, "Vidange")))
                .andExpect(status().isCreated()));
        as("FLEET_MANAGER", get(VEHICLES + "/" + vehicle)).andExpect(jsonPath("$.odometerKm").value(1_520));
        as("FLEET_MANAGER", get(VEHICLES + "/" + vehicle + "/odometer-readings"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].source").value("MAINTENANCE"))
                .andExpect(jsonPath("$.items[0].maintenanceRecordId").value(record))
                .andExpect(jsonPath("$.items[0].odometerKm").value(1_520))
                .andExpect(jsonPath("$.items[0].recordedAt").value("2026-11-09T10:00:00Z"))
                .andExpect(jsonPath("$.items[0].status").value("VALID"));
    }

    /**
     * Relevé concurrent et entretien : un autre relevé du véhicule (par exemple une fin de service à 1 500 km) tient le
     * verrou du véhicule quand l'entretien à 1 200 km arrive. L'entretien attend la fin de l'autre transaction, relit
     * le kilométrage validé et est refusé : il ne passe jamais sous un relevé validé avant lui.
     */
    @Test
    void aMaintenanceWaitsForAConcurrentReadingAndIsRefusedBelowIt() throws Exception {
        String vehicle = createVehicle("ZG-001", 1_000);

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (Connection reading = dataSource.getConnection()) {
            reading.setAutoCommit(false);
            raiseOdometerWithoutCommit(reading, vehicle, 1_500);

            Future<ResultActions> maintenance =
                    pool.submit(() -> as("FLEET_MANAGER", postJson(recordJson(vehicle, null, 1_200, "Vidange"))));
            // L'entretien attend le verrou du véhicule : sans lui, il lirait 1 000 km et serait accepté.
            Thread.sleep(1_000);
            assertThat(maintenance.isDone()).as("l'entretien attend la fin de l'autre relevé").isFalse();

            reading.commit();
            expectProblem(maintenance.get(30, TimeUnit.SECONDS), 422, "ODOMETER_INVALID");
        } finally {
            pool.shutdownNow();
        }
        assertThat(recordCount()).isZero();
        as("FLEET_MANAGER", get(VEHICLES + "/" + vehicle)).andExpect(jsonPath("$.odometerKm").value(1_500));
        as("FLEET_MANAGER", postJson(recordJson(vehicle, null, 1_500, "Vidange"))).andExpect(status().isCreated());
    }

    /** Relevé concurrent abandonné (annulé) pendant que l'entretien attend : l'entretien reprend sur l'ancien relevé. */
    @Test
    void aMaintenanceWaitingForAnAbandonedReadingUsesThePreviousOne() throws Exception {
        String vehicle = createVehicle("ZG-001", 1_000);

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (Connection reading = dataSource.getConnection()) {
            reading.setAutoCommit(false);
            raiseOdometerWithoutCommit(reading, vehicle, 1_500);

            Future<ResultActions> maintenance =
                    pool.submit(() -> as("FLEET_MANAGER", postJson(recordJson(vehicle, null, 1_200, "Vidange"))));
            Thread.sleep(1_000);
            assertThat(maintenance.isDone()).as("l'entretien attend la fin de l'autre relevé").isFalse();

            reading.rollback();
            maintenance.get(30, TimeUnit.SECONDS).andExpect(status().isCreated());
        } finally {
            pool.shutdownNow();
        }
        assertThat(recordCount()).isEqualTo(1);
        as("FLEET_MANAGER", get(VEHICLES + "/" + vehicle)).andExpect(jsonPath("$.odometerKm").value(1_200));
    }

    @Test
    void missingOrInvalidFieldsAreRefusedWithTheirName() throws Exception {
        String vehicle = createVehicle("ZG-001", 1_000);
        String at = "\"performedAt\":\"2026-11-09T10:00:00Z\"";

        expectValidationError(as("FLEET_MANAGER", postJson(
                "{" + at + ",\"odometerKm\":1000,\"description\":\"x\"}")), "vehicleId");
        expectValidationError(as("FLEET_MANAGER", postJson(
                "{\"vehicleId\":\"" + vehicle + "\",\"odometerKm\":1000,\"description\":\"x\"}")), "performedAt");
        expectValidationError(as("FLEET_MANAGER", postJson(
                "{\"vehicleId\":\"" + vehicle + "\"," + at + ",\"description\":\"x\"}")), "odometerKm");
        expectValidationError(as("FLEET_MANAGER", postJson(
                "{\"vehicleId\":\"" + vehicle + "\"," + at + ",\"odometerKm\":-1,\"description\":\"x\"}")),
                "odometerKm");
        expectValidationError(as("FLEET_MANAGER", postJson(
                "{\"vehicleId\":\"" + vehicle + "\"," + at + ",\"odometerKm\":10.5,\"description\":\"x\"}")),
                "odometerKm");
        expectValidationError(as("FLEET_MANAGER", postJson(
                "{\"vehicleId\":\"" + vehicle + "\"," + at + ",\"odometerKm\":1000}")), "description");
        expectValidationError(as("FLEET_MANAGER", postJson(
                "{\"vehicleId\":\"" + vehicle + "\"," + at + ",\"odometerKm\":1000,\"description\":\"   \"}")),
                "description");
        expectValidationError(as("FLEET_MANAGER", postJson(recordJson(vehicle, null, 1_000, "x".repeat(2_001)))),
                "description");
        // Date sans fuseau (ADR 0015) : refusée, pas interprétée.
        expectValidationError(as("FLEET_MANAGER", postJson("{\"vehicleId\":\"" + vehicle
                + "\",\"performedAt\":\"2026-11-09T10:00:00\",\"odometerKm\":1000,\"description\":\"x\"}")),
                "performedAt");
        expectValidationError(as("FLEET_MANAGER", postJson(
                "{\"vehicleId\":\"pas-un-uuid\"," + at + ",\"odometerKm\":1000,\"description\":\"x\"}")),
                "vehicleId");
        assertThat(recordCount()).isZero();
    }

    /** Un caractère NUL est refusé en 400 (PostgreSQL le refuserait en erreur serveur), sans être recopié. */
    @Test
    void aNulCharacterInTheDescriptionIsRefusedWith400() throws Exception {
        String vehicle = createVehicle("ZG-001", 1_000);

        expectValidationError(as("FLEET_MANAGER", postJson(recordJson(vehicle, null, 1_000, "Vidange\\u0000secret"))),
                "description")
                .andExpect(jsonPath("$.detail").value(not(containsString("secret"))));
        assertThat(recordCount()).isZero();
    }

    @Test
    void serverFieldsSentInTheBodyAreIgnored() throws Exception {
        String vehicle = createVehicle("ZG-001", 1_000);
        String forcedId = "0190d0a0-0000-7000-8000-0000000000ff";
        String forcedUser = UUID.randomUUID().toString();
        String sub = UUID.randomUUID().toString();

        String body = """
                {"id":"%s","vehicleId":"%s","performedAt":"2026-11-09T10:00:00Z","odometerKm":1000,\
                "description":"Vidange","createdAt":"2020-01-01T00:00:00Z",\
                "recordedBy":{"userId":"%s","role":"ADMIN","displayName":"Quelqu'un"}}"""
                .formatted(forcedId, vehicle, forcedUser);
        mvc.perform(post(RECORDS)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.token("fidju-backoffice", "FLEET_MANAGER").subject(sub).bearer())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(not(forcedId)))
                .andExpect(jsonPath("$.createdAt").value(not("2020-01-01T00:00:00Z")))
                .andExpect(jsonPath("$.recordedBy.userId").value(sub))
                .andExpect(jsonPath("$.recordedBy.role").value("FLEET_MANAGER"))
                .andExpect(jsonPath("$.recordedBy.displayName").value(nullValue()));
    }

    // ---------------------------------------------------------------- Idempotency-Key (facultatif)

    @Test
    void anIdempotencyKeyThatIsNotAUuidIsRefusedBeforeAnything() throws Exception {
        String vehicle = createVehicle("ZG-001", 1_000);

        expectValidationError(as("FLEET_MANAGER", postJson(recordJson(vehicle, null, 1_000, "Vidange"))
                        .header("Idempotency-Key", "pas-un-uuid")),
                "Idempotency-Key");
        assertThat(recordCount()).isZero();
    }

    /**
     * Limite connue, comme les autres routes du module (issue #115) : la clé est contrôlée mais pas mémorisée. Un renvoi
     * sur un plan ponctuel ne crée rien (plan déjà terminé) ; ailleurs, il crée un second entretien.
     */
    @Test
    void aReplayOnAOneOffPlanCreatesNoSecondRecord() throws Exception {
        String vehicle = createVehicle("ZG-001", 1_000);
        String plan = createPlan("{\"vehicleId\":\"" + vehicle + "\",\"label\":\"Pneus\",\"dueOdometerKm\":5000}");
        String key = UUID.randomUUID().toString();
        String body = recordJson(vehicle, plan, 1_000, "Pneus");

        as("FLEET_MANAGER", postJson(body).header("Idempotency-Key", key)).andExpect(status().isCreated());
        expectProblem(as("FLEET_MANAGER", postJson(body).header("Idempotency-Key", key)),
                409, "MAINTENANCE_PLAN_NOT_APPLICABLE");
        assertThat(recordCount()).isEqualTo(1);
    }

    // ---------------------------------------------------------------- historique (listMaintenanceRecords)

    @Test
    void theHistoryIsSortedByPerformedAtDescendingAndFiltered() throws Exception {
        String vehicle = createVehicle("ZG-001", 1_000);
        String other = createVehicle("ZG-002", 1_000);
        String plan = createPlan("{\"vehicleId\":\"" + vehicle + "\",\"label\":\"Vidange\",\"dueOdometerKm\":2000,"
                + "\"intervalKm\":1000}");
        // Enregistrés dans le désordre : le tri suit la date de réalisation, pas l'enregistrement.
        String march = record(vehicle, plan, "2027-03-01T08:00:00Z", 1_100);
        String january = record(vehicle, null, "2027-01-01T08:00:00Z", 1_200);
        String february = record(vehicle, plan, "2027-02-01T08:00:00Z", 1_300);
        String otherVehicle = record(other, null, "2027-02-15T08:00:00Z", 1_000);

        expectIds(get(RECORDS), march, otherVehicle, february, january);
        expectIds(get(RECORDS).param("vehicleId", vehicle), march, february, january);
        expectIds(get(RECORDS).param("vehicleId", other), otherVehicle);
        expectIds(get(RECORDS).param("maintenancePlanId", plan), march, february);
        expectIds(get(RECORDS).param("vehicleId", other).param("maintenancePlanId", plan));
        // from inclus, to exclu.
        expectIds(get(RECORDS).param("from", "2027-02-01T08:00:00Z").param("to", "2027-03-01T08:00:00Z"),
                otherVehicle, february);
        expectIds(get(RECORDS).param("vehicleId", vehicle).param("from", "2027-02-01T08:00:00.001Z"), march);
        expectIds(get(RECORDS).param("vehicleId", UUID.randomUUID().toString()));
    }

    @Test
    void theHistoryIsPagedByCursor() throws Exception {
        String vehicle = createVehicle("ZG-001", 1_000);
        String third = record(vehicle, null, "2027-01-03T08:00:00Z", 1_000);
        String first = record(vehicle, null, "2027-01-01T08:00:00Z", 1_000);
        String second = record(vehicle, null, "2027-01-02T08:00:00Z", 1_000);

        String page1 = as("FLEET_MANAGER", get(RECORDS).param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id").value(contains(third, second)))
                .andExpect(jsonPath("$.nextCursor").value(notNullValue()))
                .andReturn().getResponse().getContentAsString();
        String cursor = JsonPath.read(page1, "$.nextCursor");
        as("FLEET_MANAGER", get(RECORDS).param("limit", "2").param("cursor", cursor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id").value(contains(first)))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
    }

    @Test
    void invalidListParametersAreRefused() throws Exception {
        expectValidationError(as("FLEET_MANAGER", get(RECORDS).param("limit", "0")), "limit");
        expectValidationError(as("FLEET_MANAGER", get(RECORDS).param("limit", "101")), "limit");
        expectValidationError(as("FLEET_MANAGER", get(RECORDS).param("cursor", "illisible!")), "cursor");
        expectValidationError(as("FLEET_MANAGER", get(RECORDS)
                .param("cursor", FleetCursor.vehicle("ZG-001", UUID.randomUUID()))), "cursor");
        expectValidationError(as("FLEET_MANAGER", get(RECORDS).param("from", "hier")), "from");
        expectValidationError(as("FLEET_MANAGER", get(RECORDS).param("vehicleId", "pas-un-uuid")), "vehicleId");
    }

    @Test
    void anEmptyHistoryHasNoItemsAndNoCursor() throws Exception {
        as("ADMIN", get(RECORDS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").value(empty()))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
    }

    // ---------------------------------------------------------------- journal

    /** Journal applicatif : identifiants et {@code sub} de l'auteur, jamais la description (texte libre). */
    @Test
    void theRecordIsLoggedWithIdentifiersButNeverItsDescription(CapturedOutput output) throws Exception {
        String sub = UUID.randomUUID().toString();
        String vehicle = createVehicle("ZG-001", 1_000);
        String plan = createPlan("{\"vehicleId\":\"" + vehicle + "\",\"label\":\"Vidange\",\"dueOdometerKm\":5000}");
        String secret = "Courroie remplacée chez le garage Diatta";

        String record = idOf(mvc.perform(post(RECORDS)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.token("fidju-backoffice", "FLEET_MANAGER").subject(sub).bearer())
                        .contentType(MediaType.APPLICATION_JSON).content(recordJson(vehicle, plan, 1_000, secret)))
                .andExpect(status().isCreated()));
        as("FLEET_MANAGER", get(RECORDS)).andExpect(status().isOk());

        assertThat(output.getAll())
                .contains("Entretien " + record + " enregistré pour le véhicule " + vehicle + " (plan " + plan
                        + ") par le compte " + sub)
                .contains("Plan d'entretien " + plan + " du véhicule " + vehicle + " terminé par l'entretien " + record)
                .doesNotContain(secret);
    }

    // ---------------------------------------------------------------- outils

    private static String bearer(String role) {
        return TestTokens.tokenFor(role).bearer();
    }

    private ResultActions as(String role, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer(role)));
    }

    private static MockHttpServletRequestBuilder postJson(String body) {
        return post(RECORDS).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    /** Corps {@code MaintenanceRecordCreate} ; la description est insérée telle quelle dans le JSON. */
    private static String recordJson(String vehicleId, String planId, long odometerKm, String description) {
        return "{\"vehicleId\":\"" + vehicleId + "\""
                + (planId == null ? "" : ",\"maintenancePlanId\":\"" + planId + "\"")
                + ",\"performedAt\":\"2026-11-09T10:00:00Z\",\"odometerKm\":" + odometerKm
                + ",\"description\":\"" + description + "\"}";
    }

    private static String recordJsonAt(String vehicleId, String performedAt, long odometerKm) {
        return "{\"vehicleId\":\"" + vehicleId + "\",\"performedAt\":\"" + performedAt + "\",\"odometerKm\":"
                + odometerKm + ",\"description\":\"Vidange\"}";
    }

    private String record(String vehicleId, String planId, String performedAt, long odometerKm) throws Exception {
        String body = "{\"vehicleId\":\"" + vehicleId + "\""
                + (planId == null ? "" : ",\"maintenancePlanId\":\"" + planId + "\"")
                + ",\"performedAt\":\"" + performedAt + "\",\"odometerKm\":" + odometerKm
                + ",\"description\":\"Entretien\"}";
        return idOf(as("FLEET_MANAGER", postJson(body)).andExpect(status().isCreated()));
    }

    private String createVehicle(String plate, long odometerKm) throws Exception {
        String body = """
                {"plateNumber":"%s","model":"Bajaj RE","seatCapacity":3,"odometerKm":%d}"""
                .formatted(plate, odometerKm);
        return idOf(as("FLEET_MANAGER", post(VEHICLES).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()));
    }

    private void setVehicleStatus(String vehicleId, String status) throws Exception {
        as("FLEET_MANAGER", patch(VEHICLES + "/" + vehicleId).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"" + status + "\"}"))
                .andExpect(status().isOk());
    }

    private String createPlan(String body) throws Exception {
        return idOf(as("FLEET_MANAGER", post(PLANS).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()));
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

    /** Service ouvert sur le véhicule (module driver), inséré directement. */
    /**
     * Écriture d'un relevé telle que la fait le cœur (verrou {@code FOR UPDATE} du véhicule, puis nouveau kilométrage),
     * laissée sans validation sur la connexion donnée.
     */
    private static void raiseOdometerWithoutCommit(Connection connection, String vehicle, long odometerKm)
            throws Exception {
        try (PreparedStatement lock = connection.prepareStatement(
                "SELECT id FROM fidju.vehicles WHERE id = ? FOR UPDATE")) {
            lock.setObject(1, UUID.fromString(vehicle));
            lock.executeQuery().close();
        }
        try (PreparedStatement raise = connection.prepareStatement(
                "UPDATE fidju.vehicles SET odometer_km = ? WHERE id = ?")) {
            raise.setLong(1, odometerKm);
            raise.setObject(2, UUID.fromString(vehicle));
            raise.executeUpdate();
        }
    }

    private int recordCount() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.maintenance_records", Integer.class);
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

    /** Horloge réglable du test : prioritaire sur celle du cœur dans ce contexte. */
    @TestConfiguration(proxyBeanMethods = false)
    static class ClockConfiguration {

        @Bean
        @Primary
        MaintenancePlanApiIntegrationTests.SettableClock maintenanceRecordTestClock() {
            return new MaintenancePlanApiIntegrationTests.SettableClock();
        }
    }
}
