package sn.fidju.tracking;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Exécuteur borné qui traite les positions d'un même véhicule l'une après l'autre, sans jamais bloquer l'appelant.
 *
 * <p>Règles :
 * <ul>
 *   <li>au plus une tâche par véhicule, en attente ou en cours : l'ordre des positions d'un véhicule est donc celui de
 *       leur traitement ;
 *   <li>pendant qu'un véhicule attend un fil ou est en cours de traitement, une position plus récente remplace celle
 *       qui attendait (une position remplacée n'a plus d'intérêt pour l'affichage) ; une position qui n'est pas plus
 *       récente (heure de mesure) que la dernière acceptée du véhicule est écartée, pour ne jamais remonter le temps ;
 *   <li>fils et file bornés : quand la file est pleine, la position d'un véhicule qui n'avait aucune tâche est
 *       abandonnée, et {@link #submit} rend la main aussitôt ;
 *   <li>un abandon est journalisé sans coordonnée ni identifiant (compteur seulement, au premier puis tous les 100).
 * </ul>
 */
final class PerVehicleSerialExecutor implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(PerVehicleSerialExecutor.class);
    private static final int LOG_EVERY = 100;

    /** État d'un véhicule tant qu'il a une tâche (en attente ou en cours). */
    private static final class Slot {
        VehiclePositionUpdate pending;
        Instant newest;
    }

    private final Object lock = new Object();
    private final Map<UUID, Slot> slots = new HashMap<>();
    private final ThreadPoolExecutor pool;
    private final Consumer<VehiclePositionUpdate> handler;
    private final AtomicLong dropped = new AtomicLong();

    PerVehicleSerialExecutor(int threads, int queueCapacity, Consumer<VehiclePositionUpdate> handler) {
        this.handler = handler;
        AtomicInteger counter = new AtomicInteger();
        ThreadFactory factory = runnable -> {
            Thread thread = new Thread(runnable, "vehicle-position-observer-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
        this.pool = new ThreadPoolExecutor(
                threads, threads, 0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(queueCapacity), factory,
                new ThreadPoolExecutor.AbortPolicy());
    }

    /** Nombre de positions abandonnées faute de place depuis la création. */
    long droppedCount() {
        return dropped.get();
    }

    /** Confie la position à l'exécuteur ; ne bloque jamais. */
    void submit(VehiclePositionUpdate update) {
        synchronized (lock) {
            Slot slot = slots.get(update.vehicleId());
            if (slot == null) {
                slot = new Slot();
                slot.pending = update;
                slot.newest = update.recordedAt();
                slots.put(update.vehicleId(), slot);
                if (!schedule(update.vehicleId())) {
                    slots.remove(update.vehicleId());
                    drop();
                }
                return;
            }
            if (!update.recordedAt().isAfter(slot.newest)) {
                return;
            }
            slot.pending = update;
            slot.newest = update.recordedAt();
        }
    }

    private boolean schedule(UUID vehicleId) {
        try {
            pool.execute(() -> run(vehicleId));
            return true;
        } catch (RejectedExecutionException e) {
            return false;
        }
    }

    private void run(UUID vehicleId) {
        VehiclePositionUpdate update;
        synchronized (lock) {
            Slot slot = slots.get(vehicleId);
            update = slot.pending;
            slot.pending = null;
        }
        try {
            handler.accept(update);
        } catch (RuntimeException e) {
            log.warn("Traitement d'une position en échec : {}.", e.getClass().getSimpleName());
        } finally {
            synchronized (lock) {
                Slot slot = slots.get(vehicleId);
                if (slot.pending == null) {
                    slots.remove(vehicleId);
                } else if (!schedule(vehicleId)) {
                    // Remise en file refusée : la position en attente est abandonnée, le véhicule reprend à la suivante.
                    slots.remove(vehicleId);
                    drop();
                }
            }
        }
    }

    private void drop() {
        long count = dropped.incrementAndGet();
        if (count == 1 || count % LOG_EVERY == 0) {
            log.warn("Exécuteur des observateurs de position saturé : {} position(s) abandonnée(s) depuis le démarrage.",
                    count);
        }
    }

    @Override
    public void close() {
        pool.shutdown();
        try {
            if (!pool.awaitTermination(5, TimeUnit.SECONDS)) {
                pool.shutdownNow();
            }
        } catch (InterruptedException e) {
            pool.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
