package sn.fidju.ride;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.lang.reflect.Type;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Position du chauffeur pour le passager de la course, {@code /topic/rides/{rideId}/driver-position}
 * ({@code docs/api/websocket.md}, sections 3.5 et 4 ; L1-RID-04, issue #151) de bout en bout : vrai serveur sur un port
 * aléatoire, client STOMP sur WebSocket natif, jetons signés localement et contrôles réels de la sécurité, lots envoyés
 * par la vraie route {@code submitPositions}, vraie base PostgreSQL avec TimescaleDB et PostGIS (Testcontainers), faux
 * fournisseur d'itinéraires par défaut.
 *
 * <p>Couvre : abonnement du passager de la course admis de {@code ACCEPTEE} à {@code EN_COURSE}, refusé pour un autre
 * passager, avant l'acceptation et après la fin ({@code FORBIDDEN} puis fermeture de la session), refusé pour
 * {@code DRIVER} et {@code ADMIN}, admis pour {@code OPERATOR}, {@code FLEET_MANAGER} et {@code SUPPORT} sur toute
 * course existante, refusé pour une course inconnue ; un message {@code DRIVER_POSITION} par lot qui apporte un point en
 * service plus récent, au contenu minimal, avec {@code pickupEtaSeconds} de {@code ACCEPTEE} à {@code SUR_PLACE}
 * seulement ; aucun message après la fin de la course, ni pour un point mesuré avant l'acceptation ; aucune coordonnée
 * dans les journaux.
 *
 * <p>« Aucun message » se vérifie par un lot témoin envoyé ensuite : les messages d'un client gardent l'ordre de
 * publication, donc le premier {@code DRIVER_POSITION} reçu après l'action est celui du lot témoin si l'action n'a rien
 * publié. Les refus se vérifient par la trame {@code ERROR} puis la fermeture de la session, comme les autres tests
 * WebSocket (issue #328 : aucune pause fixe). Les observateurs de position tournent après la réponse au lot, sur
 * l'exécuteur borné de {@code tracking} : chaque test attend le message avant de changer l'état de la course, et
 * l'absence d'un message dans le cas où la course est terminée se vérifie sur un délai borné.
 *
 * <p><strong>Données de test fictives</strong> : coordonnées, identifiants et motifs inventés.
 */
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {
            "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
            // Valeur de test, pas une valeur décidée (comme PositionApiIntegrationTests).
            "fidju.tracking.max-batch-size=10"
        })
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class DriverPositionWebSocketIntegrationTests {

    private static final String POSITIONS = "/api/v1/tracking/positions";
    private static final String DRIVER_POSITION = "DRIVER_POSITION";
    private static final String PROBE = "PROBE";
    private static final Duration WAIT = Duration.ofSeconds(15);
    private static final String UTC_INSTANT = "\\d{4}-\\d{2}-\\d{2}T[0-9:.]+Z";

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-000000007a01");
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-000000007b01");
    private static final UUID DRIVER = UUID.fromString("0190d0a0-0000-7000-8000-000000007c01");
    private static final UUID PASSENGER = UUID.fromString("0190d0a0-0000-7000-8000-000000007d01");
    private static final UUID OTHER_PASSENGER = UUID.fromString("0190d0a0-0000-7000-8000-000000007d02");
    private static final String DRIVER_PHONE = "+221770007456";

    /** Coordonnées fictives d'un point en service, proches du départ fictif de la course. */
    private static final double LAT = 12.5681;
    private static final double LNG = -16.2733;
    private static final double PICKUP_LAT = 12.5600;
    private static final double PICKUP_LNG = -16.2700;

    private static final ObjectMapper JSON = new ObjectMapper();

    /** Journaux passés en {@code DEBUG} le temps du test des journaux, puis remis à leur valeur héritée. */
    private static final List<String> DEBUG_LOGGERS =
            List.of("sn.fidju", "org.springframework.web", "org.springframework.jdbc");

    @LocalServerPort
    private int port;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private SimpMessagingTemplate broker;

    @Autowired
    private LoggingSystem loggingSystem;

    private ThreadPoolTaskScheduler clientScheduler;
    private WebSocketStompClient client;
    private final List<Connection> connections = new ArrayList<>();

    private Instant now;
    private Instant acceptedAt;
    private UUID shift;
    private UUID ride;

    @BeforeEach
    void anAcceptedRideOfAPassenger() {
        emptyTables();
        now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        acceptedAt = now.minusSeconds(600);
        jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, fleet_number, model, seat_capacity, odometer_km,"
                + " status, created_at) VALUES (?, 'ZG-RT-DPS', '3', 'Modèle fictif', 3, 0, 'ACTIVE', now())", V1);
        TestTablets.insert(jdbc, T1, V1);
        TestTablets.ensureRoleTablet(jdbc);
        Timestamp at = Timestamp.from(now.minus(1, ChronoUnit.DAYS));
        jdbc.update("INSERT INTO fidju.users (id, phone_number, first_name, last_name, roles, enabled, created_at,"
                        + " created_by_id, updated_at, updated_by_id)"
                        + " VALUES (?, ?, 'Prénom fictif', 'Nom fictif', ARRAY['DRIVER']::varchar(20)[], true, ?, ?, ?, ?)",
                DRIVER, DRIVER_PHONE, at, DRIVER, at, DRIVER);
        shift = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                        + " VALUES (?, ?, ?, 'OPEN', ?::timestamptz, 0)",
                shift,
                DRIVER,
                V1,
                now.minusSeconds(3600).toString());
        ride = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, fare_id, announced_price_xof, discount_xof, amount_due_xof, payment_method,"
                        + " created_at, accepted_at, passenger_id) VALUES (?, 'APP', 'ACCEPTEE', 2, 2, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(?, ?), 4326)::geography, ?, 500, 0, 500, 'CASH',"
                        + " ?::timestamptz, ?::timestamptz, ?)",
                ride,
                DRIVER,
                V1,
                shift,
                PICKUP_LNG,
                PICKUP_LAT,
                fare,
                now.minusSeconds(700).toString(),
                acceptedAt.toString(),
                PASSENGER);

        clientScheduler = new ThreadPoolTaskScheduler();
        clientScheduler.setPoolSize(2);
        clientScheduler.setThreadNamePrefix("stomp-client-test-");
        clientScheduler.initialize();
        client = new WebSocketStompClient(new StandardWebSocketClient());
        client.setTaskScheduler(clientScheduler);
    }

    @AfterEach
    void closeSessions() {
        for (Connection connection : connections) {
            StompSession session = connection.connected.getNow(null);
            if (session != null && session.isConnected()) {
                session.disconnect();
            }
        }
        client.stop();
        clientScheduler.shutdown();
        emptyTables();
    }

    private void emptyTables() {
        // Courses et positions référencent véhicules et services : supprimées d'abord, pour les tests des autres modules.
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        jdbc.update("DELETE FROM fidju.vehicle_positions");
        jdbc.update("DELETE FROM fidju.tracking_idempotent_requests");
        jdbc.update("DELETE FROM fidju.alerts WHERE vehicle_id = ?", V1);
        // Une zone de service laissée par une autre classe ferait naître des alertes OUT_OF_ZONE : aucune ici.
        jdbc.update("DELETE FROM fidju.zones");
        jdbc.update("DELETE FROM fidju.planned_shift_changes");
        jdbc.update("DELETE FROM fidju.planned_shifts");
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
        jdbc.update("DELETE FROM fidju.users WHERE id = ?", DRIVER);
    }

    // ---------------------------------------------------------------- abonnements (section 4)

    @ParameterizedTest
    @ValueSource(strings = {"ACCEPTEE", "SUR_PLACE", "EN_COURSE"})
    void thePassengerOfTheRideSubscribesWhileTheRideIsActive(String rideStatus) throws Exception {
        setStatus(rideStatus);
        Connection connection = connect(passengerToken(PASSENGER));
        StompSession session = connection.session();

        Inbox inbox = new Inbox();
        session.subscribe(topic(), inbox);

        awaitSubscribed(inbox);
        assertThat(connection.errors).isEmpty();
        assertThat(session.isConnected()).isTrue();
    }

    @Test
    void anotherPassengerCannotSubscribe() throws Exception {
        Connection connection = connect(passengerToken(OTHER_PASSENGER));
        StompSession session = connection.session();

        session.subscribe(topic(), new Inbox());

        assertThat(connection.nextError()).isEqualTo("FORBIDDEN");
        awaitClosed(session);
    }

    /** Avant l'acceptation et après la fin (terminée, payée, annulée) : refusé, comme à l'étape 8 de la section 5. */
    @ParameterizedTest
    @ValueSource(strings = {"DEMANDEE", "DISPATCH_OPERATEUR", "TERMINEE", "PAYEE", "ANNULEE"})
    void thePassengerCannotSubscribeBeforeTheAcceptanceNorAfterTheEnd(String rideStatus) throws Exception {
        setStatus(rideStatus);
        Connection connection = connect(passengerToken(PASSENGER));
        StompSession session = connection.session();

        session.subscribe(topic(), new Inbox());

        assertThat(connection.nextError()).isEqualTo("FORBIDDEN");
        awaitClosed(session);
    }

    /** Course terminée entre-temps : l'abonnement est refusé même si le passager était admis à l'ouverture de la session. */
    @Test
    void aRideEndedAfterTheConnectionRefusesTheSubscription() throws Exception {
        Connection connection = connect(passengerToken(PASSENGER));
        StompSession session = connection.session();
        setStatus("TERMINEE");

        session.subscribe(topic(), new Inbox());

        assertThat(connection.nextError()).isEqualTo("FORBIDDEN");
        awaitClosed(session);
    }

    @ParameterizedTest
    @ValueSource(strings = {"DRIVER", "ADMIN"})
    void theDriverAndTheAdministratorCannotSubscribe(String role) throws Exception {
        Connection connection = connect(TestTokens.tokenFor(role).bearer());
        StompSession session = connection.session();

        session.subscribe(topic(), new Inbox());

        assertThat(connection.nextError()).isEqualTo("FORBIDDEN");
        awaitClosed(session);
    }

    /** Le rôle {@code TABLET} n'ouvre aucune session : il ne peut donc pas s'abonner à cette destination. */
    @Test
    void aTabletTokenCannotReachTheDestination() throws Exception {
        Connection connection = connect(TestTokens.tokenFor("TABLET").bearer());

        assertThat(connection.nextError()).isEqualTo("FORBIDDEN");
        assertThat(connection.connected).isNotCompleted();
    }

    @ParameterizedTest
    @ValueSource(strings = {"OPERATOR", "FLEET_MANAGER", "SUPPORT"})
    void theBackOfficeStaffSubscribesToAnyRide(String role) throws Exception {
        for (String rideStatus : List.of("ACCEPTEE", "TERMINEE")) {
            setStatus(rideStatus);
            Connection connection = connect(TestTokens.tokenFor(role).bearer());
            StompSession session = connection.session();

            Inbox inbox = new Inbox();
            session.subscribe(topic(), inbox);

            awaitSubscribed(inbox);
            assertThat(connection.errors).isEmpty();
            assertThat(session.isConnected()).isTrue();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"OPERATOR", "PASSENGER"})
    void anUnknownRideIsRefused(String role) throws Exception {
        Connection connection = connect(
                role.equals("PASSENGER") ? passengerToken(PASSENGER) : TestTokens.tokenFor(role).bearer());
        StompSession session = connection.session();

        session.subscribe("/topic/rides/" + UUID.randomUUID() + "/driver-position", new Inbox());

        assertThat(connection.nextError()).isEqualTo("FORBIDDEN");
        awaitClosed(session);
    }

    // ---------------------------------------------------------------- DRIVER_POSITION (section 3.5)

    @Test
    void aBatchIsPushedToThePassengerAtItsNewestPointWithTheMinimalContent() throws Exception {
        Inbox inbox = subscribedInbox(passengerToken(PASSENGER));
        int publications = publicationCount();

        // Points dans le désordre : le plus récent est au milieu du lot.
        submit(UUID.randomUUID(), point(now.minusSeconds(40), 12.1, -16.1),
                        point(now.minusSeconds(10), LAT, LNG), point(now.minusSeconds(25), 12.2, -16.2))
                .andExpect(status().isOk());

        Frame frame = inbox.next(DRIVER_POSITION);
        JsonNode message = JSON.readTree(frame.body());
        assertThat(message.get("type").asText()).isEqualTo(DRIVER_POSITION);
        assertThat(UUID.fromString(message.get("messageId").asText()).version()).isEqualTo(7);
        assertThat(message.get("sentAt").asText()).matches(UTC_INSTANT);
        JsonNode data = message.get("data");
        List<String> fields = new ArrayList<>();
        data.fieldNames().forEachRemaining(fields::add);
        assertThat(fields)
                .containsExactlyInAnyOrder("rideId", "point", "headingDegrees", "recordedAt", "pickupEtaSeconds");
        assertThat(data.get("rideId").asText()).isEqualTo(ride.toString());
        assertThat(data.get("point").get("lat").asDouble()).isEqualTo(LAT);
        assertThat(data.get("point").get("lng").asDouble()).isEqualTo(LNG);
        assertThat(data.get("headingDegrees").asDouble()).isEqualTo(182.0);
        assertThat(Instant.parse(data.get("recordedAt").asText())).isEqualTo(now.minusSeconds(10));
        assertThat(data.get("pickupEtaSeconds").isInt()).isTrue();
        assertThat(data.get("pickupEtaSeconds").asInt()).isPositive();
        // Minimisation : ni vitesse, ni précision, ni identifiants du service, du véhicule ou du chauffeur.
        assertThat(frame.body())
                .doesNotContain("speed")
                .doesNotContain("accuracy")
                .doesNotContain(shift.toString())
                .doesNotContain(V1.toString())
                .doesNotContain(DRIVER.toString())
                .doesNotContain(DRIVER_PHONE)
                .doesNotContain("ZG-RT-DPS");

        // Un seul message pour le lot : le suivant est celui du lot témoin.
        assertNextMessageIsTheProbeBatch(inbox, now.minusSeconds(5));
        // Aucune position n'entre au registre de publications des événements.
        assertThat(publicationCount()).isEqualTo(publications);
    }

    @Test
    void theBackOfficeReceivesTheSameMessage() throws Exception {
        Inbox inbox = subscribedInbox(TestTokens.tokenFor("OPERATOR").bearer());

        submit(UUID.randomUUID(), point(now.minusSeconds(10), LAT, LNG)).andExpect(status().isOk());

        JsonNode data = JSON.readTree(inbox.next(DRIVER_POSITION).body()).get("data");
        assertThat(data.get("rideId").asText()).isEqualTo(ride.toString());
        assertThat(data.get("point").get("lat").asDouble()).isEqualTo(LAT);
    }

    @Test
    void theEtaIsSetOnTheSpotAndNullOnceTheRideIsUnderWay() throws Exception {
        Inbox inbox = subscribedInbox(passengerToken(PASSENGER));

        setStatus("SUR_PLACE");
        submit(UUID.randomUUID(), point(now.minusSeconds(30), LAT, LNG)).andExpect(status().isOk());
        JsonNode onTheSpot = JSON.readTree(inbox.next(DRIVER_POSITION).body()).get("data");
        assertThat(onTheSpot.get("pickupEtaSeconds").isInt()).isTrue();

        setStatus("EN_COURSE");
        submit(UUID.randomUUID(), point(now.minusSeconds(20), LAT, LNG)).andExpect(status().isOk());
        JsonNode underWay = JSON.readTree(inbox.next(DRIVER_POSITION).body()).get("data");
        assertThat(underWay.has("pickupEtaSeconds")).isTrue();
        assertThat(underWay.get("pickupEtaSeconds").isNull()).isTrue();
        assertThat(Instant.parse(underWay.get("recordedAt").asText())).isEqualTo(now.minusSeconds(20));
    }

    /** Rien après la fin : la position d'un lot reçu une fois la course terminée n'est pas publiée. */
    @Test
    void nothingIsPushedOnceTheRideIsEnded() throws Exception {
        Inbox inbox = subscribedInbox(TestTokens.tokenFor("SUPPORT").bearer());

        setStatus("TERMINEE");
        submit(UUID.randomUUID(), point(now.minusSeconds(30), LAT, LNG)).andExpect(status().isOk());

        // Les observateurs tournent après la réponse, sur l'exécuteur de tracking : la course reste terminée le temps
        // d'une absence de message vérifiée sur un délai borné, puis un lot témoin prouve que l'abonnement fonctionne.
        assertNoDriverPositionFor(inbox, Duration.ofSeconds(2));
        setStatus("EN_COURSE");
        assertNextMessageIsTheProbeBatch(inbox, now.minusSeconds(5));
    }

    /** Rien avant l'acceptation : un point mesuré avant l'attribution, renvoyé après une coupure, n'est pas publié. */
    @Test
    void aPointMeasuredBeforeTheAcceptanceIsNotPushed() throws Exception {
        Inbox inbox = subscribedInbox(passengerToken(PASSENGER));

        submit(UUID.randomUUID(), point(acceptedAt.minusSeconds(60), LAT, LNG)).andExpect(status().isOk());

        assertNextMessageIsTheProbeBatch(inbox, now.minusSeconds(5));
    }

    /** Points anciens renvoyés après une coupure : stockés, pas diffusés comme position en direct. */
    @Test
    void aBatchOlderThanTheLastKnownPositionIsNotPushed() throws Exception {
        Inbox inbox = subscribedInbox(passengerToken(PASSENGER));
        submit(UUID.randomUUID(), point(now.minusSeconds(20), LAT, LNG)).andExpect(status().isOk());
        assertThat(recordedAt(inbox.next(DRIVER_POSITION))).isEqualTo(now.minusSeconds(20));

        submit(UUID.randomUUID(), point(now.minusSeconds(200), 12.3, -16.3), point(now.minusSeconds(100), 12.4, -16.4))
                .andExpect(status().isOk());

        assertNextMessageIsTheProbeBatch(inbox, now.minusSeconds(5));
    }

    /** Journaux en {@code DEBUG} pendant l'envoi d'un lot et sa diffusion : aucune coordonnée, aucun cap. */
    @Test
    void noCoordinateIsLoggedWhileTheDriverPositionIsPushed(CapturedOutput output) throws Exception {
        DEBUG_LOGGERS.forEach(logger -> loggingSystem.setLogLevel(logger, LogLevel.DEBUG));
        try {
            Inbox inbox = subscribedInbox(passengerToken(PASSENGER));

            submit(UUID.randomUUID(), point(now.minusSeconds(10), LAT, LNG)).andExpect(status().isOk());
            Frame frame = inbox.next(DRIVER_POSITION);

            // Le message porte bien les coordonnées témoins : leur absence des journaux n'est pas due à leur absence.
            assertThat(frame.body()).contains(String.valueOf(LAT)).contains(String.valueOf(LNG));
            assertThat(output.getAll())
                    .doesNotContain(String.valueOf(LAT))
                    .doesNotContain(String.valueOf(LNG).substring(1));
        } finally {
            DEBUG_LOGGERS.forEach(logger -> loggingSystem.setLogLevel(logger, null));
        }
    }

    // ---------------------------------------------------------------- outils

    private String topic() {
        return "/topic/rides/" + ride + "/driver-position";
    }

    private static String passengerToken(UUID passenger) {
        return TestTokens.tokenFor("PASSENGER").subject(passenger.toString()).bearer();
    }

    /** Statut de la course en base, avec les colonnes que les contraintes exigent pour ce statut. */
    private void setStatus(String rideStatus) {
        switch (rideStatus) {
            case "EN_COURSE" -> jdbc.update(
                    "UPDATE fidju.rides SET status = 'EN_COURSE', started_at = ?::timestamptz WHERE id = ?",
                    now.minusSeconds(300).toString(),
                    ride);
            case "ANNULEE" -> jdbc.update(
                    "UPDATE fidju.rides SET status = 'ANNULEE', cancelled_at = ?::timestamptz,"
                            + " cancelled_by_user_id = ?, cancelled_by_role = 'DRIVER',"
                            + " cancellation_reason = 'motif fictif', cancelled_from_status = 'ACCEPTEE' WHERE id = ?",
                    now.toString(),
                    DRIVER,
                    ride);
            default -> jdbc.update("UPDATE fidju.rides SET status = ? WHERE id = ?", rideStatus, ride);
        }
    }

    /**
     * Envoie un lot témoin au point {@code recordedAt} et vérifie que le prochain {@code DRIVER_POSITION} reçu est le
     * sien : rien n'a été publié entre-temps.
     */
    private void assertNextMessageIsTheProbeBatch(Inbox inbox, Instant recordedAt) throws Exception {
        submit(UUID.randomUUID(), point(recordedAt, 12.6, -16.6)).andExpect(status().isOk());
        assertThat(recordedAt(inbox.next(DRIVER_POSITION))).isEqualTo(recordedAt);
    }

    /** Aucun {@code DRIVER_POSITION} pendant la durée donnée (les témoins et autres types sont ignorés). */
    private static void assertNoDriverPositionFor(Inbox inbox, Duration duration) throws Exception {
        long deadline = System.nanoTime() + duration.toNanos();
        while (System.nanoTime() < deadline) {
            Frame frame = inbox.frames.poll(100, TimeUnit.MILLISECONDS);
            if (frame != null) {
                assertThat(JSON.readTree(frame.body()).path("type").asText()).isNotEqualTo(DRIVER_POSITION);
            }
        }
    }

    private static Instant recordedAt(Frame frame) throws Exception {
        return Instant.parse(JSON.readTree(frame.body()).get("data").get("recordedAt").asText());
    }

    /** Point valide aux valeurs fictives (vitesse, cap et précision fixes). */
    private static String point(Instant recordedAt, double lat, double lng) {
        return "{\"recordedAt\":\"" + recordedAt + "\",\"point\":{\"lat\":" + lat + ",\"lng\":" + lng + "},"
                + "\"source\":\"TABLET\",\"speedMetersPerSecond\":6.4,\"headingDegrees\":182.0,\"accuracyMeters\":8.0}";
    }

    /** Lot du chauffeur, sous son service, depuis la tablette de V1. */
    private ResultActions submit(UUID key, String... points) throws Exception {
        return mvc.perform(post(POSITIONS)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.driverOn(T1).subject(DRIVER.toString()).bearer())
                .header("Idempotency-Key", key.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"shiftId\":\"" + shift + "\",\"points\":[" + String.join(",", points) + "]}"));
    }

    private int publicationCount() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.event_publication", Integer.class);
    }

    private Connection connect(String authorization) {
        Connection connection = new Connection();
        StompHeaders headers = new StompHeaders();
        if (authorization != null) {
            headers.add(HttpHeaders.AUTHORIZATION, authorization);
        }
        connections.add(connection);
        client.connectAsync("ws://localhost:" + port + "/ws", new WebSocketHttpHeaders(), headers, connection);
        return connection;
    }

    /** Session abonnée à la position du chauffeur de la course, abonnement effectif au courtier. */
    private Inbox subscribedInbox(String authorization) throws Exception {
        StompSession session = connect(authorization).session();
        Inbox inbox = new Inbox();
        session.subscribe(topic(), inbox);
        awaitSubscribed(inbox);
        return inbox;
    }

    /** Publie un message témoin sur la destination jusqu'à sa réception : l'abonnement est alors effectif. */
    private void awaitSubscribed(Inbox inbox) {
        await().atMost(WAIT).pollInterval(Duration.ofMillis(200)).until(() -> {
            broker.convertAndSend(topic(), Map.of("type", PROBE));
            Frame frame = inbox.frames.poll(100, TimeUnit.MILLISECONDS);
            return frame != null && frame.body().contains(PROBE);
        });
    }

    private static void awaitClosed(StompSession session) {
        await().atMost(WAIT).until(() -> !session.isConnected());
    }

    /** Session STOMP côté client : trames {@code ERROR} reçues (en-tête {@code message}) et trame {@code CONNECTED}. */
    private static final class Connection extends StompSessionHandlerAdapter {

        final CompletableFuture<StompSession> connected = new CompletableFuture<>();
        final BlockingQueue<String> errors = new LinkedBlockingQueue<>();

        @Override
        public void afterConnected(StompSession session, StompHeaders headers) {
            connected.complete(session);
        }

        @Override
        public Type getPayloadType(StompHeaders headers) {
            return byte[].class;
        }

        @Override
        public void handleFrame(StompHeaders headers, Object payload) {
            String code = headers.getFirst("message");
            errors.add(code == null ? "" : code);
        }

        StompSession session() throws Exception {
            return connected.get(WAIT.toSeconds(), TimeUnit.SECONDS);
        }

        /** Cause de la perte de la session côté client (fermeture du transport), pour le diagnostic d'un échec. */
        volatile String transportFailure = "aucune";

        @Override
        public void handleTransportError(StompSession session, Throwable exception) {
            transportFailure = exception.getClass().getSimpleName() + ": " + exception.getMessage();
        }

        @Override
        public void handleException(
                StompSession session, StompCommand command, StompHeaders headers, byte[] payload, Throwable exception) {
            transportFailure = "exception de traitement de " + command + ": " + exception;
        }

        /**
         * Code de la prochaine trame {@code ERROR}. Sans trame dans le délai, renvoie un texte qui dit si le transport
         * a été fermé entre-temps : l'assertion qui compare à {@code FORBIDDEN} échoue alors, avec la cause visible.
         */
        String nextError() throws InterruptedException {
            String code = errors.poll(WAIT.toSeconds(), TimeUnit.SECONDS);
            return code != null ? code : "AUCUNE_TRAME_ERROR (transport : " + transportFailure + ")";
        }
    }

    private record Frame(StompHeaders headers, String body) {}

    /** Messages reçus sur un abonnement, corps en texte. */
    private static final class Inbox implements StompFrameHandler {

        final BlockingQueue<Frame> frames = new LinkedBlockingQueue<>();

        @Override
        public Type getPayloadType(StompHeaders headers) {
            return byte[].class;
        }

        @Override
        public void handleFrame(StompHeaders headers, Object payload) {
            frames.add(new Frame(headers, new String((byte[]) payload, UTF_8)));
        }

        /** Prochain message du type, les témoins et autres types écartés. */
        Frame next(String type) throws Exception {
            long deadline = System.nanoTime() + WAIT.toNanos();
            while (System.nanoTime() < deadline) {
                Frame frame = frames.poll(200, TimeUnit.MILLISECONDS);
                if (frame != null && type.equals(JSON.readTree(frame.body()).path("type").asText())) {
                    return frame;
                }
            }
            throw new AssertionError("Aucun message " + type + " reçu.");
        }
    }
}
