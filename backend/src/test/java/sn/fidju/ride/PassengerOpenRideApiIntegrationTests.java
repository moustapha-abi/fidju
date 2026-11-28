package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import java.sql.Connection;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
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
import javax.sql.DataSource;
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
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Une seule course ouverte par passager ({@code createPassengerRide}, L1-RID-01, ADR 0069, issue #413, partie 1) de bout
 * en bout dans le cœur : jetons signés localement, contrôleur, idempotence, service, dépôt et vraie base PostgreSQL avec
 * PostGIS (Testcontainers). Le refus est {@code 409 PASSENGER_RIDE_ALREADY_OPEN}, mémorisé avec la clé d'idempotence ;
 * la garantie contre deux commandes simultanées est l'index unique partiel {@code rides_open_passenger_uk} (V45).
 *
 * <p>Les courses déjà ouvertes sont écrites directement en SQL, les estimations aussi : seule la requête éprouvée passe
 * par l'API, ce qui garde les journaux du test propres (la route des estimations journalise le compte).
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0, identifiants tirés au hasard.
 */
@SpringBootTest(properties = {
    "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
    "fidju.pricing.estimate-validity=10m"
})
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@RecordApplicationEvents
@ExtendWith(OutputCaptureExtension.class)
class PassengerOpenRideApiIntegrationTests {

    private static final String RIDES = "/api/v1/rides";
    private static final String KEY = "Idempotency-Key";

    /** Données de test fictives : carré arbitraire de 1 degré de côté autour de (0,5 ; 0,5). */
    private static final String TEST_SERVICE_SQUARE =
            "{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1,0],[1,1],[0,1],[0,0]]]}";

    private static final Duration WAIT = Duration.ofSeconds(20);

    private static final String PICKUP_LABEL = "Départ fictif de test";
    private static final String DROPOFF_LABEL = "Arrivée fictive de test";

    /** Champs du {@code Problem} du contrat que ce refus peut porter : ni course, ni compte, ni lieu, ni statut. */
    private static final Set<String> PROBLEM_FIELDS = Set.of("type", "title", "status", "detail", "instance", "code");

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private ApplicationEvents events;

    private UUID passenger;
    private UUID driver;
    private UUID vehicle;
    private UUID shift;

    @BeforeEach
    void aServiceZoneAndAnOpenShift() {
        emptyRideTables();
        jdbc.update("DELETE FROM fidju.zones");
        jdbc.update(
                "INSERT INTO fidju.zones (id, name, type, geometry, created_at, updated_at) VALUES (?,"
                        + " 'Zone de test fictive', 'SERVICE', ST_SetSRID(ST_GeomFromGeoJSON(?), 4326)::geography,"
                        + " now(), now())",
                UUID.randomUUID(),
                TEST_SERVICE_SQUARE);
        TestTablets.ensureRoleTablet(jdbc);
        passenger = UUID.randomUUID();
        driver = UUID.randomUUID();
        vehicle = UUID.randomUUID();
        shift = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status, created_at)"
                        + " VALUES (?, ?, 'Modèle fictif', 3, 1000, 'ACTIVE', now())",
                vehicle,
                "ZG-" + vehicle.toString().substring(0, 8));
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                        + " VALUES (?, ?, ?, 'OPEN', now() - interval '1 hour', 1000)",
                shift,
                driver,
                vehicle);
    }

    @AfterEach
    void leaveNoRide() {
        // L'écouteur de la bascule du dispatch tourne dans un autre fil : ses livraisons sont terminées avant de vider.
        await().atMost(WAIT).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.event_publication p WHERE EXISTS (SELECT 1 FROM fidju.rides r"
                                + " WHERE p.serialized_event LIKE '%' || r.id::text || '%')",
                        Integer.class))
                .isZero());
        emptyRideTables();
        jdbc.update("DELETE FROM fidju.shifts WHERE id = ?", shift);
        jdbc.update("DELETE FROM fidju.vehicles WHERE id = ?", vehicle);
    }

    private void emptyRideTables() {
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        jdbc.update("DELETE FROM fidju.ride_idempotent_requests");
        jdbc.update("DELETE FROM fidju.pricing_idempotent_requests");
        jdbc.update("DELETE FROM fidju.price_estimates");
    }

    // ---------------------------------------------------------------- refus : un test par statut ouvert

    static Stream<RideStatus> openStatuses() {
        return Arrays.stream(RideStatus.values()).filter(RideStatus::isOpenForPassengerOrder);
    }

    static Stream<RideStatus> closedStatuses() {
        return Arrays.stream(RideStatus.values()).filter(s -> !s.isOpenForPassengerOrder());
    }

    /** La liste du contrat : sept statuts ouverts, dont {@code TERMINEE} ; seuls PAYEE et ANNULEE n'en sont pas. */
    @Test
    void theOpenStatusesAreThoseOfTheContract() {
        assertThat(openStatuses().toList())
                .containsExactly(
                        RideStatus.DEMANDEE,
                        RideStatus.RECHERCHE,
                        RideStatus.DISPATCH_OPERATEUR,
                        RideStatus.ACCEPTEE,
                        RideStatus.SUR_PLACE,
                        RideStatus.EN_COURSE,
                        RideStatus.TERMINEE);
        assertThat(closedStatuses().toList()).containsExactly(RideStatus.PAYEE, RideStatus.ANNULEE);
    }

    @ParameterizedTest(name = "course {0} : nouvelle commande refusée")
    @MethodSource("openStatuses")
    void aPassengerWithAnOpenRideIsRefusedAndNothingIsCreated(RideStatus open) throws Exception {
        UUID existing = insertAppRide(jdbc, passenger, open);
        UUID estimate = insertEstimate(passenger);
        UUID key = UUID.randomUUID();

        String response = expectProblem(create(passenger, key, body(estimate)), 409, "PASSENGER_RIDE_ALREADY_OPEN")
                .andExpect(jsonPath("$.title").value("Course déjà ouverte"))
                .andExpect(jsonPath("$.detail").value(RideService.ALREADY_OPEN_DETAIL))
                .andReturn().getResponse().getContentAsString();

        assertProblemIsAnonymous(response, existing);
        // Aucune course créée, aucune transition, aucune attribution : la course existante est inchangée.
        assertRideCount(1);
        assertThat(jdbc.queryForObject("SELECT status FROM fidju.rides WHERE id = ?", String.class, existing))
                .isEqualTo(open.name());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.ride_events", Integer.class)).isZero();
        assertThat(events.stream(RideStatusChanged.class)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.payments", Integer.class)).isZero();
        // Refus mémorisé avec la clé, sans identifiant dans la réponse mémorisée.
        Map<String, Object> stored = jdbc.queryForMap(
                "SELECT response_status, response_body FROM fidju.ride_idempotent_requests WHERE idempotency_key = ?",
                key);
        assertThat(stored.get("response_status")).isEqualTo(409);
        assertProblemIsAnonymous((String) stored.get("response_body"), existing);
        assertStoredResponseCount(1);
    }

    // ---------------------------------------------------------------- PAYEE et ANNULEE ne comptent pas

    @ParameterizedTest(name = "course {0} : nouvelle commande acceptée")
    @MethodSource("closedStatuses")
    void aClosedRideDoesNotBlockANewOrder(RideStatus closed) throws Exception {
        insertAppRide(jdbc, passenger, closed);

        String created = create(passenger, UUID.randomUUID(), body(insertEstimate(passenger)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        assertRideCount(2);
        awaitDelivered(JsonPath.read(created, "$.id"));
    }

    /** Une course terminée bloque jusqu'à son paiement ; une fois payée, une nouvelle commande part avec une nouvelle clé. */
    @Test
    void aFinishedRideBlocksUntilItIsPaid() throws Exception {
        UUID existing = insertAppRide(jdbc, passenger, RideStatus.TERMINEE);

        expectProblem(create(passenger, UUID.randomUUID(), body(insertEstimate(passenger))), 409,
                "PASSENGER_RIDE_ALREADY_OPEN");
        jdbc.update(
                "UPDATE fidju.rides SET status = 'PAYEE', final_price_xof = 500, paid_at = now(),"
                        + " version = version + 1, revision = revision + 1 WHERE id = ?",
                existing);

        String created = create(passenger, UUID.randomUUID(), body(insertEstimate(passenger)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        assertRideCount(2);
        awaitDelivered(JsonPath.read(created, "$.id"));
    }

    // ---------------------------------------------------------------- hors règle

    /** Courses saisie par l'opérateur et hélée : pas de compte passager, hors de la règle. */
    @Test
    void anOperatorRideAndAHailedRideDoNotBlockAPassenger() throws Exception {
        insertOperatorRide();
        insertHailedRide();

        String created = create(passenger, UUID.randomUUID(), body(insertEstimate(passenger)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        assertRideCount(3);
        awaitDelivered(JsonPath.read(created, "$.id"));
    }

    @Test
    void theOpenRideOfAnotherPassengerDoesNotBlock() throws Exception {
        insertAppRide(jdbc, UUID.randomUUID(), RideStatus.RECHERCHE);

        String created = create(passenger, UUID.randomUUID(), body(insertEstimate(passenger)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        assertRideCount(2);
        awaitDelivered(JsonPath.read(created, "$.id"));
    }

    // ---------------------------------------------------------------- idempotence

    /** Le refus rejoué avec la même clé est le refus d'origine, sans nouveau contrôle, même si la course est payée. */
    @Test
    void aRefusalIsReplayedWithTheSameKeyWithoutANewCheck() throws Exception {
        UUID existing = insertAppRide(jdbc, passenger, RideStatus.RECHERCHE);
        UUID key = UUID.randomUUID();
        String body = body(insertEstimate(passenger));

        String first = expectProblem(create(passenger, key, body), 409, "PASSENGER_RIDE_ALREADY_OPEN")
                .andReturn().getResponse().getContentAsString();
        // La course ouverte est payée : un nouveau contrôle laisserait passer, le rejeu rend pourtant le refus.
        jdbc.update("UPDATE fidju.rides SET status = 'PAYEE' WHERE id = ?", existing);

        String replay = expectProblem(create(passenger, key, body), 409, "PASSENGER_RIDE_ALREADY_OPEN")
                .andExpect(header().string(RideIdempotency.REPLAYED_HEADER, "true"))
                .andReturn().getResponse().getContentAsString();

        assertThat(JSON.readTree(replay)).isEqualTo(JSON.readTree(first));
        assertRideCount(1);
        assertStoredResponseCount(1);

        // Une nouvelle commande, après le paiement, part avec une nouvelle clé.
        String created = create(passenger, UUID.randomUUID(), body(insertEstimate(passenger)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        assertRideCount(2);
        awaitDelivered(JsonPath.read(created, "$.id"));
    }

    /** Le rejeu d'une commande réussie rend son 201 d'origine, alors que la course créée est elle-même ouverte. */
    @Test
    void aSuccessfulOrderIsReplayedAs201WhileItsRideIsOpen() throws Exception {
        UUID key = UUID.randomUUID();
        String body = body(insertEstimate(passenger));

        String first = create(passenger, key, body)
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String replay = create(passenger, key, body)
                .andExpect(status().isCreated())
                .andExpect(header().string(RideIdempotency.REPLAYED_HEADER, "true"))
                // ADR 0069 : le masquage du compte ne touche que le chauffeur ; le passager le garde au rejeu.
                .andExpect(jsonPath("$.passenger.id").value(passenger.toString()))
                .andReturn().getResponse().getContentAsString();

        assertThat(JSON.readTree(replay)).isEqualTo(JSON.readTree(first));
        assertRideCount(1);
        awaitDelivered(JsonPath.read(first, "$.id"));

        // Une autre clé : la course créée est ouverte, la nouvelle commande est refusée et mémorisée.
        expectProblem(create(passenger, UUID.randomUUID(), body(insertEstimate(passenger))), 409,
                "PASSENGER_RIDE_ALREADY_OPEN");
        assertRideCount(1);
        assertStoredResponseCount(2);
    }

    // ---------------------------------------------------------------- journaux

    @Test
    void aRefusalLogsNeitherTheAccountNorTheDatabaseMessage(CapturedOutput output) throws Exception {
        insertAppRide(jdbc, passenger, RideStatus.EN_COURSE);

        expectProblem(create(passenger, UUID.randomUUID(), body(insertEstimate(passenger))), 409,
                "PASSENGER_RIDE_ALREADY_OPEN");

        assertThat(output.getAll())
                .contains("Commande d'un passager refusée : une course est déjà ouverte.")
                .doesNotContain(passenger.toString())
                .doesNotContain(RideRepository.OPEN_PASSENGER_INDEX)
                .doesNotContain("duplicate key");
    }

    // ---------------------------------------------------------------- concurrence

    /**
     * Course de vitesse forcée : une autre transaction (non validée) tient déjà une course ouverte du passager. La
     * lecture préalable ne la voit pas, l'insertion attend l'index unique, puis le viole quand l'autre transaction est
     * validée. L'insertion étant dans un point de sauvegarde, la transaction reste utilisable : le refus est mémorisé
     * avec la clé, sans course, sans journal du message de la base.
     */
    @Test
    void anInsertionThatLosesTheRaceIsRefusedAndRecordedInTheOuterTransaction(CapturedOutput output) throws Exception {
        UUID estimate = insertEstimate(passenger);
        UUID key = UUID.randomUUID();
        CountDownLatch inserted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> holder = pool.submit(() -> {
                try (Connection connection = dataSource.getConnection()) {
                    connection.setAutoCommit(false);
                    JdbcTemplate other = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
                    insertAppRide(other, passenger, RideStatus.RECHERCHE);
                    inserted.countDown();
                    release.await(30, TimeUnit.SECONDS);
                    connection.commit();
                    return null;
                }
            });
            assertThat(inserted.await(30, TimeUnit.SECONDS)).isTrue();
            Future<MvcResult> order = pool.submit(() -> create(passenger, key, body(estimate)).andReturn());
            // La commande est bloquée sur l'insertion de la course, en attente de la transaction qui tient l'index.
            await().atMost(WAIT).untilAsserted(() -> assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'"
                                    + " AND query LIKE 'INSERT INTO fidju.rides%'",
                            Integer.class))
                    .isPositive());
            release.countDown();
            holder.get(30, TimeUnit.SECONDS);
            MockHttpServletResponse response = order.get(30, TimeUnit.SECONDS).getResponse();

            assertThat(response.getStatus()).isEqualTo(409);
            assertThat(response.getContentType()).startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
            JsonNode problem = JSON.readTree(response.getContentAsString());
            assertThat(problem.path("code").asText()).isEqualTo("PASSENGER_RIDE_ALREADY_OPEN");
            assertThat(problem.path("detail").asText()).isEqualTo(RideService.ALREADY_OPEN_DETAIL);
            assertProblemIsAnonymous(response.getContentAsString(), null);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }

        // Une seule course : celle de l'autre transaction ; le refus est mémorisé dans la transaction externe.
        assertRideCount(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.ride_events", Integer.class)).isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT response_status FROM fidju.ride_idempotent_requests WHERE idempotency_key = ?",
                        Integer.class,
                        key))
                .isEqualTo(409);
        assertThat(output.getAll())
                .doesNotContain(passenger.toString())
                .doesNotContain(RideRepository.OPEN_PASSENGER_INDEX)
                .doesNotContain("duplicate key");
    }

    /** Deux commandes simultanées du même passager avec des clés différentes : une seule course. */
    @Test
    void twoSimultaneousOrdersWithDifferentKeysCreateASingleRide() throws Exception {
        UUID estimateA = insertEstimate(passenger);
        UUID estimateB = insertEstimate(passenger);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<MockHttpServletResponse> responses = new ArrayList<>();
        try {
            Future<MvcResult> first = pool.submit(() -> {
                start.await();
                return create(passenger, UUID.randomUUID(), body(estimateA)).andReturn();
            });
            Future<MvcResult> second = pool.submit(() -> {
                start.await();
                return create(passenger, UUID.randomUUID(), body(estimateB)).andReturn();
            });
            start.countDown();
            responses.add(first.get(60, TimeUnit.SECONDS).getResponse());
            responses.add(second.get(60, TimeUnit.SECONDS).getResponse());
        } finally {
            pool.shutdownNow();
        }

        assertThat(responses.stream().map(MockHttpServletResponse::getStatus).sorted().toList())
                .containsExactly(201, 409);
        MockHttpServletResponse created = responses.stream().filter(r -> r.getStatus() == 201).findFirst().orElseThrow();
        MockHttpServletResponse refused = responses.stream().filter(r -> r.getStatus() == 409).findFirst().orElseThrow();
        assertThat(JsonPath.<String>read(refused.getContentAsString(), "$.code")).isEqualTo("PASSENGER_RIDE_ALREADY_OPEN");
        assertRideCount(1);
        assertStoredResponseCount(2);
        awaitDelivered(JsonPath.read(created.getContentAsString(), "$.id"));
    }

    // ---------------------------------------------------------------- outils

    /** Le corps d'erreur ne porte que le code et un texte fixe : aucun identifiant, lieu, statut ni message de la base. */
    private void assertProblemIsAnonymous(String problem, UUID existingRide) throws Exception {
        JsonNode node = JSON.readTree(problem);
        Set<String> fields = new HashSet<>();
        node.fieldNames().forEachRemaining(fields::add);
        assertThat(fields).isSubsetOf(PROBLEM_FIELDS);
        assertThat(problem)
                .doesNotContain(passenger.toString())
                .doesNotContain(driver.toString())
                .doesNotContain(vehicle.toString())
                .doesNotContain(shift.toString())
                .doesNotContain(PICKUP_LABEL)
                .doesNotContain(DROPOFF_LABEL)
                .doesNotContain(RideRepository.OPEN_PASSENGER_INDEX)
                .doesNotContain("duplicate")
                .doesNotContain("Key (");
        if (existingRide != null) {
            assertThat(problem).doesNotContain(existingRide.toString());
        }
        for (RideStatus rideStatus : RideStatus.values()) {
            assertThat(problem).as("statut " + rideStatus).doesNotContain(rideStatus.name());
        }
    }

    private static String point(double lat, double lng) {
        return "{\"lat\":" + lat + ",\"lng\":" + lng + "}";
    }

    private static String body(UUID estimateId) {
        return "{\"priceEstimateId\":\"" + estimateId + "\","
                + "\"pickup\":{\"point\":" + point(0.4242424242, 0.7373737373) + ",\"label\":\"" + PICKUP_LABEL + "\"},"
                + "\"dropoff\":{\"point\":" + point(0.5151515151, 0.6262626262) + ",\"label\":\"" + DROPOFF_LABEL
                + "\"},\"paymentMethod\":\"WAVE\"}";
    }

    /** Estimation valable, du passager, écrite directement (pas de journal du compte, contrairement à la route). */
    private UUID insertEstimate(UUID author) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.price_estimates (id, fare_id, price_xof, discount_xof, amount_due_xof, pickup,"
                        + " dropoff, created_by_user_id, created_by_role, customer_phone, created_at, expires_at)"
                        + " SELECT ?, id, price_xof, 0, price_xof, ST_SetSRID(ST_MakePoint(0.5, 0.5), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.5, 0.5), 4326)::geography, ?, 'PASSENGER', NULL, now(),"
                        + " now() + interval '10 minutes' FROM fidju.fares WHERE effective_until IS NULL",
                id,
                author);
        return id;
    }

    /**
     * Course d'origine {@code APP} du passager au statut donné, écrite directement (aucun événement publié) :
     * chauffeur, véhicule et service pour les statuts attribués, heure de prise en charge pour {@code EN_COURSE},
     * annulation complète pour {@code ANNULEE}.
     */
    private UUID insertAppRide(JdbcTemplate target, UUID owner, RideStatus rideStatus) {
        UUID id = UUID.randomUUID();
        UUID fare = target.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        boolean assigned = rideStatus.isActive() || rideStatus == RideStatus.TERMINEE;
        boolean started = rideStatus == RideStatus.EN_COURSE || rideStatus == RideStatus.TERMINEE;
        boolean cancelled = rideStatus == RideStatus.ANNULEE;
        target.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, price_estimate_id, passenger_id, created_at, started_at, cancelled_at,"
                        + " cancelled_by_user_id, cancelled_by_role, cancellation_reason, cancelled_from_status)"
                        + " VALUES (?, 'APP', ?, 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH', ?, ?,"
                        + " now(), CASE WHEN ? THEN now() END, CASE WHEN ? THEN now() END,"
                        + " CASE WHEN ? THEN gen_random_uuid() END, CASE WHEN ? THEN 'PASSENGER' END,"
                        + " CASE WHEN ? THEN 'Motif fictif' END, CASE WHEN ? THEN 'RECHERCHE' END)",
                id,
                rideStatus.name(),
                assigned ? driver : null,
                assigned ? vehicle : null,
                assigned ? shift : null,
                fare,
                UUID.randomUUID(),
                owner,
                started,
                cancelled,
                cancelled,
                cancelled,
                cancelled,
                cancelled);
        return id;
    }

    /** Course saisie par l'opérateur : un client (numéro fictif), pas de compte passager. */
    private void insertOperatorRide() {
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, pickup_point, dropoff_point, fare_id,"
                        + " announced_price_xof, discount_xof, amount_due_xof, payment_method, customer_phone,"
                        + " price_estimate_id, created_at) VALUES (?, 'OPERATEUR', 'RECHERCHE', 2, 2,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH',"
                        + " '+221700000008', ?, now())",
                UUID.randomUUID(),
                fare,
                UUID.randomUUID());
    }

    /** Course hélée en cours : chauffeur, véhicule et service connus, pas de compte passager. */
    private void insertHailedRide() {
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, fare_id, announced_price_xof, discount_xof, amount_due_xof, payment_method,"
                        + " created_at, started_at) VALUES (?, 'HELEE', 'EN_COURSE', 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography, ?, 500, 0, 500, 'CASH',"
                        + " now(), now())",
                UUID.randomUUID(),
                driver,
                vehicle,
                shift,
                fare);
    }

    private ResultActions create(UUID passengerId, UUID key, String body) throws Exception {
        return mvc.perform(post(RIDES)
                .header(HttpHeaders.AUTHORIZATION,
                        TestTokens.tokenFor("PASSENGER").subject(passengerId.toString()).bearer())
                .header(KEY, key.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private static ResultActions expectProblem(ResultActions actions, int status, String code) throws Exception {
        return actions.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.type").value(
                        "https://fidju.sn/problems/" + code.toLowerCase(Locale.ROOT).replace('_', '-')));
    }

    /** Attend la fin des livraisons des événements de la course (bascule du dispatch dans un autre fil). */
    private void awaitDelivered(String rideId) {
        await().atMost(WAIT).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.event_publication WHERE serialized_event LIKE ?",
                        Integer.class,
                        "%" + rideId + "%"))
                .isZero());
    }

    private void assertRideCount(int expected) {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.rides", Integer.class)).isEqualTo(expected);
    }

    private void assertStoredResponseCount(int expected) {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.ride_idempotent_requests", Integer.class))
                .isEqualTo(expected);
    }
}
