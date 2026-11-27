package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import sn.fidju.shared.GeoPoint;

/**
 * Appel des {@link VehiclePositionObserver} après la validation de la transaction du lot ({@code
 * docs/conception/evenements-modules.md}, section 3.4), sans base : rien avant la validation, rien si elle est annulée,
 * chaque observateur appelé hors transaction, un observateur en échec n'empêche pas le suivant.
 */
class VehiclePositionNotifierTests {

    private static final VehiclePositionUpdate UPDATE = new VehiclePositionUpdate(
            UUID.fromString("0190d0a0-0000-7000-8000-0000000008a1"),
            UUID.fromString("0190d0a0-0000-7000-8000-0000000008b1"),
            Instant.parse("2026-11-20T09:05:00Z"),
            new GeoPoint(12.5620, -16.2712),
            95.0);

    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final List<VehiclePositionUpdate> received = new ArrayList<>();

    @AfterEach
    void clearSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void anObserverIsCalledOnlyAfterTheCommit() {
        VehiclePositionNotifier notifier = notifier(received::add);
        TransactionSynchronizationManager.initSynchronization();

        notifier.notifyAfterCommit(UPDATE);

        assertThat(received).isEmpty();
        complete(true);
        assertThat(received).containsExactly(UPDATE);
    }

    @Test
    void noObserverIsCalledWhenTheTransactionIsRolledBack() {
        VehiclePositionNotifier notifier = notifier(received::add);
        TransactionSynchronizationManager.initSynchronization();

        notifier.notifyAfterCommit(UPDATE);
        complete(false);

        assertThat(received).isEmpty();
    }

    @Test
    void anObserverIsCalledOutsideAnyTransaction() {
        VehiclePositionNotifier notifier = notifier(received::add);
        TransactionSynchronizationManager.initSynchronization();
        notifier.notifyAfterCommit(UPDATE);

        complete(true);

        // Propagation NOT_SUPPORTED : la synchronisation de la transaction validée est suspendue pour l'observateur.
        ArgumentCaptor<TransactionDefinition> definition =
                ArgumentCaptor.forClass(TransactionDefinition.class);
        verify(transactions).getTransaction(definition.capture());
        assertThat(definition.getValue().getPropagationBehavior())
                .isEqualTo(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
    }

    @Test
    void aFailingObserverDoesNotPreventTheNextOne() {
        VehiclePositionObserver failing = update -> {
            throw new IllegalStateException("panne simulée");
        };
        VehiclePositionNotifier notifier = notifier(failing, received::add);
        TransactionSynchronizationManager.initSynchronization();

        notifier.notifyAfterCommit(UPDATE);
        complete(true);

        assertThat(received).containsExactly(UPDATE);
    }

    @Test
    void withoutTransactionTheObserverIsCalledAtOnce() {
        VehiclePositionNotifier notifier = notifier(received::add);

        notifier.notifyAfterCommit(UPDATE);

        assertThat(received).containsExactly(UPDATE);
    }

    @Test
    void withoutObserverNothingIsRegistered() {
        VehiclePositionNotifier notifier = notifier();
        TransactionSynchronizationManager.initSynchronization();

        notifier.notifyAfterCommit(UPDATE);

        assertThat(TransactionSynchronizationManager.getSynchronizations()).isEmpty();
    }

    private VehiclePositionNotifier notifier(VehiclePositionObserver... observers) {
        return new VehiclePositionNotifier(() -> List.of(observers), transactions);
    }

    /** Fin de transaction telle que la joue le gestionnaire : {@code afterCommit} seulement si elle est validée. */
    private static void complete(boolean committed) {
        List<TransactionSynchronization> synchronizations = TransactionSynchronizationManager.getSynchronizations();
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
