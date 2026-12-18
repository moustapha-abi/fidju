package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import java.sql.Timestamp;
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
 * Course hélée et consultation d'une course (L1-RID-03, partie 1) de bout en bout dans le cœur : jetons signés
 * localement et contrôles réels de la sécurité, contrôleur, idempotence, service, modules Chauffeurs, Flotte,
 * Tarification et Suivi, et vraie base PostgreSQL avec PostGIS (Testcontainers).
 *
 * <p>Chaque test part de tables vides, avec deux véhicules actifs, et les laisse vides : les autres classes de test
 * suppriment services et véhicules, que les courses référencent.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0 (golfe de Guinée), zone de
 * service carrée arbitraire ; aucun ne décrit un lieu réel. Identifiants de chauffeurs tirés au hasard.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@RecordApplicationEvents
@ExtendWith(OutputCaptureExtension.class)
class RideApiIntegrationTests {

    private static final String HAILED = "/api/v1/driver/hailed-rides";
    private static final String RIDES = "/api/v1/rides/";
    private static final String KEY = "Idempotency-Key";
    private static final String UUID_V7 = "[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[0-9a-f]{4}-[0-9a-f]{12}";
    private static final String UTC_INSTANT = "\\d{4}-\\d{2}-\\d{2}T[0-9:.]+Z";

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000001e1");
    private static final UUID V2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000001e2");

    /** Tablettes des véhicules V1 et V2 (ADR 0040). */
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000001f1");
    private static final UUID T2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000001f2");

    /** Données de test fictives : carré arbitraire de 1 degré de côté autour de (0,5 ; 0,5). */
    private static final String TEST_SERVICE_SQUARE =
            "{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1,0],[1,1],[0,1],[0,0]]]}";

    /** Coordonnées fictives et reconnaissables, pour vérifier qu'elles n'apparaissent dans aucun journal. */
    private static final double PICKUP_LAT = 0.4242424242;
    private static final double PICKUP_LNG = 0.7373737373;
    private static final double DROPOFF_LAT = 0.5151515151;
    private static final double DROPOFF_LNG = 0.6262626262;
    private static final String DROPOFF_LABEL = "Repère fictif de test";

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");
    private static final Set<String> READ_ROLES = Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT");

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationEvents events;

    private UUID driverA;
    private UUID driverB;

    @BeforeEach
    void emptyTables() {
        emptyRideTables();
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
        // Les créneaux planifiés (V12) référencent les véhicules et les services : supprimés d'abord.
        jdbc.update("DELETE FROM fidju.planned_shift_changes");
        jdbc.update("DELETE FROM fidju.planned_shifts");
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.shifts");
        // Les plans d'entretien (module fleet) référencent les véhicules (maintenance_plans_vehicle_fk).
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
        jdbc.update("DELETE FROM fidju.zones");
        insertVehicle(V1, "ZG-201", "T1");
        insertVehicle(V2, "ZG-202", null);
        TestTablets.insert(jdbc, T1, V1);
        TestTablets.insert(jdbc, T2, V2);
        driverA = UUID.randomUUID();
        driverB = UUID.randomUUID();
        TestTablets.ensureRoleTablet(jdbc);
    }

    @AfterEach
    void leaveNoRide() {
        emptyRideTables();
    }

    private void emptyRideTables() {
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        jdbc.update("DELETE FROM fidju.ride_idempotent_requests");
    }

    // ---------------------------------------------------------------- rôles (x-roles du contrat)

    static Stream<String> allRoles() {
        return ALL_ROLES.stream().sorted();
    }

