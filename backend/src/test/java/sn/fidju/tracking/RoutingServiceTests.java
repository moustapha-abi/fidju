package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import sn.fidju.shared.GeoPoint;
import sn.fidju.tracking.RoutingService.RouteEstimate;

/**
 * Service d'itinéraires : faux fournisseur, lecture de la réponse d'OSRM, appel HTTP contre un serveur local de test
 * (aucun OSRM réel) et validation des paramètres. Positions fictives.
 */
class RoutingServiceTests {

    private static final GeoPoint FROM = new GeoPoint(12.560123, -16.270456);
    private static final GeoPoint TO = new GeoPoint(12.570321, -16.280654);
    private static final ObjectMapper JSON = new ObjectMapper();

    private HttpServer server;
    private volatile int status = 200;
    private volatile String body = "{}";
    private final List<String> requested = new ArrayList<>();

    @BeforeEach
    void localServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            synchronized (requested) {
                requested.add(exchange.getRequestURI().toString());
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        try {
            server.stop(0);
        } catch (RuntimeException alreadyStopped) {
            // Un test a déjà arrêté le serveur pour simuler une panne.
        }
    }

    private OsrmRoutingService osrm(String path) {
        OsrmProperties properties = new OsrmProperties(
                "http://127.0.0.1:" + server.getAddress().getPort() + path, Duration.ofSeconds(1), Duration.ofSeconds(2));
        return new OsrmRoutingService(
                OsrmRoutingConfiguration.restClient(properties), OsrmRoutingConfiguration.validate(properties));
    }

    // ---------------------------------------------------------------- faux fournisseur

    @Test
    void theFakeProviderGivesALongerTimeForAFartherPointAndZeroForTheSamePoint() {
        FakeRoutingService fake = new FakeRoutingService();

        RouteEstimate same = fake.route(FROM, FROM);
        RouteEstimate near = fake.route(FROM, new GeoPoint(12.561123, -16.270456));
        RouteEstimate far = fake.route(FROM, TO);

        assertThat(same).isEqualTo(new RouteEstimate(0, 0));
        assertThat(near.durationSeconds()).isPositive().isLessThan(far.durationSeconds());
        assertThat(near.distanceMeters()).isBetween(100, 120);
        assertThat(far.distanceMeters()).isGreaterThan(near.distanceMeters());
    }

    // ---------------------------------------------------------------- lecture de la réponse OSRM

    @Test
    void anOkResponseGivesTheRoundedUpDurationAndTheRoundedDistance() throws Exception {
        RouteEstimate estimate = OsrmRoutingService.parse(JSON.readTree(
                "{\"code\":\"Ok\",\"routes\":[{\"duration\":123.2,\"distance\":456.6}],\"waypoints\":[]}"));

        assertThat(estimate).isEqualTo(new RouteEstimate(124, 457));
    }

    @Test
    void everyOtherResponseIsUnavailableNotAZeroEta() throws Exception {
        for (String response : List.of(
                "{\"code\":\"NoRoute\",\"message\":\"Impossible Route between points\"}",
                "{\"code\":\"Ok\",\"routes\":[]}",
                "{\"code\":\"Ok\",\"routes\":[{\"duration\":\"x\",\"distance\":1}]}",
                "{\"code\":\"Ok\",\"routes\":[{\"duration\":-1,\"distance\":1}]}",
                "{\"code\":\"Ok\",\"routes\":[{\"duration\":1e20,\"distance\":1}]}",
                "{}")) {
            assertThatThrownBy(() -> OsrmRoutingService.parse(JSON.readTree(response)))
                    .as(response)
                    .isInstanceOf(RoutingUnavailableException.class);
        }
        assertThatThrownBy(() -> OsrmRoutingService.parse(null)).isInstanceOf(RoutingUnavailableException.class);
    }

    // ---------------------------------------------------------------- appel HTTP

    @Test
    void theRouteIsRequestedLongitudeFirstWithoutGeometry() {
        body = "{\"code\":\"Ok\",\"routes\":[{\"duration\":60.0,\"distance\":300.0}]}";

        RouteEstimate estimate = osrm("").route(FROM, TO);

        assertThat(estimate).isEqualTo(new RouteEstimate(60, 300));
        assertThat(requested).containsExactly(
                "/route/v1/driving/-16.270456,12.560123;-16.280654,12.570321?overview=false");
    }

    @Test
    void aBaseAddressWithATrailingSlashOrAPathIsHandled() {
        body = "{\"code\":\"Ok\",\"routes\":[{\"duration\":1,\"distance\":1}]}";

        osrm("/").route(FROM, TO);
        osrm("/osrm/").route(FROM, TO);

        assertThat(requested).containsExactly(
                "/route/v1/driving/-16.270456,12.560123;-16.280654,12.570321?overview=false",
                "/osrm/route/v1/driving/-16.270456,12.560123;-16.280654,12.570321?overview=false");
    }

    @Test
    void anErrorStatusAndAnUnreachableServerAreUnavailableWithoutCoordinatesInTheMessage() {
        status = 500;
        OsrmRoutingService failing = osrm("");

        assertThatThrownBy(() -> failing.route(FROM, TO))
                .isInstanceOf(RoutingUnavailableException.class)
                .satisfies(error -> assertThat(String.valueOf(error.getMessage()) + error.getCause())
                        .doesNotContain("12.560123")
                        .doesNotContain("16.270456"));

        server.stop(0);
        assertThatThrownBy(() -> failing.route(FROM, TO))
                .isInstanceOf(RoutingUnavailableException.class)
                .satisfies(error -> assertThat(String.valueOf(error.getMessage()) + error.getCause())
                        .doesNotContain("12.560123")
                        .doesNotContain("16.270456"));
    }

    // ---------------------------------------------------------------- paramètres

    @Test
    void theBaseAddressIsRequiredAbsoluteHttpWithoutCredentialsAndTheTimeoutsPositive() {
        Duration ok = Duration.ofSeconds(1);
        for (String invalid : new String[] {null, "", "  ", "osrm:5000", "ftp://osrm", "http://user:secret@osrm:5000",
                "http://", "not a url"}) {
            assertThatThrownBy(() -> OsrmRoutingConfiguration.validate(new OsrmProperties(invalid, ok, ok)))
                    .as(String.valueOf(invalid))
                    .isInstanceOf(IllegalStateException.class)
                    .satisfies(error -> assertThat(error.getMessage()).doesNotContain("secret"));
        }
        assertThatThrownBy(() -> OsrmRoutingConfiguration.validate(
                        new OsrmProperties("http://osrm:5000", Duration.ZERO, ok)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("connect-timeout");
        assertThatThrownBy(() -> OsrmRoutingConfiguration.validate(
                        new OsrmProperties("http://osrm:5000", ok, Duration.ofSeconds(-1))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("read-timeout");
        assertThat(OsrmRoutingConfiguration.validate(new OsrmProperties("https://osrm.example:5000", ok, ok)))
                .isEqualTo(URI.create("https://osrm.example:5000"));
    }
}
