package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.TestTrackingSettings;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * {@code closeShiftByManager} (L1-DRV-01 et L1-TRK-01, issue #735, ADR 0021, contrat 3.27.0) de bout en bout dans le
 * cœur : jetons signés localement et contrôles réels de la sécurité, contrôleur, idempotence, service, module Flotte et
 * vraie base PostgreSQL (Testcontainers).
 *
 * <p>Chaque test part de tables vides, avec deux véhicules actifs (la tablette du premier), un chauffeur en service sur
 * le premier et un gestionnaire ; il les laisse vides. <strong>Données de test fictives</strong> : aucune donnée de
 * passager n'existe, les courses sont hélées.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class ShiftManagerCloseApiIntegrationTests {

    private static final String KEY = "Idempotency-Key";
    private static final Duration DELIVERY_WAIT = Duration.ofSeconds(20);

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-000000000b01");
    private static final UUID V2 = UUID.fromString("0190d0a0-0000-7000-8000-000000000b02");
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-000000000b11");

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DriverAvailability availability;

    private UUID driver;
    private UUID manager;
    private UUID shift;

    @BeforeEach
    void oneDriverOnShift() {
        emptyTables();
        TestTrackingSettings.set(10);
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
        insertVehicle(V1, "ZG-961", 1000);
        insertVehicle(V2, "ZG-962", 2000);
        TestTablets.insert(jdbc, T1, V1);
        TestTablets.ensureRoleTablet(jdbc);
        driver = UUID.randomUUID();
        manager = UUID.randomUUID();
        shift = insertOpenShift(driver, V1, 1000);
    }

    @AfterEach
    void leaveNoRidePaymentNorHandover() {
        await().atMost(DELIVERY_WAIT).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.event_publication p WHERE EXISTS (SELECT 1 FROM fidju.rides r"
                                + " WHERE p.serialized_event LIKE '%' || r.id::text || '%')",
                        Integer.class))
                .isZero());
        emptyTables();
        TestTrackingSettings.clear();
    }

    private void emptyTables() {
        jdbc.update("DELETE FROM fidju.payment_idempotent_requests");
        jdbc.update("DELETE FROM fidju.payments");
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        jdbc.update("DELETE FROM fidju.ride_idempotent_requests");
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        // Alertes, positions et zones référencent véhicules et services : supprimées avant eux.
        jdbc.update("DELETE FROM fidju.alerts");
        jdbc.update("DELETE FROM fidju.zones");
        jdbc.update("DELETE FROM fidju.vehicle_positions");
        jdbc.update("DELETE FROM fidju.tracking_idempotent_requests");
        jdbc.update("DELETE FROM fidju.planned_shift_changes");
        jdbc.update("DELETE FROM fidju.planned_shifts");
        jdbc.update("DELETE FROM fidju.shifts");
    }

    // ---------------------------------------------------------------- rôles (x-roles [FLEET_MANAGER])

    @Test
    void theRouteRequiresAToken() throws Exception {
        mvc.perform(post(closePath(shift)).contentType(MediaType.APPLICATION_JSON).content(body(1010)))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        assertShiftUntouched(shift);
    }

    static Stream<String> allRoles() {
        return ALL_ROLES.stream().sorted();
    }

    static Stream<String> rolesOtherThanTheManager() {
        return ALL_ROLES.stream().filter(role -> !role.equals("FLEET_MANAGER")).sorted();
    }

    /** Seul {@code FLEET_MANAGER} ferme ; chaque autre rôle reçoit {@code 403} et rien n'est écrit. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("allRoles")
    void onlyTheFleetManagerCloses(String role) throws Exception {
        MockHttpServletRequestBuilder request = post(closePath(shift))
                .header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).subject(manager.toString()).bearer())
                .header(KEY, UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(1010));
        var response = mvc.perform(request).andReturn().getResponse();

        if (role.equals("FLEET_MANAGER")) {
            assertThat(response.getStatus()).isEqualTo(200);
            assertThat(shiftStatus(shift)).isEqualTo("CLOSED");
        } else {
            assertThat(response.getStatus()).as(role).isEqualTo(403);
            assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("FORBIDDEN");
            assertShiftUntouched(shift);
        }
    }

    /** Refus au filtre, avant toute lecture du corps et de la clé : un corps illisible et une clé invalide n'y changent rien. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("rolesOtherThanTheManager")
    void otherRolesAreRefusedBeforeTheBodyAndTheKeyAreRead(String role) throws Exception {
        var response = mvc.perform(post(closePath(shift))
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.tokenFor(role).subject(manager.toString()).bearer())
                        .header(KEY, "pas-un-uuid")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{pas du json"))
                .andReturn().getResponse();

        assertThat(response.getStatus()).as(role).isEqualTo(403);
        assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("FORBIDDEN");
        assertShiftUntouched(shift);
        assertThat(count("driver_idempotent_requests")).isZero();
    }

    /** {@code ADMIN} n'est pas admis, quelle que soit la méthode et le sous-chemin : refus au filtre. */
    @Test
    void anAdminIsRefusedOnEveryMethodAndSubPathOfTheCloseRoute() throws Exception {
        String admin = bearerOf("ADMIN");
        for (MockHttpServletRequestBuilder request : List.of(
                put(closePath(shift)),
                post(closePath(shift) + "/"),
                post(closePath(shift) + "/x"))) {
            var response = mvc.perform(request
                            .header(HttpHeaders.AUTHORIZATION, admin)
                            .header(KEY, UUID.randomUUID().toString())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body(1010)))
                    .andReturn().getResponse();
            assertThat(response.getStatus()).isEqualTo(403);
            assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("FORBIDDEN");
        }
        assertShiftUntouched(shift);
    }

    /** Le chauffeur du service, depuis la tablette de son véhicule, ne ferme pas son service par cette route. */
    @Test
    void theDriverOfTheShiftCannotUseTheManagerRoute() throws Exception {
        mvc.perform(post(closePath(shift))
                        .header(HttpHeaders.AUTHORIZATION, driverBearer())
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(1010)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        assertShiftUntouched(shift);
    }

    // ---------------------------------------------------------------- effets

    @Test
    void theManagerClosesTheForgottenShiftWithTheEffectsOfCloseShift(CapturedOutput output) throws Exception {
        Instant before = Instant.now().truncatedTo(ChronoUnit.MILLIS);

        // occurredAt n'est pas un champ du corps : il est ignoré, l'heure de fin est celle du serveur.
        String response = closeAsManager(shift, UUID.randomUUID(),
                        "{\"endOdometerKm\":1050,\"occurredAt\":\"2026-11-05T10:00:00Z\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shift.id").value(shift.toString()))
                .andExpect(jsonPath("$.shift.driverId").value(driver.toString()))
                .andExpect(jsonPath("$.shift.status").value("CLOSED"))
                .andExpect(jsonPath("$.shift.endOdometerKm").value(1050))
                .andExpect(jsonPath("$.shift.closedByRole").value("FLEET_MANAGER"))
                .andExpect(jsonPath("$.shift.currentRideId").value(nullValue()))
                .andExpect(jsonPath("$.cashHandoverId").isNotEmpty())
                .andExpect(jsonPath("$.cashCollectedXof").value(0))
                .andReturn().getResponse().getContentAsString();
        Instant after = Instant.now();

        // Heure de réception par le serveur, jamais une heure saisie.
        Instant endedAt = Instant.parse(JsonPath.read(response, "$.shift.endedAt"));
        assertThat(endedAt).isBetween(before, after);
        assertThat(column("ended_at", Timestamp.class).toInstant()).isEqualTo(endedAt);
        assertThat(column("end_occurred_at", Timestamp.class)).isNull();
        assertThat(column("end_odometer_km", Long.class)).isEqualTo(1050L);

        // Auteur de la fermeture : rôle et compte du gestionnaire, rendu par aucune lecture.
        assertThat(column("closed_by_role", String.class)).isEqualTo("FLEET_MANAGER");
        assertThat(column("closed_by_user_id", UUID.class)).isEqualTo(manager);
        assertThat(response).doesNotContain(manager.toString()).doesNotContain("closedByUserId");

        // Relevé de fin de service, auteur le gestionnaire ; kilométrage du véhicule mis à jour.
        Map<String, Object> reading = jdbc.queryForMap(
                "SELECT odometer_km, recorded_by_user_id, recorded_by_role, status FROM fidju.odometer_readings"
                        + " WHERE shift_id = ? AND source = 'SHIFT_END'",
                shift);
        assertThat(((Number) reading.get("odometer_km")).longValue()).isEqualTo(1050L);
        assertThat(reading.get("recorded_by_user_id")).isEqualTo(manager);
        assertThat(reading.get("recorded_by_role")).isEqualTo("FLEET_MANAGER");
        assertThat(reading.get("status")).isEqualTo("VALID");
        assertThat(jdbc.queryForObject("SELECT odometer_km FROM fidju.vehicles WHERE id = ?", Long.class, V1))
                .isEqualTo(1050L);

        // Remise de caisse créée, à valider, même à montant nul.
        Map<String, Object> handover = jdbc.queryForMap(
                "SELECT id, status, expected_amount_xof, cash_ride_count, driver_id FROM fidju.cash_handovers"
                        + " WHERE shift_id = ?",
                shift);
        assertThat(handover.get("id").toString()).isEqualTo(JsonPath.read(response, "$.cashHandoverId"));
        assertThat(handover.get("status")).isEqualTo("PENDING_VALIDATION");
        assertThat(((Number) handover.get("expected_amount_xof")).longValue()).isZero();
        assertThat(((Number) handover.get("cash_ride_count")).intValue()).isZero();
        assertThat(handover.get("driver_id")).isEqualTo(driver);

        // Le chauffeur n'est plus en service : plus de service ouvert, plus disponible, véhicule libre.
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.shifts WHERE driver_id = ? AND status = 'OPEN'",
                        Integer.class,
                        driver))
                .isZero();
        assertThat(availability.availableDrivers()).noneMatch(available -> driver.equals(available.driverId()));
        assertThat(availability.dutyOfVehicles(List.of(V1))).isEmpty();
        UUID nextDriver = UUID.randomUUID();
        insertOpenShift(nextDriver, V1, 1050);

        // Journal : auteur, rôle, heure et service ; ni nom, ni matricule, ni numéro, ni position.
        String line = output.getAll()
                .lines()
                .filter(l -> l.contains("fermé par le compte"))
                .map(l -> l.substring(l.indexOf("Service ")))
                .findFirst()
                .orElseThrow();
        assertThat(line)
                .contains(shift.toString(), manager.toString(), "FLEET_MANAGER", endedAt.toString())
                .doesNotContain("ZG-961")
                .doesNotContain(driver.toString());
    }

    @Test
    void theHandoverCountsTheCashAlreadyCollected() throws Exception {
        UUID ride = insertRide("TERMINEE", driver, V1, shift, null);
        cashPayment(ride, 500).andExpect(status().isCreated());

        closeAsManager(shift, null, body(1010))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cashCollectedXof").value(500));

        Map<String, Object> handover = jdbc.queryForMap(
                "SELECT status, expected_amount_xof, cash_ride_count FROM fidju.cash_handovers WHERE shift_id = ?",
                shift);
        assertThat(handover.get("status")).isEqualTo("PENDING_VALIDATION");
        assertThat(((Number) handover.get("expected_amount_xof")).longValue()).isEqualTo(500L);
        assertThat(((Number) handover.get("cash_ride_count")).intValue()).isEqualTo(1);
    }

    /** Le kilométrage égal au dernier relevé valide du véhicule est accepté (contrat). */
    @Test
    void anEndOdometerEqualToTheLastReadingIsAccepted() throws Exception {
        closeAsManager(shift, null, body(1000))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shift.endOdometerKm").value(1000));
    }

    @Test
    void everyReadOfTheShiftGivesTheClosingRoleAndNeverTheManager() throws Exception {
        // Service ouvert : aucun auteur de fermeture.
        mvc.perform(get("/api/v1/driver/shifts/current").header(HttpHeaders.AUTHORIZATION, driverBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.closedByRole").value(nullValue()));
        for (String role : List.of("FLEET_MANAGER", "OPERATOR", "ADMIN")) {
            mvc.perform(get("/api/v1/shifts").header(HttpHeaders.AUTHORIZATION, bearerOf(role)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].closedByRole").value(nullValue()));
        }

        closeAsManager(shift, null, body(1010)).andExpect(status().isOk());

        for (String role : List.of("FLEET_MANAGER", "ADMIN")) {
            String summary = mvc.perform(get("/api/v1/shifts/" + shift + "/summary")
                            .header(HttpHeaders.AUTHORIZATION, bearerOf(role)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.shift.closedByRole").value("FLEET_MANAGER"))
                    .andReturn().getResponse().getContentAsString();
            assertThat(summary).doesNotContain(manager.toString()).doesNotContain("closedByUserId");
        }
        // Le chauffeur lit son service fermé sur la tablette de son véhicule : le rôle, pas le gestionnaire.
        String driverSummary = mvc.perform(get("/api/v1/shifts/" + shift + "/summary")
                        .header(HttpHeaders.AUTHORIZATION, driverBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shift.closedByRole").value("FLEET_MANAGER"))
                .andReturn().getResponse().getContentAsString();
        assertThat(driverSummary).doesNotContain(manager.toString()).doesNotContain("closedByUserId");
        for (String role : List.of("FLEET_MANAGER", "OPERATOR", "ADMIN")) {
            String list = mvc.perform(get("/api/v1/shifts").header(HttpHeaders.AUTHORIZATION, bearerOf(role)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].id").value(shift.toString()))
                    .andExpect(jsonPath("$.items[0].closedByRole").value("FLEET_MANAGER"))
                    .andReturn().getResponse().getContentAsString();
            assertThat(list).doesNotContain(manager.toString()).doesNotContain("closedByUserId");
        }
        // L'app apprend la fermeture à sa prochaine lecture du service courant.
        mvc.perform(get("/api/v1/driver/shifts/current").header(HttpHeaders.AUTHORIZATION, driverBearer()))
                .andExpect(status().isNoContent());
    }

    /** Critère 8 : {@code closeShift} garde son comportement, avec {@code closedByRole = DRIVER}. */
    @Test
    void closeShiftByTheDriverKeepsItsBehaviourAndIsMarkedAsDriver() throws Exception {
        mvc.perform(post("/api/v1/driver/shifts/" + shift + "/close")
                        .header(HttpHeaders.AUTHORIZATION, driverBearer())
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"endOdometerKm\":1040,\"occurredAt\":\"2026-11-05T10:00:00Z\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shift.status").value("CLOSED"))
                .andExpect(jsonPath("$.shift.closedByRole").value("DRIVER"))
                .andExpect(jsonPath("$.cashHandoverId").isNotEmpty());

        assertThat(column("closed_by_role", String.class)).isEqualTo("DRIVER");
        assertThat(column("closed_by_user_id", UUID.class)).isNull();
        assertThat(column("end_occurred_at", Timestamp.class).toInstant())
                .isEqualTo(Instant.parse("2026-11-05T10:00:00Z"));
        Map<String, Object> reading = jdbc.queryForMap(
                "SELECT recorded_by_user_id, recorded_by_role FROM fidju.odometer_readings"
                        + " WHERE shift_id = ? AND source = 'SHIFT_END'",
                shift);
        assertThat(reading.get("recorded_by_user_id")).isEqualTo(driver);
        assertThat(reading.get("recorded_by_role")).isEqualTo("DRIVER");
        mvc.perform(get("/api/v1/shifts/" + shift + "/summary").header(HttpHeaders.AUTHORIZATION, driverBearer()))
                .andExpect(jsonPath("$.shift.closedByRole").value("DRIVER"));
    }

    @Test
    void theShiftOfAnotherDriverOnAnotherVehicleIsClosedToo() throws Exception {
        UUID otherDriver = UUID.randomUUID();
        UUID other = insertOpenShift(otherDriver, V2, 2000);

        closeAsManager(other, null, body(2020))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shift.driverId").value(otherDriver.toString()))
                .andExpect(jsonPath("$.shift.vehicle.id").value(V2.toString()));

        assertThat(shiftStatus(other)).isEqualTo("CLOSED");
        assertThat(shiftStatus(shift)).isEqualTo("OPEN");
    }

    // ---------------------------------------------------------------- refus, dans l'ordre du contrat

    @Test
    void anUnknownShiftIsNotFound() throws Exception {
        closeAsManager(UUID.randomUUID(), UUID.randomUUID(), body(1010))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        assertShiftUntouched(shift);
    }

    @Test
    void aShiftAlreadyClosedByAManagerIsRefused() throws Exception {
        closeAsManager(shift, null, body(1010)).andExpect(status().isOk());

        closeAsManager(shift, null, body(1020))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NO_OPEN_SHIFT"))
                .andExpect(jsonPath("$.pendingWaveRides").doesNotExist());

        // Une seule remise, un seul relevé de fin, le kilométrage du premier.
        assertThat(count("cash_handovers")).isEqualTo(1);
        assertThat(shiftEndReadings(shift)).isEqualTo(1);
        assertThat(column("end_odometer_km", Long.class)).isEqualTo(1010L);
    }

    @Test
    void aShiftAlreadyClosedByTheDriverIsRefused() throws Exception {
        mvc.perform(post("/api/v1/driver/shifts/" + shift + "/close")
                        .header(HttpHeaders.AUTHORIZATION, driverBearer())
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(1010)))
                .andExpect(status().isOk());

        closeAsManager(shift, null, body(1020))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NO_OPEN_SHIFT"));

        assertThat(count("cash_handovers")).isEqualTo(1);
        assertThat(shiftEndReadings(shift)).isEqualTo(1);
        assertThat(column("closed_by_role", String.class)).isEqualTo("DRIVER");
        assertThat(column("closed_by_user_id", UUID.class)).isNull();
    }

    @Test
    void anOdometerBelowTheLastReadingOrTheShiftStartIsRefused() throws Exception {
        closeAsManager(shift, null, body(999))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("ODOMETER_INVALID"));
        assertShiftUntouched(shift);

        // Dernier relevé valide du véhicule sous le début du service : la fin est aussi contrôlée contre le début.
        jdbc.update("UPDATE fidju.vehicles SET odometer_km = 900 WHERE id = ?", V1);
        closeAsManager(shift, null, body(950))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("ODOMETER_INVALID"));
        assertShiftUntouched(shift);
    }

    @Test
    void anActiveRideRefusesTheClosureAndNothingIsWritten() throws Exception {
        for (String rideStatus : List.of("ACCEPTEE", "SUR_PLACE", "EN_COURSE")) {
            UUID ride = insertRide(rideStatus, driver, V1, shift, null);

            closeAsManager(shift, UUID.randomUUID(), body(1010))
                    .andExpect(status().isConflict())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.code").value("RIDE_IN_PROGRESS"))
                    .andExpect(jsonPath("$.pendingWaveRides").doesNotExist());

            assertShiftUntouched(shift);
            jdbc.update("DELETE FROM fidju.ride_events WHERE ride_id = ?", ride);
            jdbc.update("DELETE FROM fidju.rides WHERE id = ?", ride);
        }
    }

    @Test
    void aPendingWavePaymentRefusesTheClosureAndNamesAllTheRides() throws Exception {
        Instant deadline = inFiveMinutes();
        UUID first = insertRide("TERMINEE", driver, V1, shift, deadline);
        UUID second = insertRide("TERMINEE", driver, V1, shift, deadline);
        insertRide("TERMINEE", driver, V1, shift, null);

        String body = closeAsManager(shift, UUID.randomUUID(), body(1010))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("WAVE_PAYMENT_PENDING"))
                .andExpect(jsonPath("$.pendingWaveRides.length()").value(2))
                .andReturn().getResponse().getContentAsString();

        List<String> named = JsonPath.read(body, "$.pendingWaveRides[*].rideId");
        assertThat(named).containsExactlyInAnyOrder(first.toString(), second.toString());
        assertThat(JsonPath.<Map<String, Object>>read(body, "$.pendingWaveRides[0]"))
                .containsOnlyKeys("rideId", "amountDueXof", "mobilePaymentDeadlineAt");
        assertShiftUntouched(shift);
    }

    @Test
    void theRefusalsComeInTheOrderOfTheContract() throws Exception {
        // 404 avant tout : un service inconnu reste inconnu, quel que soit l'état du reste.
        insertRide("EN_COURSE", driver, V1, shift, null);
        closeAsManager(UUID.randomUUID(), null, body(900)).andExpect(status().isNotFound());

        // 422 ODOMETER_INVALID avant 409 RIDE_IN_PROGRESS.
        closeAsManager(shift, null, body(900))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("ODOMETER_INVALID"));

        // 409 RIDE_IN_PROGRESS avant 409 WAVE_PAYMENT_PENDING.
        insertRide("TERMINEE", driver, V1, shift, inFiveMinutes());
        closeAsManager(shift, null, body(1010))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RIDE_IN_PROGRESS"))
                .andExpect(jsonPath("$.pendingWaveRides").doesNotExist());
        assertShiftUntouched(shift);

        // 409 NO_OPEN_SHIFT avant 422 et avant 409 RIDE_IN_PROGRESS : service fermé, course en cours, kilométrage bas.
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        closeAsManager(shift, null, body(1010)).andExpect(status().isOk());
        insertRide("EN_COURSE", driver, V1, shift, null);
        closeAsManager(shift, null, body(5))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NO_OPEN_SHIFT"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidBodies")
    void anInvalidBodyIsRefusedAndNothingIsWrittenNorRemembered(String body) throws Exception {
        closeAsManager(shift, UUID.randomUUID(), body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertShiftUntouched(shift);
        assertThat(count("driver_idempotent_requests")).isZero();
    }

    static Stream<String> invalidBodies() {
        return Stream.of(
                "{}",
                "{\"endOdometerKm\":null}",
                "{\"endOdometerKm\":-5}",
                "{\"endOdometerKm\":\"beaucoup\"}",
                "{\"endOdometerKm\":10.5}");
    }

    @Test
    void aKeyThatIsNotAUuidIsRefused() throws Exception {
        mvc.perform(post(closePath(shift))
                        .header(HttpHeaders.AUTHORIZATION, bearerOf("FLEET_MANAGER", manager))
                        .header(KEY, "pas-un-uuid")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(1010)))
                .andExpect(status().isBadRequest());
        assertShiftUntouched(shift);
    }

    // ---------------------------------------------------------------- idempotence

    @Test
    void aReplayClosesOnlyOnceAndGivesTheMemorizedResponse() throws Exception {
        UUID key = UUID.randomUUID();
        MvcResult original = closeAsManager(shift, key, body(1010)).andExpect(status().isOk()).andReturn();

        MvcResult replay = closeAsManager(shift, key, body(1010)).andExpect(status().isOk()).andReturn();

        assertThat(replay.getResponse().getHeader(ShiftIdempotency.REPLAYED_HEADER)).isEqualTo("true");
        assertThat(replay.getResponse().getContentAsString())
                .isEqualTo(original.getResponse().getContentAsString());
        assertThat(count("cash_handovers")).isEqualTo(1);
        assertThat(shiftEndReadings(shift)).isEqualTo(1);
    }

    /** Le refus est mémorisé : même clé, même réponse et même liste, même après le règlement de la course. */
    @Test
    void aMemorizedRefusalIsReplayedAndANewKeyIsTreatedAgain() throws Exception {
        UUID ride = insertRide("TERMINEE", driver, V1, shift, inFiveMinutes());
        UUID key = UUID.randomUUID();
        MvcResult original = closeAsManager(shift, key, body(1010)).andExpect(status().isConflict()).andReturn();

        cashPayment(ride, 500).andExpect(status().isCreated());

        MvcResult replay = closeAsManager(shift, key, body(1010))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WAVE_PAYMENT_PENDING"))
                .andReturn();
        assertThat(replay.getResponse().getHeader(ShiftIdempotency.REPLAYED_HEADER)).isEqualTo("true");
        assertThat(replay.getResponse().getContentAsString())
                .isEqualTo(original.getResponse().getContentAsString());
        assertShiftUntouched(shift);

        // Après un refus, une nouvelle demande porte une nouvelle clé.
        closeAsManager(shift, UUID.randomUUID(), body(1010)).andExpect(status().isOk());
    }

    @Test
    void theSameKeyWithAnotherBodyIsAReusedKey() throws Exception {
        UUID key = UUID.randomUUID();
        closeAsManager(shift, key, body(1010)).andExpect(status().isOk());

        closeAsManager(shift, key, body(1020))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        assertThat(column("end_odometer_km", Long.class)).isEqualTo(1010L);
        assertThat(count("cash_handovers")).isEqualTo(1);
    }

    @Test
    void theSameKeyOnAnotherShiftIsAReusedKey() throws Exception {
        UUID other = insertOpenShift(UUID.randomUUID(), V2, 2000);
        UUID key = UUID.randomUUID();
        closeAsManager(shift, key, body(1010)).andExpect(status().isOk());

        closeAsManager(other, key, body(1010))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        assertThat(shiftStatus(other)).isEqualTo("OPEN");
    }

    /** Une clé servie à la fermeture n'est pas celle d'une autre opération du même appelant. */
    @Test
    void aKeyUsedToCloseIsNotTheKeyOfAnotherOperation() throws Exception {
        UUID key = UUID.randomUUID();
        String handover = JsonPath.read(
                closeAsManager(shift, key, body(1010)).andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString(),
                "$.cashHandoverId");

        mvc.perform(post("/api/v1/cash-handovers/" + handover + "/validate")
                        .header(HttpHeaders.AUTHORIZATION, bearerOf("FLEET_MANAGER", manager))
                        .header(KEY, key.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"receivedAmountXof\":0}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        assertThat(jdbc.queryForObject(
                        "SELECT status FROM fidju.cash_handovers WHERE id = ?::uuid", String.class, handover))
                .isEqualTo("PENDING_VALIDATION");
    }

    /** Une clé est celle de son appelant : un autre gestionnaire qui la reprend ne reçoit pas la réponse du premier. */
    @Test
    void aKeyBelongsToItsCaller() throws Exception {
        UUID otherManager = UUID.randomUUID();
        UUID other = insertOpenShift(UUID.randomUUID(), V2, 2000);
        UUID key = UUID.randomUUID();
        closeAsManager(shift, key, body(1010)).andExpect(status().isOk());

        // Autre gestionnaire, même clé, autre service : traité (la clé du premier lui est étrangère, sinon 422).
        closeAs(bearerOf("FLEET_MANAGER", otherManager), other, key, body(2010))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject(
                        "SELECT closed_by_user_id FROM fidju.shifts WHERE id = ?", UUID.class, other))
                .isEqualTo(otherManager);
        // Autre gestionnaire, autre clé, service déjà fermé par le premier : pas de rejeu, un refus.
        closeAs(bearerOf("FLEET_MANAGER", otherManager), shift, UUID.randomUUID(), body(1010))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NO_OPEN_SHIFT"));
        assertThat(count("cash_handovers")).isEqualTo(2);
    }

    // ---------------------------------------------------------------- fermetures simultanées

    @Test
    void theDriverAndTheManagerClosingTogetherLeaveOneClosureAndOneHandover() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 1; round <= 5; round++) {
                UUID current = round == 1 ? shift : insertOpenShift(driver, V1, currentOdometer());
                long endKm = currentOdometer() + 10;
                CountDownLatch start = new CountDownLatch(1);
                List<Callable<MvcResult>> calls = List.of(
                        () -> {
                            start.await();
                            return mvc.perform(post("/api/v1/driver/shifts/" + current + "/close")
                                            .header(HttpHeaders.AUTHORIZATION, driverBearer())
                                            .header(KEY, UUID.randomUUID().toString())
                                            .contentType(MediaType.APPLICATION_JSON)
                                            .content(body(endKm)))
                                    .andReturn();
                        },
                        () -> {
                            start.await();
                            return closeAsManager(current, UUID.randomUUID(), body(endKm)).andReturn();
                        });
                List<Future<MvcResult>> futures = new ArrayList<>();
                for (Callable<MvcResult> call : calls) {
                    futures.add(pool.submit(call));
                }
                start.countDown();
                MvcResult byDriver = futures.get(0).get();
                MvcResult byManager = futures.get(1).get();

                List<Integer> statuses =
                        List.of(byDriver.getResponse().getStatus(), byManager.getResponse().getStatus());
                assertThat(statuses).as("round " + round).containsExactlyInAnyOrder(200, 409);
                MvcResult winner = byDriver.getResponse().getStatus() == 200 ? byDriver : byManager;
                MvcResult loser = winner == byDriver ? byManager : byDriver;
                assertThat((String) JsonPath.read(loser.getResponse().getContentAsString(), "$.code"))
                        .isEqualTo("NO_OPEN_SHIFT");
                String winnerRole = winner == byDriver ? "DRIVER" : "FLEET_MANAGER";
                assertThat((String) JsonPath.read(winner.getResponse().getContentAsString(), "$.shift.closedByRole"))
                        .isEqualTo(winnerRole);
                assertThat(jdbc.queryForObject(
                                "SELECT closed_by_role FROM fidju.shifts WHERE id = ?", String.class, current))
                        .isEqualTo(winnerRole);
                assertThat(jdbc.queryForObject(
                                "SELECT count(*) FROM fidju.cash_handovers WHERE shift_id = ?", Integer.class, current))
                        .isEqualTo(1);
                assertThat(shiftEndReadings(current)).isEqualTo(1);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void twoManagersClosingTogetherLeaveOneClosureAndOneHandover() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<MvcResult>> futures = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                UUID caller = UUID.randomUUID();
                futures.add(pool.submit(() -> {
                    start.await();
                    return closeAs(bearerOf("FLEET_MANAGER", caller), shift, UUID.randomUUID(), body(1010))
                            .andReturn();
                }));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<MvcResult> future : futures) {
                statuses.add(future.get().getResponse().getStatus());
            }
            assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        } finally {
            pool.shutdownNow();
        }
        assertThat(count("cash_handovers")).isEqualTo(1);
        assertThat(shiftEndReadings(shift)).isEqualTo(1);
    }

    // ---------------------------------------------------------------- actions restées en file sur le téléphone

    /**
     * Positions : celles mesurées pendant le service sont acceptées et rattachées au service fermé, celle mesurée après
     * {@code endedAt} est rejetée ({@code OUTSIDE_SHIFT_PERIOD}) et n'est pas conservée.
     */
    @Test
    void aPositionMeasuredAfterTheManagerClosureIsRejectedAndOneMeasuredBeforeIsAccepted() throws Exception {
        closeAsManager(shift, null, body(1010)).andExpect(status().isOk());
        Instant endedAt = column("ended_at", Timestamp.class).toInstant();
        // Le point après la fermeture reste dans le passé du serveur (TIMESTAMP_IN_FUTURE est contrôlé avant).
        Thread.sleep(100);
        Instant during = Instant.parse("2026-11-05T07:00:00Z");
        Instant after = endedAt.plusMillis(10);

        mvc.perform(post("/api/v1/tracking/positions")
                        .header(HttpHeaders.AUTHORIZATION, driverBearer())
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"shiftId\":\"" + shift + "\",\"points\":[" + point(during) + "," + point(after)
                                + "]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acceptedCount").value(1))
                .andExpect(jsonPath("$.rejected.length()").value(1))
                .andExpect(jsonPath("$.rejected[0].index").value(1))
                .andExpect(jsonPath("$.rejected[0].reason").value("OUTSIDE_SHIFT_PERIOD"));

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.vehicle_positions WHERE shift_id = ?", Integer.class, shift))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.vehicle_positions", Integer.class)).isEqualTo(1);
    }

    /**
     * Encaissement en espèces arrivé après la fermeture : accepté tant que la remise n'est pas validée, dont le montant
     * attendu est recalculé ; après sa validation, {@code 409 CASH_HANDOVER_ALREADY_VALIDATED} et la course reste non
     * payée.
     */
    @Test
    void aLateCashPaymentIsAcceptedWhileTheHandoverIsNotValidated() throws Exception {
        UUID first = insertRide("TERMINEE", driver, V1, shift, null);
        UUID second = insertRide("TERMINEE", driver, V1, shift, null);
        String handover = JsonPath.read(
                closeAsManager(shift, null, body(1010)).andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString(),
                "$.cashHandoverId");
        assertHandover(handover, 0, 0, "PENDING_VALIDATION");

        cashPayment(first, 500).andExpect(status().isCreated());
        assertHandover(handover, 1, 500, "PENDING_VALIDATION");

        mvc.perform(post("/api/v1/cash-handovers/" + handover + "/validate")
                        .header(HttpHeaders.AUTHORIZATION, bearerOf("FLEET_MANAGER", manager))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"receivedAmountXof\":500}"))
                .andExpect(status().isOk());

        cashPayment(second, 500)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CASH_HANDOVER_ALREADY_VALIDATED"));
        assertThat(jdbc.queryForObject("SELECT status FROM fidju.rides WHERE id = ?", String.class, second))
                .isEqualTo("TERMINEE");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.payments WHERE ride_id = ?", Integer.class, second))
                .isZero();
    }

    /** Fermeture par le chauffeur restée en file : {@code 409 NO_OPEN_SHIFT}, ni kilométrage ni seconde remise. */
    @Test
    void theDriverClosureQueuedOnThePhoneIsRefusedAfterTheManagerClosure() throws Exception {
        closeAsManager(shift, null, body(1010)).andExpect(status().isOk());

        mvc.perform(post("/api/v1/driver/shifts/" + shift + "/close")
                        .header(HttpHeaders.AUTHORIZATION, driverBearer())
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"endOdometerKm\":1060,\"occurredAt\":\"2026-11-05T18:00:00Z\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NO_OPEN_SHIFT"));

        assertThat(column("end_odometer_km", Long.class)).isEqualTo(1010L);
        assertThat(column("closed_by_role", String.class)).isEqualTo("FLEET_MANAGER");
        assertThat(count("cash_handovers")).isEqualTo(1);
        assertThat(shiftEndReadings(shift)).isEqualTo(1);
    }

    // ---------------------------------------------------------------- outils

    private static String closePath(UUID shiftId) {
        return "/api/v1/shifts/" + shiftId + "/close";
    }

    private static String body(long endOdometerKm) {
        return "{\"endOdometerKm\":" + endOdometerKm + "}";
    }

    private static Instant inFiveMinutes() {
        return Instant.now().plus(5, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.MILLIS);
    }

    private static String point(Instant recordedAt) {
        return "{\"recordedAt\":\"" + recordedAt + "\",\"point\":{\"lat\":1.2345678,\"lng\":2.3456789},"
                + "\"source\":\"TABLET\"}";
    }

    private String driverBearer() {
        return TestTokens.driverOn(T1).subject(driver.toString()).bearer();
    }

    private String bearerOf(String role) {
        return bearerOf(role, manager);
    }

    private static String bearerOf(String role, UUID subject) {
        return TestTokens.tokenFor(role).subject(subject.toString()).bearer();
    }

    private ResultActions closeAsManager(UUID shiftId, UUID key, String body) throws Exception {
        return closeAs(bearerOf("FLEET_MANAGER", manager), shiftId, key, body);
    }

    private ResultActions closeAs(String bearer, UUID shiftId, UUID key, String body) throws Exception {
        MockHttpServletRequestBuilder request = post(closePath(shiftId))
                .header(HttpHeaders.AUTHORIZATION, bearer)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
        if (key != null) {
            request = request.header(KEY, key.toString());
        }
        return mvc.perform(request);
    }

    private ResultActions cashPayment(UUID ride, long amountXof) throws Exception {
        return mvc.perform(post("/api/v1/payments/cash")
                .header(HttpHeaders.AUTHORIZATION, driverBearer())
                .header(KEY, UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"rideId\":\"" + ride + "\",\"amountXof\":" + amountXof + "}"));
    }

    private void assertHandover(String handover, int rideCount, long expectedXof, String status) {
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT status, expected_amount_xof, cash_ride_count FROM fidju.cash_handovers WHERE id = ?::uuid",
                handover);
        assertThat(row.get("status")).isEqualTo(status);
        assertThat(((Number) row.get("expected_amount_xof")).longValue()).isEqualTo(expectedXof);
        assertThat(((Number) row.get("cash_ride_count")).intValue()).isEqualTo(rideCount);
    }

    /** Rien n'a été écrit pour le service : toujours ouvert, sans auteur de fermeture, remise ni relevé de fin. */
    private void assertShiftUntouched(UUID shiftId) {
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT status, closed_by_role, closed_by_user_id, ended_at, end_odometer_km FROM fidju.shifts"
                        + " WHERE id = ?",
                shiftId);
        assertThat(row.get("status")).isEqualTo("OPEN");
        assertThat(row.get("closed_by_role")).isNull();
        assertThat(row.get("closed_by_user_id")).isNull();
        assertThat(row.get("ended_at")).isNull();
        assertThat(row.get("end_odometer_km")).isNull();
        assertThat(count("cash_handovers")).isZero();
        assertThat(shiftEndReadings(shiftId)).isZero();
    }

    private <T> T column(String column, Class<T> type) {
        return jdbc.queryForObject("SELECT " + column + " FROM fidju.shifts WHERE id = ?", type, shift);
    }

    private String shiftStatus(UUID shiftId) {
        return jdbc.queryForObject("SELECT status FROM fidju.shifts WHERE id = ?", String.class, shiftId);
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM fidju." + table, Integer.class);
    }

    private int shiftEndReadings(UUID shiftId) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM fidju.odometer_readings WHERE shift_id = ? AND source = 'SHIFT_END'",
                Integer.class,
                shiftId);
    }

    private long currentOdometer() {
        return jdbc.queryForObject("SELECT odometer_km FROM fidju.vehicles WHERE id = ?", Long.class, V1);
    }

    private void insertVehicle(UUID id, String plate, long odometerKm) {
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status, created_at)"
                        + " VALUES (?, ?, 'Modèle fictif', 3, ?, 'ACTIVE', now())",
                id,
                plate,
                odometerKm);
    }

    private UUID insertOpenShift(UUID shiftDriver, UUID vehicle, long startKm) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                        + " VALUES (?, ?, ?, 'OPEN', '2026-11-05T06:00:00Z', ?)",
                id,
                shiftDriver,
                vehicle,
                startKm);
        return id;
    }

    /** Course hélée au statut donné, 500 XOF dus, prévue en Wave, avec l'échéance donnée (ou aucune). */
    private UUID insertRide(String rideStatus, UUID rideDriver, UUID vehicle, UUID rideShift, Instant deadline) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, mobile_payment_deadline_at, created_at, started_at)"
                        + " VALUES (?, 'HELEE', ?, 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'WAVE', ?,"
                        + " now(), now())",
                id,
                rideStatus,
                rideDriver,
                vehicle,
                rideShift,
                fare,
                deadline == null ? null : Timestamp.from(deadline));
        return id;
    }
}
