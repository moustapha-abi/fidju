package sn.fidju.safety;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.PlatformTransactionManager;
import sn.fidju.notification.SafetyEscalationSms;
import sn.fidju.safety.SafetyEscalationQueue.Outcome;
import sn.fidju.shared.PhoneNumber;
import sn.fidju.tracking.AlertEscalations;
import sn.fidju.tracking.AlertEscalations.Claim;

/**
 * Tâche d'envoi du SMS d'escalade (L1-SAF-01, partie 2b-2b), sans base : file des échéances, registre des alertes,
 * paramètres et envoi simulés. La base et le verrou de ligne sont éprouvés par {@code SafetyEscalationIntegrationTests}.
 *
 * <p><strong>Données de test fictives</strong> : numéros et identifiants inventés.
 */
@ExtendWith(OutputCaptureExtension.class)
class SafetyEscalationRunnerTests {

    private static final Instant NOW = Instant.parse("2026-11-27T10:00:00.123456Z");
    private static final Instant SERVER_TIME = Instant.parse("2026-11-27T10:00:00.123Z");
    private static final PhoneNumber A = PhoneNumber.of("+221770000801");
    private static final PhoneNumber B = PhoneNumber.of("+221770000802");
    private static final PhoneNumber C = PhoneNumber.of("+221770000803");
    private static final UUID ALERT_1 = UUID.fromString("0190d0a0-0000-7000-8000-00000000e101");
    private static final UUID ALERT_2 = UUID.fromString("0190d0a0-0000-7000-8000-00000000e102");

    private SafetyEscalationQueue queue;
    private AlertEscalations escalations;
    private SafetyEscalationSettingsService settings;
    private SafetyEscalationSms sms;
    private SafetyEscalationRunner runner;

    @BeforeEach
    void setUp() {
        queue = mock(SafetyEscalationQueue.class);
        escalations = mock(AlertEscalations.class);
        settings = mock(SafetyEscalationSettingsService.class);
        sms = mock(SafetyEscalationSms.class);
        runner = new SafetyEscalationRunner(
                queue,
                escalations,
                settings,
                sms,
                new SafetyEscalationProperties(Duration.ofSeconds(10), 20),
                Clock.fixed(NOW, ZoneOffset.UTC),
                mock(PlatformTransactionManager.class));
        when(settings.current()).thenReturn(Optional.of(new SafetyEscalationSettings(90, List.of(A, B, C))));
        when(sms.send(any())).thenReturn(new SafetyEscalationSms.Result(3, 0));
    }

    @Test
    void anOverdueUnacknowledgedAlertGetsTheSmsThenTheSendingTimeAndTheOutcome() {
        when(queue.due(SERVER_TIME, 20)).thenReturn(List.of(ALERT_1));
        when(escalations.claim(ALERT_1)).thenReturn(Claim.AWAITING);

        assertThat(runner.run()).isEqualTo(1);

        InOrder order = inOrder(escalations, sms, queue);
        order.verify(escalations).claim(ALERT_1);
        order.verify(sms).send(List.of(A, B, C));
        order.verify(escalations).markEscalatedBySms(ALERT_1);
        order.verify(queue).record(ALERT_1, Outcome.SENT, SERVER_TIME);
    }

    @Test
    void theRecipientsAreTheNumbersInForceAtSendingTimeNotThoseOfTheCreation() {
        when(queue.due(SERVER_TIME, 20)).thenReturn(List.of(ALERT_1));
        when(escalations.claim(ALERT_1)).thenReturn(Claim.AWAITING);
        // Les numéros changent entre la création de l'alerte et l'envoi : seule la lecture à l'envoi compte.
        when(settings.current()).thenReturn(Optional.of(new SafetyEscalationSettings(30, List.of(C))));

        runner.run();

        verify(sms).send(List.of(C));
        verify(sms, never()).send(List.of(A, B, C));
    }

    @Test
    void anAlertAcknowledgedOrClosedAtTheDeadlineGetsNoSmsAndItsOutcomeIsRecordedOnce() {
        when(queue.due(SERVER_TIME, 20)).thenReturn(List.of(ALERT_1));
        when(escalations.claim(ALERT_1)).thenReturn(Claim.CLOSED);

        assertThat(runner.run()).isZero();

        verifyNoInteractions(sms, settings);
        verify(escalations, never()).markEscalatedBySms(any());
        verify(queue).record(ALERT_1, Outcome.SKIPPED, SERVER_TIME);
    }

    @Test
    void anAlertBeingHandledByAnotherInstanceIsLeftAloneAndNoOutcomeIsRecorded() {
        when(queue.due(SERVER_TIME, 20)).thenReturn(List.of(ALERT_1));
        when(escalations.claim(ALERT_1)).thenReturn(Claim.UNAVAILABLE);

        assertThat(runner.run()).isZero();

        verifyNoInteractions(sms, settings);
        verify(queue, never()).record(any(), any(), any());
        verify(escalations, never()).markEscalatedBySms(any());
    }

    @Test
    void noDueAlertMeansNothingToDo() {
        when(queue.due(SERVER_TIME, 20)).thenReturn(List.of());

        assertThat(runner.run()).isZero();

        verifyNoInteractions(escalations, sms, settings);
    }

