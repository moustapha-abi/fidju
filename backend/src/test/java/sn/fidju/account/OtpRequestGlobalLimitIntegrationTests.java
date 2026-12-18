package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static sn.fidju.account.OtpServiceIntegrationTests.wrong;

import java.sql.Timestamp;
import java.time.Duration;
import java.util.UUID;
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
import org.springframework.test.web.servlet.ResultActions;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Limite globale des SMS de code de {@code requestOtp} : 2 SMS par heure (valeur d'essai propre au test, pas une valeur
 * décidée). Un rejeu servi depuis la mémoire n'y compte pas et reste servi quand la limite est épuisée ; un numéro de
 * chauffeur y compte comme un envoi (rien ne révèle son rôle) ; le refus n'est jamais mémorisé.
 */
@SpringBootTest(
        properties = {
            "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
            "fidju.anonymous-access.request-otp.per-ip-limit=100000",
            "fidju.anonymous-access.request-otp.per-ip-window=1h",
            "fidju.account.otp.global-sms-limit=2",
            "fidju.account.otp.global-sms-window=1h",
            "fidju.account.otp.min-response-time=10ms"
        })
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class, OtpTestConfiguration.class})
class OtpRequestGlobalLimitIntegrationTests {

    private static final String REQUESTS = "/api/v1/auth/otp/requests";
    private static final String PASSENGER_PHONE = "+221770000701";
    private static final String DRIVER_PHONE = "+221770000702";
    private static final String OTHER_PHONE = "+221770000703";
    private static final String THIRD_PHONE = "+221770000704";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MutableClock clock;

    @Autowired
    private CapturingOtpSender sms;

    @Autowired
    private OtpService otp;

    @BeforeEach
    void reset() {
        jdbc.update("DELETE FROM fidju.otp_requests");
        jdbc.update("DELETE FROM fidju.otp_phone_states");
        jdbc.update("DELETE FROM fidju.account_idempotent_requests");
        jdbc.update("DELETE FROM fidju.user_driver_profiles");
        jdbc.update("DELETE FROM fidju.users");
        // Une heure de plus à chaque test : la fenêtre globale, gardée en mémoire par le contexte, repart de zéro.
        clock.set(OtpTestConfiguration.START.plus(Duration.ofHours(2L * ++tests)));
        sms.clear();
        UUID id = UUID.randomUUID();
        Timestamp at = Timestamp.from(OtpTestConfiguration.START.minus(Duration.ofDays(1)));
        jdbc.update(
                "INSERT INTO fidju.users (id, phone_number, first_name, last_name, roles, enabled, created_at,"
                        + " created_by_id, updated_at, updated_by_id)"
                        + " VALUES (?, ?, 'Test', 'Chauffeur', ARRAY['DRIVER']::varchar(20)[], true, ?, ?, ?, ?)",
                id, DRIVER_PHONE, at, id, at, id);
    }

    private static int tests;

    @Test
    void theThirdSmsOfTheWindowIsRefusedWithRetryAfterAndIsNotMemorized() throws Exception {
        request(PASSENGER_PHONE, UUID.randomUUID().toString()).andExpect(status().isAccepted());
        request(OTHER_PHONE, UUID.randomUUID().toString()).andExpect(status().isAccepted());
        String key = UUID.randomUUID().toString();

        request(THIRD_PHONE, key)
                .andExpect(status().isTooManyRequests())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"))
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "3600"));

        assertThat(sms.sent()).hasSize(2);
        assertThat(count("otp_requests")).isEqualTo(2);
        assertThat(count("account_idempotent_requests")).isEqualTo(2);

        // Fin de la fenêtre : la même clé est traitée de nouveau.
        clock.advance(Duration.ofHours(1));
        request(THIRD_PHONE, key)
                .andExpect(status().isAccepted())
                .andExpect(header().doesNotExist("Idempotent-Replayed"));
    }

    @Test
    void replaysDoNotCountAndAreStillServedWhenTheLimitIsExhausted() throws Exception {
        String key = UUID.randomUUID().toString();
        request(PASSENGER_PHONE, key).andExpect(status().isAccepted());
        for (int i = 0; i < 5; i++) {
            request(PASSENGER_PHONE, key)
                    .andExpect(status().isAccepted())
                    .andExpect(header().string("Idempotent-Replayed", "true"));
        }

        // Un seul SMS compté : le deuxième est encore admis, le troisième ne l'est plus.
        request(OTHER_PHONE, UUID.randomUUID().toString()).andExpect(status().isAccepted());
        request(THIRD_PHONE, UUID.randomUUID().toString()).andExpect(status().isTooManyRequests());

        // Limite épuisée : le rejeu de la première demande est toujours servi, sans SMS.
        request(PASSENGER_PHONE, key)
                .andExpect(status().isAccepted())
                .andExpect(header().string("Idempotent-Replayed", "true"));
        assertThat(sms.sent()).hasSize(2);
    }

    @Test
    void aDriverNumberCountsAsAnSmsSoTheExhaustionRevealsNothing() throws Exception {
        request(DRIVER_PHONE, UUID.randomUUID().toString()).andExpect(status().isAccepted());
        request(PASSENGER_PHONE, UUID.randomUUID().toString()).andExpect(status().isAccepted());

        request(DRIVER_PHONE, UUID.randomUUID().toString())
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"));
        request(OTHER_PHONE, UUID.randomUUID().toString())
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"));

        assertThat(sms.sent()).singleElement().satisfies(sent ->
                assertThat(sent.recipient().value()).isEqualTo(PASSENGER_PHONE));
    }

    @Test
    void aRefusalSpecificToTheNumberDoesNotConsumeTheGlobalLimit() throws Exception {
        // Un SMS compté (global : 1 sur 2), puis le numéro est bloqué par cinq essais erronés.
        OtpRequestCreated created = otp.request(PASSENGER_PHONE, null);
        String code = sms.lastCode();
        for (int i = 0; i < 5; i++) {
            try {
                otp.verify(created.otpRequestId(), PASSENGER_PHONE, wrong(code));
            } catch (OtpException expected) {
                // OTP_INVALID aux quatre premiers essais, OTP_LOCKED au cinquième
            }
        }
        for (int i = 0; i < 5; i++) {
            request(PASSENGER_PHONE, UUID.randomUUID().toString())
                    .andExpect(status().isTooManyRequests())
                    .andExpect(jsonPath("$.code").value("OTP_LOCKED"));
        }

        // Les cinq refus par numéro n'ont rien compté : un autre numéro est encore servi.
        request(OTHER_PHONE, UUID.randomUUID().toString()).andExpect(status().isAccepted());
        request(THIRD_PHONE, UUID.randomUUID().toString()).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"));
    }

    private ResultActions request(String phone, String key) throws Exception {
        return OtpAsync.perform(mvc, post(REQUESTS)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"phoneNumber\":\"" + phone + "\"}")
                .header("Idempotency-Key", key)
                .with(request -> {
                    request.setRemoteAddr("203.0.113.50");
                    return request;
                }));
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM fidju." + table, Integer.class);
    }
}
