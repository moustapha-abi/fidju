package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Avec un émetteur de jetons mais <strong>sans</strong> limite par adresse IP configurée
 * ({@code fidju.anonymous-access.verify-otp.*} : aucune valeur par défaut, valeur non décidée), {@code verifyOtp} reste
 * <strong>fermée</strong> : {@code 401 UNAUTHENTICATED}, le code n'est pas consommé, aucun essai n'est compté, aucun jeton
 * n'est demandé. Jamais ouverte sans limite.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({
    TestJwtDecoderConfiguration.class,
    TestDatabaseConfiguration.class,
    OtpTestConfiguration.class,
    VerifyOtpClosedWithoutLimitIntegrationTests.Issuer.class
})
class VerifyOtpClosedWithoutLimitIntegrationTests {

    private static final String PHONE = "+221770001452";

    @TestConfiguration(proxyBeanMethods = false)
    static class Issuer {

        @Bean
        TestPassengerTokenIssuer closedRouteTokenIssuer(DataSource dataSource) {
            return new TestPassengerTokenIssuer(dataSource);
        }
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private OtpService otp;

    @Autowired
    private CapturingOtpSender sms;

    @Autowired
    private TestPassengerTokenIssuer issuer;

    @Autowired
    private PassengerLoginAvailability availability;

    @BeforeEach
    void reset() {
        jdbc.update("DELETE FROM fidju.otp_requests");
        jdbc.update("DELETE FROM fidju.otp_phone_states");
        jdbc.update("DELETE FROM fidju.users WHERE phone_number = ?", PHONE);
        sms.clear();
        issuer.reset();
    }

    @Test
    void aTokenIssuerIsConfigured() {
        assertThat(availability.isTokenIssuerConfigured()).isTrue();
    }

    @Test
    void theRouteStaysClosedWithoutAnAddressLimit() throws Exception {
        OtpRequestCreated created = otp.request(PHONE, null);
        String code = sms.lastCode();

        for (int call = 0; call < 3; call++) {
            mvc.perform(post("/api/v1/auth/otp/verifications")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"otpRequestId\":\"" + created.otpRequestId() + "\",\"phoneNumber\":\"" + PHONE
                                    + "\",\"code\":\"" + code + "\"}"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
                    .andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER));
        }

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
        assertThat(issuer.issuedFor()).isEmpty();
    }
}
