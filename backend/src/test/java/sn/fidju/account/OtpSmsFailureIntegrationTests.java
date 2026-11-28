package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static sn.fidju.account.OtpServiceIntegrationTests.error;
import static sn.fidju.account.OtpServiceIntegrationTests.wrong;

import java.io.IOException;
import java.lang.reflect.UndeclaredThrowableException;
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
 * Échec de la passerelle SMS (C81) : la demande en cours d'émission est annulée, quelle que soit l'exception levée,
 * la précédente reste active et vérifiable, l'état du numéro (essais, blocage) est inchangé, aucun envoi n'est
 * journalisé comme fait et le code n'apparaît dans aucun journal.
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

    /** Début du message journalisé quand un code est émis (sans accent, pour ne pas dépendre de l'encodage). */
    private static final String ISSUED_LOG = "Code de connexion";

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
    void smsFailureCancelsTheRequestAndKeepsThePreviousOneActive(CapturedOutput output) {
        RuntimeException failure = new IllegalStateException("Fournisseur SMS indisponible (test).");

        Throwable thrown = requestWhileTheSmsGatewayFails(failure, output);

        // L'exception de la passerelle remonte telle quelle.
        assertThat(thrown).isSameAs(failure);
    }

    /**
     * Une exception contrôlée levée sans être déclarée (bibliothèque cliente, autre langage de la JVM) annule aussi la
     * demande. Sans {@code rollbackFor = Exception.class} sur {@link OtpService}, Spring validerait la transaction :
     * la demande serait enregistrée sans SMS et la précédente remplacée.
     */
    @Test
    void checkedExceptionFromTheSmsGatewayAlsoCancelsTheRequest(CapturedOutput output) {
        IOException failure = new IOException("Fournisseur SMS injoignable (test).");

        Throwable thrown = requestWhileTheSmsGatewayFails(failure, output);

        // Le proxy transactionnel enveloppe l'exception contrôlée que la méthode ne déclare pas.
        assertThat(thrown).isInstanceOf(UndeclaredThrowableException.class).cause().isSameAs(failure);
    }

    /**
     * Refus de la politique d'envoi (liste fermée, plafond) : demandé avant la création du code, il ne laisse aucune
     * ligne, ne change pas l'état du numéro et lève l'exception unique de la SPI ({@link OtpSendException}).
     */
    @Test
    void sendPolicyRefusalCreatesNoCodeAndRaisesTheSingleSendError(CapturedOutput output) {
        OtpRequestCreated previous = otp.request(PHONE, Language.FR);
        String previousCode = sms.lastCode();
        clock.advance(Duration.ofSeconds(60));
        List<String> requestsBefore = requestRows();
        String stateBefore = phoneStateRow(PHONE);
        sms.refuseNextAuthorization();

        Throwable thrown = catchThrowable(() -> otp.request(PHONE, Language.WO));

        assertThat(thrown).isInstanceOf(OtpSendException.class).hasMessage(OtpSendException.MESSAGE);
        assertThat(sms.sent()).hasSize(1);
        assertThat(sms.failedCodes()).isEmpty();
        assertThat(requestRows()).isEqualTo(requestsBefore);
        assertThat(phoneStateRow(PHONE)).isEqualTo(stateBefore);
        assertThat(otp.verify(previous.otpRequestId(), PHONE, previousCode).otpRequestId())
                .isEqualTo(previous.otpRequestId());
        assertThat(output.getAll()).doesNotContain(previousCode).doesNotContain(PHONE);
    }

    @Test
    void smsFailureOnTheFirstRequestOfANumberLeavesNothing(CapturedOutput output) {
        RuntimeException failure = new IllegalStateException("Fournisseur SMS indisponible (test).");
        int issuedBefore = issuedLogLines(output);
        sms.failNextSend(failure);

        assertThat(catchThrowable(() -> otp.request(NEW_PHONE, null))).isSameAs(failure);

        String failedCode = sms.failedCodes().get(0);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.otp_requests WHERE phone_number = ?", Integer.class, NEW_PHONE))
                .isZero();
        // L'état du numéro, créé au début de la demande, disparaît avec elle.
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.otp_phone_states WHERE phone_number = ?",
                        Integer.class,
                        NEW_PHONE))
                .isZero();
        assertThat(sms.sent()).isEmpty();
        assertThat(issuedLogLines(output)).isEqualTo(issuedBefore);
        assertThat(output.getAll()).doesNotContain(failedCode).doesNotContain(NEW_PHONE);

        // Le numéro peut redemander un code aussitôt : la demande échouée ne compte ni pour le délai avant renvoi, ni
        // pour la limite par numéro.
        otp.request(NEW_PHONE, null);
        assertThat(sms.sent()).hasSize(1);
    }

    /**
     * Fin de blocage atteinte : la demande lève le blocage et remet le compteur à zéro avant l'envoi. Si l'envoi
     * échoue, ces changements sont annulés avec la demande : l'état du numéro est celui d'avant.
     */
    @Test
    void smsFailureAfterALockEndsLeavesThePhoneStateUnchanged(CapturedOutput output) {
        OtpRequestCreated created = otp.request(PHONE, null);
        String code = sms.lastCode();
        for (int i = 0; i < 5; i++) {
            error(() -> otp.verify(created.otpRequestId(), PHONE, wrong(code)));
        }
        clock.advance(Duration.ofMinutes(15));
        List<String> requestsBefore = requestRows();
        String stateBefore = phoneStateRow(PHONE);
        assertThat(stateBefore).contains("\"failed_attempts\":5").doesNotContain("\"locked_until\":null");
        RuntimeException failure = new IllegalStateException("Fournisseur SMS indisponible (test).");
        sms.failNextSend(failure);

        assertThat(catchThrowable(() -> otp.request(PHONE, Language.WO))).isSameAs(failure);

        assertThat(phoneStateRow(PHONE)).isEqualTo(stateBefore);
        assertThat(requestRows()).isEqualTo(requestsBefore);
        assertThat(output.getAll()).doesNotContain(sms.failedCodes().get(0));

        // Une demande servie ensuite lève bien le blocage.
        otp.request(PHONE, Language.WO);
        assertThat(phoneStateRow(PHONE)).contains("\"failed_attempts\":0").contains("\"locked_until\":null");
    }

    /**
     * Une demande servie, un essai erroné compté sur le numéro, puis une nouvelle demande dont l'envoi échoue avec
     * {@code failure}. Vérifie qu'aucune ligne n'a changé (ni nouvelle demande, ni demande précédente remplacée, ni
     * état du numéro modifié), qu'aucun envoi n'est journalisé, que la demande précédente reste vérifiable et que ni
     * le code non envoyé ni le code précédent n'apparaissent dans les journaux. Rend l'exception reçue par l'appelant.
     */
    private Throwable requestWhileTheSmsGatewayFails(Throwable failure, CapturedOutput output) {
        OtpRequestCreated previous = otp.request(PHONE, Language.FR);
        String previousCode = sms.lastCode();
        // Un essai erroné, pour vérifier que le compteur du numéro n'est pas touché par l'échec.
        assertThat(error(() -> otp.verify(previous.otpRequestId(), PHONE, wrong(previousCode))).code())
                .isEqualTo(OtpErrorCode.OTP_INVALID);
        List<String> requestsBefore = requestRows();
        String stateBefore = phoneStateRow(PHONE);
        assertThat(stateBefore).contains("\"failed_attempts\":1").contains("\"locked_until\":null");

        clock.advance(Duration.ofSeconds(60));
        int issuedBefore = issuedLogLines(output);
        sms.failNextSend(failure);
        Throwable thrown = catchThrowable(() -> otp.request(PHONE, Language.WO));

        assertThat(thrown).isNotNull().isNotInstanceOf(OtpException.class);
        assertThat(sms.failedCodes()).singleElement().satisfies(code -> assertThat(code).matches("[0-9]{8}"));
        String failedCode = sms.failedCodes().get(0);
        assertThat(sms.sent()).hasSize(1);
        // Aucun « Code de connexion émis » de plus : l'envoi n'est jamais annoncé comme fait.
        assertThat(issuedLogLines(output)).isEqualTo(issuedBefore);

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
        return thrown;
    }

    /**
     * Nombre de lignes « Code de connexion émis » capturées. La capture de la classe et celle du test se cumulent dans
     * {@link CapturedOutput#getAll()} : seule une comparaison avant et après a un sens.
     */
    private static int issuedLogLines(CapturedOutput output) {
        String all = output.getAll();
        int count = 0;
        for (int at = all.indexOf(ISSUED_LOG); at >= 0; at = all.indexOf(ISSUED_LOG, at + ISSUED_LOG.length())) {
            count++;
        }
        return count;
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
