package sn.fidju.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Adaptateur HTTP de Wave face à un serveur local : aucune requête ne sort, clé fictive. */
class HttpWaveCheckoutGatewayTests {

    private static final String API_KEY = "fausse-cle";
    private static final UUID PAYMENT = UUID.fromString("0190d0a0-0000-7000-8000-000000000a01");
    private static final String SESSION = "{\"id\":\"cos-test-1\",\"wave_launch_url\":\"https://pay.wave.invalid/c/1\","
            + "\"when_expires\":\"2026-12-28T10:30:00Z\"}";

    private final List<String> received = new ArrayList<>();
    private HttpServer server;
    private volatile int status = 200;
    private volatile String response = SESSION;
    private volatile long delayMillis;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            synchronized (received) {
                received.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath() + " "
                        + exchange.getRequestHeaders().getFirst("Authorization") + " "
                        + exchange.getRequestHeaders().getFirst("Idempotency-Key") + " " + body);
            }
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private HttpWaveCheckoutGateway gateway() {
        return new HttpWaveCheckoutGateway(new WaveCheckoutProperties(
                "wave",
                "http://127.0.0.1:" + server.getAddress().getPort(),
                API_KEY,
                "https://exemple.invalid/succes",
                "https://exemple.invalid/echec",
                Duration.ofSeconds(1),
                Duration.ofSeconds(1),
                Duration.ofMinutes(30)));
    }

    @Test
    void createsASessionWithTheIntegerAmountAndTheInternalPaymentId() {
        WaveCheckoutGateway.Session session = gateway().createSession(PAYMENT, 500);

        assertThat(session.id()).isEqualTo("cos-test-1");
        assertThat(session.launchUrl()).isEqualTo("https://pay.wave.invalid/c/1");
        assertThat(session.expiresAt()).isEqualTo(Instant.parse("2026-12-28T10:30:00Z"));
        assertThat(received).containsExactly("POST /v1/checkout/sessions Bearer " + API_KEY + " " + PAYMENT
                + " {\"amount\":\"500\",\"currency\":\"XOF\",\"client_reference\":\"" + PAYMENT
                + "\",\"success_url\":\"https://exemple.invalid/succes\","
                + "\"error_url\":\"https://exemple.invalid/echec\"}");
        assertThat(session.toString()).doesNotContain("cos-test-1", "https://");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", ",\"when_expires\":null", ",\"when_expires\":\"\"", ",\"when_expires\":\"demain\""})
    void aMissingOrUnreadableExpiryIsLeftToTheCore(String expiry) {
        response = "{\"id\":\"cos-test-1\",\"wave_launch_url\":\"https://pay.wave.invalid/c/1\"" + expiry + "}";

        assertThat(gateway().createSession(PAYMENT, 500).expiresAt()).isNull();
    }

    @ParameterizedTest
    @ValueSource(ints = {302, 400, 401, 500})
    void aRefusalIsAProviderErrorWithoutTheBodyNorTheKey(int refused) {
        status = refused;
        response = "{\"message\":\"detail-du-fournisseur\"}";

        assertThatThrownBy(() -> gateway().createSession(PAYMENT, 500))
                .isInstanceOf(PaymentProviderException.class)
                .hasMessageContaining(Integer.toString(refused))
                .hasMessageNotContaining("detail-du-fournisseur")
                .hasMessageNotContaining(API_KEY);
    }

    @Test
    void aSlowProviderIsCutAtTheDeadline() {
        delayMillis = 5_000;
        long start = System.nanoTime();

        assertThatThrownBy(() -> gateway().createSession(PAYMENT, 500)).isInstanceOf(PaymentProviderException.class);

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(4));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "pas du JSON",
        "{}",
        "{\"id\":\"cos-1\"}",
        "{\"id\":\"cos-1\",\"wave_launch_url\":\"http://pay.wave.invalid/c/1\"}"
    })
    void anUnusableAnswerIsAProviderError(String unusable) {
        response = unusable;

        assertThatThrownBy(() -> gateway().createSession(PAYMENT, 500)).isInstanceOf(PaymentProviderException.class);
    }
}
