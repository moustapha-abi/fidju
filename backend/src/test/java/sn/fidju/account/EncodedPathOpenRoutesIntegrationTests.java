package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static sn.fidju.account.EncodedPathSupport.REQUESTS;
import static sn.fidju.account.EncodedPathSupport.VERIFICATIONS;

import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Routes {@code requestOtp} et {@code verifyOtp} <strong>ouvertes</strong>, sur un vrai Tomcat : d'abord limite intacte,
 * puis limite épuisée, un chemin écrit autrement que le chemin exact (pourcentage, point-virgule, barre finale, double
 * barre, segment {@code .}) n'est jamais servi : ni demande, ni SMS, ni code consommé, ni compte, et il ne contourne pas
 * la limite par adresse. Seuils d'essai propres au test (2 appels par adresse et par heure, pour chaque route).
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
            "fidju.anonymous-access.verify-otp.per-ip-limit=2",
            "fidju.anonymous-access.verify-otp.per-ip-window=1h",
            "fidju.anonymous-access.request-otp.per-ip-limit=2",
            "fidju.anonymous-access.request-otp.per-ip-window=1h",
            "fidju.account.otp.global-sms-limit=100000",
            "fidju.account.otp.global-sms-window=1h",
            "fidju.account.otp.min-response-time=150ms"
        })
@Import({
    TestJwtDecoderConfiguration.class,
    TestDatabaseConfiguration.class,
    OtpTestConfiguration.class,
    EncodedPathOpenRoutesIntegrationTests.Issuer.class
})
class EncodedPathOpenRoutesIntegrationTests {

    private static final String PHONE = "+221770001511";

    @TestConfiguration(proxyBeanMethods = false)
    static class Issuer {

        @Bean
        TestPassengerTokenIssuer encodedPathTokenIssuer(DataSource dataSource) {
            return new TestPassengerTokenIssuer(dataSource);
        }
    }

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private OtpService otp;

    @Autowired
    private CapturingOtpSender sms;

    @Autowired
    private TestPassengerTokenIssuer issuer;

    @BeforeEach
    void reset() {
        jdbc.update("DELETE FROM fidju.passenger_keycloak_usernames");
        jdbc.update("DELETE FROM fidju.otp_requests");
        jdbc.update("DELETE FROM fidju.otp_phone_states");
        jdbc.update("DELETE FROM fidju.account_idempotent_requests");
        jdbc.update("DELETE FROM fidju.users WHERE phone_number = ?", PHONE);
        sms.clear();
        issuer.reset();
    }

    @Test
    void anotherWritingOfThePathIsNeverServedWhateverTheStateOfTheLimit() {
        OtpRequestCreated created = otp.request(PHONE, null);
        String code = sms.lastCode();
        String verifyBody = EncodedPathSupport.verifyBody(created.otpRequestId(), PHONE, code);
        int requestsBefore = count("otp_requests");
        int smsBefore = sms.sent().size();

        // 1. Route ouverte, limite intacte.
        assertNotServed(verifyBody);
        assertThat(count("otp_requests")).isEqualTo(requestsBefore);
        assertThat(sms.sent()).hasSize(smsBefore);

        // 2. Limite épuisée par des appels au chemin exact (2 par route), le troisième est refusé.
        for (int call = 0; call < 2; call++) {
            assertThat(EncodedPathSupport.post(
                            port, VERIFICATIONS, EncodedPathSupport.verifyBody(UUID.randomUUID(), PHONE, "123456")))
                    .isEqualTo(422);
            assertThat(EncodedPathSupport.post(
                            port, REQUESTS, EncodedPathSupport.requestBody("+22177000152" + call)))
                    .isEqualTo(202);
        }
        assertThat(EncodedPathSupport.post(port, VERIFICATIONS, verifyBody)).isEqualTo(429);
        assertThat(EncodedPathSupport.post(port, REQUESTS, EncodedPathSupport.requestBody("+221770001529")))
                .isEqualTo(429);
        int requestsExhausted = count("otp_requests");
        int smsExhausted = sms.sent().size();
        assertThat(requestsExhausted).isEqualTo(requestsBefore + 2);

        // 3. Limite épuisée : les autres écritures ne sont toujours pas servies.
        assertNotServed(verifyBody);
        assertThat(count("otp_requests")).isEqualTo(requestsExhausted);
        assertThat(sms.sent()).hasSize(smsExhausted);
        assertThat(count("account_idempotent_requests")).isEqualTo(2);
    }

    /** Aucun chemin de variante n'est servi : ni jeton rendu, ni code consommé, ni compte, ni demande ni SMS. */
    private void assertNotServed(String verifyBody) {
        int requests = count("otp_requests");
        int sent = sms.sent().size();
        for (String path : EncodedPathSupport.variantsOfVerifications()) {
            assertThat(EncodedPathSupport.post(port, path, verifyBody)).as(path).isNotIn(200, 422, 429);
        }
        for (String path : EncodedPathSupport.variantsOfRequests()) {
            assertThat(EncodedPathSupport.post(port, path, EncodedPathSupport.requestBody("+221770001530")))
                    .as(path)
                    .isNotIn(200, 202, 429);
        }
        assertThat(count("otp_requests")).isEqualTo(requests);
        assertThat(sms.sent()).hasSize(sent);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.otp_requests WHERE phone_number = ? AND consumed_at IS NOT NULL",
                        Integer.class,
                        PHONE))
                .isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT coalesce(max(failed_attempts), 0) FROM fidju.otp_phone_states WHERE phone_number = ?",
                        Integer.class,
                        PHONE))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.users WHERE phone_number = ?", Long.class, PHONE))
                .isZero();
        assertThat(issuer.issuedFor()).isEmpty();
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM fidju." + table, Integer.class);
    }
}
