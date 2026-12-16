package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import sn.fidju.TestDatabaseConfiguration;

/**
 * État du cœur sans clé de signature du ticket (L1-ACC-01 ; ADR 0086 : « clé absente : route fermée ») : aucun émetteur de
 * jetons du passager, donc aucune connexion possible ; le code n'est pas consommé par une tentative qui ne peut pas
 * aboutir. De plus, la route {@code verifyOtp} n'existe pas encore (partie 2, issue #671) : le test sur les routes est à
 * retirer avec la partie qui l'ajoute. Les tests de configuration ne règlent aucune clé : {@link PassengerTicketStartupTests}
 * couvre le cœur avec une clé.
 */
@SpringBootTest
@Import({TestDatabaseConfiguration.class, OtpTestConfiguration.class})
class PassengerLoginNotExposedIntegrationTests {

    private static final String PHONE = "+221770001251";

    @Autowired
    private ApplicationContext context;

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
    void noRouteServesVerifyOtp() {
        List<String> patterns = context.getBeansOfType(RequestMappingHandlerMapping.class).values().stream()
                .flatMap(mapping -> mapping.getHandlerMethods().keySet().stream())
                .map(RequestMappingInfo::getPathPatternsCondition)
                .filter(condition -> condition != null)
                .flatMap(condition -> condition.getPatternValues().stream())
                .toList();

        assertThat(patterns).contains("/api/v1/auth/otp/requests");
        assertThat(patterns).noneMatch(pattern -> pattern.startsWith("/api/v1/auth/otp/verifications"));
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
