package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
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
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import sn.fidju.fleet.FleetService;
import sn.fidju.shared.GeoPoint;
import sn.fidju.shared.RealtimeMessage;
import sn.fidju.shared.TestRealtimePublishers;

/**
 * Émission de {@code PAYMENT_TIMEOUT} (L1-PAY-02, partie 5) sans base ni serveur : dépôt et SPI simulés, vrai
 * {@code RealtimePublisher} sur un courtier simulé, fin de transaction jouée à la main. Les délais sont des valeurs de
 * test arbitraires : le produit n'en fixe aucune. Données fictives.
 */
class PaymentTimeoutEmissionTests {

    private static final Instant NOW = Instant.parse("2026-11-30T10:00:00Z");
    private static final Instant COMPLETED = Instant.parse("2026-11-30T09:50:00Z");
    private static final Instant DEADLINE = Instant.parse("2026-11-30T09:55:00Z");
    private static final Place DROPOFF = new Place(new GeoPoint(0.3, 0.4), "Lieu fictif", null);

    private final RideRepository rides = mock(RideRepository.class);
    private final LastPaymentStatuses lastStatuses = mock(LastPaymentStatuses.class);
    private final SimpMessagingTemplate messaging = mock(SimpMessagingTemplate.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final PaymentTimeoutEmission emission = new PaymentTimeoutEmission(
            rides,
            new RideRealtimeMessages(TestRealtimePublishers.of(messaging, clock), mock(FleetService.class)),
            lastStatuses,
            clock);

    @Test
    void aDueRideIsMarkedThenPushedOnBothDestinationsAfterTheCommit() {
        StoredRide ride = terminated(PaymentMethod.WAVE, DEADLINE);
        when(rides.lockNextMobilePaymentTimeout(NOW)).thenReturn(Optional.of(ride.id()));
        when(rides.findById(ride.id())).thenReturn(Optional.of(ride));
        when(rides.markPaymentTimeoutEmitted(ride.id(), NOW)).thenReturn(true);
        when(lastStatuses.lastStatus(ride.id())).thenReturn(Optional.of("FAILED"));
        TransactionSynchronizationManager.initSynchronization();
        try {
            assertThat(emission.emitNext()).isTrue();
            verify(messaging, never()).convertAndSend(anyString(), any(Object.class));
            complete(true);
        } finally {
            clearSynchronization();
        }

        ArgumentCaptor<Object> onFleet = ArgumentCaptor.forClass(Object.class);
        ArgumentCaptor<Object> onStatus = ArgumentCaptor.forClass(Object.class);
        verify(messaging, times(1)).convertAndSend(eq("/topic/fleet/rides"), onFleet.capture());
        verify(messaging, times(1)).convertAndSend(eq("/topic/rides/" + ride.id() + "/status"), onStatus.capture());
        RealtimeMessage message = (RealtimeMessage) onStatus.getValue();
        assertThat(message).isEqualTo(onFleet.getValue());
        assertThat(message.type()).isEqualTo("PAYMENT_TIMEOUT");
        RideRealtimeMessages.PaymentTimeoutData data = (RideRealtimeMessages.PaymentTimeoutData) message.data();
        assertThat(data.rideId()).isEqualTo(ride.id());
        assertThat(data.revision()).isEqualTo(ride.revision());
        assertThat(data.ride().revision()).isEqualTo(data.revision());
        assertThat(data.ride().status()).isEqualTo(RideStatus.TERMINEE);
        assertThat(data.paymentMethod()).isEqualTo("WAVE");
        assertThat(data.amountDueXof()).isEqualTo(500L);
        assertThat(data.deadlineAt()).isEqualTo(DEADLINE);
        assertThat(data.lastPaymentStatus()).isEqualTo("FAILED");
        assertThat(data.toString()).doesNotContain("Lieu fictif");
    }

    @Test
    void nothingInitiatedGivesANullLastPaymentStatus() {
        StoredRide ride = terminated(PaymentMethod.ORANGE_MONEY, DEADLINE);
        when(rides.lockNextMobilePaymentTimeout(NOW)).thenReturn(Optional.of(ride.id()));
        when(rides.findById(ride.id())).thenReturn(Optional.of(ride));
        when(rides.markPaymentTimeoutEmitted(ride.id(), NOW)).thenReturn(true);
        when(lastStatuses.lastStatus(ride.id())).thenReturn(Optional.empty());
        TransactionSynchronizationManager.initSynchronization();
        try {
            emission.emitNext();
            complete(true);
        } finally {
            clearSynchronization();
        }

        ArgumentCaptor<Object> sent = ArgumentCaptor.forClass(Object.class);
        verify(messaging).convertAndSend(eq("/topic/fleet/rides"), sent.capture());
        RideRealtimeMessages.PaymentTimeoutData data =
                (RideRealtimeMessages.PaymentTimeoutData) ((RealtimeMessage) sent.getValue()).data();
        assertThat(data.lastPaymentStatus()).isNull();
        assertThat(data.paymentMethod()).isEqualTo("ORANGE_MONEY");
    }

    @Test
    void nothingDueDoesNothing() {
        when(rides.lockNextMobilePaymentTimeout(NOW)).thenReturn(Optional.empty());

        assertThat(emission.emitNext()).isFalse();

        verify(rides, never()).markPaymentTimeoutEmitted(any(), any());
        verifyNoInteractions(messaging, lastStatuses);
    }

    /** Marqueur déjà posé par une autre instance : la course est traitée, rien n'est émis. */
    @Test
    void aMarkerAlreadyPlacedByAnotherInstanceEmitsNothing() {
        StoredRide ride = terminated(PaymentMethod.WAVE, DEADLINE);
        when(rides.lockNextMobilePaymentTimeout(NOW)).thenReturn(Optional.of(ride.id()));
        when(rides.findById(ride.id())).thenReturn(Optional.of(ride));
        when(rides.markPaymentTimeoutEmitted(ride.id(), NOW)).thenReturn(false);
        TransactionSynchronizationManager.initSynchronization();
        try {
            assertThat(emission.emitNext()).isTrue();
            complete(true);
        } finally {
            clearSynchronization();
        }

        verifyNoInteractions(messaging, lastStatuses);
    }

    /** Course relue qui n'est plus en retard (garde-fou) : aucun marqueur, aucun message, la passe s'arrête. */
    @Test
    void aRideNoLongerTimedOutOnReadEmitsNothingAndEndsThePass() {
        StoredRide notYet = terminated(PaymentMethod.WAVE, NOW.plusSeconds(60));
        when(rides.lockNextMobilePaymentTimeout(NOW)).thenReturn(Optional.of(notYet.id()));
        when(rides.findById(notYet.id())).thenReturn(Optional.of(notYet));

        assertThat(emission.emitNext()).isFalse();

        verify(rides, never()).markPaymentTimeoutEmitted(any(), any());
        verifyNoInteractions(messaging);
    }

    @Test
    void aRolledBackTransactionPushesNothing() {
        StoredRide ride = terminated(PaymentMethod.WAVE, DEADLINE);
        when(rides.lockNextMobilePaymentTimeout(NOW)).thenReturn(Optional.of(ride.id()));
        when(rides.findById(ride.id())).thenReturn(Optional.of(ride));
        when(rides.markPaymentTimeoutEmitted(ride.id(), NOW)).thenReturn(true);
        when(lastStatuses.lastStatus(any())).thenReturn(Optional.empty());
        TransactionSynchronizationManager.initSynchronization();
        try {
            emission.emitNext();
            complete(false);
        } finally {
            clearSynchronization();
        }

        verifyNoInteractions(messaging);
    }

    // ---------------------------------------------------------------- règle d'échéance

    @Test
    void theTimeoutIsReachedAtTheDeadlineAndNotBefore() {
        StoredRide ride = terminated(PaymentMethod.WAVE, DEADLINE);

        assertThat(RideRules.isMobilePaymentTimedOut(ride, DEADLINE.minusMillis(1))).isFalse();
        assertThat(RideRules.isMobilePaymentTimedOut(ride, DEADLINE)).isTrue();
        assertThat(RideRules.isMobilePaymentTimedOut(ride, DEADLINE.plusSeconds(1))).isTrue();
    }

    @Test
    void aRideWithoutDeadlineIsNeverTimedOut() {
        assertThat(RideRules.isMobilePaymentTimedOut(terminated(PaymentMethod.WAVE, null), NOW.plus(Duration.ofDays(30))))
                .isFalse();
        assertThat(RideRules.isMobilePaymentTimedOut(terminated(PaymentMethod.CASH, null), NOW)).isFalse();
    }

    @Test
    void aRideNotTerminatedIsNeverTimedOut() {
        StoredRide started = new StoredRide(
                UUID.randomUUID(), RideOrigin.OPERATEUR, RideStatus.EN_COURSE, 4L, 5L, UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), new Place(new GeoPoint(0.1, 0.2), null, null), DROPOFF,
                UUID.randomUUID(), 500L, 0L, 500L, PaymentMethod.WAVE, null, UUID.randomUUID(), null, COMPLETED, null,
                null, COMPLETED, null, null);

        assertThat(RideRules.isMobilePaymentTimedOut(started, NOW)).isFalse();
    }

