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
import sn.fidju.shared.PhoneNumber;

/**
 * Deux appels de même numéro mais de clés différentes (K1 puis K2), avec un fournisseur SMS lent (1,5 s simulée), un
 * délai de renvoi et un minimum de 4 s (valeur d'essai). Pendant que K1 est en cours, K2 est refusé en {@code 429
 * OTP_RESEND_TOO_SOON} : tout de suite pour un numéro du personnel (transaction de K1 déjà validée), après l'attente du
 * verrou du numéro, tenu pendant l'envoi du SMS, pour un passager. Dans les deux cas, ce refus attend le minimum depuis
 * le début de K2 : les deux rôles restent indiscernables. Le refus n'est pas mémorisé.
 */
@SpringBootTest(
        properties = {
            "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
            "fidju.anonymous-access.request-otp.per-ip-limit=100000",
            "fidju.anonymous-access.request-otp.per-ip-window=1h",
            "fidju.account.otp.global-sms-limit=100000",
            "fidju.account.otp.global-sms-window=1h",
            "fidju.account.otp.resend-delay=60s",
            "fidju.account.otp.min-response-time=4s"
        })
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class, OtpTestConfiguration.class})
class OtpRequestConcurrentRefusalTimeIntegrationTests {

    private static final String PASSENGER_PHONE = "+221770000921";
    private static final String DRIVER_PHONE = "+221770000922";
    private static final Duration MINIMUM = Duration.ofSeconds(4);
    private static final Duration MARGIN = Duration.ofSeconds(3);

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
    void refusalWithAnotherKeyWaitsTheMinimumForAPassenger() throws Exception {
        assertSecondCallRefusedAfterMinimum(PASSENGER_PHONE, 1);
    }

    @Test
    void refusalWithAnotherKeyWaitsTheMinimumForADriver() throws Exception {
        assertSecondCallRefusedAfterMinimum(DRIVER_PHONE, 0);
    }

    private void assertSecondCallRefusedAfterMinimum(String phone, int expectedSms) throws Exception {
        // Échauffement du contexte, hors du chronométrage.
        callOtp("+221770000929", UUID.randomUUID());
        sms.clear();
        sms.delaySends(1500);

        CountDownLatch started = new CountDownLatch(1);
        Future<Integer> first = executor.submit(() -> {
            started.countDown();
            return callOtp(phone, UUID.randomUUID()).getResponse().getStatus();
        });
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
        // Laisse K1 atteindre l'envoi (passager : verrou du numéro tenu) ou sa transaction validée (personnel).
        Thread.sleep(400);

        // K2 part pendant que K1 est encore en cours. K1 ayant commencé 400 ms plus tôt, il finit avant K2 :
        // la concurrence se vérifie au départ de K2, pas à sa réponse.
        assertThat(first.isDone()).as("K1 encore en cours au départ de K2").isFalse();
        long begin = System.nanoTime();
        MvcResult second = callOtp(phone, UUID.randomUUID());
        Duration elapsed = Duration.ofNanos(System.nanoTime() - begin);

        assertThat(second.getResponse().getStatus()).isEqualTo(429);
        assertThat(second.getResponse().getContentAsString()).contains("OTP_RESEND_TOO_SOON");
        assertThat(second.getResponse().getHeader("Idempotent-Replayed")).isNull();
        assertThat(elapsed).as("durée du refus, depuis le début de K2").isGreaterThanOrEqualTo(MINIMUM);
        assertThat(elapsed).isLessThan(MINIMUM.plus(MARGIN));

        assertThat(first.get(20, TimeUnit.SECONDS)).isEqualTo(202);
        assertThat(sms.sent()).hasSize(expectedSms);
        // Le refus n'est pas mémorisé : seule la réponse de K1 l'est.
        Integer stored = jdbc.queryForObject(
                "SELECT count(*) FROM fidju.account_idempotent_requests WHERE caller_id = ?",
                Integer.class,
                OtpRequestController.callerOf(PhoneNumber.of(phone)));
        assertThat(stored).isEqualTo(1);
    }

    private MvcResult callOtp(String phone, UUID key) throws Exception {
        return mvc.perform(post("/api/v1/auth/otp/requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phoneNumber\":\"" + phone + "\"}")
                        .header("Idempotency-Key", key.toString())
                        .with(request -> {
                            request.setRemoteAddr("203.0.113.62");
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
