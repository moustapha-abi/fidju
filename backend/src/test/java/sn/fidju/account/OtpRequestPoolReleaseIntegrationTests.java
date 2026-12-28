package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * L'attente minimale de {@code requestOtp} ne tient aucune connexion PostgreSQL : avec un pool réduit à 3 connexions et
 * 6 demandes simultanées en attente (minimum de 6 s, valeur d'essai), une autre route du cœur (liste des comptes, en
 * base) est servie sans attendre la fin de ces demandes. Marges larges : la route doit répondre en moins de la moitié
 * du minimum, alors qu'avec la connexion tenue pendant l'attente elle resterait bloquée jusqu'à son terme (délai de
 * prêt Hikari de 30 s).
 */
@SpringBootTest(
        properties = {
            "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
            "fidju.anonymous-access.request-otp.per-ip-limit=100000",
            "fidju.anonymous-access.request-otp.per-ip-window=1h",
            "fidju.account.otp.global-sms-limit=100000",
            "fidju.account.otp.global-sms-window=1h",
            "fidju.account.otp.min-response-time=6s",
            "spring.datasource.hikari.maximum-pool-size=3"
        })
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class, OtpTestConfiguration.class})
class OtpRequestPoolReleaseIntegrationTests {

    private static final int PENDING = 6;
    private static final Duration MINIMUM = Duration.ofSeconds(6);

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MutableClock clock;

    @Autowired
    private CapturingOtpSender sms;

    private final ExecutorService executor = Executors.newFixedThreadPool(PENDING);

    @BeforeEach
    void reset() {
        jdbc.update("DELETE FROM fidju.otp_requests");
        jdbc.update("DELETE FROM fidju.otp_phone_states");
        jdbc.update("DELETE FROM fidju.account_idempotent_requests");
        clock.set(OtpTestConfiguration.START);
        sms.clear();
    }

    @AfterEach
    void stop() {
        executor.shutdownNow();
        sms.clear();
    }

    @Test
    void anotherRouteIsServedWhilePendingRequestsWaitForTheirMinimumTime() throws Exception {
        // Échauffement (contexte, pool), hors du chronométrage.
        callOtp("+221770000990", UUID.randomUUID());
        assertThat(listUsers().getResponse().getStatus()).isEqualTo(200);

        List<Future<Integer>> pending = new ArrayList<>();
        long begin = System.nanoTime();
        for (int i = 0; i < PENDING; i++) {
            String phone = "+22177000100" + i;
            pending.add(executor.submit(() -> callOtp(phone, UUID.randomUUID()).getResponse().getStatus()));
        }
        // Les 6 demandes ont validé leur transaction (réponses mémorisées visibles) : elles sont dans leur attente.
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (storedResponses() < PENDING + 1 && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertThat(storedResponses()).as("demandes validées, en attente").isEqualTo(PENDING + 1);
        assertThat(pending).as("aucune demande n'a fini son attente").noneMatch(Future::isDone);

        // 6 demandes attendent pour 3 connexions : une autre route du cœur doit passer, vite.
        long routeStart = System.nanoTime();
        MvcResult other = listUsers();
        Duration routeTime = Duration.ofNanos(System.nanoTime() - routeStart);
        assertThat(other.getResponse().getStatus()).isEqualTo(200);
        assertThat(routeTime).as("route servie pendant l'attente des demandes").isLessThan(MINIMUM.dividedBy(2));
        assertThat(pending).as("les demandes attendent encore").noneMatch(Future::isDone);

        for (Future<Integer> call : pending) {
            assertThat(call.get(30, TimeUnit.SECONDS)).isEqualTo(202);
        }
        assertThat(Duration.ofNanos(System.nanoTime() - begin)).isGreaterThanOrEqualTo(MINIMUM);
    }

    private int storedResponses() {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM fidju.account_idempotent_requests", Integer.class);
        return count == null ? 0 : count;
    }

    private MvcResult listUsers() throws Exception {
        return mvc.perform(get("/api/v1/admin/users")
                        .header(
                                HttpHeaders.AUTHORIZATION,
                                TestTokens.tokenFor("ADMIN")
                                        .subject(UUID.randomUUID().toString())
                                        .bearer()))
                .andReturn();
    }

    private MvcResult callOtp(String phone, UUID key) throws Exception {
        return OtpAsync.perform(mvc, post("/api/v1/auth/otp/requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phoneNumber\":\"" + phone + "\"}")
                        .header("Idempotency-Key", key.toString())
                        .with(request -> {
                            request.setRemoteAddr("203.0.113.62");
                            return request;
                        }))
                .andReturn();
    }
}
