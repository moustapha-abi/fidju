package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import java.io.IOException;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockAsyncContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Vie d'une demande de {@code requestOtp} qui attend sa durée minimale sans fil du serveur (réserve R5, issue #516),
 * avec un minimum d'une minute (valeur d'essai : aucune demande n'arrive à l'échéance, la fin est simulée par les
 * rappels du conteneur, comme MockMvc les reçoit) :
 *
 * <ul>
 *   <li>délai asynchrone du conteneur nettement au-delà du minimum ;
 *   <li>pendant l'attente, un appel de même clé reçoit {@code 409 IDEMPOTENCY_REQUEST_IN_PROGRESS} (le marqueur existe) ;
 *   <li>la durée n'est mesurée qu'à la fin de la réponse, pas au retour du contrôleur ;
 *   <li>délai du conteneur dépassé, ou client parti : le marqueur est retiré, l'échéance abandonnée, et un nouvel appel
 *       de même clé rejoue la réponse mémorisée ({@code Idempotent-Replayed}), au lieu d'un {@code 409}.
 * </ul>
 */
@SpringBootTest(
        properties = {
            "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
            "fidju.anonymous-access.request-otp.per-ip-limit=100000",
            "fidju.anonymous-access.request-otp.per-ip-window=1h",
            "fidju.account.otp.global-sms-limit=100000",
            "fidju.account.otp.global-sms-window=1h",
            "fidju.account.otp.min-response-time=1m"
        })
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class, OtpTestConfiguration.class})
class OtpRequestAsyncLifecycleIntegrationTests {

    private static final String PHONE = "+221770001301";
    private static final Duration MINIMUM = Duration.ofMinutes(1);

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MutableClock clock;

    @Autowired
    private CapturingOtpSender sms;

    @Autowired
    private OtpResponseTimer timer;

    @Autowired
    private MeterRegistry meters;

    @BeforeEach
    void reset() {
        jdbc.update("DELETE FROM fidju.otp_requests");
        jdbc.update("DELETE FROM fidju.otp_phone_states");
        jdbc.update("DELETE FROM fidju.account_idempotent_requests");
        clock.set(OtpTestConfiguration.START);
        sms.clear();
    }

    @Test
    void theContainerTimeoutIsFarBeyondTheMinimum() throws Exception {
        MvcResult pending = start(UUID.randomUUID());

        assertThat(pending.getRequest().isAsyncStarted()).isTrue();
        assertThat(timer.size()).isEqualTo(1);
        assertThat(context(pending).getTimeout())
                .as("délai asynchrone du conteneur")
                .isGreaterThanOrEqualTo(MINIMUM.plus(AccountIdempotency.ASYNC_TIMEOUT_MARGIN).minusSeconds(5).toMillis());

        end(pending, new IOException("Broken pipe"));
    }

    @Test
    void aConcurrentCallWithTheSameKeyIsRefusedForTheWholeWaitAndTheDurationIsRecordedAtTheEnd() throws Exception {
        UUID key = UUID.randomUUID();
        long before = durations();
        MvcResult pending = start(key);

        mvc.perform(call(key))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_REQUEST_IN_PROGRESS"));
        assertThat(durations())
                .as("durée du seul refus 409, rendu aussitôt : aucune pour la demande en attente")
                .isEqualTo(before + 1);

        end(pending, new IOException("Broken pipe"));

        assertThat(durations()).as("durée mesurée à la fin de la réponse").isEqualTo(before + 2);
    }

    @Test
    void whenTheClientIsGoneTheMarkerAndTheScheduledCompletionAreReleased() throws Exception {
        UUID key = UUID.randomUUID();
        MvcResult pending = start(key);
        assertThat(timer.size()).isEqualTo(1);

        end(pending, new IOException("Broken pipe"));

        assertThat(timer.size()).as("échéance abandonnée").isZero();
        mvc.perform(call(key))
                .andExpect(status().isAccepted())
                .andExpect(header().string(AccountIdempotency.REPLAYED_HEADER, "true"));
    }

    @Test
    void whenTheContainerTimesOutTheMarkerAndTheScheduledCompletionAreReleased() throws Exception {
        UUID key = UUID.randomUUID();
        MvcResult pending = start(key);
        assertThat(timer.size()).isEqualTo(1);

        end(pending, null);

        assertThat(timer.size()).as("échéance abandonnée").isZero();
        mvc.perform(call(key))
                .andExpect(status().isAccepted())
                .andExpect(header().string(AccountIdempotency.REPLAYED_HEADER, "true"));
    }

    private MvcResult start(UUID key) throws Exception {
        return mvc.perform(call(key)).andReturn();
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder call(UUID key) {
        return post("/api/v1/auth/otp/requests")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"phoneNumber\":\"" + PHONE + "\"}")
                .header("Idempotency-Key", key.toString())
                .with(request -> {
                    request.setRemoteAddr("203.0.113.80");
                    return request;
                });
    }

    private static MockAsyncContext context(MvcResult pending) {
        return (MockAsyncContext) pending.getRequest().getAsyncContext();
    }

    /**
     * Fin de la réponse vue du conteneur : erreur d'écriture ({@code error} non nul : client parti) ou délai dépassé
     * ({@code null}), puis fin de l'échange.
     */
    private static void end(MvcResult pending, Throwable error) {
        MockAsyncContext context = context(pending);
        AsyncEvent event = new AsyncEvent(context, error);
        try {
            for (AsyncListener listener : context.getListeners()) {
                if (error == null) {
                    listener.onTimeout(event);
                } else {
                    listener.onError(event);
                }
            }
            for (AsyncListener listener : context.getListeners()) {
                listener.onComplete(event);
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private long durations() {
        return meters.get(OtpRequestController.METER_DURATION).timer().count();
    }
}
