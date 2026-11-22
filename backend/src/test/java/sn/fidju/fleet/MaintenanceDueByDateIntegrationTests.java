package sn.fidju.fleet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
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
 * Alerte « entretien dû » à l'échéance <b>par date</b> (L1-FLT-02, partie 6b) de bout en bout : tâche quotidienne
 * {@link MaintenanceDueByDateReevaluation} appelée par le test, événement {@code MaintenanceDueChanged} livré par le
 * registre de publications, écouteur du module {@code tracking}, lecture par {@code listAlerts} et {@code getAlert}, sur
 * une vraie base PostgreSQL avec PostGIS (Testcontainers).
 *
 * <p>Critère couvert : « Étant donné un entretien planifié, quand […] la date est atteinte, alors une alerte « entretien
 * dû » apparaît au back-office avec le véhicule, la nature de l'entretien et l'échéance. » La nature ({@code label}) se
 * lit par le plan ({@code getMaintenancePlan}), comme en partie 6a.
 *
 * <p>Horloge simulée ({@link SettableClock}) : jour de départ {@link #D0}, deux jours après la date réelle, et jamais
 * plus de 30 jours d'avance. Les tâches de reprise et de suppression des livraisons d'événements
 * ({@code EventPublicationResubmission}, une par contexte de test en cache, sur la même base) comptent les âges sur
 * l'horloge de leur contexte : avec plus d'une heure et moins de 30 jours d'écart, aucune ne reprend ni ne supprime une
 * livraison en cours d'un autre contexte, ni celles de cette classe. La passe planifiée et la passe
 * au démarrage sont désactivées dans les tests ({@code fidju.fleet.maintenance-due-by-date.enabled}). Échéances et
 * préavis : valeurs d'essai saisies par le test, aucune valeur métier.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({
    TestJwtDecoderConfiguration.class,
    TestDatabaseConfiguration.class,
    MaintenanceDueByDateIntegrationTests.ClockConfiguration.class
})
class MaintenanceDueByDateIntegrationTests {

    private static final String ALERTS = "/api/v1/alerts";
    private static final String PLANS = "/api/v1/maintenance-plans";
    private static final String RECORDS = "/api/v1/maintenance-records";

    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-00000000e6b1");

    /** Fuseau métier du cœur ({@code fidju.business-zone}). */
    private static final ZoneId DAKAR = ZoneId.of("Africa/Dakar");

    /** Jour de départ des tests (J), à Dakar : deux jours après la date réelle. */
    private static final LocalDate D0 = LocalDate.now(DAKAR).plusDays(2);

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private SettableClock clock;

    @Autowired
    private MaintenanceDueByDateReevaluation task;

    @BeforeEach
    void aVehicleWithoutPlan() {
        deleteAll();
        clock.set(at(0, "12:00"));
        jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, fleet_number, model, seat_capacity, odometer_km,"
                + " status, created_at) VALUES (?, 'ZG-MNT-6B', 'T7', 'Bajaj RE', 3, 1000, 'ACTIVE', now())", VEHICLE);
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

    // ---------------------------------------------------------------- ouverture au changement de jour

