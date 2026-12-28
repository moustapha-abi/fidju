package sn.fidju.dispatch;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.lang.reflect.Type;
import java.time.Duration;
import java.time.Instant;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;
import sn.fidju.fleet.TabletAssociationChanged;
import sn.fidju.ride.RideOrigin;
import sn.fidju.ride.RideStatus;
import sn.fidju.ride.RideStatusChanged;
import sn.fidju.shared.RealtimeAudience;

/**
 * Propositions poussées au chauffeur (L1-DSP-01, partie 4c ; {@code docs/api/websocket.md}, section 3.6) de bout en
 * bout : vrai serveur sur un port aléatoire, client STOMP sur WebSocket natif, jetons signés localement et contrôles
 * réels de la sécurité, vraie base PostgreSQL avec PostGIS (Testcontainers), attribution automatique réelle (écouteur,
 * classement, tâche d'expiration) et réponses du chauffeur par l'API REST.
 *
 * <p>Couvre {@code /user/queue/dispatch/offers} : {@code DISPATCH_OFFER} au seul chauffeur destinataire et sans
 * identifiant ni numéro de passager ; {@code DISPATCH_OFFER_CLOSED} pour chacun des quatre motifs ({@code EXPIRED},
 * {@code WITHDRAWN}, {@code ACCEPTED}, {@code DECLINED}) ; aucun envoi si la transaction est annulée ; abonnement
 * réservé au rôle {@code DRIVER}.
 *
 * <p>Abonnement effectif : un message témoin ({@code PROBE}) est publié sur la file du chauffeur jusqu'à sa réception.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0 (départ 0,1 ; 0,2), numéro et
 * nom de test qui ne désignent personne.
 *
 * <p>Tâche d'expiration à 200 ms pour ce test seulement (les autres classes la coupent, application.yml de test) : le
 * contexte est fermé après la classe ({@code @DirtiesContext}), pour que sa tâche ne clôture plus les propositions
 * échues des classes suivantes sur la base partagée (#650).
 */
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {
            "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
            "fidju.dispatch.offer-expiry.interval=200ms"
        })
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@DirtiesContext
class DispatchOffersWebSocketIntegrationTests {

    private static final String QUEUE = "/user/queue/dispatch/offers";
    private static final String BROKER_QUEUE = "/queue/dispatch/offers";
    private static final String PROBE = "PROBE";
    private static final Duration WAIT = Duration.ofSeconds(30);
    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String UTC_INSTANT = "\\d{4}-\\d{2}-\\d{2}T[0-9:.]+Z";

    @LocalServerPort
    private int port;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private SimpMessagingTemplate broker;

    @Autowired
    private ApplicationEventPublisher publisher;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private DispatchRealtime realtime;

    private RegistryTestRides rides;
    private ThreadPoolTaskScheduler clientScheduler;
    private WebSocketStompClient client;
    private final List<StompSession> sessions = new ArrayList<>();
    private final List<UUID> createdRides = new ArrayList<>();
    private final List<UUID> vehicles = new ArrayList<>();
    private final List<UUID> tablets = new ArrayList<>();
    private final List<UUID> shifts = new ArrayList<>();

    @BeforeEach
    void settingsAndAStompClient() {
        rides = new RegistryTestRides(jdbc, publisher, transactionManager);
        rides.emptyRegistry();
        TestDatabase.owner().update("DELETE FROM fidju.dispatch_settings");
        // Rayon de 1 500 m, délai de réponse long (le test fixe celui de l'expiration), 2 tentatives.
        setTimeout(3600);
        clientScheduler = new ThreadPoolTaskScheduler();
        clientScheduler.setPoolSize(2);
        clientScheduler.setThreadNamePrefix("stomp-dispatch-test-");
        clientScheduler.initialize();
        client = new WebSocketStompClient(new StandardWebSocketClient());
        client.setTaskScheduler(clientScheduler);
    }