    @Test
    void theSelectionAsksForTheDeadlinesPassedAtTheServerTimeWhateverTheirAge() {
        when(queue.due(SERVER_TIME, 20)).thenReturn(List.of());

        runner.run();

        // Une seule borne : « échéance passée à l'heure du serveur » ; aucune borne basse (alerte très en retard).
        verify(queue).due(SERVER_TIME, 20);
    }

    @Test
    void whenNoSmsLeftNothingIsMarkedAndNoOutcomeIsRecordedSoTheNextPassTriesAgain(CapturedOutput output) {
        when(queue.due(SERVER_TIME, 20)).thenReturn(List.of(ALERT_1));
        when(escalations.claim(ALERT_1)).thenReturn(Claim.AWAITING);
        when(sms.send(any())).thenReturn(new SafetyEscalationSms.Result(0, 3));

        assertThat(runner.run()).isZero();

        verify(escalations, never()).markEscalatedBySms(any());
        verify(queue, never()).record(any(), any(), any());
        assertThat(output.getAll()).contains(ALERT_1.toString()).doesNotContain(A.value());
    }

    @Test
    void whenAtLeastOneRecipientReceivedTheSmsTheAlertIsMarkedSent() {
        when(queue.due(SERVER_TIME, 20)).thenReturn(List.of(ALERT_1));
        when(escalations.claim(ALERT_1)).thenReturn(Claim.AWAITING);
        when(sms.send(any())).thenReturn(new SafetyEscalationSms.Result(1, 2));

        assertThat(runner.run()).isEqualTo(1);

        verify(escalations).markEscalatedBySms(ALERT_1);
        verify(queue).record(ALERT_1, Outcome.SENT, SERVER_TIME);
    }

    @Test
    void missingSettingsSendNothingAndLeaveTheAlertToDo() {
        when(queue.due(SERVER_TIME, 20)).thenReturn(List.of(ALERT_1));
        when(escalations.claim(ALERT_1)).thenReturn(Claim.AWAITING);
        when(settings.current()).thenReturn(Optional.empty());

        assertThat(runner.run()).isZero();

        verifyNoInteractions(sms);
        verify(queue, never()).record(any(), any(), any());
    }

    @Test
    void anErrorOnOneAlertDoesNotStopTheNextOneAndItsMessageIsNeverLogged(CapturedOutput output) {
        when(queue.due(SERVER_TIME, 20)).thenReturn(List.of(ALERT_1, ALERT_2));
        when(escalations.claim(any())).thenReturn(Claim.AWAITING);
        doThrow(new IllegalStateException("panne " + A.value())).when(escalations).markEscalatedBySms(ALERT_1);

        assertThat(runner.run()).isEqualTo(1);

        verify(escalations).markEscalatedBySms(ALERT_2);
        verify(queue, never()).record(ALERT_1, Outcome.SENT, SERVER_TIME);
        verify(queue).record(ALERT_2, Outcome.SENT, SERVER_TIME);
        assertThat(output.getAll()).contains("IllegalStateException").doesNotContain(A.value());
    }

    @Test
    void theScheduledPassNeverLetsAnExceptionEscape(CapturedOutput output) {
        when(queue.due(any(), anyInt())).thenThrow(new IllegalStateException("base indisponible " + B.value()));

        assertThatCode(runner::runOnSchedule).doesNotThrowAnyException();

        assertThat(output.getAll()).contains("IllegalStateException").doesNotContain(B.value());
    }

    @Test
    void theLogsCarryAlertIdentifiersAndCountsOnly(CapturedOutput output) {
        when(queue.due(SERVER_TIME, 20)).thenReturn(List.of(ALERT_1));
        when(escalations.claim(ALERT_1)).thenReturn(Claim.AWAITING);

        runner.run();

        assertThat(output.getAll())
                .contains(ALERT_1.toString())
                .doesNotContain(A.value(), B.value(), C.value())
                .doesNotContain("+22177");
    }

    // ---------------------------------------------------------------- réglages

    @Test
    void theDefaultsAreTenSecondsAndTwentyAlertsPerPass() {
        SafetyEscalationProperties defaults = new SafetyEscalationProperties(Duration.ofSeconds(10), 20);

        assertThat(defaults.pollInterval()).isEqualTo(Duration.ofSeconds(10));
        assertThat(defaults.batchSize()).isEqualTo(20);
        assertThat(SafetyEscalationProperties.POLL_INTERVAL).isEqualTo("${fidju.safety.escalation.poll-interval:PT10S}");
    }

    @Test
    void aNonPositiveIntervalOrBatchRefusesToStartAndNamesTheProperty() {
        assertThatThrownBy(() -> new SafetyEscalationProperties(Duration.ZERO, 20))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("fidju.safety.escalation.poll-interval");
        assertThatThrownBy(() -> new SafetyEscalationProperties(Duration.ofSeconds(-1), 20))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("fidju.safety.escalation.poll-interval");
        assertThatThrownBy(() -> new SafetyEscalationProperties(null, 20))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new SafetyEscalationProperties(Duration.ofSeconds(10), 0))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("fidju.safety.escalation.batch-size");
    }
}
