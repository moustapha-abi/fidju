package sn.fidju.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import sn.fidju.account.LoginCode;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/**
 * Adaptateur LAfricaMobile contre un faux serveur HTTP local (serveur du JDK) : corps JSON envoyé, réponses, échecs, et
 * absence du code, du numéro en clair et du mot de passe dans les journaux (même en {@code DEBUG}) et dans les
 * exceptions. Sans contexte Spring, sans appel réseau réel.
 */
@ExtendWith(OutputCaptureExtension.class)
class LafricaMobileSmsGatewayTests {

    private static final String ACCOUNT = "compte-factice";
    private static final String PASSWORD = "mot-de-passe-factice-7731";
    private static final String CODE = "90817263";
    private static final String NUMBER = "+221770000301";

    private static final ObjectMapper JSON = new ObjectMapper();

    private final List<Received> received = new CopyOnWriteArrayList<>();
    private final AtomicInteger status = new AtomicInteger(200);
    private volatile String responseBody = "12345666";
    private volatile long delayMillis = 0;
    /** Si non nul, la réponse porte un en-tête {@code Location} vers cette adresse. */
    private volatile String redirectTo;
    /** Au compte-gouttes : nombre d'octets du corps envoyés un à un, et pause entre deux octets. */
    private volatile int dripBytes = 0;
    private volatile long dripPauseMillis = 0;

    private HttpServer server;
    private Level rootLevel;

    private record Received(String method, String contentType, String body) {}

