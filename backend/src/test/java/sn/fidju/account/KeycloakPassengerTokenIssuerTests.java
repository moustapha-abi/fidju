package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.Signature;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * Échange du ticket contre les jetons (ADR 0077 et 0086) face à un Keycloak simulé par un serveur HTTP local : requête
 * exacte, ticket vérifié avec la clé publique, jetons rendus tels quels, chaque ligne de refus, réponses incomplètes,
 * coupure sans second envoi (connexion neuve et connexion gardée), redirection non suivie, délais, et absence du ticket,
 * des jetons et de la clé dans les messages et les journaux, y compris à {@code DEBUG}.
 *
 * <p><strong>Données de test fictives</strong> : clés générées en mémoire, jetons inventés.
 */
@ExtendWith(OutputCaptureExtension.class)
class KeycloakPassengerTokenIssuerTests {

    private static final UUID ACCOUNT = UUID.fromString("5f0c2a7e-3b1d-4c2a-9e8f-0a1b2c3d4e5f");
    private static final Instant NOW = Instant.parse("2026-12-15T10:00:00Z");
    private static final String ACCESS_TOKEN = "jeton-d-acces-de-test-a-ne-jamais-journaliser";
    private static final String REFRESH_TOKEN = "jeton-de-renouvellement-de-test-a-ne-jamais-journaliser";
    private static final String FREE_TEXT = "texte-libre-de-keycloak-a-ne-jamais-recopier";
    private static final String COMPLETE = "{\"access_token\":\"" + ACCESS_TOKEN + "\",\"refresh_token\":\"" + REFRESH_TOKEN
            + "\",\"expires_in\":300,\"refresh_expires_in\":2592000,\"token_type\":\"Bearer\",\"scope\":\"offline_access\"}";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PATH = "/auth/realms/fidju/protocol/openid-connect/token";

    private final KeyPair pair = PassengerTicketTestKeys.newPair();
    private final List<AutoCloseable> toClose = new CopyOnWriteArrayList<>();
    private final List<String> julMessages = new CopyOnWriteArrayList<>();
    private final Handler julHandler = new Handler() {
        @Override
        public void publish(LogRecord record) {
            julMessages.add(record.getMessage() + " " + java.util.Arrays.toString(record.getParameters()));
        }

        @Override
        public void flush() {}

        @Override
        public void close() {}
    };
    private final ListAppender<ILoggingEvent> logbackEvents = new ListAppender<>();
    private ch.qos.logback.classic.Logger rootLogger;
    private Level rootLevel;
    private java.util.logging.Level julLevel;

