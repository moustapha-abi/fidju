package sn.fidju.account;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import java.lang.reflect.Type;
import java.time.Clock;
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
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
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
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.AccountSessions;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Fermeture côté serveur des sessions STOMP d'un compte désactivé ou dont les rôles changent
 * ({@code docs/api/websocket.md}, section 1), de bout en bout : vrai serveur sur un port aléatoire, client STOMP sur
 * WebSocket natif, jetons signés localement, vraie base PostgreSQL (Testcontainers), routes {@code deactivateUser} et
 * {@code updateUser} réelles avec Keycloak simulé ({@link ScriptedKeycloakAdmin}).
 *
 * <p>Déterministe : aucune pause fixe. Chaque attente est une attente explicite, bornée, d'une trame {@code ERROR}
 * (file bloquante) ou d'un état ({@code await}) ; l'abonnement effectif d'une session est établi par un message témoin
 * publié jusqu'à sa réception ; l'absence de message est vérifiée après la réception d'un message marqueur par une
 * session témoin, publié après la fermeture, jamais par une durée d'attente (issue #328).
 *
 * <p><strong>Données de test fictives</strong> : numéros, noms et identifiants inventés.
 */
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({
    TestJwtDecoderConfiguration.class,
    TestDatabaseConfiguration.class,
    AccountStompClosureIntegrationTests.SimulatedKeycloak.class
})
class AccountStompClosureIntegrationTests {

    private static final String USERS = "/api/v1/admin/users";
    private static final String FLEET_RIDES = "/topic/fleet/rides";
    private static final String FLEET_POSITIONS = "/topic/fleet/positions";
    private static final String PROBE = "PROBE";
    private static final String MARKER = "MARKER";
    private static final Duration WAIT = Duration.ofSeconds(15);
    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String OPERATOR_BODY = """
            {"phoneNumber":"+221770000701","firstName":"Prénom","lastName":"Fictif",
             "roles":["OPERATOR","SUPPORT"]}""";
    private static final String OTHER_BODY = """
            {"phoneNumber":"+221770000702","firstName":"Autre","lastName":"Fictive","roles":["OPERATOR"]}""";

    /**
     * Keycloak simulé. L'horloge du cœur reste l'horloge réelle : les jetons signés localement portent l'heure réelle,
     * et la fermeture à leur expiration est vérifiée avec la même horloge.
     */
    @TestConfiguration(proxyBeanMethods = false)
    static class SimulatedKeycloak {

        @Bean
        @Primary
        ScriptedKeycloakAdmin scriptedKeycloakAdmin() {
            return new ScriptedKeycloakAdmin(Clock.systemUTC());
        }
    }

    @LocalServerPort
    private int port;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private SimpMessagingTemplate broker;

    @Autowired
    private ScriptedKeycloakAdmin keycloak;

    /** Espion du registre réel : les tests « rien n'est fermé » vérifient qu'aucune fermeture n'a été demandée. */
    @MockitoSpyBean
    private AccountSessions accountSessions;

    private ThreadPoolTaskScheduler clientScheduler;
    private WebSocketStompClient client;
    private final List<Connection> connections = new ArrayList<>();

    private UUID admin;
    private UUID operator;
    private UUID other;

    @BeforeEach
    void accountsAndClient() throws Exception {
        deleteAll();
        keycloak.reset();
        TestTablets.ensureRoleTablet(jdbc);
        admin = UUID.randomUUID();
        operator = createdId(OPERATOR_BODY);
        other = createdId(OTHER_BODY);

        clientScheduler = new ThreadPoolTaskScheduler();
        clientScheduler.setPoolSize(2);
        clientScheduler.setThreadNamePrefix("stomp-closure-test-");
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
        keycloak.reset();
        deleteAll();
    }

    private void deleteAll() {
        jdbc.update("DELETE FROM fidju.keycloak_admin_calls");
        jdbc.update("DELETE FROM fidju.account_idempotent_requests");
        jdbc.update("DELETE FROM fidju.user_driver_profiles");
        jdbc.update("DELETE FROM fidju.users");
    }

    // ---------------------------------------------------------------- désactivation

