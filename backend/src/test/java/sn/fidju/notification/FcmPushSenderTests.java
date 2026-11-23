package sn.fidju.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * Adaptateur FCM contre un faux serveur HTTP local (serveur du JDK), jamais contre Google : demande du jeton d'accès
 * (assertion RS256 vérifiable), requête d'envoi, jeton d'accès gardé, classement des réponses (jeton invalide ou simple
 * échec), pannes, et absence du jeton, du texte, de la clé et du jeton d'accès dans les journaux, même en {@code DEBUG}.
 * Sans contexte Spring.
 *
 * <p><strong>Données de test fictives</strong> : clé RSA générée pour le test, jetons inventés.
 */
@ExtendWith(OutputCaptureExtension.class)
class FcmPushSenderTests {

    private static final String DEVICE_TOKEN = "jeton-appareil-fictif-ZZ99";
    private static final String ACCESS_TOKEN = "jeton-acces-fictif-QQ77";
    private static final String TITLE = "Titre fictif unique";
    private static final String BODY = "Corps fictif unique";
    private static final ObjectMapper JSON = new ObjectMapper();

    private record Received(String path, String authorization, String contentType, String body) {}

    private final List<Received> received = new CopyOnWriteArrayList<>();
    private final AtomicInteger tokenRequests = new AtomicInteger();
    private volatile int sendStatus = 200;
    private volatile String sendResponse = "{\"name\":\"projects/p/messages/1\"}";
    private volatile int tokenStatus = 200;
    private volatile long expiresIn = 3600;

    private HttpServer server;
    private KeyPair keys;
    private Level rootLevel;
    private Instant now = Instant.parse("2026-11-22T10:00:00Z");
    private final Clock clock = new Clock() {
        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    };

    @TempDir
    Path directory;