    @Test
    void aNoticeThatStartsTomorrowOpensTheAlertAtTheFirstPassOfTomorrow() throws Exception {
        // Échéance à J+10, préavis de 9 jours : dans le préavis à partir de J+1 (demain).
        String plan = createPlan("Contrôle des freins", day(10), 9, null);
        assertThat(maintenanceAlerts()).as("création : hors préavis").isEmpty();

        assertThat(runTask()).as("aujourd'hui, aucun plan dû par date").isZero();
        assertThat(maintenanceAlerts()).isEmpty();

        // Dernière milliseconde de J à Dakar : toujours pas.
        clock.set(at(0, "23:59:59.999"));
        assertThat(runTask()).isZero();
        assertThat(maintenanceAlerts()).isEmpty();

        // Passe de 00:05 à J+1.
        clock.set(at(1, "00:05"));
        assertThat(runTask()).isEqualTo(1);
        List<String> opened = maintenanceAlerts();
        assertThat(opened).as("entrée dans le préavis au changement de jour").hasSize(1);
        as("FLEET_MANAGER", get(ALERTS + "/" + opened.get(0)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("MAINTENANCE_DUE"))
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.vehicle.id").value(VEHICLE.toString()))
                .andExpect(jsonPath("$.vehicle.plateNumber").value("ZG-MNT-6B"))
                .andExpect(jsonPath("$.maintenancePlanId").value(plan))
                .andExpect(jsonPath("$.dueDate").value(day(10)))
                .andExpect(jsonPath("$.dueOdometerKm").value(nullValue()))
                .andExpect(jsonPath("$.resolvedAt").value(nullValue()));
        as("FLEET_MANAGER", get(PLANS + "/" + plan))
                .andExpect(jsonPath("$.label").value("Contrôle des freins"))
                .andExpect(jsonPath("$.dueStatus").value("DUE_SOON"));

        // Seconde passe le même jour (redémarrage du cœur) : pas de doublon.
        assertThat(runTask()).isEqualTo(1);
        assertThat(maintenanceAlerts()).containsExactlyElementsOf(opened);
        assertThat(alertStatus(opened.get(0))).isEqualTo("OPEN");
    }

    @Test
    void aPlanThatBecomesOverdueKeepsItsOpenAlert() throws Exception {
        String plan = createPlan("Vidange", day(10), 9, null);
        clock.set(at(1, "00:05"));
        runTask();
        List<String> opened = maintenanceAlerts();
        assertThat(opened).hasSize(1);

        // Jour de l'échéance : OVERDUE, toujours la même alerte ouverte.
        clock.set(at(10, "00:05"));
        assertThat(runTask()).isEqualTo(1);
        as("FLEET_MANAGER", get(PLANS + "/" + plan)).andExpect(jsonPath("$.dueStatus").value("OVERDUE"));
        assertThat(maintenanceAlerts()).containsExactlyElementsOf(opened);
        assertThat(alertStatus(opened.get(0))).isEqualTo("OPEN");

        // Jours suivants : rien de plus.
        clock.set(at(15, "00:05"));
        runTask();
        assertThat(maintenanceAlerts()).containsExactlyElementsOf(opened);
        assertThat(alertStatus(opened.get(0))).isEqualTo("OPEN");
    }

    @Test
    void withoutNoticeTheAlertOpensOnTheDueDay() throws Exception {
        createPlan("Pneus", day(2), null, null);

        clock.set(at(1, "00:05"));
        assertThat(runTask()).isZero();
        assertThat(maintenanceAlerts()).isEmpty();

        clock.set(at(2, "00:05"));
        assertThat(runTask()).isEqualTo(1);
        assertThat(maintenanceAlerts()).hasSize(1);
    }

    @Test
    void aMissedDayIsCaughtUpByTheNextPass() throws Exception {
        createPlan("Vidange", day(10), 9, null);

        // Aucune passe de J+1 à J+4 (cœur arrêté) : la passe du démarrage, à J+5, ouvre l'alerte.
        clock.set(at(5, "08:00"));
        assertThat(runTask()).isEqualTo(1);
        assertThat(maintenanceAlerts()).hasSize(1);
    }

    @Test
    void twoOverlappingPassesOpenASingleAlert() throws Exception {
        createPlan("Vidange", day(10), 9, null);
        clock.set(at(1, "00:05"));

        // Deux passes en même temps (deux instances, ou démarrage et 00:05).
        CountDownLatch start = new CountDownLatch(1);
        Callable<Integer> pass = () -> {
            start.await();
            return task.reevaluate();
        };
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> first = executor.submit(pass);
            Future<Integer> second = executor.submit(pass);
            start.countDown();
            assertThat(first.get()).isEqualTo(1);
            assertThat(second.get()).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }
        TestMaintenanceDueAlerts.awaitDeliveries(jdbc);

        assertThat(maintenanceAlerts()).hasSize(1);
        assertThat(unresolvedMaintenanceAlerts()).hasSize(1);
    }

    // ---------------------------------------------------------------- sortie de l'état dû

    @Test
    void aPlanThatLeavesTheDueStateClosesItsAlertAndIsNotReopenedByTheNextPass() throws Exception {
        // Plan périodique : tous les 30 jours.
        String plan = createPlan("Graissage", day(10), 9, 30);
        clock.set(at(2, "09:00"));
        runTask();
        String alert = maintenanceAlerts().get(0);

        // Entretien réalisé à J+2 : échéance suivante à J+32, hors du préavis.
        recordMaintenance(plan, 1_200);
        assertThat(alertStatus(alert)).isEqualTo("RESOLVED");
        as("FLEET_MANAGER", get(PLANS + "/" + plan))
                .andExpect(jsonPath("$.dueDate").value(day(32)))
                .andExpect(jsonPath("$.dueStatus").value("UPCOMING"));

        clock.set(at(3, "00:05"));
        assertThat(runTask()).isZero();
        assertThat(unresolvedMaintenanceAlerts()).isEmpty();

        // Entrée dans le préavis de l'échéance suivante (J+23) : une nouvelle alerte, pour la nouvelle échéance.
        clock.set(at(23, "00:05"));
        assertThat(runTask()).isEqualTo(1);
        List<String> unresolved = unresolvedMaintenanceAlerts();
        assertThat(unresolved).hasSize(1).doesNotContain(alert);
        as("FLEET_MANAGER", get(ALERTS + "/" + unresolved.get(0)))
                .andExpect(jsonPath("$.dueDate").value(day(32)));
    }

