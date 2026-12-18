package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static sn.fidju.account.OtpServiceIntegrationTests.error;
import static sn.fidju.account.OtpServiceIntegrationTests.wrong;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.shared.Language;

/**
 * Paramètres réglés (code de 8 chiffres, délai avant renvoi de 60 secondes) et journaux du cœur au niveau
 * {@code DEBUG}, SQL d'Hibernate compris : le code n'apparaît dans aucun journal, sur tout le parcours.
 */
@SpringBootTest(
        properties = {
            "fidju.account.otp.code-length=8",
            "fidju.account.otp.resend-delay=60s",
            "logging.level.sn.fidju=DEBUG",
            "logging.level.org.hibernate.SQL=DEBUG"
        })
@Import({TestDatabaseConfiguration.class, OtpTestConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class OtpConfiguredParametersIntegrationTests {

    private static final String PHONE = "+221770000201";

    @Autowired
    private OtpService otp;

    @Autowired
    private MutableClock clock;

    @Autowired
    private CapturingOtpSender sms;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void reset() {
        jdbc.update("DELETE FROM fidju.otp_requests");
        jdbc.update("DELETE FROM fidju.otp_phone_states");
        clock.set(OtpTestConfiguration.START);
        sms.clear();
    }

    @Test
    void configuredCodeLengthIsUsed() {
        otp.request(PHONE, null);

        assertThat(sms.lastCode()).matches("[0-9]{8}");
    }

    @Test
    void resendDelayIsAppliedWhenConfigured() {
        OtpRequestCreated first = otp.request(PHONE, null);
        assertThat(first.resendAvailableAt()).isEqualTo(OtpTestConfiguration.START.plusSeconds(60));

        clock.advance(Duration.ofSeconds(30));
        OtpException tooSoon = error(() -> otp.request(PHONE, null));

        assertThat(tooSoon.code()).isEqualTo(OtpErrorCode.OTP_RESEND_TOO_SOON);
        assertThat(tooSoon.code().httpStatus()).isEqualTo(429);
        assertThat(tooSoon.retryAfterSeconds()).hasValue(30);
        assertThat(sms.sent()).hasSize(1);

        clock.advance(Duration.ofSeconds(30));
        OtpRequestCreated second = otp.request(PHONE, null);
        assertThat(second.resendAvailableAt()).isEqualTo(OtpTestConfiguration.START.plusSeconds(120));
        assertThat(sms.sent()).hasSize(2);
    }

    @Test
    void codeNeverAppearsInLogs(CapturedOutput output) {
        // Demande, essais erronés, renvoi trop tôt, remplacement, blocage, demande refusée, fin du blocage, succès.
        OtpRequestCreated first = otp.request(PHONE, Language.FR);
        String firstCode = sms.lastCode();
        error(() -> otp.verify(first.otpRequestId(), PHONE, wrong(firstCode)));
        error(() -> otp.verify(first.otpRequestId(), PHONE, wrong(firstCode)));
        clock.advance(Duration.ofSeconds(30));
        error(() -> otp.request(PHONE, Language.FR));
        clock.advance(Duration.ofSeconds(30));

        OtpRequestCreated second = otp.request(PHONE, Language.WO);
        String secondCode = sms.lastCode();
        error(() -> otp.verify(first.otpRequestId(), PHONE, firstCode));
        for (int i = 0; i < 3; i++) {
            error(() -> otp.verify(second.otpRequestId(), PHONE, wrong(secondCode)));
        }
        assertThat(error(() -> otp.verify(second.otpRequestId(), PHONE, secondCode)).code())
                .isEqualTo(OtpErrorCode.OTP_LOCKED);
        error(() -> otp.request(PHONE, Language.WO));

        clock.advance(Duration.ofMinutes(15));
        OtpRequestCreated third = otp.request(PHONE, null);
        String thirdCode = sms.lastCode();
        otp.verify(third.otpRequestId(), PHONE, thirdCode);

        List<String> codes = List.of(firstCode, secondCode, thirdCode);
        assertThat(codes).allSatisfy(code -> assertThat(output.getAll()).doesNotContain(code));
        assertThat(output.getAll())
                .doesNotContain(PHONE)
                // ADR 0062, décision 4 : demande, blocage et vérification n'écrivent que +221 et les deux derniers chiffres.
                .doesNotContain("+22177")
                .doesNotContain("770000")
                .contains("+221*******01")
                .contains("bloqué")
                .contains("vérifié par code de connexion");
    }
}
