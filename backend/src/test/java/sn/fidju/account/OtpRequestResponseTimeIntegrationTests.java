package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Temps de réponse de {@code requestOtp} avec un fournisseur SMS lent (250 ms simulées, envoyées en asynchrone : ADR 0076,
 * décision 1) et un minimum de 500 ms (valeurs d'essai) : un numéro de passager (SMS envoyé, lent) et un numéro de
 * chauffeur ou du back-office (aucun SMS) durent tous deux au moins le minimum, et leur écart reste borné.
 */
@SpringBootTest(
        properties = {
            "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
            "fidju.anonymous-access.request-otp.per-ip-limit=100000",
            "fidju.anonymous-access.request-otp.per-ip-window=1h",
            "fidju.account.otp.global-sms-limit=100000",
            "fidju.account.otp.global-sms-window=1h",
            "fidju.account.otp.min-response-time=500ms"
        })
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class, OtpTestConfiguration.class})
class OtpRequestResponseTimeIntegrationTests {

    private static final String PASSENGER_PHONE = "+221770000901";
    private static final String DRIVER_PHONE = "+221770000902";
    private static final String BACK_OFFICE_PHONE = "+221770000903";
    private static final Duration MINIMUM = Duration.ofMillis(500);
    private static final Duration MAX_GAP = Duration.ofMillis(250);

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MutableClock clock;

    @Autowired
    private CapturingOtpSender sms;

    @BeforeEach
    void reset() {
        jdbc.update("DELETE FROM fidju.otp_requests");
        jdbc.update("DELETE FROM fidju.otp_phone_states");
        jdbc.update("DELETE FROM fidju.account_idempotent_requests");
        jdbc.update("DELETE FROM fidju.user_driver_profiles");
        jdbc.update("DELETE FROM fidju.users");
        clock.set(OtpTestConfiguration.START);
        sms.clear();
        insertUser(DRIVER_PHONE, "DRIVER");
        insertUser(BACK_OFFICE_PHONE, "OPERATOR");
    }

    @Test
    void passengerAndStaffNumbersTakeComparableTimesWithASlowProvider() throws Exception {
        // Échauffement : la première demande du contexte coûte plus cher que les suivantes.
        call("+221770000904");
        sms.delaySends(250);

        Duration passenger = call(PASSENGER_PHONE);
        Duration driver = call(DRIVER_PHONE);
        Duration backOffice = call(BACK_OFFICE_PHONE);

        assertThat(passenger).isGreaterThanOrEqualTo(MINIMUM);
        assertThat(driver).isGreaterThanOrEqualTo(MINIMUM);
        assertThat(backOffice).isGreaterThanOrEqualTo(MINIMUM);
        assertThat(passenger.minus(driver).abs()).isLessThan(MAX_GAP);
        assertThat(passenger.minus(backOffice).abs()).isLessThan(MAX_GAP);
        assertThat(sms.sent()).extracting(sent -> sent.recipient().value())
                .containsExactly("+221770000904", PASSENGER_PHONE);
    }

    private Duration call(String phone) throws Exception {
        long started = System.nanoTime();
        OtpAsync.perform(mvc, post("/api/v1/auth/otp/requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phoneNumber\":\"" + phone + "\"}")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .with(request -> {
                            request.setRemoteAddr("203.0.113.60");
                            return request;
                        }))
                .andExpect(status().isAccepted());
        return Duration.ofNanos(System.nanoTime() - started);
    }

    private void insertUser(String phone, String role) {
        UUID id = UUID.randomUUID();
        Timestamp at = Timestamp.from(OtpTestConfiguration.START.minus(Duration.ofDays(1)));
        jdbc.update(
                "INSERT INTO fidju.users (id, phone_number, first_name, last_name, roles, enabled, created_at,"
                        + " created_by_id, updated_at, updated_by_id)"
                        + " VALUES (?, ?, 'Test', 'Compte', CAST(string_to_array(?, ',') AS varchar(20)[]), true, ?,"
                        + " ?, ?, ?)",
                id, phone, role, at, id, at, id);
    }
}
