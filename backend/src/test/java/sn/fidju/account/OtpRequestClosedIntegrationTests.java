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
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Sans aucune limite configurée ({@code fidju.anonymous-access.request-otp.*} et {@code fidju.account.otp.global-sms-*} :
 * aucune valeur par défaut, question 10 du contrat), le cœur démarre et {@code requestOtp} reste <strong>fermée</strong> :
 * {@code 401 UNAUTHENTICATED}, jamais un accès sans limite, aucun code ni SMS.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class, OtpTestConfiguration.class})
class OtpRequestClosedIntegrationTests {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private CapturingOtpSender sms;

    @Test
    void theRouteStaysClosedWithoutConfiguredLimits() throws Exception {
        int before = jdbc.queryForObject("SELECT count(*) FROM fidju.otp_requests", Integer.class);
        sms.clear();

        mvc.perform(post("/api/v1/auth/otp/requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phoneNumber\":\"+221770000801\"}")
                        .header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

        assertThat(sms.sent()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.otp_requests", Integer.class)).isEqualTo(before);
    }

    @Test
    void aTabletTokenIsForbiddenEvenWhileTheRouteIsClosed() throws Exception {
        TestTablets.ensureRoleTablet(jdbc);
        int before = jdbc.queryForObject("SELECT count(*) FROM fidju.otp_requests", Integer.class);
        sms.clear();

        mvc.perform(post("/api/v1/auth/otp/requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phoneNumber\":\"+221770000802\"}")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor("TABLET").bearer()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        assertThat(sms.sent()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.otp_requests", Integer.class)).isEqualTo(before);
    }
}
