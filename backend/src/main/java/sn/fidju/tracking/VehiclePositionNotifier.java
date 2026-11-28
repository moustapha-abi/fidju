package sn.fidju.tracking;

import java.util.List;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Appelle les {@link VehiclePositionObserver} après la validation de la transaction du lot de positions.
 *
 * <p>Chaque observateur est appelé hors transaction (propagation {@code NOT_SUPPORTED}, qui suspend aussi les
 * synchronisations de la transaction validée) : sans cela, un message temps réel publié « après validation » par
 * l'observateur s'inscrirait sur une transaction déjà validée et ne partirait jamais. Une transaction annulée n'appelle
 * personne. Une exception d'un observateur est journalisée (classe seulement, jamais le message ni la position) et
 * n'empêche pas les suivants.
 */
@Component
class VehiclePositionNotifier {

    private static final Logger log = LoggerFactory.getLogger(VehiclePositionNotifier.class);

    private final Supplier<List<VehiclePositionObserver>> observers;
    private final TransactionTemplate outsideTransaction;

    /** Les observateurs sont résolus à chaque appel : aucun, ou ceux d'un module pas encore chargé, ne bloque rien. */
    @Autowired
    VehiclePositionNotifier(ObjectProvider<VehiclePositionObserver> observers, PlatformTransactionManager transactionManager) {
        this(() -> observers.orderedStream().toList(), transactionManager);
    }

    VehiclePositionNotifier(Supplier<List<VehiclePositionObserver>> observers, PlatformTransactionManager transactionManager) {
        this.observers = observers;
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
        this.outsideTransaction = template;
    }

    /** Appelle les observateurs après validation de la transaction en cours, ou aussitôt hors transaction. */
    void notifyAfterCommit(VehiclePositionUpdate update) {
        if (observers.get().isEmpty()) {
            return;
        }
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            notifyNow(update);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                notifyNow(update);
            }
        });
    }

    private void notifyNow(VehiclePositionUpdate update) {
        for (VehiclePositionObserver observer : observers.get()) {
            try {
                outsideTransaction.executeWithoutResult(status -> observer.onVehiclePosition(update));
            } catch (RuntimeException e) {
                log.warn("Observateur de position {} en échec : {}.", observer.getClass().getSimpleName(),
                        e.getClass().getSimpleName());
            }
        }
    }
}
