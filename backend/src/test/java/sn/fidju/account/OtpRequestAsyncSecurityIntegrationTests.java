package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Second passage de {@code requestOtp} dans la chaîne de sécurité (répartition {@code ASYNC}, après l'attente minimale
 * sans fil tenu, réserve R5, issue #516), minimum de 300 ms (valeur d'essai) :
 *
 * <ul>
 *   <li>la règle d'autorisation du chemin exige toujours l'attribut posé par {@code OtpRequestAccessFilter} au premier
 *       passage : sans lui, le second passage est refusé ({@code 401}) ;
 *   <li>la limite par adresse est comptée une seule fois par demande (2 par adresse : deux demandes servies, la
 *       troisième refusée) ;
 *   <li>les en-têtes de sécurité de la réponse attendue sont ceux d'une réponse rendue sans attente (rejeu).
 * </ul>
 */
@SpringBootTest(
        properties = {
            "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
            "fidju.anonymous-access.request-otp.per-ip-limit=2",
            "fidju.anonymous-access.request-otp.per-ip-window=1h",
            "fidju.account.otp.global-sms-limit=100000",
            "fidju.account.otp.global-sms-window=1h",
            "fidju.account.otp.min-response-time=300ms"
        })
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class, OtpTestConfiguration.class})
class OtpRequestAsyncSecurityIntegrationTests {

    private static final String PHONE = "+221770001401";
    private static final String ADMITTED = "sn.fidju.account.security.OtpRequestAccessFilter.ADMITTED";
    private static final String[] SECURITY_HEADERS = {
        "X-Content-Type-Options", "X-Frame-Options", "Cache-Control", "Pragma", "Expires"
    };

    @Autowired
    private MockMvc mvc;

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
    void theSecondPassStillRequiresTheAttributeSetByTheAccessFilter() throws Exception {
        MvcResult pending = mvc.perform(call(UUID.randomUUID(), "203.0.113.91", PHONE)).andReturn();
        assertThat(pending.getRequest().isAsyncStarted()).isTrue();
        pending.getAsyncResult(OtpAsync.WAIT_MILLIS);
        pending.getRequest().removeAttribute(ADMITTED);

        mvc.perform(asyncDispatch(pending))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void theLimitPerAddressIsCountedOncePerRequest() throws Exception {
        // Trois numéros différents (le délai avant renvoi est propre au numéro), une seule adresse.
        OtpAsync.perform(mvc, call(UUID.randomUUID(), "203.0.113.92", "+221770001402")).andExpect(status().isAccepted());
        OtpAsync.perform(mvc, call(UUID.randomUUID(), "203.0.113.92", "+221770001403")).andExpect(status().isAccepted());
        OtpAsync.perform(mvc, call(UUID.randomUUID(), "203.0.113.92", "+221770001404"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"));
    }

    @Test
    void theSecurityHeadersOfAWaitedResponseAreThoseOfAnImmediateOne() throws Exception {
        UUID key = UUID.randomUUID();
        MockHttpServletResponse waited =
                OtpAsync.perform(mvc, call(key, "203.0.113.93", PHONE)).andReturn().getResponse();
        // Même clé, même demande : réponse rejouée depuis la mémoire, sans attente ni répartition ASYNC.
        MockHttpServletResponse immediate = mvc.perform(call(key, "203.0.113.93", PHONE)).andReturn().getResponse();

        assertThat(waited.getStatus()).isEqualTo(202);
        assertThat(immediate.getStatus()).isEqualTo(202);
        assertThat(immediate.getHeader(AccountIdempotency.REPLAYED_HEADER)).isEqualTo("true");
        assertThat(waited.getHeader(AccountIdempotency.REPLAYED_HEADER)).isNull();
        assertThat(waited.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        for (String name : SECURITY_HEADERS) {
            assertThat(waited.getHeaders(name)).as(name).isEqualTo(immediate.getHeaders(name));
        }
    }

    private static MockHttpServletRequestBuilder call(UUID key, String remoteAddress, String phone) {
        return post("/api/v1/auth/otp/requests")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"phoneNumber\":\"" + phone + "\"}")
                .header("Idempotency-Key", key.toString())
                .with(request -> {
                    request.setRemoteAddr(remoteAddress);
                    return request;
                });
    }
}
