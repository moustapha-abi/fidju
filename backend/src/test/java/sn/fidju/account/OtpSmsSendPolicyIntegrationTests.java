package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.annotation.DirtiesContext.ClassMode;
import org.springframework.jdbc.core.JdbcTemplate;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.notification.SmsDeliveryException;
import sn.fidju.shared.Language;

/**
 * Politique d'envoi des SMS réels devant la demande de code (ADR 0062, décision 4) : un fournisseur « réel » (ici le
 * faux fournisseur de test qui garde les codes) est actif, donc la liste fermée et le plafond s'appliquent. Une demande
 * refusée ne crée aucun code, lève la même exception qu'un échec du fournisseur et n'écrit ni le code ni le numéro en
 * clair dans un journal.
 *
 * <p>Le compteur du plafond vit dans le bean de la politique : le contexte est recréé après chaque test
 * ({@code @DirtiesContext}) pour que chaque test parte d'un compteur vide, quel que soit leur ordre.
 */
@DirtiesContext(classMode = ClassMode.AFTER_EACH_TEST_METHOD)
@SpringBootTest(
        properties = {
            "fidju.notification.sms.provider=reel-de-test",
            "fidju.notification.sms.allowed-numbers=+221770000401,+221770000402",
            "fidju.notification.sms.daily-cap=2",
            "logging.level.sn.fidju=DEBUG"
        })
@Import({TestDatabaseConfiguration.class, OtpTestConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class OtpSmsSendPolicyIntegrationTests {

    private static final String LISTED = "+221770000401";
    private static final String OTHER_LISTED = "+221770000402";
    private static final String UNLISTED = "+221770000499";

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
    void unlistedNumberIsRefusedWithoutAnyCodeAndWithTheProviderFailureError(CapturedOutput output) {
        Throwable thrown = catchThrowable(() -> otp.request(UNLISTED, Language.FR));

        // Même exception, même message qu'une panne du fournisseur.
        assertThat(thrown).isInstanceOf(SmsDeliveryException.class).hasMessage(SmsDeliveryException.MESSAGE);
        assertThat(sms.sent()).isEmpty();
        assertThat(sms.failedCodes()).isEmpty();
        assertThat(count("otp_requests", UNLISTED)).isZero();
        assertThat(count("otp_phone_states", UNLISTED)).isZero();
        assertThat(output.getAll())
                .contains("numéro hors liste")
                .doesNotContain(UNLISTED)
                .doesNotContain("770000499");
    }

    @Test
    void listedNumberUnderTheCapReceivesACodeAndNoLogShowsTheCodeOrTheNumber(CapturedOutput output) {
        otp.request(LISTED, Language.FR);

        assertThat(sms.sent()).singleElement().satisfies(sent -> {
            assertThat(sent.recipient().value()).isEqualTo(LISTED);
            assertThat(output.getAll()).doesNotContain(sent.digits()).doesNotContain(LISTED);
        });
        assertThat(count("otp_requests", LISTED)).isEqualTo(1);
    }

    @Test
    void capReachedRefusesTheRequestAndKeepsThePreviousCodeActive(CapturedOutput output) {
        otp.request(LISTED, Language.FR);
        otp.request(OTHER_LISTED, Language.FR);
        String lastCode = sms.lastCode();

        Throwable thrown = catchThrowable(() -> otp.request(LISTED, Language.FR));

        assertThat(thrown).isInstanceOf(SmsDeliveryException.class);
        assertThat(sms.sent()).hasSize(2);
        // La demande refusée n'a rien remplacé : le code précédent du numéro reste le seul actif.
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.otp_requests WHERE phone_number = ? AND superseded_at IS NULL",
                        Integer.class,
                        LISTED))
                .isEqualTo(1);
        assertThat(output.getAll()).contains("plafond quotidien atteint").doesNotContain(lastCode);
    }

    @Test
    void capIsResetAtMidnightInDakar() {
        otp.request(LISTED, Language.FR);
        otp.request(OTHER_LISTED, Language.FR);
        assertThat(catchThrowable(() -> otp.request(LISTED, Language.FR))).isInstanceOf(SmsDeliveryException.class);

        // Le lendemain à 00:00:00 en UTC, c'est-à-dire à Dakar (UTC+0) : le compteur repart de zéro.
        clock.set(java.time.Instant.parse("2026-10-31T00:00:00Z"));
        otp.request(LISTED, Language.FR);

        assertThat(sms.sent()).hasSize(3);
    }

    private int count(String table, String phone) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM fidju." + table + " WHERE phone_number = ?", Integer.class, phone);
    }
}
