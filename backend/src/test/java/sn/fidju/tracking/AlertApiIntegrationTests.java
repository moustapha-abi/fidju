package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.closeTo;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.not;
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
import java.util.Map;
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
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;
import sn.fidju.tracking.AlertTestClockConfiguration.SettableClock;

/**
 * Routes de lecture des alertes ({@code listAlerts}, {@code getAlert}, L1-TRK-02, partie 1 ; nature de l'entretien
 * {@code maintenancePlanLabel}, contrat 3.6.0, L1-FLT-02) de bout en bout dans le
 * cœur : jetons signés localement et contrôles réels de la sécurité, contrôleur, service, API publiques des modules
 * Flotte et Comptes, et vraie base PostgreSQL avec PostGIS (Testcontainers).
 *
 * <p>Jeu de données de chaque test, alertes insérées directement (seul {@code TABLET_SILENT} est produit aujourd'hui ;
 * les autres types servent au filtrage par rôle), de la plus ancienne à la plus récente :
 *
 * <ul>
 *   <li>{@link #A1} {@code TABLET_SILENT} ouverte, véhicule {@link #VA}, Awa, avec sa dernière position ;
 *   <li>{@link #A2} {@code TABLET_SILENT} résolue, véhicule {@link #VB}, chauffeur inconnu de l'annuaire ;
 *   <li>{@link #A3} {@code MAINTENANCE_DUE} ouverte, véhicule {@link #VB} ;
 *   <li>{@link #A4} {@code DRIVER_LICENSE_EXPIRING} ouverte, Awa ({@code FLEET_MANAGER} et {@code ADMIN}) ;
 *   <li>{@link #A5} {@code OFF_DUTY_MOVEMENT} ouverte, véhicule {@link #VA} ({@code FLEET_MANAGER}) ;
 *   <li>{@link #A6} {@code OFF_SCHEDULE_SHIFT} ouverte, véhicule {@link #VB} ({@code FLEET_MANAGER}).
 * </ul>
 *
 * <p>Même contexte que {@link SilentTabletIntegrationTests} (délai d'essai, horloge simulée). Noms et coordonnées
 * fictifs.
 */
@SpringBootTest(properties = {
    "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
    "fidju.tracking.max-batch-size=10",
    "fidju.tracking.silent-tablet-threshold-seconds=300"
})
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class, AlertTestClockConfiguration.class})
class AlertApiIntegrationTests {

    private static final String ALERTS = "/api/v1/alerts";

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");
    private static final Set<String> READERS = Set.of("OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN");

    private static final UUID VA = UUID.fromString("0190d0a0-0000-7000-8000-00000000f101");
    private static final UUID VB = UUID.fromString("0190d0a0-0000-7000-8000-00000000f102");
    private static final UUID AWA = UUID.fromString("0190d0a0-0000-7000-8000-00000000f201");
    private static final UUID UNKNOWN_DRIVER = UUID.fromString("0190d0a0-0000-7000-8000-00000000f202");

    private static final UUID A1 = UUID.fromString("0190d0a0-0000-7000-8000-00000000f301");
    private static final UUID A2 = UUID.fromString("0190d0a0-0000-7000-8000-00000000f302");
    private static final UUID A3 = UUID.fromString("0190d0a0-0000-7000-8000-00000000f303");
    private static final UUID A4 = UUID.fromString("0190d0a0-0000-7000-8000-00000000f304");
    private static final UUID A5 = UUID.fromString("0190d0a0-0000-7000-8000-00000000f305");
    private static final UUID A6 = UUID.fromString("0190d0a0-0000-7000-8000-00000000f306");
    private static final UUID PLAN_B = UUID.fromString("0190d0a0-0000-7000-8000-00000000f401");

    private static final double LAT = 12.5643219;
    private static final double LNG = -16.2698765;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private SettableClock clock;

    private Instant t0;
    private UUID shiftA;