    @AfterEach
    void leaveNothing() {
        for (StompSession session : sessions) {
            if (session.isConnected()) {
                session.disconnect();
            }
        }
        client.stop();
        clientScheduler.shutdown();
        // Les écouteurs d'événements tournent dans un autre fil : leurs livraisons sont terminées avant de vider.
        await().atMost(WAIT).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.event_publication p WHERE EXISTS (SELECT 1 FROM fidju.rides r"
                                + " WHERE p.serialized_event LIKE '%' || r.id::text || '%')",
                        Integer.class))
                .isZero());
        jdbc.update("DELETE FROM fidju.dispatch_offers");
        createdRides.forEach(rides::delete);
        for (UUID vehicle : vehicles) {
            jdbc.update("DELETE FROM fidju.vehicle_positions WHERE vehicle_id = ?", vehicle);
        }
        shifts.forEach(shift -> jdbc.update("DELETE FROM fidju.shifts WHERE id = ?", shift));
        tablets.forEach(tablet -> jdbc.update("DELETE FROM fidju.tablets WHERE id = ?", tablet));
        vehicles.forEach(vehicle -> jdbc.update("DELETE FROM fidju.vehicles WHERE id = ?", vehicle));
        TestDatabase.owner().update("DELETE FROM fidju.dispatch_settings");
    }

    private static void setTimeout(int seconds) {
        TestDatabase.owner().update("DELETE FROM fidju.dispatch_settings");
        TestDatabase.owner().update("INSERT INTO fidju.dispatch_settings (id, search_radius_meters,"
                + " offer_timeout_seconds, max_attempts, updated_by_user_id, updated_at)"
                + " VALUES (1, 1500, ?, 2, ?, now())", seconds, UUID.randomUUID());
    }

    // ---------------------------------------------------------------- fixtures

    /** Chauffeur en service sur un véhicule actif muni d'une tablette, position en service à la latitude donnée. */
    private Driver driverAt(double lat, String plate) {
        UUID driver = UUID.randomUUID();
        UUID vehicle = UUID.randomUUID();
        UUID tablet = UUID.randomUUID();
        UUID shift = UUID.randomUUID();
        vehicles.add(vehicle);
        tablets.add(tablet);
        shifts.add(shift);
        jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status,"
                + " created_at) VALUES (?, ?, 'Bajaj', 3, 0, 'ACTIVE', now())", vehicle, plate);
        TestTablets.insert(jdbc, tablet, vehicle);
        jdbc.update("INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                + " VALUES (?, ?, ?, 'OPEN', now(), 0)", shift, driver, vehicle);
        jdbc.update("INSERT INTO fidju.vehicle_positions (vehicle_id, source, recorded_at, received_at, point,"
                + " on_duty, shift_id) VALUES (?, 'TABLET', now(), now(),"
                + " ST_SetSRID(ST_MakePoint(0.2, ?), 4326)::geography, true, ?)", vehicle, lat, shift);
        return new Driver(driver, tablet, vehicle);
    }

    /**
     * Seconde tablette du même chauffeur, associée à un autre véhicule (sans service ouvert) : le chauffeur y garde une
     * session STOMP sans que la proposition (faite pour le véhicule de son service) soit pour cette tablette.
     */
    private Driver secondTabletOf(Driver driver, String plate) {
        UUID vehicle = UUID.randomUUID();
        UUID tablet = UUID.randomUUID();
        vehicles.add(vehicle);
        tablets.add(tablet);
        jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status,"
                + " created_at) VALUES (?, ?, 'Bajaj', 3, 0, 'ACTIVE', now())", vehicle, plate);
        TestTablets.insert(jdbc, tablet, vehicle);
        return new Driver(driver.id(), tablet, vehicle);
    }

    private record Driver(UUID id, UUID tablet, UUID vehicle) {

        String bearer() {
            return TestTokens.driverOn(tablet).subject(id.toString()).bearer();
        }
    }

    private UUID searchingRide() {
        UUID ride = rides.insertSearchingRide();
        createdRides.add(ride);
        return ride;
    }

    // ---------------------------------------------------------------- DISPATCH_OFFER

    @Test
    void theRecipientDriverAloneReceivesTheOfferWithoutAnyPassengerIdentity() throws Exception {
        Driver near = driverAt(0.1005, "ZG-WS-1");
        Driver other = driverAt(0.3, "ZG-WS-2");
        Inbox nearInbox = subscribed(near);
        Inbox otherInbox = subscribed(other);
        UUID ride = searchingRide();

        rides.publishSearchStarted(ride);

        JsonNode message = nearInbox.next("DISPATCH_OFFER");
        assertThat(message.path("messageId").asText()).matches("[0-9a-f-]{36}");
        assertThat(message.path("sentAt").asText()).matches(UTC_INSTANT);
        JsonNode offer = message.path("data").path("offer");
        assertThat(offer.path("id").asText()).isEqualTo(
                jdbc.queryForObject("SELECT id::text FROM fidju.dispatch_offers WHERE ride_id = ?", String.class, ride));
        assertThat(offer.path("rideId").asText()).isEqualTo(ride.toString());
        assertThat(offer.path("status").asText()).isEqualTo("PENDING");
        assertThat(offer.path("attempt").asInt()).isEqualTo(1);
        assertThat(offer.path("pickup").path("point").path("lat").asDouble()).isEqualTo(0.1);
        assertThat(offer.path("pickup").path("point").path("lng").asDouble()).isEqualTo(0.2);
        assertThat(offer.path("announcedPriceXof").asLong()).isEqualTo(500);
        assertThat(offer.path("paymentMethod").asText()).isEqualTo("CASH");
        assertThat(offer.path("pickupEtaSeconds").asInt()).isPositive();
        assertThat(offer.path("offeredAt").asText()).matches(UTC_INSTANT);
        assertThat(offer.path("expiresAt").asText()).matches(UTC_INSTANT);
        // ADR 0069, décision 3 : ni identifiant ni numéro ni nom du passager.
        assertThat(message.toString())
                .doesNotContain("passenger")
                .doesNotContain(RegistryTestRides.PHONE)
                .doesNotContain(RegistryTestRides.PHONE_DIGITS)
                .doesNotContain(RegistryTestRides.CUSTOMER_NAME);
        // Même objet DispatchOffer que GET /offers/current : mêmes champs et mêmes valeurs (les heures, écrites en base
        // à la microseconde, sont comparées par leur seule forme ci-dessus).
        JsonNode current = JSON.readTree(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/api/v1/dispatch/offers/current")
                        .header(HttpHeaders.AUTHORIZATION, near.bearer()))
                .andReturn().getResponse().getContentAsString());
        java.util.Set<String> pushedFields = new java.util.TreeSet<>();
        offer.fieldNames().forEachRemaining(pushedFields::add);
        java.util.Set<String> readFields = new java.util.TreeSet<>();
        current.fieldNames().forEachRemaining(readFields::add);
        assertThat(pushedFields).isEqualTo(readFields);
        for (String field : List.of("id", "rideId", "status", "attempt", "pickup", "dropoff", "announcedPriceXof",
                "amountDueXof", "paymentMethod", "pickupEtaSeconds", "pickupDistanceMeters")) {
            assertThat(offer.path(field)).as(field).isEqualTo(current.path(field));
        }

        // Un autre chauffeur, abonné lui aussi, ne reçoit rien : un témoin qui lui est adressé arrive, rien avant.
        awaitProbe(other, otherInbox);
        assertThat(otherInbox.types()).doesNotContain("DISPATCH_OFFER", "DISPATCH_OFFER_CLOSED");
        assertThat(otherInbox.leaks).isEmpty();
    }

    // ---------------------------------------------------------------- tablette appelante (deux tablettes)

    /**
     * Règle « Tablette appelante » appliquée à STOMP : le même chauffeur garde une session sur une autre tablette (autre
     * véhicule) ; seule la session de la tablette du véhicule de la proposition reçoit l'offre et sa fermeture, l'autre
     * session ne reçoit rien (ni les positions de départ et d'arrivée, ni la fermeture).
     */
    @Test
    void onlyTheSessionOfTheOfferedVehicleReceivesTheOfferAndItsClosing() throws Exception {
        Driver onVehicle = driverAt(0.1005, "ZG-WS-9");
        Driver onOtherVehicle = secondTabletOf(onVehicle, "ZG-WS-10");
        Inbox rightInbox = subscribed(onVehicle);
        Inbox otherInbox = subscribed(onOtherVehicle);
        UUID ride = searchingRide();

        rides.publishSearchStarted(ride);

        JsonNode offer = rightInbox.next("DISPATCH_OFFER").path("data").path("offer");
        assertThat(offer.path("rideId").asText()).isEqualTo(ride.toString());

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> publisher.publishEvent(
                new RideStatusChanged(ride, 3L, 3L, RideOrigin.OPERATEUR, RideStatus.RECHERCHE, RideStatus.ANNULEE,
                        null, null, null, null, null, Instant.now())));

        JsonNode closed = rightInbox.next("DISPATCH_OFFER_CLOSED");
        assertThat(closed.path("data").path("offerId").asText()).isEqualTo(offer.path("id").asText());
        assertThat(closed.path("data").path("status").asText()).isEqualTo("WITHDRAWN");

        // La même session de l'autre tablette n'a rien reçu : un témoin à son véhicule arrive, rien avant.
        awaitProbe(onOtherVehicle, otherInbox);
        assertThat(otherInbox.types()).doesNotContain("DISPATCH_OFFER", "DISPATCH_OFFER_CLOSED");
        assertThat(otherInbox.leaks).isEmpty();
    }

    /**
     * Tablette réassociée à un autre véhicule pendant la session : le véhicule d'une session étant fixé au
     * {@code CONNECT}, la session est fermée ({@code TOKEN_EXPIRED}, le client se reconnecte) et plus aucun message de
     * l'ancien véhicule ne lui est livré. L'événement est publié comme le fait {@code FleetService}.
     */
    @Test
    void aSessionIsClosedWhenItsTabletIsReassociatedAndGetsNothingMoreForTheOldVehicle() throws Exception {
        Driver driver = driverAt(0.1005, "ZG-WS-11");
        Driver spare = secondTabletOf(driver, "ZG-WS-12");
        Connection connection = connect(driver.bearer());
        StompSession session = connection.session();
        sessions.add(session);
        Inbox inbox = new Inbox();
        session.subscribe(QUEUE, inbox);
        awaitProbe(driver, inbox);

        jdbc.update("UPDATE fidju.tablets SET vehicle_id = NULL, associated_at = NULL WHERE id = ?", spare.tablet());
        jdbc.update("UPDATE fidju.tablets SET vehicle_id = ? WHERE id = ?", spare.vehicle(), driver.tablet());
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        transaction.executeWithoutResult(status -> publisher.publishEvent(
                new TabletAssociationChanged(driver.tablet(), Instant.now())));

        assertThat(connection.nextError()).isEqualTo("TOKEN_EXPIRED");
        await().atMost(WAIT).until(() -> !session.isConnected());
        // Message pour l'ancien véhicule : aucune session ouverte de cette tablette ne le reçoit.
        transaction.executeWithoutResult(status -> realtime.offerClosed(
                driver.id(), driver.vehicle(), UUID.randomUUID(), UUID.randomUUID(), OfferStatus.EXPIRED));
        assertThat(inbox.types()).doesNotContain("DISPATCH_OFFER", "DISPATCH_OFFER_CLOSED");
        jdbc.update("DELETE FROM fidju.event_publication WHERE event_type = ?", TabletAssociationChanged.class.getName());
    }

    // ---------------------------------------------------------------- DISPATCH_OFFER_CLOSED

    @Test
    void anExpiredOfferIsClosedWithExpired() throws Exception {
        setTimeout(1);
        Driver driver = driverAt(0.1005, "ZG-WS-3");
        Inbox inbox = subscribed(driver);
        UUID ride = searchingRide();

        rides.publishSearchStarted(ride);

        JsonNode offer = inbox.next("DISPATCH_OFFER").path("data").path("offer");
        JsonNode closed = inbox.next("DISPATCH_OFFER_CLOSED");
        assertThat(closed.path("messageId").asText()).matches("[0-9a-f-]{36}");
        assertThat(closed.path("sentAt").asText()).matches(UTC_INSTANT);
        assertThat(closed.path("data").path("offerId").asText()).isEqualTo(offer.path("id").asText());
        assertThat(closed.path("data").path("rideId").asText()).isEqualTo(ride.toString());
        assertThat(closed.path("data").path("status").asText()).isEqualTo("EXPIRED");
        assertThat(closed.path("data").size()).isEqualTo(3);
    }

    @Test
    void aWithdrawnOfferIsClosedWithWithdrawnWhenTheRideIsCancelled() throws Exception {
        Driver driver = driverAt(0.1005, "ZG-WS-4");
        Inbox inbox = subscribed(driver);
        UUID ride = searchingRide();
        rides.publishSearchStarted(ride);
        JsonNode offer = inbox.next("DISPATCH_OFFER").path("data").path("offer");

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> publisher.publishEvent(
                new RideStatusChanged(ride, 3L, 3L, RideOrigin.OPERATEUR, RideStatus.RECHERCHE, RideStatus.ANNULEE,
                        null, null, null, null, null, Instant.now())));

        JsonNode closed = inbox.next("DISPATCH_OFFER_CLOSED");
        assertThat(closed.path("data").path("offerId").asText()).isEqualTo(offer.path("id").asText());
        assertThat(closed.path("data").path("rideId").asText()).isEqualTo(ride.toString());
        assertThat(closed.path("data").path("status").asText()).isEqualTo("WITHDRAWN");
    }

    @Test
    void anAcceptedOfferIsClosedWithAccepted() throws Exception {
        Driver driver = driverAt(0.1005, "ZG-WS-5");
        Inbox inbox = subscribed(driver);
        UUID ride = searchingRide();
        rides.publishSearchStarted(ride);
        JsonNode offer = inbox.next("DISPATCH_OFFER").path("data").path("offer");

        mvc.perform(post("/api/v1/dispatch/offers/" + offer.path("id").asText() + "/accept")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .header(HttpHeaders.AUTHORIZATION, driver.bearer()))
                .andExpect(status().isOk());

        JsonNode closed = inbox.next("DISPATCH_OFFER_CLOSED");
        assertThat(closed.path("data").path("offerId").asText()).isEqualTo(offer.path("id").asText());
        assertThat(closed.path("data").path("rideId").asText()).isEqualTo(ride.toString());
        assertThat(closed.path("data").path("status").asText()).isEqualTo("ACCEPTED");
    }

    @Test
    void aDeclinedOfferIsClosedWithDeclined() throws Exception {
        Driver driver = driverAt(0.1005, "ZG-WS-6");
        Inbox inbox = subscribed(driver);
        UUID ride = searchingRide();
        rides.publishSearchStarted(ride);
        JsonNode offer = inbox.next("DISPATCH_OFFER").path("data").path("offer");

        mvc.perform(post("/api/v1/dispatch/offers/" + offer.path("id").asText() + "/decline")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .header(HttpHeaders.AUTHORIZATION, driver.bearer()))
                .andExpect(status().isOk());

        JsonNode closed = inbox.next("DISPATCH_OFFER_CLOSED");
        assertThat(closed.path("data").path("offerId").asText()).isEqualTo(offer.path("id").asText());
        assertThat(closed.path("data").path("status").asText()).isEqualTo("DECLINED");
        // Pas d'autre candidat : la course passe chez l'opérateur, sans autre proposition au même chauffeur.
        await().atMost(WAIT).untilAsserted(() -> assertThat(rides.status(ride)).isEqualTo("DISPATCH_OPERATEUR"));
    }

    // ---------------------------------------------------------------- transaction annulée

    @Test
    void nothingIsSentWhenTheTransactionIsRolledBack() throws Exception {
        Driver driver = driverAt(0.1005, "ZG-WS-7");
        Inbox inbox = subscribed(driver);
        UUID offerId = UUID.randomUUID();
        UUID ride = UUID.randomUUID();
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        transaction.executeWithoutResult(status -> {
            realtime.offerClosed(driver.id(), driver.vehicle(), offerId, ride, OfferStatus.EXPIRED);
            status.setRollbackOnly();
        });
        // Contre-épreuve : la même publication dans une transaction validée est reçue.
        transaction.executeWithoutResult(
                status -> realtime.offerClosed(driver.id(), driver.vehicle(), offerId, ride, OfferStatus.WITHDRAWN));

        JsonNode closed = inbox.next("DISPATCH_OFFER_CLOSED");
        assertThat(closed.path("data").path("status").asText()).isEqualTo("WITHDRAWN");
        // Un seul message de fermeture dans tout l'historique : celui de la transaction validée.
        assertThat(inbox.count("DISPATCH_OFFER_CLOSED")).isEqualTo(1);
    }

    // ---------------------------------------------------------------- abonnement

    @ParameterizedTest
    @ValueSource(strings = {"PASSENGER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN"})
    void onlyTheDriverRoleCanSubscribe(String role) throws Exception {
        Connection connection = connect(TestTokens.tokenFor(role).bearer());
        StompSession session = connection.session();

        session.subscribe(QUEUE, new Inbox());

        assertThat(connection.nextError()).isEqualTo("FORBIDDEN");
        await().atMost(WAIT).until(() -> !session.isConnected());
    }

    @Test
    void theBrokerQueueItselfIsNotOpenToClients() throws Exception {
        Driver driver = driverAt(0.1005, "ZG-WS-8");
        Connection connection = connect(driver.bearer());
        StompSession session = connection.session();

        session.subscribe(BROKER_QUEUE, new Inbox());

        assertThat(connection.nextError()).isEqualTo("FORBIDDEN");
        await().atMost(WAIT).until(() -> !session.isConnected());
    }

    // ---------------------------------------------------------------- client

    private Connection connect(String authorization) {
        Connection connection = new Connection();
        StompHeaders headers = new StompHeaders();
        headers.add(HttpHeaders.AUTHORIZATION, authorization);
        client.connectAsync("ws://localhost:" + port + "/ws", new WebSocketHttpHeaders(), headers, connection);
        return connection;
    }

    /** Session du chauffeur abonnée à sa file, abonnement effectif au courtier (témoin reçu). */
    private Inbox subscribed(Driver driver) throws Exception {
        StompSession session = connect(driver.bearer()).session();
        sessions.add(session);
        Inbox inbox = new Inbox();
        session.subscribe(QUEUE, inbox);
        awaitProbe(driver, inbox);
        return inbox;
    }

    /** Publie un témoin adressé au chauffeur jusqu'à sa réception : l'abonnement est effectif. */
    private void awaitProbe(Driver driver, Inbox inbox) {
        await().atMost(WAIT).pollInterval(Duration.ofMillis(200)).until(() -> {
            // Comme toute proposition, le témoin porte le véhicule destinataire (refus par défaut du canal sortant).
            SimpMessageHeaderAccessor headers = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
            headers.setHeader(RealtimeAudience.VEHICLE_HEADER, driver.vehicle().toString());
            headers.setLeaveMutable(true);
            broker.convertAndSendToUser(
                    driver.id().toString(), BROKER_QUEUE, Map.of("type", PROBE), headers.getMessageHeaders());
            return inbox.probeReceived(Duration.ofMillis(100));
        });
        // La file de lecture est vidée des témoins restants ; l'historique des autres messages est conservé.
        inbox.clear();
    }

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

        String nextError() throws InterruptedException {
            String code = errors.poll(WAIT.toSeconds(), TimeUnit.SECONDS);
            return code != null ? code : "AUCUNE_TRAME_ERROR";
        }
    }

    /** Messages reçus sur un abonnement, en JSON. */
    private static final class Inbox implements StompFrameHandler {

        final BlockingQueue<JsonNode> messages = new LinkedBlockingQueue<>();
        /** Types de tous les messages reçus autres que le témoin, dans l'ordre, jamais consommés ni effacés. */
        final List<String> history = new java.util.concurrent.CopyOnWriteArrayList<>();
        final List<String> leaks = new java.util.concurrent.CopyOnWriteArrayList<>();

        @Override
        public Type getPayloadType(StompHeaders headers) {
            return byte[].class;
        }

        @Override
        public void handleFrame(StompHeaders headers, Object payload) {
            if (headers.containsKey(RealtimeAudience.HEADER) || headers.containsKey(RealtimeAudience.VEHICLE_HEADER)) {
                leaks.add(String.valueOf(headers.getDestination()));
            }
            try {
                JsonNode message = JSON.readTree(new String((byte[]) payload, UTF_8));
                String type = message.path("type").asText();
                if (!PROBE.equals(type)) {
                    // Historique jamais vidé : un message divulgué avant le témoin reste visible aux assertions.
                    history.add(type);
                }
                messages.add(message);
            } catch (java.io.IOException e) {
                throw new IllegalStateException(e);
            }
        }

        boolean probeReceived(Duration timeout) throws InterruptedException {
            JsonNode message = messages.poll(timeout.toMillis(), TimeUnit.MILLISECONDS);
            return message != null && PROBE.equals(message.path("type").asText());
        }

        void clear() {
            messages.clear();
        }

        /** Types de tous les messages reçus depuis l'ouverture de l'abonnement, témoins exclus. */
        List<String> types() {
            return List.copyOf(history);
        }

        /** Nombre de messages du type reçus depuis l'ouverture de l'abonnement. */
        long count(String type) {
            return history.stream().filter(type::equals).count();
        }

        /** Prochain message du type, les témoins et autres types écartés. */
        JsonNode next(String type) throws Exception {
            long deadline = System.nanoTime() + WAIT.toNanos();
            while (System.nanoTime() < deadline) {
                JsonNode message = messages.poll(200, TimeUnit.MILLISECONDS);
                if (message != null && type.equals(message.path("type").asText())) {
                    return message;
                }
            }
            throw new AssertionError("Aucun message " + type + " reçu.");
        }
    }
}