    @BeforeEach
    void captureAllLogs() {
        // Tous les journaux au niveau le plus bas : le ticket, un jeton ou la clé n'apparaissent à aucun niveau.
        rootLogger = (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        rootLevel = rootLogger.getLevel();
        rootLogger.setLevel(Level.TRACE);
        logbackEvents.start();
        rootLogger.addAppender(logbackEvents);
        java.util.logging.Logger jul = java.util.logging.Logger.getLogger("");
        julLevel = jul.getLevel();
        jul.setLevel(java.util.logging.Level.ALL);
        jul.addHandler(julHandler);
    }

    @AfterEach
    void restoreLogsAndCloseServers() throws Exception {
        rootLogger.detachAppender(logbackEvents);
        rootLogger.setLevel(rootLevel);
        java.util.logging.Logger jul = java.util.logging.Logger.getLogger("");
        jul.removeHandler(julHandler);
        jul.setLevel(julLevel);
        for (AutoCloseable closeable : toClose) {
            closeable.close();
        }
    }

    // --- Requête -------------------------------------------------------------------------------------------------

    @Test
    void presentsTheFreshTicketInTheExactFormAndReturnsTheTokensAsTheyAre() throws Exception {
        Endpoint keycloak = endpoint(200, COMPLETE);

        PassengerTokens tokens = issuer(keycloak.uri(), Duration.ofSeconds(2), Duration.ofSeconds(5)).issueFor(ACCOUNT);

        assertThat(tokens.accessToken()).isEqualTo(ACCESS_TOKEN);
        assertThat(tokens.refreshToken()).isEqualTo(REFRESH_TOKEN);
        assertThat(tokens.expiresIn()).isEqualTo(300);
        assertThat(tokens.refreshExpiresIn()).isEqualTo(2_592_000);
        assertThat(tokens.idToken()).isNull();

        assertThat(keycloak.requests).hasSize(1);
        Received request = keycloak.requests.get(0);
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.path()).isEqualTo(PATH);
        assertThat(request.contentType()).isEqualTo("application/x-www-form-urlencoded");
        // Exactement quatre champs, dans cet ordre : jamais de mot de passe, de nom d'utilisateur ni de numéro.
        String[] fields = request.body().split("&", -1);
        assertThat(fields).hasSize(4);
        assertThat(fields[0]).isEqualTo("grant_type=password");
        assertThat(fields[1]).isEqualTo("client_id=fidju-passenger-app");
        assertThat(fields[2]).isEqualTo("scope=offline_access");
        assertThat(fields[3]).startsWith("fidju_ticket=");
        assertThat(request.body()).doesNotContain("username").doesNotContain("password=").doesNotContain("+221");
    }

    @Test
    void theTicketIsSignedForTheAccountWithTheInjectedClockAndLivesAtMostSixtySeconds() throws Exception {
        Endpoint keycloak = endpoint(200, COMPLETE);
        issuer(keycloak.uri(), Duration.ofSeconds(2), Duration.ofSeconds(5)).issueFor(ACCOUNT);

        String ticket = ticketOf(keycloak.requests.get(0));
        String[] parts = ticket.split("\\.");
        Signature verifier = Signature.getInstance("SHA256withECDSAinP1363Format");
        verifier.initVerify(pair.getPublic());
        verifier.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
        assertThat(verifier.verify(Base64.getUrlDecoder().decode(parts[2]))).isTrue();

        JsonNode claims = JSON.readTree(Base64.getUrlDecoder().decode(parts[1]));
        assertThat(claims.get("sub").textValue()).isEqualTo(ACCOUNT.toString());
        assertThat(claims.get("iss").textValue()).isEqualTo(PassengerTicketTestKeys.ISSUER);
        assertThat(claims.get("aud").textValue()).isEqualTo(PassengerTicketTestKeys.AUDIENCE);
        assertThat(claims.get("iat").longValue()).isEqualTo(NOW.getEpochSecond());
        assertThat(claims.get("exp").longValue()).isEqualTo(NOW.getEpochSecond() + 60);
    }

    @Test
    void everyCallPresentsANewTicketWithANewJti() throws Exception {
        Endpoint keycloak = endpoint(200, COMPLETE);
        KeycloakPassengerTokenIssuer issuer = issuer(keycloak.uri(), Duration.ofSeconds(2), Duration.ofSeconds(5));

        issuer.issueFor(ACCOUNT);
        issuer.issueFor(ACCOUNT);

        String first = ticketOf(keycloak.requests.get(0));
        String second = ticketOf(keycloak.requests.get(1));
        assertThat(first).isNotEqualTo(second);
        assertThat(jti(first)).isNotEqualTo(jti(second));
    }

    @Test
    void passesTheIdentityTokenThroughWhenKeycloakReturnsOne() throws Exception {
        Endpoint keycloak = endpoint(200, "{\"access_token\":\"A\",\"refresh_token\":\"R\",\"id_token\":\"I\","
                + "\"expires_in\":300,\"refresh_expires_in\":10}");

        PassengerTokens tokens = issuer(keycloak.uri(), Duration.ofSeconds(2), Duration.ofSeconds(5)).issueFor(ACCOUNT);

        assertThat(tokens.idToken()).isEqualTo("I");
    }