    @Test
    void bothRoutesRequireAToken() throws Exception {
        mvc.perform(hailedRequest(UUID.randomUUID(), pickupBody()))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        mvc.perform(get(RIDES + UUID.randomUUID()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        assertRideCount(0);
    }

    /** Seul DRIVER crée une course hélée ; TABLET, comme tout autre rôle, est refusé par le filtre (issues #27, #64). */
    @ParameterizedTest(name = "createHailedRide en {0}")
    @MethodSource("allRoles")
    void onlyDriversCreateHailedRides(String role) throws Exception {
        var response = mvc.perform(hailedRequest(UUID.randomUUID(), pickupBody())
                        .header(HttpHeaders.AUTHORIZATION, bearer(role)))
                .andReturn()
                .getResponse();

        if (role.equals("DRIVER")) {
            // Chauffeur sans service ouvert : la route est atteinte.
            assertThat(response.getStatus()).isEqualTo(409);
            assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("NO_OPEN_SHIFT");
        } else {
            assertThat(response.getStatus()).as(role).isEqualTo(403);
            assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("FORBIDDEN");
        }
        assertRideCount(0);
    }

    /** getRide : PASSENGER, DRIVER, OPERATOR, FLEET_MANAGER, SUPPORT ; ni ADMIN ni TABLET. */
    @ParameterizedTest(name = "getRide en {0}")
    @MethodSource("allRoles")
    void getRideAcceptsExactlyTheRolesOfTheContract(String role) throws Exception {
        var response = mvc.perform(get(RIDES + UUID.randomUUID()).header(HttpHeaders.AUTHORIZATION, bearer(role)))
                .andReturn()
                .getResponse();

        String code = JsonPath.read(response.getContentAsString(), "$.code");
        if (READ_ROLES.contains(role)) {
            assertThat(response.getStatus()).as(role).isEqualTo(404);
            assertThat(code).isEqualTo("RESOURCE_NOT_FOUND");
        } else {
            assertThat(response.getStatus()).as(role).isEqualTo(403);
            assertThat(code).isEqualTo("FORBIDDEN");
        }
    }

    @Test
    void aDriverWhoseSubjectIsNotAnAccountIdentifierIsRefused() throws Exception {
        String bearer = TestTokens.driverOn(T1).subject("chauffeur-42").bearer();
        insertOpenShift(driverA, V1, "2026-01-01T00:00:00Z", null);
        mvc.perform(hailedRequest(UUID.randomUUID(), pickupBody()).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(content().string(not(org.hamcrest.Matchers.containsString("chauffeur-42"))));
        assertRideCount(0);
        assertStoredResponseCount(0);
    }

    // ---------------------------------------------------------------- tablette appelante (ADR 0040, contrat 3.2.0)

    @Test
    void aHailedRideNeedsAnOpenShiftOnTheVehicleOfTheCallingTablet() throws Exception {
        insertOpenShift(driverA, V1, "2026-01-01T00:00:00Z", null);

        // Depuis la tablette de V2 : le service ouvert sur V1 n'est pas un service de cette tablette.
        expectProblem(asFrom(T2, driverA, hailedRequest(UUID.randomUUID(), pickupBody())), 409, "NO_OPEN_SHIFT");
        assertRideCount(0);

        String created = asFrom(T1, driverA, hailedRequest(UUID.randomUUID(), pickupBody()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.vehicle.id").value(V1.toString()))
                .andReturn().getResponse().getContentAsString();
        String rideId = JsonPath.read(created, "$.id");

        // La course n'est lisible que depuis la tablette du véhicule de son service.
        asFrom(T1, driverA, get(RIDES + rideId)).andExpect(status().isOk());
        expectProblem(asFrom(T2, driverA, get(RIDES + rideId)), 404, "RESOURCE_NOT_FOUND");
    }

    @Test
    void aDriverTokenFromAnotherClientOrARevokedTabletIsRefused() throws Exception {
        insertOpenShift(driverA, V1, "2026-01-01T00:00:00Z", null);
        String otherClient = TestTokens.token("fidju-driver-app", "DRIVER").subject(driverA.toString()).bearer();
        expectProblem(mvc.perform(hailedRequest(UUID.randomUUID(), pickupBody())
                        .header(HttpHeaders.AUTHORIZATION, otherClient)), 403, "TABLET_IDENTITY_REQUIRED");

        TestTablets.revoke(jdbc, T1);
        expectProblem(asFrom(T1, driverA, hailedRequest(UUID.randomUUID(), pickupBody())), 403, "TABLET_REVOKED");
        expectProblem(asFrom(T1, driverA, get(RIDES + UUID.randomUUID())), 403, "TABLET_REVOKED");
        assertRideCount(0);
        assertStoredResponseCount(0);
    }

    // ---------------------------------------------------------------- création nominale

    @Test
    void aDriverStartsAHailedRideOnTheOpenShift() throws Exception {
        UUID shiftId = insertOpenShift(driverA, V1, "2026-01-01T00:00:00Z", null);
        Map<String, Object> fare = currentFare();
        long price = (Long) fare.get("price_xof");

        String body = create(driverA, UUID.randomUUID(), pickupBody())
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(header().doesNotExist(RideIdempotency.REPLAYED_HEADER))
                .andExpect(jsonPath("$.id").value(matchesPattern(UUID_V7)))
                .andExpect(jsonPath("$.origin").value("HELEE"))
                .andExpect(jsonPath("$.status").value("EN_COURSE"))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.revision").value(1))
                .andExpect(jsonPath("$.passenger").value(nullValue()))
                .andExpect(jsonPath("$.driver").value(nullValue()))
                .andExpect(jsonPath("$.vehicle.id").value(V1.toString()))
                .andExpect(jsonPath("$.vehicle.plateNumber").value("ZG-201"))
                .andExpect(jsonPath("$.vehicle.fleetNumber").value("T1"))
                .andExpect(jsonPath("$.shiftId").value(shiftId.toString()))
                .andExpect(jsonPath("$.pickup.point.lat").value(PICKUP_LAT))
                .andExpect(jsonPath("$.pickup.point.lng").value(PICKUP_LNG))
                .andExpect(jsonPath("$.pickup.label").value(nullValue()))
                .andExpect(jsonPath("$.dropoff").value(nullValue()))
                .andExpect(jsonPath("$.priceEstimateId").value(nullValue()))
                .andExpect(jsonPath("$.announcedPriceXof").value((int) price))
                .andExpect(jsonPath("$.promoCode").value(nullValue()))
                .andExpect(jsonPath("$.discountXof").value(0))
                .andExpect(jsonPath("$.amountDueXof").value((int) price))
                .andExpect(jsonPath("$.finalPriceXof").value(nullValue()))
                .andExpect(jsonPath("$.paymentMethod").value("CASH"))
                .andExpect(jsonPath("$.paymentStatus").value(nullValue()))
                .andExpect(jsonPath("$.createdAt").value(matchesPattern(UTC_INSTANT)))
                .andExpect(jsonPath("$.startedAt").value(matchesPattern(UTC_INSTANT)))
                .andExpect(jsonPath("$.completedAt").value(nullValue()))
                .andReturn().getResponse().getContentAsString();
        UUID rideId = UUID.fromString(JsonPath.read(body, "$.id"));

        Map<String, Object> ride = jdbc.queryForMap("SELECT * FROM fidju.rides WHERE id = ?", rideId);
        assertThat(ride.get("origin")).isEqualTo("HELEE");
        assertThat(ride.get("status")).isEqualTo("EN_COURSE");
        assertThat(ride.get("driver_id")).isEqualTo(driverA);
        assertThat(ride.get("vehicle_id")).isEqualTo(V1);
        assertThat(ride.get("shift_id")).isEqualTo(shiftId);
        assertThat(ride.get("fare_id")).isEqualTo(fare.get("id"));
        assertThat(ride.get("announced_price_xof")).isEqualTo(price);
        assertThat(ride.get("version")).isEqualTo(1L);
        assertThat(ride.get("revision")).isEqualTo(1L);

        // Transition journalisée : création, de « aucun statut » à EN_COURSE, par le chauffeur.
        List<Map<String, Object>> journal =
                jdbc.queryForList("SELECT * FROM fidju.ride_events WHERE ride_id = ?", rideId);
        assertThat(journal).hasSize(1);
        Map<String, Object> event = journal.get(0);
        assertThat(event.get("sequence")).isEqualTo(1L);
        assertThat(event.get("from_status")).isNull();
        assertThat(event.get("to_status")).isEqualTo("EN_COURSE");
        assertThat(event.get("actor_role")).isEqualTo("DRIVER");
        assertThat(event.get("actor_user_id")).isEqualTo(driverA);
        assertThat(event.get("occurred_at")).isNull();
        assertThat(event.get("recorded_at")).isNotNull();

        List<RideStatusChanged> published = events.stream(RideStatusChanged.class).toList();
        assertThat(published).hasSize(1);
        RideStatusChanged changed = published.get(0);
        assertThat(changed.rideId()).isEqualTo(rideId);
        assertThat(changed.version()).isEqualTo(1L);
        assertThat(changed.revision()).isEqualTo(1L);
        assertThat(changed.origin()).isEqualTo(RideOrigin.HELEE);
        assertThat(changed.fromStatus()).isNull();
        assertThat(changed.toStatus()).isEqualTo(RideStatus.EN_COURSE);
        assertThat(changed.actor()).isEqualTo(new RideStatusChanged.Actor(driverA, Role.DRIVER));
        assertThat(changed.passengerId()).isNull();
        assertThat(changed.driverId()).isEqualTo(driverA);
        assertThat(changed.vehicleId()).isEqualTo(V1);
        assertThat(changed.shiftId()).isEqualTo(shiftId);
        assertThat(changed.occurredAt()).isEqualTo(((Timestamp) event.get("recorded_at")).toInstant());
    }

    @Test
    void theVehicleComesFromTheShiftNeverFromTheClient() throws Exception {
        insertOpenShift(driverA, V1, "2026-01-01T00:00:00Z", null);
        String body = "{\"vehicleId\":\"" + V2 + "\",\"pickup\":{\"lat\":0.1,\"lng\":0.2}}";

        create(driverA, UUID.randomUUID(), body)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.vehicle.id").value(V1.toString()));
    }

    @Test
    void aQueuedRideKeepsTheDeviceTimeAndItsDestination() throws Exception {
        insertServiceZone();
        Instant shiftStart = Instant.now().minus(2, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MILLIS);
        insertOpenShift(driverA, V1, shiftStart.toString(), null);
        Instant gesture = Instant.now().minus(1, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MILLIS);
        String body = "{\"pickup\":" + point(PICKUP_LAT, PICKUP_LNG) + ",\"dropoff\":{\"point\":"
                + point(DROPOFF_LAT, DROPOFF_LNG) + ",\"label\":\"" + DROPOFF_LABEL + "\"},\"occurredAt\":\""
                + gesture + "\"}";

        String created = create(driverA, UUID.randomUUID(), body)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.dropoff.point.lat").value(DROPOFF_LAT))
                .andExpect(jsonPath("$.dropoff.point.lng").value(DROPOFF_LNG))
                .andExpect(jsonPath("$.dropoff.label").value(DROPOFF_LABEL))
                .andExpect(jsonPath("$.dropoff.landmarkId").value(nullValue()))
                .andReturn().getResponse().getContentAsString();
        UUID rideId = UUID.fromString(JsonPath.read(created, "$.id"));

        Timestamp occurredAt = jdbc.queryForObject(
                "SELECT occurred_at FROM fidju.ride_events WHERE ride_id = ?", Timestamp.class, rideId);
        assertThat(occurredAt.toInstant()).isEqualTo(gesture);
        assertThat(events.stream(RideStatusChanged.class).findFirst().orElseThrow().occurredAt()).isEqualTo(gesture);
        // L'heure du serveur fait foi pour la course (ADR 0015, point 6) : création et prise en charge à la réception.
        Timestamp createdAt =
                jdbc.queryForObject("SELECT created_at FROM fidju.rides WHERE id = ?", Timestamp.class, rideId);
        assertThat(createdAt.toInstant()).isAfter(gesture);
    }

    // ---------------------------------------------------------------- refus métier

    @Test
    void withoutAnOpenShiftTheRideIsRefused() throws Exception {
        insertClosedShift(driverA, V1);

        expectProblem(create(driverA, UUID.randomUUID(), pickupBody()), 409, "NO_OPEN_SHIFT");
        assertRideCount(0);
        // Refus métier mémorisé avec la clé d'idempotence.
        assertStoredResponseCount(1);
        assertThat(events.stream(RideStatusChanged.class)).isEmpty();
    }

    @Test
    void aDriverWithAnActiveRideCannotStartAnother() throws Exception {
        insertOpenShift(driverA, V1, "2026-01-01T00:00:00Z", null);
        create(driverA, UUID.randomUUID(), pickupBody()).andExpect(status().isCreated());

        expectProblem(create(driverA, UUID.randomUUID(), pickupBody()), 409, "RIDE_IN_PROGRESS");
        assertRideCount(1);
        assertThat(events.stream(RideStatusChanged.class)).hasSize(1);
    }

    @Test
    void twoSimultaneousHailedRidesOfTheSameDriverGiveOneRide() throws Exception {
        insertOpenShift(driverA, V1, "2026-01-01T00:00:00Z", null);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Callable<MvcResult>> calls = List.of(
                    () -> {
                        start.await();
                        return create(driverA, UUID.randomUUID(), pickupBody()).andReturn();
                    },
                    () -> {
                        start.await();
                        return create(driverA, UUID.randomUUID(), pickupBody()).andReturn();
                    });
            List<Future<MvcResult>> futures = new ArrayList<>();
            for (Callable<MvcResult> call : calls) {
                futures.add(pool.submit(call));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<MvcResult> future : futures) {
                statuses.add(future.get().getResponse().getStatus());
            }
            assertThat(statuses).containsExactlyInAnyOrder(201, 409);
        } finally {
            pool.shutdownNow();
        }
        assertRideCount(1);
    }

    @Test
    void aDestinationOutsideTheServiceAreaIsRefused() throws Exception {
        insertServiceZone();
        insertOpenShift(driverA, V1, "2026-01-01T00:00:00Z", null);
        String body = "{\"pickup\":" + point(PICKUP_LAT, PICKUP_LNG) + ",\"dropoff\":{\"point\":"
                + point(1.5, 1.5) + "}}";

        expectProblem(create(driverA, UUID.randomUUID(), body), 422, "OUTSIDE_SERVICE_AREA");
        assertRideCount(0);
    }

    // ---------------------------------------------------------------- heure du geste : information, jamais un refus

    /**
     * Horloge de la tablette en avance : l'heure du geste est dans le futur. La course est acceptée (un refus serait
     * définitif pour la file locale), l'heure est conservée telle quelle, et l'heure de réception fait foi (ADR 0015,
     * point 6).
     */
    @Test
    void aGestureTimeInTheFutureIsAcceptedAndKeptAsIs() throws Exception {
        insertOpenShift(driverA, V1, "2026-01-01T00:00:00Z", null);
        Instant gesture = Instant.now().plus(1, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MILLIS);

        assertGestureTimeKeptAsInformation(gesture);
    }

    /** Heure du geste antérieure au début du service (horloge de la tablette en retard) : acceptée, conservée. */
    @Test
    void aGestureTimeBeforeTheShiftStartIsAcceptedAndKeptAsIs() throws Exception {
        Instant shiftStart = Instant.now().minus(1, ChronoUnit.HOURS);
        insertOpenShift(driverA, V1, shiftStart.toString(), null);
        Instant gesture = shiftStart.minus(10, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.MILLIS);

        assertGestureTimeKeptAsInformation(gesture);
    }

    /** Ouverture et course mises en file pendant la même coupure : la course est acceptée, son heure conservée. */
    @Test
    void aGestureAfterAQueuedShiftOpeningIsAccepted() throws Exception {
        Instant received = Instant.now().minus(1, ChronoUnit.MINUTES);
        Instant openedOnDevice = received.minus(2, ChronoUnit.HOURS);
        insertOpenShift(driverA, V1, received.toString(), openedOnDevice.toString());
        Instant gesture = openedOnDevice.plus(30, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.MILLIS);

        assertGestureTimeKeptAsInformation(gesture);
    }

    /**
     * Crée une course hélée avec l'heure du geste donnée, puis vérifie : course créée ; heure du geste conservée telle
     * quelle sur le journal et dans {@link RideStatusChanged} ; création et prise en charge à l'heure de réception par le
     * serveur, dans la réponse comme en base.
     */
    private void assertGestureTimeKeptAsInformation(Instant gesture) throws Exception {
        String body = "{\"pickup\":" + point(0.1, 0.2) + ",\"occurredAt\":\"" + gesture + "\"}";
        Instant before = Instant.now().truncatedTo(ChronoUnit.MILLIS);

        String created = create(driverA, UUID.randomUUID(), body)
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        Instant after = Instant.now();
        UUID rideId = UUID.fromString(JsonPath.read(created, "$.id"));
        Timestamp occurredAt = jdbc.queryForObject(
                "SELECT occurred_at FROM fidju.ride_events WHERE ride_id = ?", Timestamp.class, rideId);
        assertThat(occurredAt.toInstant()).isEqualTo(gesture);
        assertThat(events.stream(RideStatusChanged.class).findFirst().orElseThrow().occurredAt()).isEqualTo(gesture);

        Map<String, Object> ride =
                jdbc.queryForMap("SELECT created_at, started_at FROM fidju.rides WHERE id = ?", rideId);
        Instant createdAt = ((Timestamp) ride.get("created_at")).toInstant();
        Instant startedAt = ((Timestamp) ride.get("started_at")).toInstant();
        assertThat(createdAt).isBetween(before, after).isNotEqualTo(gesture);
        assertThat(startedAt).isEqualTo(createdAt);
        assertThat(Instant.parse(JsonPath.read(created, "$.createdAt"))).isEqualTo(createdAt);
        assertThat(Instant.parse(JsonPath.read(created, "$.startedAt"))).isEqualTo(createdAt);
        Timestamp recordedAt = jdbc.queryForObject(
                "SELECT recorded_at FROM fidju.ride_events WHERE ride_id = ?", Timestamp.class, rideId);
        assertThat(recordedAt.toInstant()).isEqualTo(createdAt);
        assertRideCount(1);
    }

    // ---------------------------------------------------------------- lecture du corps

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
        "{}",
        "{\"pickup\":null}",
        "{\"pickup\":{\"lng\":0.2}}",
        "{\"pickup\":{\"lat\":0.1}}",
        "{\"pickup\":{\"lat\":90.0001,\"lng\":0.2}}",
        "{\"pickup\":{\"lat\":-90.5,\"lng\":0.2}}",
        "{\"pickup\":{\"lat\":0.1,\"lng\":180.25}}",
        "{\"pickup\":{\"lat\":0.1,\"lng\":-181}}",
        "{\"pickup\":{\"lat\":\"NaN\",\"lng\":0.2}}",
        "{\"pickup\":{\"lat\":0.1,\"lng\":\"Infinity\"}}",
        "{\"pickup\":{\"lat\":\"douze\",\"lng\":0.2}}",
        "{\"pickup\":{\"lat\":0.1,\"lng\":0.2},\"dropoff\":{}}",
        "{\"pickup\":{\"lat\":0.1,\"lng\":0.2},\"dropoff\":{\"point\":{\"lat\":95,\"lng\":0.2}}}",
        "{\"pickup\":{\"lat\":0.1,\"lng\":0.2},\"occurredAt\":\"2026-10-30T07:00:00\"}",
        "pas du JSON"
    })
    void anInvalidBodyIsRefusedWithoutBeingStored(String body) throws Exception {
        insertOpenShift(driverA, V1, "2026-01-01T00:00:00Z", null);

        expectProblem(create(driverA, UUID.randomUUID(), body), 400, "VALIDATION_ERROR")
                .andExpect(content().string(not(org.hamcrest.Matchers.containsString("90.0001"))))
                .andExpect(content().string(not(org.hamcrest.Matchers.containsString("180.25"))));
        assertRideCount(0);
        assertStoredResponseCount(0);
    }

    @Test
    void aLabelOfMoreThan200CharactersIsRefused() throws Exception {
        insertOpenShift(driverA, V1, "2026-01-01T00:00:00Z", null);
        String body = "{\"pickup\":" + point(0.1, 0.2) + ",\"dropoff\":{\"point\":" + point(0.5, 0.5)
                + ",\"label\":\"" + "x".repeat(201) + "\"}}";

        expectProblem(create(driverA, UUID.randomUUID(), body), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("dropoff.label"));
        assertRideCount(0);
    }

    @Test
    void theIdempotencyKeyIsRequired() throws Exception {
        insertOpenShift(driverA, V1, "2026-01-01T00:00:00Z", null);
        expectProblem(
                as(driverA, post(HAILED).contentType(MediaType.APPLICATION_JSON).content(pickupBody())),
                400,
                "IDEMPOTENCY_KEY_MISSING");
        expectProblem(
                as(driverA, post(HAILED).header(KEY, "pas-un-uuid").contentType(MediaType.APPLICATION_JSON)
                        .content(pickupBody())),
                400,
                "VALIDATION_ERROR");
        assertRideCount(0);
    }

    // ---------------------------------------------------------------- idempotence

    @Test
    void replayingTheSameRequestReturnsTheSameResponseWithoutASecondRide() throws Exception {
        insertOpenShift(driverA, V1, "2026-01-01T00:00:00Z", null);
        UUID key = UUID.randomUUID();
        String first = create(driverA, key, pickupBody())
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        String replay = create(driverA, key, pickupBody())
                .andExpect(status().isCreated())
                .andExpect(header().string(RideIdempotency.REPLAYED_HEADER, "true"))
                .andReturn().getResponse().getContentAsString();

        assertThat(JSON.readTree(replay)).isEqualTo(JSON.readTree(first));
        assertRideCount(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.ride_events", Integer.class)).isEqualTo(1);
        assertThat(events.stream(RideStatusChanged.class)).hasSize(1);
    }

    @Test
    void reusingAKeyForAnotherRequestIsRefused() throws Exception {
        insertOpenShift(driverA, V1, "2026-01-01T00:00:00Z", null);
        UUID key = UUID.randomUUID();
        create(driverA, key, pickupBody()).andExpect(status().isCreated());

        expectProblem(create(driverA, key, "{\"pickup\":" + point(0.3, 0.3) + "}"), 422, "IDEMPOTENCY_KEY_REUSED");
        assertRideCount(1);
    }

    @Test
    void theSameKeyFromAnotherCallerIsAnIndependentRequest() throws Exception {
        insertOpenShift(driverA, V1, "2026-01-01T00:00:00Z", null);
        insertOpenShift(driverB, V2, "2026-01-01T00:00:00Z", null);
        UUID key = UUID.randomUUID();

        String rideA = create(driverA, key, pickupBody())
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String rideB = create(driverB, key, pickupBody())
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist(RideIdempotency.REPLAYED_HEADER))
                .andExpect(jsonPath("$.vehicle.id").value(V2.toString()))
                .andReturn().getResponse().getContentAsString();

        assertThat((String) JsonPath.read(rideB, "$.id")).isNotEqualTo(JsonPath.read(rideA, "$.id"));
        assertRideCount(2);
    }

    @Test
    void aStoredRefusalIsReplayedEvenAfterTheShiftIsOpened() throws Exception {
        UUID key = UUID.randomUUID();
        expectProblem(create(driverA, key, pickupBody()), 409, "NO_OPEN_SHIFT");
        insertOpenShift(driverA, V1, "2026-01-01T00:00:00Z", null);

        expectProblem(create(driverA, key, pickupBody()), 409, "NO_OPEN_SHIFT")
                .andExpect(header().string(RideIdempotency.REPLAYED_HEADER, "true"));
        assertRideCount(0);
    }

    // ---------------------------------------------------------------- consultation

    @Test
    void theDriverReadsTheRideAsCreated() throws Exception {
        insertOpenShift(driverA, V1, "2026-01-01T00:00:00Z", null);
        String created = create(driverA, UUID.randomUUID(), pickupBody())
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String rideId = JsonPath.read(created, "$.id");

        String read = as(driverA, get(RIDES + rideId))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andReturn().getResponse().getContentAsString();

        assertThat(JSON.readTree(read)).isEqualTo(JSON.readTree(created));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"OPERATOR", "FLEET_MANAGER", "SUPPORT"})
    void theBackOfficeReadsEveryRide(String role) throws Exception {
        insertOpenShift(driverA, V1, "2026-01-01T00:00:00Z", null);
        String created = create(driverA, UUID.randomUUID(), pickupBody())
                .andReturn().getResponse().getContentAsString();
        String rideId = JsonPath.read(created, "$.id");

        String read = mvc.perform(get(RIDES + rideId).header(HttpHeaders.AUTHORIZATION, bearer(role)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(JSON.readTree(read)).isEqualTo(JSON.readTree(created));
    }

    /** Course d'un autre chauffeur, course inconnue, identifiant mal formé : la même réponse, rien n'est révélé. */
    @Test
    void anotherDriversRideLooksExactlyLikeAnUnknownRide() throws Exception {
        insertOpenShift(driverA, V1, "2026-01-01T00:00:00Z", null);
        String created = create(driverA, UUID.randomUUID(), pickupBody())
                .andReturn().getResponse().getContentAsString();
        String rideId = JsonPath.read(created, "$.id");

        JsonNode otherDriver = problemOf(expectProblem(as(driverB, get(RIDES + rideId)), 404, "RESOURCE_NOT_FOUND"));
        JsonNode unknown =
                problemOf(expectProblem(as(driverB, get(RIDES + UUID.randomUUID())), 404, "RESOURCE_NOT_FOUND"));
        JsonNode malformed = problemOf(expectProblem(as(driverB, get(RIDES + "pas-un-uuid")), 404, "RESOURCE_NOT_FOUND"));
        JsonNode passenger = problemOf(expectProblem(
                mvc.perform(get(RIDES + rideId).header(HttpHeaders.AUTHORIZATION, bearer("PASSENGER"))),
                404,
                "RESOURCE_NOT_FOUND"));

        for (JsonNode other : List.of(unknown, malformed, passenger)) {
            for (String field : List.of("type", "title", "status", "detail", "code")) {
                assertThat(other.get(field)).as(field).isEqualTo(otherDriver.get(field));
            }
        }
    }

    // ---------------------------------------------------------------- journaux

    @Test
    void noCoordinateNorPlaceLabelReachesTheLogs(CapturedOutput output) throws Exception {
        insertServiceZone();
        insertOpenShift(driverA, V1, "2026-01-01T00:00:00Z", null);
        String inside = "{\"pickup\":" + point(PICKUP_LAT, PICKUP_LNG) + ",\"dropoff\":{\"point\":"
                + point(DROPOFF_LAT, DROPOFF_LNG) + ",\"label\":\"" + DROPOFF_LABEL + "\"}}";
        String outside = "{\"pickup\":" + point(PICKUP_LAT, PICKUP_LNG) + ",\"dropoff\":{\"point\":"
                + point(1.4646464646, 1.4646464646) + "}}";
        String invalid = "{\"pickup\":" + point(91.8181818181, PICKUP_LNG) + "}";

        expectProblem(create(driverA, UUID.randomUUID(), outside), 422, "OUTSIDE_SERVICE_AREA");
        expectProblem(create(driverA, UUID.randomUUID(), invalid), 400, "VALIDATION_ERROR");
        String created = create(driverA, UUID.randomUUID(), inside)
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String rideId = JsonPath.read(created, "$.id");
        as(driverA, get(RIDES + rideId)).andExpect(status().isOk());

        // Le journal de création est bien écrit, avec les identifiants seulement.
        assertThat(output.getAll()).contains("Course hélée " + rideId);
        for (String secret : List.of("0.4242424242", "0.7373737373", "0.5151515151", "0.6262626262",
                "1.4646464646", "91.8181818181", DROPOFF_LABEL)) {
            assertThat(output.getAll()).as("journaux").doesNotContain(secret);
        }
    }

    // ---------------------------------------------------------------- outils

    private static String point(double lat, double lng) {
        return "{\"lat\":" + lat + ",\"lng\":" + lng + "}";
    }

    private static String pickupBody() {
        return "{\"pickup\":" + point(PICKUP_LAT, PICKUP_LNG) + "}";
    }

    private static MockHttpServletRequestBuilder hailedRequest(UUID key, String body) {
        return post(HAILED).header(KEY, key.toString()).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static String bearer(String role) {
        return TestTokens.tokenFor(role).bearer();
    }

    private ResultActions as(UUID driver, MockHttpServletRequestBuilder request) throws Exception {
        return asFrom(tabletOfDriver(driver), driver, request);
    }

    /** Appel du chauffeur depuis la tablette désignée. */
    private ResultActions asFrom(UUID tablet, UUID driver, MockHttpServletRequestBuilder request) throws Exception {
        String bearer = TestTokens.driverOn(tablet).subject(driver.toString()).bearer();
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer));
    }

    private ResultActions create(UUID driver, UUID key, String body) throws Exception {
        return as(driver, hailedRequest(key, body));
    }

    private static ResultActions expectProblem(ResultActions actions, int status, String code) throws Exception {
        return actions.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.type").value(
                        "https://fidju.sn/problems/" + code.toLowerCase(java.util.Locale.ROOT).replace('_', '-')))
                .andExpect(jsonPath("$.title").value(notNullValue()))
                .andExpect(jsonPath("$.detail").value(notNullValue()));
    }