    @BeforeEach
    void startServer() throws Exception {
        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
        rootLevel = context.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).getLevel();
        context.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).setLevel(Level.DEBUG);

        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        keys = generator.generateKeyPair();

        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/token", exchange -> {
            tokenRequests.incrementAndGet();
            record(exchange);
            respond(exchange, tokenStatus, "{\"access_token\":\"" + ACCESS_TOKEN + "\",\"expires_in\":" + expiresIn + "}");
        });
        server.createContext("/v1/projects/projet-fictif/messages:send", exchange -> {
            record(exchange);
            respond(exchange, sendStatus, sendResponse);
        });
        // Un fil par échange : une réponse bloquée (essais d'échéance) ne retient pas les autres.
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
        ((LoggerContext) LoggerFactory.getILoggerFactory())
                .getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME)
                .setLevel(rootLevel);
    }

    private void record(HttpExchange exchange) throws java.io.IOException {
        received.add(new Received(
                exchange.getRequestURI().getPath(),
                exchange.getRequestHeaders().getFirst("Authorization"),
                exchange.getRequestHeaders().getFirst("Content-Type"),
                new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
    }

    private static void respond(HttpExchange exchange, int status, String body) throws java.io.IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private URI base() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort());
    }

    private FcmPushSender sender() throws Exception {
        return sender(Duration.ofSeconds(3));
    }

    /** Envoie les en-têtes et le début du corps, puis bloque sans fermer la réponse (remarque Codex, P1). */
    private static void stall(HttpExchange exchange) throws java.io.IOException {
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, 0);
        exchange.getResponseBody().write("{\"".getBytes(StandardCharsets.UTF_8));
        exchange.getResponseBody().flush();
        try {
            Thread.sleep(10_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        exchange.close();
    }

    private FcmPushSender sender(Duration readTimeout) throws Exception {
        String pem = "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                        .encodeToString(keys.getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----\n";
        Path file = directory.resolve("compte-de-service.json");
        Files.writeString(
                file,
                JSON.writeValueAsString(Map.of(
                        "type", "service_account",
                        "client_email", "fidju@projet-fictif.example",
                        "private_key", pem,
                        "token_uri", base() + "/token")));
        GoogleServiceAccount account = GoogleServiceAccount.load(file, clock);
        return new FcmPushSender(
                FcmPushSender.httpClient(Duration.ofSeconds(2)), account, base(), "projet-fictif", readTimeout);
    }

    private static PushMessage message() {
        return new PushMessage(DEVICE_TOKEN, TITLE, BODY, Map.of("rideId", "00000000-0000-0000-0000-000000000001", "status", "ACCEPTEE"));
    }

    @Test
    void sendsAWellFormedRequestWithAVerifiableAssertion() throws Exception {
        assertThat(sender().send(message())).isEqualTo(PushOutcome.SENT);

        assertThat(received).hasSize(2);
        Received tokenCall = received.get(0);
        assertThat(tokenCall.contentType()).isEqualTo("application/x-www-form-urlencoded");
        Map<String, String> form = form(tokenCall.body());
        assertThat(form).containsEntry("grant_type", "urn:ietf:params:oauth:grant-type:jwt-bearer");
        String[] jwt = form.get("assertion").split("\\.");
        assertThat(jwt).hasSize(3);
        JsonNode header = JSON.readTree(Base64.getUrlDecoder().decode(jwt[0]));
        JsonNode claims = JSON.readTree(Base64.getUrlDecoder().decode(jwt[1]));
        assertThat(header.get("alg").asText()).isEqualTo("RS256");
        assertThat(claims.get("iss").asText()).isEqualTo("fidju@projet-fictif.example");
        assertThat(claims.get("scope").asText()).isEqualTo(GoogleServiceAccount.SCOPE);
        assertThat(claims.get("aud").asText()).isEqualTo(base() + "/token");
        assertThat(claims.get("iat").asLong()).isEqualTo(now.getEpochSecond());
        assertThat(claims.get("exp").asLong()).isEqualTo(now.getEpochSecond() + 3600);
        Signature verifier = Signature.getInstance("SHA256withRSA");
        verifier.initVerify(keys.getPublic());
        verifier.update((jwt[0] + "." + jwt[1]).getBytes(StandardCharsets.US_ASCII));
        assertThat(verifier.verify(Base64.getUrlDecoder().decode(jwt[2]))).isTrue();

        Received sendCall = received.get(1);
        assertThat(sendCall.path()).isEqualTo("/v1/projects/projet-fictif/messages:send");
        assertThat(sendCall.authorization()).isEqualTo("Bearer " + ACCESS_TOKEN);
        assertThat(sendCall.contentType()).startsWith("application/json");
        JsonNode body = JSON.readTree(sendCall.body());
        assertThat(body.at("/message/token").asText()).isEqualTo(DEVICE_TOKEN);
        assertThat(body.at("/message/notification/title").asText()).isEqualTo(TITLE);
        assertThat(body.at("/message/notification/body").asText()).isEqualTo(BODY);
        assertThat(body.at("/message/data/rideId").asText()).isEqualTo("00000000-0000-0000-0000-000000000001");
        assertThat(body.at("/message/data/status").asText()).isEqualTo("ACCEPTEE");
    }

    @Test
    void keepsTheAccessTokenUntilJustBeforeItExpiresThenAsksAgain() throws Exception {
        FcmPushSender sender = sender();

        sender.send(message());
        sender.send(message());
        assertThat(tokenRequests).hasValue(1);

        now = now.plusSeconds(3600 - 30); // moins d'une minute avant l'échéance : renouvelé
        sender.send(message());
        assertThat(tokenRequests).hasValue(2);
    }

    @Test
    void anUnregisteredTokenIsReportedInvalid() throws Exception {
        sendStatus = 404;
        sendResponse = "{\"error\":{\"code\":404,\"status\":\"NOT_FOUND\",\"details\":[{\"@type\":"
                + "\"type.googleapis.com/google.firebase.fcm.v1.FcmError\",\"errorCode\":\"UNREGISTERED\"}]}}";

        assertThat(sender().send(message())).isEqualTo(PushOutcome.INVALID_TOKEN);
    }

    @Test
    void anInvalidArgumentOnTheTokenIsReportedInvalid() throws Exception {
        sendStatus = 400;
        sendResponse = "{\"error\":{\"code\":400,\"status\":\"INVALID_ARGUMENT\",\"details\":[{\"@type\":"
                + "\"type.googleapis.com/google.rpc.BadRequest\",\"fieldViolations\":[{\"field\":\"message.token\"}]}]}}";

        assertThat(sender().send(message())).isEqualTo(PushOutcome.INVALID_TOKEN);
    }

    @Test
    void anInvalidArgumentOnAnotherFieldIsNotATokenProblem() throws Exception {
        sendStatus = 400;
        sendResponse = "{\"error\":{\"code\":400,\"status\":\"INVALID_ARGUMENT\",\"details\":[{\"@type\":"
                + "\"type.googleapis.com/google.rpc.BadRequest\",\"fieldViolations\":[{\"field\":\"message.data\"}]}]}}";

        assertThat(sender().send(message())).isEqualTo(PushOutcome.FAILED);
    }

    /** Un 404 sans le code UNREGISTERED (projet inconnu, mauvaise adresse) ne doit supprimer aucune installation. */
    @Test
    void aBareNotFoundIsAFailureNotAnInvalidToken() throws Exception {
        sendStatus = 404;
        sendResponse = "{\"error\":{\"code\":404,\"status\":\"NOT_FOUND\"}}";

        assertThat(sender().send(message())).isEqualTo(PushOutcome.FAILED);
    }

    @Test
    void otherRefusalsAndOutagesAreFailuresWithoutException() throws Exception {
        FcmPushSender sender = sender();
        for (int status : new int[] {400, 401, 403, 429, 500, 503}) {
            sendStatus = status;
            sendResponse = "{}";
            assertThat(sender.send(message())).as("statut %d", status).isEqualTo(PushOutcome.FAILED);
        }
        sendResponse = "pas du JSON";
        assertThat(sender.send(message())).isEqualTo(PushOutcome.FAILED);
    }

    @Test
    void aRefusedAuthenticationForgetsTheAccessToken() throws Exception {
        FcmPushSender sender = sender();
        sender.send(message());
        sendStatus = 401;
        sender.send(message());
        sendStatus = 200;
        sender.send(message());

        assertThat(tokenRequests).hasValue(2);
    }

    @Test
    void aFailingTokenEndpointIsAFailure() throws Exception {
        tokenStatus = 500;

        assertThat(sender().send(message())).isEqualTo(PushOutcome.FAILED);
        assertThat(received).extracting(Received::path).containsExactly("/token");
    }

    @Test
    void aSendResponseWhoseBodyStallsIsCutAtTheDeadline() throws Exception {
        server.removeContext("/v1/projects/projet-fictif/messages:send");
        server.createContext("/v1/projects/projet-fictif/messages:send", FcmPushSenderTests::stall);
        FcmPushSender sender = sender(Duration.ofMillis(500));

        long start = System.nanoTime();
        PushOutcome outcome = sender.send(message());
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertThat(outcome).isEqualTo(PushOutcome.FAILED);
        assertThat(elapsed).isLessThan(Duration.ofSeconds(3));
    }

    @Test
    void aTokenResponseWhoseBodyStallsIsCutAtTheDeadline() throws Exception {
        server.removeContext("/token");
        server.createContext("/token", FcmPushSenderTests::stall);
        FcmPushSender sender = sender(Duration.ofMillis(500));

        long start = System.nanoTime();
        PushOutcome outcome = sender.send(message());
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertThat(outcome).isEqualTo(PushOutcome.FAILED);
        assertThat(elapsed).isLessThan(Duration.ofSeconds(3));
    }

    @Test
    void anUnreachableServerIsAFailureWithoutException() throws Exception {
        FcmPushSender sender = sender();
        server.stop(0);

        assertThatCode(() -> assertThat(sender.send(message())).isEqualTo(PushOutcome.FAILED))
                .doesNotThrowAnyException();
    }

    @Test
    void logsNeverShowTheTokenTheTextTheKeyOrTheAccessToken(CapturedOutput output) throws Exception {
        FcmPushSender sender = sender();
        sender.send(message());
        sendStatus = 404;
        sendResponse = "{\"error\":{\"code\":404,\"details\":[{\"errorCode\":\"UNREGISTERED\"}],\"message\":\""
                + DEVICE_TOKEN + "\"}}";
        sender.send(message());
        sendStatus = 500;
        sender.send(message());

        String privateKey = Base64.getEncoder().encodeToString(keys.getPrivate().getEncoded());
        assertThat(output.getAll())
                .doesNotContain(DEVICE_TOKEN)
                .doesNotContain(TITLE)
                .doesNotContain(BODY)
                .doesNotContain(ACCESS_TOKEN)
                .doesNotContain(privateKey.substring(0, 40))
                .doesNotContain("Bearer")
                .doesNotContain("assertion");
        assertThat(message().toString()).doesNotContain(DEVICE_TOKEN).doesNotContain(TITLE);
        assertThat(sender.toString()).doesNotContain(DEVICE_TOKEN);
    }

    @Test
    void anUnreadableOrIncompleteCredentialsFileIsRefusedWithAFixedMessage() throws Exception {
        Path missing = directory.resolve("absent.json");
        assertThat(org.junit.jupiter.api.Assertions.assertThrows(
                        IllegalStateException.class, () -> GoogleServiceAccount.load(missing, clock)))
                .hasMessageNotContaining("absent.json");

        Path incomplete = directory.resolve("incomplet.json");
        Files.writeString(incomplete, "{\"client_email\":\"secret-fictif@example\"}");
        assertThat(org.junit.jupiter.api.Assertions.assertThrows(
                        IllegalStateException.class, () -> GoogleServiceAccount.load(incomplete, clock)))
                .hasMessageNotContaining("secret-fictif");

        Path badKey = directory.resolve("cle.json");
        Files.writeString(
                badKey,
                "{\"client_email\":\"a@b\",\"private_key\":\"-----BEGIN PRIVATE KEY-----\\nAAAA\\n-----END PRIVATE KEY-----\"}");
        assertThat(org.junit.jupiter.api.Assertions.assertThrows(
                        IllegalStateException.class, () -> GoogleServiceAccount.load(badKey, clock)))
                .hasMessageContaining("invalide");
    }

    private static Map<String, String> form(String body) {
        Map<String, String> fields = new java.util.HashMap<>();
        for (String pair : body.split("&")) {
            String[] kv = pair.split("=", 2);
            fields.put(URLDecoder.decode(kv[0], StandardCharsets.UTF_8), URLDecoder.decode(kv[1], StandardCharsets.UTF_8));
        }
        return fields;
    }
}