    @BeforeEach
    void alerts() {
        emptyTables();
        t0 = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        clock.set(t0);
        jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, fleet_number, model, seat_capacity, odometer_km,"
                + " status, created_at) VALUES (?, 'ZG-ALR-A', 'T7', 'Bajaj RE', 3, 0, 'ACTIVE', now())", VA);
        jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status,"
                + " created_at) VALUES (?, 'ZG-ALR-B', 'Bajaj RE', 3, 0, 'ACTIVE', now())", VB);
        Timestamp at = Timestamp.from(t0.minus(1, ChronoUnit.DAYS));
        jdbc.update("INSERT INTO fidju.users (id, phone_number, first_name, last_name, roles, enabled, created_at,"
                        + " created_by_id, updated_at, updated_by_id)"
                        + " VALUES (?, ?, ?, ?, ARRAY['DRIVER']::varchar(20)[], true, ?, ?, ?, ?)",
                AWA, "+221770009902", "Awa", "Badji", at, AWA, at, AWA);
        TestTablets.ensureRoleTablet(jdbc);
        shiftA = insertShift(AWA, VA);
        UUID shiftB = insertShift(UNKNOWN_DRIVER, VB);

        insertAlert(A1, "TABLET_SILENT", "OPEN", VA, AWA, shiftA, true, 60);
        insertAlert(A2, "TABLET_SILENT", "RESOLVED", VB, UNKNOWN_DRIVER, shiftB, false, 50);
        // Plan et échéance de l'alerte « entretien dû » (V26), insérés directement sans passer par le service.
        jdbc.update("INSERT INTO fidju.maintenance_plans (id, vehicle_id, label, due_odometer_km, due_date, notice_km,"
                + " active, created_at) VALUES (?, ?, 'Vidange', 5000, DATE '2026-12-01', 500, true, now())", PLAN_B, VB);
        jdbc.update("INSERT INTO fidju.alerts (id, type, status, vehicle_id, maintenance_plan_id, due_odometer_km,"
                        + " due_date, created_at) VALUES (?, 'MAINTENANCE_DUE', 'OPEN', ?, ?, 5000, DATE '2026-12-01',"
                        + " ?::timestamptz)",
                A3, VB, PLAN_B, t0.minusSeconds(40).toString());
        insertAlert(A4, "DRIVER_LICENSE_EXPIRING", "OPEN", null, AWA, null, false, 30);
        insertAlert(A5, "OFF_DUTY_MOVEMENT", "OPEN", VA, AWA, null, true, 20);
        insertAlert(A6, "OFF_SCHEDULE_SHIFT", "OPEN", VB, AWA, null, false, 10);
    }

    @AfterEach
    void emptyTables() {
        jdbc.update("DELETE FROM fidju.alerts");
        jdbc.update("DELETE FROM fidju.tracking_idempotent_requests");
        jdbc.update("DELETE FROM fidju.planned_shift_changes");
        jdbc.update("DELETE FROM fidju.planned_shifts");
        jdbc.update(
                "DELETE FROM fidju.cash_handovers WHERE shift_id IN"
                        + " (SELECT id FROM fidju.shifts WHERE vehicle_id IN (?, ?))",
                VA, VB);
        jdbc.update("DELETE FROM fidju.shifts WHERE vehicle_id IN (?, ?)", VA, VB);
        jdbc.update("DELETE FROM fidju.odometer_readings WHERE vehicle_id IN (?, ?)", VA, VB);
        jdbc.update("DELETE FROM fidju.maintenance_plans WHERE vehicle_id IN (?, ?)", VA, VB);
        jdbc.update("DELETE FROM fidju.vehicles WHERE id IN (?, ?)", VA, VB);
        jdbc.update("DELETE FROM fidju.users WHERE id = ?", AWA);
    }

    // ---------------------------------------------------------------- rôles (x-roles du contrat)

    static Stream<Arguments> readRoutesAndRoles() {
        return Stream.of(ALERTS, ALERTS + "/" + A1)
                .flatMap(route -> ALL_ROLES.stream().sorted().map(role -> Arguments.of(route, role)));
    }

    @ParameterizedTest(name = "GET {0} en {1}")
    @MethodSource("readRoutesAndRoles")
    void onlyBackOfficeRolesCanRead(String route, String role) throws Exception {
        MockHttpServletResponse response =
                mvc.perform(get(route).header(HttpHeaders.AUTHORIZATION, bearer(role))).andReturn().getResponse();

        if (READERS.contains(role)) {
            assertThat(response.getStatus()).as("%s en %s", route, role).isEqualTo(200);
        } else {
            assertThat(response.getStatus()).as("%s en %s", route, role).isEqualTo(403);
            assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("FORBIDDEN");
        }
    }

    @Test
    void aTokenIsRequired() throws Exception {
        expectProblem(mvc.perform(get(ALERTS)), 401, "UNAUTHENTICATED");
        expectProblem(mvc.perform(get(ALERTS + "/" + A1)), 401, "UNAUTHENTICATED");
    }

    // ---------------------------------------------------------------- liste, filtres et types restreints

    @Test
    void theFleetManagerSeesEveryAlertNewestFirst() throws Exception {
        as("FLEET_MANAGER", get(ALERTS))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.items[*].id").value(contains(ids(A6, A5, A4, A3, A2, A1))))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"OPERATOR", "SUPPORT"})
    void operatorAndSupportDoNotSeeTheRestrictedTypes(String role) throws Exception {
        as(role, get(ALERTS))
                .andExpect(jsonPath("$.items[*].id").value(contains(ids(A3, A2, A1))));
        // Même demandés explicitement : filtrés, sans erreur.
        as(role, get(ALERTS).param("type", "DRIVER_LICENSE_EXPIRING", "OFF_DUTY_MOVEMENT", "OFF_SCHEDULE_SHIFT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").value(empty()));
        for (UUID restricted : List.of(A4, A5, A6)) {
            expectProblem(as(role, get(ALERTS + "/" + restricted)), 404, "RESOURCE_NOT_FOUND");
        }
    }

    @Test
    void adminSeesTheDriverLicenceButNotTheDriverActivity() throws Exception {
        as("ADMIN", get(ALERTS)).andExpect(jsonPath("$.items[*].id").value(contains(ids(A4, A3, A2, A1))));
        as("ADMIN", get(ALERTS + "/" + A4)).andExpect(status().isOk());
        expectProblem(as("ADMIN", get(ALERTS + "/" + A5)), 404, "RESOURCE_NOT_FOUND");
        expectProblem(as("ADMIN", get(ALERTS + "/" + A6)), 404, "RESOURCE_NOT_FOUND");
    }

    @Test
    void filtersByStatusTypeAndVehicle() throws Exception {
        as("FLEET_MANAGER", get(ALERTS).param("status", "RESOLVED"))
                .andExpect(jsonPath("$.items[*].id").value(contains(ids(A2))));
        as("FLEET_MANAGER", get(ALERTS).param("status", "OPEN", "RESOLVED").param("type", "TABLET_SILENT"))
                .andExpect(jsonPath("$.items[*].id").value(contains(ids(A2, A1))));
        as("FLEET_MANAGER", get(ALERTS).param("vehicleId", VA.toString()))
                .andExpect(jsonPath("$.items[*].id").value(contains(ids(A5, A1))));
        as("OPERATOR", get(ALERTS).param("vehicleId", VB.toString()))
                .andExpect(jsonPath("$.items[*].id").value(contains(ids(A3, A2))));
    }

    @Test
    void pagesFollowEachOtherWithTheCursor() throws Exception {
        String first = as("FLEET_MANAGER", get(ALERTS).param("limit", "4"))
                .andExpect(jsonPath("$.items[*].id").value(contains(ids(A6, A5, A4, A3))))
                .andExpect(jsonPath("$.nextCursor").value(notNullValue()))
                .andReturn().getResponse().getContentAsString();

        String cursor = JsonPath.read(first, "$.nextCursor");
        as("FLEET_MANAGER", get(ALERTS).param("limit", "4").param("cursor", cursor))
                .andExpect(jsonPath("$.items[*].id").value(contains(ids(A2, A1))))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
    }

    @Test
    void invalidParametersAreRefused() throws Exception {
        for (Map.Entry<String, String> parameter : Map.of(
                        "limit", "0",
                        "status", "CLOSED",
                        "type", "UNKNOWN",
                        "vehicleId", "pas-un-uuid",
                        "cursor", "%%")
                .entrySet()) {
            expectProblem(as("OPERATOR", get(ALERTS).param(parameter.getKey(), parameter.getValue())), 400,
                            "VALIDATION_ERROR")
                    .andExpect(jsonPath("$.errors[0].field").value(parameter.getKey()));
        }
    }

    // ---------------------------------------------------------------- consultation

    @Test
    void anAlertCarriesItsVehicleDriverShiftAndLastKnownPosition() throws Exception {
        as("OPERATOR", get(ALERTS + "/" + A1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(A1.toString()))
                .andExpect(jsonPath("$.type").value("TABLET_SILENT"))
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.vehicle.id").value(VA.toString()))
                .andExpect(jsonPath("$.vehicle.plateNumber").value("ZG-ALR-A"))
                .andExpect(jsonPath("$.vehicle.fleetNumber").value("T7"))
                .andExpect(jsonPath("$.driver.id").value(AWA.toString()))
                .andExpect(jsonPath("$.driver.firstName").value("Awa"))
                .andExpect(jsonPath("$.driver.lastName").value("Badji"))
                .andExpect(jsonPath("$.shiftId").value(shiftA.toString()))
                .andExpect(jsonPath("$.rideId").value(nullValue()))
                .andExpect(jsonPath("$.position.lat").value(closeTo(LAT, 1e-9)))
                .andExpect(jsonPath("$.position.lng").value(closeTo(LNG, 1e-9)))
                .andExpect(jsonPath("$.positionRecordedAt").value(t0.minusSeconds(400).toString()))
                .andExpect(jsonPath("$.createdAt").value(t0.minusSeconds(60).toString()))
                .andExpect(jsonPath("$.acknowledgedAt").value(nullValue()))
                .andExpect(jsonPath("$.acknowledgedBy").value(nullValue()))
                .andExpect(jsonPath("$.resolvedAt").value(nullValue()));
    }

    @Test
    void aDriverUnknownToTheDirectoryIsLeftOut() throws Exception {
        as("SUPPORT", get(ALERTS + "/" + A2))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RESOLVED"))
                .andExpect(jsonPath("$.driver").value(nullValue()))
                .andExpect(jsonPath("$.position").value(nullValue()))
                .andExpect(jsonPath("$.resolvedAt").value(notNullValue()));
    }

    @Test
    void aMaintenanceDueAlertCarriesItsVehiclePlanAndDue() throws Exception {
        as("OPERATOR", get(ALERTS + "/" + A3))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("MAINTENANCE_DUE"))
                .andExpect(jsonPath("$.vehicle.id").value(VB.toString()))
                .andExpect(jsonPath("$.vehicle.plateNumber").value("ZG-ALR-B"))
                .andExpect(jsonPath("$.maintenancePlanId").value(PLAN_B.toString()))
                .andExpect(jsonPath("$.maintenancePlanLabel").value("Vidange"))
                .andExpect(jsonPath("$.dueOdometerKm").value(5000))
                .andExpect(jsonPath("$.dueDate").value("2026-12-01"))
                .andExpect(jsonPath("$.driver").value(nullValue()));
        // Les autres alertes ne portent ni plan ni échéance.
        as("OPERATOR", get(ALERTS + "/" + A1))
                .andExpect(jsonPath("$.maintenancePlanId").value(nullValue()))
                .andExpect(jsonPath("$.maintenancePlanLabel").value(nullValue()))
                .andExpect(jsonPath("$.dueOdometerKm").value(nullValue()))
                .andExpect(jsonPath("$.dueDate").value(nullValue()));
    }

    // ---------------------------------------------------------------- nature de l'entretien (contrat 3.6.0)

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN"})
    void everyReaderGetsTheMaintenanceLabelOnlyForTheMaintenanceDueAlert(String role) throws Exception {
        as(role, get(ALERTS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.id == '" + A3 + "')].maintenancePlanLabel").value(contains("Vidange")))
                .andExpect(jsonPath("$.items[?(@.type != 'MAINTENANCE_DUE')].maintenancePlanLabel")
                        .value(everyItem(nullValue())))
                .andExpect(jsonPath("$.items[?(@.type != 'MAINTENANCE_DUE')]").value(not(empty())));
        as(role, get(ALERTS + "/" + A3)).andExpect(jsonPath("$.maintenancePlanLabel").value("Vidange"));
        as(role, get(ALERTS + "/" + A2)).andExpect(jsonPath("$.maintenancePlanLabel").value(nullValue()));
    }

    @Test
    void theCurrentLabelOfThePlanIsRenderedNotACopyMadeAtTheOpening() throws Exception {
        String before = alertRow(A3);
        // Libellé corrigé dans le plan après l'ouverture de l'alerte (même effet que updateMaintenancePlan).
        jdbc.update("UPDATE fidju.maintenance_plans SET label = 'Vidange et filtre à huile' WHERE id = ?", PLAN_B);

        as("OPERATOR", get(ALERTS + "/" + A3))
                .andExpect(jsonPath("$.maintenancePlanLabel").value("Vidange et filtre à huile"))
                .andExpect(jsonPath("$.dueOdometerKm").value(5000))
                .andExpect(jsonPath("$.dueDate").value("2026-12-01"));
        as("SUPPORT", get(ALERTS).param("type", "MAINTENANCE_DUE"))
                .andExpect(jsonPath("$.items[*].maintenancePlanLabel").value(contains("Vidange et filtre à huile")));
        // L'alerte elle-même n'est pas touchée : aucune colonne ne recopie la nature de l'entretien.
        assertThat(alertRow(A3)).isEqualTo(before);
    }

    @Test
    void anUnknownAlertIsNotFound() throws Exception {
        expectProblem(as("OPERATOR", get(ALERTS + "/" + UUID.randomUUID())), 404, "RESOURCE_NOT_FOUND");
        expectProblem(as("OPERATOR", get(ALERTS + "/pas-un-uuid")), 404, "RESOURCE_NOT_FOUND");
    }

    // ---------------------------------------------------------------- outils

    /** Ligne de l'alerte en base, colonnes de l'échéance et de l'état, pour vérifier qu'elle n'a pas changé. */
    private String alertRow(UUID id) {
        return jdbc.queryForObject(
                "SELECT concat_ws('|', status, maintenance_plan_id, due_odometer_km, due_date, acknowledged_at,"
                        + " resolved_at) FROM fidju.alerts WHERE id = ?",
                String.class,
                id);
    }

    private static String bearer(String role) {
        return bearer(role, UUID.randomUUID());
    }

    private static String bearer(String role, UUID subject) {
        return TestTokens.tokenFor(role).subject(subject.toString()).bearer();
    }

    private ResultActions as(String role, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer(role)));
    }

    private static String[] ids(UUID... alerts) {
        return Stream.of(alerts).map(UUID::toString).toArray(String[]::new);
    }

    private static ResultActions expectProblem(ResultActions actions, int status, String code) throws Exception {
        return actions.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.type").value(
                        "https://fidju.sn/problems/" + code.toLowerCase(Locale.ROOT).replace('_', '-')));
    }

    private UUID insertShift(UUID driver, UUID vehicle) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                + " VALUES (?, ?, ?, 'OPEN', ?::timestamptz, 0)", id, driver, vehicle, t0.minusSeconds(3600).toString());
        return id;
    }

    /** Alerte insérée directement, créée {@code secondsAgo} secondes avant {@link #t0}. */
    private void insertAlert(
            UUID id, String type, String status, UUID vehicle, UUID driver, UUID shift, boolean withPosition,
            long secondsAgo) {
        Instant createdAt = t0.minusSeconds(secondsAgo);
        jdbc.update(
                "INSERT INTO fidju.alerts (id, type, status, vehicle_id, driver_id, shift_id, position,"
                        + " position_recorded_at, created_at, resolved_at) VALUES (?, ?, ?, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(?, ?), 4326)::geography, ?::timestamptz, ?::timestamptz,"
                        + " ?::timestamptz)",
                id,
                type,
                status,
                vehicle,
                driver,
                shift,
                withPosition ? LNG : null,
                withPosition ? LAT : null,
                withPosition ? t0.minusSeconds(400).toString() : null,
                createdAt.toString(),
                "RESOLVED".equals(status) ? createdAt.plusSeconds(5).toString() : null);
    }
}
