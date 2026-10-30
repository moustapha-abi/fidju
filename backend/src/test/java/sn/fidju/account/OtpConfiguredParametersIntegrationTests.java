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
 * Paramètres réglés (code de 8 chiffres, délai avant renvoi de 60 secondes) et journaux du cœur au niveau
 * {@code DEBUG}, SQL d'Hibernate compris : le code n'apparaît dans aucun journal, sur tout le parcours, ni quand la
 * passerelle SMS échoue (C81).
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
                .contains("+22177*****01")
                .contains("bloqué");
    }

    // ---------------------------------------------------------------- échec de la passerelle SMS (C81)

    @Test
    void smsGatewayFailureCancelsTheRequestAndKeepsThePreviousOne(CapturedOutput output) {
        IllegalStateException providerFailure = new IllegalStateException("Fournisseur SMS indisponible.");

        Throwable thrown = requestWhileTheSmsGatewayFails(providerFailure, output);

        assertThat(thrown).isSameAs(providerFailure);
    }

    /**
     * Une exception contrôlée levée sans être déclarée (bibliothèque cliente, autre langage de la JVM) annule aussi la
     * demande : sans {@code rollbackFor = Exception.class}, Spring validerait la transaction, la demande serait
     * enregistrée sans SMS et la précédente remplacée.
     */
    @Test
    void checkedExceptionFromTheSmsGatewayAlsoCancelsTheRequest(CapturedOutput output) {
        IOException providerFailure = new IOException("Fournisseur SMS injoignable.");

        Throwable thrown = requestWhileTheSmsGatewayFails(providerFailure, output);

        // Le proxy transactionnel enveloppe l'exception contrôlée que la méthode ne déclare pas.
        assertThat(thrown).isInstanceOf(UndeclaredThrowableException.class).cause().isSameAs(providerFailure);
    }

    @Test
    void smsGatewayFailureOnTheFirstRequestOfANumberLeavesNoRow(CapturedOutput output) {
        int issuedBefore = issuedLogLines(output);
        sms.failNextSendWith(new IllegalStateException("Fournisseur SMS indisponible."));

        Throwable thrown = catchThrowable(() -> otp.request(PHONE, Language.FR));

        assertThat(thrown).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.otp_requests", Integer.class)).isZero();
        // L'état du numéro, créé au début de la demande, disparaît avec elle.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.otp_phone_states", Integer.class)).isZero();
        assertThat(sms.sent()).isEmpty();
        assertThat(issuedLogLines(output)).isEqualTo(issuedBefore);
        String notSent = sms.failed().get(0).digits();
        assertThat(output.getAll()).doesNotContain(notSent).doesNotContain(PHONE);

        // Le numéro peut redemander un code tout de suite : la demande échouée ne compte ni pour le délai avant
        // renvoi, ni pour la limite par numéro.
        otp.request(PHONE, Language.FR);
        assertThat(sms.sent()).hasSize(1);
    }

    /**
     * Fin de blocage atteinte : la demande lève le blocage et remet le compteur à zéro avant l'envoi. Si l'envoi
     * échoue, ces changements sont annulés avec la demande : l'état du numéro est celui d'avant.
     */
    @Test
    void smsGatewayFailureAfterALockEndsLeavesThePhoneStateUnchanged(CapturedOutput output) {
        OtpRequestCreated created = otp.request(PHONE, null);
        String code = sms.lastCode();
        for (int i = 0; i < 5; i++) {
            error(() -> otp.verify(created.otpRequestId(), PHONE, wrong(code)));
        }
        clock.advance(Duration.ofMinutes(15));
        List<String> requestsBefore = rows("otp_requests");
        List<String> statesBefore = rows("otp_phone_states");
        assertThat(jdbc.queryForObject(
                        "SELECT failed_attempts = 5 AND locked_until IS NOT NULL FROM fidju.otp_phone_states"
                                + " WHERE phone_number = ?",
                        Boolean.class,
                        PHONE))
                .isTrue();
        sms.failNextSendWith(new IllegalStateException("Fournisseur SMS indisponible."));

        Throwable thrown = catchThrowable(() -> otp.request(PHONE, Language.WO));

        assertThat(thrown).isInstanceOf(IllegalStateException.class);
        assertThat(rows("otp_phone_states")).isEqualTo(statesBefore);
        assertThat(rows("otp_requests")).isEqualTo(requestsBefore);
        assertThat(output.getAll()).doesNotContain(sms.failed().get(0).digits());

        // Une demande servie ensuite lève bien le blocage.
        otp.request(PHONE, Language.WO);
        assertThat(jdbc.queryForObject(
                        "SELECT failed_attempts = 0 AND locked_until IS NULL FROM fidju.otp_phone_states"
                                + " WHERE phone_number = ?",
                        Boolean.class,
                        PHONE))
                .isTrue();
    }

    /**
     * Une demande servie, un essai erroné compté sur le numéro, puis une nouvelle demande dont l'envoi échoue avec
     * {@code providerFailure}. Vérifie qu'aucune ligne n'a changé (ni nouvelle demande, ni demande précédente
     * remplacée, ni état du numéro modifié), que la demande précédente reste vérifiable et que ni le code non envoyé
     * ni le code précédent n'apparaissent dans les journaux. Rend l'exception reçue par l'appelant.
     */
    private Throwable requestWhileTheSmsGatewayFails(Throwable providerFailure, CapturedOutput output) {
        OtpRequestCreated previous = otp.request(PHONE, Language.FR);
        String previousCode = sms.lastCode();
        assertThat(error(() -> otp.verify(previous.otpRequestId(), PHONE, wrong(previousCode))).code())
                .isEqualTo(OtpErrorCode.OTP_INVALID);
        clock.advance(Duration.ofSeconds(60));
        List<String> requestsBefore = rows("otp_requests");
        List<String> statesBefore = rows("otp_phone_states");
        int issuedBefore = issuedLogLines(output);
        sms.failNextSendWith(providerFailure);

        Throwable thrown = catchThrowable(() -> otp.request(PHONE, Language.WO));

        assertThat(thrown).isNotNull().isNotInstanceOf(OtpException.class);
        assertThat(rows("otp_requests")).isEqualTo(requestsBefore).hasSize(1);
        assertThat(jdbc.queryForObject(
                        "SELECT consumed_at IS NULL AND superseded_at IS NULL FROM fidju.otp_requests WHERE id = ?",
                        Boolean.class,
                        previous.otpRequestId()))
                .isTrue();
        assertThat(rows("otp_phone_states")).isEqualTo(statesBefore).hasSize(1);
        assertThat(jdbc.queryForObject(
                        "SELECT failed_attempts FROM fidju.otp_phone_states WHERE phone_number = ?",
                        Integer.class,
                        PHONE))
                .isEqualTo(1);
        assertThat(sms.sent()).hasSize(1);
        assertThat(sms.failed()).singleElement().satisfies(failed -> assertThat(failed.digits()).matches("[0-9]{8}"));
        String notSent = sms.failed().get(0).digits();
        // Aucune ligne « Code de connexion émis » de plus : l'envoi n'est jamais annoncé comme fait.
        assertThat(issuedLogLines(output)).isEqualTo(issuedBefore);

        VerifiedPhoneNumber verified = otp.verify(previous.otpRequestId(), PHONE, previousCode);

        assertThat(verified.otpRequestId()).isEqualTo(previous.otpRequestId());
        assertThat(List.of(notSent, previousCode)).allSatisfy(code -> assertThat(output.getAll()).doesNotContain(code));
        assertThat(output.getAll()).doesNotContain(PHONE);
        return thrown;
    }

    /**
     * Nombre de lignes « Code de connexion émis » capturées (début du message, sans accent pour ne pas dépendre de
     * l'encodage de la sortie). La capture de la classe et celle du test se cumulent dans
     * {@link CapturedOutput#getAll()} : seule une comparaison avant et après a un sens.
     */
    private static int issuedLogLines(CapturedOutput output) {
        String all = output.getAll();
        String fragment = "Code de connexion";
        int count = 0;
        for (int at = all.indexOf(fragment); at >= 0; at = all.indexOf(fragment, at + fragment.length())) {
            count++;
        }
        return count;
    }

    /** Lignes de la table en JSON (octets compris, en hexadécimal), dans un ordre stable. */
    private List<String> rows(String table) {
        return jdbc.queryForList(
                "SELECT row_to_json(t)::text FROM fidju." + table + " t ORDER BY t.id", String.class);
    }
}
