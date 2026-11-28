package sn.fidju.account;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.lang.reflect.Type;
import java.time.Duration;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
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
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.AccountSessions;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;
import sn.fidju.fleet.TabletRevoked;

/**
 * Fermeture des sessions STOMP d'une tablette révoquée ({@code docs/api/websocket.md}, section 1), de bout en bout :
 * vrai serveur sur un port aléatoire, client STOMP sur WebSocket natif, jetons signés localement, vraie base PostgreSQL
 * (Testcontainers), route {@code revokeTablet} réelle. Même infrastructure que
 * {@link AccountStompClosureIntegrationTests}.
 *
 * <p>La livraison de l'événement est asynchrone ({@code @ApplicationModuleListener}) : chaque attente est explicite et
 * bornée (file bloquante de trames {@code ERROR}, {@code await}) ; l'absence de fermeture est vérifiée après la
 * réception d'un message marqueur par une session témoin, jamais par une durée d'attente.
 *
 * <p><strong>Données de test fictives</strong> : identifiants inventés.
 */
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
class TabletRevocationStompIntegrationTests {

    private static final String TABLETS = "/api/v1/tablets";
    private static final String CURRENT_SHIFT = "/api/v1/driver/shifts/current";
    private static final String FLEET_RIDES = "/topic/fleet/rides";
    private static final String PROBE = "PROBE";
    private static final String MARKER = "MARKER";
    private static final Duration WAIT = Duration.ofSeconds(15);
    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    private int port;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private SimpMessagingTemplate broker;

    /** Espion du registre réel : les tests « rien n'est fermé » vérifient qu'aucune fermeture n'a été demandée. */
    @MockitoSpyBean
    private AccountSessions accountSessions;

    private ThreadPoolTaskScheduler clientScheduler;
    private WebSocketStompClient client;
    private final List<Connection> connections = new ArrayList<>();

    private UUID tablet;
    private UUID otherTablet;

    @BeforeEach
    void tabletsAndClient() {
        jdbc.update("DELETE FROM fidju.event_publication WHERE event_type = ?", TabletRevoked.class.getName());
        tablet = TestTablets.insertFree(jdbc);
        otherTablet = TestTablets.insertFree(jdbc);

        clientScheduler = new ThreadPoolTaskScheduler();
        clientScheduler.setPoolSize(2);
        clientScheduler.setThreadNamePrefix("stomp-tablet-test-");
        clientScheduler.initialize();
        client = new WebSocketStompClient(new StandardWebSocketClient());
        client.setTaskScheduler(clientScheduler);
    }

    @AfterEach
    void closeEverything() {
        for (Connection connection : connections) {
            StompSession session = connection.connected.getNow(null);
            if (session != null && session.isConnected()) {
                session.disconnect();
            }
        }
        client.stop();
        clientScheduler.shutdown();
        deleteAll();
    }

    private void deleteAll() {
        // Seulement les deux tablettes du test : la fiche partagée des tests de rôles n'est pas touchée.
        jdbc.update("DELETE FROM fidju.tablets WHERE id IN (?, ?)", tablet, otherTablet);
        jdbc.update("DELETE FROM fidju.event_publication WHERE event_type = ?", TabletRevoked.class.getName());
    }

