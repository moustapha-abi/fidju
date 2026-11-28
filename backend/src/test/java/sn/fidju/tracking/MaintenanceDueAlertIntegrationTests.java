package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestMaintenanceDueAlerts;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Alerte « entretien dû » au kilométrage (L1-FLT-02, partie 6a) de bout en bout dans le cœur : routes du module Flotte
 * (plans, relevés, correction, entretiens réalisés), événement {@code MaintenanceDueChanged} livré par le registre de
 * publications de Spring Modulith, écouteur {@link MaintenanceDueAlerts}, et lecture par {@code listAlerts} et
 * {@code getAlert}, sur une vraie base PostgreSQL avec PostGIS (Testcontainers).
 *
 * <p>Critère d'acceptation couvert : « Étant donné un entretien planifié, quand le kilométrage du véhicule atteint le
 * seuil […], alors une alerte « entretien dû » apparaît au back-office avec le véhicule, la nature de l'entretien et
 * l'échéance. » La nature de l'entretien est rendue dans l'alerte ({@code maintenancePlanLabel}, libellé actuel du plan,
 * contrat 3.6.0), pour tous les rôles qui voient l'alerte.
 *
 * <p>Seuils et préavis des plans : valeurs d'essai saisies par le test, aucune valeur métier. Chaque étape attend la fin
 * des livraisons de l'événement ({@link TestMaintenanceDueAlerts#awaitDeliveries}), l'écouteur étant asynchrone.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
class MaintenanceDueAlertIntegrationTests {