    @Test
    void aDeactivatedPlanClosesItsAlertAndIsIgnoredByTheNextPass() throws Exception {
        String plan = createPlan("Vidange", day(10), 9, null);
        clock.set(at(1, "00:05"));
        runTask();
        String alert = maintenanceAlerts().get(0);

        as("FLEET_MANAGER", patch(PLANS + "/" + plan).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"active\":false}"))
                .andExpect(status().isOk());
        TestMaintenanceDueAlerts.awaitDeliveries(jdbc);
        assertThat(alertStatus(alert)).isEqualTo("RESOLVED");

        clock.set(at(11, "00:05"));
        assertThat(runTask()).isZero();
        assertThat(unresolvedMaintenanceAlerts()).isEmpty();
    }

    @Test
    void aPlanByKilometreOnlyIsNotReevaluatedByThePass() throws Exception {
        as("FLEET_MANAGER", postJson(PLANS, "{\"vehicleId\":\"" + VEHICLE
                        + "\",\"label\":\"Vidange\",\"dueOdometerKm\":5000,\"noticeKm\":500,\"noticeDays\":30}"))
                .andExpect(status().isCreated());
        TestMaintenanceDueAlerts.awaitDeliveries(jdbc);

        clock.set(at(25, "00:05"));
        assertThat(runTask()).isZero();
        assertThat(maintenanceAlerts()).isEmpty();
    }

    // ---------------------------------------------------------------- outils

    /** Date à {@code days} jours de {@link #D0}, au format du contrat. */
    private static String day(int days) {
        return D0.plusDays(days).toString();
    }

    /** Instant à {@code days} jours de {@link #D0}, à l'heure {@code time} de Dakar. */
    private static Instant at(int days, String time) {
        return D0.plusDays(days).atTime(LocalTime.parse(time)).atZone(DAKAR).toInstant();
    }

    /** Une passe de la tâche, puis la fin des livraisons de l'événement. */
    private int runTask() {
        int count = task.reevaluate();
        TestMaintenanceDueAlerts.awaitDeliveries(jdbc);
        return count;
    }

    private String createPlan(String label, String dueDate, Integer noticeDays, Integer intervalDays)
            throws Exception {
        StringBuilder body = new StringBuilder(
                "{\"vehicleId\":\"" + VEHICLE + "\",\"label\":\"" + label + "\",\"dueDate\":\"" + dueDate + "\"");
        if (noticeDays != null) {
            body.append(",\"noticeDays\":").append(noticeDays);
        }
        if (intervalDays != null) {
            body.append(",\"intervalDays\":").append(intervalDays);
        }
        body.append('}');
        String id = JsonPath.read(as("FLEET_MANAGER", postJson(PLANS, body.toString()))
                        .andExpect(status().isCreated())
                        .andReturn().getResponse().getContentAsString(),
                "$.id");
        TestMaintenanceDueAlerts.awaitDeliveries(jdbc);
        return id;
    }

    /** Entretien réalisé à l'heure de l'horloge simulée. */
    private void recordMaintenance(String plan, long odometerKm) throws Exception {
        as("FLEET_MANAGER", postJson(RECORDS, """
                        {"vehicleId":"%s","maintenancePlanId":"%s","performedAt":"%s","odometerKm":%d,\
                        "description":"Entretien réalisé"}"""
                        .formatted(VEHICLE, plan, clock.instant(), odometerKm)))
                .andExpect(status().isCreated());
        TestMaintenanceDueAlerts.awaitDeliveries(jdbc);
    }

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

    /** Horloge simulée du cœur pour cette classe de test. */
    @TestConfiguration(proxyBeanMethods = false)
    static class ClockConfiguration {

        @Bean
        @Primary
        SettableClock maintenanceDueByDateTestClock() {
            return new SettableClock();
        }
    }

    /** Horloge en UTC, réglée par le test. */
    static final class SettableClock extends Clock {

        private final AtomicReference<Instant> now = new AtomicReference<>(at(0, "12:00"));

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
}
