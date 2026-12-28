package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * État du cœur par défaut, sans clé de signature du ticket et sans limite par adresse IP de {@code verifyOtp} (L1-ACC-01 ;
 * ADR 0086 : « clé absente : route fermée ») : aucun émetteur de jetons du passager, donc aucune connexion possible ; le
 * code n'est pas consommé par une tentative qui ne peut pas aboutir. La route {@code verifyOtp} existe (partie 2, issue
 * #671) mais reste <strong>fermée</strong> : {@code 401 UNAUTHENTICATED}, rien consommé ni compté. Les tests de
 * configuration ne règlent aucune clé : {@link PassengerTicketStartupTests} couvre le cœur avec une clé, {@link
 * VerifyOtpClosedWithoutKeyIntegrationTests} et {@link VerifyOtpClosedWithoutLimitIntegrationTests} chacune des deux
 * conditions d'ouverture.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class, OtpTestConfiguration.class})
class PassengerLoginNotExposedIntegrationTests {

    private static final String PHONE = "+221770001251";

    @Autowired
    private ApplicationContext context;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private OtpService otp;

    @Autowired
    private PassengerLoginService service;

    @Autowired
    private CapturingOtpSender sms;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void reset() {
        jdbc.update("DELETE FROM fidju.otp_requests");
        jdbc.update("DELETE FROM fidju.otp_phone_states");
        sms.clear();
    }

    @Test
    void theCoreProvidesNoTokenIssuer() {
        assertThat(context.getBeanNamesForType(PassengerTokenIssuer.class)).isEmpty();
    }

    @Test
    void verifyOtpIsRoutedButClosedByDefault() throws Exception {
        OtpRequestCreated created = otp.request(PHONE, null);
        String code = sms.lastCode();

        mvc.perform(post("/api/v1/auth/otp/verifications")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"otpRequestId\":\"" + created.otpRequestId() + "\",\"phoneNumber\":\"" + PHONE
                                + "\",\"code\":\"" + code + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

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
    }

    @Test
    void theRouteOfVerifyOtpIsRegistered() {
        List<String> patterns = context.getBeansOfType(RequestMappingHandlerMapping.class).values().stream()
                .flatMap(mapping -> mapping.getHandlerMethods().keySet().stream())
                .map(RequestMappingInfo::getPathPatternsCondition)
                .filter(condition -> condition != null)
                .flatMap(condition -> condition.getPatternValues().stream())
                .toList();

        assertThat(patterns).contains("/api/v1/auth/otp/requests");
        assertThat(patterns).contains("/api/v1/auth/otp/verifications");
    }

    @Test
    void aLoginAttemptWithoutIssuerFailsBeforeTheCodeIsConsumed() {
        OtpRequestCreated created = otp.request(PHONE, null);
        String code = sms.lastCode();

        Throwable failure = catchThrowable(() -> service.login(created.otpRequestId(), PHONE, code));

        assertThat(failure).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject(
                        "SELECT consumed_at IS NULL FROM fidju.otp_requests WHERE id = ?",
                        Boolean.class,
                        created.otpRequestId()))
                .isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.users WHERE phone_number = ?", Long.class, PHONE))
                .isZero();
    }
}