    private static final String ALERTS = "/api/v1/alerts";
    private static final String PLANS = "/api/v1/maintenance-plans";
    private static final String RECORDS = "/api/v1/maintenance-records";
    private static final String VEHICLES = "/api/v1/vehicles";

    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-00000000e601");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void aVehicleAt1000Km() {
        deleteAll();
        jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, fleet_number, model, seat_capacity, odometer_km,"
                + " status, created_at) VALUES (?, 'ZG-MNT-1', 'T6', 'Bajaj RE', 3, 1000, 'ACTIVE', now())", VEHICLE);
    }

    @AfterEach
    void emptyTables() {
        deleteAll();
    }

    private void deleteAll() {
        TestMaintenanceDueAlerts.awaitDeliveries(jdbc);
        jdbc.update("DELETE FROM fidju.alerts WHERE vehicle_id = ?", VEHICLE);
        jdbc.update("UPDATE fidju.maintenance_plans SET last_maintenance_record_id = NULL, completed_at = NULL"
                + " WHERE vehicle_id = ?", VEHICLE);
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings WHERE vehicle_id = ?", VEHICLE);
        jdbc.update("DELETE FROM fidju.maintenance_records WHERE vehicle_id = ?", VEHICLE);
        jdbc.update("DELETE FROM fidju.maintenance_plans WHERE vehicle_id = ?", VEHICLE);
        jdbc.update("DELETE FROM fidju.vehicles WHERE id = ?", VEHICLE);
    }

    // ---------------------------------------------------------------- ouverture

    @Test
    void enteringTheNoticeOpensOneAlertWithTheVehiclePlanAndDue() throws Exception {
        String plan = createPlan("Vidange", 5_000, 500, null);
        assertThat(maintenanceAlerts()).as("échéance hors préavis : aucune alerte").isEmpty();

        recordReading(4_400);
        assertThat(maintenanceAlerts()).as("4 400 km : encore hors du préavis de 500 km").isEmpty();

        recordReading(4_500);
        List<String> opened = maintenanceAlerts();
        assertThat(opened).as("4 500 km : entrée dans le préavis").hasSize(1);
        as("FLEET_MANAGER", get(ALERTS + "/" + opened.get(0)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("MAINTENANCE_DUE"))
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.vehicle.id").value(VEHICLE.toString()))
                .andExpect(jsonPath("$.vehicle.plateNumber").value("ZG-MNT-1"))
                .andExpect(jsonPath("$.vehicle.fleetNumber").value("T6"))
                .andExpect(jsonPath("$.maintenancePlanId").value(plan))
                .andExpect(jsonPath("$.maintenancePlanLabel").value("Vidange"))
                .andExpect(jsonPath("$.dueOdometerKm").value(5_000))
                .andExpect(jsonPath("$.dueDate").value(nullValue()))
                .andExpect(jsonPath("$.driver").value(nullValue()))
                .andExpect(jsonPath("$.createdAt").value(notNullValue()))
                .andExpect(jsonPath("$.resolvedAt").value(nullValue()));
        // Le plan, lu au back-office, donne la nature de l'entretien et son état.
        as("FLEET_MANAGER", get(PLANS + "/" + plan))
                .andExpect(jsonPath("$.label").value("Vidange"))
                .andExpect(jsonPath("$.dueStatus").value("DUE_SOON"));

        // Deuxième relevé dans le préavis, puis échéance dépassée : toujours la même alerte, sans doublon.
        recordReading(4_700);
        recordReading(5_100);
        assertThat(maintenanceAlerts()).containsExactlyElementsOf(opened);
        assertThat(alertStatus(opened.get(0))).isEqualTo("OPEN");
    }

    @Test
    void withoutNoticeTheAlertOpensAtTheDue() throws Exception {
        createPlan("Freins", 2_000, null, null);

        recordReading(1_999);
        assertThat(maintenanceAlerts()).isEmpty();

        recordReading(2_000);
        assertThat(maintenanceAlerts()).hasSize(1);
    }

    @Test
    void aPlanCreatedInsideItsNoticeOpensItsAlertAtOnce() throws Exception {
        String plan = createPlan("Pneus", 1_200, 300, null);

        List<String> opened = maintenanceAlerts();
        assertThat(opened).hasSize(1);
        as("OPERATOR", get(ALERTS + "/" + opened.get(0))).andExpect(jsonPath("$.maintenancePlanId").value(plan));
    }

    // ---------------------------------------------------------------- fermeture

    @Test
    void recordingTheMaintenanceResolvesTheAlert() throws Exception {
        String plan = createPlan("Vidange", 5_000, 500, null);
        recordReading(4_600);
        String alert = maintenanceAlerts().get(0);

        recordMaintenance(plan, 4_800);

        assertThat(alertStatus(alert)).isEqualTo("RESOLVED");
        as("FLEET_MANAGER", get(ALERTS + "/" + alert)).andExpect(jsonPath("$.resolvedAt").value(notNullValue()));
        as("FLEET_MANAGER", get(PLANS + "/" + plan)).andExpect(jsonPath("$.dueStatus").value("COMPLETED"));
        assertThat(unresolvedMaintenanceAlerts()).isEmpty();
    }

    @Test
    void aPeriodicPlanWhoseNextDueIsAlreadyInItsNoticeGetsANewAlertForTheNewDue() throws Exception {
        String plan = createPlan("Graissage", 5_000, 500, 300L);
        recordReading(4_600);
        String first = maintenanceAlerts().get(0);

        // Échéance suivante : 4 800 + 300 = 5 100 km, déjà dans le préavis de 500 km.
        recordMaintenance(plan, 4_800);

        assertThat(alertStatus(first)).isEqualTo("RESOLVED");
        List<String> unresolved = unresolvedMaintenanceAlerts();
        assertThat(unresolved).hasSize(1).doesNotContain(first);
        as("FLEET_MANAGER", get(ALERTS + "/" + unresolved.get(0)))
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.dueOdometerKm").value(5_100));
    }

    /**
     * Un entretien réalisé dans le préavis d'un plan dont la périodicité égale le préavis redonne la même échéance.
     * L'alerte du cycle précédent, ouverte ou accusée, est quand même fermée, et une nouvelle est ouverte pour le
     * nouveau cycle (cycle : dernier entretien du plan, colonne
     * {@code last_maintenance_record_id}, V26). Le relevé est à 4 500 km et non au-delà : un entretien ne peut pas être
     * saisi sous le dernier relevé valide ({@code ODOMETER_INVALID}).
     */
    @ParameterizedTest(name = "alerte accusée : {0}")
    @ValueSource(booleans = {false, true})
    void aMaintenanceThatGivesTheSameDueStillResolvesTheAlertAndOpensANewOne(boolean acknowledged) throws Exception {
        String plan = createPlan("Vidange", 5_000, 500, 500L);
        recordReading(4_500);
        List<String> opened = unresolvedMaintenanceAlerts();
        assertThat(opened).as("4 500 km : entrée dans le préavis de 500 km").hasSize(1);
        String first = opened.get(0);
        if (acknowledged) {
            acknowledge(first);
        }

        // Échéance suivante : 4 500 + 500 = 5 000 km, la même, déjà dans le préavis (véhicule à 4 500 km).
        recordMaintenance(plan, 4_500);
        String planAfter = as("FLEET_MANAGER", get(PLANS + "/" + plan))
                .andExpect(jsonPath("$.dueOdometerKm").value(5_000))
                .andExpect(jsonPath("$.dueStatus").value("DUE_SOON"))
                .andExpect(jsonPath("$.lastMaintenanceRecordId").value(notNullValue()))
                .andReturn().getResponse().getContentAsString();
        String maintenanceRecord = JsonPath.read(planAfter, "$.lastMaintenanceRecordId");

        assertThat(alertStatus(first)).as("alerte du cycle précédent").isEqualTo("RESOLVED");
        List<String> unresolved = unresolvedMaintenanceAlerts();
        assertThat(unresolved).hasSize(1).doesNotContain(first);
        String second = unresolved.get(0);
        as("FLEET_MANAGER", get(ALERTS + "/" + second))
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.maintenancePlanId").value(plan))
                .andExpect(jsonPath("$.dueOdometerKm").value(5_000))
                .andExpect(jsonPath("$.acknowledgedAt").value(nullValue()))
                .andExpect(jsonPath("$.lastMaintenanceRecordId").doesNotExist());
        assertThat(jdbc.queryForObject("SELECT last_maintenance_record_id::text FROM fidju.alerts WHERE id = ?::uuid",
                        String.class, second))
                .as("cycle de la nouvelle alerte : l'entretien réalisé")
                .isEqualTo(maintenanceRecord);
        assertThat(jdbc.queryForObject("SELECT last_maintenance_record_id::text FROM fidju.alerts WHERE id = ?::uuid",
                        String.class, first))
                .as("cycle de l'alerte ouverte avant le premier entretien")
                .isNull();

        // Relevé suivant dans le même cycle : la nouvelle alerte reste, sans doublon.
        recordReading(4_700);
        assertThat(unresolvedMaintenanceAlerts()).containsExactly(second);
        assertThat(maintenanceAlerts()).containsExactlyInAnyOrder(first, second);
    }

    @Test
    void aPeriodicPlanWhoseNextDueIsOutOfItsNoticeIsLeftWithoutAlert() throws Exception {
        String plan = createPlan("Vidange", 5_000, 500, 5_000L);
        recordReading(4_600);
        String alert = maintenanceAlerts().get(0);

        recordMaintenance(plan, 4_800);

        assertThat(alertStatus(alert)).isEqualTo("RESOLVED");
        assertThat(unresolvedMaintenanceAlerts()).isEmpty();
        as("FLEET_MANAGER", get(PLANS + "/" + plan))
                .andExpect(jsonPath("$.dueOdometerKm").value(9_800))
                .andExpect(jsonPath("$.dueStatus").value("UPCOMING"));
    }

    @Test
    void aCorrectionThatLowersTheOdometerOutOfTheNoticeResolvesTheAlert() throws Exception {
        createPlan("Vidange", 5_000, 500, null);
        String reading = recordReading(4_600);
        String alert = maintenanceAlerts().get(0);

        as("FLEET_MANAGER", postJson(VEHICLES + "/" + VEHICLE + "/odometer-readings/" + reading + "/correction",
                        "{\"odometerKm\":4000,\"reason\":\"Chiffre mal saisi\"}"))
                .andExpect(status().isCreated());
        TestMaintenanceDueAlerts.awaitDeliveries(jdbc);

        assertThat(alertStatus(alert)).isEqualTo("RESOLVED");
        assertThat(unresolvedMaintenanceAlerts()).isEmpty();
    }

    @Test
    void deactivatingThePlanResolvesTheAlert() throws Exception {
        String plan = createPlan("Vidange", 5_000, 500, null);
        recordReading(4_600);
        String alert = maintenanceAlerts().get(0);

        as("FLEET_MANAGER", patch(PLANS + "/" + plan).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"active\":false}"))
                .andExpect(status().isOk());
        TestMaintenanceDueAlerts.awaitDeliveries(jdbc);

        assertThat(alertStatus(alert)).isEqualTo("RESOLVED");

        // Un relevé suivant ne rouvre pas l'alerte d'un plan désactivé.
        recordReading(4_900);
        assertThat(unresolvedMaintenanceAlerts()).isEmpty();
    }

    @Test
    void aRenamedPlanKeepsItsAlertAndShowsItsNewLabel() throws Exception {
        String plan = createPlan("Vidange", 5_000, 500, null);
        recordReading(4_600);
        String alert = maintenanceAlerts().get(0);

        // updateMaintenancePlan sur le seul libellé : même échéance, même cycle, l'alerte reste ouverte.
        as("FLEET_MANAGER", patch(PLANS + "/" + plan).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"label\":\"Vidange et filtre à huile\"}"))
                .andExpect(status().isOk());
        TestMaintenanceDueAlerts.awaitDeliveries(jdbc);

        assertThat(maintenanceAlerts()).containsExactly(alert);
        as("OPERATOR", get(ALERTS + "/" + alert))
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.maintenancePlanLabel").value("Vidange et filtre à huile"))
                .andExpect(jsonPath("$.dueOdometerKm").value(5_000));
    }

    @Test
    void anAcknowledgedAlertIsResolvedToo() throws Exception {
        String plan = createPlan("Vidange", 5_000, 500, null);
        recordReading(4_600);
        String alert = maintenanceAlerts().get(0);
        acknowledge(alert);

        recordReading(4_700);
        assertThat(alertStatus(alert)).as("toujours due : l'alerte accusée reste, sans doublon")
                .isEqualTo("ACKNOWLEDGED");
        assertThat(maintenanceAlerts()).containsExactly(alert);

        recordMaintenance(plan, 4_800);
        assertThat(alertStatus(alert)).isEqualTo("RESOLVED");
    }

    // ---------------------------------------------------------------- visibilité par rôle

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN"})
    void everyAlertReaderSeesTheMaintenanceDueAlert(String role) throws Exception {
        createPlan("Vidange", 5_000, 500, null);
        recordReading(4_600);
        String alert = maintenanceAlerts().get(0);

        as(role, get(ALERTS).param("type", "MAINTENANCE_DUE").param("vehicleId", VEHICLE.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id").value(contains(alert)))
                .andExpect(jsonPath("$.items[*].maintenancePlanLabel").value(contains("Vidange")));
        as(role, get(ALERTS + "/" + alert))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.maintenancePlanLabel").value("Vidange"));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"PASSENGER", "DRIVER", "TABLET"})
    void otherRolesCannotReadIt(String role) throws Exception {
        createPlan("Vidange", 5_000, 500, null);
        recordReading(4_600);
        String alert = maintenanceAlerts().get(0);

        as(role, get(ALERTS).param("type", "MAINTENANCE_DUE")).andExpect(status().isForbidden());
        as(role, get(ALERTS + "/" + alert)).andExpect(status().isForbidden());
    }

    @Test
    void aVehicleWithoutPlanGetsNoAlert() throws Exception {
        recordReading(90_000);
        as("FLEET_MANAGER", get(ALERTS).param("type", "MAINTENANCE_DUE").param("vehicleId", VEHICLE.toString()))
                .andExpect(jsonPath("$.items").value(empty()));
    }

    // ---------------------------------------------------------------- contrôles en base (V26)

    @Test
    void theDatabaseRefusesASecondUnresolvedAlertAndAnAlertWithoutPlan() throws Exception {
        String plan = createPlan("Vidange", 5_000, 500, null);
        recordReading(4_600);

        assertThatThrownBy(() -> jdbc.update("INSERT INTO fidju.alerts (id, type, status, vehicle_id,"
                        + " maintenance_plan_id, due_odometer_km, created_at) VALUES (?, 'MAINTENANCE_DUE', 'OPEN', ?,"
                        + " ?::uuid, 5000, now())", UUID.randomUUID(), VEHICLE, plan))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO fidju.alerts (id, type, status, vehicle_id, created_at)"
                        + " VALUES (?, 'MAINTENANCE_DUE', 'OPEN', ?, now())", UUID.randomUUID(), VEHICLE))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO fidju.alerts (id, type, status, vehicle_id,"
                        + " maintenance_plan_id, created_at) VALUES (?, 'MAINTENANCE_DUE', 'OPEN', ?, ?::uuid, now())",
                        UUID.randomUUID(), VEHICLE, plan))
                .as("sans aucune échéance")
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(maintenanceAlerts()).hasSize(1);
    }

    // ---------------------------------------------------------------- outils

    private String createPlan(String label, long dueOdometerKm, Integer noticeKm, Long intervalKm) throws Exception {
        StringBuilder body = new StringBuilder("{\"vehicleId\":\"" + VEHICLE + "\",\"label\":\"" + label
                + "\",\"dueOdometerKm\":" + dueOdometerKm);
        if (noticeKm != null) {
            body.append(",\"noticeKm\":").append(noticeKm);
        }
        if (intervalKm != null) {
            body.append(",\"intervalKm\":").append(intervalKm);
        }
        body.append('}');
        String id = idOf(as("FLEET_MANAGER", postJson(PLANS, body.toString())).andExpect(status().isCreated()));
        TestMaintenanceDueAlerts.awaitDeliveries(jdbc);
        return id;
    }

    /** Relevé saisi par le gestionnaire, à l'heure du serveur ; rend son identifiant. */
    private String recordReading(long odometerKm) throws Exception {
        String id = idOf(as("FLEET_MANAGER", postJson(VEHICLES + "/" + VEHICLE + "/odometer-readings",
                        "{\"odometerKm\":" + odometerKm + "}"))
                .andExpect(status().isCreated()));
        TestMaintenanceDueAlerts.awaitDeliveries(jdbc);
        return id;
    }

    /** Entretien réalisé maintenant, après les relevés déjà saisis. */
    private void recordMaintenance(String plan, long odometerKm) throws Exception {
        String performedAt = Instant.now().truncatedTo(ChronoUnit.MILLIS).toString();
        as("FLEET_MANAGER", postJson(RECORDS, """
                        {"vehicleId":"%s","maintenancePlanId":"%s","performedAt":"%s","odometerKm":%d,\
                        "description":"Entretien réalisé"}"""
                        .formatted(VEHICLE, plan, performedAt, odometerKm)))
                .andExpect(status().isCreated());
        TestMaintenanceDueAlerts.awaitDeliveries(jdbc);
    }

    /** Accusé de réception par la route du contrat ({@code acknowledgeAlert}), sous le rôle {@code OPERATOR}. */
    private void acknowledge(String alertId) throws Exception {
        as("OPERATOR", post(ALERTS + "/" + alertId + "/acknowledge"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACKNOWLEDGED"));
    }

    /** Alertes « entretien dû » du véhicule, tous statuts, de la plus récente à la plus ancienne. */
    private List<String> maintenanceAlerts() throws Exception {
        String page = as("FLEET_MANAGER", get(ALERTS).param("type", "MAINTENANCE_DUE")
                        .param("vehicleId", VEHICLE.toString()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(page, "$.items[*].id");
    }

    private List<String> unresolvedMaintenanceAlerts() throws Exception {
        String page = as("FLEET_MANAGER", get(ALERTS).param("type", "MAINTENANCE_DUE")
                        .param("status", "OPEN", "ACKNOWLEDGED")
                        .param("vehicleId", VEHICLE.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(org.hamcrest.Matchers.lessThanOrEqualTo(1))))
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(page, "$.items[*].id");
    }

    private String alertStatus(String alertId) throws Exception {
        return JsonPath.read(
                as("OPERATOR", get(ALERTS + "/" + alertId)).andReturn().getResponse().getContentAsString(),
                "$.status");
    }

    private ResultActions as(String role, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(
                HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).subject(UUID.randomUUID().toString()).bearer()));
    }

    private static MockHttpServletRequestBuilder postJson(String route, String body) {
        return post(route).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static String idOf(ResultActions actions) throws Exception {
        return JsonPath.read(actions.andReturn().getResponse().getContentAsString(), "$.id");
    }
}