    @BeforeEach
    void startServer() throws Exception {
        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
        rootLevel = context.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).getLevel();
        context.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).setLevel(Level.DEBUG);

        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/api", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            received.add(new Received(
                    exchange.getRequestMethod(), exchange.getRequestHeaders().getFirst("Content-Type"), body));
            if (delayMillis > 0) {
                try {
                    Thread.sleep(delayMillis);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (dripBytes > 0) {
                // En-têtes tout de suite, puis un octet à la fois, sans jamais dépasser le délai entre deux lectures.
                exchange.getResponseHeaders().add("Content-Type", "text/plain");
                exchange.sendResponseHeaders(200, dripBytes);
                try {
                    for (int i = 0; i < dripBytes; i++) {
                        exchange.getResponseBody().write('1');
                        exchange.getResponseBody().flush();
                        Thread.sleep(dripPauseMillis);
                    }
                } catch (java.io.IOException | InterruptedException e) {
                    // Le client a abandonné : fin normale du test.
                } finally {
                    exchange.close();
                }
                return;
            }
            byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/plain");
            if (redirectTo != null) {
                exchange.getResponseHeaders().add("Location", redirectTo);
            }
            exchange.sendResponseHeaders(status.get(), bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                exchange.getResponseBody().write(bytes);
            }
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
        ((LoggerContext) LoggerFactory.getILoggerFactory())
                .getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME)
                .setLevel(rootLevel);
    }

    private String apiUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/api";
    }

    private static LafricaMobileProperties properties(String apiUrl, Duration readTimeout) {
        return new LafricaMobileProperties(apiUrl, ACCOUNT, PASSWORD, "Fidju", Duration.ofSeconds(2), readTimeout);
    }

    private LafricaMobileSmsGateway gateway(String apiUrl, Duration readTimeout) {
        LafricaMobileProperties properties = properties(apiUrl, readTimeout);
        return new LafricaMobileSmsGateway(
                LafricaMobileSmsConfiguration.httpClient(properties), URI.create(apiUrl), properties);
    }

    private LafricaMobileSmsGateway gateway() {
        return gateway(apiUrl(), Duration.ofSeconds(5));
    }

    private void send(LafricaMobileSmsGateway gateway) {
        gateway.sendLoginCode(PhoneNumber.of(NUMBER), new LoginCode(CODE), Language.FR);
    }

    @Test
    void sendsTheExpectedJsonBody() throws Exception {
        send(gateway());

        assertThat(received).hasSize(1);
        Received request = received.get(0);
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.contentType()).startsWith("application/json");
        Map<String, String> body = JSON.readValue(request.body(), new TypeReference<>() {});
        // Exactement ces cinq champs : ni ret_url ni ret_id (pas d'accusé de réception dans cette version).
        assertThat(body)
                .containsOnlyKeys("accountid", "password", "sender", "text", "to")
                .containsEntry("accountid", ACCOUNT)
                .containsEntry("password", PASSWORD)
                .containsEntry("sender", "Fidju")
                .containsEntry("to", NUMBER)
                .containsEntry("text", "Votre code FIDJU : " + CODE + ". Ne le donnez a personne.");
        assertThat(SmsAlphabet.isSendable(body.get("text"))).isTrue();
    }

    @Test
    void senderComesFromTheProperties() throws Exception {
        LafricaMobileProperties properties = new LafricaMobileProperties(
                apiUrl(), ACCOUNT, PASSWORD, "Autre", Duration.ofSeconds(2), Duration.ofSeconds(5));
        new LafricaMobileSmsGateway(
                        LafricaMobileSmsConfiguration.httpClient(properties), URI.create(apiUrl()), properties)
                .sendLoginCode(PhoneNumber.of(NUMBER), new LoginCode(CODE), null);

        Map<String, String> body = JSON.readValue(received.get(0).body(), new TypeReference<>() {});
        assertThat(body).containsEntry("sender", "Autre");
    }

    @Test
    void numericIdentifierIsASuccessAndOnlyTheMaskedNumberAndTheIdentifierAreLogged(CapturedOutput output) {
        responseBody = "12345666\n";

        assertThatCode(() -> send(gateway())).doesNotThrowAnyException();

        assertThat(output.getAll()).contains("12345666").contains("+221*******01");
        assertNothingSensitive(output.getAll());
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 403, 404, 429, 500, 502, 503, 301, 302})
    void anyNon2xxStatusIsAFailure(int httpStatus, CapturedOutput output) {
        status.set(httpStatus);

        assertFailure(() -> send(gateway()), output);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "OK", "ERROR", "-12", "12.5", "123abc", "{\"id\": 12345}", "12345 12345"})
    void aBodyWithoutANumericIdentifierIsAFailure(String body, CapturedOutput output) {
        responseBody = body;

        assertFailure(() -> send(gateway()), output);
    }

    @Test
    void aVeryLongBodyIsAFailureAndIsNotRepeated(CapturedOutput output) {
        responseBody = "1".repeat(10_000);

        assertFailure(() -> send(gateway()), output);
        assertThat(output.getAll()).doesNotContain("1".repeat(100));
    }

    @Test
    void aResponseBodyThatEchoesSecretsDoesNotLeak(CapturedOutput output) {
        status.set(500);
        responseBody = "erreur pour " + NUMBER + " code " + CODE + " mot de passe " + PASSWORD;

        assertFailure(() -> send(gateway()), output);
        assertThat(output.getAll()).doesNotContain("erreur pour");
    }

    @Test
    void aSlowServerIsAFailure(CapturedOutput output) {
        delayMillis = 1_500;

        assertFailure(() -> send(gateway(apiUrl(), Duration.ofMillis(300))), output);
    }

    @Test
    void aRefusedConnectionIsAFailure(CapturedOutput output) {
        String url = apiUrl();
        server.stop(0);

        assertFailure(() -> send(gateway(url, Duration.ofSeconds(2))), output);
    }

    @Test
    void debugAndTraceLogsNeverShowTheBodySecrets(CapturedOutput output) {
        // Portée : depuis le passage au client du JDK (#442), le journal DEBUG de Spring (« Writing [corps] ») n'est plus
        // en jeu ; on vérifie que, racine en TRACE, aucun secret du corps ni du texte n'est écrit par l'adaptateur ni par
        // le client. Les propriétés JVM de débogage du client du JDK ne sont pas posées ici (voir README).
        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
        context.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).setLevel(Level.TRACE);

        send(gateway());

        // Preuve positive : l'envoi a bien eu lieu et a été journalisé (numéro masqué, identifiant d'envoi).
        assertThat(output.getAll()).contains("+221*******01").contains("12345666");
        assertNothingSensitive(output.getAll());
        assertThat(output.getAll()).doesNotContain(ACCOUNT).doesNotContain("Ne le donnez a personne");
    }

    @Test
    void aBodyDrippedByteByByteIsCutAtTheOverallDeadline(CapturedOutput output) {
        // 40 octets, un toutes les 100 ms : jamais plus de 100 ms entre deux lectures (sous le délai), mais 4 s au
        // total, contre une échéance de 1 s.
        dripBytes = 40;
        dripPauseMillis = 100;

        long start = System.nanoTime();
        assertFailure(() -> send(gateway(apiUrl(), Duration.ofSeconds(1))), output);

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(2_500));
    }

    @Test
    void headersArrivingLateAreCutAtTheOverallDeadline(CapturedOutput output) {
        delayMillis = 3_000;

        long start = System.nanoTime();
        assertFailure(() -> send(gateway(apiUrl(), Duration.ofMillis(500))), output);

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(2_000));
    }

    @Test
    void aSafetyEscalationDrippedByteByByteIsCutAtTheOverallDeadline(CapturedOutput output) {
        dripBytes = 40;
        dripPauseMillis = 100;

        long start = System.nanoTime();
        assertFailure(
                () -> gateway(apiUrl(), Duration.ofSeconds(1))
                        .sendSafetyEscalation(PhoneNumber.of(NUMBER), ESCALATION_TEXT),
                output);

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(2_500));
    }

    @Test
    void propertiesToStringNeverShowsThePasswordNorTheAccount() {
        String text = properties("https://exemple.invalid/api", Duration.ofSeconds(5)).toString();

        assertThat(text).doesNotContain(PASSWORD).doesNotContain(ACCOUNT).contains("password=***").contains("Fidju");
        assertThat(new LafricaMobileProperties(null, null, null, null, null, null).toString())
                .contains("password=absent");
    }

    // --- SMS de course (L1-NOT-01, partie 3)

    private static final String RIDE_TEXT = "Course acceptee. Votre chauffeur est en route.";

    private void sendRideStep(LafricaMobileSmsGateway gateway) {
        gateway.sendRideStep(PhoneNumber.of(NUMBER), RIDE_TEXT);
    }

    private static void assertNoNumberNoText(String text) {
        assertThat(text).doesNotContain(NUMBER).doesNotContain("770000301").doesNotContain(RIDE_TEXT).doesNotContain(PASSWORD);
    }

    @Test
    void rideStepSendsTheTextAndTheNumberAndLogsNeitherInClear(CapturedOutput output) throws Exception {
        sendRideStep(gateway());

        assertThat(received).hasSize(1);
        Map<String, String> body = JSON.readValue(received.get(0).body(), new TypeReference<>() {});
        assertThat(body)
                .containsOnlyKeys("accountid", "password", "sender", "text", "to")
                .containsEntry("sender", "Fidju")
                .containsEntry("to", NUMBER)
                .containsEntry("text", RIDE_TEXT);
        assertThat(output.getAll()).contains("+221*******01").contains("12345666");
        assertNoNumberNoText(output.getAll());
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 500, 503, 302})
    void rideStepNon2xxIsAFailureWithoutNumberNorText(int httpStatus, CapturedOutput output) {
        status.set(httpStatus);

        Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(() -> sendRideStep(gateway()));

        assertThat(thrown).isInstanceOf(SmsDeliveryException.class).hasMessage(SmsDeliveryException.MESSAGE);
        assertThat(thrown.getCause()).isNull();
        assertNoNumberNoText(output.getAll());
    }

    @Test
    void rideStepSlowServerIsAFailureWithoutNumberNorText(CapturedOutput output) {
        delayMillis = 1_500;

        Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(
                () -> sendRideStep(gateway(apiUrl(), Duration.ofMillis(300))));

        assertThat(thrown).isInstanceOf(SmsDeliveryException.class).hasMessage(SmsDeliveryException.MESSAGE);
        assertNoNumberNoText(output.getAll());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Course acceptée.", "Votre tricycle est là", "Prix 100 €", "x[y]"})
    void rideStepTextOutsideTheAlphabetIsRefusedBeforeAnyHttpCall(String text, CapturedOutput output) {
        Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(
                () -> gateway().sendRideStep(PhoneNumber.of(NUMBER), text));

        assertThat(thrown).isInstanceOf(IllegalStateException.class);
        assertThat(received).isEmpty();
        assertThat(output.getAll()).doesNotContain(text).doesNotContain(NUMBER);
    }

    // --- SMS d'escalade d'une alerte de sécurité (L1-SAF-01, partie 2b-2b)

    private static final String ESCALATION_TEXT = new RideStepSmsTexts().safetyEscalation();

    @Test
    void safetyEscalationSendsTheFixedTextAndLogsNeitherTheNumberNorTheText(CapturedOutput output) throws Exception {
        gateway().sendSafetyEscalation(PhoneNumber.of(NUMBER), ESCALATION_TEXT);

        assertThat(received).hasSize(1);
        Map<String, String> body = JSON.readValue(received.get(0).body(), new TypeReference<>() {});
        assertThat(body)
                .containsOnlyKeys("accountid", "password", "sender", "text", "to")
                .containsEntry("sender", "Fidju")
                .containsEntry("to", NUMBER)
                .containsEntry("text", ESCALATION_TEXT);
        assertThat(output.getAll()).contains("+221*******01").contains("12345666");
        assertThat(output.getAll()).doesNotContain(NUMBER).doesNotContain(ESCALATION_TEXT).doesNotContain(PASSWORD);
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 500, 503})
    void safetyEscalationNon2xxIsAFailureWithoutNumberNorText(int httpStatus, CapturedOutput output) {
        status.set(httpStatus);

        Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(
                () -> gateway().sendSafetyEscalation(PhoneNumber.of(NUMBER), ESCALATION_TEXT));

        assertThat(thrown).isInstanceOf(SmsDeliveryException.class).hasMessage(SmsDeliveryException.MESSAGE);
        assertThat(thrown.getCause()).isNull();
        assertThat(output.getAll()).doesNotContain(NUMBER).doesNotContain(ESCALATION_TEXT).doesNotContain(PASSWORD);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Alerte non prise en charge é", "Prix 100 €", "x[y]"})
    void safetyEscalationTextOutsideTheAlphabetIsRefusedBeforeAnyHttpCall(String text, CapturedOutput output) {
        Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(
                () -> gateway().sendSafetyEscalation(PhoneNumber.of(NUMBER), text));

        assertThat(thrown).isInstanceOf(IllegalStateException.class);
        assertThat(received).isEmpty();
        assertThat(output.getAll()).doesNotContain(text).doesNotContain(NUMBER);
    }

    @ParameterizedTest
    @ValueSource(ints = {302, 307})
    void aRedirectIsNeverFollowedAndIsAFailure(int redirectStatus, CapturedOutput output) {
        AtomicInteger targetHits = new AtomicInteger();
        server.createContext("/other", exchange -> {
            targetHits.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            byte[] ok = "99999".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, ok.length);
            exchange.getResponseBody().write(ok);
            exchange.close();
        });
        redirectTo = "http://127.0.0.1:" + server.getAddress().getPort() + "/other";
        status.set(redirectStatus);

        assertFailure(() -> send(gateway()), output);

        assertThat(received).hasSize(1);
        assertThat(targetHits).hasValue(0);
    }

    @Test
    void anInterruptedThreadIsAFailureAndKeepsItsInterruptFlag(CapturedOutput output) {
        Thread.currentThread().interrupt();
        try {
            assertFailure(() -> send(gateway()), output);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            // Efface le drapeau (et le rend au test suivant propre).
            Thread.interrupted();
        }
    }

    private void assertFailure(Runnable call, CapturedOutput output) {
        Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(call::run);

        assertThat(thrown).isInstanceOf(SmsDeliveryException.class).hasMessage(SmsDeliveryException.MESSAGE);
        assertThat(thrown.getCause()).isNull();
        StringWriter trace = new StringWriter();
        thrown.printStackTrace(new PrintWriter(trace));
        assertNothingSensitive(trace.toString());
        assertNothingSensitive(output.getAll());
    }

    private static void assertNothingSensitive(String text) {
        assertThat(text).doesNotContain(CODE)
                .doesNotContain(NUMBER)
                // ADR 0062, décision 4 : ni le numéro ni le préfixe de l'opérateur, seulement +221 et les deux derniers chiffres.
                .doesNotContain("+22177")
                .doesNotContain("770000")
                .doesNotContain(PASSWORD)
                .doesNotContain(ACCOUNT)
                .doesNotContain(ESCALATION_TEXT);
    }
}
