package sn.fidju.safety;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Signalement après la course ({@code reportRideIssue}, L1-SAF-02, partie 4) de bout en bout dans le cœur : jetons signés
 * localement et contrôles réels de la sécurité, contrôleur, idempotence, service, module Courses (vraies courses écrites
 * en base) et vraie base PostgreSQL (Testcontainers).
 *
 * <p><strong>Données de test fictives</strong> : identifiants aléatoires, descriptions inventées.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class SafetyReportApiIntegrationTests {

    private static final String REPORTS = "/api/v1/safety/reports";
    private static final String KEY = "Idempotency-Key";

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000007e1");
    private static final UUID V2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000007e2");
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000007f1");
    private static final UUID T2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000007f2");

    private static final String SECRET_DESCRIPTION = "description-fictive-a-ne-jamais-journaliser";

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    private UUID driver;
    private UUID shift;

    @BeforeEach
    void aVehicleAndADriverOnShift() {
        clean();
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
        insertVehicle(V1, "ZG-811");
        insertVehicle(V2, "ZG-812");
        TestTablets.insert(jdbc, T1, V1);
        TestTablets.insert(jdbc, T2, V2);
        TestTablets.ensureRoleTablet(jdbc);
        driver = UUID.randomUUID();
        shift = insertOpenShift(driver, V1);
    }

    @AfterEach
    void leaveNothing() {
        clean();
        jdbc.update("DELETE FROM fidju.shifts");
    }

    private void clean() {
        jdbc.update("DELETE FROM fidju.ride_reports");
        jdbc.update("DELETE FROM fidju.ratings");
        jdbc.update("DELETE FROM fidju.alerts");
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        jdbc.update("DELETE FROM fidju.safety_idempotent_requests");
    }

    // ---------------------------------------------------------------- rôles (x-roles du contrat)

    static Stream<String> allRoles() {
        return ALL_ROLES.stream().sorted();
    }

    @Test
    void theRouteRequiresAToken() throws Exception {
        UUID ride = insertAppRide("TERMINEE", UUID.randomUUID());

        mvc.perform(post(REPORTS)
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(ride, "Problème")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        assertThat(reportCount()).isZero();
    }

    /** reportRideIssue : PASSENGER, DRIVER ; les rôles du back-office et la tablette sont refusés (403). */
    @ParameterizedTest(name = "reportRideIssue en {0}")
    @MethodSource("allRoles")
    void reportRideIssueAcceptsExactlyTheRolesOfTheContract(String role) throws Exception {
        UUID passenger = UUID.randomUUID();
        UUID ride = insertAppRide("TERMINEE", passenger);
        UUID subject = switch (role) {
            case "DRIVER" -> driver;
            case "PASSENGER" -> passenger;
            default -> UUID.randomUUID();
        };

        var response = report(subject, role, UUID.randomUUID(), body(ride, "Problème")).andReturn().getResponse();

        switch (role) {
            case "DRIVER", "PASSENGER" -> assertThat(response.getStatus()).as(role).isEqualTo(201);
            default -> {
                assertThat(response.getStatus()).as(role).isEqualTo(403);
                assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("FORBIDDEN");
                assertThat(reportCount()).isZero();
            }
        }
    }

    // ---------------------------------------------------------------- signalement

    @ParameterizedTest
    @ValueSource(strings = {"TERMINEE", "PAYEE", "ANNULEE"})
    void thePassengerReportsWithAServerTimestamp(String status) throws Exception {
        UUID passenger = UUID.randomUUID();
        UUID ride = insertAppRide(status, passenger);
        Instant before = Instant.now().minusSeconds(1);

        // L'appareil envoie une heure de 2001 : elle est ignorée, l'heure est celle du serveur.
        String response = report(
                        passenger,
                        "PASSENGER",
                        UUID.randomUUID(),
                        "{\"rideId\":\"" + ride + "\",\"description\":\"Conduite dangereuse\","
                                + "\"createdAt\":\"2001-01-01T00:00:00Z\"}")
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.id").value(notNullValue()))
                .andExpect(jsonPath("$.rideId").value(ride.toString()))
                .andExpect(jsonPath("$.reporter.userId").value(passenger.toString()))
                .andExpect(jsonPath("$.reporter.role").value("PASSENGER"))
                .andExpect(jsonPath("$.description").value("Conduite dangereuse"))
                .andReturn().getResponse().getContentAsString();

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT ride_id, reporter_user_id, reporter_role, description, created_at FROM fidju.ride_reports"
                        + " WHERE id = ?::uuid",
                (String) JsonPath.read(response, "$.id"));
        assertThat(row.get("ride_id")).isEqualTo(ride);
        assertThat(row.get("reporter_user_id")).isEqualTo(passenger);
        assertThat(row.get("reporter_role")).isEqualTo("PASSENGER");
        assertThat(row.get("description")).isEqualTo("Conduite dangereuse");
        Instant stored = ((Timestamp) row.get("created_at")).toInstant();
        assertThat(stored).isBetween(before, Instant.now().plusSeconds(1));
        assertThat(Instant.parse(JsonPath.read(response, "$.createdAt"))).isBetween(before, Instant.now().plusSeconds(1));
    }

    @ParameterizedTest
    @ValueSource(strings = {"TERMINEE", "PAYEE", "ANNULEE"})
    void theAssignedDriverReportsThePassenger(String status) throws Exception {
        UUID passenger = UUID.randomUUID();
        UUID ride = insertAppRide(status, passenger);

        String response = report(driver, "DRIVER", UUID.randomUUID(), body(ride, "Passager agressif"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.reporter.userId").value(driver.toString()))
                .andExpect(jsonPath("$.reporter.role").value("DRIVER"))
                .andExpect(jsonPath("$.description").value("Passager agressif"))
                .andReturn().getResponse().getContentAsString();

        // ADR 0069 : l'identifiant du compte du passager ne sort pas vers le chauffeur.
        assertThat(response).doesNotContain(passenger.toString());
        assertThat(jdbc.queryForObject("SELECT reporter_role FROM fidju.ride_reports", String.class))
                .isEqualTo("DRIVER");
    }

    @Test
    void theDriverReportsAClientWithoutAccount() throws Exception {
        UUID ride = insertOperatorRide("TERMINEE");

        report(driver, "DRIVER", UUID.randomUUID(), body(ride, "Client sans compte")).andExpect(status().isCreated());
        assertThat(reportCount()).isEqualTo(1);
    }

    @Test
    void severalReportsOfTheSameAuthorOnTheSameRideAreAllRecorded() throws Exception {
        UUID passenger = UUID.randomUUID();
        UUID ride = insertAppRide("TERMINEE", passenger);

        report(passenger, "PASSENGER", UUID.randomUUID(), body(ride, "Premier")).andExpect(status().isCreated());
        report(passenger, "PASSENGER", UUID.randomUUID(), body(ride, "Second")).andExpect(status().isCreated());
        report(driver, "DRIVER", UUID.randomUUID(), body(ride, "Chauffeur")).andExpect(status().isCreated());

        assertThat(reportCount()).isEqualTo(3);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2000})
    void theBoundsOfTheDescriptionAreAccepted(int length) throws Exception {
        UUID ride = insertAppRide("TERMINEE", UUID.randomUUID());

        report(driver, "DRIVER", UUID.randomUUID(), body(ride, "é".repeat(length))).andExpect(status().isCreated());
        assertThat(jdbc.queryForObject("SELECT char_length(description) FROM fidju.ride_reports", Integer.class))
                .isEqualTo(length);
    }

    // ---------------------------------------------------------------- refus

    @ParameterizedTest
    @ValueSource(strings = {"ACCEPTEE", "SUR_PLACE", "EN_COURSE"})
    void aRideNotYetClosedIsRefusedWithRideNotFinished(String status) throws Exception {
        UUID passenger = UUID.randomUUID();
        UUID ride = insertAppRide(status, passenger);

        expectProblem(report(passenger, "PASSENGER", UUID.randomUUID(), body(ride, "Problème")), 409, "RIDE_NOT_FINISHED");
        expectProblem(report(driver, "DRIVER", UUID.randomUUID(), body(ride, "Problème")), 409, "RIDE_NOT_FINISHED");
        assertThat(reportCount()).isZero();
    }

    @Test
    void aRideCancelledBeforeAssignmentIsRefused() throws Exception {
        UUID passenger = UUID.randomUUID();
        UUID ride = insertCancelledRideWithoutDriver(passenger);

        expectProblem(report(passenger, "PASSENGER", UUID.randomUUID(), body(ride, "Problème")), 409, "RIDE_NOT_FINISHED");
        assertThat(reportCount()).isZero();
    }

    @Test
    void anUnknownRideIsNotFound() throws Exception {
        expectProblem(
                report(driver, "DRIVER", UUID.randomUUID(), body(UUID.randomUUID(), "Problème")),
                404,
                "RESOURCE_NOT_FOUND");
        expectProblem(
                report(UUID.randomUUID(), "PASSENGER", UUID.randomUUID(), body(UUID.randomUUID(), "Problème")),
                404,
                "RESOURCE_NOT_FOUND");
        assertThat(reportCount()).isZero();
    }

    /** Une personne étrangère à la course reçoit 404, comme pour {@code rateRide} : l'existence n'est pas révélée. */
    @Test
    void aForeignCallerIsRefusedWithNotFound() throws Exception {
        UUID ride = insertAppRide("TERMINEE", UUID.randomUUID());
        UUID otherDriver = UUID.randomUUID();
        insertOpenShift(otherDriver, V2);

        expectProblem(
                report(UUID.randomUUID(), "PASSENGER", UUID.randomUUID(), body(ride, "Problème")),
                404,
                "RESOURCE_NOT_FOUND");
        expectProblem(report(otherDriver, "DRIVER", UUID.randomUUID(), body(ride, "Problème")), 404, "RESOURCE_NOT_FOUND");
        // Le chauffeur attribué, depuis la tablette d'un autre véhicule.
        expectProblem(
                mvc.perform(post(REPORTS)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.driverOn(T2).subject(driver.toString()).bearer())
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(ride, "Problème"))),
                404,
                "RESOURCE_NOT_FOUND");
        assertThat(reportCount()).isZero();
    }

    @Test
    void theIdempotencyKeyIsRequired() throws Exception {
        UUID ride = insertAppRide("TERMINEE", UUID.randomUUID());

        expectProblem(
                mvc.perform(post(REPORTS)
                        .header(HttpHeaders.AUTHORIZATION, bearer(driver, "DRIVER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(ride, "Problème"))),
                400,
                "IDEMPOTENCY_KEY_MISSING");
        assertThat(reportCount()).isZero();
    }

    @Test
    void anInvalidBodyIsRefusedBeforeAnythingIsStored() throws Exception {
        UUID ride = insertAppRide("TERMINEE", UUID.randomUUID());

        expectProblem(report(driver, "DRIVER", UUID.randomUUID(), "{}"), 400, "VALIDATION_ERROR");
        expectProblem(report(driver, "DRIVER", UUID.randomUUID(), "{\"description\":\"Problème\"}"), 400, "VALIDATION_ERROR");
        expectProblem(report(driver, "DRIVER", UUID.randomUUID(), "{\"rideId\":\"" + ride + "\"}"), 400, "VALIDATION_ERROR");
        expectProblem(
                report(driver, "DRIVER", UUID.randomUUID(), "{\"rideId\":\"pas-un-uuid\",\"description\":\"x\"}"),
                400,
                "VALIDATION_ERROR");
        expectProblem(report(driver, "DRIVER", UUID.randomUUID(), body(ride, "")), 400, "VALIDATION_ERROR");
        expectProblem(report(driver, "DRIVER", UUID.randomUUID(), body(ride, "   ")), 400, "VALIDATION_ERROR");
        expectProblem(report(driver, "DRIVER", UUID.randomUUID(), body(ride, "a".repeat(2001))), 400, "VALIDATION_ERROR");
        expectProblem(report(driver, "DRIVER", UUID.randomUUID(), "pas du json"), 400, "VALIDATION_ERROR");
        assertThat(reportCount()).isZero();
        assertThat(storedResponses()).isZero();
    }

    @Test
    void anUnreadableBodyIsNeverEchoedInTheResponseNorInTheLogs(CapturedOutput output) throws Exception {
        String response = report(driver, "DRIVER", UUID.randomUUID(), "{\"description\":\"" + SECRET_DESCRIPTION + "\", [")
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andReturn().getResponse().getContentAsString();

        assertThat(response).doesNotContain(SECRET_DESCRIPTION);
        assertThat(output.getAll()).doesNotContain(SECRET_DESCRIPTION);
    }

    // ---------------------------------------------------------------- idempotence

    @Test
    void replayingTheSameRequestRecordsTheReportOnce() throws Exception {
        UUID ride = insertAppRide("TERMINEE", UUID.randomUUID());
        UUID key = UUID.randomUUID();

        String first = report(driver, "DRIVER", key, body(ride, "Problème"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String second = report(driver, "DRIVER", key, body(ride, "Problème"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andReturn().getResponse().getContentAsString();

        assertThat(second).isEqualTo(first);
        assertThat((String) JsonPath.read(second, "$.id")).isEqualTo(JsonPath.read(first, "$.id"));
        assertThat(reportCount()).isEqualTo(1);
        assertThat(storedResponses()).isEqualTo(1);
    }

    @Test
    void replayingAsPassengerRecordsTheReportOnce() throws Exception {
        UUID passenger = UUID.randomUUID();
        UUID ride = insertAppRide("PAYEE", passenger);
        UUID key = UUID.randomUUID();

        report(passenger, "PASSENGER", key, body(ride, "Problème")).andExpect(status().isCreated());
        report(passenger, "PASSENGER", key, body(ride, "Problème"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.reporter.userId").value(passenger.toString()));

        assertThat(reportCount()).isEqualTo(1);
    }

    @Test
    void replayingARefusalReturnsTheSameRefusal() throws Exception {
        UUID passenger = UUID.randomUUID();
        UUID ride = insertAppRide("EN_COURSE", passenger);
        UUID key = UUID.randomUUID();

        expectProblem(report(passenger, "PASSENGER", key, body(ride, "Problème")), 409, "RIDE_NOT_FINISHED");
        expectProblem(report(passenger, "PASSENGER", key, body(ride, "Problème")), 409, "RIDE_NOT_FINISHED")
                .andExpect(header().string("Idempotent-Replayed", "true"));
        assertThat(reportCount()).isZero();
    }

    @Test
    void theSameKeyWithAnotherBodyIsRefused() throws Exception {
        UUID ride = insertAppRide("TERMINEE", UUID.randomUUID());
        UUID key = UUID.randomUUID();

        report(driver, "DRIVER", key, body(ride, "Premier")).andExpect(status().isCreated());
        expectProblem(report(driver, "DRIVER", key, body(ride, "Autre texte")), 422, "IDEMPOTENCY_KEY_REUSED");

        assertThat(reportCount()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT description FROM fidju.ride_reports", String.class)).isEqualTo("Premier");
    }

    // ---------------------------------------------------------------- base de données

    @Test
    void theSchemaRefusesAnInvalidRowAndAnUpdateByTheApplicationRole() throws Exception {
        UUID passenger = UUID.randomUUID();
        UUID ride = insertAppRide("TERMINEE", passenger);
        report(passenger, "PASSENGER", UUID.randomUUID(), body(ride, "Problème")).andExpect(status().isCreated());

        assertThatThrownBy(() -> insertReport(ride, "ADMIN", "x")).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> insertReport(ride, "DRIVER", "")).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> insertReport(ride, "DRIVER", "a".repeat(2001))).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> insertReport(UUID.randomUUID(), "DRIVER", "x")).isInstanceOf(DataAccessException.class);
        // Un signalement n'est jamais modifié : fidju_app n'a pas le droit UPDATE (afterMigrate.sql).
        assertThatThrownBy(() -> jdbc.update("UPDATE fidju.ride_reports SET description = 'autre'"))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE fidju.ride_reports SET created_at = now()"))
                .isInstanceOf(DataAccessException.class);
        assertThat(reportCount()).isEqualTo(1);
    }

    // ---------------------------------------------------------------- journaux

    @Test
    void theLogsCarryNeitherTheDescriptionNorAnythingElseFree(CapturedOutput output) throws Exception {
        UUID ride = insertAppRide("TERMINEE", UUID.randomUUID());

        report(driver, "DRIVER", UUID.randomUUID(), body(ride, SECRET_DESCRIPTION)).andExpect(status().isCreated());
        // Refus de validation et refus métier : la description n'est pas recopiée non plus.
        report(driver, "DRIVER", UUID.randomUUID(), body(ride, SECRET_DESCRIPTION + "a".repeat(2000)))
                .andExpect(status().isBadRequest());
        report(driver, "DRIVER", UUID.randomUUID(), body(UUID.randomUUID(), SECRET_DESCRIPTION))
                .andExpect(status().isNotFound());

        assertThat(output.getAll()).doesNotContain(SECRET_DESCRIPTION);
    }

    // ---------------------------------------------------------------- outils

    private static String body(UUID ride, String description) {
        return "{\"rideId\":\"" + ride + "\",\"description\":\"" + description + "\"}";
    }

    private ResultActions report(UUID subject, String role, UUID key, String body) throws Exception {
        return mvc.perform(post(REPORTS)
                .header(HttpHeaders.AUTHORIZATION, bearer(subject, role))
                .header(KEY, key.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    /** Jeton du rôle ; un chauffeur appelle depuis la tablette du véhicule de son service. */
    private String bearer(UUID subject, String role) {
        TestTokens.Builder token = role.equals("DRIVER")
                ? TestTokens.driverOn(tabletOfDriver(subject))
                : TestTokens.tokenFor(role);
        return token.subject(subject.toString()).bearer();
    }

    private UUID tabletOfDriver(UUID who) {
        List<UUID> vehicles = jdbc.query(
                "SELECT vehicle_id FROM fidju.shifts WHERE driver_id = ? ORDER BY started_at DESC",
                (row, index) -> row.getObject(1, UUID.class),
                who);
        return !vehicles.isEmpty() && V2.equals(vehicles.get(0)) ? T2 : T1;
    }

    private static ResultActions expectProblem(ResultActions actions, int status, String code) throws Exception {
        return actions.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.type").value(
                        "https://fidju.sn/problems/" + code.toLowerCase(Locale.ROOT).replace('_', '-')))
                .andExpect(jsonPath("$.detail").value(notNullValue()));
    }

    private int reportCount() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.ride_reports", Integer.class);
    }

    private int storedResponses() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.safety_idempotent_requests", Integer.class);
    }

    private void insertReport(UUID ride, String role, String description) {
        jdbc.update(
                "INSERT INTO fidju.ride_reports (id, ride_id, reporter_user_id, reporter_role, description, created_at)"
                        + " VALUES (?, ?, ?, ?, ?, now())",
                UUID.randomUUID(),
                ride,
                UUID.randomUUID(),
                role,
                description);
    }

    private void insertVehicle(UUID id, String plate) {
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status, created_at)"
                        + " VALUES (?, ?, 'Modèle fictif', 3, 1000, 'ACTIVE', now())",
                id,
                plate);
    }

    private UUID insertOpenShift(UUID who, UUID vehicle) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                        + " VALUES (?, ?, ?, 'OPEN', '2026-10-31T06:00:00Z', 1000)",
                id,
                who,
                vehicle);
        return id;
    }

    /**
     * Course d'origine {@code APP} du passager, attribuée au chauffeur du test, sans client saisi. Une course
     * {@code ANNULEE} l'est après attribution (annulée depuis {@code ACCEPTEE}).
     */
    private UUID insertAppRide(String status, UUID passenger) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        boolean paid = status.equals("PAYEE");
        boolean cancelled = status.equals("ANNULEE");
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, price_estimate_id, passenger_id, created_at, started_at,"
                        + " final_price_xof, paid_at, cancelled_at, cancelled_by_user_id, cancelled_by_role,"
                        + " cancellation_reason, cancelled_from_status)"
                        + " VALUES (?, 'APP', ?, 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH', ?, ?,"
                        + " now(), now(), CASE WHEN ? THEN 500 END, CASE WHEN ? THEN now() END,"
                        + " CASE WHEN ? THEN now() END, CASE WHEN ? THEN ?::uuid END, CASE WHEN ? THEN 'PASSENGER' END,"
                        + " CASE WHEN ? THEN 'Motif fictif' END, CASE WHEN ? THEN 'ACCEPTEE' END)",
                id,
                status,
                driver,
                V1,
                shift,
                fare,
                UUID.randomUUID(),
                passenger,
                paid,
                paid,
                cancelled,
                cancelled,
                passenger.toString(),
                cancelled,
                cancelled,
                cancelled);
        return id;
    }

    /** Course annulée avant toute attribution : ni chauffeur, ni véhicule, ni service. */
    private UUID insertCancelledRideWithoutDriver(UUID passenger) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, price_estimate_id, passenger_id, created_at, cancelled_at,"
                        + " cancelled_by_user_id, cancelled_by_role, cancellation_reason, cancelled_from_status)"
                        + " VALUES (?, 'APP', 'ANNULEE', 1, 1,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH', ?, ?,"
                        + " now(), now(), ?, 'PASSENGER', 'Motif fictif', 'RECHERCHE')",
                id,
                fare,
                UUID.randomUUID(),
                passenger,
                passenger);
        return id;
    }

    /** Course saisie par l'opérateur : client sans compte (aucun passager identifié par son compte). */
    private UUID insertOperatorRide(String status) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, customer_phone, customer_name, customer_language, price_estimate_id,"
                        + " created_at, started_at) VALUES (?, 'OPERATEUR', ?, 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH', ?,"
                        + " 'Client Fictif', 'fr', ?, now(), now())",
                id,
                status,
                driver,
                V1,
                shift,
                fare,
                "+221700000009",
                UUID.randomUUID());
        return id;
    }
}
