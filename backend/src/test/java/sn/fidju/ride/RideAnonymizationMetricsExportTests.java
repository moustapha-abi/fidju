package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.protobuf.InvalidProtocolBufferException;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceRequest;
import io.opentelemetry.proto.metrics.v1.Metric;
import io.opentelemetry.proto.metrics.v1.ResourceMetrics;
import io.opentelemetry.proto.metrics.v1.ScopeMetrics;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import sn.fidju.TestDatabaseConfiguration;

/**
 * Collecte des mesures (issue #832, partie A) : les mesures de l'anonymisation partent en OTLP vers un collecteur, ici
 * un serveur HTTP local, sans route Actuator de plus sur le port applicatif. La santé reste couverte par
 * {@code HealthEndpointTests}.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureObservability(tracing = false)
@Import(TestDatabaseConfiguration.class)
class RideAnonymizationMetricsExportTests {

    private static final List<byte[]> RECEIVED = new CopyOnWriteArrayList<>();
    private static final HttpServer COLLECTOR = startCollector();

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private MeterRegistry meters;

    @Autowired
    private RideAnonymization anonymization;

    @DynamicPropertySource
    static void export(DynamicPropertyRegistry registry) {
        registry.add("management.otlp.metrics.export.enabled", () -> "true");
        registry.add("management.otlp.metrics.export.step", () -> "1s");
        registry.add(
                "management.otlp.metrics.export.url",
                () -> "http://127.0.0.1:" + COLLECTOR.getAddress().getPort() + "/v1/metrics");
    }

    @AfterAll
    static void stopCollector() {
        COLLECTOR.stop(0);
    }

    @Test
    void anonymizationMetersReachTheCollectorAndNothingElseThanFidju()
            throws InterruptedException, InvalidProtocolBufferException {
        // Une passe réussie donne une valeur à last.success. Le compteur des échecs n'existe qu'après un échec : il est
        // créé ici sous son nom (son alimentation est prouvée par RideAnonymizationMetricsTests).
        anonymization.anonymizeOnSchedule();
        meters.counter("fidju.ride.anonymization.failures", "constraint", "essai").increment();

        // Les noms et les étiquettes figurent en clair dans le message protobuf. « essai » prouve la présence du
        // compteur des échecs, dont le nom est aussi le début de celui de la jauge failures.consecutive.
        List<String> expected = List.of(
                "essai",
                "fidju.ride.anonymization.failures",
                "fidju.ride.anonymization.rides",
                "fidju.ride.anonymization.failures.consecutive",
                "fidju.ride.anonymization.last.success");
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (RECEIVED.stream()
                .map(body -> new String(body, StandardCharsets.ISO_8859_1))
                .noneMatch(body -> expected.stream().allMatch(body::contains))) {
            assertThat(System.nanoTime()).as("envoi OTLP reçu avec les quatre mesures").isLessThan(deadline);
            Thread.sleep(200);
        }

        List<String> sent = new ArrayList<>();
        for (byte[] body : RECEIVED) {
            for (ResourceMetrics resource : ExportMetricsServiceRequest.parseFrom(body).getResourceMetricsList()) {
                for (ScopeMetrics scope : resource.getScopeMetricsList()) {
                    for (Metric metric : scope.getMetricsList()) {
                        sent.add(metric.getName());
                    }
                }
            }
        }
        assertThat(sent).isNotEmpty().allSatisfy(name -> assertThat(name).startsWith("fidju."));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/actuator/prometheus", "/actuator/metrics"})
    void securityDeniesMetricsRoutesOnTheApplicationPort(String path) {
        ResponseEntity<String> response = http.getForEntity(path, String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(response.getBody()).doesNotContain("fidju.ride", "fidju_ride");
    }

    private static HttpServer startCollector() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
            server.createContext("/v1/metrics", exchange -> {
                boolean gzip = "gzip".equals(exchange.getRequestHeaders().getFirst("Content-Encoding"));
                try (InputStream body = gzip
                        ? new GZIPInputStream(exchange.getRequestBody())
                        : exchange.getRequestBody()) {
                    RECEIVED.add(body.readAllBytes());
                }
                exchange.sendResponseHeaders(200, -1);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