    // --- Refus ---------------------------------------------------------------------------------------------------

    @Test
    void anAccountThatIsNotAPassengerIsTheSameRefusalAsTheCoreOwnCheck() throws Exception {
        Throwable failure = failureFor(400, refusal("invalid_grant", "fidju_account_not_passenger"));

        assertThat(failure).isInstanceOf(PassengerLoginException.class);
        assertThat(((PassengerLoginException) failure).reason())
                .isEqualTo(PassengerLoginException.Reason.NOT_A_PASSENGER_ACCOUNT);
        assertThat(((PassengerLoginException) failure).code()).isEqualTo("FORBIDDEN");
        assertThat(warnings()).containsExactly("Keycloak a refusé l'échange du ticket du passager (motif : ACCOUNT_NOT_PASSENGER,"
                + " compte : " + ACCOUNT + ").");
    }

    @Test
    void aDisabledAccountIsTheSameRefusalAsTheCoreOwnCheck() throws Exception {
        Throwable failure = failureFor(400, refusal("invalid_grant", "fidju_account_disabled"));

        assertThat(failure).isInstanceOf(PassengerLoginException.class);
        assertThat(((PassengerLoginException) failure).reason()).isEqualTo(PassengerLoginException.Reason.ACCOUNT_DISABLED);
        assertThat(((PassengerLoginException) failure).code()).isEqualTo("ACCOUNT_DISABLED");
        assertThat(warnings()).containsExactly("Keycloak a refusé l'échange du ticket du passager (motif : ACCOUNT_DISABLED,"
                + " compte : " + ACCOUNT + ").");
    }