    /**
     * Deux sessions du compte désactivé reçoivent {@code ACCOUNT_DISABLED} ; la session d'un autre compte reste
     * ouverte et reçoit encore les messages ; une nouvelle connexion avec le même jeton est refusée.
     */
    @Test
    void aDeactivationClosesBothSessionsOfTheAccountAndNoOtherSession() throws Exception {
        Subscribed first = subscribed(operator);
        Subscribed second = subscribed(operator);
        Subscribed witness = subscribed(other);

        asAdmin(post(USERS + "/" + operator + "/deactivate")).andExpect(status().isOk());

        assertThat(first.connection.nextError()).isEqualTo("ACCOUNT_DISABLED");
        assertThat(second.connection.nextError()).isEqualTo("ACCOUNT_DISABLED");
        awaitClosed(first.session);
        awaitClosed(second.session);

        publishMarker();
        witness.inbox.next(MARKER);
        assertThat(witness.session.isConnected()).isTrue();
        assertThat(first.inbox.received()).isEmpty();
        assertThat(second.inbox.received()).isEmpty();

        Connection again = connect(token(operator));
        assertThat(again.nextError()).isEqualTo("ACCOUNT_DISABLED");
    }

    /** Désactivation inachevée dans Keycloak : erreur serveur, mais le compte local est inactif et les sessions fermées. */
    @Test
    void aDeactivationLeftIncompleteInKeycloakStillClosesTheSessions() throws Exception {
        Subscribed session = subscribed(operator);
        keycloak.failEnabledChange(true);

        assertThatThrownBy(() -> asAdmin(post(USERS + "/" + operator + "/deactivate")))
                .hasCauseInstanceOf(IncompleteOperationException.class);

        assertThat(session.connection.nextError()).isEqualTo("ACCOUNT_DISABLED");
        awaitClosed(session.session);
    }

    /** Désactivation d'un compte inconnu ({@code 404}) : aucune session fermée. */
    @Test
    void aRefusedDeactivationClosesNothing() throws Exception {
        Subscribed session = subscribed(operator);

        asAdmin(post(USERS + "/" + UUID.randomUUID() + "/deactivate")).andExpect(status().isNotFound());

        publishMarker();
        session.inbox.next(MARKER);
        assertThat(session.session.isConnected()).isTrue();
        assertThat(session.connection.errors).isEmpty();
        verify(accountSessions, never()).close(any(), any());
    }

    /**
     * Compte désactivé hors de l'API (ligne locale), sans passer par la fermeture : la session encore ouverte est refusée
     * au {@code SUBSCRIBE} ({@code ACCOUNT_DISABLED}), puis fermée par Spring.
     */
    @Test
    void aSubscribeOfAnAccountDisabledBehindTheRegistryIsRefused() throws Exception {
        Subscribed session = subscribed(operator);
        jdbc.update("UPDATE fidju.users SET enabled = false WHERE id = ?", operator);

        session.session.subscribe(FLEET_POSITIONS, new Inbox());

        assertThat(session.connection.nextError()).isEqualTo("ACCOUNT_DISABLED");
        awaitClosed(session.session);
    }

    // ---------------------------------------------------------------- rôles modifiés

    /**
     * Rôle retiré : la session reçoit {@code TOKEN_EXPIRED}, puis ne reçoit plus rien de {@code /topic/fleet/rides}
     * (la session témoin d'un autre compte reçoit le message marqueur).
     */
    @Test
    void aRemovedRoleClosesTheSessionAndItReceivesNothingMore() throws Exception {
        Subscribed session = subscribed(operator);
        Subscribed witness = subscribed(other);

        asAdmin(patch(USERS + "/" + operator)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roles\":[\"SUPPORT\"]}"))
                .andExpect(status().isOk());

        assertThat(session.connection.nextError()).isEqualTo("TOKEN_EXPIRED");
        awaitClosed(session.session);

