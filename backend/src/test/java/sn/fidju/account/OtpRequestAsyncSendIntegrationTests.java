package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Duration;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Envoi asynchrone de {@code requestOtp} (ADR 0076, décision 1) avec un fournisseur SMS lent (3 s simulées) et un
 * minimum de 1 s (valeur d'essai) :
 *
 * <ul>
 *   <li>la réponse ne dépend ni de la lenteur du fournisseur ni du rôle du numéro : passager et numéro du personnel
 *       répondent dans le même intervalle, en bien moins que le délai du fournisseur, avec le même corps ;
 *   <li>avec une horloge qui avance réellement, un refus {@code OTP_RESEND_TOO_SOON} d'un appel de clé différente porte
 *       le même {@code Retry-After}, passager ou personnel (il ne dépend plus du verrou du numéro, qui n'est plus tenu
 *       pendant l'envoi) ;
 *   <li>aucune demande ne dépasse le minimum : le compteur de dépassements ne bouge pas.
 * </ul>
 */
@SpringBootTest(
        properties = {
            "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
            "fidju.anonymous-access.request-otp.per-ip-limit=100000",
            "fidju.anonymous-access.request-otp.per-ip-window=1h",
            "fidju.account.otp.global-sms-limit=100000",
            "fidju.account.otp.global-sms-window=1h",
            "fidju.account.otp.resend-delay=60s",
            "fidju.account.otp.min-response-time=1s"
        })
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class, OtpTestConfiguration.class})
class OtpRequestAsyncSendIntegrationTests {

    private static final Duration MINIMUM = Duration.ofSeconds(1);
    private static final Duration PROVIDER_DELAY = Duration.ofSeconds(3);

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MutableClock clock;

    @Autowired
    private CapturingOtpSender sms;

    @Autowired
    private MeterRegistry meters;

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
        insertUser("+221770001102", "DRIVER");
        insertUser("+221770001104", "OPERATOR");
    }

    @AfterEach
    void stop() {
        executor.shutdownNow();
        clock.freeze();
        sms.clear();
    }

    @Test
    void aSlowProviderChangesNeitherTheResponseNorItsDuration() throws Exception {
        // Échauffement du contexte, hors du chronométrage.
        callOtp("+221770001109", UUID.randomUUID());
        sms.clear();
        sms.delaySends(PROVIDER_DELAY.toMillis());
        double overrunBefore = meters.counter(OtpRequestController.METER_OVERRUN).count();

        TimedResponse passenger = timed("+221770001101");
        TimedResponse driver = timed("+221770001102");
        TimedResponse backOffice = timed("+221770001104");

        for (TimedResponse response : new TimedResponse[] {passenger, driver, backOffice}) {
            assertThat(response.status()).isEqualTo(202);
            assertThat(response.elapsed()).isGreaterThanOrEqualTo(MINIMUM);
            // Le fournisseur met 3 s : une réponse en moins de 2 s ne l'a pas attendu.
            assertThat(response.elapsed()).isLessThan(PROVIDER_DELAY.minus(Duration.ofSeconds(1)));
        }
        assertThat(passenger.elapsed().minus(driver.elapsed()).abs()).isLessThan(Duration.ofMillis(500));
        assertThat(passenger.elapsed().minus(backOffice.elapsed()).abs()).isLessThan(Duration.ofMillis(500));
        // Même corps, horodatages compris (horloge figée), hors l'identifiant de la demande.
        assertThat(withoutRequestId(driver.body())).isEqualTo(withoutRequestId(passenger.body()));
        assertThat(withoutRequestId(backOffice.body())).isEqualTo(withoutRequestId(passenger.body()));
        assertThat(meters.counter(OtpRequestController.METER_OVERRUN).count()).isEqualTo(overrunBefore);

        // Le SMS du passager part ensuite, hors du fil de la requête.
        assertThat(sms.sent()).singleElement().satisfies(sent -> assertThat(sent.recipient().value())
                .isEqualTo("+221770001101"));
        assertThat(sms.sendThreadNames()).allSatisfy(name -> assertThat(name).startsWith("otp-sms-"));
    }

    @Test
    void retryAfterOfAConcurrentRefusalDoesNotDependOnTheRoleWithARealClock() throws Exception {
        callOtp("+221770001109", UUID.randomUUID());
        sms.clear();
        sms.delaySends(PROVIDER_DELAY.toMillis());
        // Le temps s'écoule réellement : le calcul de Retry-After ne peut pas être masqué par une horloge figée.
        clock.run();

        long passengerRetry = retryAfterOfSecondCall("+221770001101");
        long driverRetry = retryAfterOfSecondCall("+221770001102");

        // L'ancien envoi synchrone tenait le verrou du numéro pendant 3 s pour le passager seul : l'écart dépassait 2 s.
        assertThat(Math.abs(passengerRetry - driverRetry)).isLessThanOrEqualTo(1);
        assertThat(passengerRetry).isBetween(55L, 60L);
    }

    /**
     * K1 puis, 400 ms plus tard et pendant que K1 est en cours, K2 de clé différente pour le même numéro : K2 est refusé
     * ({@code 429 OTP_RESEND_TOO_SOON}) ; rend son {@code Retry-After}.
     */
    private long retryAfterOfSecondCall(String phone) throws Exception {
        Future<Integer> first = executor.submit(() -> callOtp(phone, UUID.randomUUID()).getResponse().getStatus());
        Thread.sleep(400);

        MvcResult second = callOtp(phone, UUID.randomUUID());

        assertThat(second.getResponse().getStatus()).isEqualTo(429);
        assertThat(second.getResponse().getContentAsString()).contains("OTP_RESEND_TOO_SOON");
        assertThat(first.get(20, TimeUnit.SECONDS)).isEqualTo(202);
        return Long.parseLong(second.getResponse().getHeader("Retry-After"));
    }

    private record TimedResponse(int status, String body, Duration elapsed) {}

    private TimedResponse timed(String phone) throws Exception {
        long begin = System.nanoTime();
        MvcResult result = callOtp(phone, UUID.randomUUID());
        Duration elapsed = Duration.ofNanos(System.nanoTime() - begin);
        return new TimedResponse(result.getResponse().getStatus(), result.getResponse().getContentAsString(), elapsed);
    }

    private static String withoutRequestId(String json) {
        return json.replaceAll("\"otpRequestId\":\"[0-9a-f-]{36}\"", "\"otpRequestId\":\"-\"");
    }

    private MvcResult callOtp(String phone, UUID key) throws Exception {
        return OtpAsync.perform(mvc, post("/api/v1/auth/otp/requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phoneNumber\":\"" + phone + "\"}")
                        .header("Idempotency-Key", key.toString())
                        .with(request -> {
                            request.setRemoteAddr("203.0.113.70");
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
