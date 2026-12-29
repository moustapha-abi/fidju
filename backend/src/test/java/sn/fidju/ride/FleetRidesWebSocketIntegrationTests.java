package sn.fidju.ride;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import java.io.IOException;
import java.lang.reflect.Type;
import java.net.URI;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.util.MimeTypeUtils;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;
import org.springframework.messaging.MessageHeaders;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import sn.fidju.shared.RealtimeAudience;

/**
 * Temps réel, première partie (L1-RID-04, issue #151) de bout en bout : vrai serveur sur un port aléatoire, client
 * STOMP sur WebSocket natif ({@link WebSocketStompClient}), jetons signés localement et contrôles réels de la sécurité,
 * vraie base PostgreSQL avec PostGIS (Testcontainers).
 *
 * <p>Couvre {@code docs/api/websocket.md} : connexion refusée sans jeton, avec un jeton invalide, un jeton
 * {@code TABLET}, un compte désactivé ou un chauffeur hors tablette de la flotte ; expiration du jeton en cours de
 * session ; abonnement à {@code /topic/fleet/rides} admis pour {@code OPERATOR}, {@code FLEET_MANAGER} et
 * {@code SUPPORT}, refusé pour {@code ADMIN} (en attente d'arbitrage, ADR 0046), pour les autres rôles et pour toute
 * autre destination ; trame {@code SEND} refusée ; message {@code RIDE_STATUS_CHANGED} conforme après une
 * annulation par l'opérateur et à la création d'une course saisie par l'opérateur.
 *
 * <p>Abonnement effectif : un message témoin ({@code PROBE}) est publié sur la destination jusqu'à sa réception, avant
 * toute transition ; les témoins sont ignorés ensuite.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0, numéros de test
 * ({@code +22170000000x}), noms et motifs inventés qui ne désignent personne.
 */
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {
            "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
            // Valeur d'essai des tests (aucune valeur décidée, issue #117), comme OperatorRideApiIntegrationTests.
            "fidju.pricing.estimate-validity=10m",
            // Réglage « paiement Wave par QR fixe actif » : inactif par défaut (ADR 0089), activé pour la déclaration.
            "fidju.payment.wave-qr.enabled=true"
        })
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
class FleetRidesWebSocketIntegrationTests {

    private static final String FLEET_RIDES = "/topic/fleet/rides";
    private static final String PROBE = "PROBE";
    private static final Duration WAIT = Duration.ofSeconds(15);
    private static final String UTC_INSTANT = "\\d{4}-\\d{2}-\\d{2}T[0-9:.]+Z";

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000005e1");
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000005f1");

    /** Données de test fictives : carré arbitraire de 1 degré de côté autour de (0,5 ; 0,5). */
    private static final String TEST_SERVICE_SQUARE =
            "{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1,0],[1,1],[0,1],[0,0]]]}";

    private static final String PHONE = "+221700000008";
    private static final String CUSTOMER_NAME = "Client Fictif Temps Réel";
    private static final String REASON = "Motif fictif d'annulation temps réel";

    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    private int port;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private SimpMessagingTemplate broker;

    @Autowired
    private RidePaymentUpdates payments;

    @Autowired
    private PlatformTransactionManager transactions;

    private ThreadPoolTaskScheduler clientScheduler;
    private WebSocketStompClient client;
    private final List<Connection> connections = new ArrayList<>();
    private final List<RawSession> rawSessions = new ArrayList<>();

    private UUID operator;
    private UUID driver;
    private UUID shift;

