package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static sn.fidju.ride.DriverPositionRulesTests.ride;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import sn.fidju.account.Role;
import sn.fidju.fleet.FleetService;
import sn.fidju.shared.RealtimeMessage;
import sn.fidju.shared.TestRealtimePublishers;

/**
 * Destinations des messages de course ({@code docs/api/websocket.md}, sections 3.2 et 3.4), sans serveur ni base : le
 * vrai {@code RealtimePublisher} envoie au courtier simulé après la fin de la transaction, jouée à la main. Un
 * message de course part une seule fois, avec le même {@code messageId}, sur {@code /topic/fleet/rides} et sur
 * {@code /topic/rides/{rideId}/status}. Données fictives.
 */
class RideRealtimeMessagesTests {

    private static final Instant NOW = Instant.parse("2026-11-29T10:00:00Z");
    private static final UUID SHIFT = UUID.fromString("0190d0a0-0000-7000-8000-0000000007b1");
    private static final UUID ACTOR = UUID.fromString("0190d0a0-0000-7000-8000-0000000007c2");

    private final SimpMessagingTemplate messaging = mock(SimpMessagingTemplate.class);
    private final RideRealtimeMessages messages = new RideRealtimeMessages(
            TestRealtimePublishers.of(messaging, Clock.fixed(NOW, ZoneOffset.UTC)), mock(FleetService.class));

    @AfterEach
    void closeSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void aTransitionIsPushedAfterTheCommitOnTheFleetAndOnTheRideStatusWithTheSameMessage() {
        StoredRide ride = ride(RideStatus.EN_COURSE, null, SHIFT, NOW);
        TransactionSynchronizationManager.initSynchronization();

        messages.statusChanged(transition(ride), ride);
        verify(messaging, never()).convertAndSend(anyString(), any(Object.class));
        complete(true);

        String statusDestination = "/topic/rides/" + ride.id() + "/status";
        assertThat(RideRealtimeMessages.statusDestination(ride.id())).isEqualTo(statusDestination);
        ArgumentCaptor<Object> onFleet = ArgumentCaptor.forClass(Object.class);
        ArgumentCaptor<Object> onStatus = ArgumentCaptor.forClass(Object.class);
        verify(messaging).convertAndSend(eq("/topic/fleet/rides"), onFleet.capture());
        verify(messaging).convertAndSend(eq(statusDestination), onStatus.capture());
        RealtimeMessage fleet = (RealtimeMessage) onFleet.getValue();
        RealtimeMessage status = (RealtimeMessage) onStatus.getValue();
        assertThat(status.type()).isEqualTo("RIDE_STATUS_CHANGED");
        assertThat(status).isEqualTo(fleet);
        assertThat(status.messageId()).isEqualTo(fleet.messageId());
        RideRealtimeMessages.RideStatusChangedData data = (RideRealtimeMessages.RideStatusChangedData) status.data();
        assertThat(data.fromStatus()).isEqualTo(RideStatus.SUR_PLACE);
        assertThat(data.toStatus()).isEqualTo(RideStatus.EN_COURSE);
        assertThat(data.actor().userId()).isEqualTo(ACTOR);
        assertThat(data.actor().role()).isEqualTo("DRIVER");
        assertThat(data.ride().status()).isEqualTo(RideStatus.EN_COURSE);
        assertThat(data.ride().revision()).isEqualTo(data.revision());
    }

    @Test
    void nothingIsPushedWhenTheTransactionIsRolledBack() {
        StoredRide ride = ride(RideStatus.EN_COURSE, null, SHIFT, NOW);
        TransactionSynchronizationManager.initSynchronization();

        messages.statusChanged(transition(ride), ride);
        messages.updated(ride, List.of("dropoff"));
        complete(false);

        verify(messaging, never()).convertAndSend(anyString(), any(Object.class));
    }

    @Test
    void aChangeOutsideTheStatusIsPushedAsARideUpdatedOnBothDestinationsWithTheSameMessage() {
        StoredRide ride = ride(RideStatus.EN_COURSE, null, SHIFT, NOW);
        TransactionSynchronizationManager.initSynchronization();

        messages.updated(ride, List.of("dropoff"));
        complete(true);

        ArgumentCaptor<Object> onFleet = ArgumentCaptor.forClass(Object.class);
        ArgumentCaptor<Object> onStatus = ArgumentCaptor.forClass(Object.class);
        verify(messaging).convertAndSend(eq("/topic/fleet/rides"), onFleet.capture());
        verify(messaging).convertAndSend(eq("/topic/rides/" + ride.id() + "/status"), onStatus.capture());
        RealtimeMessage status = (RealtimeMessage) onStatus.getValue();
        assertThat(status.type()).isEqualTo("RIDE_UPDATED");
        assertThat(status).isEqualTo(onFleet.getValue());
        RideRealtimeMessages.RideUpdatedData data = (RideRealtimeMessages.RideUpdatedData) status.data();
        assertThat(data.changes()).containsExactly("dropoff");
        assertThat(data.revision()).isEqualTo(ride.revision());
    }

    private static RideStatusChanged transition(StoredRide ride) {
        return new RideStatusChanged(
                ride.id(),
                ride.version(),
                ride.revision(),
                ride.origin(),
                RideStatus.SUR_PLACE,
                RideStatus.EN_COURSE,
                new RideStatusChanged.Actor(ACTOR, Role.DRIVER),
                ride.passengerId(),
                ride.driverId(),
                ride.vehicleId(),
                ride.shiftId(),
                NOW);
    }

    /** Fin de transaction telle que la joue le gestionnaire : {@code afterCommit} seulement si elle est validée. */
    private static void complete(boolean committed) {
        var synchronizations = TransactionSynchronizationManager.getSynchronizations();
        TransactionSynchronizationManager.clearSynchronization();
        for (TransactionSynchronization synchronization : synchronizations) {
            if (committed) {
                synchronization.afterCommit();
            }
            synchronization.afterCompletion(committed
                    ? TransactionSynchronization.STATUS_COMMITTED
                    : TransactionSynchronization.STATUS_ROLLED_BACK);
        }
    }
}
