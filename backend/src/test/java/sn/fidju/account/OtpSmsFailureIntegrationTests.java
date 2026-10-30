package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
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
 * Échec de la passerelle SMS (C81) : la demande en cours d'émission est annulée, la précédente reste active et
 * vérifiable, l'état du numéro (essais, blocage) est inchangé et le code n'apparaît dans aucun journal.
 *
 * <p>Mêmes réglages que {@link OtpConfiguredParametersIntegrationTests} (journaux du cœur et SQL d'Hibernate en
 * {@code DEBUG}, code de 8 chiffres, délai avant renvoi de 60 secondes), pour partager son contexte Spring.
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
class OtpSmsFailureIntegrationTests {

    private static final String PHONE = "+221770000301";
    private static final String PHONE_MASKED = "+22177*****01";
    private static final String NEW_PHONE = "+221770000302";

    @Autowired
    private OtpService otp;

    @Autowired
    private MutableClock clock;

    @Autowired
    private CapturingSmsGateway sms;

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
    void smsFailureCancelsTheRequestAndKeepsThePreviousOneActive(CapturedOutput output) {
        OtpRequestCreated previous = otp.request(PHONE, Language.FR);
        String previousCode = sms.lastCode();
        // Un essai erroné, pour vérifier que le compteur du numéro n'est pas touché par l'échec.
        assertThat(error(() -> otp.verify(previous.otpRequestId(), PHONE, wrong(previousCode))).code())
                .isEqualTo(OtpErrorCode.OTP_INVALID);
        List<String> requestsBefore = requestRows();
        String stateBefore = phoneStateRow(PHONE);
        assertThat(stateBefore).contains("\"failed_attempts\":1").contains("\"locked_until\":null");

        clock.advance(Duration.ofSeconds(60));
        RuntimeException failure = new IllegalStateException("Fournisseur SMS indisponible (test).");
        sms.failNextSend(failure);
        Throwable thrown = catchThrowable(() -> otp.request(PHONE, Language.WO));

        // L'exception de la passerelle remonte telle quelle, la transaction est annulée.
        assertThat(thrown).isSameAs(failure);
        assertThat(sms.failedCodes()).singleElement().satisfies(code -> assertThat(code).matches("[0-9]{8}"));
        String failedCode = sms.failedCodes().get(0);
        assertThat(sms.sent()).hasSize(1);

        // Aucune nouvelle ligne, la précédente n'est pas remplacée ; état du numéro inchangé (essais, blocage).
        assertThat(requestRows()).isEqualTo(requestsBefore).hasSize(1);
        assertThat(phoneStateRow(PHONE)).isEqualTo(stateBefore);

        // La demande précédente reste active et vérifiable avec son code.
        VerifiedPhoneNumber verified = otp.verify(previous.otpRequestId(), PHONE, previousCode);
        assertThat(verified.otpRequestId()).isEqualTo(previous.otpRequestId());

        // Journaux : ni le code envoyé, ni celui dont l'envoi a échoué, ni le numéro en clair.
        assertThat(output.getAll())
                .doesNotContain(failedCode)
                .doesNotContain(previousCode)
                .doesNotContain(PHONE)
                .contains(PHONE_MASKED);
    }

    @Test
    void smsFailureOnTheFirstRequestOfANumberLeavesNothing(CapturedOutput output) {
        RuntimeException failure = new IllegalStateException("Fournisseur SMS indisponible (test).");
        sms.failNextSend(failure);

        assertThat(catchThrowable(() -> otp.request(NEW_PHONE, null))).isSameAs(failure);

        String failedCode = sms.failedCodes().get(0);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.otp_requests WHERE phone_number = ?", Integer.class, NEW_PHONE))
                .isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.otp_phone_states WHERE phone_number = ?",
                        Integer.class,
                        NEW_PHONE))
                .isZero();
        assertThat(sms.sent()).isEmpty();
        assertThat(output.getAll()).doesNotContain(failedCode).doesNotContain(NEW_PHONE);
    }

    /** Toutes les demandes, ligne entière (dont {@code superseded_at} et {@code consumed_at}), dans un ordre stable. */
    private List<String> requestRows() {
        return jdbc.queryForList(
                "SELECT row_to_json(r)::text FROM fidju.otp_requests r ORDER BY r.created_at, r.id", String.class);
    }

    /** Ligne entière de l'état du numéro (compteur, fin de blocage, date de mise à jour). */
    private String phoneStateRow(String phone) {
        return jdbc.queryForObject(
                "SELECT row_to_json(s)::text FROM fidju.otp_phone_states s WHERE phone_number = ?",
                String.class,
                phone);
    }
}