    /**
     * Deux sessions de la tablette (deux chauffeurs) reçoivent {@code TABLET_REVOKED} et sont fermées ; la session
     * d'une autre tablette et celle du back-office restent ouvertes ; un nouveau {@code CONNECT} est refusé ; la route
     * {@code DRIVER} répond ensuite {@code 403 TABLET_REVOKED} ; aucune livraison n'est laissée incomplète.
     */
    @Test
    void aRevocationClosesTheSessionsOfTheTabletAndNoOtherSession() throws Exception {
        Connection first = connect(driverToken(tablet));
        Connection second = connect(driverToken(tablet));
        Connection onOtherTablet = connect(driverToken(otherTablet));
        StompSession firstSession = first.session();
        StompSession secondSession = second.session();
        StompSession otherSession = onOtherTablet.session();
        Subscribed backOffice = subscribedBackOffice();

        asAdmin(post(TABLETS + "/" + tablet + "/revoke")).andExpect(status().isOk());

        assertThat(first.nextError()).isEqualTo("TABLET_REVOKED");
        assertThat(second.nextError()).isEqualTo("TABLET_REVOKED");
        awaitClosed(firstSession);
        awaitClosed(secondSession);

        publishMarker();
        backOffice.inbox.next(MARKER);
        assertThat(backOffice.session.isConnected()).isTrue();
        assertThat(otherSession.isConnected()).isTrue();
        assertThat(onOtherTablet.errors).isEmpty();
        assertThat(backOffice.connection.errors).isEmpty();

        // Nouveau CONNECT de la tablette révoquée : même refus.
        Connection again = connect(driverToken(tablet));
        assertThat(again.nextError()).isEqualTo("TABLET_REVOKED");

        // Route REST DRIVER : refusée dès la révocation.
        mvc.perform(get(CURRENT_SHIFT).header(HttpHeaders.AUTHORIZATION, driverToken(tablet)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TABLET_REVOKED"));

        // Livraison terminée : plus aucune ligne de l'événement au registre (publications terminées supprimées).
        await().atMost(WAIT).until(() -> incompleteDeliveries() == 0);
    }

    /** Révocation d'une tablette inconnue ({@code 404}) : rien n'est publié, aucune session n'est fermée. */
    @Test
    void aRefusedRevocationClosesNothing() throws Exception {
        Connection connection = connect(driverToken(tablet));
        StompSession session = connection.session();
        Subscribed backOffice = subscribedBackOffice();

        asAdmin(post(TABLETS + "/" + UUID.randomUUID() + "/revoke")).andExpect(status().isNotFound());

        publishMarker();
        backOffice.inbox.next(MARKER);
        assertThat(session.isConnected()).isTrue();
        assertThat(connection.errors).isEmpty();
        verify(accountSessions, never()).closeTablet(any(), any());
    }

    // ---------------------------------------------------------------- outils

    private int incompleteDeliveries() {
        return jdbc.queryForObject(
                "SELECT count(*) FROM fidju.event_publication WHERE event_type = ? AND completion_date IS NULL",
                Integer.class,
                TabletRevoked.class.getName());
    }

    private ResultActions asAdmin(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request)
            throws Exception {
        return mvc.perform(request.header(
                HttpHeaders.AUTHORIZATION,
                TestTokens.tokenFor("ADMIN").subject(UUID.randomUUID().toString()).bearer()));
    }

    /** Jeton {@code DRIVER} d'un chauffeur connecté sur la tablette (client {@code fidju-tablette-<id>}). */
    private static String driverToken(UUID tabletId) {
        return TestTokens.driverOn(tabletId).subject(UUID.randomUUID().toString()).bearer();
    }

    private Connection connect(String authorization) {
        Connection connection = new Connection();
        StompHeaders headers = new StompHeaders();
        headers.add(HttpHeaders.AUTHORIZATION, authorization);
        connections.add(connection);
        client.connectAsync("ws://localhost:" + port + "/ws", new WebSocketHttpHeaders(), headers, connection);
        return connection;
    }

    private record Subscribed(Connection connection, StompSession session, Inbox inbox) {}

    /** Session du back-office ({@code OPERATOR}) abonnée à {@code /topic/fleet/rides}, abonnement effectif. */
    private Subscribed subscribedBackOffice() throws Exception {
        Connection connection = connect(TestTokens.tokenFor("OPERATOR")
                .subject(UUID.randomUUID().toString())
                .bearer());
        StompSession session = connection.session();
        Inbox inbox = new Inbox();
        session.subscribe(FLEET_RIDES, inbox);
        await().atMost(WAIT).pollInterval(Duration.ofMillis(200)).until(() -> {
            broker.convertAndSend(FLEET_RIDES, Map.of("type", PROBE));
            Frame frame = inbox.frames.poll(100, TimeUnit.MILLISECONDS);
            return frame != null && frame.body().contains(PROBE);
        });
        return new Subscribed(connection, session, inbox);
    }

    private void publishMarker() {
        broker.convertAndSend(FLEET_RIDES, Map.of("type", MARKER));
    }

    private static void awaitClosed(StompSession session) {
        await().atMost(WAIT).until(() -> !session.isConnected());
    }

    /** Session STOMP côté client : trames {@code ERROR} reçues (en-tête {@code message}) et trame {@code CONNECTED}. */
    private static final class Connection extends StompSessionHandlerAdapter {

        final CompletableFuture<StompSession> connected = new CompletableFuture<>();
        final BlockingQueue<String> errors = new LinkedBlockingQueue<>();
        volatile String transportFailure = "aucune";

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

        @Override
        public void handleTransportError(StompSession session, Throwable exception) {
            transportFailure = exception.getClass().getSimpleName() + ": " + exception.getMessage();
        }

        @Override
        public void handleException(
                StompSession session, StompCommand command, StompHeaders headers, byte[] payload, Throwable exception) {
            transportFailure = "exception de traitement de " + command + ": " + exception;
        }

        StompSession session() throws Exception {
            return connected.get(WAIT.toSeconds(), TimeUnit.SECONDS);
        }

        /** Code de la prochaine trame {@code ERROR}, attente explicite bornée ; sinon un texte qui donne la cause. */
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
