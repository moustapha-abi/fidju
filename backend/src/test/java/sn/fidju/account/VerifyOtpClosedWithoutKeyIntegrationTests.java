package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
 * Sans clé de signature du ticket (aucun émetteur de jetons du passager), {@code verifyOtp} reste <strong>fermée</strong>
 * même quand sa limite par adresse est configurée (ADR 0086 : « clé absente : route fermée ») : {@code 401
 * UNAUTHENTICATED}, aucun code consommé, aucun essai compté, et rien compté dans la limite par adresse (les appels
 * refusés par la route fermée n'épuisent pas la limite : jamais un {@code 429}). Seuils d'essai propres au test.
 */
@SpringBootTest(
        properties = {
            "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
            "fidju.anonymous-access.verify-otp.per-ip-limit=2",
            "fidju.anonymous-access.verify-otp.per-ip-window=1h"
        })
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class, OtpTestConfiguration.class})
class VerifyOtpClosedWithoutKeyIntegrationTests {

    private static final String PHONE = "+221770001451";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private OtpService otp;

    @Autowired
    private CapturingOtpSender sms;

    @Autowired
    private PassengerLoginAvailability availability;

    @BeforeEach
    void reset() {
        jdbc.update("DELETE FROM fidju.otp_requests");
        jdbc.update("DELETE FROM fidju.otp_phone_states");
        sms.clear();
    }

    @Test
    void noTokenIssuerIsConfigured() {
        assertThat(availability.isTokenIssuerConfigured()).isFalse();
    }

    @Test
    void theRouteStaysClosedAndNothingIsConsumedNorCounted() throws Exception {
        OtpRequestCreated created = otp.request(PHONE, null);
        String code = sms.lastCode();

        // Plus d'appels que la limite : toujours 401, jamais 429.
        for (int call = 0; call < 5; call++) {
            verify(created.otpRequestId(), code)
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
                    .andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER));
        }
        // Même un corps invalide : 401, il n'est pas lu.
        mvc.perform(post("/api/v1/auth/otp/verifications")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("pas du json"))
                .andExpect(status().isUnauthorized());

        assertThat(jdbc.queryForObject(
                        "SELECT consumed_at IS NULL FROM fidju.otp_requests WHERE id = ?",
                        Boolean.class,
                        created.otpRequestId()))
                .isTrue();
        assertThat(jdbc.queryForObject(
                        "SELECT coalesce(max(failed_attempts), 0) FROM fidju.otp_phone_states WHERE phone_number = ?",
                        Integer.class,
                        PHONE))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.users WHERE phone_number = ?", Long.class, PHONE))
                .isZero();
    }

    private ResultActions verify(UUID otpRequestId, String code) throws Exception {
        return mvc.perform(post("/api/v1/auth/otp/verifications")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"otpRequestId\":\"" + otpRequestId + "\",\"phoneNumber\":\"" + PHONE + "\",\"code\":\""
                        + code + "\"}"));
    }
}