    private static JsonNode problemOf(ResultActions actions) throws Exception {
        return JSON.readTree(actions.andReturn().getResponse().getContentAsString());
    }

    private Map<String, Object> currentFare() {
        return jdbc.queryForMap("SELECT id, price_xof FROM fidju.fares WHERE effective_until IS NULL");
    }

    private void insertVehicle(UUID id, String plate, String fleetNumber) {
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, fleet_number, model, seat_capacity, odometer_km, status,"
                        + " created_at) VALUES (?, ?, ?, 'Modèle fictif', 3, 1000, 'ACTIVE', now())",
                id,
                plate,
                fleetNumber);
    }

    /** Service ouvert inséré directement, pour fixer ses heures ; {@code startOccurredAt} facultatif. */
    private UUID insertOpenShift(UUID driver, UUID vehicle, String startedAt, String startOccurredAt) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km,"
                        + " start_occurred_at) VALUES (?, ?, ?, 'OPEN', ?::timestamptz, 1000, ?::timestamptz)",
                id,
                driver,
                vehicle,
                startedAt,
                startOccurredAt);
        return id;
    }

    private void insertClosedShift(UUID driver, UUID vehicle) {
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km, ended_at,"
                        + " end_odometer_km, closed_by_role) VALUES (?, ?, ?, 'CLOSED', '2026-01-01T00:00:00Z', 1000,"
                        + " '2026-01-01T08:00:00Z', 1010, 'DRIVER')",
                UUID.randomUUID(),
                driver,
                vehicle);
    }

    private void insertServiceZone() {
        jdbc.update(
                "INSERT INTO fidju.zones (id, name, type, geometry, created_at, updated_at) VALUES (?,"
                        + " 'Zone de test fictive', 'SERVICE', ST_SetSRID(ST_GeomFromGeoJSON(?), 4326)::geography,"
                        + " now(), now())",
                UUID.randomUUID(),
                TEST_SERVICE_SQUARE);
    }

    private void assertRideCount(int expected) {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.rides", Integer.class)).isEqualTo(expected);
    }

    private void assertStoredResponseCount(int expected) {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.ride_idempotent_requests", Integer.class))
                .isEqualTo(expected);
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
