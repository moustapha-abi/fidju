package sn.fidju.tracking;

import java.util.List;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Appelle les {@link VehiclePositionObserver} après la validation de la transaction du lot de positions, <strong>hors
 * du fil de la requête</strong>.
 *
 * <p>L'appel est confié, depuis {@code afterCommit}, à un exécuteur borné ({@link PerVehicleSerialExecutor}) qui rend
 * la main aussitôt : la requête n'attend pas l'observateur (la connexion du lot est restituée sans lui), qui peut donc lire en base (seconde
 * connexion) ou appeler un service externe sans allonger la réponse au lot ni risquer d'épuiser le pool de connexions.
 * Les fils de l'exécuteur n'ont aucune transaction : un message temps réel publié « après validation » par un
 * observateur part aussitôt. Une transaction annulée n'appelle personne.
 *
 * <p>Ordre et saturation : par véhicule, une seule tâche à la fois et seule la position la plus récente en attente est
 * gardée (une position remplacée n'a plus d'intérêt pour l'affichage), donc l'ordre des positions d'un véhicule est
 * conservé. Exécuteur saturé (fils et file pleins, {@code fidju.tracking.position-observers.threads} et
 * {@code queue-capacity}) : la position d'un véhicule sans tâche est abandonnée, journalisée par un compteur sans
 * coordonnée ni identifiant ; le fil de la requête n'attend jamais. Une exception d'un observateur est journalisée
 * (classe seulement, jamais le message ni la position) et n'empêche pas les suivants.
 */
@Component
class VehiclePositionNotifier implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(VehiclePositionNotifier.class);

    private final Supplier<List<VehiclePositionObserver>> observers;
    private final PerVehicleSerialExecutor executor;

    /** Les observateurs sont résolus à chaque appel : aucun, ou ceux d'un module pas encore chargé, ne bloque rien. */
    @Autowired
    VehiclePositionNotifier(
            ObjectProvider<VehiclePositionObserver> observers, VehiclePositionObserverProperties properties) {
        this(() -> observers.orderedStream().toList(), properties.threads(), properties.queueCapacity());
    }

    VehiclePositionNotifier(Supplier<List<VehiclePositionObserver>> observers, int threads, int queueCapacity) {
        this.observers = observers;
        this.executor = new PerVehicleSerialExecutor(threads, queueCapacity, this::notifyObservers);
    }

    /** Appelle les observateurs après validation de la transaction en cours, ou aussitôt hors transaction. */
    void notifyAfterCommit(VehiclePositionUpdate update) {
        if (observers.get().isEmpty()) {
            return;
        }
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            executor.submit(update);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                executor.submit(update);
            }
        });
    }

    /** Nombre de positions abandonnées faute de place dans l'exécuteur. */
    long droppedCount() {
        return executor.droppedCount();
    }

    private void notifyObservers(VehiclePositionUpdate update) {
        for (VehiclePositionObserver observer : observers.get()) {
            try {
                observer.onVehiclePosition(update);
            } catch (RuntimeException e) {
                log.warn("Observateur de position {} en échec : {}.", observer.getClass().getSimpleName(),
                        e.getClass().getSimpleName());
            }
        }
    }

    @Override
    public void close() {
        executor.close();
    }
}
