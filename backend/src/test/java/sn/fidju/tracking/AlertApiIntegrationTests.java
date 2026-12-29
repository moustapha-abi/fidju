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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.TestTrackingSettings;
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
    "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER
})
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class, AlertTestClockConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class AlertApiIntegrationTests {

    private static final String ALERTS = "/api/v1/alerts";

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");
    private static final Set<String> READERS = Set.of("OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN");
    private static final Set<String> ACKNOWLEDGERS = Set.of("OPERATOR", "FLEET_MANAGER", "ADMIN");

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

    @Autowired
    private AlertRepository alertRepository;

    private Instant t0;
    private UUID shiftA;

    @BeforeEach
    void alerts() {
        emptyTables();
        TestTrackingSettings.set(10, 300);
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
        TestTrackingSettings.clear();
        jdbc.update("DELETE FROM fidju.alerts");
        jdbc.update("DELETE FROM fidju.tracking_idempotent_requests");
        jdbc.update("DELETE FROM fidju.planned_shift_changes");
        jdbc.update("DELETE FROM fidju.planned_shifts");
        jdbc.update(
                "DELETE FROM fidju.cash_handovers WHERE shift_id IN"
                        + " (SELECT id FROM fidju.shifts WHERE vehicle_id IN (?, ?))",
                VA, VB);
        jdbc.update("DELETE FROM fidju.shifts WHERE vehicle_id IN (?, ?)", VA, VB);
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings WHERE vehicle_id IN (?, ?)", VA, VB);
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

    // ---------------------------------------------------------------- accusé de réception (acknowledgeAlert)

    static Stream<String> allRoles() {
        return ALL_ROLES.stream().sorted();
    }

    @ParameterizedTest(name = "POST acknowledge en {0}")
    @MethodSource("allRoles")
    void onlyOperatorFleetManagerAndAdminCanAcknowledge(String role) throws Exception {
        MockHttpServletResponse response = mvc.perform(post(acknowledgeRoute(A1))
                        .header(HttpHeaders.AUTHORIZATION, bearer(role)))
                .andReturn()
                .getResponse();

        if (ACKNOWLEDGERS.contains(role)) {
            assertThat(response.getStatus()).as("acknowledge en %s", role).isEqualTo(200);
        } else {
            // SUPPORT lit les alertes mais ne les accuse pas (x-roles de acknowledgeAlert).
            assertThat(response.getStatus()).as("acknowledge en %s", role).isEqualTo(403);
            assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("FORBIDDEN");
            assertThat(alertStatus(A1)).isEqualTo("OPEN");
        }
    }

    @Test
    void supportIsRefusedBeforeTheBodyAndTheKeyAreRead() throws Exception {
        // Corps illisible et clé qui n'est pas un UUID : le refus du rôle passe avant toute lecture.
        expectProblem(as("SUPPORT", post(acknowledgeRoute(A1))
                                .header("Idempotency-Key", "pas-un-uuid")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"comment\":")),
                403, "FORBIDDEN");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.tracking_idempotent_requests", Integer.class))
                .isZero();
        assertThat(alertStatus(A1)).isEqualTo("OPEN");
    }

    @Test
    void acknowledgingRequiresAToken() throws Exception {
        expectProblem(mvc.perform(post(acknowledgeRoute(A1))), 401, "UNAUTHENTICATED");
        assertThat(alertStatus(A1)).isEqualTo("OPEN");
    }

    @Test
    void anOpenAlertIsAcknowledgedWithItsAuthorTimeAndComment(CapturedOutput output) throws Exception {
        UUID operator = UUID.randomUUID();
        String comment = "Chauffeur joint par téléphone : tablette éteinte, il la rallume.";

        mvc.perform(acknowledge(A1, operator, "OPERATOR").content(commentBody(comment)))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andExpect(jsonPath("$.id").value(A1.toString()))
                .andExpect(jsonPath("$.type").value("TABLET_SILENT"))
                .andExpect(jsonPath("$.status").value("ACKNOWLEDGED"))
                .andExpect(jsonPath("$.acknowledgedAt").value(t0.toString()))
                .andExpect(jsonPath("$.acknowledgedBy.userId").value(operator.toString()))
                .andExpect(jsonPath("$.acknowledgedBy.role").value("OPERATOR"))
                .andExpect(jsonPath("$.acknowledgedBy.displayName").value(nullValue()))
                .andExpect(jsonPath("$.acknowledgementComment").value(comment))
                .andExpect(jsonPath("$.resolvedAt").value(nullValue()))
                .andExpect(jsonPath("$.vehicle.id").value(VA.toString()))
                .andExpect(jsonPath("$.driver.firstName").value("Awa"));

        // Journalisé en base : statut, auteur, rôle et heure UTC du serveur.
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT status, acknowledged_at, acknowledged_by_id, acknowledged_by_role, acknowledgement_comment"
                        + " FROM fidju.alerts WHERE id = ?",
                A1);
        assertThat(row.get("status")).isEqualTo("ACKNOWLEDGED");
        assertThat(((Timestamp) row.get("acknowledged_at")).toInstant()).isEqualTo(t0);
        assertThat(row.get("acknowledged_by_id")).isEqualTo(operator);
        assertThat(row.get("acknowledged_by_role")).isEqualTo("OPERATOR");
        assertThat(row.get("acknowledgement_comment")).isEqualTo(comment);

        // Relu par getAlert, comme par le back-office.
        as("SUPPORT", get(ALERTS + "/" + A1))
                .andExpect(jsonPath("$.status").value("ACKNOWLEDGED"))
                .andExpect(jsonPath("$.acknowledgedBy.userId").value(operator.toString()))
                .andExpect(jsonPath("$.acknowledgementComment").value(comment));

        // Le journal cite l'alerte et l'auteur, jamais le commentaire.
        assertThat(output.getAll()).contains("Alerte " + A1 + " (TABLET_SILENT) accusée par le compte " + operator);
        assertThat(output.getAll()).doesNotContain("tablette éteinte");
    }

    @Test
    void theBodyIsOptional() throws Exception {
        mvc.perform(post(acknowledgeRoute(A3)).header(HttpHeaders.AUTHORIZATION, bearer("FLEET_MANAGER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACKNOWLEDGED"))
                .andExpect(jsonPath("$.acknowledgedBy.role").value("FLEET_MANAGER"))
                .andExpect(jsonPath("$.acknowledgementComment").value(nullValue()))
                .andExpect(jsonPath("$.maintenancePlanLabel").value("Vidange"));
        // Corps vide, ou commentaire fait seulement d'espaces : pas de commentaire.
        as("ADMIN", post(acknowledgeRoute(A1)).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acknowledgedBy.role").value("ADMIN"))
                .andExpect(jsonPath("$.acknowledgementComment").value(nullValue()));
        as("FLEET_MANAGER", post(acknowledgeRoute(A5)).contentType(MediaType.APPLICATION_JSON)
                        .content(commentBody("   ")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acknowledgementComment").value(nullValue()));
    }

    @Test
    void anAlreadyAcknowledgedAlertIsRefused() throws Exception {
        UUID first = UUID.randomUUID();
        mvc.perform(acknowledge(A1, first, "OPERATOR").content(commentBody("Premier")))
                .andExpect(status().isOk());
        String before = acknowledgementRow(A1);

        expectProblem(mvc.perform(acknowledge(A1, UUID.randomUUID(), "FLEET_MANAGER").content(commentBody("Second"))),
                        409, "ALERT_ALREADY_ACKNOWLEDGED")
                .andExpect(jsonPath("$.detail").value(AlertException.ALREADY_ACKNOWLEDGED));
        // Le même auteur non plus ne peut pas accuser deux fois (sans clé d'idempotence).
        expectProblem(mvc.perform(acknowledge(A1, first, "OPERATOR")), 409, "ALERT_ALREADY_ACKNOWLEDGED");

        assertThat(acknowledgementRow(A1)).isEqualTo(before).contains(first.toString()).contains("Premier");
    }

    @Test
    void aResolvedAlertCannotBeAcknowledged() throws Exception {
        String before = acknowledgementRow(A2);

        expectProblem(as("OPERATOR", post(acknowledgeRoute(A2))), 409, "ALERT_ALREADY_ACKNOWLEDGED")
                .andExpect(jsonPath("$.detail").value(AlertException.ALREADY_RESOLVED));

        assertThat(acknowledgementRow(A2)).isEqualTo(before);
        assertThat(alertStatus(A2)).isEqualTo("RESOLVED");
    }

    @Test
    void restrictedTypesAreAcknowledgedOnlyByTheirRoles() throws Exception {
        // OPERATOR : aucun type restreint ; ADMIN : le permis seulement ; rendu 404, comme getAlert.
        for (UUID restricted : List.of(A4, A5, A6)) {
            expectProblem(as("OPERATOR", post(acknowledgeRoute(restricted))), 404, "RESOURCE_NOT_FOUND");
        }
        expectProblem(as("ADMIN", post(acknowledgeRoute(A5))), 404, "RESOURCE_NOT_FOUND");
        expectProblem(as("ADMIN", post(acknowledgeRoute(A6))), 404, "RESOURCE_NOT_FOUND");
        // Un appelant OPERATOR et SUPPORT ne voit pas davantage le permis.
        expectProblem(mvc.perform(post(acknowledgeRoute(A4))
                        .header(HttpHeaders.AUTHORIZATION, bearerWithRoles("OPERATOR", "SUPPORT"))),
                404, "RESOURCE_NOT_FOUND");
        for (UUID restricted : List.of(A4, A5, A6)) {
            assertThat(alertStatus(restricted)).isEqualTo("OPEN");
        }

        as("ADMIN", post(acknowledgeRoute(A4)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acknowledgedBy.role").value("ADMIN"));
        as("FLEET_MANAGER", post(acknowledgeRoute(A5)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acknowledgedBy.role").value("FLEET_MANAGER"));
        // Plusieurs rôles : le rôle retenu comme auteur est celui qui autorise l'accusé (FLEET_MANAGER ici, pas ADMIN).
        mvc.perform(post(acknowledgeRoute(A6))
                        .header(HttpHeaders.AUTHORIZATION, bearerWithRoles("ADMIN", "FLEET_MANAGER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acknowledgedBy.role").value("FLEET_MANAGER"));
    }

    @Test
    void anUnknownAlertCannotBeAcknowledged() throws Exception {
        expectProblem(as("OPERATOR", post(acknowledgeRoute(UUID.randomUUID()))), 404, "RESOURCE_NOT_FOUND");
        expectProblem(as("OPERATOR", post(ALERTS + "/pas-un-uuid/acknowledge")), 404, "RESOURCE_NOT_FOUND");
    }

    @Test
    void theCommentIsLimitedTo1000Characters() throws Exception {
        expectProblem(as("OPERATOR", post(acknowledgeRoute(A1)).contentType(MediaType.APPLICATION_JSON)
                                .content(commentBody("a".repeat(1001)))),
                        400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("comment"))
                .andExpect(jsonPath("$.detail").value(not(org.hamcrest.Matchers.containsString("aaaa"))));
        expectProblem(as("OPERATOR", post(acknowledgeRoute(A1)).contentType(MediaType.APPLICATION_JSON)
                                .content("{\"comment\":\"ligne\\u0007\"}")),
                        400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("comment"));
        expectProblem(as("OPERATOR", post(acknowledgeRoute(A1)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"comment\":")), 400, "VALIDATION_ERROR");
        assertThat(alertStatus(A1)).isEqualTo("OPEN");

        // 1000 caractères Unicode, dont des caractères hors du plan de base (deux unités UTF-16 chacun) : admis.
        String longest = "é".repeat(500) + "🛺".repeat(500);
        as("OPERATOR", post(acknowledgeRoute(A1)).contentType(MediaType.APPLICATION_JSON).content(commentBody(longest)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acknowledgementComment").value(longest));
    }

    @Test
    void aReplayWithTheSameKeyReturnsTheStoredResponse() throws Exception {
        UUID operator = UUID.randomUUID();
        UUID key = UUID.randomUUID();
        String first = mvc.perform(acknowledge(A1, operator, "OPERATOR")
                        .header("Idempotency-Key", key.toString())
                        .content(commentBody("Pris en charge")))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andReturn().getResponse().getContentAsString();
        String row = acknowledgementRow(A1);
        clock.advance(Duration.ofMinutes(1));

        // Rejeu (renvoi depuis le back-office) : même réponse, rien n'est retraité.
        String replayed = mvc.perform(acknowledge(A1, operator, "OPERATOR")
                        .header("Idempotency-Key", key.toString())
                        .content(commentBody("Pris en charge")))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<String>read(replayed, "$.acknowledgedAt")).isEqualTo(t0.toString());
        assertThat(JsonPath.<String>read(replayed, "$.status")).isEqualTo(JsonPath.<String>read(first, "$.status"));
        assertThat(JsonPath.<String>read(replayed, "$.acknowledgementComment")).isEqualTo("Pris en charge");
        assertThat(acknowledgementRow(A1)).isEqualTo(row);

        // Même clé, autre commentaire : 422, rien n'est traité.
        expectProblem(mvc.perform(acknowledge(A1, operator, "OPERATOR")
                                .header("Idempotency-Key", key.toString())
                                .content(commentBody("Autre"))),
                422, "IDEMPOTENCY_KEY_REUSED");
        // Même clé, autre alerte : 422 aussi.
        expectProblem(mvc.perform(acknowledge(A3, operator, "OPERATOR").header("Idempotency-Key", key.toString())),
                422, "IDEMPOTENCY_KEY_REUSED");
        assertThat(alertStatus(A3)).isEqualTo("OPEN");

        // La clé est rattachée à l'appelant : la même clé d'un autre compte est une autre requête.
        expectProblem(mvc.perform(acknowledge(A1, UUID.randomUUID(), "OPERATOR")
                                .header("Idempotency-Key", key.toString())
                                .content(commentBody("Pris en charge"))),
                409, "ALERT_ALREADY_ACKNOWLEDGED");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.tracking_idempotent_requests WHERE idempotency_key = ?",
                        Integer.class, key))
                .isEqualTo(2);
    }

    @Test
    void aStoredRefusalIsReplayedToo() throws Exception {
        UUID operator = UUID.randomUUID();
        UUID key = UUID.randomUUID();
        expectProblem(mvc.perform(acknowledge(A2, operator, "OPERATOR").header("Idempotency-Key", key.toString())),
                        409, "ALERT_ALREADY_ACKNOWLEDGED")
                .andExpect(header().doesNotExist("Idempotent-Replayed"));
        expectProblem(mvc.perform(acknowledge(A2, operator, "OPERATOR").header("Idempotency-Key", key.toString())),
                        409, "ALERT_ALREADY_ACKNOWLEDGED")
                .andExpect(header().string("Idempotent-Replayed", "true"));
    }

    @Test
    void aReplayRechecksTheTypeRightsWithTheCurrentRoles() throws Exception {
        UUID manager = UUID.randomUUID();
        UUID key = UUID.randomUUID();
        mvc.perform(acknowledge(A5, manager, "FLEET_MANAGER")
                        .header("Idempotency-Key", key.toString())
                        .content(commentBody("Vu")))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Idempotent-Replayed"));
        String row = acknowledgementRow(A5);
        String stored = storedResponse(key);

        // Même compte, rôle FLEET_MANAGER retiré, OPERATOR gardé : l'alerte OFF_DUTY_MOVEMENT ne lui est plus
        // accessible, la réponse mémorisée (position, nom du chauffeur) n'est pas restituée.
        expectProblem(mvc.perform(acknowledge(A5, manager, "OPERATOR")
                                .header("Idempotency-Key", key.toString())
                                .content(commentBody("Vu"))),
                        404, "RESOURCE_NOT_FOUND")
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andExpect(jsonPath("$.acknowledgedBy").doesNotExist());
        assertThat(acknowledgementRow(A5)).isEqualTo(row);
        assertThat(storedResponse(key)).isEqualTo(stored);

        // Rôle rendu : le rejeu restitue de nouveau la réponse mémorisée.
        mvc.perform(acknowledge(A5, manager, "FLEET_MANAGER")
                        .header("Idempotency-Key", key.toString())
                        .content(commentBody("Vu")))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.id").value(A5.toString()))
                .andExpect(jsonPath("$.acknowledgedBy.role").value("FLEET_MANAGER"));
        assertThat(acknowledgementRow(A5)).isEqualTo(row);
    }

    @Test
    void anInvalidIdempotencyKeyIsRefused() throws Exception {
        expectProblem(as("OPERATOR", post(acknowledgeRoute(A1)).header("Idempotency-Key", "pas-un-uuid")),
                        400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("Idempotency-Key"));
        // Commentaire invalide avec une clé : refusé avant la clé, rien n'est mémorisé.
        expectProblem(as("OPERATOR", post(acknowledgeRoute(A1)).header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(commentBody("a".repeat(1001)))),
                400, "VALIDATION_ERROR");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.tracking_idempotent_requests", Integer.class))
                .isZero();
        assertThat(alertStatus(A1)).isEqualTo("OPEN");
    }

    @Test
    void twoSimultaneousAcknowledgementsGiveOneSuccessAndOneConflict() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<MockHttpServletResponse>> calls = Stream.of("OPERATOR", "FLEET_MANAGER")
                    .map(role -> pool.submit(() -> {
                        start.await();
                        return mvc.perform(acknowledge(A1, UUID.randomUUID(), role)).andReturn().getResponse();
                    }))
                    .toList();
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<MockHttpServletResponse> call : calls) {
                statuses.add(call.get(30, TimeUnit.SECONDS).getStatus());
            }
            assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        } finally {
            pool.shutdownNow();
        }
        assertThat(alertStatus(A1)).isEqualTo("ACKNOWLEDGED");
    }

    @Test
    void theConditionalUpdateAcknowledgesOnlyAnOpenAlert() {
        UUID author = UUID.randomUUID();
        assertThat(alertRepository.acknowledge(A1, t0, author, "OPERATOR", null)).isTrue();
        // Deuxième mise à jour : l'alerte n'est plus OPEN, rien n'est modifié.
        assertThat(alertRepository.acknowledge(A1, t0.plusSeconds(5), UUID.randomUUID(), "ADMIN", "x")).isFalse();
        assertThat(alertRepository.acknowledge(A2, t0, author, "OPERATOR", null)).isFalse();
        assertThat(acknowledgementRow(A1)).contains(author.toString()).doesNotContain("ADMIN");
    }

    // ---------------------------------------------------------------- outils

    /** Jeton du back-office qui porte plusieurs rôles du contrat. */
    private static String bearerWithRoles(String... roles) {
        return TestTokens.tokenFor(roles[0])
                .claim("realm_access", Map.of("roles", List.of(roles)))
                .subject(UUID.randomUUID().toString())
                .bearer();
    }

    private static String acknowledgeRoute(UUID alert) {
        return ALERTS + "/" + alert + "/acknowledge";
    }

    /** Accusé de réception de {@code alert} par le compte {@code subject}, sous le rôle {@code role}, corps JSON. */
    private static MockHttpServletRequestBuilder acknowledge(UUID alert, UUID subject, String role) {
        return post(acknowledgeRoute(alert))
                .header(HttpHeaders.AUTHORIZATION, bearer(role, subject))
                .contentType(MediaType.APPLICATION_JSON);
    }

    private static String commentBody(String comment) {
        return "{\"comment\":\"" + comment + "\"}";
    }

    private String alertStatus(UUID id) {
        return jdbc.queryForObject("SELECT status FROM fidju.alerts WHERE id = ?", String.class, id);
    }

    /** Colonnes de l'accusé de réception et de l'état, pour vérifier qu'elles n'ont pas changé. */
    private String acknowledgementRow(UUID id) {
        return jdbc.queryForObject(
                "SELECT concat_ws('|', status, acknowledged_at, acknowledged_by_id, acknowledged_by_role,"
                        + " acknowledgement_comment, resolved_at) FROM fidju.alerts WHERE id = ?",
                String.class,
                id);
    }

    /** Réponse mémorisée pour cette clé (code et corps), pour vérifier qu'elle n'a pas changé. */
    private String storedResponse(UUID key) {
        return jdbc.queryForObject(
                "SELECT concat_ws('|', response_status, response_body) FROM fidju.tracking_idempotent_requests"
                        + " WHERE idempotency_key = ?",
                String.class,
                key);
    }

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
                        + " position_recorded_at, created_at, resolved_at, driver_document_id, due_date)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ST_SetSRID(ST_MakePoint(?, ?), 4326)::geography, ?::timestamptz,"
                        + " ?::timestamptz, ?::timestamptz, ?::uuid, ?::date)",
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
                "RESOLVED".equals(status) ? createdAt.plusSeconds(5).toString() : null,
                // Une alerte de permis porte sa pièce et sa date d'expiration (V76).
                "DRIVER_LICENSE_EXPIRING".equals(type) ? UUID.randomUUID().toString() : null,
                "DRIVER_LICENSE_EXPIRING".equals(type) ? "2026-12-01" : null);
    }
}
