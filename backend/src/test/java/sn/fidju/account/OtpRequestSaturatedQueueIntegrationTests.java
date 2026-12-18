package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.jayway.jsonpath.JsonPath;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Fournisseur SMS lent (4 s simulées) ET file d'envoi saturée (un seul fil, une seule place en file), minimum de 1 s
 * (valeur d'essai), sans délai avant renvoi (ADR 0076, décision 1 ; réserve N1 de l'avis de conformité) :
 *
 * <ul>
 *   <li>aucune requête n'attend le fournisseur ni la file : passagers et numéros du personnel répondent {@code 202}
 *       dans le même intervalle de temps, bien avant la fin du premier envoi ;
 *   <li>les envois en trop sont abandonnés et comptés ; aucun ne s'exécute dans le fil d'une requête (pas de repli
 *       synchrone) ;
 *   <li>les horodatages de deux demandes concurrentes de clés différentes pour le même numéro ne dépendent pas de la
 *       durée de l'envoi (horloge qui avance réellement) : l'écart est le même pour un passager et pour le personnel.
 * </ul>
 */
@SpringBootTest(
        properties = {
            "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
            "fidju.anonymous-access.request-otp.per-ip-limit=100000",
            "fidju.anonymous-access.request-otp.per-ip-window=1h",
            "fidju.account.otp.global-sms-limit=100000",
            "fidju.account.otp.global-sms-window=1h",
            "fidju.account.otp.min-response-time=1s",
            "fidju.account.otp.send-threads=1",
            "fidju.account.otp.send-queue-capacity=1"
        })
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class, OtpTestConfiguration.class})
class OtpRequestSaturatedQueueIntegrationTests {

    private static final Duration MINIMUM = Duration.ofSeconds(1);
    private static final Duration PROVIDER_DELAY = Duration.ofSeconds(4);

    private static final int PASSENGERS = 6;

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

    private final ExecutorService executor = Executors.newFixedThreadPool(PASSENGERS + 2);

    @BeforeEach
    void reset() {
        jdbc.update("DELETE FROM fidju.otp_requests");
        jdbc.update("DELETE FROM fidju.otp_phone_states");
        jdbc.update("DELETE FROM fidju.account_idempotent_requests");
        jdbc.update("DELETE FROM fidju.user_driver_profiles");
        jdbc.update("DELETE FROM fidju.users");
        clock.set(OtpTestConfiguration.START);
        sms.clear();
        insertUser("+221770001202", "DRIVER");
        insertUser("+221770001204", "OPERATOR");
    }

    @AfterEach
    void stop() {
        executor.shutdownNow();
        clock.freeze();
        sms.clear();
    }

    @Test
    void passengersAndStaffAnswerInTheSameIntervalWhileTheProviderIsSlowAndTheQueueIsFull() throws Exception {
        callOtp("+221770001209", UUID.randomUUID());
        sms.clear();
        sms.delaySends(PROVIDER_DELAY.toMillis());
        double abandonedBefore = abandoned();

        List<Future<Timed>> passengers = new ArrayList<>();
        for (int i = 0; i < PASSENGERS; i++) {
            String phone = "+22177000121" + i;
            passengers.add(executor.submit(() -> timed(phone)));
        }
        Future<Timed> driver = executor.submit(() -> timed("+221770001202"));
        Future<Timed> backOffice = executor.submit(() -> timed("+221770001204"));

        List<Timed> all = new ArrayList<>();
        for (Future<Timed> call : passengers) {
            all.add(call.get(30, TimeUnit.SECONDS));
        }
        Timed driverResult = driver.get(30, TimeUnit.SECONDS);
        Timed backOfficeResult = backOffice.get(30, TimeUnit.SECONDS);
        all.add(driverResult);
        all.add(backOfficeResult);

        for (Timed call : all) {
            assertThat(call.status()).isEqualTo(202);
            assertThat(call.elapsed()).isGreaterThanOrEqualTo(MINIMUM);
            // Le premier envoi dure 4 s et la file est pleine : aucune réponse ne les a attendus.
            assertThat(call.elapsed()).isLessThan(Duration.ofSeconds(3));
        }
        Duration slowestPassenger = all.subList(0, PASSENGERS).stream()
                .map(Timed::elapsed)
                .max(Duration::compareTo)
                .orElseThrow();
        assertThat(slowestPassenger.minus(driverResult.elapsed()).abs()).isLessThan(Duration.ofMillis(1500));
        assertThat(slowestPassenger.minus(backOfficeResult.elapsed()).abs()).isLessThan(Duration.ofMillis(1500));

        // Un fil, une place en file : au plus 2 envois acceptés parmi les 6 passagers, les autres abandonnés et comptés.
        assertThat(abandoned() - abandonedBefore).isGreaterThanOrEqualTo(PASSENGERS - 2);
        // Aucun envoi ne s'est replié dans le fil d'une requête.
        assertThat(sms.sendThreadNames()).allSatisfy(name -> assertThat(name).startsWith("otp-sms-"));
        assertThat(sms.sent().size()).isLessThanOrEqualTo(2);
    }

    @Test
    void timestampsOfTwoConcurrentRequestsDoNotDependOnTheSendDuration() throws Exception {
        callOtp("+221770001209", UUID.randomUUID());
        sms.clear();
        sms.delaySends(PROVIDER_DELAY.toMillis());
        clock.run();

        Duration passengerGap = expiryGapBetweenTwoCalls("+221770001201");
        Duration driverGap = expiryGapBetweenTwoCalls("+221770001202");

        // K2 part 600 ms après K1 : l'écart des horodatages est celui du départ, pour les deux rôles, jamais ≈ 4 s.
        assertThat(passengerGap).isBetween(Duration.ofMillis(300), Duration.ofMillis(1800));
        assertThat(passengerGap.minus(driverGap).abs()).isLessThan(Duration.ofMillis(500));
    }

    private Duration expiryGapBetweenTwoCalls(String phone) throws Exception {
        Future<Timed> first = executor.submit(() -> timed(phone));
        Thread.sleep(600);
        Timed second = timed(phone);
        Timed firstResult = first.get(30, TimeUnit.SECONDS);

        assertThat(firstResult.status()).isEqualTo(202);
        assertThat(second.status()).isEqualTo(202);
        return Duration.between(expiresAt(firstResult.body()), expiresAt(second.body()));
    }

    private double abandoned() {
        return meters.counter(OtpSendDispatcher.METER_SMS, "outcome", "abandoned").count();
    }

    private static Instant expiresAt(String body) {
        return Instant.parse(JsonPath.read(body, "$.expiresAt"));
    }

    private record Timed(int status, String body, Duration elapsed) {}

    private Timed timed(String phone) throws Exception {
        long begin = System.nanoTime();
        MvcResult result = callOtp(phone, UUID.randomUUID());
        Duration elapsed = Duration.ofNanos(System.nanoTime() - begin);
        return new Timed(result.getResponse().getStatus(), result.getResponse().getContentAsString(), elapsed);
    }

    private MvcResult callOtp(String phone, UUID key) throws Exception {
        return OtpAsync.perform(mvc, post("/api/v1/auth/otp/requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phoneNumber\":\"" + phone + "\"}")
                        .header("Idempotency-Key", key.toString())
                        .with(request -> {
                            request.setRemoteAddr("203.0.113.71");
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
