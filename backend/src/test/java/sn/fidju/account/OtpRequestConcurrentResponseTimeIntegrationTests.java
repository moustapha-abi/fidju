package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.sql.Timestamp;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Deux appels simultanés de même numéro et de même clé, avec un fournisseur SMS lent (300 ms simulées, envoyées en
 * asynchrone : ADR 0076, décision 1) et un minimum de 3 s (valeur d'essai) : pendant tout le délai minimal, le second
 * appel reçoit le même {@code 409 IDEMPOTENCY_REQUEST_IN_PROGRESS} que le numéro soit celui d'un passager (SMS envoyé)
 * ou d'un chauffeur (aucun SMS),
 * alors que la transaction du premier appel est déjà validée et le verrou libéré (l'attente se fait hors transaction,
 * sous un marqueur en mémoire). Après coup, la réponse mémorisée est rejouée.
 */
@SpringBootTest(
        properties = {
            "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
            "fidju.anonymous-access.request-otp.per-ip-limit=100000",
            "fidju.anonymous-access.request-otp.per-ip-window=1h",
            "fidju.account.otp.global-sms-limit=100000",
            "fidju.account.otp.global-sms-window=1h",
            "fidju.account.otp.min-response-time=3s"
        })
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class, OtpTestConfiguration.class})
class OtpRequestConcurrentResponseTimeIntegrationTests {

    private static final String PASSENGER_PHONE = "+221770000911";
    private static final String DRIVER_PHONE = "+221770000912";
    private static final Duration MINIMUM = Duration.ofSeconds(3);

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MutableClock clock;

    @Autowired
    private CapturingOtpSender sms;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    @BeforeEach
    void reset() {
        jdbc.update("DELETE FROM fidju.otp_requests");
        jdbc.update("DELETE FROM fidju.otp_phone_states");
        jdbc.update("DELETE FROM fidju.account_idempotent_requests");
        jdbc.update("DELETE FROM fidju.user_driver_profiles");
        jdbc.update("DELETE FROM fidju.users");
        clock.set(OtpTestConfiguration.START);
        sms.clear();
        insertUser(DRIVER_PHONE, "DRIVER");
    }

    @AfterEach
    void stop() {
        executor.shutdownNow();
        sms.clear();
    }

    @Test
    void concurrentCallDuringMinimumTimeGetsInProgressForAPassenger() throws Exception {
        assertConcurrentCallGetsInProgress(PASSENGER_PHONE, 1);
    }

    @Test
    void concurrentCallDuringMinimumTimeGetsInProgressForADriver() throws Exception {
        assertConcurrentCallGetsInProgress(DRIVER_PHONE, 0);
    }

    private void assertConcurrentCallGetsInProgress(String phone, int expectedSms) throws Exception {
        // Échauffement du contexte, hors du chronométrage.
        callOtp("+221770000919", UUID.randomUUID());
        sms.clear();
        sms.delaySends(300);
        UUID key = UUID.randomUUID();

        CountDownLatch started = new CountDownLatch(1);
        Future<Long> first = executor.submit(() -> {
            started.countDown();
            long begin = System.nanoTime();
            MvcResult result = callOtp(phone, key);
            assertThat(result.getResponse().getStatus()).isEqualTo(202);
            return System.nanoTime() - begin;
        });
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
        awaitFirstCallCommitted(key);

        // Le premier appel est en cours (le minimum de 3 s court) : le second reçoit le même refus dans les deux cas.
        MvcResult second = callOtp(phone, key);
        assertThat(first.isDone()).as("le premier appel attend encore son délai minimal").isFalse();
        assertThat(second.getResponse().getStatus()).isEqualTo(409);
        assertThat(second.getResponse().getContentAsString()).contains("IDEMPOTENCY_REQUEST_IN_PROGRESS");
        assertThat(second.getResponse().getHeader("Idempotent-Replayed")).isNull();

        long firstNanos = first.get(20, TimeUnit.SECONDS);
        assertThat(Duration.ofNanos(firstNanos)).isGreaterThanOrEqualTo(MINIMUM);
        assertThat(sms.sent()).hasSize(expectedSms);

        // Après coup, la réponse mémorisée est rejouée sans attente ni nouvel envoi.
        long replayStart = System.nanoTime();
        MvcResult replay = callOtp(phone, key);
        assertThat(Duration.ofNanos(System.nanoTime() - replayStart)).isLessThan(MINIMUM);
        assertThat(replay.getResponse().getStatus()).isEqualTo(202);
        assertThat(replay.getResponse().getHeader("Idempotent-Replayed")).isEqualTo("true");
        assertThat(sms.sent()).hasSize(expectedSms);
    }

    /**
     * Attend (au plus 5 s) que la transaction du premier appel soit validée (sa réponse mémorisée est visible depuis une
     * autre connexion) : il est alors dans son attente minimale, hors transaction, le verrou consultatif libéré. Seul le
     * marqueur en mémoire fait encore répondre 409 au second appel.
     */
    private void awaitFirstCallCommitted(UUID key) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            Integer stored = jdbc.queryForObject(
                    "SELECT count(*) FROM fidju.account_idempotent_requests WHERE idempotency_key = ?",
                    Integer.class,
                    key);
            Integer locks = jdbc.queryForObject("SELECT count(*) FROM pg_locks WHERE locktype = 'advisory'", Integer.class);
            if (stored != null && stored > 0 && locks != null && locks == 0) {
                return;
            }
            Thread.sleep(10);
        }
        throw new AssertionError("Le premier appel n'a jamais validé sa transaction.");
    }

    private MvcResult callOtp(String phone, UUID key) throws Exception {
        return OtpAsync.perform(mvc, post("/api/v1/auth/otp/requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phoneNumber\":\"" + phone + "\"}")
                        .header("Idempotency-Key", key.toString())
                        .with(request -> {
                            request.setRemoteAddr("203.0.113.61");
                            return request;
                        }))
                .andReturn();
    }

    private void insertUser(String phone, String role) {
        UUID id = UUID.randomUUID();
        Timestamp at = Timestamp.from(OtpTestConfiguration.START.minus(Duration.ofDays(1)));
        jdbc.update(
                "INSERT INTO fidju.users (id, phone_number, first_name, last_name, roles, enabled, created_at,"
                        + " created_by_id, updated_at, updated_by_id)"
                        + " VALUES (?, ?, 'Test', 'Compte', CAST(string_to_array(?, ',') AS varchar(20)[]), true, ?,"
                        + " ?, ?, ?)",
                id, phone, role, at, id, at, id);
    }
}
