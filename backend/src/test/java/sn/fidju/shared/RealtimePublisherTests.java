package sn.fidju.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Envoi après validation de la transaction ({@code docs/conception/evenements-modules.md}, règle 8), sans base : la
 * synchronisation des transactions est ouverte et close à la main, comme le ferait le gestionnaire de transactions.
 */
class RealtimePublisherTests {

    private static final Instant NOW = Instant.parse("2026-11-08T10:00:00.123456Z");
    private static final String DESTINATION = "/topic/fleet/positions";

    private final SimpMessagingTemplate messaging = mock(SimpMessagingTemplate.class);
    private final RealtimePublisher publisher =
            new RealtimePublisher(messaging, new IdGenerator(), Clock.fixed(NOW, ZoneOffset.UTC));

    @AfterEach
    void closeSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void aMessageIsSentOnlyAfterTheCommit() {
        TransactionSynchronizationManager.initSynchronization();

        publisher.publishAfterCommit(DESTINATION, "VEHICLE_POSITION", Map.of("vehicleId", "v"));
        verify(messaging, never()).convertAndSend(anyString(), any(Object.class));

        complete(true);

        ArgumentCaptor<Object> sent = ArgumentCaptor.forClass(Object.class);
        verify(messaging).convertAndSend(eq(DESTINATION), sent.capture());
        RealtimeMessage message = (RealtimeMessage) sent.getValue();
        assertThat(message.type()).isEqualTo("VEHICLE_POSITION");
        assertThat(message.messageId().version()).isEqualTo(7);
        assertThat(message.sentAt()).isEqualTo(Instant.parse("2026-11-08T10:00:00.123Z"));
        assertThat(message.data()).isEqualTo(Map.of("vehicleId", "v"));
    }

    @Test
    void nothingIsSentWhenTheTransactionIsRolledBack() {
        TransactionSynchronizationManager.initSynchronization();

        publisher.publishAfterCommit(DESTINATION, "VEHICLE_POSITION", Map.of("vehicleId", "v"));
        complete(false);

        verify(messaging, never()).convertAndSend(anyString(), any(Object.class));
    }

    @Test
    void outsideATransactionTheMessageIsSentAtOnce() {
        publisher.publishAfterCommit(DESTINATION, "VEHICLE_POSITION", Map.of("vehicleId", "v"));

        verify(messaging).convertAndSend(eq(DESTINATION), any(Object.class));
    }

    /** Un échec du courtier ne remonte pas : la transaction est déjà validée. */
    @Test
    void aBrokerFailureIsNotRaised() {
        doThrow(new IllegalStateException("courtier arrêté"))
                .when(messaging).convertAndSend(anyString(), any(Object.class));

        publisher.publishAfterCommit(DESTINATION, "VEHICLE_POSITION", Map.of("vehicleId", "v"));

        verify(messaging).convertAndSend(eq(DESTINATION), any(Object.class));
    }

    /** Plusieurs destinations : un seul message (même identifiant, même contenu), envoyé sur chacune, après la validation. */
    @Test
    void oneMessageIsSentOnEveryDestinationWithTheSameIdAfterTheCommit() {
        TransactionSynchronizationManager.initSynchronization();

        publisher.publishAfterCommit(List.of(DESTINATION, "/topic/autre"), "RIDE_UPDATED", Map.of("rideId", "r"));
        verify(messaging, never()).convertAndSend(anyString(), any(Object.class));
        complete(true);

        ArgumentCaptor<Object> first = ArgumentCaptor.forClass(Object.class);
        ArgumentCaptor<Object> second = ArgumentCaptor.forClass(Object.class);
        verify(messaging).convertAndSend(eq(DESTINATION), first.capture());
        verify(messaging).convertAndSend(eq("/topic/autre"), second.capture());
        assertThat(first.getValue()).isEqualTo(second.getValue());
        assertThat(((RealtimeMessage) first.getValue()).type()).isEqualTo("RIDE_UPDATED");
    }

    @Test
    void nothingIsSentOnAnyDestinationWhenTheTransactionIsRolledBack() {
        TransactionSynchronizationManager.initSynchronization();

        publisher.publishAfterCommit(List.of(DESTINATION, "/topic/autre"), "RIDE_UPDATED", Map.of("rideId", "r"));
        complete(false);

        verify(messaging, never()).convertAndSend(anyString(), any(Object.class));
    }

    /** Un échec du courtier sur la première destination n'empêche pas l'envoi sur la suivante. */
    @Test
    void aBrokerFailureOnOneDestinationDoesNotStopTheOthers() {
        doThrow(new IllegalStateException("courtier arrêté"))
                .when(messaging).convertAndSend(eq(DESTINATION), any(Object.class));

        publisher.publishAfterCommit(List.of(DESTINATION, "/topic/autre"), "RIDE_UPDATED", Map.of("rideId", "r"));

        verify(messaging).convertAndSend(eq("/topic/autre"), any(Object.class));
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
