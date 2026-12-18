package sn.fidju.dispatch;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.Role;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;
import sn.fidju.ride.RideOrigin;
import sn.fidju.ride.RideQueries;
import sn.fidju.ride.RideStatus;
import sn.fidju.ride.RideStatusChanged;
import sn.fidju.shared.RealtimeAudience;

/**
 * Course attribuée à la main poussée au chauffeur (L1-DSP-02 ; {@code docs/api/websocket.md}, section 3.6) de bout en
 * bout : vrai serveur sur un port aléatoire, client STOMP sur WebSocket natif, jetons signés localement et contrôles
 * réels de la sécurité, vraie base PostgreSQL avec PostGIS (Testcontainers), vraie route {@code assignRideManually}.
 *
 * <p>Couvre {@code /user/queue/dispatch/offers} : {@code RIDE_ASSIGNED} au seul chauffeur attribué, sur la session de la
 * tablette de son véhicule, avec {@code rideId}, {@code revision}, {@code assignedBy} et la vue du chauffeur sans
 * {@code passenger.id} ; rien pour un autre chauffeur ni pour une autre tablette du même chauffeur ; rien sur un refus
 * (404, 409), un rejeu de la même {@code Idempotency-Key} ou une transaction annulée ; journaux sans contenu.
 *
 * <p>Abonnement effectif : un message témoin ({@code PROBE}) est publié sur la file du chauffeur jusqu'à sa réception.
 * Le message part avant la réponse HTTP (écouteur après validation, dans le fil de l'appelant) : l'absence d'un message se
 * prouve par l'arrivée d'un témoin envoyé après l'appel.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0, identifiants tirés au hasard.
 */
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class ManualAssignmentWebSocketIntegrationTests {

    private static final String QUEUE = "/user/queue/dispatch/offers";
    private static final String BROKER_QUEUE = "/queue/dispatch/offers";
    private static final String PROBE = "PROBE";
    private static final Duration WAIT = Duration.ofSeconds(30);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String UTC_INSTANT = "\\d{4}-\\d{2}-\\d{2}T[0-9:.]+Z";
    private static final String KEY = "Idempotency-Key";

    /** Révision de la course quand elle attend l'opérateur ; elle vaut 5 une fois attribuée. */
    private static final long REVISION_BEFORE = 4L;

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

    /** Espion : permet de faire échouer la lecture de la vue du chauffeur ; remis à zéro après chaque test. */
    @MockitoSpyBean
    private RideQueries rideQueries;

    private ThreadPoolTaskScheduler clientScheduler;
    private WebSocketStompClient client;
    private final List<StompSession> sessions = new ArrayList<>();
    private final List<UUID> createdRides = new ArrayList<>();
    private final List<UUID> vehicles = new ArrayList<>();
    private final List<UUID> tablets = new ArrayList<>();
    private final List<UUID> shifts = new ArrayList<>();
    private UUID operator;

    @BeforeEach
    void anOperatorAndAStompClient() {
        operator = UUID.randomUUID();
        TestTablets.ensureRoleTablet(jdbc);
        clientScheduler = new ThreadPoolTaskScheduler();
        clientScheduler.setPoolSize(2);
        clientScheduler.setThreadNamePrefix("stomp-assigned-test-");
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
        await().atMost(WAIT).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.event_publication p WHERE EXISTS (SELECT 1 FROM fidju.rides r"
                                + " WHERE p.serialized_event LIKE '%' || r.id::text || '%')",
                        Integer.class))
                .isZero());
        for (UUID ride : createdRides) {
            jdbc.update("DELETE FROM fidju.event_publication WHERE serialized_event LIKE ?", "%" + ride + "%");
            jdbc.update("DELETE FROM fidju.ride_events WHERE ride_id = ?", ride);
            jdbc.update("DELETE FROM fidju.rides WHERE id = ?", ride);
        }
        jdbc.update("DELETE FROM fidju.ride_idempotent_requests");
        shifts.forEach(shift -> jdbc.update("DELETE FROM fidju.shifts WHERE id = ?", shift));
        tablets.forEach(tablet -> jdbc.update("DELETE FROM fidju.tablets WHERE id = ?", tablet));
        vehicles.forEach(vehicle -> jdbc.update("DELETE FROM fidju.vehicles WHERE id = ?", vehicle));
    }

    // ---------------------------------------------------------------- fixtures

    /** Chauffeur en service sur un véhicule actif muni d'une tablette. */
    private Driver driverOnShift(String plate) {
        UUID driver = UUID.randomUUID();
        UUID vehicle = UUID.randomUUID();
        UUID tablet = UUID.randomUUID();
        UUID shift = UUID.randomUUID();
        vehicles.add(vehicle);
        tablets.add(tablet);
        shifts.add(shift);
        insertVehicle(vehicle, plate);
        TestTablets.insert(jdbc, tablet, vehicle);
        jdbc.update("INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                + " VALUES (?, ?, ?, 'OPEN', now(), 0)", shift, driver, vehicle);
        return new Driver(driver, tablet, vehicle);
    }

    /** Seconde tablette du même chauffeur, sur un autre véhicule sans service ouvert. */
    private Driver secondTabletOf(Driver driver, String plate) {
        UUID vehicle = UUID.randomUUID();
        UUID tablet = UUID.randomUUID();
        vehicles.add(vehicle);
        tablets.add(tablet);
        insertVehicle(vehicle, plate);
        TestTablets.insert(jdbc, tablet, vehicle);
        return new Driver(driver.id(), tablet, vehicle);
    }

    private void insertVehicle(UUID vehicle, String plate) {
        jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status,"
                + " created_at) VALUES (?, ?, 'Bajaj', 3, 0, 'ACTIVE', now())", vehicle, plate);
    }

    private record Driver(UUID id, UUID tablet, UUID vehicle) {

        String bearer() {
            return TestTokens.driverOn(tablet).subject(id.toString()).bearer();
        }
    }

    /**
     * Course commandée depuis l'app (compte passager) basculée chez l'opérateur : l'identifiant du compte passager doit
     * être masqué dans la vue du chauffeur. Version et révision à 4.
     */
    private Ride awaitingOperatorRide(UUID passenger) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, passenger_id, pickup_point,"
                        + " dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof, payment_method,"
                        + " price_estimate_id, created_at) VALUES (?, 'APP', 'DISPATCH_OPERATEUR', ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH', ?, now())",
                id,
                REVISION_BEFORE,
                REVISION_BEFORE,
                passenger,
                fare,
                UUID.randomUUID());
        createdRides.add(id);
        return new Ride(id, passenger);
    }

    private record Ride(UUID id, UUID passenger) {}

    private ResultActions assign(UUID ride, UUID key, UUID driver) throws Exception {
        var request = put("/api/v1/dispatch/rides/" + ride + "/assignment")
                .header(HttpHeaders.AUTHORIZATION,
                        TestTokens.tokenFor("OPERATOR").subject(operator.toString()).bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"driverId\":\"" + driver + "\"}");
        if (key != null) {
            request = request.header(KEY, key.toString());
        }
        return mvc.perform(request);
    }

    // ---------------------------------------------------------------- RIDE_ASSIGNED

    @Test
    void theAssignedDriverAloneReceivesTheRideOnTheSessionOfHisVehicle() throws Exception {
        Driver assigned = driverOnShift("ZG-AS-1");
        Driver otherDriver = driverOnShift("ZG-AS-2");
        Driver onOtherVehicle = secondTabletOf(assigned, "ZG-AS-3");
        Inbox assignedInbox = subscribed(assigned);
        Inbox otherInbox = subscribed(otherDriver);
        Inbox otherTabletInbox = subscribed(onOtherVehicle);
        Ride ride = awaitingOperatorRide(UUID.randomUUID());

        assign(ride.id(), UUID.randomUUID(), assigned.id()).andExpect(status().isOk());

        JsonNode message = assignedInbox.next("RIDE_ASSIGNED");
        assertThat(message.path("messageId").asText()).matches("[0-9a-f-]{36}");
        assertThat(message.path("sentAt").asText()).matches(UTC_INSTANT);
        JsonNode data = message.path("data");
        assertThat(data.fieldNames()).toIterable().containsExactlyInAnyOrder("rideId", "revision", "assignedBy", "ride");
        assertThat(data.path("rideId").asText()).isEqualTo(ride.id().toString());
        long storedRevision = jdbc.queryForObject("SELECT revision FROM fidju.rides WHERE id = ?", Long.class, ride.id());
        assertThat(storedRevision).isEqualTo(REVISION_BEFORE + 1);
        assertThat(data.path("revision").asLong()).isEqualTo(storedRevision);
        assertThat(data.path("assignedBy").path("userId").asText()).isEqualTo(operator.toString());
        assertThat(data.path("assignedBy").path("role").asText()).isEqualTo("OPERATOR");
        JsonNode view = data.path("ride");
        assertThat(view.path("id").asText()).isEqualTo(ride.id().toString());
        assertThat(view.path("status").asText()).isEqualTo("ACCEPTEE");
        assertThat(view.path("revision").asLong()).isEqualTo(data.path("revision").asLong());
        assertThat(view.path("vehicle").path("id").asText()).isEqualTo(assigned.vehicle().toString());
        // ADR 0069, décision 3 : vue du chauffeur, sans l'identifiant du compte passager (ni ailleurs dans le message).
        assertThat(view.path("passenger").path("id").isMissingNode() || view.path("passenger").path("id").isNull())
                .isTrue();
        assertThat(message.toString()).doesNotContain(ride.passenger().toString());

        // Le témoin adressé à chacun des autres abonnés arrive, et rien d'autre avant lui.
        awaitProbe(otherDriver, otherInbox);
        awaitProbe(onOtherVehicle, otherTabletInbox);
        assertThat(otherInbox.types()).doesNotContain("RIDE_ASSIGNED");
        assertThat(otherTabletInbox.types()).doesNotContain("RIDE_ASSIGNED");
        assertThat(otherInbox.leaks).isEmpty();
        assertThat(otherTabletInbox.leaks).isEmpty();
        assertThat(assignedInbox.leaks).isEmpty();
    }

    // ---------------------------------------------------------------- aucun message

    @Test
    void replayingTheSameKeySendsNothingMore() throws Exception {
        Driver driver = driverOnShift("ZG-AS-4");
        Inbox inbox = subscribed(driver);
        Ride ride = awaitingOperatorRide(UUID.randomUUID());
        UUID key = UUID.randomUUID();

        assign(ride.id(), key, driver.id()).andExpect(status().isOk());
        inbox.next("RIDE_ASSIGNED");
        assign(ride.id(), key, driver.id()).andExpect(status().isOk());

        awaitProbe(driver, inbox);
        assertThat(inbox.count("RIDE_ASSIGNED")).isEqualTo(1);
    }

    @Test
    void aRefusedAssignmentSendsNothing() throws Exception {
        Driver driver = driverOnShift("ZG-AS-5");
        Driver offDuty = driverOnShift("ZG-AS-6");
        jdbc.update("UPDATE fidju.shifts SET status = 'CLOSED', closed_by_role = 'DRIVER', ended_at = now(), end_odometer_km = 0"
                + " WHERE driver_id = ?", offDuty.id());
        Inbox inbox = subscribed(driver);
        Inbox offDutyInbox = subscribed(offDuty);
        Ride ride = awaitingOperatorRide(UUID.randomUUID());

        // 404 : course inconnue ; 409 DRIVER_NOT_AVAILABLE : chauffeur hors service.
        assign(UUID.randomUUID(), UUID.randomUUID(), driver.id()).andExpect(status().isNotFound());
        assign(ride.id(), UUID.randomUUID(), offDuty.id()).andExpect(status().isConflict());
        // 409 RIDE_NOT_AWAITING_OPERATOR : course déjà attribuée, nouvel appel avec une autre clé.
        assign(ride.id(), UUID.randomUUID(), driver.id()).andExpect(status().isOk());
        inbox.next("RIDE_ASSIGNED");
        assign(ride.id(), UUID.randomUUID(), driver.id()).andExpect(status().isConflict());

        awaitProbe(driver, inbox);
        awaitProbe(offDuty, offDutyInbox);
        assertThat(inbox.count("RIDE_ASSIGNED")).isEqualTo(1);
        assertThat(offDutyInbox.types()).doesNotContain("RIDE_ASSIGNED");
    }

    /**
     * La lecture de la vue du chauffeur échoue : l'écouteur s'exécute après la validation, donc l'attribution répond
     * 200, la course est {@code ACCEPTEE} en base avec son chauffeur et aucun message n'est envoyé.
     */
    @Test
    void aFailingPreparationNeitherCancelsTheAssignmentNorSendsAnything() throws Exception {
        Driver driver = driverOnShift("ZG-AS-9");
        Inbox inbox = subscribed(driver);
        Ride ride = awaitingOperatorRide(UUID.randomUUID());
        doThrow(new IllegalStateException("échec simulé")).when(rideQueries).findForDriver(any(), any(), any());

        assign(ride.id(), UUID.randomUUID(), driver.id()).andExpect(status().isOk());

        assertThat(jdbc.queryForMap("SELECT status, driver_id FROM fidju.rides WHERE id = ?", ride.id()))
                .containsEntry("status", "ACCEPTEE")
                .containsEntry("driver_id", driver.id());
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.ride_events WHERE ride_id = ? AND to_status = 'ACCEPTEE'",
                        Integer.class,
                        ride.id()))
                .isEqualTo(1);
        awaitProbe(driver, inbox);
        assertThat(inbox.types()).doesNotContain("RIDE_ASSIGNED");
    }

    /** Transaction annulée : l'écouteur ne s'exécute pas, rien n'est envoyé ; la même transaction validée l'envoie. */
    @Test
    void nothingIsSentWhenTheTransactionIsRolledBack() throws Exception {
        Driver driver = driverOnShift("ZG-AS-7");
        Inbox inbox = subscribed(driver);
        Ride ride = awaitingOperatorRide(UUID.randomUUID());
        jdbc.update("UPDATE fidju.rides SET status = 'ACCEPTEE', driver_id = ?, vehicle_id = ?, shift_id = ("
                + "SELECT id FROM fidju.shifts WHERE driver_id = ?), accepted_at = now() WHERE id = ?",
                driver.id(), driver.vehicle(), driver.id(), ride.id());
        RideStatusChanged event = new RideStatusChanged(ride.id(), REVISION_BEFORE + 1, REVISION_BEFORE + 1,
                RideOrigin.APP, RideStatus.DISPATCH_OPERATEUR, RideStatus.ACCEPTEE,
                new RideStatusChanged.Actor(operator, Role.OPERATOR), ride.passenger(), driver.id(),
                driver.vehicle(), null, Instant.now());
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        transaction.executeWithoutResult(status -> {
            publisher.publishEvent(event);
            status.setRollbackOnly();
        });
        awaitProbe(driver, inbox);
        assertThat(inbox.types()).doesNotContain("RIDE_ASSIGNED");

        // Contre-épreuve : la même publication dans une transaction validée est reçue.
        transaction.executeWithoutResult(status -> publisher.publishEvent(event));
        assertThat(inbox.next("RIDE_ASSIGNED").path("data").path("rideId").asText()).isEqualTo(ride.id().toString());
        assertThat(inbox.count("RIDE_ASSIGNED")).isEqualTo(1);
    }

    // ---------------------------------------------------------------- journaux

    @Test
    void theLogsCarryIdentifiersOnly(CapturedOutput output) throws Exception {
        Driver driver = driverOnShift("ZG-AS-8");
        Inbox inbox = subscribed(driver);
        Ride ride = awaitingOperatorRide(UUID.randomUUID());

        assign(ride.id(), UUID.randomUUID(), driver.id()).andExpect(status().isOk());
        JsonNode message = inbox.next("RIDE_ASSIGNED");

        // Ni positions, ni prix, ni contenu de la vue : seuls des identifiants peuvent apparaître.
        String logs = output.getAll();
        assertThat(logs).doesNotContain("\"assignedBy\"").doesNotContain("\"ride\":{");
        assertThat(logs).doesNotContain(message.path("data").path("ride").path("pickup").toString());
        assertThat(logs).doesNotContain(ride.passenger().toString());
    }

    // ---------------------------------------------------------------- client

    private Inbox subscribed(Driver driver) throws Exception {
        CompletableFuture<StompSession> connected = new CompletableFuture<>();
        StompHeaders headers = new StompHeaders();
        headers.add(HttpHeaders.AUTHORIZATION, driver.bearer());
        client.connectAsync("ws://localhost:" + port + "/ws", new WebSocketHttpHeaders(), headers,
                new StompSessionHandlerAdapter() {
                    @Override
                    public void afterConnected(StompSession session, StompHeaders connectedHeaders) {
                        connected.complete(session);
                    }
                });
        StompSession session = connected.get(WAIT.toSeconds(), TimeUnit.SECONDS);
        sessions.add(session);
        Inbox inbox = new Inbox();
        session.subscribe(QUEUE, inbox);
        awaitProbe(driver, inbox);
        return inbox;
    }

    /** Publie un témoin adressé au chauffeur, sur le véhicule de la session, jusqu'à sa réception. */
    private void awaitProbe(Driver driver, Inbox inbox) {
        await().atMost(WAIT).pollInterval(Duration.ofMillis(200)).until(() -> {
            SimpMessageHeaderAccessor headers = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
            headers.setHeader(RealtimeAudience.VEHICLE_HEADER, driver.vehicle().toString());
            headers.setLeaveMutable(true);
            broker.convertAndSendToUser(
                    driver.id().toString(), BROKER_QUEUE, Map.of("type", PROBE), headers.getMessageHeaders());
            return inbox.probeReceived(Duration.ofMillis(100));
        });
        inbox.clear();
    }

    /** Messages reçus sur un abonnement, en JSON. */
    private static final class Inbox implements StompFrameHandler {

        final BlockingQueue<JsonNode> messages = new LinkedBlockingQueue<>();
        /** Types de tous les messages reçus autres que le témoin, jamais consommés ni effacés. */
        final List<String> history = new CopyOnWriteArrayList<>();
        final List<String> leaks = new CopyOnWriteArrayList<>();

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

        List<String> types() {
            return List.copyOf(history);
        }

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
