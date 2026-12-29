package sn.fidju.tracking;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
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
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestMaintenanceDueAlerts;
import sn.fidju.TestTablets;
import sn.fidju.TestTrackingSettings;
import sn.fidju.account.Role;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;
import sn.fidju.driver.DriverLicenseExpiryChanged;
import sn.fidju.fleet.FleetService;
import sn.fidju.shared.CallingTablet;
import sn.fidju.shared.GeoPoint;
import sn.fidju.tracking.AlertRegistry.OpenedSafetyAlert;
import sn.fidju.tracking.AlertRegistry.SafetyAlertOpening;

/**
 * Alertes du back-office sur {@code /topic/alerts} et {@code /topic/alerts/driver-activity}
 * ({@code docs/api/websocket.md}, sections 3.3, 3.8 et 4 ; L1-TRK-02, issue #202 ; L1-DRV-01, issue #779) de bout en bout : vrai serveur sur un port aléatoire, client STOMP sur WebSocket natif, jetons signés localement
 * et contrôles réels de la sécurité, vraie base PostgreSQL avec TimescaleDB et PostGIS (Testcontainers).
 *
 * <p>Couvre : abonnement admis pour {@code OPERATOR}, {@code FLEET_MANAGER}, {@code SUPPORT} et {@code ADMIN}, refusé
 * pour {@code PASSENGER} et {@code DRIVER} ({@code FORBIDDEN} au {@code SUBSCRIBE}) et pour {@code TABLET} (aucune
 * session), destination réservée de la section 3.7 refusée (pas encore servie), {@code /topic/alerts/driver-activity}
 * réservée à {@code FLEET_MANAGER}, où passe seule l'alerte {@code HELD_DRIVER_ACTIONS} à sa création, à sa mise à jour
 * et à sa fermeture ({@code reportHeldDriverActions}) ; {@code ALERT_RAISED} à la
 * création d'une alerte « tablette silencieuse » (détection appelée par le test, la tâche planifiée ne passe pas pendant
 * les tests) et {@code ALERT_UPDATED} à son accusé de réception ({@code acknowledgeAlert}) puis à sa fermeture
 * automatique au retour des positions ({@code submitPositions}), chaque fois égal à la vue de {@code getAlert} ;
 * {@code ALERT_RAISED} et {@code ALERT_UPDATED} de l'alerte « entretien dû » (écouteur asynchrone du module Flotte) ;
 * alerte de permis sur la seule destination du dossier chauffeur ; rien sur {@code /topic/alerts} pour les types
 * réservés ({@code DRIVER_LICENSE_EXPIRING}, {@code OFF_DUTY_MOVEMENT}, {@code OFF_SCHEDULE_SHIFT}), rien pour une
 * création sans effet, un rejeu, ni quand la transaction est annulée ; ni coordonnée, ni nom, ni
 * numéro, ni commentaire dans les journaux en {@code DEBUG} ; rien au registre de publications.
 *
 * <p>« Aucun message » se vérifie par un message témoin publié ensuite sur la destination : le canal du courtier est
 * synchrone et les messages d'un client gardent l'ordre de publication ({@code preservePublishOrder}), donc le premier
 * message reçu après l'action est le témoin si l'action n'a rien publié. Seuls comptent les messages qui concernent les
 * données du test (véhicule, chauffeur) : une alerte d'un autre test resté en base ne fausse rien.
 *
 * <p>Délai de la tablette silencieuse : VALEUR D'ESSAI, pas une valeur décidée (issue #202, question 1). Seuils
 * d'entretien : valeurs d'essai. <strong>Données de test fictives</strong> : coordonnées, noms, numéro et commentaire
 * inventés, reconnaissables.
 */
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {
            "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER
        })
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class AlertsWebSocketIntegrationTests {

    private static final String ALERTS_TOPIC = "/topic/alerts";
    private static final String DRIVER_ACTIVITY_TOPIC = "/topic/alerts/driver-activity";
    private static final String ALERTS = "/api/v1/alerts";
    private static final String HELD_ACTIONS = "/api/v1/tracking/held-driver-actions";
    private static final String POSITIONS = "/api/v1/tracking/positions";
    private static final String ALERT_RAISED = "ALERT_RAISED";
    private static final String ALERT_UPDATED = "ALERT_UPDATED";
    private static final String PROBE = "PROBE";
    private static final String END = "END_OF_TEST";
    private static final Duration WAIT = Duration.ofSeconds(15);
    private static final String UTC_INSTANT = "\\d{4}-\\d{2}-\\d{2}T[0-9:.]+Z";

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-000000004a01");
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-000000004b01");
    private static final UUID DRIVER = UUID.fromString("0190d0a0-0000-7000-8000-000000004c01");
    private static final String DRIVER_PHONE = "+221770004567";
    private static final String FIRST_NAME = "Prénomfictif";
    private static final String LAST_NAME = "Nomfictif";
    private static final String COMMENT = "Commentaire témoin fictif";

    /** Dernière position du service : ses décimales ne doivent apparaître dans aucun journal. */
    private static final double LAT = 12.5671234;
    private static final double LNG = -16.2781234;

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
    private SilentTabletAlerts silentTablets;

    @Autowired
    private PositionService positionService;

    @Autowired
    private AlertService alertService;

    @Autowired
    private AlertRegistry alertRegistry;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private LoggingSystem loggingSystem;

    @Autowired
    private FailingParticipant participant;

    @MockitoSpyBean
    private FleetService fleet;

    private ThreadPoolTaskScheduler clientScheduler;
    private WebSocketStompClient client;
    private final List<Connection> connections = new ArrayList<>();

    private Instant now;
    private UUID shift;

    /** Véhicule en service, tablette associée, dernière position du service reçue il y a dix minutes : silencieux. */
    @BeforeEach
    void aSilentVehicle() {
        emptyTables();
        TestTrackingSettings.set(10, 300);
        now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, fleet_number, model, seat_capacity, odometer_km,"
                + " status, created_at) VALUES (?, 'ZG-RT-ALR', '4', 'Modèle fictif', 3, 1000, 'ACTIVE', now())", V1);
        TestTablets.insert(jdbc, T1, V1);
        TestTablets.ensureRoleTablet(jdbc);
        Timestamp at = Timestamp.from(now.minus(1, ChronoUnit.DAYS));
        jdbc.update("INSERT INTO fidju.users (id, phone_number, first_name, last_name, roles, enabled, created_at,"
                        + " created_by_id, updated_at, updated_by_id)"
                        + " VALUES (?, ?, ?, ?, ARRAY['DRIVER']::varchar(20)[], true, ?, ?, ?, ?)",
                DRIVER, DRIVER_PHONE, FIRST_NAME, LAST_NAME, at, DRIVER, at, DRIVER);
        shift = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                        + " VALUES (?, ?, ?, 'OPEN', ?::timestamptz, 0)",
                shift,
                DRIVER,
                V1,
                now.minusSeconds(3600).toString());
        jdbc.update(
                "INSERT INTO fidju.vehicle_positions (vehicle_id, source, recorded_at, received_at, point, speed_mps,"
                        + " heading_degrees, accuracy_meters, on_duty, shift_id) VALUES (?, 'TABLET', ?::timestamptz,"
                        + " ?::timestamptz, ST_SetSRID(ST_MakePoint(?, ?), 4326)::geography, 1.0, 10.0, 5.0, true, ?)",
                V1,
                now.minusSeconds(605).toString(),
                now.minusSeconds(600).toString(),
                LNG,
                LAT,
                shift);

        clientScheduler = new ThreadPoolTaskScheduler();
        clientScheduler.setPoolSize(2);
        clientScheduler.setThreadNamePrefix("stomp-client-test-");
        clientScheduler.initialize();
        client = new WebSocketStompClient(new StandardWebSocketClient());
        client.setTaskScheduler(clientScheduler);
    }

    @AfterEach
    void closeSessions() {
        DEBUG_LOGGERS.forEach(logger -> loggingSystem.setLogLevel(logger, null));
        allowClosing();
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
        TestMaintenanceDueAlerts.awaitDeliveries(jdbc);
        jdbc.update("DELETE FROM fidju.alerts WHERE vehicle_id = ? OR driver_id = ?", V1, DRIVER);
        jdbc.update("DELETE FROM fidju.driver_documents WHERE driver_id = ?", DRIVER);
        // Une zone de service laissée par une autre classe ferait naître des alertes OUT_OF_ZONE (L1-TRK-03) :
        // ce test n'en suppose aucune.
        jdbc.update("DELETE FROM fidju.zones");
        jdbc.update("DELETE FROM fidju.tracking_idempotent_requests");
        jdbc.update("DELETE FROM fidju.rides WHERE driver_id = ?", DRIVER);
        jdbc.update("DELETE FROM fidju.safety_idempotent_requests WHERE caller_id = ?", DRIVER);
        jdbc.update("DELETE FROM fidju.vehicle_positions WHERE vehicle_id = ?", V1);
        jdbc.update("UPDATE fidju.maintenance_plans SET last_maintenance_record_id = NULL, completed_at = NULL"
                + " WHERE vehicle_id = ?", V1);
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings WHERE vehicle_id = ?", V1);
        jdbc.update("DELETE FROM fidju.maintenance_records WHERE vehicle_id = ?", V1);
        jdbc.update("DELETE FROM fidju.maintenance_plans WHERE vehicle_id = ?", V1);
        jdbc.update("DELETE FROM fidju.cash_handovers WHERE shift_id IN"
                + " (SELECT id FROM fidju.shifts WHERE vehicle_id = ?)", V1);
        jdbc.update("DELETE FROM fidju.shifts WHERE vehicle_id = ?", V1);
        jdbc.update("DELETE FROM fidju.tablets WHERE id = ?", T1);
        jdbc.update("DELETE FROM fidju.vehicles WHERE id = ?", V1);
        jdbc.update("DELETE FROM fidju.users WHERE id = ?", DRIVER);
    }

    // ---------------------------------------------------------------- abonnements (section 4)

    @ParameterizedTest
    @ValueSource(strings = {"OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN"})
    void theBackOfficeRolesSubscribeToAlerts(String role) throws Exception {
        Connection connection = connect(TestTokens.tokenFor(role).bearer());
        StompSession session = connection.session();

        Inbox inbox = new Inbox();
        session.subscribe(ALERTS_TOPIC, inbox);

        awaitSubscribed(inbox);
        assertThat(connection.errors).isEmpty();
        assertThat(session.isConnected()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"PASSENGER", "DRIVER"})
    void theOtherRolesCannotSubscribeToAlerts(String role) throws Exception {
        Connection connection = connect(TestTokens.tokenFor(role).bearer());
        StompSession session = connection.session();

        session.subscribe(ALERTS_TOPIC, new Inbox());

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

    /** Section 3.7 : alertes du dossier chauffeur, {@code FLEET_MANAGER} et {@code ADMIN} seulement. */
    @ParameterizedTest
    @ValueSource(strings = {"OPERATOR", "SUPPORT", "PASSENGER", "DRIVER"})
    void theOtherRolesCannotSubscribeToDriverRecords(String role) throws Exception {
        Connection connection = connect(TestTokens.tokenFor(role).bearer());
        StompSession session = connection.session();

        session.subscribe("/topic/alerts/driver-records", new Inbox());

        assertThat(connection.nextError()).isEqualTo("FORBIDDEN");
        awaitClosed(session);
    }

    @ParameterizedTest
    @ValueSource(strings = {"OPERATOR", "SUPPORT", "ADMIN", "PASSENGER", "DRIVER"})
    void onlyTheFleetManagerSubscribesToDriverActivity(String role) throws Exception {
        Connection connection = connect(TestTokens.tokenFor(role).bearer());
        StompSession session = connection.session();

        session.subscribe(DRIVER_ACTIVITY_TOPIC, new Inbox());

        assertThat(connection.nextError()).isEqualTo("FORBIDDEN");
        awaitClosed(session);
    }

    // ---------------------------------------------------------------- actions gardées (section 3.8)

    /**
     * Signalements du téléphone : création, mise à jour, accusé de réception puis fermeture sur
     * {@code /topic/alerts/driver-activity}, chaque fois égaux à la vue de {@code getAlert} ; rien sur
     * {@code /topic/alerts}, ni pour un signalement qui ne change rien.
     */
    @Test
    void theHeldDriverActionsAlertIsPushedOnDriverActivityOnly() throws Exception {
        Inbox activity = subscribedInbox("FLEET_MANAGER", DRIVER_ACTIVITY_TOPIC);
        Inbox others = subscribedInbox("FLEET_MANAGER");
        int publications = publicationCount();

        reportHeld(now.minusSeconds(50), 2);
        JsonNode raised = alertOf(activity.next(ALERT_RAISED));
        String alertId = raised.get("id").asText();
        assertThat(raised.get("type").asText()).isEqualTo("HELD_DRIVER_ACTIONS");
        assertThat(raised.get("status").asText()).isEqualTo("OPEN");
        assertThat(raised.get("tabletId").asText()).isEqualTo(T1.toString());
        assertThat(raised.get("driver").get("id").asText()).isEqualTo(DRIVER.toString());
        assertThat(raised.get("vehicle").get("id").asText()).isEqualTo(V1.toString());
        assertThat(raised.get("shiftId").asText()).isEqualTo(shift.toString());
        assertThat(raised.get("heldActions").size()).isEqualTo(1);
        for (String absent : List.of("position", "positionRecordedAt", "rideId", "passenger", "raisedBy")) {
            assertThat(raised.path(absent).isNull() || raised.path(absent).isMissingNode()).as(absent).isTrue();
        }
        assertThat(raised).isEqualTo(getAlert("FLEET_MANAGER", alertId));

        // Même contenu sous une nouvelle clé : rien ne change, aucun message.
        reportHeld(now.minusSeconds(40), 2);
        assertNothingElse(activity);

        reportHeld(now.minusSeconds(30), 3);
        JsonNode updated = alertOf(activity.next(ALERT_UPDATED));
        assertThat(updated.get("id").asText()).isEqualTo(alertId);
        assertThat(updated).isEqualTo(getAlert("FLEET_MANAGER", alertId));

        JsonNode response = acknowledge("FLEET_MANAGER", alertId, null);
        assertThat(alertOf(activity.next(ALERT_UPDATED))).isEqualTo(response);

        // Plus rien n'est gardé : fermeture.
        reportHeld(now.minusSeconds(20), 0);
        JsonNode resolved = alertOf(activity.next(ALERT_UPDATED));
        assertThat(resolved.get("status").asText()).isEqualTo("RESOLVED");
        assertThat(resolved).isEqualTo(getAlert("FLEET_MANAGER", alertId));

        assertNothingElse(activity);
        assertNothingElse(others);
        assertThat(publicationCount()).isEqualTo(publications);
    }

    /**
     * Nouvelle suppression sur une alerte accusée : {@code ALERT_UPDATED} de l'ancienne, close, puis
     * {@code ALERT_RAISED} de la nouvelle.
     */
    @Test
    void aNewDeletionReplacesTheAcknowledgedHeldDriverActionsAlert() throws Exception {
        Inbox activity = subscribedInbox("FLEET_MANAGER", DRIVER_ACTIVITY_TOPIC);
        Inbox others = subscribedInbox("FLEET_MANAGER");

        reportHeld(now.minusSeconds(30), 2);
        String firstId = alertOf(activity.next(ALERT_RAISED)).get("id").asText();
        acknowledge("FLEET_MANAGER", firstId, null);
        assertThat(alertOf(activity.next(ALERT_UPDATED)).get("status").asText()).isEqualTo("ACKNOWLEDGED");

        reportHeld(now.minusSeconds(20), 2, 1);

        // next() écarte les autres types : lecture dans l'ordre d'arrivée, témoins d'abonnement exclus.
        List<Frame> frames = new ArrayList<>();
        await().atMost(WAIT).until(() -> {
            Frame frame = activity.frames.poll(100, TimeUnit.MILLISECONDS);
            if (frame != null && concernsThisTest(frame)) {
                frames.add(frame);
            }
            return frames.size() == 2;
        });
        assertThat(JSON.readTree(frames.get(0).body()).get("type").asText()).isEqualTo(ALERT_UPDATED);
        assertThat(JSON.readTree(frames.get(1).body()).get("type").asText()).isEqualTo(ALERT_RAISED);
        JsonNode closed = alertOf(frames.get(0));
        assertThat(closed.get("id").asText()).isEqualTo(firstId);
        assertThat(closed.get("status").asText()).isEqualTo("RESOLVED");
        assertThat(closed).isEqualTo(getAlert("FLEET_MANAGER", firstId));
        JsonNode replacement = alertOf(frames.get(1));
        assertThat(replacement.get("id").asText()).isNotEqualTo(firstId);
        assertThat(replacement.get("status").asText()).isEqualTo("OPEN");
        assertThat(replacement.get("expiredActions").size()).isEqualTo(1);
        assertThat(replacement).isEqualTo(getAlert("FLEET_MANAGER", replacement.get("id").asText()));

        assertNothingElse(activity);
        assertNothingElse(others);
    }

    /**
     * Alerte de sécurité gardée (ADR 0093) sur {@code /topic/alerts} : création, mise à jour, accusé, puis perte d'une
     * alerte accusée ({@code ALERT_RAISED} de la nouvelle avant {@code ALERT_UPDATED} de l'ancienne) et accusé de
     * celle-ci. Jamais de téléphone, de service, de position ni d'autre action.
     */
    @Test
    void theHeldSafetyAlertIsPushedOnTopicAlertsWithoutAnyOtherData() throws Exception {
        Inbox alerts = subscribedInbox("SUPPORT");

        reportHeldSafety(now.minusSeconds(50), 1);
        JsonNode raised = alertOf(alerts.next(ALERT_RAISED));
        String alertId = raised.get("id").asText();
        assertThat(raised.get("type").asText()).isEqualTo("HELD_SAFETY_ALERT");
        assertThat(raised.get("driver").get("id").asText()).isEqualTo(DRIVER.toString());
        assertThat(raised.get("vehicle").get("id").asText()).isEqualTo(V1.toString());
        assertThat(raised.get("heldActions").toString()).isEqualTo("[{\"type\":\"SAFETY_ALERT\",\"count\":1}]");
        for (String absent : List.of("tabletId", "shiftId", "rideId", "position", "positionRecordedAt", "passenger",
                "raisedBy", "expiredActions", "escalatedBySmsAt", "heldSafetyOutcome", "safetyAlertId")) {
            assertThat(raised.path(absent).isNull() || raised.path(absent).isMissingNode()).as(absent).isTrue();
        }
        assertThat(raised.toString()).doesNotContain(T1.toString(), shift.toString(), "SHIFT_CLOSE");
        assertThat(raised).isEqualTo(getAlert("SUPPORT", alertId));

        // Même alerte gardée : aucun message, même si les autres actions changent.
        reportHeldSafety(now.minusSeconds(40), 1);
        assertNothingElse(alerts);

        reportHeldSafety(now.minusSeconds(30), 2);
        assertThat(alertOf(alerts.next(ALERT_UPDATED))).isEqualTo(getAlert("SUPPORT", alertId));

        JsonNode response = acknowledge("OPERATOR", alertId, null);
        assertThat(alertOf(alerts.next(ALERT_UPDATED))).isEqualTo(response);

        reportHeldSafety(now.minusSeconds(20), 0);
        List<Frame> frames = new ArrayList<>();
        await().atMost(WAIT).until(() -> {
            Frame frame = alerts.frames.poll(100, TimeUnit.MILLISECONDS);
            if (frame != null && concernsThisTest(frame)) {
                frames.add(frame);
            }
            return frames.size() == 2;
        });
        assertThat(JSON.readTree(frames.get(0).body()).get("type").asText()).isEqualTo(ALERT_RAISED);
        assertThat(JSON.readTree(frames.get(1).body()).get("type").asText()).isEqualTo(ALERT_UPDATED);
        JsonNode replacement = alertOf(frames.get(0));
        assertThat(replacement.get("status").asText()).isEqualTo("OPEN");
        assertThat(replacement.get("heldSafetyOutcome").asText()).isEqualTo("NO_LONGER_HELD");
        assertThat(replacement).isEqualTo(getAlert("SUPPORT", replacement.get("id").asText()));
        JsonNode closed = alertOf(frames.get(1));
        assertThat(closed.get("id").asText()).isEqualTo(alertId);
        assertThat(closed.get("status").asText()).isEqualTo("RESOLVED");
        assertThat(closed).isEqualTo(getAlert("SUPPORT", alertId));

        JsonNode acknowledged = acknowledge("OPERATOR", replacement.get("id").asText(), null);
        assertThat(acknowledged.get("status").asText()).isEqualTo("RESOLVED");
        assertThat(alertOf(alerts.next(ALERT_UPDATED))).isEqualTo(acknowledged);
        assertNothingElse(alerts);
    }

    // ---------------------------------------------------------------- tablette silencieuse

    /**
     * Cycle complet, vu par un abonné {@code SUPPORT} : création, accusé de réception, fermeture au retour des
     * positions ; un message à chaque étape, égal à la vue de {@code getAlert}, et rien d'autre.
     */
    @Test
    void aSilentTabletIsRaisedThenUpdatedOnAcknowledgementAndOnTheReturnOfPositions() throws Exception {
        Inbox inbox = subscribedInbox("SUPPORT");
        int publications = publicationCount();

        assertThat(silentTablets.detect()).isGreaterThanOrEqualTo(1);

        Frame raised = inbox.next(ALERT_RAISED);
        JsonNode message = JSON.readTree(raised.body());
        assertThat(UUID.fromString(message.get("messageId").asText()).version()).isEqualTo(7);
        assertThat(message.get("sentAt").asText()).matches(UTC_INSTANT);
        JsonNode alert = message.get("data").get("alert");
        String alertId = alert.get("id").asText();
        assertThat(alert.get("type").asText()).isEqualTo("TABLET_SILENT");
        assertThat(alert.get("status").asText()).isEqualTo("OPEN");
        assertThat(alert.get("vehicle").get("id").asText()).isEqualTo(V1.toString());
        assertThat(alert.get("driver").get("id").asText()).isEqualTo(DRIVER.toString());
        assertThat(alert.get("shiftId").asText()).isEqualTo(shift.toString());
        assertThat(alert.get("position").get("lat").asDouble()).isEqualTo(LAT);
        assertThat(alert.get("position").get("lng").asDouble()).isEqualTo(LNG);
        assertThat(message.get("data").size()).as("data ne porte que l'alerte").isEqualTo(1);
        // Exactement la vue de getAlert, pour l'abonné SUPPORT comme pour les autres rôles de lecture.
        assertThat(alert).isEqualTo(getAlert("SUPPORT", alertId)).isEqualTo(getAlert("ADMIN", alertId));
        assertThat(alertsOf(listAlerts("OPERATOR"), alertId)).containsExactly(alert);

        // Seconde détection : l'alerte existe déjà, aucune création, aucun message.
        silentTablets.detect();
        assertNothingElse(inbox);

        // Accusé de réception (avec clé d'idempotence) : ALERT_UPDATED égal à la réponse et à getAlert.
        UUID key = UUID.randomUUID();
        JsonNode response = acknowledge("OPERATOR", alertId, key);
        JsonNode acknowledged = alertOf(inbox.next(ALERT_UPDATED));
        assertThat(acknowledged.get("status").asText()).isEqualTo("ACKNOWLEDGED");
        assertThat(acknowledged.get("acknowledgementComment").asText()).isEqualTo(COMMENT);
        assertThat(acknowledged).isEqualTo(response).isEqualTo(getAlert("SUPPORT", alertId));
        // Rejeu de la même requête : réponse mémorisée, aucun nouveau message.
        acknowledge("OPERATOR", alertId, key);
        assertNothingElse(inbox);

        // Retour des positions : fermeture automatique, ALERT_UPDATED égal à getAlert.
        submit(now.minusSeconds(1)).andExpect(status().isOk());
        JsonNode resolved = alertOf(inbox.next(ALERT_UPDATED));
        assertThat(resolved.get("id").asText()).isEqualTo(alertId);
        assertThat(resolved.get("status").asText()).isEqualTo("RESOLVED");
        assertThat(resolved.get("resolvedAt").asText()).matches(UTC_INSTANT);
        assertThat(resolved).isEqualTo(getAlert("SUPPORT", alertId));
        // Un nouveau lot ne ferme plus rien : aucun message.
        submit(now).andExpect(status().isOk());
        assertNothingElse(inbox);

        // Aucune alerte n'entre au registre de publications des événements.
        assertThat(publicationCount()).isEqualTo(publications);
    }

    /**
     * Alerte de sécurité ouverte par l'API publique {@link AlertRegistry} (appelée par le module Sécurité) :
     * {@code ALERT_RAISED} après validation, égal à {@code getAlert}, sans nom de famille ni numéro ; puis
     * {@code ALERT_UPDATED} à l'accusé de réception.
     */
    @Test
    void aSafetyAlertIsRaisedThenUpdatedOnAcknowledgement() throws Exception {
        Inbox inbox = subscribedInbox("OPERATOR");
        UUID ride = UUID.randomUUID();

        OpenedSafetyAlert opened = new TransactionTemplate(transactionManager).execute(status -> alertRegistry.openSafetyAlert(
                new SafetyAlertOpening(ride, V1, DRIVER, shift, null, DRIVER, Role.DRIVER, new GeoPoint(LAT, LNG))));

        Frame raised = inbox.next(ALERT_RAISED);
        JsonNode alert = alertOf(raised);
        String alertId = opened.id().toString();
        assertThat(alert.get("id").asText()).isEqualTo(alertId);
        assertThat(alert.get("type").asText()).isEqualTo("SAFETY");
        assertThat(alert.get("status").asText()).isEqualTo("OPEN");
        assertThat(alert.get("rideId").asText()).isEqualTo(ride.toString());
        assertThat(alert.get("raisedBy").get("role").asText()).isEqualTo("DRIVER");
        assertThat(raised.body()).doesNotContain(DRIVER_PHONE);
        // Vue du back-office (DriverSummary.lastName lui est réservé) : celle de getAlert ; la réponse à l'auteur, elle, l'omet.
        assertThat(alert).isEqualTo(getAlert("SUPPORT", alertId));
        assertThat(opened.alert().get("driver").get("lastName").isNull()).isTrue();

        JsonNode response = acknowledge("OPERATOR", alertId, null);
        JsonNode updated = alertOf(inbox.next(ALERT_UPDATED));
        assertThat(updated.get("status").asText()).isEqualTo("ACKNOWLEDGED");
        assertThat(updated).isEqualTo(response).isEqualTo(getAlert("ADMIN", alertId));
        assertNothingElse(inbox);
    }

    /** Détection, accusé de réception et fermeture annulés : ni écriture, ni message. */
    @Test
    void nothingIsPushedWhenTheTransactionIsRolledBack() throws Exception {
        Inbox inbox = subscribedInbox("OPERATOR");
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        // Détection annulée : la transaction de la détection rejoint celle du test.
        transaction.executeWithoutResult(status -> {
            assertThat(silentTablets.detect()).isGreaterThanOrEqualTo(1);
            status.setRollbackOnly();
        });
        assertThat(alertCount()).isZero();
        assertNothingElse(inbox);

        silentTablets.detect();
        String alertId = alertOf(inbox.next(ALERT_RAISED)).get("id").asText();

        // Accusé de réception annulé.
        transaction.executeWithoutResult(status -> {
            Alert alert = alertService.acknowledge(
                    new AlertReader(UUID.randomUUID(), Set.of(Role.OPERATOR)),
                    UUID.fromString(alertId),
                    AlertAcknowledgement.of(COMMENT));
            assertThat(alert.status()).isEqualTo(AlertStatus.ACKNOWLEDGED);
            status.setRollbackOnly();
        });
        assertThat(alertStatus(alertId)).isEqualTo("OPEN");
        assertNothingElse(inbox);

        // Lot de positions annulé : l'alerte reste ouverte.
        CallingTablet tablet = new CallingTablet(T1, V1, TestTablets.ASSOCIATED_AT);
        PositionBatch batch = new PositionBatch(shift, List.of(new SubmittedPoint(
                0, now.minusSeconds(1), LAT, LNG, PositionSource.TABLET, 6.4, 182.0, 8.0)));
        transaction.executeWithoutResult(status -> {
            assertThat(positionService.submitAsDriver(DRIVER, tablet, batch).acceptedCount()).isEqualTo(1);
            status.setRollbackOnly();
        });
        assertThat(alertStatus(alertId)).isEqualTo("OPEN");
        assertNothingElse(inbox);
    }

    // ---------------------------------------------------------------- entretien dû

    /**
     * Plan périodique entretenu alors que l'échéance suivante est déjà dans le préavis : {@code ALERT_RAISED} à
     * l'ouverture, puis {@code ALERT_UPDATED} de l'ancienne alerte (close) et {@code ALERT_RAISED} de la nouvelle, avec
     * la nature de l'entretien, comme {@code getAlert}.
     */
    @Test
    void aMaintenanceDueAlertIsRaisedThenReplacedWithTheViewOfGetAlert() throws Exception {
        Inbox inbox = subscribedInbox("ADMIN");
        String plan = createPlan("Graissage", 5_000, 500, 300L);

        recordReading(4_600);
        JsonNode first = alertOf(inbox.next(ALERT_RAISED));
        assertThat(first.get("type").asText()).isEqualTo("MAINTENANCE_DUE");
        assertThat(first.get("maintenancePlanId").asText()).isEqualTo(plan);
        assertThat(first.get("maintenancePlanLabel").asText()).isEqualTo("Graissage");
        assertThat(first.get("dueOdometerKm").asLong()).isEqualTo(5_000L);
        assertThat(first).isEqualTo(getAlert("OPERATOR", first.get("id").asText()));

        // Échéance suivante : 4 800 + 300 = 5 100 km, déjà dans le préavis de 500 km.
        recordMaintenance(plan, 4_800);
        JsonNode closed = alertOf(inbox.next(ALERT_UPDATED));
        assertThat(closed.get("id")).isEqualTo(first.get("id"));
        assertThat(closed.get("status").asText()).isEqualTo("RESOLVED");
        assertThat(closed).isEqualTo(getAlert("OPERATOR", first.get("id").asText()));
        JsonNode second = alertOf(inbox.next(ALERT_RAISED));
        assertThat(second.get("id")).isNotEqualTo(first.get("id"));
        assertThat(second.get("dueOdometerKm").asLong()).isEqualTo(5_100L);
        assertThat(second).isEqualTo(getAlert("SUPPORT", second.get("id").asText()));
        // Une fermeture et une ouverture, rien d'autre.
        assertNothingElse(inbox);
    }

    // ---------------------------------------------------------------- dossier chauffeur (section 3.7)

    /**
     * Permis expiré, préavis jamais saisi : {@code ALERT_RAISED} sur la seule destination du dossier chauffeur, égal à la
     * vue de {@code getAlert}, avec le chauffeur, la pièce et la date d'expiration, sans véhicule, position ni course.
     */
    @Test
    void theExpiredLicenseAlertIsPushedToTheManagerAndTheAdminOnly() throws Exception {
        Inbox others = subscribedInbox("OPERATOR");
        List<Inbox> records = new ArrayList<>();
        for (String role : List.of("FLEET_MANAGER", "ADMIN")) {
            Inbox inbox = new Inbox();
            connect(TestTokens.tokenFor(role).bearer()).session().subscribe("/topic/alerts/driver-records", inbox);
            awaitSubscribed(inbox);
            records.add(inbox);
        }
        UUID document = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.driver_documents (id, driver_id, type, status, expires_on, content_type,"
                        + " size_bytes, uploaded_by_user_id, uploaded_by_role, uploaded_at) VALUES (?, ?,"
                        + " 'DRIVING_LICENSE', 'CURRENT', DATE '2020-01-31', 'application/pdf', 1, ?, 'ADMIN', now())",
                document,
                DRIVER,
                DRIVER);

        new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                events.publishEvent(new DriverLicenseExpiryChanged(DRIVER, document, true, now)));

        for (Inbox inbox : records) {
            JsonNode alert = alertOf(inbox.next(ALERT_RAISED));
            assertThat(alert.get("type").asText()).isEqualTo("DRIVER_LICENSE_EXPIRING");
            assertThat(alert.get("driver").get("id").asText()).isEqualTo(DRIVER.toString());
            assertThat(alert.get("driverDocumentId").asText()).isEqualTo(document.toString());
            assertThat(alert.get("dueDate").asText()).isEqualTo("2020-01-31");
            assertThat(alert.path("vehicle").isNull() || alert.path("vehicle").isMissingNode()).isTrue();
            assertThat(alert.path("position").isNull() || alert.path("position").isMissingNode()).isTrue();
            assertThat(alert).isEqualTo(getAlert("FLEET_MANAGER", alert.get("id").asText()));
        }
        assertNothingElse(others);
        jdbc.update("DELETE FROM fidju.driver_documents WHERE driver_id = ?", DRIVER);
    }

    // ---------------------------------------------------------------- types réservés (sections 3.7 et 3.8)

    /**
     * Alertes réservées à certains rôles, accusées par le gestionnaire de flotte, qui les voit par REST : jamais
     * publiées sur {@code /topic/alerts}, ni pour un abonné {@code FLEET_MANAGER}, ni pour un abonné {@code SUPPORT}.
     */
    @Test
    void theRestrictedAlertsAreNeverPushedOnTopicAlerts() throws Exception {
        Inbox manager = subscribedInbox("FLEET_MANAGER");
        Inbox support = subscribedInbox("SUPPORT");
        List<String> restricted = new ArrayList<>();
        for (String type : List.of("DRIVER_LICENSE_EXPIRING", "OFF_DUTY_MOVEMENT", "OFF_SCHEDULE_SHIFT")) {
            UUID id = UUID.randomUUID();
            boolean withVehicle = !"DRIVER_LICENSE_EXPIRING".equals(type);
            boolean withPosition = "OFF_DUTY_MOVEMENT".equals(type);
            jdbc.update(
                    "INSERT INTO fidju.alerts (id, type, status, vehicle_id, driver_id, position,"
                            + " position_recorded_at, created_at, driver_document_id, due_date) VALUES (?, ?, 'OPEN',"
                            + " ?, ?, ST_SetSRID(ST_MakePoint(?, ?), 4326)::geography, ?::timestamptz,"
                            + " ?::timestamptz, ?::uuid, ?::date)",
                    id,
                    type,
                    withVehicle ? V1 : null,
                    DRIVER,
                    withPosition ? LNG : null,
                    withPosition ? LAT : null,
                    withPosition ? now.minusSeconds(120).toString() : null,
                    now.minusSeconds(60).toString(),
                    withVehicle ? null : UUID.randomUUID().toString(),
                    withVehicle ? null : "2026-12-01");
            restricted.add(id.toString());
        }

        for (String id : restricted) {
            assertThat(acknowledge("FLEET_MANAGER", id, null).get("status").asText()).isEqualTo("ACKNOWLEDGED");
        }

        assertNothingElse(manager);
        assertNothingElse(support);
    }

    // ---------------------------------------------------------------- journaux

    /**
     * Journaux en {@code DEBUG} pendant la création, l'accusé de réception (avec commentaire) et la fermeture d'une
     * alerte, et leur diffusion : ni coordonnée, ni nom, ni numéro, ni commentaire n'y apparaît.
     */
    @Test
    void noCoordinateNorPersonalDataIsLoggedWhileAlertsArePushed(CapturedOutput output) throws Exception {
        DEBUG_LOGGERS.forEach(logger -> loggingSystem.setLogLevel(logger, LogLevel.DEBUG));
        Inbox inbox = subscribedInbox("OPERATOR");

        silentTablets.detect();
        Frame raised = inbox.next(ALERT_RAISED);
        String alertId = alertOf(raised).get("id").asText();
        acknowledge("OPERATOR", alertId, UUID.randomUUID());
        Frame acknowledged = inbox.next(ALERT_UPDATED);
        submit(now.minusSeconds(1)).andExpect(status().isOk());
        inbox.next(ALERT_UPDATED);

        // Les messages portent bien les valeurs témoins : leur absence des journaux n'est pas due à leur absence.
        assertThat(raised.body()).contains(String.valueOf(LAT)).contains(FIRST_NAME).contains(LAST_NAME);
        assertThat(acknowledged.body()).contains(COMMENT);
        assertThat(output.getAll())
                .doesNotContain(String.valueOf(LAT))
                .doesNotContain(String.valueOf(LNG).substring(1))
                .doesNotContain(FIRST_NAME)
                .doesNotContain(LAST_NAME)
                .doesNotContain(DRIVER_PHONE.substring(4))
                .doesNotContain(COMMENT);
    }

    // ---------------------------------------------------------------- outils

    /**
     * Publie un témoin sur la destination et vérifie que le prochain message reçu qui concerne les données du test est
     * ce témoin : rien n'a été publié pour elles entre-temps.
     */
    private void assertNothingElse(Inbox inbox) throws Exception {
        String marker = UUID.randomUUID().toString();
        broker.convertAndSend(inbox.destination, Map.of("type", END, "marker", marker));
        long deadline = System.nanoTime() + WAIT.toNanos();
        while (System.nanoTime() < deadline) {
            Frame frame = inbox.frames.poll(200, TimeUnit.MILLISECONDS);
            if (frame == null) {
                continue;
            }
            if (frame.body().contains(marker)) {
                return;
            }
            assertThat(concernsThisTest(frame)).as("message inattendu : %s", frame.body()).isFalse();
        }
        throw new AssertionError("Témoin non reçu.");
    }

    /** Message qui porte le véhicule ou le chauffeur du test (les témoins d'abonnement n'en portent pas). */
    private static boolean concernsThisTest(Frame frame) {
        return frame.body().contains(V1.toString()) || frame.body().contains(DRIVER.toString());
    }

    private static JsonNode alertOf(Frame frame) throws Exception {
        return JSON.readTree(frame.body()).get("data").get("alert");
    }

    private JsonNode getAlert(String role, String alertId) throws Exception {
        return JSON.readTree(as(role, get(ALERTS + "/" + alertId))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    private JsonNode listAlerts(String role) throws Exception {
        return JSON.readTree(as(role, get(ALERTS).param("vehicleId", V1.toString()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    private static List<JsonNode> alertsOf(JsonNode page, String alertId) {
        List<JsonNode> found = new ArrayList<>();
        page.get("items").forEach(item -> {
            if (alertId.equals(item.get("id").asText())) {
                found.add(item);
            }
        });
        return found;
    }

    private String alertStatus(String alertId) {
        return jdbc.queryForObject("SELECT status FROM fidju.alerts WHERE id = ?", String.class,
                UUID.fromString(alertId));
    }

    private int alertCount() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.alerts WHERE vehicle_id = ?", Integer.class, V1);
    }

    /** {@code acknowledgeAlert} avec le commentaire témoin ; {@code key} facultative ; rend l'alerte de la réponse. */
    private JsonNode acknowledge(String role, String alertId, UUID key) throws Exception {
        MockHttpServletRequestBuilder request = post(ALERTS + "/" + alertId + "/acknowledge")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"comment\":\"" + COMMENT + "\"}");
        if (key != null) {
            request.header("Idempotency-Key", key.toString());
        }
        return JSON.readTree(as(role, request)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    /** Un point du chauffeur, sous son service, depuis la tablette de V1, avec une nouvelle clé d'idempotence. */
    private ResultActions submit(Instant recordedAt) throws Exception {
        String point = "{\"recordedAt\":\"" + recordedAt + "\",\"point\":{\"lat\":" + LAT + ",\"lng\":" + LNG + "},"
                + "\"source\":\"TABLET\",\"speedMetersPerSecond\":6.4,\"headingDegrees\":182.0,\"accuracyMeters\":8.0}";
        return mvc.perform(post(POSITIONS)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.driverOn(T1).subject(DRIVER.toString()).bearer())
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"shiftId\":\"" + shift + "\",\"points\":[" + point + "]}"));
    }

    private String createPlan(String label, long dueOdometerKm, int noticeKm, long intervalKm) throws Exception {
        String body = "{\"vehicleId\":\"" + V1 + "\",\"label\":\"" + label + "\",\"dueOdometerKm\":" + dueOdometerKm
                + ",\"noticeKm\":" + noticeKm + ",\"intervalKm\":" + intervalKm + "}";
        String id = JSON.readTree(as("FLEET_MANAGER", post("/api/v1/maintenance-plans")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                        .andExpect(status().isCreated())
                        .andReturn().getResponse().getContentAsString())
                .get("id").asText();
        TestMaintenanceDueAlerts.awaitDeliveries(jdbc);
        return id;
    }

    private void recordReading(long odometerKm) throws Exception {
        as("FLEET_MANAGER", post("/api/v1/vehicles/" + V1 + "/odometer-readings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"odometerKm\":" + odometerKm + "}"))
                .andExpect(status().isCreated());
        TestMaintenanceDueAlerts.awaitDeliveries(jdbc);
    }

    private void recordMaintenance(String plan, long odometerKm) throws Exception {
        String performedAt = Instant.now().truncatedTo(ChronoUnit.MILLIS).toString();
        as("FLEET_MANAGER", post("/api/v1/maintenance-records")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"vehicleId\":\"" + V1 + "\",\"maintenancePlanId\":\"" + plan
                                + "\",\"performedAt\":\"" + performedAt + "\",\"odometerKm\":" + odometerKm
                                + ",\"description\":\"Entretien réalisé\"}"))
                .andExpect(status().isCreated());
        TestMaintenanceDueAlerts.awaitDeliveries(jdbc);
    }

    /**
     * Requête sous le rôle, avec un {@code sub} fixe par rôle : un rejeu sous la même {@code Idempotency-Key} vient du
     * même appelant.
     */
    private ResultActions as(String role, MockHttpServletRequestBuilder request) throws Exception {
        String subject = UUID.nameUUIDFromBytes(("alerts-ws-" + role).getBytes(UTF_8)).toString();
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).subject(subject).bearer()));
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

    /**
     * Alerte réelle arrivée (ADR 0093) : {@code ALERT_RAISED} de l'alerte {@code SAFETY} avant l'{@code ALERT_UPDATED}
     * qui ferme l'alerte gardée ; au rejeu, seulement l'{@code ALERT_UPDATED} ; rien pour un rejeu sans alerte gardée.
     */
    @Test
    void theRealSafetyAlertIsRaisedBeforeTheHeldOneIsClosed() throws Exception {
        Inbox alerts = subscribedInbox("OPERATOR");
        UUID ride = activeRide();

        reportHeldSafety(now.minusSeconds(50), 1);
        String heldId = alertOf(alerts.next(ALERT_RAISED)).get("id").asText();

        UUID key = UUID.randomUUID();
        String safetyId = triggerSafety(key, ride);
        Frame first = nextOfThisTest(alerts);
        Frame second = nextOfThisTest(alerts);
        assertThat(JSON.readTree(first.body()).get("type").asText()).isEqualTo(ALERT_RAISED);
        assertThat(alertOf(first).get("id").asText()).isEqualTo(safetyId);
        assertThat(JSON.readTree(second.body()).get("type").asText()).isEqualTo(ALERT_UPDATED);
        JsonNode closed = alertOf(second);
        assertThat(closed.get("id").asText()).isEqualTo(heldId);
        assertThat(closed.get("status").asText()).isEqualTo("RESOLVED");
        assertThat(closed.get("heldSafetyOutcome").asText()).isEqualTo("SAFETY_ALERT_RECEIVED");
        assertThat(closed.get("safetyAlertId").asText()).isEqualTo(safetyId);
        assertThat(closed).isEqualTo(getAlert("OPERATOR", heldId));

        assertThat(triggerSafety(key, ride)).isEqualTo(safetyId);
        assertNothingElse(alerts);

        reportHeldSafety(now.minusSeconds(40), 1);
        String secondHeld = alertOf(alerts.next(ALERT_RAISED)).get("id").asText();
        assertThat(triggerSafety(key, ride)).isEqualTo(safetyId);
        Frame replayed = nextOfThisTest(alerts);
        assertThat(JSON.readTree(replayed.body()).get("type").asText()).isEqualTo(ALERT_UPDATED);
        assertThat(alertOf(replayed).get("id").asText()).isEqualTo(secondHeld);
        assertThat(alertOf(replayed).get("safetyAlertId").asText()).isEqualTo(safetyId);
        assertNothingElse(alerts);

        // L'action retirée du téléphone ne fait naître ni NO_LONGER_HELD ni message.
        reportHeldSafety(now.minusSeconds(30), 0);
        assertNothingElse(alerts);
    }

    /**
     * La fermeture échoue en base : l'alerte {@code SAFETY} est créée quand même, l'alerte gardée reste ouverte et
     * aucun {@code ALERT_UPDATED} ne part ; de même au rejeu. Une fois la cause levée, le rejeu la ferme.
     */
    @Test
    void aFailedClosingNeverPreventsTheSafetyAlertNorPublishesAnything(CapturedOutput output) throws Exception {
        Inbox alerts = subscribedInbox("OPERATOR");
        UUID ride = activeRide();
        reportHeldSafety(now.minusSeconds(50), 1);
        String heldId = alertOf(alerts.next(ALERT_RAISED)).get("id").asText();
        failClosing();

        UUID key = UUID.randomUUID();
        String safetyId = triggerSafety(key, ride);

        assertThat(alertOf(alerts.next(ALERT_RAISED)).get("id").asText()).isEqualTo(safetyId);
        assertThat(getAlert("OPERATOR", safetyId).get("status").asText()).isEqualTo("OPEN");
        assertThat(triggerSafety(key, ride)).isEqualTo(safetyId);
        assertNothingElse(alerts);
        JsonNode held = getAlert("OPERATOR", heldId);
        assertThat(held.get("status").asText()).isEqualTo("OPEN");
        assertThat(held.path("heldSafetyOutcome").isNull() || held.path("heldSafetyOutcome").isMissingNode()).isTrue();
        assertThat(output.getAll())
                .contains("Alerte gardée non fermée après l'alerte " + safetyId)
                .doesNotContain("+22177", DRIVER_PHONE, FIRST_NAME, LAST_NAME);

        allowClosing();
        assertThat(triggerSafety(key, ride)).isEqualTo(safetyId);
        assertThat(alertOf(alerts.next(ALERT_UPDATED)).get("id").asText()).isEqualTo(heldId);
    }

    /**
     * La vue de l'alerte gardée échoue à travers un service {@code @Transactional}, qui marque à annuler la transaction
     * où il participe : la publication étant faite après la validation, l'alerte {@code SAFETY} est créée et l'alerte
     * gardée fermée, sans {@code ALERT_UPDATED}.
     */
    @Test
    void aFailedViewOfTheClosedAlertLosesNeitherTheSafetyAlertNorTheClosing(CapturedOutput output) throws Exception {
        Inbox alerts = subscribedInbox("OPERATOR");
        UUID ride = activeRide();
        reportHeldSafety(now.minusSeconds(50), 1);
        String heldId = alertOf(alerts.next(ALERT_RAISED)).get("id").asText();
        AtomicInteger failures = new AtomicInteger();
        // La lecture du véhicule n'échoue que pour la vue construite une fois l'alerte gardée fermée.
        doAnswer(invocation -> {
                    String status = jdbc.queryForObject(
                            "SELECT status FROM fidju.alerts WHERE id = ?::uuid", String.class, heldId);
                    if ("RESOLVED".equals(status)) {
                        failures.incrementAndGet();
                        participant.fail();
                    }
                    return invocation.callRealMethod();
                })
                .when(fleet)
                .findVehicle(V1);

        String safetyId = triggerSafety(UUID.randomUUID(), ride);

        assertThat(failures).hasValue(1);
        assertThat(alertOf(alerts.next(ALERT_RAISED)).get("id").asText()).isEqualTo(safetyId);
        assertNothingElse(alerts);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.alerts WHERE id = ?::uuid AND type = 'SAFETY'",
                        Integer.class, safetyId))
                .isEqualTo(1);
        assertThat(jdbc.queryForMap(
                        "SELECT status, held_safety_outcome, safety_alert_id::text AS safety FROM fidju.alerts"
                                + " WHERE id = ?::uuid",
                        heldId))
                .containsEntry("status", "RESOLVED")
                .containsEntry("held_safety_outcome", "SAFETY_ALERT_RECEIVED")
                .containsEntry("safety", safetyId);
        assertThat(output.getAll())
                .contains("Alerte " + heldId + " (alerte de sécurité gardée) fermée mais non publiée")
                .doesNotContain("+22177", DRIVER_PHONE, FIRST_NAME, LAST_NAME);
    }

    /** Service participant à la transaction en cours, qui échoue. */
    static class FailingParticipant {

        @Transactional
        public void fail() {
            throw new IllegalStateException("Échec provoqué.");
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FailingParticipantConfiguration {

        @Bean
        FailingParticipant failingParticipant() {
            return new FailingParticipant();
        }
    }

    /** Erreur de la base à la fermeture seule : la transaction PostgreSQL est à annuler au point de sauvegarde. */
    private static void failClosing() {
        JdbcTemplate owner = TestDatabase.owner();
        owner.execute("CREATE OR REPLACE FUNCTION fidju.test_fail_held_closing() RETURNS trigger LANGUAGE plpgsql"
                + " AS 'BEGIN RAISE EXCEPTION ''echec provoque''; END'");
        owner.execute("CREATE TRIGGER test_fail_held_closing BEFORE UPDATE OF safety_alert_id ON fidju.alerts"
                + " FOR EACH ROW EXECUTE FUNCTION fidju.test_fail_held_closing()");
    }

    private static void allowClosing() {
        JdbcTemplate owner = TestDatabase.owner();
        owner.execute("DROP TRIGGER IF EXISTS test_fail_held_closing ON fidju.alerts");
        owner.execute("DROP FUNCTION IF EXISTS fidju.test_fail_held_closing()");
    }

    private static Frame nextOfThisTest(Inbox inbox) throws Exception {
        long deadline = System.nanoTime() + WAIT.toNanos();
        while (System.nanoTime() < deadline) {
            Frame frame = inbox.frames.poll(100, TimeUnit.MILLISECONDS);
            if (frame != null && concernsThisTest(frame)) {
                return frame;
            }
        }
        throw new AssertionError("Message attendu non reçu.");
    }

    /** Course en cours du chauffeur sur V1. */
    private UUID activeRide() {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update("INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, customer_phone, customer_name, customer_language, price_estimate_id,"
                        + " created_at, started_at) VALUES (?, 'OPERATEUR', 'EN_COURSE', 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH',"
                        + " '+221700000007', 'Client Fictif', 'fr', ?, now(), now())",
                id, DRIVER, V1, shift, fare, UUID.randomUUID());
        return id;
    }

    private String triggerSafety(UUID key, UUID ride) throws Exception {
        String response = mvc.perform(post("/api/v1/safety/alerts")
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.driverOn(T1).subject(DRIVER.toString()).bearer())
                        .header("Idempotency-Key", key.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rideId\":\"" + ride + "\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JSON.readTree(response).get("id").asText();
    }

    /** Signalement du téléphone de V1 : {@code held} actions gardées pour le chauffeur, plus aucune si zéro. */
    private void reportHeld(Instant reportedAt, int held) throws Exception {
        reportHeld(reportedAt, held, 0);
    }

    /** Idem, avec {@code expiredTotal} actions supprimées au total ; des actions gardées sont alors requises. */
    private void reportHeld(Instant reportedAt, int held, int expiredTotal) throws Exception {
        String expired = expiredTotal == 0 ? "" : "{\"type\":\"SHIFT_CLOSE\",\"count\":" + expiredTotal + "}";
        String drivers = held == 0 ? "" : "{\"driverId\":\"" + DRIVER + "\",\"shiftId\":\"" + shift
                + "\",\"heldActions\":[{\"type\":\"SHIFT_CLOSE\",\"count\":" + held + "}],\"oldestHeldAt\":\""
                + now.minusSeconds(900) + "\",\"expiredActionTotals\":[" + expired + "]}";
        String body = "{\"reportedAt\":\"" + reportedAt + "\",\"countersStartedAt\":\""
                + now.minus(1, ChronoUnit.DAYS) + "\",\"drivers\":[" + drivers + "]}";
        mvc.perform(put(HELD_ACTIONS)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.tabletAccount(T1).subject(UUID.randomUUID().toString()).bearer())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isNoContent());
    }

    /**
     * Signalement du téléphone de V1 : {@code safety} alertes de sécurité gardées pour le chauffeur, et une fermeture
     * de service, toujours gardée.
     */
    private void reportHeldSafety(Instant reportedAt, int safety) throws Exception {
        String held = "{\"type\":\"SHIFT_CLOSE\",\"count\":1}"
                + (safety == 0 ? "" : ",{\"type\":\"SAFETY_ALERT\",\"count\":" + safety + "}");
        String body = "{\"reportedAt\":\"" + reportedAt + "\",\"countersStartedAt\":\""
                + now.minus(1, ChronoUnit.DAYS) + "\",\"drivers\":[{\"driverId\":\"" + DRIVER + "\",\"shiftId\":\""
                + shift + "\",\"heldActions\":[" + held + "],\"oldestHeldAt\":\"" + now.minusSeconds(900) + "\""
                + (safety == 0 ? "" : ",\"oldestHeldSafetyAlertAt\":\"" + now.minusSeconds(600) + "\"")
                + ",\"expiredActionTotals\":[]}]}";
        mvc.perform(put(HELD_ACTIONS)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.tabletAccount(T1).subject(UUID.randomUUID().toString()).bearer())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isNoContent());
    }

    /** Session du rôle abonnée à {@code /topic/alerts}, abonnement effectif au courtier. */
    private Inbox subscribedInbox(String role) throws Exception {
        return subscribedInbox(role, ALERTS_TOPIC);
    }

    private Inbox subscribedInbox(String role, String destination) throws Exception {
        StompSession session = connect(TestTokens.tokenFor(role).bearer()).session();
        Inbox inbox = new Inbox(destination);
        session.subscribe(destination, inbox);
        awaitSubscribed(inbox);
        return inbox;
    }

    /** Publie un message témoin sur la destination jusqu'à sa réception : l'abonnement est alors effectif. */
    private void awaitSubscribed(Inbox inbox) {
        await().atMost(WAIT).pollInterval(Duration.ofMillis(200)).until(() -> {
            broker.convertAndSend(inbox.destination, Map.of("type", PROBE));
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
        final String destination;

        Inbox() {
            this(ALERTS_TOPIC);
        }

        Inbox(String destination) {
            this.destination = destination;
        }

        @Override
        public Type getPayloadType(StompHeaders headers) {
            return byte[].class;
        }

        @Override
        public void handleFrame(StompHeaders headers, Object payload) {
            frames.add(new Frame(headers, new String((byte[]) payload, UTF_8)));
        }

        /** Prochain message du type qui concerne les données du test, les témoins et autres messages écartés. */
        Frame next(String type) throws Exception {
            long deadline = System.nanoTime() + WAIT.toNanos();
            while (System.nanoTime() < deadline) {
                Frame frame = frames.poll(200, TimeUnit.MILLISECONDS);
                if (frame != null
                        && type.equals(JSON.readTree(frame.body()).path("type").asText())
                        && concernsThisTest(frame)) {
                    return frame;
                }
            }
            throw new AssertionError("Aucun message " + type + " reçu.");
        }
    }
}