        publishMarker();
        witness.inbox.next(MARKER);
        assertThat(session.inbox.received()).isEmpty();
    }

    /** Rôle ajouté : même fermeture. */
    @Test
    void anAddedRoleClosesTheSession() throws Exception {
        Subscribed session = subscribed(operator);

        asAdmin(patch(USERS + "/" + operator)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roles\":[\"OPERATOR\",\"SUPPORT\",\"FLEET_MANAGER\"]}"))
                .andExpect(status().isOk());

        assertThat(session.connection.nextError()).isEqualTo("TOKEN_EXPIRED");
        awaitClosed(session.session);
    }

    /** Nom seul modifié : la session reste ouverte et reçoit encore les messages. */
    @Test
    void aNameChangeAloneClosesNothing() throws Exception {
        Subscribed session = subscribed(operator);

        asAdmin(patch(USERS + "/" + operator)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"firstName\":\"Nouveau\"}"))
                .andExpect(status().isOk());

        publishMarker();
        session.inbox.next(MARKER);
        assertThat(session.session.isConnected()).isTrue();
        assertThat(session.connection.errors).isEmpty();
        verify(accountSessions, never()).close(any(), any());
    }

    /** Échec de l'ajout dans Keycloak : erreur serveur, mais les sessions sont fermées (rôles peut-être changés). */
    @Test
    void aFailedRoleAssignmentStillClosesTheSession() throws Exception {
        Subscribed session = subscribed(operator);
        keycloak.failRoleAssignment(true);

        assertThatThrownBy(() -> asAdmin(patch(USERS + "/" + operator)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roles\":[\"OPERATOR\",\"SUPPORT\",\"FLEET_MANAGER\"]}")))
                .hasCauseInstanceOf(KeycloakAdminException.class);

        assertThat(session.connection.nextError()).isEqualTo("TOKEN_EXPIRED");
        awaitClosed(session.session);
    }

    /** Échec de la révocation finale des sessions Keycloak après un retrait : sessions fermées quand même. */
    @Test
    void aFailedFinalLogoutStillClosesTheSession() throws Exception {
        Subscribed session = subscribed(operator);
        keycloak.failLogout(true);

        assertThatThrownBy(() -> asAdmin(patch(USERS + "/" + operator)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roles\":[\"SUPPORT\"]}")))
                .hasCauseInstanceOf(KeycloakAdminException.class);

        assertThat(session.connection.nextError()).isEqualTo("TOKEN_EXPIRED");
        awaitClosed(session.session);
    }

    /** Échec de la mise à jour de l'identité, qui précède les rôles : aucune session fermée. */
    @Test
    void aFailedIdentityUpdateClosesNothing() throws Exception {
        Subscribed session = subscribed(operator);
        keycloak.failUpdate(true);

        assertThatThrownBy(() -> asAdmin(patch(USERS + "/" + operator)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"firstName\":\"Nouveau\",\"roles\":[\"SUPPORT\"]}")))
                .hasCauseInstanceOf(KeycloakAdminException.class);

        publishMarker();
        session.inbox.next(MARKER);
        assertThat(session.session.isConnected()).isTrue();
        assertThat(session.connection.errors).isEmpty();
        verify(accountSessions, never()).close(any(), any());
    }

    // ---------------------------------------------------------------- outils

    private ResultActions asAdmin(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(
                HttpHeaders.AUTHORIZATION, TestTokens.tokenFor("ADMIN").subject(admin.toString()).bearer()));
    }

    private UUID createdId(String body) throws Exception {
        String response = asAdmin(post(USERS).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return UUID.fromString(JsonPath.read(response, "$.id"));
    }

    /** Jeton {@code OPERATOR} du compte (rôles lus dans le jeton, comme en production). */
    private static String token(UUID account) {
        return TestTokens.tokenFor("OPERATOR").subject(account.toString()).bearer();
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

    /** Session du compte abonnée à {@code /topic/fleet/rides}, abonnement effectif au courtier. */
    private Subscribed subscribed(UUID account) throws Exception {
        Connection connection = connect(token(account));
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

        /** Messages reçus qui ne sont pas des témoins d'abonnement (ceux publiés avant l'abonnement effectif). */
        List<Frame> received() {
            return frames.stream().filter(frame -> !frame.body().contains(PROBE)).toList();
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
