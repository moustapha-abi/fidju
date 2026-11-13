package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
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
import org.junit.jupiter.params.provider.CsvSource;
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
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.Role;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Arrivée au point de prise en charge ({@code markRideArrived}) et démarrage de la course ({@code startRide}),
 * L1-RID-04, partie 3a, de bout en bout dans le cœur : jetons signés localement et contrôles réels de la sécurité (rôle
 * et tablette appelante), contrôleur, idempotence, service, et vraie base PostgreSQL avec PostGIS (Testcontainers). Les
 * courses sont écrites directement en base, pour fixer leur statut, leur chauffeur et leur véhicule.
 *
 * <p>Chaque test part de tables de courses vides, avec deux véhicules actifs, leurs tablettes et un service ouvert par
 * chauffeur, et laisse les tables de courses vides.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0, numéro de test
 * ({@code +22170000000x}), nom et motif inventés qui ne désignent personne.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@RecordApplicationEvents
@ExtendWith(OutputCaptureExtension.class)
class RideDriverTransitionApiIntegrationTests {

    private static final String RIDES = "/api/v1/rides";
    private static final String KEY = "Idempotency-Key";
    private static final String UTC_INSTANT = "\\d{4}-\\d{2}-\\d{2}T[0-9:.]+Z";
    private static final String ARRIVE = "arrive";
    private static final String START = "start";

    /** Attente maximale de la fin d'une livraison asynchrone d'événement. */
    private static final Duration DELIVERY_WAIT = Duration.ofSeconds(20);

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000005e1");
    private static final UUID V2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000005e2");

    /** Tablettes des véhicules V1 et V2 (ADR 0040). */
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000005f1");
    private static final UUID T2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000005f2");

    /** Coordonnées, numéro et nom fictifs et reconnaissables, cherchés dans les réponses et les journaux. */
    private static final double POSITION_LAT = 0.4747474747;
    private static final double POSITION_LNG = 0.5858585858;
    private static final String PHONE = "+221700000009";
    private static final String CUSTOMER_NAME = "Client Fictif Prise En Charge";

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private ApplicationEvents events;

    private UUID driverA;
    private UUID driverB;
    private UUID shiftA;

    @BeforeEach
    void twoDriversOnShift() {
        emptyRideTables();
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
        insertVehicle(V1, "ZG-701");
        insertVehicle(V2, "ZG-702");
        TestTablets.insert(jdbc, T1, V1);
        TestTablets.insert(jdbc, T2, V2);
        driverA = UUID.randomUUID();
        driverB = UUID.randomUUID();
        shiftA = insertOpenShift(driverA, V1);
        insertOpenShift(driverB, V2);
        TestTablets.ensureRoleTablet(jdbc);
    }

