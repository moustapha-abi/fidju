package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * L'attente minimale de {@code requestOtp} ne tient aucun fil du serveur (réserve R5, issue #516), sur un vrai Tomcat
 * réduit à 4 fils : 16 demandes simultanées, soit quatre fois plus que de fils, attendent 3 s (minimum d'essai) ; une
 * autre route du cœur (liste des comptes) est servie sans attendre. Avec un sommeil dans le fil de la requête, les 4
 * fils seraient pris pour 3 s : les 12 autres demandes ne pourraient même pas valider leur transaction avant la fin des
 * premières, et la liste des comptes attendrait un fil libre.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
            "fidju.anonymous-access.request-otp.per-ip-limit=100000",
            "fidju.anonymous-access.request-otp.per-ip-window=1h",
            "fidju.account.otp.global-sms-limit=100000",
            "fidju.account.otp.global-sms-window=1h",
            "fidju.account.otp.min-response-time=3s",
            "server.tomcat.threads.max=4",
            "server.tomcat.threads.min-spare=1"
        })
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class, OtpTestConfiguration.class})
class OtpRequestServerThreadsIntegrationTests {

    private static final int TOMCAT_THREADS = 4;
    private static final int PENDING = 4 * TOMCAT_THREADS;
    private static final Duration MINIMUM = Duration.ofSeconds(3);

    private final HttpClient client = HttpClient.newHttpClient();

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private CapturingOtpSender sms;

    @BeforeEach
    void reset() {
        jdbc.update("DELETE FROM fidju.otp_requests");
        jdbc.update("DELETE FROM fidju.otp_phone_states");
        jdbc.update("DELETE FROM fidju.account_idempotent_requests");
        sms.clear();
    }

    @Test
    void moreWaitingRequestsThanServerThreadsDoNotBlockAnotherRoute() throws Exception {
        // Échauffement (contexte, pool, sérialisation), hors du chronométrage : une demande et la liste des comptes.
        assertThat(send(otpRequest("+221770003099")).join().statusCode()).isEqualTo(202);
        assertThat(send(listUsers()).join().statusCode()).isEqualTo(200);
        jdbc.update("DELETE FROM fidju.account_idempotent_requests");

        List<CompletableFuture<Timed>> pending = new ArrayList<>();
        for (int i = 0; i < PENDING; i++) {
            pending.add(timed(otpRequest(String.format("+2217700030%02d", i))));
        }

        // Les 16 demandes ont validé leur transaction (réponses mémorisées visibles) : elles sont toutes dans leur
        // attente, bien avant la fin du minimum. Sans cela, seules 4 (une par fil) seraient arrivées jusque-là.
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(MINIMUM.toMillis() / 2 + 500);
        while (storedResponses() < PENDING && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertThat(storedResponses())
                .as("demandes validées et en attente, plus nombreuses que les fils du serveur")
                .isEqualTo(PENDING);
        assertThat(pending).as("aucune demande n'a fini son attente").noneMatch(CompletableFuture::isDone);

        // Autre route : servie sans attendre, pendant que les 16 demandes attendent.
        long routeStart = System.nanoTime();
        HttpResponse<String> other = send(listUsers()).get(10, TimeUnit.SECONDS);
        Duration routeTime = Duration.ofNanos(System.nanoTime() - routeStart);
        assertThat(other.statusCode()).isEqualTo(200);
        assertThat(routeTime).as("route servie pendant l'attente des demandes").isLessThan(MINIMUM.dividedBy(2));
        assertThat(pending).as("les demandes attendent encore").noneMatch(CompletableFuture::isDone);

        // Chaque demande finit en 202, après au moins le minimum.
        for (CompletableFuture<Timed> call : pending) {
            Timed done = call.get(30, TimeUnit.SECONDS);
            assertThat(done.status()).isEqualTo(202);
            assertThat(done.elapsed()).isGreaterThanOrEqualTo(MINIMUM.minusMillis(100));
        }
    }

    private int storedResponses() {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM fidju.account_idempotent_requests", Integer.class);
        return count == null ? 0 : count;
    }

    private record Timed(int status, Duration elapsed) {}

    private CompletableFuture<Timed> timed(HttpRequest request) {
        long begin = System.nanoTime();
        return send(request).thenApply(response -> new Timed(response.statusCode(), Duration.ofNanos(System.nanoTime() - begin)));
    }

    private CompletableFuture<HttpResponse<String>> send(HttpRequest request) {
        return client.sendAsync(request, BodyHandlers.ofString());
    }

    private HttpRequest otpRequest(String phone) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/auth/otp/requests"))
                .header("Content-Type", "application/json")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .POST(BodyPublishers.ofString("{\"phoneNumber\":\"" + phone + "\"}"))
                .build();
    }

    private HttpRequest listUsers() {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/admin/users"))
                .header(
                        "Authorization",
                        TestTokens.tokenFor("ADMIN")
                                .subject(UUID.randomUUID().toString())
                                .bearer())
                .GET()
                .build();
    }
}