    // ---------------------------------------------------------------- tâche planifiée

    @Test
    void theScheduleHandlesEveryDueRideEachInItsOwnTransactionUntilNoneIsLeft() {
        PaymentTimeoutEmission emissions = mock(PaymentTimeoutEmission.class);
        PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
        when(emissions.emitNext()).thenReturn(true, true, false);

        int handled = schedule(emissions, transactions).emitDue();

        assertThat(handled).isEqualTo(2);
        verify(transactions, times(3)).commit(any());
    }

    @Test
    void aFailureStopsThePassAndRollsBackOnlyItsOwnTransaction() {
        PaymentTimeoutEmission emissions = mock(PaymentTimeoutEmission.class);
        PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
        when(emissions.emitNext()).thenReturn(true).thenThrow(new IllegalStateException("panne"));

        int handled = schedule(emissions, transactions).emitDue();

        assertThat(handled).isEqualTo(1);
        verify(transactions, times(1)).commit(any());
        verify(transactions, times(1)).rollback(any());
    }

    @Test
    void theIntervalIsTechnicalAndStrictlyPositive() {
        assertThat(new PaymentTimeoutScheduleProperties(Duration.ofSeconds(5)).interval())
                .isEqualTo(Duration.ofSeconds(5));
        assertThatThrownBy(() -> new PaymentTimeoutScheduleProperties(Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PaymentTimeoutScheduleProperties(Duration.ofSeconds(-1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static PaymentTimeoutSchedule schedule(
            PaymentTimeoutEmission emissions, PlatformTransactionManager transactions) {
        return new PaymentTimeoutSchedule(
                emissions, transactions, new PaymentTimeoutScheduleProperties(Duration.ofSeconds(5)));
    }

    /** Course {@code TERMINEE} de 500 XOF dus, terminée à {@link #COMPLETED}, avec l'échéance donnée (ou sans). */
    private static StoredRide terminated(PaymentMethod method, Instant deadline) {
        StoredRide started = new StoredRide(
                UUID.randomUUID(), RideOrigin.OPERATEUR, RideStatus.EN_COURSE, 4L, 5L, UUID.randomUUID(),
                null, UUID.randomUUID(), new Place(new GeoPoint(0.1, 0.2), null, null), DROPOFF,
                UUID.randomUUID(), 500L, 0L, 500L, method, null, UUID.randomUUID(), null, COMPLETED.minusSeconds(900),
                null, null, COMPLETED.minusSeconds(600), null, null);
        return started.completed(null, COMPLETED, deadline);
    }

    private static void complete(boolean committed) {
        var synchronizations = TransactionSynchronizationManager.getSynchronizations();
        TransactionSynchronizationManager.clearSynchronization();
        TransactionSynchronizationManager.initSynchronization();
        for (TransactionSynchronization synchronization : synchronizations) {
            if (committed) {
                synchronization.afterCommit();
            }
            synchronization.afterCompletion(committed
                    ? TransactionSynchronization.STATUS_COMMITTED
                    : TransactionSynchronization.STATUS_ROLLED_BACK);
        }
    }

    private static void clearSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }
}