    static Stream<Arguments> otherFailures() {
        return Stream.of(
                Arguments.of("ticket refusé", 400, refusal("invalid_grant", "fidju_ticket_refused")),
                Arguments.of("action requise", 400, refusal("invalid_grant", "fidju_account_action_required")),
                Arguments.of("autre code invalid_grant", 400, refusal("invalid_grant", FREE_TEXT)),
                Arguments.of("invalid_grant sans description", 400, "{\"error\":\"invalid_grant\"}"),
                Arguments.of("description sans invalid_grant", 400, refusal("invalid_request", "fidju_account_disabled")),
                Arguments.of("not_allowed", 400, "{\"error\":\"not_allowed\"}"),
                Arguments.of("invalid_scope", 400, "{\"error\":\"invalid_scope\",\"error_description\":\"" + FREE_TEXT + "\"}"),
                Arguments.of("400 sans JSON", 400, FREE_TEXT),
                Arguments.of("401", 401, "{\"error\":\"unauthorized_client\"}"),
                Arguments.of("403", 403, FREE_TEXT),
                Arguments.of("404", 404, FREE_TEXT),
                Arguments.of("429", 429, FREE_TEXT),
                Arguments.of("500", 500, FREE_TEXT),
                Arguments.of("502", 502, FREE_TEXT),
                Arguments.of("503", 503, "{\"error\":\"" + FREE_TEXT + "\"}"),
                Arguments.of("204", 204, ""),
                Arguments.of("200 sans JSON", 200, FREE_TEXT),
                Arguments.of("200 corps vide", 200, ""),
                Arguments.of("200 tableau", 200, "[]"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("otherFailures")
    void anyOtherAnswerIsAFixedMessageFailureOfKeycloak(String label, int status, String body) throws Exception {
        Endpoint keycloak = endpoint(status, body);

        Throwable failure = catchThrowable(() -> issuer(keycloak.uri(), Duration.ofSeconds(2), Duration.ofSeconds(5)).issueFor(ACCOUNT));

        assertThat(failure).isInstanceOf(KeycloakAdminException.class).hasNoCause();
        assertThat(failure.getMessage()).isEqualTo("Échec de Keycloak : échange du ticket du passager (statut " + status + ").");
        assertThat(((KeycloakAdminException) failure).httpStatus()).isEqualTo(status);
        assertThat(keycloak.requests).as("un seul envoi").hasSize(1);
        assertNothingSensitiveLeaked(failure, keycloak.requests.get(0));
    }

    static Stream<Arguments> incompleteResponses() {
        return Stream.of(
                Arguments.of("refresh_expires_in nul (session hors ligne sans durée maximale)",
                        tokens("\"A\"", "\"R\"", "300", "0")),
                Arguments.of("refresh_expires_in absent", "{\"access_token\":\"A\",\"refresh_token\":\"R\",\"expires_in\":300}"),
                Arguments.of("refresh_expires_in négatif", tokens("\"A\"", "\"R\"", "300", "-5")),
                Arguments.of("refresh_expires_in texte", tokens("\"A\"", "\"R\"", "300", "\"10\"")),
                Arguments.of("refresh_expires_in décimal", tokens("\"A\"", "\"R\"", "300", "1.5")),
                Arguments.of("refresh_expires_in trop grand", tokens("\"A\"", "\"R\"", "300", "99999999999")),
                Arguments.of("expires_in nul", tokens("\"A\"", "\"R\"", "0", "10")),
                Arguments.of("expires_in absent", "{\"access_token\":\"A\",\"refresh_token\":\"R\",\"refresh_expires_in\":10}"),
                Arguments.of("expires_in négatif", tokens("\"A\"", "\"R\"", "-1", "10")),
                Arguments.of("access_token absent", "{\"refresh_token\":\"R\",\"expires_in\":300,\"refresh_expires_in\":10}"),
                Arguments.of("access_token vide", tokens("\"\"", "\"R\"", "300", "10")),
                Arguments.of("access_token nul", tokens("null", "\"R\"", "300", "10")),
                Arguments.of("access_token nombre", tokens("12", "\"R\"", "300", "10")),
                Arguments.of("refresh_token absent", "{\"access_token\":\"A\",\"expires_in\":300,\"refresh_expires_in\":10}"),
                Arguments.of("refresh_token blanc", tokens("\"A\"", "\"   \"", "300", "10")),
                Arguments.of("objet vide", "{}"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("incompleteResponses")
    void anIncompleteSuccessIsAFailureNeverTokens(String label, String body) throws Exception {
        Endpoint keycloak = endpoint(200, body);

        Throwable failure = catchThrowable(() -> issuer(keycloak.uri(), Duration.ofSeconds(2), Duration.ofSeconds(5)).issueFor(ACCOUNT));

        assertThat(failure).isInstanceOf(KeycloakAdminException.class).hasNoCause();
        assertThat(failure.getMessage()).isEqualTo("Échec de Keycloak : échange du ticket du passager (statut 200).");
        assertThat(keycloak.requests).hasSize(1);
    }

    private Throwable failureFor(int status, String body) throws Exception {
        Endpoint keycloak = endpoint(status, body);
        Throwable failure = catchThrowable(() -> issuer(keycloak.uri(), Duration.ofSeconds(2), Duration.ofSeconds(5)).issueFor(ACCOUNT));
        assertThat(keycloak.requests).hasSize(1);
        assertNothingSensitiveLeaked(failure, keycloak.requests.get(0));
        return failure;
    }

    // --- Un seul envoi -------------------------------------------------------------------------------------------

    @Test
    void aCutConnectionIsAFailureWithoutASecondSend() throws Exception {
        AtomicInteger connections = new AtomicInteger();
        AtomicInteger requests = new AtomicInteger();
        RawServer server = rawServer(connections, requests, (in, out, count) -> false);

        Throwable failure = catchThrowable(() -> issuer(server.uri(), Duration.ofSeconds(2), Duration.ofSeconds(5)).issueFor(ACCOUNT));
        Thread.sleep(1000);

        assertThat(failure).isInstanceOf(KeycloakAdminException.class).hasNoCause();
        assertThat(failure.getMessage()).isEqualTo("Keycloak injoignable : échange du ticket du passager.");
        assertThat(((KeycloakAdminException) failure).httpStatus()).isNull();
        assertThat(requests.get()).as("requêtes reçues").isEqualTo(1);
        assertThat(connections.get()).as("connexions ouvertes").isEqualTo(1);
    }

    /**
     * Le cas que {@code HttpURLConnection} rejoue seul ({@code sun.net.http.retryPost}) : la connexion gardée après un
     * premier échange réussi est coupée à la requête suivante. Le client du JDK ne renvoie pas un {@code POST} : deux
     * requêtes en tout, une par appel.
     */
    @Test
    void aCutOnAKeptAliveConnectionIsNotSentAgain() throws Exception {
        AtomicInteger connections = new AtomicInteger();
        AtomicInteger requests = new AtomicInteger();
        RawServer server = rawServer(connections, requests, (in, out, count) -> {
            if (count > 1) {
                return false;
            }
            byte[] body = COMPLETE.getBytes(StandardCharsets.UTF_8);
            out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + body.length
                    + "\r\nConnection: keep-alive\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.write(body);
            out.flush();
            return true;
        });
        KeycloakPassengerTokenIssuer issuer = issuer(server.uri(), Duration.ofSeconds(2), Duration.ofSeconds(5));

        assertThat(issuer.issueFor(ACCOUNT).accessToken()).isEqualTo(ACCESS_TOKEN);
        Thread.sleep(200);
        Throwable failure = catchThrowable(() -> issuer.issueFor(ACCOUNT));
        Thread.sleep(1000);

        assertThat(failure).isInstanceOf(KeycloakAdminException.class);
        assertThat(requests.get()).as("requêtes reçues : une par appel, aucun renvoi").isEqualTo(2);
    }

    @ParameterizedTest(name = "redirection {0}")
    @MethodSource("redirections")
    void aRedirectionIsAFailureAndIsNeverFollowed(int status) throws Exception {
        Endpoint target = endpoint(200, COMPLETE);
        HttpServer redirector = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        AtomicInteger hits = new AtomicInteger();
        redirector.createContext("/", exchange -> {
            hits.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().add("Location", "http://127.0.0.1:" + target.port() + "/ailleurs");
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
        redirector.start();
        toClose.add(() -> redirector.stop(0));
        URI uri = URI.create("http://127.0.0.1:" + redirector.getAddress().getPort() + PATH);

        Throwable failure = catchThrowable(() -> issuer(uri, Duration.ofSeconds(2), Duration.ofSeconds(5)).issueFor(ACCOUNT));

        assertThat(failure).isInstanceOf(KeycloakAdminException.class);
        assertThat(hits.get()).isEqualTo(1);
        assertThat(target.requests).as("la cible de la redirection n'a rien reçu").isEmpty();
    }

    static Stream<Integer> redirections() {
        return Stream.of(301, 302, 303, 307, 308);
    }

    // --- Délais --------------------------------------------------------------------------------------------------

    @Test
    void anAnswerThatNeverComesIsBoundedByTheReadTimeoutWithASingleSend() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        RawServer server = rawServer(new AtomicInteger(), requests, (in, out, count) -> {
            Thread.sleep(6000);
            return false;
        });
        long start = System.nanoTime();

        Throwable failure = catchThrowable(() -> issuer(server.uri(), Duration.ofMillis(500), Duration.ofMillis(700)).issueFor(ACCOUNT));

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
        assertThat(failure).isInstanceOf(KeycloakAdminException.class).hasNoCause();
        assertThat(requests.get()).isEqualTo(1);
    }

    @Test
    void aBodyThatStallsAfterTheHeadersIsAlsoBounded() throws Exception {
        RawServer server = rawServer(new AtomicInteger(), new AtomicInteger(), (in, out, count) -> {
            out.write("HTTP/1.1 200 OK\r\nContent-Length: 500\r\n\r\n{".getBytes(StandardCharsets.US_ASCII));
            out.flush();
            Thread.sleep(6000);
            return false;
        });
        long start = System.nanoTime();

        Throwable failure = catchThrowable(() -> issuer(server.uri(), Duration.ofMillis(500), Duration.ofMillis(700)).issueFor(ACCOUNT));

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
        assertThat(failure).isInstanceOf(KeycloakAdminException.class);
    }

    @Test
    void aRefusedConnectionIsAFailureWithoutCause() throws Exception {
        int port;
        try (ServerSocket free = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = free.getLocalPort();
        }

        Throwable failure = catchThrowable(() -> issuer(URI.create("http://127.0.0.1:" + port + PATH), Duration.ofSeconds(2),
                Duration.ofSeconds(2)).issueFor(ACCOUNT));

        assertThat(failure).isInstanceOf(KeycloakAdminException.class).hasNoCause();
        assertThat(failure.getMessage()).isEqualTo("Keycloak injoignable : échange du ticket du passager.");
    }

    // --- Journaux ------------------------------------------------------------------------------------------------

    @Test
    void neitherTheTicketNorTheTokensNorTheKeyAreLoggedAtAnyLevel(CapturedOutput output) throws Exception {
        Endpoint ok = endpoint(200, COMPLETE);
        Endpoint refused = endpoint(400, refusal("invalid_grant", "fidju_ticket_refused"));
        Endpoint broken = endpoint(500, FREE_TEXT);

        issuer(ok.uri(), Duration.ofSeconds(2), Duration.ofSeconds(5)).issueFor(ACCOUNT);
        catchThrowable(() -> issuer(refused.uri(), Duration.ofSeconds(2), Duration.ofSeconds(5)).issueFor(ACCOUNT));
        catchThrowable(() -> issuer(broken.uri(), Duration.ofSeconds(2), Duration.ofSeconds(5)).issueFor(ACCOUNT));

        String key = PassengerTicketTestKeys.encodedPrivateKey(pair);
        List<String> everything = new ArrayList<>();
        everything.add(output.getAll());
        logbackEvents.list.forEach(event -> everything.add(event.getFormattedMessage()));
        everything.addAll(julMessages);
        String logs = String.join("\n", everything);
        for (String secret : List.of(ACCESS_TOKEN, REFRESH_TOKEN, FREE_TEXT, key, ticketOf(ok.requests.get(0)),
                ticketOf(refused.requests.get(0)))) {
            assertThat(logs).doesNotContain(secret);
        }
        // Les échecs sont bien journalisés, par leur seul motif.
        assertThat(warnings()).contains(
                "Échange du ticket du passager en échec (motif : TICKET_REFUSED, compte : " + ACCOUNT + ").",
                "Échange du ticket du passager en échec (motif : SERVER_ERROR, compte : " + ACCOUNT + ").");
    }

    // --- Taille et mandataire -------------------------------------------------------------------------------------

    @Test
    void aResponseOverTheCapIsAFailureWithAClosedReason() throws Exception {
        String big = "{\"a\":\"" + "x".repeat(KeycloakPassengerTokenIssuer.MAX_RESPONSE_BYTES) + "\"}";
        Endpoint keycloak = endpoint(200, big);

        Throwable failure = catchThrowable(() -> issuer(keycloak.uri(), Duration.ofSeconds(2), Duration.ofSeconds(5)).issueFor(ACCOUNT));

        assertThat(failure).isInstanceOf(KeycloakAdminException.class).hasNoCause();
        assertThat(failure.getMessage()).isEqualTo("Keycloak injoignable : échange du ticket du passager.");
        assertThat(warnings()).containsExactly(
                "Échange du ticket du passager en échec (motif : RESPONSE_TOO_LARGE, compte : " + ACCOUNT + ").");
    }

    @Test
    void anEndlessBodyIsAbandonedQuicklyWithoutExhaustingMemory() throws Exception {
        RawServer server = rawServer(new AtomicInteger(), new AtomicInteger(), (in, out, count) -> {
            out.write("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            byte[] chunk = ("2000\r\n" + "x".repeat(8192) + "\r\n").getBytes(StandardCharsets.US_ASCII);
            for (int i = 0; i < 100_000; i++) {
                out.write(chunk);
            }
            return false;
        });
        long start = System.nanoTime();

        Throwable failure = catchThrowable(() -> issuer(server.uri(), Duration.ofSeconds(2), Duration.ofSeconds(5)).issueFor(ACCOUNT));

        assertThat(failure).isInstanceOf(KeycloakAdminException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(4));
        assertThat(warnings()).contains(
                "Échange du ticket du passager en échec (motif : RESPONSE_TOO_LARGE, compte : " + ACCOUNT + ").");
    }

    /** Le mandataire par défaut du JDK est piégé : la fabrique du client ne doit jamais le consulter. */
    @Test
    void theHttpClientNeverUsesTheDefaultProxySelector() throws Exception {
        Endpoint keycloak = endpoint(200, COMPLETE);
        ProxySelector before = ProxySelector.getDefault();
        AtomicInteger consulted = new AtomicInteger();
        ProxySelector.setDefault(new ProxySelector() {
            @Override
            public List<Proxy> select(URI uri) {
                consulted.incrementAndGet();
                return List.of(new Proxy(Proxy.Type.HTTP, new InetSocketAddress("127.0.0.1", 1)));
            }

            @Override
            public void connectFailed(URI uri, java.net.SocketAddress address, IOException failure) {}
        });
        try {
            PassengerTokens tokens = issuer(keycloak.uri(), Duration.ofSeconds(2), Duration.ofSeconds(5)).issueFor(ACCOUNT);

            assertThat(tokens.accessToken()).isEqualTo(ACCESS_TOKEN);
            assertThat(consulted.get()).isZero();
        } finally {
            ProxySelector.setDefault(before);
        }
    }

    // --- Aides ---------------------------------------------------------------------------------------------------

    /** Avertissements écrits depuis le début du test. */
    private List<String> warnings() {
        return logbackEvents.list.stream()
                .filter(event -> event.getLevel() == Level.WARN)
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
    }

    private KeycloakPassengerTokenIssuer issuer(URI tokenUri, Duration connectTimeout, Duration readTimeout) {
        PassengerTicketSigner signer = PassengerTicketSigner.create(PassengerTicketTestKeys.encodedPrivateKey(pair),
                PassengerTicketTestKeys.ISSUER, PassengerTicketTestKeys.AUDIENCE);
        // Même fabrique que PassengerTicketConfiguration.
        HttpClient http = KeycloakPassengerTokenIssuer.newHttpClient(connectTimeout);
        return new KeycloakPassengerTokenIssuer(signer, http, tokenUri, connectTimeout, readTimeout,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private void assertNothingSensitiveLeaked(Throwable failure, Received request) {
        String text = String.valueOf(failure.getMessage()) + " " + failure;
        assertThat(text).doesNotContain(FREE_TEXT).doesNotContain(ACCESS_TOKEN).doesNotContain(REFRESH_TOKEN)
                .doesNotContain(ticketOf(request)).doesNotContain(PassengerTicketTestKeys.encodedPrivateKey(pair));
    }

    private static String refusal(String error, String description) {
        return "{\"error\":\"" + error + "\",\"error_description\":\"" + description + "\"}";
    }

    private static String tokens(String access, String refresh, String expiresIn, String refreshExpiresIn) {
        return "{\"access_token\":" + access + ",\"refresh_token\":" + refresh + ",\"expires_in\":" + expiresIn
                + ",\"refresh_expires_in\":" + refreshExpiresIn + "}";
    }

    private static String ticketOf(Received request) {
        String[] fields = request.body().split("&");
        return fields[fields.length - 1].substring("fidju_ticket=".length());
    }

    private static String jti(String ticket) {
        try {
            return JSON.readTree(Base64.getUrlDecoder().decode(ticket.split("\\.")[1])).get("jti").textValue();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    record Received(String method, String path, String contentType, String body) {}

    /** Point de jeton simulé : répond toujours la même chose et garde ce qu'il reçoit. */
    private final class Endpoint {
        final List<Received> requests = new CopyOnWriteArrayList<>();
        private final HttpServer server;

        Endpoint(int status, String body) throws IOException {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/", exchange -> {
                requests.add(new Received(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                        exchange.getRequestHeaders().getFirst("Content-Type"),
                        new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                if (status == 204) {
                    exchange.sendResponseHeaders(status, -1);
                } else {
                    exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
                    if (bytes.length > 0) {
                        exchange.getResponseBody().write(bytes);
                    }
                }
                exchange.close();
            });
            server.start();
            toClose.add(() -> server.stop(0));
        }

        int port() {
            return server.getAddress().getPort();
        }

        URI uri() {
            return URI.create("http://127.0.0.1:" + port() + PATH);
        }
    }

    private Endpoint endpoint(int status, String body) throws IOException {
        return new Endpoint(status, body);
    }

    /** Ce que fait le serveur brut d'une requête reçue en entier ; {@code false} : coupe la connexion. */
    @FunctionalInterface
    private interface RawBehavior {
        boolean handle(InputStream in, java.io.OutputStream out, int requestNumberOnConnection) throws Exception;
    }

    private record RawServer(int port) {
        URI uri() {
            return URI.create("http://127.0.0.1:" + port + PATH);
        }
    }

    /** Serveur sur socket brut, pour couper une connexion sans réponse ou retarder une réponse. */
    private RawServer rawServer(AtomicInteger connections, AtomicInteger requests, RawBehavior behavior) throws IOException {
        ServerSocket server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        toClose.add(server);
        Thread acceptor = new Thread(() -> {
            try {
                while (true) {
                    Socket socket = server.accept();
                    connections.incrementAndGet();
                    toClose.add(socket);
                    Thread worker = new Thread(() -> serve(socket, requests, behavior));
                    worker.setDaemon(true);
                    worker.start();
                }
            } catch (IOException e) {
                // Serveur fermé en fin de test.
            }
        });
        acceptor.setDaemon(true);
        acceptor.start();
        return new RawServer(server.getLocalPort());
    }

    private static void serve(Socket socket, AtomicInteger requests, RawBehavior behavior) {
        try (socket) {
            InputStream in = socket.getInputStream();
            int count = 0;
            while (readRequest(in)) {
                requests.incrementAndGet();
                count++;
                if (!behavior.handle(in, socket.getOutputStream(), count)) {
                    return;
                }
            }
        } catch (Exception e) {
            // Connexion fermée par le client ou fin de test.
        }
    }

    /** Lit une requête HTTP entière (en-têtes et corps annoncé) ; {@code false} en fin de flux. */
    private static boolean readRequest(InputStream in) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        int state = 0;
        int read;
        while ((read = in.read()) != -1) {
            head.write(read);
            if (read == '\r' && (state == 0 || state == 2)) {
                state++;
            } else if (read == '\n' && (state == 1 || state == 3)) {
                state++;
            } else {
                state = 0;
            }
            if (state == 4) {
                break;
            }
        }
        if (read == -1) {
            return false;
        }
        int length = 0;
        for (String line : head.toString(StandardCharsets.ISO_8859_1).split("\r\n")) {
            if (line.toLowerCase(java.util.Locale.ROOT).startsWith("content-length:")) {
                length = Integer.parseInt(line.substring("content-length:".length()).trim());
            }
        }
        in.readNBytes(length);
        return true;
    }
}
