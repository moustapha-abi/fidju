package sn.fidju.tracking;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.TestTrackingSettings;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;
import sn.fidju.shared.CallingTablet;

/**
 * Positions de la flotte sur {@code /topic/fleet/positions} ({@code docs/api/websocket.md}, sections 3.1 et 4 ;
 * L1-TRK-01, issue #123) de bout en bout : vrai serveur sur un port aléatoire, client STOMP sur WebSocket natif, jetons
 * signés localement et contrôles réels de la sécurité, lots envoyés par la vraie route {@code submitPositions}, vraie
 * base PostgreSQL avec TimescaleDB et PostGIS (Testcontainers).
 *
 * <p>Couvre : abonnement admis pour {@code OPERATOR}, {@code FLEET_MANAGER}, {@code SUPPORT} et {@code ADMIN} (ADR 0043
 * et 0044), refusé pour {@code PASSENGER} et {@code DRIVER} ({@code FORBIDDEN} au {@code SUBSCRIBE}) et pour
 * {@code TABLET} (aucune session) ; un message par lot, au point en service le plus récent, conforme à la vue de
 * {@code getLatestVehiclePosition} ; aucun message pour un lot plus ancien que la dernière position connue, pour un
 * doublon ou un rejeu, ni pour une position hors service ; rien si la transaction du lot est annulée ; rien au registre
 * de publications.
 *
 * <p>« Aucun message » se vérifie par un lot témoin envoyé ensuite : les messages d'un client gardent l'ordre de
 * publication ({@code preservePublishOrder}), donc le premier {@code VEHICLE_POSITION} reçu après l'action est celui du
 * lot témoin si l'action n'a rien publié.
 *
 * <p><strong>Données de test fictives</strong> : coordonnées, noms et numéros inventés, aux décimales reconnaissables.
 */
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {
            "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER
        })
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class FleetPositionsWebSocketIntegrationTests {

    private static final String FLEET_POSITIONS = "/topic/fleet/positions";
    private static final String POSITIONS = "/api/v1/tracking/positions";
    private static final String VEHICLE_POSITION = "VEHICLE_POSITION";
    private static final String PROBE = "PROBE";
    private static final Duration WAIT = Duration.ofSeconds(15);
    private static final String UTC_INSTANT = "\\d{4}-\\d{2}-\\d{2}T[0-9:.]+Z";

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-000000003a01");
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-000000003b01");
    private static final UUID DRIVER = UUID.fromString("0190d0a0-0000-7000-8000-000000003c01");
    private static final String DRIVER_PHONE = "+221770003456";

    /** Coordonnées fictives d'un point en service. */
    private static final double LAT = 12.5681;
    private static final double LNG = -16.2733;
    /** Coordonnées fictives d'une position hors service : ne doivent apparaître dans aucun message. */
    private static final String OFF_DUTY_LAT = "12.9876543";
    private static final String OFF_DUTY_LNG = "-16.8765432";

    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * Journaux passés en {@code DEBUG} le temps du test des journaux, puis remis à leur valeur héritée (comme
     * {@code PositionApiIntegrationTests} : posés par {@link LoggingSystem}, pas par une propriété du contexte).
     */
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
    private PositionService positionService;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private LoggingSystem loggingSystem;

    private ThreadPoolTaskScheduler clientScheduler;
    private WebSocketStompClient client;
    private final List<Connection> connections = new ArrayList<>();

    private Instant now;
    private UUID shift;
    private UUID ride;

    @BeforeEach
    void aVehicleOnARide() {
        emptyTables();
        TestTrackingSettings.set(10);
        now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, fleet_number, model, seat_capacity, odometer_km,"
                + " status, created_at) VALUES (?, 'ZG-RT-POS', '2', 'Modèle fictif', 3, 0, 'ACTIVE', now())", V1);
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
                        + " created_at, started_at) VALUES (?, 'HELEE', 'EN_COURSE', 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography, ?, 500, 0, 500, 'CASH',"
                        + " ?::timestamptz, ?::timestamptz)",
                ride,
                DRIVER,
                V1,
                shift,
                fare,
                now.minusSeconds(300).toString(),
                now.minusSeconds(300).toString());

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
        TestTrackingSettings.clear();
        // Courses et positions référencent véhicules et services : supprimées d'abord, pour les tests des autres modules.
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        jdbc.update("DELETE FROM fidju.vehicle_positions");
        jdbc.update("DELETE FROM fidju.tracking_idempotent_requests");
        jdbc.update("DELETE FROM fidju.alerts WHERE vehicle_id = ?", V1);
        // Une zone de service laissée par une autre classe ferait naître des alertes OUT_OF_ZONE (L1-TRK-03) :
        // ce test n'en suppose aucune.
        jdbc.update("DELETE FROM fidju.zones");
        jdbc.update("DELETE FROM fidju.planned_shift_changes");
        jdbc.update("DELETE FROM fidju.planned_shifts");
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        // Les alertes liées à un service (ex. hors planning, créées par les tests du module driver) le référencent : supprimées d'abord.
        jdbc.update("DELETE FROM fidju.alerts");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
        jdbc.update("DELETE FROM fidju.users WHERE id = ?", DRIVER);
    }

    // ---------------------------------------------------------------- abonnements (section 4)

    @ParameterizedTest
    @ValueSource(strings = {"OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN"})
    void theBackOfficeRolesSubscribeToFleetPositions(String role) throws Exception {
        Connection connection = connect(TestTokens.tokenFor(role).bearer());
        StompSession session = connection.session();

        Inbox inbox = new Inbox();
        session.subscribe(FLEET_POSITIONS, inbox);

        awaitSubscribed(inbox);
        assertThat(connection.errors).isEmpty();
        assertThat(session.isConnected()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"PASSENGER", "DRIVER"})
    void theOtherRolesCannotSubscribeToFleetPositions(String role) throws Exception {
        Connection connection = connect(TestTokens.tokenFor(role).bearer());
        StompSession session = connection.session();

        session.subscribe(FLEET_POSITIONS, new Inbox());

        assertThat(connection.nextError()).isEqualTo("FORBIDDEN");
        awaitClosed(session);
    }

    /** Le rôle {@code TABLET} n'a accès à aucune destination : il n'ouvre même pas de session. */
    @Test
    void aTabletTokenOpensNoSession() throws Exception {
        Connection connection = connect(TestTokens.tokenFor("TABLET").bearer());

        assertThat(connection.nextError()).isEqualTo("FORBIDDEN");
        assertThat(connection.connected).isNotCompleted();
    }

    // ---------------------------------------------------------------- VEHICLE_POSITION (section 3.1)

    @Test
    void aBatchIsPushedOnceAtItsNewestPointWithTheLiveViewOfTheVehicle() throws Exception {
        Inbox inbox = subscribedInbox("OPERATOR");
        int publications = publicationCount();

        // Points dans le désordre : le plus récent est au milieu du lot.
        submit(UUID.randomUUID(), point(now.minusSeconds(40), 12.1, -16.1),
                        point(now.minusSeconds(10), LAT, LNG), point(now.minusSeconds(25), 12.2, -16.2))
                .andExpect(status().isOk());

        Frame frame = inbox.next(VEHICLE_POSITION);
        JsonNode message = JSON.readTree(frame.body());
        assertThat(message.get("type").asText()).isEqualTo(VEHICLE_POSITION);
        assertThat(UUID.fromString(message.get("messageId").asText()).version()).isEqualTo(7);
        assertThat(message.get("sentAt").asText()).matches(UTC_INSTANT);
        JsonNode data = message.get("data");
        assertThat(data.get("vehicleId").asText()).isEqualTo(V1.toString());
        assertThat(data.get("fleetNumber").asText()).isEqualTo("2");
        assertThat(data.get("driverId").asText()).isEqualTo(DRIVER.toString());
        assertThat(data.get("shiftId").asText()).isEqualTo(shift.toString());
        assertThat(data.get("availability").asText()).isEqualTo("ON_RIDE");
        assertThat(data.get("currentRideId").asText()).isEqualTo(ride.toString());
        JsonNode position = data.get("position");
        assertThat(Instant.parse(position.get("recordedAt").asText())).isEqualTo(now.minusSeconds(10));
        assertThat(position.get("point").get("lat").asDouble()).isEqualTo(LAT);
        assertThat(position.get("point").get("lng").asDouble()).isEqualTo(LNG);
        assertThat(position.get("source").asText()).isEqualTo("TABLET");
        assertThat(position.get("speedMetersPerSecond").asDouble()).isEqualTo(6.4);
        assertThat(position.get("headingDegrees").asDouble()).isEqualTo(182.0);
        assertThat(position.get("accuracyMeters").asDouble()).isEqualTo(8.0);
        assertThat(data.get("receivedAt").asText()).matches(UTC_INSTANT);
        // Minimisation : identifiants seulement, ni nom, ni numéro, ni immatriculation.
        assertThat(frame.body()).doesNotContain("fictif").doesNotContain(DRIVER_PHONE).doesNotContain("ZG-RT-POS");

        // Même vue que getLatestVehiclePosition : même position, même heure de réception, même état.
        JsonNode live = latest();
        assertThat(position).isEqualTo(live.get("lastPosition"));
        assertThat(data.get("receivedAt")).isEqualTo(live.get("receivedAt"));
        assertThat(data.get("shiftId")).isEqualTo(live.get("shiftId"));
        assertThat(data.get("availability")).isEqualTo(live.get("availability"));
        assertThat(data.get("currentRideId")).isEqualTo(live.get("currentRideId"));
        assertThat(data.get("driverId")).isEqualTo(live.get("driver").get("id"));
        assertThat(data.get("fleetNumber")).isEqualTo(live.get("vehicle").get("fleetNumber"));

        // Un seul message pour le lot : le suivant est celui du lot témoin.
        assertNextMessageIsTheProbeBatch(inbox, now.minusSeconds(5));
        // Aucune position n'entre au registre de publications des événements.
        assertThat(publicationCount()).isEqualTo(publications);
    }

    /** Points anciens renvoyés après une coupure : stockés, pas diffusés comme position en direct. */
    @Test
    void aBatchOlderThanTheLastKnownPositionIsStoredButNotPushed() throws Exception {
        Inbox inbox = subscribedInbox("FLEET_MANAGER");
        submit(UUID.randomUUID(), point(now.minusSeconds(20), LAT, LNG)).andExpect(status().isOk());
        assertThat(recordedAt(inbox.next(VEHICLE_POSITION))).isEqualTo(now.minusSeconds(20));

        submit(UUID.randomUUID(), point(now.minusSeconds(200), 12.3, -16.3), point(now.minusSeconds(100), 12.4, -16.4))
                .andExpect(status().isOk());

        assertThat(positionCount()).isEqualTo(3);
        assertNextMessageIsTheProbeBatch(inbox, now.minusSeconds(5));
    }

    /** Même point renvoyé sous une nouvelle clé (doublon) ou même requête rejouée : aucun nouveau message. */
    @Test
    void aDuplicateOrAReplayedBatchIsNotPushedAgain() throws Exception {
        Inbox inbox = subscribedInbox("SUPPORT");
        UUID key = UUID.randomUUID();
        submit(key, point(now.minusSeconds(20), LAT, LNG)).andExpect(status().isOk());
        assertThat(recordedAt(inbox.next(VEHICLE_POSITION))).isEqualTo(now.minusSeconds(20));

        submit(key, point(now.minusSeconds(20), LAT, LNG)).andExpect(status().isOk());
        submit(UUID.randomUUID(), point(now.minusSeconds(20), LAT, LNG)).andExpect(status().isOk());

        assertThat(positionCount()).isEqualTo(1);
        assertNextMessageIsTheProbeBatch(inbox, now.minusSeconds(5));
    }

    /**
     * Position hors service plus récente en base (ADR 0011) : elle n'est jamais diffusée ; le message porte le point en
     * service du lot. Un envoi sous le rôle {@code TABLET} (positions hors service, pas encore réalisé) est refusé sans
     * message.
     */
    @Test
    void anOffDutyPositionIsNeverPushed() throws Exception {
        Inbox inbox = subscribedInbox("ADMIN");
        jdbc.update(
                "INSERT INTO fidju.vehicle_positions (vehicle_id, source, recorded_at, received_at, point, speed_mps,"
                        + " heading_degrees, accuracy_meters, on_duty, shift_id) VALUES (?, 'TABLET', ?::timestamptz,"
                        + " ?::timestamptz, ST_SetSRID(ST_MakePoint(?, ?), 4326)::geography, 1.0, 10.0, 5.0, false,"
                        + " NULL)",
                V1,
                now.minusSeconds(2).toString(),
                now.minusSeconds(1).toString(),
                Double.parseDouble(OFF_DUTY_LNG),
                Double.parseDouble(OFF_DUTY_LAT));

        mvc.perform(post(POSITIONS)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor("TABLET").bearer())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"points\":[" + point(now.minusSeconds(3), 12.9, -16.9) + "]}"))
                .andExpect(status().isForbidden());

        submit(UUID.randomUUID(), point(now.minusSeconds(30), LAT, LNG)).andExpect(status().isOk());

        Frame frame = inbox.next(VEHICLE_POSITION);
        assertThat(recordedAt(frame)).isEqualTo(now.minusSeconds(30));
        assertThat(frame.body()).doesNotContain(OFF_DUTY_LAT).doesNotContain(OFF_DUTY_LNG);
        assertThat(JSON.readTree(frame.body()).get("data").get("position").get("point").get("lat").asDouble())
                .isEqualTo(LAT);
    }

    /**
     * Journaux en {@code DEBUG} pendant l'envoi d'un lot et sa diffusion sur {@code /topic/fleet/positions} : aucune
     * coordonnée témoin, ni du point en service diffusé, ni de la position hors service en base, n'y apparaît.
     */
    @Test
    void noCoordinateIsLoggedWhileABatchIsStoredAndPushed(CapturedOutput output) throws Exception {
        DEBUG_LOGGERS.forEach(logger -> loggingSystem.setLogLevel(logger, LogLevel.DEBUG));
        try {
            Inbox inbox = subscribedInbox("OPERATOR");
            jdbc.update(
                    "INSERT INTO fidju.vehicle_positions (vehicle_id, source, recorded_at, received_at, point,"
                            + " speed_mps, heading_degrees, accuracy_meters, on_duty, shift_id) VALUES (?, 'TABLET',"
                            + " ?::timestamptz, ?::timestamptz, ST_SetSRID(ST_MakePoint(?, ?), 4326)::geography, 1.0,"
                            + " 10.0, 5.0, false, NULL)",
                    V1,
                    now.minusSeconds(2).toString(),
                    now.minusSeconds(1).toString(),
                    Double.parseDouble(OFF_DUTY_LNG),
                    Double.parseDouble(OFF_DUTY_LAT));

            submit(UUID.randomUUID(), point(now.minusSeconds(10), LAT, LNG)).andExpect(status().isOk());
            Frame frame = inbox.next(VEHICLE_POSITION);

            // Le message porte bien les coordonnées témoins : leur absence des journaux n'est pas due à leur absence.
            assertThat(frame.body()).contains(String.valueOf(LAT)).contains(String.valueOf(LNG));
            assertThat(output.getAll())
                    .doesNotContain(String.valueOf(LAT))
                    .doesNotContain(String.valueOf(LNG).substring(1))
                    .doesNotContain(OFF_DUTY_LAT)
                    .doesNotContain(OFF_DUTY_LNG.substring(1));
        } finally {
            DEBUG_LOGGERS.forEach(logger -> loggingSystem.setLogLevel(logger, null));
        }
    }

    /** Transaction du lot annulée : ni position gardée, ni message. */
    @Test
    void nothingIsPushedWhenTheTransactionOfTheBatchIsRolledBack() throws Exception {
        Inbox inbox = subscribedInbox("OPERATOR");
        CallingTablet tablet = new CallingTablet(T1, V1, TestTablets.ASSOCIATED_AT);
        PositionBatch batch = new PositionBatch(shift, List.of(new SubmittedPoint(
                0, now.minusSeconds(20), LAT, LNG, PositionSource.TABLET, 6.4, 182.0, 8.0)));

        new TransactionTemplate(transactionManager).executeWithoutResult(transaction -> {
            PositionBatchResult result = positionService.submitAsDriver(DRIVER, tablet, batch);
            assertThat(result.acceptedCount()).isEqualTo(1);
            transaction.setRollbackOnly();
        });

        assertThat(positionCount()).isZero();
        assertNextMessageIsTheProbeBatch(inbox, now.minusSeconds(5));
    }

    // ---------------------------------------------------------------- outils

    /**
     * Envoie un lot témoin au point {@code recordedAt} et vérifie que le prochain {@code VEHICLE_POSITION} reçu est le
     * sien : rien n'a été publié entre-temps.
     */
    private void assertNextMessageIsTheProbeBatch(Inbox inbox, Instant recordedAt) throws Exception {
        submit(UUID.randomUUID(), point(recordedAt, 12.6, -16.6)).andExpect(status().isOk());
        assertThat(recordedAt(inbox.next(VEHICLE_POSITION))).isEqualTo(recordedAt);
    }

    private static Instant recordedAt(Frame frame) throws Exception {
        return Instant.parse(JSON.readTree(frame.body()).get("data").get("position").get("recordedAt").asText());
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

    private JsonNode latest() throws Exception {
        String body = mvc.perform(get("/api/v1/tracking/vehicles/" + V1 + "/positions/latest")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor("OPERATOR").bearer()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JSON.readTree(body);
    }

    private int positionCount() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.vehicle_positions WHERE vehicle_id = ?", Integer.class,
                V1);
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

    /** Session du rôle abonnée à {@code /topic/fleet/positions}, abonnement effectif au courtier. */
    private Inbox subscribedInbox(String role) throws Exception {
        StompSession session = connect(TestTokens.tokenFor(role).bearer()).session();
        Inbox inbox = new Inbox();
        session.subscribe(FLEET_POSITIONS, inbox);
        awaitSubscribed(inbox);
        return inbox;
    }

    /** Publie un message témoin sur la destination jusqu'à sa réception : l'abonnement est alors effectif. */
    private void awaitSubscribed(Inbox inbox) {
        await().atMost(WAIT).pollInterval(Duration.ofMillis(200)).until(() -> {
            broker.convertAndSend(FLEET_POSITIONS, Map.of("type", PROBE));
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
