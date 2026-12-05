package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static sn.fidju.account.OtpServiceIntegrationTests.error;

import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.shared.Language;

/**
 * Envoi asynchrone du code de connexion (ADR 0076, décision 1), au niveau du service, sur une vraie base : l'envoi n'a
 * lieu qu'après la validation de la transaction de la demande ; l'échec du fournisseur, le refus de la politique
 * d'envoi et un envoi lent ne changent ni le retour du service, ni la demande enregistrée, ni l'état du numéro ; le
 * code n'apparaît dans aucun journal.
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
class OtpSmsAsyncDeliveryIntegrationTests {

    private static final String PHONE = "+221770000301";
    private static final String PHONE_MASKED = "+22177*****01";
    private static final String NEW_PHONE = "+221770000302";

    @Autowired
    private OtpService otp;

    @Autowired
    private MutableClock clock;

    @Autowired
    private CapturingOtpSender sms;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private MeterRegistry meters;

    @BeforeEach
    void reset() {
        jdbc.update("DELETE FROM fidju.otp_requests");
        jdbc.update("DELETE FROM fidju.otp_phone_states");
        clock.set(OtpTestConfiguration.START);
        sms.clear();
    }

    @Test
    void theCodeIsSentOnlyAfterTheTransactionCommits() {
        TransactionTemplate transaction = new TransactionTemplate(transactions);

        OtpRequestCreated created = transaction.execute(status -> {
            OtpRequestCreated inside = otp.request(PHONE, Language.FR);
            // Transaction encore ouverte : rien n'est parti, rien n'est en file.
            assertThat(sms.sentWithoutWaiting()).isEmpty();
            assertThat(sms.sendThreadNames()).isEmpty();
            return inside;
        });

        assertThat(created).isNotNull();
        assertThat(sms.sent()).singleElement().satisfies(sent -> assertThat(sent.recipient().value()).isEqualTo(PHONE));
    }

    @Test
    void aRolledBackTransactionSendsNothing() {
        TransactionTemplate transaction = new TransactionTemplate(transactions);

        transaction.executeWithoutResult(status -> {
            otp.request(PHONE, Language.FR);
            status.setRollbackOnly();
        });

        assertThat(sms.sent()).isEmpty();
        assertThat(sms.sendThreadNames()).isEmpty();
        assertThat(count("otp_requests")).isZero();
    }

    @Test
    void aFailureAfterTheServiceReturnedStillSendsNothingWhenTheTransactionIsCancelled() {
        TransactionTemplate transaction = new TransactionTemplate(transactions);

        Throwable thrown = catchThrowable(() -> transaction.executeWithoutResult(status -> {
            otp.request(PHONE, Language.FR);
            throw new IllegalStateException("Mémorisation de la réponse impossible (test).");
        }));

        assertThat(thrown).isInstanceOf(IllegalStateException.class);
        assertThat(sms.sent()).isEmpty();
        assertThat(count("otp_requests")).isZero();
    }

    @Test
    void aSlowProviderDoesNotSlowTheRequestDown() {
        sms.delaySends(1500);

        long begin = System.nanoTime();
        otp.request(PHONE, Language.FR);
        Duration elapsed = Duration.ofNanos(System.nanoTime() - begin);

        // La demande rend la main bien avant la fin de l'envoi (1,5 s) ; le SMS part ensuite.
        assertThat(elapsed).isLessThan(Duration.ofMillis(1000));
        assertThat(sms.sentWithoutWaiting()).isEmpty();
        assertThat(sms.sent()).hasSize(1);
        assertThat(sms.sendThreadNames()).allSatisfy(name -> assertThat(name).startsWith("otp-sms-"));
    }

    /**
     * Échec du fournisseur : le service rend la même réponse qu'un succès, la demande est enregistrée comme une autre
     * (elle remplace la précédente, compte pour le délai avant renvoi et pour la limite par numéro), le code n'est
     * jamais envoyé, l'échec est compté et journalisé sans le code ni le numéro en clair.
     */
    @Test
    void providerFailureLeavesTheRequestRecordedAndChangesNothingTheCallerSees(CapturedOutput output) {
        OtpRequestCreated previous = otp.request(PHONE, Language.FR);
        String previousCode = sms.lastCode();
        clock.advance(Duration.ofSeconds(60));
        double failedBefore = outcome("failed");
        sms.failNextSend(new OtpSendException());

        OtpRequestCreated created = otp.request(PHONE, Language.WO);

        assertThat(created.otpRequestId()).isNotEqualTo(previous.otpRequestId());
        assertThat(created.resendAvailableAt()).isEqualTo(clock.instant().plus(Duration.ofSeconds(60)));
        String failedCode = sms.failedCodes().get(0);
        assertThat(failedCode).matches("[0-9]{8}");
        assertThat(sms.sent()).hasSize(1);
        assertThat(outcome("failed")).isEqualTo(failedBefore + 1);
        assertThat(count("otp_requests")).isEqualTo(2);
        // La demande échouée a remplacé la précédente : l'ancien code n'est plus vérifiable.
        assertThat(error(() -> otp.verify(previous.otpRequestId(), PHONE, previousCode)).code())
                .isEqualTo(OtpErrorCode.OTP_EXPIRED);
        // Elle compte pour le délai avant renvoi : l'appelant ne peut pas deviner l'échec par un renvoi immédiat.
        assertThat(error(() -> otp.request(PHONE, Language.WO)).code()).isEqualTo(OtpErrorCode.OTP_RESEND_TOO_SOON);
        assertThat(output.getAll())
                .doesNotContain(failedCode)
                .doesNotContain(previousCode)
                .doesNotContain(PHONE)
                .contains(PHONE_MASKED);
    }

    /** Une exception contrôlée levée sans être déclarée (bibliothèque cliente) est comptée comme un échec, sans effet. */
    @Test
    void checkedExceptionFromTheProviderIsCountedAndTheWorkerKeepsGoing() {
        double failedBefore = outcome("failed");
        sms.failNextSend(new IOException("Fournisseur SMS injoignable (test)."));

        otp.request(PHONE, Language.FR);
        assertThat(sms.failedCodes()).hasSize(1);
        otp.request(NEW_PHONE, Language.FR);

        assertThat(outcome("failed")).isEqualTo(failedBefore + 1);
        assertThat(sms.sent()).singleElement().satisfies(sent -> assertThat(sent.recipient().value()).isEqualTo(NEW_PHONE));
    }

    /** Refus de la politique d'envoi (liste fermée, plafond) : même effet qu'un échec, compté à part. */
    @Test
    void sendPolicyRefusalRecordsTheRequestAndSendsNothing(CapturedOutput output) {
        double refusedBefore = outcome("refused");
        sms.refuseNextAuthorization();

        OtpRequestCreated created = otp.request(PHONE, Language.FR);

        assertThat(created).isNotNull();
        assertThat(sms.sent()).isEmpty();
        assertThat(sms.failedCodes()).isEmpty();
        assertThat(outcome("refused")).isEqualTo(refusedBefore + 1);
        // La demande est enregistrée comme n'importe quelle autre : rien ne distingue un numéro hors de la liste.
        assertThat(count("otp_requests")).isEqualTo(1);
        assertThat(error(() -> otp.request(PHONE, Language.FR)).code()).isEqualTo(OtpErrorCode.OTP_RESEND_TOO_SOON);
        assertThat(output.getAll()).doesNotContain(PHONE).contains(PHONE_MASKED);
    }

    private double outcome(String outcome) {
        return meters.counter(OtpSendDispatcher.METER_SMS, "outcome", outcome).count();
    }

    private int count(String table) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM fidju." + table, Integer.class);
        return count == null ? 0 : count;
    }
}