    @AfterEach
    void leaveNoRide() {
        // Les écouteurs de RideStatusChanged tournent dans un autre fil : leurs livraisons sont terminées avant de vider
        // les tables.
        await().atMost(DELIVERY_WAIT).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.event_publication p WHERE EXISTS (SELECT 1 FROM fidju.rides r"
                                + " WHERE p.serialized_event LIKE '%' || r.id::text || '%')",
                        Integer.class))
                .isZero());
        emptyRideTables();
    }

    private void emptyRideTables() {
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        jdbc.update("DELETE FROM fidju.ride_idempotent_requests");
    }

    // ---------------------------------------------------------------- rôles (x-roles du contrat : DRIVER)

    static Stream<Arguments> operationsAndRoles() {
        return Stream.of(ARRIVE, START)
                .flatMap(operation -> ALL_ROLES.stream().sorted().map(role -> Arguments.of(operation, role)));
    }

    @ParameterizedTest(name = "{0} sans jeton")
    @CsvSource({ARRIVE + ",ACCEPTEE", START + ",SUR_PLACE"})
    void theRouteRequiresAToken(String operation, String from) throws Exception {
        UUID ride = insertRide(driverA, V1, shiftA, from);

        mvc.perform(post(path(ride, operation)).header(KEY, UUID.randomUUID().toString()))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        assertStatus(ride, from);
        assertStoredResponseCount(0);
    }

    /**
     * {@code x-roles: [DRIVER]} : les six autres rôles sont refusés par le filtre (403), avant toute lecture de
     * l'en-tête {@code Idempotency-Key} et du corps ; rien n'est mémorisé ni écrit.
     */
    @ParameterizedTest(name = "{0} en {1}")
    @MethodSource("operationsAndRoles")
    void onlyTheDriverRoleIsAccepted(String operation, String role) throws Exception {
        String from = operation.equals(ARRIVE) ? "ACCEPTEE" : "SUR_PLACE";
        UUID ride = insertRide(driverA, V1, shiftA, from);
        UUID subject = role.equals("DRIVER") ? driverA : UUID.randomUUID();

        var response = transition(subject, role, ride, operation, UUID.randomUUID(), null).andReturn().getResponse();

        if (role.equals("DRIVER")) {
            assertThat(response.getStatus()).isEqualTo(200);
            assertStoredResponseCount(1);
        } else {
            assertThat(response.getStatus()).as(role).isEqualTo(403);
            assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("FORBIDDEN");
            assertStatus(ride, from);
            assertEventCount(ride, 0);
            assertStoredResponseCount(0);
        }
    }

    // ---------------------------------------------------------------- chemin nominal

    @Test
    void theAssignedDriverMarksHisArrivalWithAJournalLineAndAnEvent() throws Exception {
        UUID ride = insertRide(driverA, V1, shiftA, "ACCEPTEE");
        String occurredAt = "2026-11-06T08:04:59.123Z";

        String body = transition(driverA, "DRIVER", ride, ARRIVE, UUID.randomUUID(),
                        "{\"position\":" + position() + ",\"occurredAt\":\"" + occurredAt + "\"}")
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(header().doesNotExist(RideIdempotency.REPLAYED_HEADER))
                .andExpect(jsonPath("$.id").value(ride.toString()))
                .andExpect(jsonPath("$.status").value("SUR_PLACE"))
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.revision").value(2))
                .andExpect(jsonPath("$.vehicle.id").value(V1.toString()))
                .andExpect(jsonPath("$.arrivedAt").value(matchesPattern(UTC_INSTANT)))
                .andExpect(jsonPath("$.startedAt").value(nullValue()))
                // Numéro du client livré à la tablette de ACCEPTEE à SUR_PLACE (ADR 0019).
                .andExpect(jsonPath("$.passenger.phoneNumber").value(PHONE))
                .andReturn().getResponse().getContentAsString();
        // La position reçue n'est ni conservée ni renvoyée.
        assertThat(body).doesNotContain(String.valueOf(POSITION_LAT)).doesNotContain(String.valueOf(POSITION_LNG));

        assertThat(jdbc.queryForMap("SELECT status, version, revision, started_at FROM fidju.rides WHERE id = ?", ride))
                .containsEntry("status", "SUR_PLACE")
                .containsEntry("version", 2L)
                .containsEntry("revision", 2L)
                .containsEntry("started_at", null);

        Map<String, Object> line = journalLine(ride);
        assertThat(line).containsEntry("sequence", 2L)
                .containsEntry("from_status", "ACCEPTEE")
                .containsEntry("to_status", "SUR_PLACE")
                .containsEntry("actor", driverA.toString())
                .containsEntry("actor_role", "DRIVER")
                .containsEntry("occurred", occurredAt);
        // L'heure d'arrivée servie est l'heure de réception écrite dans le journal.
        assertThat(Instant.parse((String) line.get("recorded")))
                .isEqualTo(Instant.parse(JsonPath.read(body, "$.arrivedAt")));

        RideStatusChanged change = singleEvent();
        assertThat(change.rideId()).isEqualTo(ride);
        assertThat(change.version()).isEqualTo(2L);
        assertThat(change.revision()).isEqualTo(2L);
        assertThat(change.origin()).isEqualTo(RideOrigin.OPERATEUR);
        assertThat(change.fromStatus()).isEqualTo(RideStatus.ACCEPTEE);
        assertThat(change.toStatus()).isEqualTo(RideStatus.SUR_PLACE);
        assertThat(change.actor()).isEqualTo(new RideStatusChanged.Actor(driverA, Role.DRIVER));
        assertThat(change.driverId()).isEqualTo(driverA);
        assertThat(change.vehicleId()).isEqualTo(V1);
        assertThat(change.shiftId()).isEqualTo(shiftA);
        assertThat(change.occurredAt()).hasToString(occurredAt);

        // getRide sert ensuite l'heure d'arrivée.
        as(driverA, "DRIVER", get(RIDES + "/" + ride))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUR_PLACE"))
                .andExpect(jsonPath("$.arrivedAt").value(JsonPath.read(body, "$.arrivedAt").toString()));
    }

    @Test
    void theAssignedDriverStartsTheRideAndNoLongerReceivesTheCustomerNumber() throws Exception {
        UUID ride = insertRide(driverA, V1, shiftA, "ACCEPTEE");
        String arrived = transition(driverA, "DRIVER", ride, ARRIVE, UUID.randomUUID(), null)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        String started = transition(driverA, "DRIVER", ride, START, UUID.randomUUID(), "{}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("EN_COURSE"))
                .andExpect(jsonPath("$.version").value(3))
                .andExpect(jsonPath("$.revision").value(3))
                .andExpect(jsonPath("$.startedAt").value(matchesPattern(UTC_INSTANT)))
                .andExpect(jsonPath("$.arrivedAt").value(JsonPath.read(arrived, "$.arrivedAt").toString()))
                // ADR 0019 : plus de numéro du client sur la tablette à partir de EN_COURSE ; le nom reste.
                .andExpect(jsonPath("$.passenger.phoneNumber").value(nullValue()))
                .andExpect(jsonPath("$.passenger.displayName").value(CUSTOMER_NAME))
                .andReturn().getResponse().getContentAsString();
        assertThat(started).doesNotContain(PHONE).doesNotContain("700000009");

        assertThat(jdbc.queryForMap("SELECT status, version, revision, started_at FROM fidju.rides WHERE id = ?", ride))
                .containsEntry("status", "EN_COURSE")
                .containsEntry("version", 3L)
                .containsEntry("revision", 3L);
        Map<String, Object> line = journalLine(ride);
        assertThat(line).containsEntry("sequence", 3L)
                .containsEntry("from_status", "SUR_PLACE")
                .containsEntry("to_status", "EN_COURSE")
                .containsEntry("actor", driverA.toString())
                .containsEntry("actor_role", "DRIVER")
                .containsEntry("occurred", null);
        assertThat(Instant.parse((String) line.get("recorded")))
                .isEqualTo(Instant.parse(JsonPath.read(started, "$.startedAt")));

        List<RideStatusChanged> changes = events.stream(RideStatusChanged.class).toList();
        assertThat(changes).hasSize(2);
        RideStatusChanged change = changes.get(1);
        assertThat(change.fromStatus()).isEqualTo(RideStatus.SUR_PLACE);
        assertThat(change.toStatus()).isEqualTo(RideStatus.EN_COURSE);
        assertThat(change.version()).isEqualTo(3L);
        assertThat(change.actor()).isEqualTo(new RideStatusChanged.Actor(driverA, Role.DRIVER));
        // Sans heure du geste, l'heure de l'événement est l'heure de réception.
        assertThat(change.occurredAt()).isNotNull();

        // getRide ne sert plus le numéro au chauffeur ; le back-office le voit toujours.
        as(driverA, "DRIVER", get(RIDES + "/" + ride))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passenger.phoneNumber").value(nullValue()));
        as(UUID.randomUUID(), "OPERATOR", get(RIDES + "/" + ride))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passenger.phoneNumber").value(PHONE));

        // Au-delà de la prise en charge, la course n'est plus annulable.
        as(driverA, "DRIVER", post(RIDES + "/" + ride + "/cancel")
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Motif fictif\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RIDE_NOT_CANCELLABLE"));
    }

    // ---------------------------------------------------------------- statuts interdits (409)

    /**
     * Tout statut autre que le statut de départ attendu : {@code 409 INVALID_RIDE_TRANSITION}. La course porte le
     * chauffeur appelant, même aux statuts où elle n'a normalement pas encore de chauffeur ({@code DEMANDEE},
     * {@code RECHERCHE}, {@code DISPATCH_OPERATEUR}) : c'est le statut seul qui est refusé ici.
     */
    @ParameterizedTest(name = "{0} depuis {1}")
    @CsvSource({
        ARRIVE + ",DEMANDEE", ARRIVE + ",RECHERCHE", ARRIVE + ",DISPATCH_OPERATEUR", ARRIVE + ",SUR_PLACE",
        ARRIVE + ",EN_COURSE", ARRIVE + ",TERMINEE", ARRIVE + ",PAYEE", ARRIVE + ",ANNULEE",
        START + ",DEMANDEE", START + ",RECHERCHE", START + ",DISPATCH_OPERATEUR", START + ",ACCEPTEE",
        START + ",EN_COURSE", START + ",TERMINEE", START + ",PAYEE", START + ",ANNULEE"
    })
    void anyOtherStatusIsAnInvalidTransition(String operation, String from) throws Exception {
        UUID ride = insertRide(driverA, V1, shiftA, from);
        String expected = operation.equals(ARRIVE) ? "ACCEPTEE" : "SUR_PLACE";

        expectProblem(transition(driverA, "DRIVER", ride, operation, UUID.randomUUID(), null), 409,
                        "INVALID_RIDE_TRANSITION")
                .andExpect(jsonPath("$.detail").value(
                        "La course est au statut " + from + " ; cette action attend le statut " + expected + "."));

        assertStatus(ride, from);
        assertEventCount(ride, 0);
        assertThat(events.stream(RideStatusChanged.class)).isEmpty();
    }

    @Test
    void aHailedRideAlreadyInProgressIsNeitherArrivedNorStarted() throws Exception {
        UUID ride = insertRide("HELEE", driverA, V1, shiftA, "EN_COURSE");

        expectProblem(transition(driverA, "DRIVER", ride, ARRIVE, UUID.randomUUID(), null), 409,
                "INVALID_RIDE_TRANSITION");
        expectProblem(transition(driverA, "DRIVER", ride, START, UUID.randomUUID(), null), 409,
                "INVALID_RIDE_TRANSITION");
        assertStatus(ride, "EN_COURSE");
    }

    // ---------------------------------------------------------------- périmètre du chauffeur (404)

    @ParameterizedTest(name = "{0}")
    @CsvSource({ARRIVE + ",ACCEPTEE", START + ",SUR_PLACE"})
    void theRideOfAnotherDriverIsNotFound(String operation, String from) throws Exception {
        UUID ride = insertRide(driverA, V1, shiftA, from);

        // Autre chauffeur, sur son propre véhicule.
        expectProblem(transition(driverB, "DRIVER", ride, operation, UUID.randomUUID(), null), 404,
                "RESOURCE_NOT_FOUND");
        // Autre chauffeur, depuis la tablette du véhicule de la course.
        String otherDriverOnT1 = TestTokens.driverOn(T1).subject(UUID.randomUUID().toString()).bearer();
        expectProblem(mvc.perform(post(path(ride, operation))
                        .header(HttpHeaders.AUTHORIZATION, otherDriverOnT1)
                        .header(KEY, UUID.randomUUID().toString())), 404, "RESOURCE_NOT_FOUND");

        assertStatus(ride, from);
        assertEventCount(ride, 0);
        assertThat(events.stream(RideStatusChanged.class)).isEmpty();
    }

    /** Règle « Tablette appelante » (ADR 0040) : depuis la tablette d'un autre véhicule, la course est inconnue. */
    @ParameterizedTest(name = "{0}")
    @CsvSource({ARRIVE + ",ACCEPTEE", START + ",SUR_PLACE"})
    void theAssignedDriverMovesTheRideOnlyFromTheTabletOfItsVehicle(String operation, String from) throws Exception {
        UUID ride = insertRide(driverA, V1, shiftA, from);

        String fromOtherTablet = TestTokens.driverOn(T2).subject(driverA.toString()).bearer();
        expectProblem(mvc.perform(post(path(ride, operation))
                        .header(HttpHeaders.AUTHORIZATION, fromOtherTablet)
                        .header(KEY, UUID.randomUUID().toString())), 404, "RESOURCE_NOT_FOUND");
        assertStatus(ride, from);
        assertEventCount(ride, 0);

        transition(driverA, "DRIVER", ride, operation, UUID.randomUUID(), null).andExpect(status().isOk());
        assertEventCount(ride, 1);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({ARRIVE, START})
    void anUnknownUnassignedOrMalformedRideIsNotFound(String operation) throws Exception {
        expectProblem(transition(driverA, "DRIVER", UUID.randomUUID(), operation, UUID.randomUUID(), null), 404,
                "RESOURCE_NOT_FOUND");
        UUID unassigned = insertRide(null, null, null, "DISPATCH_OPERATEUR");
        expectProblem(transition(driverA, "DRIVER", unassigned, operation, UUID.randomUUID(), null), 404,
                "RESOURCE_NOT_FOUND");
        expectProblem(as(driverA, "DRIVER", post(RIDES + "/pas-un-uuid/" + operation)
                        .header(KEY, UUID.randomUUID().toString())), 404, "RESOURCE_NOT_FOUND");
        assertStatus(unassigned, "DISPATCH_OPERATEUR");
    }

    // ---------------------------------------------------------------- corps et en-tête

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
        "latitude hors bornes|{\"position\":{\"lat\":91,\"lng\":0.2}}|position.lat",
        "longitude hors bornes|{\"position\":{\"lat\":0.1,\"lng\":-180.5}}|position.lng",
        "latitude absente|{\"position\":{\"lng\":0.2}}|position.lat",
        "longitude absente|{\"position\":{\"lat\":0.1}}|position.lng",
        "latitude non numérique|{\"position\":{\"lat\":\"nord\",\"lng\":0.2}}|position.lat",
        "heure sans fuseau|{\"occurredAt\":\"2026-11-06T08:00:00\"}|occurredAt",
    })
    void anInvalidBodyIsRefusedOnItsFieldBeforeAnything(String name, String body, String field) throws Exception {
        UUID ride = insertRide(driverA, V1, shiftA, "ACCEPTEE");

        expectProblem(transition(driverA, "DRIVER", ride, ARRIVE, UUID.randomUUID(), body), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value(field));

        assertStatus(ride, "ACCEPTEE");
        assertEventCount(ride, 0);
        assertStoredResponseCount(0);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({ARRIVE + ",ACCEPTEE", START + ",SUR_PLACE"})
    void theIdempotencyKeyIsRequiredAndIsAUuid(String operation, String from) throws Exception {
        UUID ride = insertRide(driverA, V1, shiftA, from);

        expectProblem(as(driverA, "DRIVER", post(path(ride, operation))), 400, "IDEMPOTENCY_KEY_MISSING");
        expectProblem(as(driverA, "DRIVER", post(path(ride, operation)).header(KEY, "pas-un-uuid")), 400,
                "VALIDATION_ERROR");

        assertStatus(ride, from);
        assertStoredResponseCount(0);
    }

    // ---------------------------------------------------------------- idempotence

    @ParameterizedTest(name = "{0}")
    @CsvSource({ARRIVE + ",ACCEPTEE,SUR_PLACE", START + ",SUR_PLACE,EN_COURSE"})
    void replayingTheSameRequestReturnsTheSameResponseWithoutASecondTransition(String operation, String from,
            String to) throws Exception {
        UUID ride = insertRide(driverA, V1, shiftA, from);
        UUID key = UUID.randomUUID();
        String body = "{\"position\":" + position() + "}";

        String first = transition(driverA, "DRIVER", ride, operation, key, body)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String replay = transition(driverA, "DRIVER", ride, operation, key, body)
                .andExpect(status().isOk())
                .andExpect(header().string(RideIdempotency.REPLAYED_HEADER, "true"))
                .andReturn().getResponse().getContentAsString();

        assertThat(JSON.readTree(replay)).isEqualTo(JSON.readTree(first));
        assertThat((String) JsonPath.read(replay, "$.status")).isEqualTo(to);
        assertEventCount(ride, 1);
        assertThat(events.stream(RideStatusChanged.class)).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT revision FROM fidju.rides WHERE id = ?", Long.class, ride))
                .isEqualTo(2L);
        assertStoredResponseCount(1);

        // Même clé, autre corps (sans position, autre position) ou autre course : refusé, rien n'est traité.
        expectProblem(transition(driverA, "DRIVER", ride, operation, key, null), 422, "IDEMPOTENCY_KEY_REUSED");
        expectProblem(transition(driverA, "DRIVER", ride, operation, key, "{\"position\":{\"lat\":0.1,\"lng\":0.2}}"),
                422, "IDEMPOTENCY_KEY_REUSED");
        UUID other = insertRide(driverB, V2, null, "DEMANDEE");
        expectProblem(transition(driverA, "DRIVER", other, operation, key, body), 422, "IDEMPOTENCY_KEY_REUSED");
        assertEventCount(ride, 1);
        assertStatus(ride, to);
    }

    /**
     * Constat B1 (ADR 0019) : le rejeu de l'arrivée redonne le numéro du client tant que la course est {@code SUR_PLACE},
     * plus après le démarrage ; le reste de la réponse mémorisée est rejoué tel quel.
     */
    @Test
    void replayingTheArrivalAfterTheStartNoLongerGivesTheCustomerNumber() throws Exception {
        UUID ride = insertRide(driverA, V1, shiftA, "ACCEPTEE");
        UUID key = UUID.randomUUID();
        transition(driverA, "DRIVER", ride, ARRIVE, key, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passenger.phoneNumber").value(PHONE));
        // Renvoi pendant SUR_PLACE (réponse perdue sur le réseau) : le numéro est encore livré.
        transition(driverA, "DRIVER", ride, ARRIVE, key, null)
                .andExpect(status().isOk())
                .andExpect(header().string(RideIdempotency.REPLAYED_HEADER, "true"))
                .andExpect(jsonPath("$.passenger.phoneNumber").value(PHONE));

        transition(driverA, "DRIVER", ride, START, UUID.randomUUID(), null).andExpect(status().isOk());

        String replay = transition(driverA, "DRIVER", ride, ARRIVE, key, null)
                .andExpect(status().isOk())
                .andExpect(header().string(RideIdempotency.REPLAYED_HEADER, "true"))
                .andExpect(jsonPath("$.status").value("SUR_PLACE"))
                .andExpect(jsonPath("$.passenger.phoneNumber").value(nullValue()))
                .andExpect(jsonPath("$.passenger.displayName").value(CUSTOMER_NAME))
                .andReturn().getResponse().getContentAsString();
        assertThat(replay).doesNotContain(PHONE).doesNotContain("700000009");
        assertStatus(ride, "EN_COURSE");
        assertEventCount(ride, 2);
    }

    /**
     * Remarque Codex sur la PR #207 (règle « Tablette appelante », ADR 0040 point 5) : après une arrivée réussie, la
     * tablette est dissociée de son véhicule ; le rejeu de la même requête, même clé, même tablette, reçoit
     * {@code 404 RESOURCE_NOT_FOUND} comme {@code getRide}, sans rien de la course ni du client, et n'est pas mémorisé.
     */
    @Test
    void replayingAfterTheTabletLeftTheVehicleIsNotFound() throws Exception {
        UUID ride = insertRide(driverA, V1, shiftA, "ACCEPTEE");
        UUID key = UUID.randomUUID();
        transition(driverA, "DRIVER", ride, ARRIVE, key, null).andExpect(status().isOk());

        jdbc.update("UPDATE fidju.tablets SET vehicle_id = NULL, associated_at = NULL WHERE id = ?", T1);

        String replay = expectProblem(transition(driverA, "DRIVER", ride, ARRIVE, key, null), 404,
                        "RESOURCE_NOT_FOUND")
                .andExpect(header().doesNotExist(RideIdempotency.REPLAYED_HEADER))
                .andReturn().getResponse().getContentAsString();
        assertThat(replay).doesNotContain(PHONE).doesNotContain("700000009").doesNotContain(CUSTOMER_NAME);
        mvc.perform(get(RIDES + "/" + ride).header(HttpHeaders.AUTHORIZATION, bearer(driverA, "DRIVER")))
                .andExpect(status().isNotFound());
        assertStatus(ride, "SUR_PLACE");
        assertEventCount(ride, 1);
        assertStoredResponseCount(1);
    }

    /**
     * Constat B1 (ADR 0040, point 5) : la tablette appelante entre dans l'empreinte ; la même clé et le même corps
     * envoyés par le même chauffeur depuis la tablette d'un autre véhicule sont refusés comme une clé réutilisée, sans
     * rejouer la réponse mémorisée.
     */
    @Test
    void replayingFromAnotherTabletIsRefusedAsAReusedKey() throws Exception {
        UUID ride = insertRide(driverA, V1, shiftA, "ACCEPTEE");
        UUID key = UUID.randomUUID();
        transition(driverA, "DRIVER", ride, ARRIVE, key, null).andExpect(status().isOk());

        String fromOtherTablet = TestTokens.driverOn(T2).subject(driverA.toString()).bearer();
        String refused = expectProblem(mvc.perform(post(path(ride, ARRIVE))
                                .header(HttpHeaders.AUTHORIZATION, fromOtherTablet)
                                .header(KEY, key.toString())),
                        422, "IDEMPOTENCY_KEY_REUSED")
                .andExpect(header().doesNotExist(RideIdempotency.REPLAYED_HEADER))
                .andReturn().getResponse().getContentAsString();
        assertThat(refused).doesNotContain(PHONE).doesNotContain(CUSTOMER_NAME).doesNotContain("\"passenger\"");

        assertStatus(ride, "SUR_PLACE");
        assertEventCount(ride, 1);
        assertStoredResponseCount(1);
    }

    /** La même clé pour l'autre opération sur la même course : une autre requête, refusée. */
    @Test
    void theSameKeyCannotServeBothOperations() throws Exception {
        UUID ride = insertRide(driverA, V1, shiftA, "ACCEPTEE");
        UUID key = UUID.randomUUID();

        transition(driverA, "DRIVER", ride, ARRIVE, key, null).andExpect(status().isOk());
        expectProblem(transition(driverA, "DRIVER", ride, START, key, null), 422, "IDEMPOTENCY_KEY_REUSED");

        assertStatus(ride, "SUR_PLACE");
        assertEventCount(ride, 1);
    }

    /** Corps absent et corps vide sont la même requête : le rejeu de l'un par l'autre rend la réponse mémorisée. */
    @Test
    void anAbsentBodyAndAnEmptyBodyAreTheSameRequest() throws Exception {
        UUID ride = insertRide(driverA, V1, shiftA, "ACCEPTEE");
        UUID key = UUID.randomUUID();

        transition(driverA, "DRIVER", ride, ARRIVE, key, null).andExpect(status().isOk());
        transition(driverA, "DRIVER", ride, ARRIVE, key, "{}")
                .andExpect(status().isOk())
                .andExpect(header().string(RideIdempotency.REPLAYED_HEADER, "true"));
        assertEventCount(ride, 1);
    }

    @Test
    void aRefusalIsStoredAndReplayedWithTheSameKey() throws Exception {
        UUID ride = insertRide(driverA, V1, shiftA, "SUR_PLACE");
        UUID key = UUID.randomUUID();

        expectProblem(transition(driverA, "DRIVER", ride, ARRIVE, key, null), 409, "INVALID_RIDE_TRANSITION");
        expectProblem(transition(driverA, "DRIVER", ride, ARRIVE, key, null), 409, "INVALID_RIDE_TRANSITION")
                .andExpect(header().string(RideIdempotency.REPLAYED_HEADER, "true"));

        assertStoredResponseCount(1);
        assertStatus(ride, "SUR_PLACE");
    }

    // ---------------------------------------------------------------- concurrence

    /** Deux arrivées simultanées (deux clés : deux gestes) ne font qu'une transition, grâce au verrou de la course. */
    @Test
    void twoSimultaneousArrivalsMakeOnlyOneTransition() throws Exception {
        UUID ride = insertRide(driverA, V1, shiftA, "ACCEPTEE");
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<MvcResult>> futures = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                Callable<MvcResult> call = () -> {
                    start.await();
                    return transition(driverA, "DRIVER", ride, ARRIVE, UUID.randomUUID(), null).andReturn();
                };
                futures.add(pool.submit(call));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<MvcResult> future : futures) {
                statuses.add(future.get(30, TimeUnit.SECONDS).getResponse().getStatus());
            }
            assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        } finally {
            pool.shutdownNow();
        }
        assertStatus(ride, "SUR_PLACE");
        assertEventCount(ride, 1);
    }

    /**
     * Démarrage qui attend le verrou d'une arrivée encore en cours (remarque Codex sur la PR #207) : une fois l'arrivée
     * validée, le démarrage relit la course dans un nouvel instantané et sa réponse porte l'heure d'arrivée écrite
     * dans le journal par l'arrivée, au lieu d'une heure nulle.
     */
    @Test
    void aStartWaitingForTheArrivalLockReadsTheArrivalTime() throws Exception {
        UUID ride = insertRide(driverA, V1, shiftA, "ACCEPTEE");
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (Connection arrival = dataSource.getConnection()) {
            arrival.setAutoCommit(false);
            try (PreparedStatement lock = arrival.prepareStatement(
                    "SELECT id FROM fidju.rides WHERE id = ? FOR UPDATE")) {
                lock.setObject(1, ride);
                lock.executeQuery().close();
            }
            try (PreparedStatement update = arrival.prepareStatement(
                    "UPDATE fidju.rides SET status = 'SUR_PLACE', version = 2, revision = 2 WHERE id = ?")) {
                update.setObject(1, ride);
                update.executeUpdate();
            }
            try (PreparedStatement journal = arrival.prepareStatement(
                    "INSERT INTO fidju.ride_events (id, ride_id, sequence, from_status, to_status, actor_user_id,"
                            + " actor_role, recorded_at) VALUES (?, ?, 2, 'ACCEPTEE', 'SUR_PLACE', ?, 'DRIVER', now())")) {
                journal.setObject(1, UUID.randomUUID());
                journal.setObject(2, ride);
                journal.setObject(3, driverA);
                journal.executeUpdate();
            }

            Future<MvcResult> start = pool.submit(
                    () -> transition(driverA, "DRIVER", ride, START, UUID.randomUUID(), null).andReturn());
            await().atMost(DELIVERY_WAIT).until(() -> jdbc.queryForObject(
                    "SELECT count(*) FROM pg_stat_activity WHERE datname = current_database()"
                            + " AND wait_event_type = 'Lock'",
                    Integer.class) > 0);
            arrival.commit();

            var response = start.get(30, TimeUnit.SECONDS).getResponse();
            assertThat(response.getStatus()).isEqualTo(200);
            String body = response.getContentAsString();
            assertThat((String) JsonPath.read(body, "$.status")).isEqualTo("EN_COURSE");
            assertThat((String) JsonPath.read(body, "$.arrivedAt")).matches(UTC_INSTANT);
        } finally {
            pool.shutdownNow();
        }
        assertStatus(ride, "EN_COURSE");
    }

    // ---------------------------------------------------------------- journaux

    @Test
    void neitherThePositionNorTheCustomerReachTheLogs(CapturedOutput output) throws Exception {
        UUID ride = insertRide(driverA, V1, shiftA, "ACCEPTEE");
        String withPosition = "{\"position\":" + position() + "}";

        transition(driverA, "DRIVER", ride, ARRIVE, UUID.randomUUID(), withPosition).andExpect(status().isOk());
        transition(driverA, "DRIVER", ride, START, UUID.randomUUID(), withPosition).andExpect(status().isOk());
        expectProblem(transition(driverA, "DRIVER", ride, START, UUID.randomUUID(), withPosition), 409,
                "INVALID_RIDE_TRANSITION");
        expectProblem(transition(driverA, "DRIVER", ride, ARRIVE, UUID.randomUUID(),
                        "{\"position\":{\"lat\":" + (90 + POSITION_LAT) + ",\"lng\":" + POSITION_LNG + "}}"),
                400, "VALIDATION_ERROR");

        assertThat(output.getAll())
                .contains("Course " + ride + " passée de ACCEPTEE à SUR_PLACE par le chauffeur " + driverA)
                .contains("Course " + ride + " passée de SUR_PLACE à EN_COURSE par le chauffeur " + driverA);
        for (String secret : List.of(String.valueOf(POSITION_LAT), String.valueOf(POSITION_LNG),
                String.valueOf(90 + POSITION_LAT), "4747474747", "5858585858", PHONE, "700000009", CUSTOMER_NAME)) {
            assertThat(output.getAll()).as("journaux").doesNotContain(secret);
        }
    }

    // ---------------------------------------------------------------- outils

    private static String path(UUID ride, String operation) {
        return RIDES + "/" + ride + "/" + operation;
    }

    private static String position() {
        return "{\"lat\":" + POSITION_LAT + ",\"lng\":" + POSITION_LNG + "}";
    }

    /** Transition par l'appelant ; {@code body} nul : requête sans corps ni type de contenu. */
    private ResultActions transition(UUID subject, String role, UUID ride, String operation, UUID key, String body)
            throws Exception {
        MockHttpServletRequestBuilder request = post(path(ride, operation)).header(KEY, key.toString());
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return as(subject, role, request);
    }

    /** Jeton du rôle ; un chauffeur appelle depuis la tablette du véhicule de son service ({@link #tabletOfDriver}). */
    private String bearer(UUID subject, String role) {
        TestTokens.Builder token = role.equals("DRIVER")
                ? TestTokens.driverOn(tabletOfDriver(subject))
                : TestTokens.tokenFor(role);
        return token.subject(subject.toString()).bearer();
    }

    private ResultActions as(UUID subject, String role, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer(subject, role)));
    }

    private static ResultActions expectProblem(ResultActions actions, int status, String code) throws Exception {
        return actions.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.type").value(
                        "https://fidju.sn/problems/" + code.toLowerCase(Locale.ROOT).replace('_', '-')))
                .andExpect(jsonPath("$.title").value(notNullValue()))
                .andExpect(jsonPath("$.detail").value(notNullValue()));
    }

    private RideStatusChanged singleEvent() {
        List<RideStatusChanged> changes = events.stream(RideStatusChanged.class).toList();
        assertThat(changes).hasSize(1);
        return changes.get(0);
    }

    /** Dernière ligne du journal des événements de la course, heures au format du contrat (UTC, millisecondes). */
    private Map<String, Object> journalLine(UUID ride) {
        return jdbc.queryForMap(
                "SELECT sequence, from_status, to_status, actor_user_id::text AS actor, actor_role,"
                        + " to_char(occurred_at AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS.MS\"Z\"') AS occurred,"
                        + " to_char(recorded_at AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS.MS\"Z\"') AS recorded"
                        + " FROM fidju.ride_events WHERE ride_id = ? ORDER BY sequence DESC LIMIT 1",
                ride);
    }

    private void assertStatus(UUID ride, String expected) {
        assertThat(jdbc.queryForObject("SELECT status FROM fidju.rides WHERE id = ?", String.class, ride))
                .isEqualTo(expected);
    }

    private void assertEventCount(UUID ride, int expected) {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.ride_events WHERE ride_id = ?", Integer.class, ride))
                .isEqualTo(expected);
    }

    private void assertStoredResponseCount(int expected) {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.ride_idempotent_requests", Integer.class))
                .isEqualTo(expected);
    }

    private void insertVehicle(UUID id, String plate) {
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status, created_at)"
                        + " VALUES (?, ?, 'Modèle fictif', 3, 1000, 'ACTIVE', now())",
                id,
                plate);
    }

    private UUID insertOpenShift(UUID driver, UUID vehicle) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                        + " VALUES (?, ?, ?, 'OPEN', '2026-11-06T06:00:00Z', 1000)",
                id,
                driver,
                vehicle);
        return id;
    }

    private UUID insertRide(UUID driver, UUID vehicle, UUID shift, String status) {
        return insertRide("OPERATEUR", driver, vehicle, shift, status);
    }

    /**
     * Course écrite directement, version et révision à 1 (aucun événement de création : le test ne lit que les
     * événements qu'il provoque). Course saisie par l'opérateur : client fictif (numéro, nom, langue fr) et estimation ;
     * course hélée : sans client. Une course {@code ANNULEE} porte une annulation fictive par le chauffeur.
     */
    private UUID insertRide(String origin, UUID driver, UUID vehicle, UUID shift, String status) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        boolean operator = origin.equals("OPERATEUR");
        boolean started = origin.equals("HELEE") || Set.of("EN_COURSE", "TERMINEE", "PAYEE").contains(status);
        boolean accepted = operator && driver != null;
        boolean cancelled = status.equals("ANNULEE");
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, customer_phone, customer_name, customer_language, price_estimate_id,"
                        + " created_at, accepted_at, started_at, cancelled_at, cancelled_by_user_id, cancelled_by_role,"
                        + " cancellation_reason, cancelled_from_status) VALUES (?, ?, ?, 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH', ?, ?, ?, ?,"
                        + " now(), CASE WHEN ? THEN now() END, CASE WHEN ? THEN now() END,"
                        + " CASE WHEN ? THEN now() END, ?, ?, ?, ?)",
                id,
                origin,
                status,
                driver,
                vehicle,
                shift,
                fare,
                operator ? PHONE : null,
                operator ? CUSTOMER_NAME : null,
                operator ? "fr" : null,
                operator ? UUID.randomUUID() : null,
                accepted,
                started,
                cancelled,
                cancelled ? (driver != null ? driver : UUID.randomUUID()) : null,
                cancelled ? "DRIVER" : null,
                cancelled ? "Motif fictif" : null,
                cancelled ? "ACCEPTEE" : null);
        return id;
    }

    /**
     * Tablette du véhicule du service le plus récent du chauffeur, celle de V1 s'il n'en a pas : le chauffeur appelle
     * depuis la tablette de son véhicule (règle « Tablette appelante », ADR 0040).
     */
    private UUID tabletOfDriver(UUID driver) {
        List<UUID> vehicles = jdbc.query(
                "SELECT vehicle_id FROM fidju.shifts WHERE driver_id = ? ORDER BY started_at DESC",
                (row, index) -> row.getObject(1, UUID.class),
                driver);
        return !vehicles.isEmpty() && V2.equals(vehicles.get(0)) ? T2 : T1;
    }
}
