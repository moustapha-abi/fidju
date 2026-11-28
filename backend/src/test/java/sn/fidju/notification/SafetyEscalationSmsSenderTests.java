package sn.fidju.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import sn.fidju.shared.PhoneNumber;

/**
 * SMS d'escalade d'une alerte de sécurité (L1-SAF-01, partie 2b-2b), sans base : politique et passerelle simulées. Texte
 * fixe sans accent, sans position, sans donnée personnelle ; un envoi par numéro ; un échec n'arrête pas les autres ;
 * aucun numéro en clair dans les journaux.
 *
 * <p><strong>Données de test fictives</strong> : numéros inventés.
 */
@ExtendWith(OutputCaptureExtension.class)
class SafetyEscalationSmsSenderTests {

    private static final PhoneNumber A = PhoneNumber.of("+221770000701");
    private static final PhoneNumber B = PhoneNumber.of("+221770000702");
    private static final PhoneNumber C = PhoneNumber.of("+221770000703");

    private static final Duration BUDGET = Duration.ofSeconds(10);

    private final AtomicReference<Instant> time = new AtomicReference<>(Instant.parse("2026-11-27T10:00:00Z"));
    private final Clock clock = new Clock() {
        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return time.get();
        }
    };

    private SmsSendPolicy policy;
    private SmsGateway gateway;
    private RideStepSmsTexts texts;
    private SafetyEscalationSmsSender sender;

    @BeforeEach
    void setUp() {
        policy = mock(SmsSendPolicy.class);
        gateway = mock(SmsGateway.class);
        texts = new RideStepSmsTexts();
        sender = new SafetyEscalationSmsSender(texts, policy, gateway, clock);
    }

    @Test
    void sendsTheFixedTextToEachRecipientAfterThePolicyApprovedIt() {
        SafetyEscalationSms.Result result = sender.send(List.of(A, B, C), null, BUDGET);

        assertThat(result).isEqualTo(new SafetyEscalationSms.Result(3, 0));
        InOrder order = inOrder(policy, gateway);
        for (PhoneNumber recipient : List.of(A, B, C)) {
            order.verify(policy).authorize(recipient);
            order.verify(gateway).sendSafetyEscalation(recipient, texts.safetyEscalation());
        }
    }

    @Test
    void theTextFitsOneSmsWithoutAccentWithoutPositionAndWithoutPersonalData() {
        String text = texts.safetyEscalation();

        assertThat(SmsAlphabet.isSendable(text)).isTrue();
        assertThat(text.length()).isLessThanOrEqualTo(160);
        assertThat(text.chars()).allMatch(c -> c < 128);
        // Aucun chiffre (donc aucune coordonnée, aucun numéro, aucun identifiant), aucun gabarit à remplir.
        assertThat(text).doesNotContainPattern("[0-9{}%$]").doesNotContainIgnoringCase("fidju");
        assertThat(text).doesNotContainIgnoringCase("lat").doesNotContainIgnoringCase("lng");
    }

    @Test
    void aRefusedRecipientDoesNotStopTheOthersAndIsCounted() {
        doThrow(new SmsDeliveryException()).when(policy).authorize(B);

        SafetyEscalationSms.Result result = sender.send(List.of(A, B, C), null, BUDGET);

        assertThat(result).isEqualTo(new SafetyEscalationSms.Result(2, 1));
        verify(gateway).sendSafetyEscalation(A, texts.safetyEscalation());
        verify(gateway, never()).sendSafetyEscalation(B, texts.safetyEscalation());
        verify(gateway).sendSafetyEscalation(C, texts.safetyEscalation());
    }

    @Test
    void aProviderFailureForOneRecipientDoesNotStopTheOthers() {
        doThrow(new SmsDeliveryException()).when(gateway).sendSafetyEscalation(A, texts.safetyEscalation());

        SafetyEscalationSms.Result result = sender.send(List.of(A, B), null, BUDGET);

        assertThat(result).isEqualTo(new SafetyEscalationSms.Result(1, 1));
        verify(gateway).sendSafetyEscalation(B, texts.safetyEscalation());
    }

    @Test
    void whenEveryRecipientFailsNothingIsDeliveredAndNothingIsThrown() {
        doThrow(new SmsDeliveryException()).when(gateway).sendSafetyEscalation(any(), any());

        assertThat(sender.send(List.of(A, B, C), null, BUDGET)).isEqualTo(new SafetyEscalationSms.Result(0, 3));
    }

    @Test
    void anUnexpectedErrorIsCountedAsAFailureAndItsMessageIsNeverLogged(CapturedOutput output) {
        doThrow(new IllegalStateException("panne " + A.value() + " " + texts.safetyEscalation()))
                .when(gateway)
                .sendSafetyEscalation(any(), any());

        SafetyEscalationSms.Result result = sender.send(List.of(A), null, BUDGET);

        assertThat(result).isEqualTo(new SafetyEscalationSms.Result(0, 1));
        assertThat(output.getAll())
                .contains("IllegalStateException")
                .doesNotContain(A.value())
                .doesNotContain(texts.safetyEscalation());
    }

    @Test
    void noRecipientMeansNoSend() {
        assertThat(sender.send(List.of(), null, BUDGET)).isEqualTo(new SafetyEscalationSms.Result(0, 0));
        verify(gateway, never()).sendSafetyEscalation(any(), any());
    }

    @Test
    void theLogsCarryOnlyCountsNeverANumberNorTheText(CapturedOutput output) {
        sender.send(List.of(A, B), null, BUDGET);

        assertThat(output.getAll()).contains("2 remis").doesNotContain(A.value()).doesNotContain(B.value());
        assertThat(output.getAll()).doesNotContain(texts.safetyEscalation());
    }

    @Test
    void onceTheBudgetIsSpentNoNewSendStartsAndTheRemainingRecipientsCountAsFailures() {
        // Le premier envoi est lent : il consomme tout le budget.
        org.mockito.Mockito.doAnswer(invocation -> {
                    time.set(time.get().plusSeconds(11));
                    return null;
                })
                .when(gateway)
                .sendSafetyEscalation(A, texts.safetyEscalation());

        SafetyEscalationSms.Result result = sender.send(List.of(A, B, C), null, BUDGET);

        assertThat(result).isEqualTo(new SafetyEscalationSms.Result(1, 2));
        verify(gateway, never()).sendSafetyEscalation(B, texts.safetyEscalation());
        verify(gateway, never()).sendSafetyEscalation(C, texts.safetyEscalation());
        verify(policy, never()).authorize(B);
    }

    @Test
    void aSendStartedWithinTheBudgetIsNotCut() {
        org.mockito.Mockito.doAnswer(invocation -> {
                    time.set(time.get().plusSeconds(9));
                    return null;
                })
                .when(gateway)
                .sendSafetyEscalation(A, texts.safetyEscalation());

        assertThat(sender.send(List.of(A, B), null, BUDGET)).isEqualTo(new SafetyEscalationSms.Result(2, 0));
    }

    // ---------------------------------------------------------------- numéro de flotte

    @Test
    void sendsTheTextWithTheFleetNumberToEveryRecipient() {
        SafetyEscalationSms.Result result = sender.send(List.of(A, B), "07", BUDGET);

        assertThat(result).isEqualTo(new SafetyEscalationSms.Result(2, 0, false));
        verify(gateway).sendSafetyEscalation(A, texts.safetyEscalation("07"));
        verify(gateway).sendSafetyEscalation(B, texts.safetyEscalation("07"));
        assertThat(texts.safetyEscalation("07")).contains("tricycle 07.");
    }

    @Test
    void noFleetNumberMeansTheTextWithoutItAndNoOmissionIsReported() {
        assertThat(sender.send(List.of(A), null, BUDGET).fleetNumberOmitted()).isFalse();
        assertThat(sender.send(List.of(A), "", BUDGET).fleetNumberOmitted()).isFalse();
        assertThat(sender.send(List.of(A), "  ", BUDGET).fleetNumberOmitted()).isFalse();

        verify(gateway, org.mockito.Mockito.times(3)).sendSafetyEscalation(A, texts.safetyEscalation());
    }

    @Test
    void aFleetNumberOutsideTheAlphabetIsOmittedAndTheOmissionIsReportedWithoutLoggingIt(CapturedOutput output) {
        SafetyEscalationSms.Result result = sender.send(List.of(A, B), "N\u00b07", BUDGET);

        assertThat(result).isEqualTo(new SafetyEscalationSms.Result(2, 0, true));
        verify(gateway).sendSafetyEscalation(A, texts.safetyEscalation());
        verify(gateway).sendSafetyEscalation(B, texts.safetyEscalation());
        assertThat(output.getAll()).doesNotContain("N\u00b07").doesNotContain(A.value()).doesNotContain(B.value());
    }

    @Test
    void aFleetNumberThatMakesTheTextLongerThan160CharactersIsOmitted() {
        SafetyEscalationSms.Result result = sender.send(List.of(A), "0123456789", BUDGET);

        assertThat(result).isEqualTo(new SafetyEscalationSms.Result(1, 0, true));
        verify(gateway).sendSafetyEscalation(A, texts.safetyEscalation());
    }

    @Test
    void theFleetNumberIsNeverInTheLogs(CapturedOutput output) {
        sender.send(List.of(A), "07", BUDGET);
        doThrow(new IllegalStateException("panne")).when(gateway).sendSafetyEscalation(any(), any());
        sender.send(List.of(B), "07", BUDGET);

        assertThat(output.getAll()).doesNotContain("tricycle").doesNotContain(A.value()).doesNotContain(B.value());
    }
}
