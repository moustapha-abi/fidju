package sn.fidju.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.annotation.DirtiesContext.ClassMode;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.account.LoginCode;
import sn.fidju.account.OtpRequestCreated;
import sn.fidju.account.OtpService;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/**
 * Adaptateur {@code SmsOtpSender} de la SPI {@code OtpSender} avec le service de codes du module Comptes : politique
 * d'envoi des SMS réels (ADR 0062, décision 4) devant la demande de code. Un fournisseur « réel » (ici une passerelle de
 * test qui garde les codes) est actif, donc la liste fermée et le plafond s'appliquent. L'envoi est asynchrone (ADR 0076,
 * décision 1) : la politique est demandée à l'envoi, hors du fil de la demande, et son refus ne change rien à ce que
 * l'appelant reçoit ; la demande est enregistrée comme n'importe quelle autre, rien n'est envoyé, et le refus est
 * journalisé sans le code ni le numéro en clair.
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
@Import({TestDatabaseConfiguration.class, OtpSmsSendPolicyIntegrationTests.Doubles.class})
@ExtendWith(OutputCaptureExtension.class)
class OtpSmsSendPolicyIntegrationTests {

    private static final Instant START = Instant.parse("2026-10-30T09:00:00.123Z");
    private static final String LISTED = "+221770000401";
    private static final String OTHER_LISTED = "+221770000402";
    private static final String UNLISTED = "+221770000499";

    @Autowired
    private OtpService otp;

    @Autowired
    private TestClock clock;

    @Autowired
    private CapturingGateway sms;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void reset() {
        jdbc.update("DELETE FROM fidju.otp_requests");
        jdbc.update("DELETE FROM fidju.otp_phone_states");
        clock.set(START);
        sms.clear();
    }

    @Test
    void unlistedNumberGetsTheSameReturnAndNothingIsSent(CapturedOutput output) {
        OtpRequestCreated created = otp.request(UNLISTED, Language.FR);

        // La demande est enregistrée comme une autre : rien ne distingue un numéro hors de la liste fermée.
        assertThat(created).isNotNull();
        assertThat(count("otp_requests", UNLISTED)).isEqualTo(1);
        assertThat(count("otp_phone_states", UNLISTED)).isEqualTo(1);
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(output.getAll()).contains("numéro hors liste"));
        assertThat(sms.sent()).isEmpty();
        // ADR 0062, décision 4 : au plus les deux derniers chiffres ; ni le numéro, ni son préfixe masqué.
        assertThat(output.getAll()).doesNotContain(UNLISTED).doesNotContain("770000499").doesNotContain("+22177");
    }

    @Test
    void listedNumberUnderTheCapReceivesACodeAndNoLogShowsTheCodeOrTheNumber(CapturedOutput output) {
        otp.request(LISTED, Language.FR);

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(sms.sent()).hasSize(1));
        assertThat(sms.sent()).singleElement().satisfies(sent -> {
            assertThat(sent.recipient().value()).isEqualTo(LISTED);
            assertThat(output.getAll()).doesNotContain(sent.digits()).doesNotContain(LISTED);
        });
        assertThat(count("otp_requests", LISTED)).isEqualTo(1);
    }

    @Test
    void capReachedSendsNothingMoreAndTheCallerSeesNoDifference(CapturedOutput output) {
        otp.request(LISTED, Language.FR);
        otp.request(OTHER_LISTED, Language.FR);
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(sms.sent()).hasSize(2));
        String lastCode = sms.lastCode();

        OtpRequestCreated created = otp.request(LISTED, Language.FR);

        assertThat(created).isNotNull();
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(output.getAll()).contains("plafond quotidien atteint"));
        assertThat(sms.sent()).hasSize(2);
        // La demande refusée à l'envoi est enregistrée comme les autres (elle a remplacé la précédente).
        assertThat(count("otp_requests", LISTED)).isEqualTo(2);
        assertThat(output.getAll()).doesNotContain(lastCode);
    }

    @Test
    void capIsResetAtMidnightInDakar() {
        otp.request(LISTED, Language.FR);
        otp.request(OTHER_LISTED, Language.FR);
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(sms.sent()).hasSize(2));
        otp.request(LISTED, Language.FR);
        // Le plafond est atteint : la troisième demande, enregistrée, n'envoie rien.
        await().during(Duration.ofMillis(300)).atMost(Duration.ofSeconds(5)).untilAsserted(
                () -> assertThat(sms.sent()).hasSize(2));

        // Le lendemain à 00:00:00 en UTC, c'est-à-dire à Dakar (UTC+0) : le compteur repart de zéro.
        clock.set(java.time.Instant.parse("2026-10-31T00:00:00Z"));
        otp.request(LISTED, Language.FR);

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(sms.sent()).hasSize(3));
    }

    private int count(String table, String phone) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM fidju." + table + " WHERE phone_number = ?", Integer.class, phone);
    }

    /** Horloge réglable et passerelle de test qui garde les codes, prioritaires sur celles du cœur. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Doubles {

        @Bean
        @Primary
        TestClock policyTestClock() {
            return new TestClock();
        }

        @Bean
        @Primary
        CapturingGateway capturingGateway() {
            return new CapturingGateway();
        }
    }

    static final class TestClock extends Clock {

        private final AtomicReference<Instant> now = new AtomicReference<>(START);

        void set(Instant instant) {
            now.set(instant);
        }

        @Override
        public Instant instant() {
            return now.get();
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    /** Passerelle « réelle » de test : garde en mémoire les codes envoyés. */
    static final class CapturingGateway implements SmsGateway {

        record SentCode(PhoneNumber recipient, String digits, Language language) {

            @Override
            public String toString() {
                return "SentCode[" + recipient + "]";
            }
        }

        private final List<SentCode> sent = new CopyOnWriteArrayList<>();

        @Override
        public void sendLoginCode(PhoneNumber recipient, LoginCode code, Language language) {
            sent.add(new SentCode(recipient, code.digits(), language));
        }

        @Override
        public void sendRideStep(PhoneNumber recipient, String text) {
            // Pas de SMS de course dans ces tests.
        }

        @Override
        public void sendReceipt(PhoneNumber recipient, String text) {
            // Pas de SMS de reçu dans ces tests.
        }

        @Override
        public void sendSafetyEscalation(PhoneNumber recipient, String text) {
            // Pas de SMS d'escalade dans ces tests.
        }

        @Override
        public void sendRideShareLink(PhoneNumber recipient, String text) {
            // Pas de SMS de partage dans ces tests.
        }

        List<SentCode> sent() {
            return List.copyOf(sent);
        }

        String lastCode() {
            return sent.get(sent.size() - 1).digits();
        }

        void clear() {
            sent.clear();
        }
    }
}
