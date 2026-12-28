package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static sn.fidju.account.EncodedPathSupport.REQUESTS;
import static sn.fidju.account.EncodedPathSupport.VERIFICATIONS;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Routes {@code requestOtp} et {@code verifyOtp} <strong>fermées</strong> (aucune limite, aucune clé de signature), sur un
 * vrai Tomcat : un chemin qui ne s'écrit pas comme le chemin exact (pourcentage, point-virgule, barre finale, double
 * barre, segment {@code .}) ne les ouvre pas. Le filtre compare le chemin brut, l'autorisation le chemin décodé : sans
 * l'attribut d'admission, ces chemins passaient la règle sans traverser la fermeture. Le service n'est jamais appelé :
 * aucune demande ni SMS créés, aucun code consommé, aucun essai compté.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class, OtpTestConfiguration.class})
class EncodedPathClosedRoutesIntegrationTests {

    private static final String PHONE = "+221770001501";

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private OtpService otp;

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
    void anotherWritingOfTheRequestPathDoesNotReachTheClosedRoute() {
        for (String path : EncodedPathSupport.variantsOfRequests()) {
            int status = EncodedPathSupport.post(port, path, EncodedPathSupport.requestBody("+221770001502"));
            assertThat(status).as(path).isNotIn(200, 202, 422, 429);
        }
        // Le chemin exact, lui, est fermé : 401.
        assertThat(EncodedPathSupport.post(port, REQUESTS, EncodedPathSupport.requestBody("+221770001502")))
                .isEqualTo(401);

        assertThat(count("otp_requests")).isZero();
        assertThat(count("account_idempotent_requests")).isZero();
        assertThat(sms.sent()).isEmpty();
    }

    @Test
    void anotherWritingOfTheVerificationPathDoesNotReachTheClosedRoute() {
        OtpRequestCreated created = otp.request(PHONE, null);
        String code = sms.lastCode();
        String body = EncodedPathSupport.verifyBody(created.otpRequestId(), PHONE, code);

        for (String path : EncodedPathSupport.variantsOfVerifications()) {
            assertThat(EncodedPathSupport.post(port, path, body)).as(path).isNotIn(200, 422, 429);
        }
        assertThat(EncodedPathSupport.post(port, VERIFICATIONS, body)).isEqualTo(401);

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

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM fidju." + table, Integer.class);
    }
}
