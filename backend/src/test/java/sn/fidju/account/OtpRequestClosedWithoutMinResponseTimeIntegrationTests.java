package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Les deux limites sont configurées mais pas {@code fidju.account.otp.min-response-time} : la route reste fermée
 * ({@code 401 UNAUTHENTICATED}), sans code ni SMS (temps de réponse indépendant du rôle, ADR 0010).
 */
@SpringBootTest(
        properties = {
            "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
            "fidju.anonymous-access.request-otp.per-ip-limit=100",
            "fidju.anonymous-access.request-otp.per-ip-window=1h",
            "fidju.account.otp.global-sms-limit=100",
            "fidju.account.otp.global-sms-window=1h"
        })
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class, OtpTestConfiguration.class})
class OtpRequestClosedWithoutMinResponseTimeIntegrationTests {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private CapturingOtpSender sms;

    @Test
    void theRouteStaysClosedWithoutAMinimumResponseTime() throws Exception {
        sms.clear();

        mvc.perform(post("/api/v1/auth/otp/requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phoneNumber\":\"+221770000905\"}")
                        .header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

        assertThat(sms.sent()).isEmpty();
    }
}