    @BeforeEach
    void aServiceZoneAndADriverOnShift() {
        emptyRideTables();
        jdbc.update("DELETE FROM fidju.zones");
        jdbc.update(
                "INSERT INTO fidju.zones (id, name, type, geometry, created_at, updated_at) VALUES (?,"
                        + " 'Zone de test fictive', 'SERVICE', ST_SetSRID(ST_GeomFromGeoJSON(?), 4326)::geography,"
                        + " now(), now())",
                UUID.randomUUID(),
                TEST_SERVICE_SQUARE);
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status, created_at)"
                        + " VALUES (?, 'ZG-701', 'Modèle fictif', 3, 1000, 'ACTIVE', now())",
                V1);
        TestTablets.insert(jdbc, T1, V1);
        TestTablets.ensureRoleTablet(jdbc);
        operator = UUID.randomUUID();
        driver = UUID.randomUUID();
        shift = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                        + " VALUES (?, ?, ?, 'OPEN', '2026-10-31T06:00:00Z', 1000)",
                shift,
                driver,
                V1);

        clientScheduler = new ThreadPoolTaskScheduler();
        clientScheduler.setPoolSize(2);
        clientScheduler.setThreadNamePrefix("stomp-client-test-");
        clientScheduler.initialize();
        client = new WebSocketStompClient(new StandardWebSocketClient());
        client.setTaskScheduler(clientScheduler);
    }

    @AfterEach
    void closeSessionsAndLeaveNoRide() {
        for (Connection connection : connections) {
            StompSession session = connection.connected.getNow(null);
            if (session != null && session.isConnected()) {
                session.disconnect();
            }
        }
        for (RawSession raw : rawSessions) {
            if (raw.session != null && raw.session.isOpen()) {
                try {
                    raw.session.close();
                } catch (IOException e) {
                    // Session déjà fermée par le serveur entre le test et le nettoyage : rien à faire.
                }
            }
        }
        client.stop();
        clientScheduler.shutdown();
        // L'écouteur de la bascule (module dispatch) tourne dans un autre fil : ses livraisons sont terminées avant de
        // vider les tables.
        await().atMost(WAIT).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.event_publication p WHERE EXISTS (SELECT 1 FROM fidju.rides r"
                                + " WHERE p.serialized_event LIKE '%' || r.id::text || '%')",
                        Integer.class))
                .isZero());
        emptyRideTables();
    }

    private void emptyRideTables() {
        jdbc.update("DELETE FROM fidju.payment_idempotent_requests");
        jdbc.update("DELETE FROM fidju.payments");
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        jdbc.update("DELETE FROM fidju.ride_idempotent_requests");
        jdbc.update("DELETE FROM fidju.pricing_idempotent_requests");
        jdbc.update("DELETE FROM fidju.price_estimates");
    }

    // ---------------------------------------------------------------- connexion

    @Test
    void connectWithoutATokenIsRefused() throws Exception {
        Connection connection = connect(null);

        assertThat(connection.nextError()).isEqualTo("UNAUTHENTICATED");
        assertThat(connection.connected).isNotCompleted();
    }

    static Stream<String> invalidAuthorizations() {
        return Stream.of(
                "Bearer jeton-illisible",
                "Basic " + TestTokens.tokenFor("OPERATOR").bearer().substring("Bearer ".length()),
                // Client émetteur inconnu : refusé par le même décodeur que l'API REST.
                TestTokens.token("client-inconnu", "OPERATOR").bearer());
    }

    @ParameterizedTest
    @MethodSource("invalidAuthorizations")
    void connectWithAnInvalidTokenIsRefused(String authorization) throws Exception {
        Connection connection = connect(authorization);

        assertThat(connection.nextError()).isEqualTo("UNAUTHENTICATED");
        assertThat(connection.connected).isNotCompleted();
    }

    static Stream<String> tabletAuthorizations() {
        return Stream.of(
                // Compte de service de la tablette (rôle TABLET) : la tablette n'ouvre aucune session.
                TestTokens.tokenFor("TABLET").bearer(),
                // Jeton portant à la fois DRIVER et TABLET.
                TestTokens.token(TestTokens.tabletClient(TestTokens.ROLE_TABLET), "DRIVER", "TABLET").bearer());
    }

    @ParameterizedTest
    @MethodSource("tabletAuthorizations")
    void aTabletTokenOpensNoSession(String authorization) throws Exception {
        Connection connection = connect(authorization);

        assertThat(connection.nextError()).isEqualTo("FORBIDDEN");
        assertThat(connection.connected).isNotCompleted();
    }

    @Test
    void aDriverOutsideAFleetTabletIsRefused() throws Exception {
        Connection connection = connect(TestTokens.token("fidju-driver-app", "DRIVER").bearer());

        assertThat(connection.nextError()).isEqualTo("TABLET_IDENTITY_REQUIRED");
        assertThat(connection.connected).isNotCompleted();
    }

    @Test
    void aDriverOnAFleetTabletConnectsButCannotSubscribeToFleetRides() throws Exception {
        Connection connection = connect(TestTokens.tokenFor("DRIVER").bearer());
        StompSession session = connection.session();

        session.subscribe(FLEET_RIDES, new Inbox());

        assertThat(connection.nextError()).isEqualTo("FORBIDDEN");
        awaitClosed(session);
    }

    @Test
    void aDisabledAccountIsRefused() throws Exception {
        UUID disabled = UUID.randomUUID();
        Timestamp at = Timestamp.from(Instant.parse("2026-10-01T08:00:00Z"));
        jdbc.update(
                "INSERT INTO fidju.users (id, phone_number, first_name, last_name, roles, enabled, created_at,"
                        + " created_by_id, updated_at, updated_by_id)"
                        + " VALUES (?, '+221700000098', 'Prénom fictif', 'Nom fictif', ARRAY['OPERATOR']::varchar(20)[],"
                        + " false, ?, ?, ?, ?)",
                disabled, at, disabled, at, disabled);
        try {
            Connection connection =
                    connect(TestTokens.tokenFor("OPERATOR").subject(disabled.toString()).bearer());

            assertThat(connection.nextError()).isEqualTo("ACCOUNT_DISABLED");
            assertThat(connection.connected).isNotCompleted();
        } finally {
            jdbc.update("DELETE FROM fidju.users WHERE id = ?", disabled);
        }
    }

    @Test
    void theServerAnnouncesHeartbeatsInBothDirections() throws Exception {
        Connection connection = connect(TestTokens.tokenFor("OPERATOR").bearer());
        connection.session();

        // Valeurs par défaut de fidju.realtime.heartbeat (10 s dans chaque sens), négociées avec celles du client.
        assertThat(connection.connectedHeaders.getHeartbeat()).containsExactly(10_000L, 10_000L);
    }

    @Test
    void theSessionIsClosedWhenTheTokenExpires() throws Exception {
        String authorization = TestTokens.tokenFor("OPERATOR")
                .claim("exp", Date.from(Instant.now().plusSeconds(3)))
                .bearer();
        Connection connection = connect(authorization);
        StompSession session = connection.session();

        assertThat(connection.nextError()).isEqualTo("TOKEN_EXPIRED");
        awaitClosed(session);
    }

    // ---------------------------------------------------------------- session sans CONNECT, second CONNECT

    /**
     * Un client non navigateur peut poser {@code Authorization} sur la poignée de main : elle n'authentifie rien. Seule
     * la trame {@code CONNECT} le fait ; un abonnement ou un envoi sans elle est refusé et la session fermée.
     */
    @ParameterizedTest
    @ValueSource(strings = {"SUBSCRIBE", "SEND", "UNSUBSCRIBE"})
    void aFrameWithoutConnectIsRefusedEvenAfterAHandshakeWithAToken(String command) throws Exception {
        RawSession raw = raw(TestTokens.tokenFor("OPERATOR").bearer());

        raw.send(switch (command) {
            case "SUBSCRIBE" -> frame("SUBSCRIBE", "id:0", "destination:" + FLEET_RIDES);
            case "SEND" -> frame("SEND", "destination:" + FLEET_RIDES);
            default -> frame("UNSUBSCRIBE", "id:0");
        });

        assertThat(raw.next("ERROR")).contains("message:UNAUTHENTICATED");
        assertThat(raw.closed.get(WAIT.toSeconds(), TimeUnit.SECONDS)).isNotNull();
    }

    @Test
    void aSubscribeWithoutConnectReceivesNoMessage() throws Exception {
        RawSession raw = raw(null);

        raw.send(frame("SUBSCRIBE", "id:0", "destination:" + FLEET_RIDES));

        assertThat(raw.next("ERROR")).contains("message:UNAUTHENTICATED");
        assertThat(raw.closed.get(WAIT.toSeconds(), TimeUnit.SECONDS)).isNotNull();
    }

    @Test
    void aSecondConnectOnAnOpenSessionIsRefused() throws Exception {
        RawSession raw = raw(null);
        raw.send(connectFrame(TestTokens.tokenFor("OPERATOR").bearer()));
        assertThat(raw.next("CONNECTED")).startsWith("CONNECTED");

        // Aucun renouvellement de jeton sur une session ouverte (websocket.md, section 1).
        raw.send(connectFrame(TestTokens.tokenFor("OPERATOR").bearer()));

        assertThat(raw.next("ERROR")).contains("message:FORBIDDEN");
        assertThat(raw.closed.get(WAIT.toSeconds(), TimeUnit.SECONDS)).isNotNull();
    }

    // ---------------------------------------------------------------- abonnements et envois

    @ParameterizedTest
    @ValueSource(strings = {"OPERATOR", "FLEET_MANAGER", "SUPPORT"})
    void theBackOfficeRolesSubscribeToFleetRides(String role) throws Exception {
        Connection connection = connect(TestTokens.tokenFor(role).bearer());
        StompSession session = connection.session();

        Inbox inbox = new Inbox();
        session.subscribe(FLEET_RIDES, inbox);

        awaitSubscribed(inbox);
        assertThat(connection.errors).isEmpty();
        assertThat(session.isConnected()).isTrue();
    }

    /** {@code ADMIN} ne reçoit pas {@code /topic/fleet/rides} (ADR 0048, point 4 ; contrat 3.7.0). */
    @Test
    void anAdminCannotSubscribeToFleetRides() throws Exception {
        Connection connection = connect(TestTokens.tokenFor("ADMIN").bearer());
        StompSession session = connection.session();

        session.subscribe(FLEET_RIDES, new Inbox());

        assertThat(connection.nextError()).isEqualTo("FORBIDDEN");
        awaitClosed(session);
    }

    @Test
    void aPassengerCannotSubscribeToFleetRides() throws Exception {
        Connection connection = connect(TestTokens.tokenFor("PASSENGER").bearer());
        StompSession session = connection.session();

        session.subscribe(FLEET_RIDES, new Inbox());

        assertThat(connection.nextError()).isEqualTo("FORBIDDEN");
        awaitClosed(session);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "/topic/inconnue",
        // Destinations du contrat pas encore servies dans cette partie ; course inexistante pour la suivante.
        "/topic/alerts/driver-records",
        "/topic/rides/0190d0a0-0000-7000-8000-000000000001/status",
        // Réservée au rôle DRIVER : refusée à l'opérateur (DispatchOffersWebSocketIntegrationTests).
        "/user/queue/dispatch/offers"
    })
    void anyOtherDestinationIsRefused(String destination) throws Exception {
        Connection connection = connect(TestTokens.tokenFor("OPERATOR").bearer());
        StompSession session = connection.session();

        session.subscribe(destination, new Inbox());

        assertThat(connection.nextError()).isEqualTo("FORBIDDEN");
        awaitClosed(session);
    }

    @Test
    void aSendFrameIsRefused() throws Exception {
        Connection connection = connect(TestTokens.tokenFor("OPERATOR").bearer());
        StompSession session = connection.session();

        session.send(FLEET_RIDES, "{\"type\":\"RIDE_STATUS_CHANGED\"}".getBytes(UTF_8));

        assertThat(connection.nextError()).isEqualTo("FORBIDDEN");
        awaitClosed(session);
    }

    // ---------------------------------------------------------------- RIDE_STATUS_CHANGED

    @Test
    void aCancellationByTheOperatorIsPushedWithTheRideSeenByTheBackOffice() throws Exception {
        UUID ride = insertAcceptedOperatorRide();
        Inbox inbox = subscribedInbox("OPERATOR");

        as(operator, "OPERATOR", post("/api/v1/rides/" + ride + "/cancel")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"" + REASON + "\"}"))
                .andExpect(status().isOk());

        Frame frame = inbox.next("RIDE_STATUS_CHANGED");
        assertThat(frame.headers().getContentType().isCompatibleWith(MimeTypeUtils.APPLICATION_JSON)).isTrue();
        assertThat(frame.body()).doesNotContain("discrepancyReason");
        JsonNode message = JSON.readTree(frame.body());
        assertEnvelope(message);
        JsonNode data = message.get("data");
        assertThat(data.get("rideId").asText()).isEqualTo(ride.toString());
        assertThat(data.get("version").asLong()).isEqualTo(2);
        assertThat(data.get("revision").asLong()).isEqualTo(2);
        assertThat(data.get("origin").asText()).isEqualTo("OPERATEUR");
        assertThat(data.get("fromStatus").asText()).isEqualTo("ACCEPTEE");
        assertThat(data.get("toStatus").asText()).isEqualTo("ANNULEE");
        assertThat(data.get("actor").get("userId").asText()).isEqualTo(operator.toString());
        assertThat(data.get("actor").get("role").asText()).isEqualTo("OPERATOR");
        assertThat(data.get("occurredAt").asText()).matches(UTC_INSTANT);

        JsonNode pushed = data.get("ride");
        assertThat(pushed.get("revision").asLong()).isEqualTo(data.get("revision").asLong());
        assertThat(pushed.get("status").asText()).isEqualTo("ANNULEE");
        assertThat(pushed.get("cancellation").get("reason").asText()).isEqualTo(REASON);
        assertThat(pushed.get("vehicle").get("plateNumber").asText()).isEqualTo("ZG-701");
        assertThat(pushed.get("passenger").get("phoneNumber").asText()).isEqualTo(PHONE);
        // Même vue que getRide pour le back-office : même construction, même minimisation.
        assertThat(pushed).isEqualTo(getRide(ride));
    }

    @Test
    void theCreationOfAnOperatorRideAndItsHandOverArePushedInOrder() throws Exception {
        Inbox inbox = subscribedInbox("FLEET_MANAGER");

        String created = createOperatorRide();
        String ride = JsonPath.read(created, "$.id");

        JsonNode demanded = JSON.readTree(inbox.next("RIDE_STATUS_CHANGED").body()).get("data");
        JsonNode searching = JSON.readTree(inbox.next("RIDE_STATUS_CHANGED").body()).get("data");
        JsonNode handedOver = JSON.readTree(inbox.next("RIDE_STATUS_CHANGED").body()).get("data");

        assertThat(demanded.get("rideId").asText()).isEqualTo(ride);
        assertThat(demanded.get("fromStatus").isNull()).isTrue();
        assertThat(demanded.get("toStatus").asText()).isEqualTo("DEMANDEE");
        assertThat(demanded.get("actor").get("role").asText()).isEqualTo("OPERATOR");
        assertThat(demanded.get("ride").get("status").asText()).isEqualTo("DEMANDEE");
        assertThat(demanded.get("ride").get("revision").asLong()).isEqualTo(demanded.get("revision").asLong());

        assertThat(searching.get("fromStatus").asText()).isEqualTo("DEMANDEE");
        assertThat(searching.get("toStatus").asText()).isEqualTo("RECHERCHE");
        assertThat(searching.get("actor").get("role").asText()).isEqualTo("SYSTEM");
        assertThat(searching.get("actor").get("userId").isNull()).isTrue();
        assertThat(searching.get("ride").get("status").asText()).isEqualTo("RECHERCHE");
        assertThat(searching.get("revision").asLong()).isGreaterThan(demanded.get("revision").asLong());

        assertThat(handedOver.get("fromStatus").asText()).isEqualTo("RECHERCHE");
        assertThat(handedOver.get("toStatus").asText()).isEqualTo("DISPATCH_OPERATEUR");
        assertThat(handedOver.get("ride").get("status").asText()).isEqualTo("DISPATCH_OPERATEUR");
        assertThat(handedOver.get("revision").asLong()).isGreaterThan(searching.get("revision").asLong());
    }

    // ---------------------------------------------------------------- RIDE_UPDATED

    /**
     * La destination d'une course hélée donnée par le chauffeur ({@code setRideDropoff}) est poussée en
     * {@code RIDE_UPDATED} : {@code version} inchangée, {@code revision} avancée, prix annoncé inchangé, vue
     * {@code Ride} du back-office (websocket.md, section 3.2). Aucun {@code RIDE_STATUS_CHANGED} ne l'accompagne.
     */
    @Test
    void aDropoffSetByTheDriverIsPushedAsARideUpdated() throws Exception {
        UUID ride = insertHailedRideInProgress();
        Inbox inbox = subscribedInbox("OPERATOR");

        mvc.perform(put("/api/v1/rides/" + ride + "/dropoff")
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.driverOn(T1).subject(driver.toString()).bearer())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dropoff\":{\"point\":{\"lat\":0.3,\"lng\":0.6},\"label\":\"Lieu fictif\"}}"))
                .andExpect(status().isOk());

        Frame frame = inbox.next("RIDE_UPDATED");
        JsonNode message = JSON.readTree(frame.body());
        assertThat(UUID.fromString(message.get("messageId").asText()).version()).isEqualTo(7);
        assertThat(message.get("sentAt").asText()).matches(UTC_INSTANT);
        JsonNode data = message.get("data");
        assertThat(data.get("rideId").asText()).isEqualTo(ride.toString());
        assertThat(data.get("version").asLong()).isEqualTo(1);
        assertThat(data.get("revision").asLong()).isEqualTo(2);
        assertThat(data.get("changes")).hasSize(1);
        assertThat(data.get("changes").get(0).asText()).isEqualTo("dropoff");
        JsonNode pushed = data.get("ride");
        assertThat(pushed.get("revision").asLong()).isEqualTo(2);
        assertThat(pushed.get("status").asText()).isEqualTo("EN_COURSE");
        assertThat(pushed.get("announcedPriceXof").asLong()).isEqualTo(500);
        assertThat(pushed.get("dropoff").get("label").asText()).isEqualTo("Lieu fictif");
        assertThat(pushed).isEqualTo(getRide(ride));
        assertThat(inbox.frames.stream().map(Frame::body).filter(body -> body.contains("RIDE_STATUS_CHANGED")))
                .isEmpty();
    }

    // ---------------------------------------------------------------- /topic/rides/{rideId}/status (vue du back-office)

    @ParameterizedTest
    @ValueSource(strings = {"OPERATOR", "FLEET_MANAGER", "SUPPORT"})
    void theBackOfficeRolesSubscribeToTheStatusOfAnExistingRide(String role) throws Exception {
        UUID ride = insertAcceptedOperatorRide();
        Connection connection = connect(TestTokens.tokenFor(role).bearer());
        StompSession session = connection.session();

        Inbox inbox = new Inbox();
        session.subscribe(statusOf(ride), inbox);

        awaitSubscribed(inbox, statusOf(ride));
        assertThat(connection.errors).isEmpty();
        assertThat(session.isConnected()).isTrue();
    }

    /**
     * Course saisie par l'opérateur, donc sans compte passager : un passager (n'importe lequel) n'y est pas admis ; un
     * chauffeur qui n'est pas celui de la course (jeton du chauffeur de la tablette d'essai, sans lien avec la course)
     * non plus ; {@code ADMIN} exclu (ADR 0048) : refus sur une course existante. Même schéma que les autres refus : trame {@code ERROR} attendue par {@link Connection#nextError()}, qui
     * rend la cause visible si elle manque (issue #328), puis fermeture de la session.
     */
    @ParameterizedTest
    @ValueSource(strings = {"PASSENGER", "DRIVER", "ADMIN"})
    void theOtherRolesCannotSubscribeToTheStatusOfAnExistingRide(String role) throws Exception {
        UUID ride = insertAcceptedOperatorRide();
        Connection connection = connect(TestTokens.tokenFor(role).bearer());
        StompSession session = connection.session();

        session.subscribe(statusOf(ride), new Inbox());

        assertThat(connection.nextError()).isEqualTo("FORBIDDEN");
        awaitClosed(session);
    }

    @ParameterizedTest
    @ValueSource(strings = {"OPERATOR", "FLEET_MANAGER", "SUPPORT"})
    void theStatusOfAnUnknownRideIsRefused(String role) throws Exception {
        Connection connection = connect(TestTokens.tokenFor(role).bearer());
        StompSession session = connection.session();

        session.subscribe(statusOf(UUID.randomUUID()), new Inbox());

        assertThat(connection.nextError()).isEqualTo("FORBIDDEN");
        awaitClosed(session);
    }

    /**
     * Une transition est poussée sur {@code /topic/rides/{rideId}/status} dans le même message que sur
     * {@code /topic/fleet/rides} : mêmes {@code messageId}, {@code type}, {@code revision} et {@code data}.
     */
    @Test
    void aTransitionIsPushedOnTheRideStatusWithTheSameMessageAsOnTheFleet() throws Exception {
        UUID ride = insertAcceptedOperatorRide();
        Inbox onFleet = subscribedInbox("OPERATOR");
        Inbox onStatus = subscribedInbox("SUPPORT", statusOf(ride));

        as(operator, "OPERATOR", post("/api/v1/rides/" + ride + "/cancel")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"" + REASON + "\"}"))
                .andExpect(status().isOk());

        JsonNode fleet = JSON.readTree(onFleet.next("RIDE_STATUS_CHANGED").body());
        JsonNode status = JSON.readTree(onStatus.next("RIDE_STATUS_CHANGED").body());
        assertThat(status).isEqualTo(fleet);
        assertThat(status.get("messageId").asText()).isEqualTo(fleet.get("messageId").asText());
        JsonNode data = status.get("data");
        assertThat(data.get("rideId").asText()).isEqualTo(ride.toString());
        assertThat(data.get("revision").asLong()).isEqualTo(data.get("ride").get("revision").asLong());
        assertThat(data.get("fromStatus").asText()).isEqualTo("ACCEPTEE");
        assertThat(data.get("toStatus").asText()).isEqualTo("ANNULEE");
        assertThat(data.get("actor").get("userId").asText()).isEqualTo(operator.toString());
        assertThat(data.get("ride").get("status").asText()).isEqualTo("ANNULEE");
    }

    @Test
    void aChangeOutsideTheStatusIsPushedOnTheRideStatusWithTheSameMessageAsOnTheFleet() throws Exception {
        UUID ride = insertHailedRideInProgress();
        Inbox onFleet = subscribedInbox("OPERATOR");
        Inbox onStatus = subscribedInbox("FLEET_MANAGER", statusOf(ride));

        mvc.perform(put("/api/v1/rides/" + ride + "/dropoff")
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.driverOn(T1).subject(driver.toString()).bearer())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dropoff\":{\"point\":{\"lat\":0.3,\"lng\":0.6},\"label\":\"Lieu fictif\"}}"))
                .andExpect(status().isOk());

        JsonNode fleet = JSON.readTree(onFleet.next("RIDE_UPDATED").body());
        JsonNode status = JSON.readTree(onStatus.next("RIDE_UPDATED").body());
        assertThat(status).isEqualTo(fleet);
        assertThat(status.get("data").get("changes").get(0).asText()).isEqualTo("dropoff");
        assertThat(status.get("data").get("revision").asLong()).isEqualTo(2);
    }

    /** Personne n'est abonné au statut : la transition réussit, sans erreur. */
    @Test
    void aTransitionWithNoSubscriberOnTheRideStatusSucceeds() throws Exception {
        UUID ride = insertAcceptedOperatorRide();

        as(operator, "OPERATOR", post("/api/v1/rides/" + ride + "/cancel")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"" + REASON + "\"}"))
                .andExpect(status().isOk());
    }

    // ---------------------------------------------------------------- vue du passager (websocket.md, section 3.4)

    /** Le passager de la course s'abonne au statut de sa course ; l'abonnement est effectif et la session reste ouverte. */
    @Test
    void thePassengerOfTheRideSubscribesToTheStatusOfItsRide() throws Exception {
        UUID passenger = UUID.randomUUID();
        UUID ride = insertAppRide(passenger, "ACCEPTEE");
        Connection connection = connect(passengerToken(passenger));
        StompSession session = connection.session();

        Inbox inbox = new Inbox();
        session.subscribe(statusOf(ride), inbox);

        awaitSubscribed(inbox, statusOf(ride));
        assertThat(connection.errors).isEmpty();
        assertThat(session.isConnected()).isTrue();
    }

    /** Course d'un autre passager : refus, comme une course inconnue (aucune indication sur son existence). */
    @Test
    void aPassengerCannotSubscribeToAnotherPassengersRide() throws Exception {
        UUID ride = insertAppRide(UUID.randomUUID(), "ACCEPTEE");
        Connection connection = connect(passengerToken(UUID.randomUUID()));
        StompSession session = connection.session();

        session.subscribe(statusOf(ride), new Inbox());

        assertThat(connection.nextError()).isEqualTo("FORBIDDEN");
        awaitClosed(session);
    }

    @Test
    void aPassengerCannotSubscribeToAnUnknownRideNorToARideWithoutPassengerAccount() throws Exception {
        UUID passenger = UUID.randomUUID();
        Connection unknown = connect(passengerToken(passenger));
        StompSession unknownSession = unknown.session();
        unknownSession.subscribe(statusOf(UUID.randomUUID()), new Inbox());
        assertThat(unknown.nextError()).isEqualTo("FORBIDDEN");
        awaitClosed(unknownSession);

        UUID operatorRide = insertAcceptedOperatorRide();
        Connection hailed = connect(passengerToken(passenger));
        StompSession hailedSession = hailed.session();
        hailedSession.subscribe(statusOf(operatorRide), new Inbox());
        assertThat(hailed.nextError()).isEqualTo("FORBIDDEN");
        awaitClosed(hailedSession);
    }

    /** Ni un chauffeur qui n'est pas celui de la course ni l'administrateur ne suivent la course d'un passager. */
    @ParameterizedTest
    @ValueSource(strings = {"DRIVER", "ADMIN"})
    void theDriverAndTheAdminCannotSubscribeToAPassengersRide(String role) throws Exception {
        UUID ride = insertAppRide(UUID.randomUUID(), "ACCEPTEE");
        Connection connection = connect(TestTokens.tokenFor(role).bearer());
        StompSession session = connection.session();

        session.subscribe(statusOf(ride), new Inbox());

        assertThat(connection.nextError()).isEqualTo("FORBIDDEN");
        awaitClosed(session);
    }

    /**
     * Un même événement, deux sessions de catégories différentes : mêmes {@code type}, {@code messageId} et
     * {@code revision}, mais chacune sa vue. Le passager reçoit la vue que {@code getRide} lui sert (ni compte auteur,
     * ni identifiant de service), le back-office la sienne ; la session du passager ne reçoit jamais la vue du
     * back-office.
     */
    @Test
    void aTransitionIsPushedToTheBackOfficeAndToThePassengerEachInItsOwnView() throws Exception {
        UUID passenger = UUID.randomUUID();
        UUID ride = insertAppRide(passenger, "ACCEPTEE");
        Inbox onBackOffice = subscribedInbox("SUPPORT", statusOf(ride));
        Inbox onPassenger = subscribedPassengerInbox(passenger, statusOf(ride));
        Inbox onFleet = subscribedInbox("OPERATOR");

        as(operator, "OPERATOR", post("/api/v1/rides/" + ride + "/cancel")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"" + REASON + "\"}"))
                .andExpect(status().isOk());

        String backOfficeBody = onBackOffice.next("RIDE_STATUS_CHANGED").body();
        String passengerBody = onPassenger.next("RIDE_STATUS_CHANGED").body();
        JsonNode backOffice = JSON.readTree(backOfficeBody);
        JsonNode viewed = JSON.readTree(passengerBody);
        assertThat(viewed.get("type").asText()).isEqualTo(backOffice.get("type").asText());
        assertThat(viewed.get("messageId").asText()).isEqualTo(backOffice.get("messageId").asText());
        assertThat(viewed.get("sentAt").asText()).isEqualTo(backOffice.get("sentAt").asText());
        assertThat(viewed.get("data").get("revision").asLong()).isEqualTo(backOffice.get("data").get("revision").asLong());
        assertThat(viewed.get("data").get("toStatus").asText()).isEqualTo("ANNULEE");

        // Vue du back-office : compte auteur et service. Vue du passager : rôle de l'auteur seulement, pas de service.
        assertThat(backOffice.get("data").get("actor").get("userId").asText()).isEqualTo(operator.toString());
        assertThat(backOffice.get("data").get("ride").get("shiftId").asText()).isEqualTo(shift.toString());
        assertThat(absentOrNull(viewed.get("data").get("actor"), "userId")).isTrue();
        assertThat(viewed.get("data").get("actor").get("role").asText()).isEqualTo("OPERATOR");
        assertThat(absentOrNull(viewed.get("data").get("ride"), "shiftId")).isTrue();
        assertThat(passengerBody).doesNotContain(operator.toString()).doesNotContain(shift.toString());
        assertThat(viewed.get("data").get("ride").get("passenger").get("id").asText()).isEqualTo(passenger.toString());
        // Pas de chauffeur dans la vue (comme getRide : le cœur ne connaît pas encore son prénom), donc ni numéro de
        // contact ni note moyenne.
        assertThat(absentOrNull(viewed.get("data").get("ride"), "driver")).isTrue();
        // Chaque vue est celle que getRide sert à sa catégorie.
        assertThat(viewed.get("data").get("ride")).isEqualTo(getRideAsPassenger(ride, passenger));
        assertThat(backOffice.get("data").get("ride")).isEqualTo(getRide(ride));
        assertThat(onPassenger.frames.stream().map(Frame::body)).noneMatch(body -> body.contains(shift.toString()));
        // L'en-tête interne de catégorie n'est jamais écrit dans une trame.
        assertThat(onPassenger.leaks).isEmpty();
        assertThat(onBackOffice.leaks).isEmpty();
        assertThat(onFleet.leaks).isEmpty();
    }

    /**
     * Cycle du paiement : chaque message part dans les deux vues avec le même {@code messageId} ; le passager ne reçoit
     * pas le compte du chauffeur qui encaisse ({@code data.payment.recordedBy.userId}), le back-office oui.
     */
    @Test
    void thePaymentCycleReachesThePassengerInHisViewWithTheSameMessages() throws Exception {
        UUID passenger = UUID.randomUUID();
        UUID ride = insertAppRide(passenger, "EN_COURSE");
        Inbox onBackOffice = subscribedInbox("OPERATOR", statusOf(ride));
        Inbox onPassenger = subscribedPassengerInbox(passenger, statusOf(ride));

        completeHailedRide(ride).andExpect(status().isOk());
        // Le RIDE_STATUS_CHANGED vers TERMINEE précède PAYMENT_AWAITED (même révision).
        JsonNode terminated = JSON.readTree(onPassenger.next("RIDE_STATUS_CHANGED").body());
        assertThat(terminated.get("data").get("toStatus").asText()).isEqualTo("TERMINEE");
        JsonNode awaitedBackOffice = JSON.readTree(onBackOffice.next("PAYMENT_AWAITED").body());
        JsonNode awaited = JSON.readTree(onPassenger.next("PAYMENT_AWAITED").body());
        assertThat(awaited.get("messageId").asText()).isEqualTo(awaitedBackOffice.get("messageId").asText());
        assertThat(awaited.get("data").get("revision").asLong())
                .isEqualTo(awaitedBackOffice.get("data").get("revision").asLong());
        assertThat(awaited.get("data").get("amountDueXof").asLong()).isEqualTo(500);
        assertThat(awaited.get("data").get("ride").get("status").asText()).isEqualTo("TERMINEE");
        assertThat(absentOrNull(awaited.get("data").get("ride"), "shiftId")).isTrue();
        assertThat(awaitedBackOffice.get("data").get("ride").get("shiftId").asText()).isEqualTo(shift.toString());

        cashPay(ride, 500, null).andExpect(status().isCreated());
        JsonNode receivedBackOffice = JSON.readTree(onBackOffice.next("PAYMENT_RECEIVED").body());
        JsonNode received = JSON.readTree(onPassenger.next("PAYMENT_RECEIVED").body());
        assertThat(received.get("messageId").asText()).isEqualTo(receivedBackOffice.get("messageId").asText());
        assertThat(received.get("data").get("revision").asLong())
                .isEqualTo(receivedBackOffice.get("data").get("revision").asLong());
        assertThat(received.get("data").get("receiptAvailable").asBoolean()).isTrue();
        JsonNode recordedByBackOffice = receivedBackOffice.get("data").get("payment").get("recordedBy");
        JsonNode recordedBy = received.get("data").get("payment").get("recordedBy");
        assertThat(recordedByBackOffice.get("userId").asText()).isEqualTo(driver.toString());
        assertThat(recordedBy.get("role").asText()).isEqualTo("DRIVER");
        assertThat(absentOrNull(recordedBy, "userId")).isTrue();
        assertThat(received.get("data").get("payment").has("discrepancyReason")).isFalse();
        assertThat(received.get("data").get("payment").has("checkoutUrl")).isFalse();
        assertThat(received.get("data").get("ride").get("status").asText()).isEqualTo("PAYEE");
        JsonNode paid = JSON.readTree(onPassenger.next("RIDE_STATUS_CHANGED").body());
        assertThat(paid.get("data").get("toStatus").asText()).isEqualTo("PAYEE");
        assertThat(onPassenger.frames.stream().map(Frame::body))
                .noneMatch(body -> body.contains(shift.toString()) || body.contains(driver.toString()));
    }

    /** Course hélée ou saisie par l'opérateur : aucun compte passager, donc aucune vue du passager n'est remise. */
    @Test
    void aRideWithoutPassengerAccountStillReachesTheBackOfficeOnly() throws Exception {
        UUID ride = insertAcceptedOperatorRide();
        Inbox onBackOffice = subscribedInbox("OPERATOR", statusOf(ride));

        as(operator, "OPERATOR", post("/api/v1/rides/" + ride + "/cancel")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"" + REASON + "\"}"))
                .andExpect(status().isOk());

        JsonNode message = JSON.readTree(onBackOffice.next("RIDE_STATUS_CHANGED").body());
        assertThat(message.get("data").get("ride").get("shiftId").asText()).isEqualTo(shift.toString());
    }

    // ---------------------------------------------------------------- /topic/rides/{rideId}/status (vue du chauffeur)

    /** Jeton du chauffeur de la course (compte {@link #driver}), connecté depuis la tablette T1 du véhicule V1. */
    private String driverToken() {
        return TestTokens.driverOn(T1).subject(driver.toString()).bearer();
    }

    /** Session du chauffeur abonnée à {@code destination}, abonnement effectif au courtier. */
    private Inbox subscribedDriverInbox(String destination) throws Exception {
        StompSession session = connect(driverToken()).session();
        Inbox inbox = new Inbox();
        session.subscribe(destination, inbox);
        awaitSubscribed(inbox, destination);
        return inbox;
    }

    /** La course telle que {@code getRide} la sert à son chauffeur (identifiant du compte passager masqué). */
    private JsonNode getRideAsDriver(UUID ride) throws Exception {
        String body = mvc.perform(get("/api/v1/rides/" + ride).header(HttpHeaders.AUTHORIZATION, driverToken()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JSON.readTree(body);
    }

    /** Course de l'app non attribuée : sans chauffeur, véhicule ni service, au statut {@code RECHERCHE}. */
    private UUID insertSearchingAppRide(UUID passenger) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, pickup_point, fare_id,"
                        + " announced_price_xof, discount_xof, amount_due_xof, payment_method, created_at,"
                        + " passenger_id) VALUES (?, 'APP', 'RECHERCHE', 1, 1,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography, ?, 500, 0, 500, 'CASH', now(), ?)",
                id,
                fare,
                passenger);
        return id;
    }

    @Test
    void theAssignedDriverSubscribesToTheStatusOfHisRideFromHisTablet() throws Exception {
        UUID ride = insertAppRide(UUID.randomUUID(), "ACCEPTEE");
        Connection connection = connect(driverToken());
        StompSession session = connection.session();

        Inbox inbox = new Inbox();
        session.subscribe(statusOf(ride), inbox);

        awaitSubscribed(inbox, statusOf(ride));
        assertThat(connection.errors).isEmpty();
        assertThat(session.isConnected()).isTrue();
    }

    /** Course saisie par l'opérateur et attribuée au chauffeur : il la suit aussi (aucun compte passager n'y est lié). */
    @Test
    void theAssignedDriverSubscribesToTheStatusOfARideEnteredByTheOperator() throws Exception {
        UUID ride = insertAcceptedOperatorRide();
        Connection connection = connect(driverToken());
        StompSession session = connection.session();

        Inbox inbox = new Inbox();
        session.subscribe(statusOf(ride), inbox);

        awaitSubscribed(inbox, statusOf(ride));
        assertThat(connection.errors).isEmpty();
    }

    /** Même refus {@code FORBIDDEN} pour la course d'un autre chauffeur, non attribuée, inconnue ou mal formée. */
    @Test
    void aDriverCannotSubscribeToARideOfAnotherDriver() throws Exception {
        UUID ride = insertAppRide(UUID.randomUUID(), "ACCEPTEE");
        Connection connection =
                connect(TestTokens.driverOn(T1).subject(UUID.randomUUID().toString()).bearer());
        StompSession session = connection.session();

        session.subscribe(statusOf(ride), new Inbox());

        assertThat(connection.nextError()).isEqualTo("FORBIDDEN");
        awaitClosed(session);
    }

    @Test
    void aDriverCannotSubscribeToAnUnassignedRide() throws Exception {
        UUID ride = insertSearchingAppRide(UUID.randomUUID());
        Connection connection = connect(driverToken());
        StompSession session = connection.session();

        session.subscribe(statusOf(ride), new Inbox());

        assertThat(connection.nextError()).isEqualTo("FORBIDDEN");
        awaitClosed(session);
    }

    @ParameterizedTest
    @ValueSource(strings = {"00000000-0000-7000-8000-00000000dead", "pas-un-uuid"})
    void aDriverCannotSubscribeToAnUnknownOrMalformedRide(String rideId) throws Exception {
        Connection connection = connect(driverToken());
        StompSession session = connection.session();

        session.subscribe("/topic/rides/" + rideId + "/status", new Inbox());

        assertThat(connection.nextError()).isEqualTo("FORBIDDEN");
        awaitClosed(session);
    }

    /** Le chauffeur de la course, mais depuis la tablette d'un autre véhicule (règle « Tablette appelante »). */
    @Test
    void aDriverCannotSubscribeToHisRideFromAnotherTablet() throws Exception {
        UUID ride = insertAppRide(UUID.randomUUID(), "ACCEPTEE");
        UUID otherVehicle = UUID.randomUUID();
        UUID otherTablet = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status, created_at)"
                        + " VALUES (?, 'ZG-702', 'Modèle fictif', 3, 1000, 'ACTIVE', now())",
                otherVehicle);
        TestTablets.insert(jdbc, otherTablet, otherVehicle);
        Connection connection = connect(TestTokens.driverOn(otherTablet).subject(driver.toString()).bearer());
        StompSession session = connection.session();

        session.subscribe(statusOf(ride), new Inbox());

        assertThat(connection.nextError()).isEqualTo("FORBIDDEN");
        awaitClosed(session);
    }

    /** Tablette libre : aucun véhicule appelant, donc aucune course. */
    @Test
    void aDriverOnAFreeTabletCannotSubscribeToTheStatusOfARide() throws Exception {
        UUID ride = insertAppRide(UUID.randomUUID(), "ACCEPTEE");
        Connection connection = connect(TestTokens.tokenFor("DRIVER").subject(driver.toString()).bearer());
        StompSession session = connection.session();

        session.subscribe(statusOf(ride), new Inbox());

        assertThat(connection.nextError()).isEqualTo("FORBIDDEN");
        awaitClosed(session);
    }

    /**
     * Arrivée du chauffeur sur une course de l'app : le chauffeur, le passager et le back-office reçoivent le même
     * message, chacun sa vue. Le chauffeur n'a jamais {@code passenger.id} ; le passager et le back-office gardent leur
     * vue. Le masquage de l'auteur passager ({@code actor.userId}, {@code cancelledBy.userId}) est prouvé de bout en bout
     * par {@link #aCancellationByThePassengerIsPushedToTheDriverWithoutThePassengerAccount}, et sur les messages seuls par
     * {@code RideDriverRealtimeMessagesTests}.
     */
    @Test
    void anArrivalIsPushedToTheDriverWithoutThePassengerAccount() throws Exception {
        UUID passenger = UUID.randomUUID();
        UUID ride = insertAppRide(passenger, "ACCEPTEE");
        Inbox onDriver = subscribedDriverInbox(statusOf(ride));
        Inbox onPassenger = subscribedPassengerInbox(passenger, statusOf(ride));
        Inbox onBackOffice = subscribedInbox("SUPPORT", statusOf(ride));

        mvc.perform(post("/api/v1/rides/" + ride + "/arrive")
                        .header(HttpHeaders.AUTHORIZATION, driverToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk());

        String driverBody = onDriver.next("RIDE_STATUS_CHANGED").body();
        JsonNode driverMessage = JSON.readTree(driverBody);
        JsonNode passengerMessage = JSON.readTree(onPassenger.next("RIDE_STATUS_CHANGED").body());
        JsonNode backOffice = JSON.readTree(onBackOffice.next("RIDE_STATUS_CHANGED").body());
        // Même message : mêmes type, messageId, sentAt et revision.
        assertThat(driverMessage.get("type").asText()).isEqualTo("RIDE_STATUS_CHANGED");
        assertThat(driverMessage.get("messageId").asText()).isEqualTo(backOffice.get("messageId").asText());
        assertThat(driverMessage.get("messageId").asText()).isEqualTo(passengerMessage.get("messageId").asText());
        assertThat(driverMessage.get("sentAt").asText()).isEqualTo(backOffice.get("sentAt").asText());
        assertThat(driverMessage.get("data").get("revision").asLong())
                .isEqualTo(backOffice.get("data").get("revision").asLong());
        assertThat(driverMessage.get("data").get("toStatus").asText()).isEqualTo("SUR_PLACE");

        // Vue du chauffeur : aucune trace du compte passager ; l'auteur chauffeur reste visible.
        JsonNode data = driverMessage.get("data");
        assertThat(data.get("actor").get("userId").asText()).isEqualTo(driver.toString());
        assertThat(data.get("actor").get("role").asText()).isEqualTo("DRIVER");
        assertThat(data.get("ride").get("passenger").has("id")).isFalse();
        assertThat(driverBody).doesNotContain(passenger.toString());
        // C'est la vue que getRide sert au chauffeur.
        assertThat(data.get("ride")).isEqualTo(getRideAsDriver(ride));

        // Le passager et le back-office gardent leur vue.
        assertThat(passengerMessage.get("data").get("ride").get("passenger").get("id").asText())
                .isEqualTo(passenger.toString());
        assertThat(absentOrNull(passengerMessage.get("data").get("actor"), "userId")).isTrue();
        assertThat(backOffice.get("data").get("actor").get("userId").asText()).isEqualTo(driver.toString());
        assertThat(backOffice.get("data").get("ride").get("passenger").get("id").asText())
                .isEqualTo(passenger.toString());
        // Aucune trame ne porte l'en-tête interne de catégorie.
        assertThat(onDriver.leaks).isEmpty();
        assertThat(onPassenger.leaks).isEmpty();
        assertThat(onBackOffice.leaks).isEmpty();
    }

    /** Auteur non passager : le compte de l'auteur est rendu au chauffeur, celui du passager jamais. */
    @Test
    void aCancellationByTheOperatorKeepsTheOperatorAccountInTheDriverView() throws Exception {
        UUID passenger = UUID.randomUUID();
        UUID ride = insertAppRide(passenger, "ACCEPTEE");
        Inbox onDriver = subscribedDriverInbox(statusOf(ride));

        as(operator, "OPERATOR", post("/api/v1/rides/" + ride + "/cancel")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"" + REASON + "\"}"))
                .andExpect(status().isOk());

        String body = onDriver.next("RIDE_STATUS_CHANGED").body();
        JsonNode data = JSON.readTree(body).get("data");
        assertThat(data.get("actor").get("userId").asText()).isEqualTo(operator.toString());
        assertThat(data.get("actor").get("role").asText()).isEqualTo("OPERATOR");
        assertThat(data.get("ride").get("cancellation").get("cancelledBy").get("userId").asText())
                .isEqualTo(operator.toString());
        assertThat(data.get("ride").get("passenger").has("id")).isFalse();
        assertThat(body).doesNotContain(passenger.toString());
    }

    /**
     * Annulation par l'opérateur (ADR 0084, décision 3 ; contrat 3.25.0) : le passager ne reçoit pas le motif, saisi
     * par l'opérateur, dans le message ; il garde le rôle de l'auteur. Le chauffeur attribué et le back-office le
     * reçoivent. La vue du passager est celle que {@code getRide} lui sert.
     */
    @Test
    void theReasonOfAnOperatorCancellationIsPushedToTheDriverAndTheBackOfficeButNotToThePassenger() throws Exception {
        UUID passenger = UUID.randomUUID();
        UUID ride = insertAppRide(passenger, "ACCEPTEE");
        Inbox onDriver = subscribedDriverInbox(statusOf(ride));
        Inbox onPassenger = subscribedPassengerInbox(passenger, statusOf(ride));
        Inbox onBackOffice = subscribedInbox("SUPPORT", statusOf(ride));

        as(operator, "OPERATOR", post("/api/v1/rides/" + ride + "/cancel")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"" + REASON + "\"}"))
                .andExpect(status().isOk());

        String passengerBody = onPassenger.next("RIDE_STATUS_CHANGED").body();
        JsonNode viewed = JSON.readTree(passengerBody).get("data");
        assertThat(viewed.get("actor").get("role").asText()).isEqualTo("OPERATOR");
        JsonNode cancellation = viewed.get("ride").get("cancellation");
        assertThat(cancellation.has("reason")).isFalse();
        assertThat(cancellation.get("cancelledBy").get("role").asText()).isEqualTo("OPERATOR");
        assertThat(cancellation.get("fromStatus").asText()).isEqualTo("ACCEPTEE");
        assertThat(passengerBody).doesNotContain(REASON);
        assertThat(viewed.get("ride")).isEqualTo(getRideAsPassenger(ride, passenger));

        for (Inbox inbox : List.of(onDriver, onBackOffice)) {
            JsonNode other = JSON.readTree(inbox.next("RIDE_STATUS_CHANGED").body()).get("data");
            assertThat(other.get("ride").get("cancellation").get("reason").asText()).isEqualTo(REASON);
        }
    }

    /**
     * Annulation par le passager (cancelRide en rôle PASSENGER, issue #646) : le chauffeur attribué, le passager et le
     * back-office reçoivent le même message, chacun sa vue. Le chauffeur n'a aucun identifiant de compte passager :
     * ni {@code data.actor.userId}, ni {@code data.ride.cancellation.cancelledBy.userId}, ni {@code
     * data.ride.passenger.id} (ADR 0069, décision 3) ; le rôle de l'auteur reste. Le passager ne reçoit que le rôle de
     * l'auteur (ADR 0076, décision 3) ; le back-office reçoit le compte de l'auteur.
     */
    @Test
    void aCancellationByThePassengerIsPushedToTheDriverWithoutThePassengerAccount() throws Exception {
        UUID passenger = UUID.randomUUID();
        UUID ride = insertAppRide(passenger, "ACCEPTEE");
        Inbox onDriver = subscribedDriverInbox(statusOf(ride));
        Inbox onPassenger = subscribedPassengerInbox(passenger, statusOf(ride));
        Inbox onBackOffice = subscribedInbox("SUPPORT", statusOf(ride));
        Inbox onFleet = subscribedInbox("OPERATOR");

        mvc.perform(post("/api/v1/rides/" + ride + "/cancel")
                        .header(HttpHeaders.AUTHORIZATION, passengerToken(passenger))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"" + REASON + "\"}"))
                .andExpect(status().isOk());

        String driverBody = onDriver.next("RIDE_STATUS_CHANGED").body();
        JsonNode driverMessage = JSON.readTree(driverBody);
        JsonNode passengerMessage = JSON.readTree(onPassenger.next("RIDE_STATUS_CHANGED").body());
        JsonNode backOffice = JSON.readTree(onBackOffice.next("RIDE_STATUS_CHANGED").body());
        // Même message : mêmes type, messageId, sentAt et revision.
        assertThat(driverMessage.get("messageId").asText()).isEqualTo(backOffice.get("messageId").asText());
        assertThat(driverMessage.get("messageId").asText()).isEqualTo(passengerMessage.get("messageId").asText());
        assertThat(driverMessage.get("sentAt").asText()).isEqualTo(backOffice.get("sentAt").asText());
        assertThat(driverMessage.get("data").get("revision").asLong())
                .isEqualTo(backOffice.get("data").get("revision").asLong());
        JsonNode data = driverMessage.get("data");
        assertThat(data.get("fromStatus").asText()).isEqualTo("ACCEPTEE");
        assertThat(data.get("toStatus").asText()).isEqualTo("ANNULEE");

        // Vue du chauffeur : le rôle PASSENGER, jamais le compte ; aucune trace du compte passager dans la trame.
        assertThat(data.get("actor").get("role").asText()).isEqualTo("PASSENGER");
        assertThat(data.get("actor").has("userId")).isFalse();
        JsonNode cancelledBy = data.get("ride").get("cancellation").get("cancelledBy");
        assertThat(cancelledBy.get("role").asText()).isEqualTo("PASSENGER");
        assertThat(cancelledBy.has("userId")).isFalse();
        assertThat(data.get("ride").get("passenger").has("id")).isFalse();
        assertThat(driverBody).doesNotContain(passenger.toString());
        // C'est la vue que getRide sert au chauffeur.
        assertThat(data.get("ride")).isEqualTo(getRideAsDriver(ride));

        // Vue du passager : le rôle de l'auteur seulement, son propre compte dans passenger.id.
        JsonNode viewed = passengerMessage.get("data");
        assertThat(viewed.get("actor").get("role").asText()).isEqualTo("PASSENGER");
        assertThat(absentOrNull(viewed.get("actor"), "userId")).isTrue();
        assertThat(absentOrNull(viewed.get("ride").get("cancellation").get("cancelledBy"), "userId")).isTrue();
        assertThat(viewed.get("ride").get("passenger").get("id").asText()).isEqualTo(passenger.toString());
        assertThat(viewed.get("ride")).isEqualTo(getRideAsPassenger(ride, passenger));

        // Vue du back-office : le compte de l'auteur.
        assertThat(backOffice.get("data").get("actor").get("userId").asText()).isEqualTo(passenger.toString());
        assertThat(backOffice.get("data").get("ride").get("cancellation").get("cancelledBy").get("userId").asText())
                .isEqualTo(passenger.toString());

        // Aucune trame ne porte l'en-tête interne de catégorie.
        assertThat(onDriver.leaks).isEmpty();
        assertThat(onPassenger.leaks).isEmpty();
        assertThat(onBackOffice.leaks).isEmpty();
        assertThat(onFleet.leaks).isEmpty();
    }

    /** Cycle du paiement : le chauffeur reçoit chaque message dans sa vue, sans le compte du passager. */
    @Test
    void thePaymentCycleReachesTheDriverInHisViewWithTheSameMessages() throws Exception {
        UUID passenger = UUID.randomUUID();
        UUID ride = insertAppRide(passenger, "EN_COURSE");
        Inbox onDriver = subscribedDriverInbox(statusOf(ride));
        Inbox onBackOffice = subscribedInbox("OPERATOR", statusOf(ride));

        completeHailedRide(ride).andExpect(status().isOk());
        JsonNode terminated = JSON.readTree(onDriver.next("RIDE_STATUS_CHANGED").body());
        assertThat(terminated.get("data").get("toStatus").asText()).isEqualTo("TERMINEE");
        assertThat(terminated.get("data").get("actor").get("userId").asText()).isEqualTo(driver.toString());
        JsonNode awaitedBackOffice = JSON.readTree(onBackOffice.next("PAYMENT_AWAITED").body());
        JsonNode awaited = JSON.readTree(onDriver.next("PAYMENT_AWAITED").body());
        assertThat(awaited.get("messageId").asText()).isEqualTo(awaitedBackOffice.get("messageId").asText());
        assertThat(awaited.get("data").get("revision").asLong())
                .isEqualTo(awaitedBackOffice.get("data").get("revision").asLong());
        assertThat(awaited.get("data").get("amountDueXof").asLong()).isEqualTo(500);
        assertThat(awaited.get("data").get("ride").get("passenger").has("id")).isFalse();

        cashPay(ride, 500, null).andExpect(status().isCreated());
        JsonNode receivedBackOffice = JSON.readTree(onBackOffice.next("PAYMENT_RECEIVED").body());
        JsonNode received = JSON.readTree(onDriver.next("PAYMENT_RECEIVED").body());
        assertThat(received.get("messageId").asText()).isEqualTo(receivedBackOffice.get("messageId").asText());
        assertThat(received.get("data").get("revision").asLong())
                .isEqualTo(receivedBackOffice.get("data").get("revision").asLong());
        // Le chauffeur qui encaisse reste visible comme auteur ; ni motif d'écart ni lien de paiement.
        assertThat(received.get("data").get("payment").get("recordedBy").get("userId").asText())
                .isEqualTo(driver.toString());
        assertThat(received.get("data").get("payment").has("discrepancyReason")).isFalse();
        assertThat(received.get("data").get("payment").has("checkoutUrl")).isFalse();
        assertThat(received.get("data").get("ride").get("passenger").has("id")).isFalse();
        JsonNode paid = JSON.readTree(onDriver.next("RIDE_STATUS_CHANGED").body());
        assertThat(paid.get("data").get("toStatus").asText()).isEqualTo("PAYEE");
        assertThat(onDriver.frames.stream().map(Frame::body)).noneMatch(body -> body.contains(passenger.toString()));
        assertThat(onDriver.leaks).isEmpty();
    }

    // ---------------------------------------------------------------- PAYMENT_AWAITED (L1-PAY-02)

    /**
     * Fin de course d'une course en espèces : {@code RIDE_STATUS_CHANGED} vers {@code TERMINEE}, puis
     * {@code PAYMENT_AWAITED} sur le statut de la course, même {@code revision}, {@code deadlineAt} nul, pour chaque
     * rôle du back-office (websocket.md, section 3.4).
     */
    @ParameterizedTest
    @ValueSource(strings = {"OPERATOR", "FLEET_MANAGER", "SUPPORT"})
    void aCashRideCompletionIsFollowedByAPaymentAwaitedOnTheRideStatus(String role) throws Exception {
        UUID ride = insertHailedRideInProgress("CASH", 500);
        Inbox onStatus = subscribedInbox(role, statusOf(ride));

        completeHailedRide(ride).andExpect(status().isOk());

        JsonNode terminated = JSON.readTree(onStatus.next("RIDE_STATUS_CHANGED").body());
        assertThat(terminated.get("data").get("toStatus").asText()).isEqualTo("TERMINEE");
        JsonNode awaited = JSON.readTree(onStatus.next("PAYMENT_AWAITED").body());
        assertThat(UUID.fromString(awaited.get("messageId").asText()).version()).isEqualTo(7);
        assertThat(awaited.get("sentAt").asText()).matches(UTC_INSTANT);
        JsonNode data = awaited.get("data");
        assertThat(data.get("rideId").asText()).isEqualTo(ride.toString());
        assertThat(data.get("revision").asLong()).isEqualTo(terminated.get("data").get("revision").asLong());
        assertThat(data.get("paymentMethod").asText()).isEqualTo("CASH");
        assertThat(data.get("announcedPriceXof").asLong()).isEqualTo(500);
        assertThat(data.get("discountXof").asLong()).isZero();
        assertThat(data.get("amountDueXof").asLong()).isEqualTo(500);
        assertThat(data.get("deadlineAt").isNull()).isTrue();
        assertThat(data.get("ride").get("status").asText()).isEqualTo("TERMINEE");
        assertThat(data.get("ride").get("revision").asLong()).isEqualTo(data.get("revision").asLong());
        assertThat(data.get("ride")).isEqualTo(getRide(ride));

        // L'absence de PAYMENT_AWAITED sur /topic/fleet/rides et de PAYMENT_TIMEOUT en espèces n'est pas vérifiée ici
        // (une absence immédiate ne prouve rien) : elle est prouvée par RideRealtimeMessagesTests (aucun envoi sur
        // /topic/fleet/rides) et par PaymentTimeoutEmission (aucune échéance pour une course en espèces).
    }

    /** Course en mode mobile : {@code deadlineAt} reprend {@code mobilePaymentDeadlineAt} (fin de course + délai). */
    @Test
    void aMobileRideCompletionCarriesTheDeadlineInItsPaymentAwaited() throws Exception {
        TestDatabase.owner().update("DELETE FROM fidju.payment_settings");
        TestDatabase.owner()
                .update("INSERT INTO fidju.payment_settings (id, mobile_payment_timeout_seconds,"
                                + " unpaid_ride_listing_days, updated_by_user_id, updated_at)"
                                + " VALUES (1, 300, 90, ?, now())",
                        UUID.randomUUID());
        try {
            UUID ride = insertHailedRideInProgress("WAVE", 500);
            Inbox onStatus = subscribedInbox("OPERATOR", statusOf(ride));

            completeHailedRide(ride).andExpect(status().isOk());

            JsonNode data = JSON.readTree(onStatus.next("PAYMENT_AWAITED").body()).get("data");
            assertThat(data.get("paymentMethod").asText()).isEqualTo("WAVE");
            Instant completedAt = Instant.parse(data.get("ride").get("completedAt").asText());
            assertThat(Instant.parse(data.get("deadlineAt").asText())).isEqualTo(completedAt.plusSeconds(300));
            assertThat(data.get("ride").get("mobilePaymentDeadlineAt").asText())
                    .isEqualTo(data.get("deadlineAt").asText());
        } finally {
            TestDatabase.owner().update("DELETE FROM fidju.payment_settings");
        }
    }

    /** Montant dû nul : la course passe à {@code PAYEE} sans message de paiement. */
    @Test
    void aZeroAmountDueCompletionPushesNoPaymentMessage() throws Exception {
        UUID ride = insertOperatorRideInProgress(0);
        Inbox onStatus = subscribedInbox("OPERATOR", statusOf(ride));

        mvc.perform(post("/api/v1/rides/" + ride + "/complete")
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.driverOn(T1).subject(driver.toString()).bearer())
                        .header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isOk());

        await().atMost(WAIT).until(() -> onStatus.frames.stream()
                        .map(Frame::body)
                        .filter(body -> body.contains("RIDE_STATUS_CHANGED"))
                        .count()
                >= 2);
        assertThat(onStatus.frames.stream().map(Frame::body)).noneMatch(body -> body.contains("PAYMENT_"));
    }

    // ---------------------------------------------------------------- PAYMENT_RECEIVED (L1-PAY-02)

    /**
     * Encaissement en espèces d'une course {@code TERMINEE} : {@code PAYMENT_RECEIVED} puis {@code RIDE_STATUS_CHANGED}
     * vers {@code PAYEE}, à la même révision de course, sur le statut de la course, pour chaque rôle du back-office ;
     * {@code data.payment} sans motif d'écart ni lien de paiement ; aucun {@code PAYMENT_STATUS_CHANGED} pour
     * l'encaissement lui-même (websocket.md, section 3.4).
     */
    @ParameterizedTest
    @ValueSource(strings = {"OPERATOR", "FLEET_MANAGER", "SUPPORT"})
    void aCashPaymentIsPushedAsAPaymentReceivedBeforeTheTransitionToPayee(String role) throws Exception {
        UUID ride = insertHailedRideInProgress("CASH", 500);
        completeHailedRide(ride).andExpect(status().isOk());
        Inbox onStatus = subscribedInbox(role, statusOf(ride));

        cashPay(ride, 450, "Motif fictif d'écart temps réel").andExpect(status().isCreated());

        JsonNode received = JSON.readTree(onStatus.next("PAYMENT_RECEIVED").body());
        assertThat(UUID.fromString(received.get("messageId").asText()).version()).isEqualTo(7);
        assertThat(received.get("sentAt").asText()).matches(UTC_INSTANT);
        JsonNode data = received.get("data");
        assertThat(data.get("rideId").asText()).isEqualTo(ride.toString());
        assertThat(data.get("receiptAvailable").asBoolean()).isTrue();
        JsonNode payment = data.get("payment");
        assertThat(payment.get("rideId").asText()).isEqualTo(ride.toString());
        assertThat(payment.get("method").asText()).isEqualTo("CASH");
        assertThat(payment.get("status").asText()).isEqualTo("SUCCEEDED");
        assertThat(payment.get("revision").asLong()).isEqualTo(1);
        assertThat(payment.get("amountXof").asLong()).isEqualTo(450);
        assertThat(payment.has("discrepancyReason")).isFalse();
        assertThat(payment.has("checkoutUrl")).isFalse();
        assertThat(received.toString()).doesNotContain("Motif fictif");
        JsonNode paidRide = data.get("ride");
        assertThat(paidRide.get("status").asText()).isEqualTo("PAYEE");
        assertThat(paidRide.get("paymentStatus").asText()).isEqualTo("SUCCEEDED");
        assertThat(paidRide.get("finalPriceXof").asLong()).isEqualTo(450);
        assertThat(paidRide.get("paidAt").isNull()).isFalse();
        assertThat(paidRide.get("revision").asLong()).isEqualTo(data.get("revision").asLong());
        assertThat(paidRide).isEqualTo(getRide(ride));

        JsonNode changed = JSON.readTree(onStatus.next("RIDE_STATUS_CHANGED").body());
        assertThat(changed.get("data").get("toStatus").asText()).isEqualTo("PAYEE");
        assertThat(changed.get("data").get("revision").asLong()).isEqualTo(data.get("revision").asLong());
        assertThat(onStatus.frames.stream().map(Frame::body))
                .noneMatch(body -> body.contains("PAYMENT_STATUS_CHANGED"));
    }

    /**
     * Une confirmation de paiement sur une course déjà {@code PAYEE} (confirmation tardive) n'est pas appliquée et
     * n'émet pas de second {@code PAYMENT_RECEIVED}.
     */
    @Test
    void aLatePaymentOnAnAlreadyPaidRideEmitsNoPaymentReceived() throws Exception {
        UUID ride = insertHailedRideInProgress("CASH", 500);
        completeHailedRide(ride).andExpect(status().isOk());
        Inbox onStatus = subscribedInbox("OPERATOR", statusOf(ride));
        cashPay(ride, 500, null).andExpect(status().isCreated());
        onStatus.next("PAYMENT_RECEIVED");
        onStatus.next("RIDE_STATUS_CHANGED");

        UUID latePayment = UUID.randomUUID();
        Instant now = Instant.now();
        Boolean applied = new TransactionTemplate(transactions).execute(tx -> payments.applySucceededPayment(
                ride,
                new RidePaymentUpdates.SucceededPayment(
                        latePayment,
                        500,
                        null,
                        null,
                        new RidePaymentUpdates.PaymentMessage(
                                latePayment, ride, "WAVE", "ONLINE_CHECKOUT", "SUCCEEDED", 2L, 500L, 500L, 500L, 0L,
                                0L, null, null, null, null, null, null, now, now))));

        assertThat(applied).isFalse();
        // Le message est envoyé après validation de la transaction, de façon synchrone : rien n'est en route.
        assertThat(onStatus.frames.stream().map(Frame::body)).noneMatch(body -> body.contains("PAYMENT_"));
    }

    /** Un encaissement refusé (course déjà payée, {@code 409}) n'émet aucun message de paiement. */
    @Test
    void aRefusedCashPaymentPushesNothing() throws Exception {
        UUID ride = insertHailedRideInProgress("CASH", 500);
        completeHailedRide(ride).andExpect(status().isOk());
        cashPay(ride, 500, null).andExpect(status().isCreated());
        Inbox onStatus = subscribedInbox("OPERATOR", statusOf(ride));

        cashPay(ride, 500, null).andExpect(status().isConflict());

        assertThat(onStatus.frames.stream().map(Frame::body)).noneMatch(body -> body.contains("PAYMENT_"));
    }

    /**
     * Déclaration « payé par Wave » par le QR fixe du marchand : {@code PAYMENT_RECEIVED} (paiement {@code WAVE}, canal
     * {@code MERCHANT_QR_DECLARATION}, véhicule et heure de la déclaration) puis {@code RIDE_STATUS_CHANGED} vers
     * {@code PAYEE}, à la même révision de course ; aucun {@code PAYMENT_STATUS_CHANGED} pour elle-même (websocket.md,
     * section 3.4). Le {@code RIDE_STATUS_CHANGED} vers {@code PAYEE} part aussi sur les courses en direct du back-office
     * (section 3.2), sans message de paiement.
     */
    @ParameterizedTest
    @ValueSource(strings = {"OPERATOR", "FLEET_MANAGER", "SUPPORT"})
    void aWaveQrDeclarationIsPushedAsAPaymentReceivedBeforeTheTransitionToPayee(String role) throws Exception {
        UUID ride = insertHailedRideInProgress("CASH", 500);
        completeHailedRide(ride).andExpect(status().isOk());
        Inbox onStatus = subscribedInbox(role, statusOf(ride));
        Inbox onFleet = subscribedInbox(role, FLEET_RIDES);

        declareWaveQr(ride, 500).andExpect(status().isCreated());

        JsonNode received = JSON.readTree(onStatus.next("PAYMENT_RECEIVED").body());
        JsonNode data = received.get("data");
        JsonNode payment = data.get("payment");
        assertThat(payment.get("method").asText()).isEqualTo("WAVE");
        assertThat(payment.get("channel").asText()).isEqualTo("MERCHANT_QR_DECLARATION");
        assertThat(payment.get("status").asText()).isEqualTo("SUCCEEDED");
        assertThat(payment.get("revision").asLong()).isEqualTo(1);
        assertThat(payment.get("amountXof").asLong()).isEqualTo(500);
        assertThat(payment.get("providerReference").isNull()).isTrue();
        assertThat(payment.get("recordedBy").get("role").asText()).isEqualTo("DRIVER");
        assertThat(payment.get("vehicle").get("id").asText()).isEqualTo(V1.toString());
        assertThat(payment.get("declaredAt").asText()).isEqualTo("2026-12-06T08:59:59.123Z");
        assertThat(payment.has("discrepancyReason")).isFalse();
        assertThat(payment.has("checkoutUrl")).isFalse();
        assertThat(data.get("ride").get("status").asText()).isEqualTo("PAYEE");
        assertThat(data.get("ride").get("paymentStatus").asText()).isEqualTo("SUCCEEDED");

        JsonNode changed = JSON.readTree(onStatus.next("RIDE_STATUS_CHANGED").body());
        assertThat(changed.get("data").get("toStatus").asText()).isEqualTo("PAYEE");
        assertThat(changed.get("data").get("revision").asLong()).isEqualTo(data.get("revision").asLong());
        assertThat(onStatus.frames.stream().map(Frame::body))
                .noneMatch(body -> body.contains("PAYMENT_STATUS_CHANGED"));

        JsonNode onFleetChanged = JSON.readTree(onFleet.next("RIDE_STATUS_CHANGED").body());
        assertThat(onFleetChanged.get("data").get("toStatus").asText()).isEqualTo("PAYEE");
        assertThat(onFleet.frames.stream().map(Frame::body)).noneMatch(body -> body.contains("PAYMENT_"));
    }

    /**
     * Course dont le paiement Wave en ligne est encore {@code PENDING} : la déclaration l'annule dans la même
     * transaction ; {@code PAYMENT_STATUS_CHANGED} ({@code CANCELLED}, révision 2) part avant {@code PAYMENT_RECEIVED},
     * puis {@code RIDE_STATUS_CHANGED} vers {@code PAYEE}, tous à la même révision de course (websocket.md, section 3.4).
     */
    @Test
    void aWaveQrDeclarationCancellingAPendingOnlinePaymentPushesItsStatusChangeFirst() throws Exception {
        UUID ride = insertHailedRideInProgress("WAVE", 500);
        completeHailedRide(ride).andExpect(status().isOk());
        UUID pending = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.payments (id, ride_id, shift_id, method, channel, status, revision, amount_xof,"
                        + " announced_price_xof, amount_due_xof, created_at, expires_at) VALUES (?, ?, ?, 'WAVE',"
                        + " 'ONLINE_CHECKOUT', 'PENDING', 1, 500, 500, 500, now(), now() + interval '30 minutes')",
                pending,
                ride,
                shift);
        Inbox onStatus = subscribedInbox("OPERATOR", statusOf(ride));

        declareWaveQr(ride, 500).andExpect(status().isCreated());

        // Lues dans l'ordre : chaque next() écarte les messages d'un autre type, donc un ordre inversé échouerait.
        JsonNode cancelled = JSON.readTree(onStatus.next("PAYMENT_STATUS_CHANGED").body());
        JsonNode cancelledPayment = cancelled.get("data").get("payment");
        assertThat(cancelledPayment.get("id").asText()).isEqualTo(pending.toString());
        assertThat(cancelledPayment.get("status").asText()).isEqualTo("CANCELLED");
        assertThat(cancelledPayment.get("revision").asLong()).isEqualTo(2);
        assertThat(cancelledPayment.get("channel").asText()).isEqualTo("ONLINE_CHECKOUT");
        assertThat(cancelledPayment.has("checkoutUrl")).isFalse();
        assertThat(cancelled.get("data").get("ride").get("status").asText()).isEqualTo("PAYEE");

        JsonNode received = JSON.readTree(onStatus.next("PAYMENT_RECEIVED").body());
        assertThat(received.get("data").get("payment").get("channel").asText()).isEqualTo("MERCHANT_QR_DECLARATION");
        assertThat(received.get("data").get("revision").asLong())
                .isEqualTo(cancelled.get("data").get("revision").asLong());

        JsonNode changed = JSON.readTree(onStatus.next("RIDE_STATUS_CHANGED").body());
        assertThat(changed.get("data").get("toStatus").asText()).isEqualTo("PAYEE");
        assertThat(changed.get("data").get("revision").asLong())
                .isEqualTo(cancelled.get("data").get("revision").asLong());
    }

    /** Une déclaration refusée ou rejouée n'émet aucun message de paiement. */
    @Test
    void aRefusedOrReplayedWaveQrDeclarationPushesNothingMore() throws Exception {
        UUID ride = insertHailedRideInProgress("CASH", 500);
        completeHailedRide(ride).andExpect(status().isOk());
        UUID key = UUID.randomUUID();
        declareWaveQr(ride, 500, key).andExpect(status().isCreated());
        Inbox onStatus = subscribedInbox("OPERATOR", statusOf(ride));

        declareWaveQr(ride, 500, key).andExpect(status().isCreated());
        declareWaveQr(ride, 500).andExpect(status().isConflict());

        assertThat(onStatus.frames.stream().map(Frame::body)).noneMatch(body -> body.contains("PAYMENT_"));
    }

    private ResultActions declareWaveQr(UUID ride, long amountXof) throws Exception {
        return declareWaveQr(ride, amountXof, UUID.randomUUID());
    }

    private ResultActions declareWaveQr(UUID ride, long amountXof, UUID key) throws Exception {
        return mvc.perform(post("/api/v1/rides/" + ride + "/payments/wave-qr")
                .header(HttpHeaders.AUTHORIZATION, TestTokens.driverOn(T1).subject(driver.toString()).bearer())
                .header("Idempotency-Key", key.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"amountXof\":" + amountXof + ",\"occurredAt\":\"2026-12-06T08:59:59.123Z\"}"));
    }

    private ResultActions cashPay(UUID ride, long amountXof, String reason) throws Exception {
        String body = "{\"rideId\":\"" + ride + "\",\"amountXof\":" + amountXof
                + (reason == null ? "" : ",\"discrepancyReason\":\"" + reason + "\"") + "}";
        return mvc.perform(post("/api/v1/payments/cash")
                .header(HttpHeaders.AUTHORIZATION,
                        TestTokens.driverOn(T1).subject(driver.toString()).bearer())
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private ResultActions completeHailedRide(UUID ride) throws Exception {
        return mvc.perform(post("/api/v1/rides/" + ride + "/complete")
                .header(HttpHeaders.AUTHORIZATION,
                        TestTokens.driverOn(T1).subject(driver.toString()).bearer())
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"dropoff\":{\"point\":{\"lat\":0.3,\"lng\":0.6},\"label\":\"Lieu fictif\"}}"));
    }

    /** En-têtes de message (non natifs) de la catégorie, comme le publieur : une Map simple deviendrait native. */
    private static MessageHeaders audienceHeaders(RealtimeAudience audience) {
        SimpMessageHeaderAccessor accessor = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
        accessor.setHeader(RealtimeAudience.HEADER, audience.name());
        accessor.setLeaveMutable(true);
        return accessor.getMessageHeaders();
    }

    private static String statusOf(UUID ride) {
        return "/topic/rides/" + ride + "/status";
    }

    /** Vrai si la clé est absente de {@code node} ou à {@code null} (le client traite l'absence comme {@code null}). */
    private static boolean absentOrNull(JsonNode node, String key) {
        return node.path(key).isMissingNode() || node.path(key).isNull();
    }

    private static String passengerToken(UUID passenger) {
        return TestTokens.tokenFor("PASSENGER").subject(passenger.toString()).bearer();
    }

    /** Session du passager abonnée à {@code destination}, abonnement effectif au courtier. */
    private Inbox subscribedPassengerInbox(UUID passenger, String destination) throws Exception {
        StompSession session = connect(passengerToken(passenger)).session();
        Inbox inbox = new Inbox();
        session.subscribe(destination, inbox);
        awaitSubscribed(inbox, destination);
        return inbox;
    }

    /** La course telle que {@code getRide} la sert à son passager. */
    private JsonNode getRideAsPassenger(UUID ride, UUID passenger) throws Exception {
        String body = mvc.perform(get("/api/v1/rides/" + ride).header(HttpHeaders.AUTHORIZATION, passengerToken(passenger)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JSON.readTree(body);
    }

    /** Course de l'app commandée par {@code passenger}, attribuée au chauffeur sur V1, en espèces, prix annoncé 500. */
    private UUID insertAppRide(UUID passenger, String rideStatus) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, fare_id, announced_price_xof, discount_xof, amount_due_xof, payment_method,"
                        + " created_at, accepted_at, started_at, passenger_id) VALUES (?, 'APP', ?, 2, 2, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography, ?, 500, 0, 500, 'CASH',"
                        + " now(), now(), CASE WHEN ?::text = 'EN_COURSE' THEN now() END, ?)",
                id,
                rideStatus,
                driver,
                V1,
                shift,
                fare,
                rideStatus,
                passenger);
        return id;
    }

    // ---------------------------------------------------------------- outils

    private static void assertEnvelope(JsonNode message) {
        assertThat(message.get("type").asText()).isEqualTo("RIDE_STATUS_CHANGED");
        assertThat(UUID.fromString(message.get("messageId").asText()).version()).isEqualTo(7);
        assertThat(message.get("sentAt").asText()).matches(UTC_INSTANT);
        assertThat(message.has("data")).isTrue();
    }

    /** Course hélée en cours du chauffeur sur V1, sans destination, prix annoncé 500, version 1 et révision 1. */
    private UUID insertHailedRideInProgress() {
        return insertHailedRideInProgress("CASH", 500);
    }

    /** Comme {@link #insertHailedRideInProgress()}, avec le mode de paiement et le montant dû (prix annoncé 500). */
    private UUID insertHailedRideInProgress(String paymentMethod, long amountDueXof) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, fare_id, announced_price_xof, discount_xof, amount_due_xof, payment_method,"
                        + " created_at, started_at) VALUES (?, 'HELEE', 'EN_COURSE', 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography, ?, 500, ?, ?, ?, now(), now())",
                id,
                driver,
                V1,
                shift,
                fare,
                500 - amountDueXof,
                amountDueXof,
                paymentMethod);
        return id;
    }

    /** Course saisie par l'opérateur, en cours, en espèces, prix annoncé 500 et montant dû donné (réduction du reste). */
    private UUID insertOperatorRideInProgress(long amountDueXof) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, customer_phone, customer_name, customer_language, price_estimate_id,"
                        + " created_at, started_at) VALUES (?, 'OPERATEUR', 'EN_COURSE', 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, ?, ?, 'CASH', ?, ?, 'fr', ?,"
                        + " now(), now())",
                id,
                driver,
                V1,
                shift,
                fare,
                500 - amountDueXof,
                amountDueXof,
                PHONE,
                CUSTOMER_NAME,
                UUID.randomUUID());
        return id;
    }

    /** Course saisie par l'opérateur, attribuée au chauffeur sur V1, écrite directement (version et révision à 1). */
    private UUID insertAcceptedOperatorRide() {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, customer_phone, customer_name, customer_language, price_estimate_id,"
                        + " created_at) VALUES (?, 'OPERATEUR', 'ACCEPTEE', 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH', ?, ?, 'fr', ?,"
                        + " now())",
                id,
                driver,
                V1,
                shift,
                fare,
                PHONE,
                CUSTOMER_NAME,
                UUID.randomUUID());
        return id;
    }

    /** Course saisie par l'opérateur {@link #operator} par les vraies routes : estimation puis création. */
    private String createOperatorRide() throws Exception {
        String point = "{\"lat\":0.42,\"lng\":0.73}";
        String dropoff = "{\"lat\":0.51,\"lng\":0.62}";
        String estimate = as(operator, "OPERATOR", post("/api/v1/pricing/estimates")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pickup\":" + point + ",\"dropoff\":" + dropoff + ",\"customerPhone\":\"" + PHONE
                                + "\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String body = "{\"priceEstimateId\":\"" + JsonPath.read(estimate, "$.id") + "\","
                + "\"customerPhone\":\"" + PHONE + "\",\"customerName\":\"" + CUSTOMER_NAME + "\","
                + "\"pickup\":{\"point\":" + point + "},\"dropoff\":{\"point\":" + dropoff + "}}";
        return as(operator, "OPERATOR", post("/api/v1/operator/rides")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
    }

    private JsonNode getRide(UUID ride) throws Exception {
        String body = as(operator, "OPERATOR", get("/api/v1/rides/" + ride))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JSON.readTree(body);
    }

    private ResultActions as(UUID subject, String role, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(
                HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).subject(subject.toString()).bearer()));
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

    /** Session du rôle abonnée à {@code /topic/fleet/rides}, abonnement effectif au courtier. */
    private Inbox subscribedInbox(String role) throws Exception {
        return subscribedInbox(role, FLEET_RIDES);
    }

    /** Session du rôle abonnée à {@code destination}, abonnement effectif au courtier. */
    private Inbox subscribedInbox(String role, String destination) throws Exception {
        StompSession session = connect(TestTokens.tokenFor(role).bearer()).session();
        Inbox inbox = new Inbox();
        session.subscribe(destination, inbox);
        awaitSubscribed(inbox, destination);
        return inbox;
    }

    /** Publie un message témoin sur la destination jusqu'à sa réception : l'abonnement est alors effectif. */
    private void awaitSubscribed(Inbox inbox) {
        awaitSubscribed(inbox, FLEET_RIDES);
    }

    private void awaitSubscribed(Inbox inbox, String destination) {
        // Le statut d'une course ne remet un message qu'à la catégorie de l'abonné (websocket.md, section 3.4) : le
        // témoin part dans chaque vue, celle de la session abonnée le reçoit.
        await().atMost(WAIT).pollInterval(Duration.ofMillis(200)).until(() -> {
            broker.convertAndSend(destination, Map.of("type", PROBE), audienceHeaders(RealtimeAudience.BACK_OFFICE));
            broker.convertAndSend(destination, Map.of("type", PROBE), audienceHeaders(RealtimeAudience.PASSENGER));
            broker.convertAndSend(destination, Map.of("type", PROBE), audienceHeaders(RealtimeAudience.DRIVER));
            Frame frame = inbox.frames.poll(100, TimeUnit.MILLISECONDS);
            return frame != null && frame.body().contains(PROBE);
        });
    }

    private static void awaitClosed(StompSession session) {
        await().atMost(WAIT).until(() -> !session.isConnected());
    }

    /** Session WebSocket sans client STOMP : trames écrites à la main, pour envoyer ce qu'un client STOMP refuserait. */
    private RawSession raw(String handshakeAuthorization) throws Exception {
        RawSession raw = new RawSession();
        WebSocketHttpHeaders headers = new WebSocketHttpHeaders();
        if (handshakeAuthorization != null) {
            headers.add(HttpHeaders.AUTHORIZATION, handshakeAuthorization);
        }
        raw.session = new StandardWebSocketClient()
                .execute(raw, headers, URI.create("ws://localhost:" + port + "/ws"))
                .get(WAIT.toSeconds(), TimeUnit.SECONDS);
        rawSessions.add(raw);
        return raw;
    }

    private static String connectFrame(String authorization) {
        return frame("CONNECT", "accept-version:1.2", "host:fidju", "Authorization:" + authorization, "heart-beat:0,0");
    }

    /** Trame STOMP 1.2 sans corps. */
    private static String frame(String command, String... headers) {
        StringBuilder frame = new StringBuilder(command).append('\n');
        for (String header : headers) {
            frame.append(header).append('\n');
        }
        return frame.append('\n').append('\u0000').toString();
    }

    private static final class RawSession extends TextWebSocketHandler {

        final BlockingQueue<String> frames = new LinkedBlockingQueue<>();
        final CompletableFuture<CloseStatus> closed = new CompletableFuture<>();
        volatile WebSocketSession session;

        @Override
        protected void handleTextMessage(WebSocketSession webSocketSession, TextMessage message) {
            frames.add(message.getPayload());
        }

        @Override
        public void afterConnectionClosed(WebSocketSession webSocketSession, CloseStatus status) {
            closed.complete(status);
        }

        void send(String frame) throws Exception {
            session.sendMessage(new TextMessage(frame));
        }

        /** Prochaine trame de la commande, battements de cœur écartés. */
        String next(String command) throws InterruptedException {
            long deadline = System.nanoTime() + WAIT.toNanos();
            while (System.nanoTime() < deadline) {
                String frame = frames.poll(200, TimeUnit.MILLISECONDS);
                if (frame != null && frame.startsWith(command + "\n")) {
                    return frame;
                }
            }
            throw new AssertionError("Aucune trame " + command + " reçue.");
        }
    }

    /** Session STOMP côté client : trames {@code ERROR} reçues (en-tête {@code message}) et trame {@code CONNECTED}. */
    private static final class Connection extends StompSessionHandlerAdapter {

        final CompletableFuture<StompSession> connected = new CompletableFuture<>();
        final BlockingQueue<String> errors = new LinkedBlockingQueue<>();
        volatile StompHeaders connectedHeaders;

        @Override
        public void afterConnected(StompSession session, StompHeaders headers) {
            connectedHeaders = headers;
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

        /** Destinations des trames reçues qui portaient l'en-tête interne de catégorie (ne doit jamais arriver). */
        final List<String> leaks = new java.util.concurrent.CopyOnWriteArrayList<>();

        @Override
        public Type getPayloadType(StompHeaders headers) {
            return byte[].class;
        }

        @Override
        public void handleFrame(StompHeaders headers, Object payload) {
            if (headers.containsKey(RealtimeAudience.HEADER)) {
                leaks.add(headers.getDestination());
            }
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
