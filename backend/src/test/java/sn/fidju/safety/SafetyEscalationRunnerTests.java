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
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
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
    private static final Duration BUDGET = Duration.ofSeconds(10);
    private static final Duration PASS_BUDGET = Duration.ofSeconds(30);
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
    private final AtomicReference<Instant> time = new AtomicReference<>(NOW);
    private final Clock clock = new Clock() {
        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return time.get();
        }
    };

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
                new SafetyEscalationProperties(Duration.ofSeconds(10), 20, BUDGET, PASS_BUDGET),
                clock,
                mock(PlatformTransactionManager.class));
        when(settings.current()).thenReturn(Optional.of(new SafetyEscalationSettings(90, List.of(A, B, C))));
        when(sms.send(any(), any(), any())).thenReturn(new SafetyEscalationSms.Result(3, 0));
        when(escalations.fleetNumber(any())).thenReturn(Optional.empty());
    }

    @Test
    void anOverdueUnacknowledgedAlertGetsTheSmsThenTheSendingTimeAndTheOutcome() {
        when(queue.due(SERVER_TIME, 20, Set.of())).thenReturn(List.of(ALERT_1));
        when(escalations.claim(ALERT_1)).thenReturn(Claim.AWAITING);

        assertThat(runner.run()).isEqualTo(1);

        InOrder order = inOrder(escalations, sms, queue);
        order.verify(escalations).fleetNumber(ALERT_1);
        order.verify(escalations).claim(ALERT_1);
        order.verify(sms).send(List.of(A, B, C), null, BUDGET);
        order.verify(escalations).markEscalatedBySms(ALERT_1);
        order.verify(queue).record(ALERT_1, Outcome.SENT, SERVER_TIME);
        order.verify(escalations).publishEscalated(ALERT_1);
    }

    @Test
    void theRecipientsAreTheNumbersInForceAtSendingTimeNotThoseOfTheCreation() {
        when(queue.due(SERVER_TIME, 20, Set.of())).thenReturn(List.of(ALERT_1));
        when(escalations.claim(ALERT_1)).thenReturn(Claim.AWAITING);
        // Les numéros changent entre la création de l'alerte et l'envoi : seule la lecture à l'envoi compte.
        when(settings.current()).thenReturn(Optional.of(new SafetyEscalationSettings(30, List.of(C))));

        runner.run();

        verify(sms).send(List.of(C), null, BUDGET);
        verify(sms, never()).send(List.of(A, B, C), null, BUDGET);
    }

    @Test
    void anAlertAcknowledgedOrClosedAtTheDeadlineGetsNoSmsAndItsOutcomeIsRecordedOnce() {
        when(queue.due(SERVER_TIME, 20, Set.of())).thenReturn(List.of(ALERT_1));
        when(escalations.claim(ALERT_1)).thenReturn(Claim.CLOSED);

        assertThat(runner.run()).isZero();

        verifyNoInteractions(sms, settings);
        verify(escalations, never()).markEscalatedBySms(any());
        verify(queue).record(ALERT_1, Outcome.SKIPPED, SERVER_TIME);
    }

    @Test
    void anAlertBeingHandledByAnotherInstanceIsLeftAloneAndNoOutcomeIsRecorded() {
        when(queue.due(SERVER_TIME, 20, Set.of())).thenReturn(List.of(ALERT_1));
        when(escalations.claim(ALERT_1)).thenReturn(Claim.UNAVAILABLE);

        assertThat(runner.run()).isZero();

        verifyNoInteractions(sms, settings);
        verify(queue, never()).record(any(), any(), any());
        verify(escalations, never()).markEscalatedBySms(any());
    }

    @Test
    void noDueAlertMeansNothingToDo() {
        when(queue.due(SERVER_TIME, 20, Set.of())).thenReturn(List.of());

        assertThat(runner.run()).isZero();

        verifyNoInteractions(escalations, sms, settings);
    }

    @Test
    void theSelectionAsksForTheDeadlinesPassedAtTheServerTimeWhateverTheirAge() {
        when(queue.due(SERVER_TIME, 20, Set.of())).thenReturn(List.of());

        runner.run();

        // Une seule borne : « échéance passée à l'heure du serveur » ; aucune borne basse (alerte très en retard).
        verify(queue).due(SERVER_TIME, 20, Set.of());
    }

    @Test
    void whenNoSmsLeftNothingIsMarkedAndNoOutcomeIsRecordedSoTheNextPassTriesAgain(CapturedOutput output) {
        when(queue.due(SERVER_TIME, 20, Set.of())).thenReturn(List.of(ALERT_1));
        when(escalations.claim(ALERT_1)).thenReturn(Claim.AWAITING);
        when(sms.send(any(), any(), any())).thenReturn(new SafetyEscalationSms.Result(0, 3));

        assertThat(runner.run()).isZero();

        verify(escalations, never()).markEscalatedBySms(any());
        verify(queue, never()).record(any(), any(), any());
        assertThat(output.getAll()).contains(ALERT_1.toString()).doesNotContain(A.value());
    }

    @Test
    void whenAtLeastOneRecipientReceivedTheSmsTheAlertIsMarkedSent() {
        when(queue.due(SERVER_TIME, 20, Set.of())).thenReturn(List.of(ALERT_1));
        when(escalations.claim(ALERT_1)).thenReturn(Claim.AWAITING);
        when(sms.send(any(), any(), any())).thenReturn(new SafetyEscalationSms.Result(1, 2));

        assertThat(runner.run()).isEqualTo(1);

        verify(escalations).markEscalatedBySms(ALERT_1);
        verify(queue).record(ALERT_1, Outcome.SENT, SERVER_TIME);
    }

    @Test
    void missingSettingsSendNothingAndLeaveTheAlertToDo() {
        when(queue.due(SERVER_TIME, 20, Set.of())).thenReturn(List.of(ALERT_1));
        when(escalations.claim(ALERT_1)).thenReturn(Claim.AWAITING);
        when(settings.current()).thenReturn(Optional.empty());

        assertThat(runner.run()).isZero();

        verifyNoInteractions(sms);
        verify(queue, never()).record(any(), any(), any());
    }

    @Test
    void anErrorOnOneAlertDoesNotStopTheNextOneAndItsMessageIsNeverLogged(CapturedOutput output) {
        when(queue.due(SERVER_TIME, 20, Set.of())).thenReturn(List.of(ALERT_1, ALERT_2));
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
        when(queue.due(any(), anyInt(), any())).thenThrow(new IllegalStateException("base indisponible " + B.value()));

        assertThatCode(runner::runOnSchedule).doesNotThrowAnyException();

        assertThat(output.getAll()).contains("IllegalStateException").doesNotContain(B.value());
    }

    @Test
    void theLogsCarryAlertIdentifiersAndCountsOnly(CapturedOutput output) {
        when(queue.due(SERVER_TIME, 20, Set.of())).thenReturn(List.of(ALERT_1));
        when(escalations.claim(ALERT_1)).thenReturn(Claim.AWAITING);

        runner.run();

        assertThat(output.getAll())
                .contains(ALERT_1.toString())
                .doesNotContain(A.value(), B.value(), C.value())
                .doesNotContain("+22177");
    }

    // ---------------------------------------------------------------- espacement des nouvelles tentatives

    private void failOnce(UUID alert) {
        when(queue.due(any(), anyInt(), any())).thenReturn(List.of(alert));
        when(escalations.claim(alert)).thenReturn(Claim.AWAITING);
        when(sms.send(any(), any(), any())).thenReturn(new SafetyEscalationSms.Result(0, 3));
        runner.run();
        // La sélection (simulée) ne rend plus rien : seules les exclusions passées par la tâche sont observées ensuite.
        when(queue.due(any(), anyInt(), any())).thenReturn(List.of());
    }

    @Test
    void afterAFailureTheAlertIsExcludedFromTheSelectionUntilItsBackoffElapsed() {
        failOnce(ALERT_1);

        time.set(NOW.plusSeconds(59));
        runner.run();
        // Une minute d'attente après le premier échec : l'alerte est écartée du lot, sans nouvel envoi.
        verify(queue).due(SERVER_TIME.plusSeconds(59), 20, Set.of(ALERT_1));
        verify(sms, org.mockito.Mockito.times(1)).send(any(), any(), any());

        time.set(NOW.plusSeconds(61));
        runner.run();
        verify(queue).due(SERVER_TIME.plusSeconds(61), 20, Set.of());
    }

    @Test
    void theBackoffGrowsOneTwoFiveThenTenMinutesAtMost() {
        Instant at = NOW;
        for (int minutes : new int[] {1, 2, 5, 10, 10}) {
            time.set(at);
            failOnce(ALERT_1);
            // Juste avant la fin de l'attente : l'alerte est exclue de la sélection.
            Instant justBefore = at.plus(Duration.ofMinutes(minutes)).minusSeconds(1);
            time.set(justBefore);
            runner.run();
            verify(queue).due(justBefore.truncatedTo(java.time.temporal.ChronoUnit.MILLIS), 20, Set.of(ALERT_1));
            // Juste après : reprise (le tour suivant échoue de nouveau et allonge l'attente).
            at = justBefore.plusSeconds(2);
        }
    }

    @Test
    void aSuccessForgetsTheBackoff() {
        failOnce(ALERT_1);
        time.set(NOW.plusSeconds(61));
        when(queue.due(any(), anyInt(), any())).thenReturn(List.of(ALERT_1));
        when(sms.send(any(), any(), any())).thenReturn(new SafetyEscalationSms.Result(3, 0));
        assertThat(runner.run()).isEqualTo(1);

        when(queue.due(any(), anyInt(), any())).thenReturn(List.of());
        time.set(NOW.plusSeconds(62));
        runner.run();
        verify(queue).due(SERVER_TIME.plusSeconds(62), 20, Set.of());
    }

    @Test
    void aNewerAlertIsProcessedWhileTwentyOlderOnesWaitForTheirRetry() {
        List<UUID> failing = java.util.stream.IntStream.range(0, 20)
                .mapToObj(i -> UUID.fromString("0190d0a0-0000-7000-8000-0000000f00%02d".formatted(i)))
                .toList();
        when(queue.due(any(), anyInt(), any())).thenReturn(failing);
        when(escalations.claim(any())).thenReturn(Claim.AWAITING);
        when(sms.send(any(), any(), any())).thenReturn(new SafetyEscalationSms.Result(0, 3));
        runner.run();

        // Passe suivante : les vingt alertes en échec sont exclues de la sélection, la plus récente est lue et envoyée.
        when(queue.due(SERVER_TIME.plusSeconds(10), 20, new java.util.HashSet<>(failing))).thenReturn(List.of(ALERT_2));
        when(sms.send(any(), any(), any())).thenReturn(new SafetyEscalationSms.Result(3, 0));
        time.set(NOW.plusSeconds(10));

        assertThat(runner.run()).isEqualTo(1);
        verify(escalations).markEscalatedBySms(ALERT_2);
        verify(queue).record(ALERT_2, Outcome.SENT, SERVER_TIME.plusSeconds(10));
    }

    @Test
    void theBudgetIsHandedToTheSmsSending() {
        when(queue.due(SERVER_TIME, 20, Set.of())).thenReturn(List.of(ALERT_1));
        when(escalations.claim(ALERT_1)).thenReturn(Claim.AWAITING);

        runner.run();

        verify(sms).send(List.of(A, B, C), null, BUDGET);
    }

    // ---------------------------------------------------------------- réglages

    @Test
    void theDefaultsAreTenSecondsAndTwentyAlertsPerPass() {
        SafetyEscalationProperties defaults = new SafetyEscalationProperties(Duration.ofSeconds(10), 20, BUDGET, PASS_BUDGET);

        assertThat(defaults.pollInterval()).isEqualTo(Duration.ofSeconds(10));
        assertThat(defaults.batchSize()).isEqualTo(20);
        assertThat(defaults.passBudget()).isEqualTo(Duration.ofSeconds(30));
        assertThat(SafetyEscalationProperties.POLL_INTERVAL).isEqualTo("${fidju.safety.escalation.poll-interval:PT10S}");
    }

    @Test
    void aNonPositiveIntervalOrBatchRefusesToStartAndNamesTheProperty() {
        assertThatThrownBy(() -> new SafetyEscalationProperties(Duration.ZERO, 20, BUDGET, PASS_BUDGET))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("fidju.safety.escalation.poll-interval");
        assertThatThrownBy(() -> new SafetyEscalationProperties(Duration.ofSeconds(-1), 20, BUDGET, PASS_BUDGET))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("fidju.safety.escalation.poll-interval");
        assertThatThrownBy(() -> new SafetyEscalationProperties(null, 20, BUDGET, PASS_BUDGET))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new SafetyEscalationProperties(Duration.ofSeconds(10), 0, BUDGET, PASS_BUDGET))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("fidju.safety.escalation.batch-size");
    }

    @Test
    void aMissingOrNonPositivePassBudgetRefusesToStartAndNamesTheProperty() {
        for (Duration invalid : new Duration[] {null, Duration.ZERO, Duration.ofSeconds(-1)}) {
            assertThatThrownBy(() -> new SafetyEscalationProperties(Duration.ofSeconds(10), 20, BUDGET, invalid))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("fidju.safety.escalation.pass-budget");
        }
    }

    // ---------------------------------------------------------------- budget de la passe

    @Test
    void onceThePassBudgetIsSpentNoNewAlertIsOpenedAndTheRestWaitsForTheNextPass() {
        when(queue.due(SERVER_TIME, 20, Set.of())).thenReturn(List.of(ALERT_1, ALERT_2));
        when(escalations.claim(any())).thenReturn(Claim.AWAITING);
        // Le premier envoi dure plus que le budget de la passe (fournisseur lent).
        when(sms.send(any(), any(), any())).thenAnswer(invocation -> {
            time.set(NOW.plus(PASS_BUDGET).plusSeconds(1));
            return new SafetyEscalationSms.Result(3, 0);
        });

        assertThat(runner.run()).isEqualTo(1);

        verify(escalations).claim(ALERT_1);
        verify(escalations, never()).claim(ALERT_2);
        verify(queue, never()).record(ALERT_2, Outcome.SENT, SERVER_TIME);
    }

    @Test
    void theNextPassResumesWithTheAlertsLeftByTheBudget() {
        when(queue.due(any(), anyInt(), any())).thenReturn(List.of(ALERT_1, ALERT_2));
        when(escalations.claim(any())).thenReturn(Claim.AWAITING);
        when(sms.send(any(), any(), any())).thenAnswer(invocation -> {
            time.set(time.get().plus(PASS_BUDGET).plusSeconds(1));
            return new SafetyEscalationSms.Result(3, 0);
        });
        runner.run();

        // Dans la base, la première alerte n'est plus due : la passe suivante ne voit que la seconde.
        when(queue.due(any(), anyInt(), any())).thenReturn(List.of(ALERT_2));
        assertThat(runner.run()).isEqualTo(1);

        verify(escalations).claim(ALERT_2);
    }

    @Test
    void aBatchWithinTheBudgetIsProcessedWholeAndASlowFirstAlertIsAlwaysProcessed() {
        when(queue.due(SERVER_TIME, 20, Set.of())).thenReturn(List.of(ALERT_1, ALERT_2));
        when(escalations.claim(any())).thenReturn(Claim.AWAITING);

        assertThat(runner.run()).isEqualTo(2);
    }

    // ---------------------------------------------------------------- numéro de flotte

    @Test
    void theFleetNumberOfTheAlertVehicleIsReadAtSendingTimeAndHandedToTheSms() {
        when(queue.due(SERVER_TIME, 20, Set.of())).thenReturn(List.of(ALERT_1));
        when(escalations.claim(ALERT_1)).thenReturn(Claim.AWAITING);
        when(escalations.fleetNumber(ALERT_1)).thenReturn(Optional.of("07"));

        assertThat(runner.run()).isEqualTo(1);

        verify(sms).send(List.of(A, B, C), "07", BUDGET);
    }

    @Test
    void anAlertWithoutVehicleOrFleetNumberIsSentWithoutNumber() {
        when(queue.due(SERVER_TIME, 20, Set.of())).thenReturn(List.of(ALERT_1));
        when(escalations.claim(ALERT_1)).thenReturn(Claim.AWAITING);
        when(escalations.fleetNumber(ALERT_1)).thenReturn(Optional.empty());

        runner.run();

        verify(sms).send(List.of(A, B, C), null, BUDGET);
    }

    @Test
    void anUnreadableFleetNumberDoesNotHoldBackTheEscalationAndTheLogHasOnlyTheAlertId(CapturedOutput output) {
        when(queue.due(SERVER_TIME, 20, Set.of())).thenReturn(List.of(ALERT_1));
        when(escalations.claim(ALERT_1)).thenReturn(Claim.AWAITING);
        when(escalations.fleetNumber(ALERT_1)).thenThrow(new IllegalStateException("panne " + A.value()));

        assertThat(runner.run()).isEqualTo(1);

        verify(sms).send(List.of(A, B, C), null, BUDGET);
        verify(escalations).markEscalatedBySms(ALERT_1);
        assertThat(output.getAll()).contains(ALERT_1.toString()).contains("IllegalStateException").doesNotContain(A.value());
    }

    @Test
    void anOmittedFleetNumberIsLoggedWithTheAlertIdOnly(CapturedOutput output) {
        when(queue.due(SERVER_TIME, 20, Set.of())).thenReturn(List.of(ALERT_1));
        when(escalations.claim(ALERT_1)).thenReturn(Claim.AWAITING);
        when(escalations.fleetNumber(ALERT_1)).thenReturn(Optional.of("N\u00b07"));
        when(sms.send(any(), any(), any())).thenReturn(new SafetyEscalationSms.Result(3, 0, true));

        runner.run();

        assertThat(output.getAll())
                .contains(ALERT_1.toString())
                .contains("numéro de flotte inutilisable")
                .doesNotContain("N\u00b07")
                .doesNotContain(A.value());
        verify(escalations).markEscalatedBySms(ALERT_1);
    }

    @Test
    void theFleetNumberIsReadBeforeTheAlertTransactionStarts() {
        PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
        SafetyEscalationRunner isolated = new SafetyEscalationRunner(
                queue,
                escalations,
                settings,
                sms,
                new SafetyEscalationProperties(Duration.ofSeconds(10), 20, BUDGET, PASS_BUDGET),
                clock,
                manager);
        when(queue.due(SERVER_TIME, 20, Set.of())).thenReturn(List.of(ALERT_1));
        when(escalations.claim(ALERT_1)).thenReturn(Claim.AWAITING);

        isolated.run();

        // Une panne de la lecture ne peut donc pas condamner la transaction qui enregistre l'envoi.
        InOrder order = inOrder(escalations, manager);
        order.verify(escalations).fleetNumber(ALERT_1);
        order.verify(manager).getTransaction(any());
        order.verify(escalations).claim(ALERT_1);
    }

    @Test
    void anAlertClosedAtTheDeadlineGetsNoSmsEvenThoughItsFleetNumberWasRead() {
        when(queue.due(SERVER_TIME, 20, Set.of())).thenReturn(List.of(ALERT_1));
        when(escalations.claim(ALERT_1)).thenReturn(Claim.CLOSED);
        when(escalations.fleetNumber(ALERT_1)).thenReturn(Optional.of("07"));

        runner.run();

        verify(sms, never()).send(any(), any(), any());
        verify(queue).record(ALERT_1, Outcome.SKIPPED, SERVER_TIME);
    }

    @Test
    void theRealtimeMessageIsPublishedAfterTheTransactionCommits() {
        PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
        SafetyEscalationRunner isolated = new SafetyEscalationRunner(
                queue,
                escalations,
                settings,
                sms,
                new SafetyEscalationProperties(Duration.ofSeconds(10), 20, BUDGET, PASS_BUDGET),
                clock,
                manager);
        when(queue.due(SERVER_TIME, 20, Set.of())).thenReturn(List.of(ALERT_1));
        when(escalations.claim(any())).thenReturn(Claim.AWAITING);

        assertThat(isolated.run()).isEqualTo(1);

        InOrder order = inOrder(escalations, manager);
        order.verify(manager).getTransaction(any());
        order.verify(escalations).markEscalatedBySms(ALERT_1);
        order.verify(manager).commit(any());
        order.verify(escalations).publishEscalated(ALERT_1);
    }

    @Test
    void noMessageIsPublishedWhenNoSmsLeftTheAlertWasClosedOrTheTransactionFails() {
        UUID alert3 = UUID.fromString("0190d0a0-0000-7000-8000-00000000d1f3");
        when(queue.due(SERVER_TIME, 20, Set.of())).thenReturn(List.of(ALERT_1, ALERT_2, alert3));
        when(escalations.claim(ALERT_1)).thenReturn(Claim.CLOSED);
        when(escalations.claim(ALERT_2)).thenReturn(Claim.AWAITING);
        when(escalations.claim(alert3)).thenReturn(Claim.AWAITING);
        // ALERT_2 : transaction en erreur après l'envoi ; alert3 : aucun SMS parti.
        doThrow(new IllegalStateException("panne")).when(escalations).markEscalatedBySms(ALERT_2);
        when(sms.send(any(), any(), any()))
                .thenReturn(new SafetyEscalationSms.Result(3, 0))
                .thenReturn(new SafetyEscalationSms.Result(0, 3));

        runner.run();

        verify(escalations, never()).publishEscalated(any());
    }

    @Test
    void aFailingPublicationDoesNotCancelTheEscalationNorIsRetriedAndTheLogHasNoNumber(CapturedOutput output) {
        when(queue.due(SERVER_TIME, 20, Set.of())).thenReturn(List.of(ALERT_1, ALERT_2));
        when(escalations.claim(any())).thenReturn(Claim.AWAITING);
        doThrow(new IllegalStateException("panne " + A.value())).when(escalations).publishEscalated(ALERT_1);

        assertThat(runner.run()).isEqualTo(2);

        verify(queue).record(ALERT_1, Outcome.SENT, SERVER_TIME);
        verify(queue).record(ALERT_2, Outcome.SENT, SERVER_TIME);
        verify(escalations, times(1)).publishEscalated(ALERT_1);
        verify(escalations).publishEscalated(ALERT_2);
        // Aucune nouvelle tentative d'envoi : un seul SMS par alerte.
        verify(sms, times(2)).send(any(), any(), any());
        assertThat(output.getAll())
                .contains(ALERT_1.toString())
                .contains("IllegalStateException")
                .doesNotContain(A.value());
    }
}
