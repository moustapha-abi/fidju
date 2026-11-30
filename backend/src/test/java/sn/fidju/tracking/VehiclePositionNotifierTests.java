package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import sn.fidju.shared.GeoPoint;

/**
 * Appel des {@link VehiclePositionObserver} après la validation de la transaction du lot ({@code
 * docs/conception/evenements-modules.md}, section 3.4), sans base : rien avant la validation, rien si elle est annulée,
 * jamais sur le fil de la requête, ordre des positions d'un véhicule conservé, exécuteur borné saturé sans blocage,
 * un observateur en échec n'empêche pas le suivant, journaux sans coordonnée.
 */
class VehiclePositionNotifierTests {

    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-0000000008a1");
    private static final UUID SHIFT = UUID.fromString("0190d0a0-0000-7000-8000-0000000008b1");
    private static final Instant T0 = Instant.parse("2026-11-20T09:05:00Z");
    private static final VehiclePositionUpdate UPDATE = update(VEHICLE, 0, 12.5620, -16.2712);

    private final List<VehiclePositionUpdate> received = Collections.synchronizedList(new ArrayList<>());
    private final List<VehiclePositionNotifier> notifiers = new ArrayList<>();
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final Logger trackingLogger = (Logger) LoggerFactory.getLogger("sn.fidju.tracking");
    private Level originalLevel;

    @BeforeEach
    void captureLogs() {
        logs.start();
        originalLevel = trackingLogger.getLevel();
        trackingLogger.addAppender(logs);
        trackingLogger.setLevel(Level.DEBUG);
    }

    @AfterEach
    void cleanUp() {
        trackingLogger.detachAppender(logs);
        trackingLogger.setLevel(originalLevel);
        notifiers.forEach(VehiclePositionNotifier::close);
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
        awaitReceived(1);
        assertThat(received).containsExactly(UPDATE);
    }

    @Test
    void noObserverIsCalledWhenTheTransactionIsRolledBack() throws Exception {
        VehiclePositionNotifier notifier = notifier(received::add);
        TransactionSynchronizationManager.initSynchronization();

        notifier.notifyAfterCommit(UPDATE);
        complete(false);

        Thread.sleep(100);
        assertThat(received).isEmpty();
    }

    @Test
    void theObserverRunsOnAnExecutorThreadNotOnTheRequestThread() {
        List<Thread> threads = Collections.synchronizedList(new ArrayList<>());
        List<Boolean> synchronizationActive = Collections.synchronizedList(new ArrayList<>());
        VehiclePositionNotifier notifier = notifier(update -> {
            synchronizationActive.add(TransactionSynchronizationManager.isSynchronizationActive());
            threads.add(Thread.currentThread());
        });
        TransactionSynchronizationManager.initSynchronization();
        notifier.notifyAfterCommit(UPDATE);

        complete(true);

        await().atMost(Duration.ofSeconds(5)).until(() -> threads.size() == 1);
        assertThat(threads.get(0)).isNotSameAs(Thread.currentThread());
        assertThat(threads.get(0).getName()).startsWith("vehicle-position-observer-");
        // Le fil de l'exécuteur n'a aucune transaction : un message « après validation » partirait aussitôt.
        assertThat(synchronizationActive).containsExactly(false);
    }

    @Test
    void aFailingObserverDoesNotPreventTheNextOne() {
        VehiclePositionObserver failing = update -> {
            throw new IllegalStateException("panne simulée en 12.5620, -16.2712");
        };
        VehiclePositionNotifier notifier = notifier(failing, received::add);
        TransactionSynchronizationManager.initSynchronization();

        notifier.notifyAfterCommit(UPDATE);
        complete(true);

        awaitReceived(1);
        assertThat(received).containsExactly(UPDATE);
        assertThat(logMessages()).anyMatch(message -> message.contains("IllegalStateException"));
        assertNoPersonalDataInLogs();
    }

    @Test
    void withoutTransactionTheObserverIsStillCalledOffTheCallingThread() {
        VehiclePositionNotifier notifier = notifier(received::add);

        notifier.notifyAfterCommit(UPDATE);

        awaitReceived(1);
        assertThat(received).containsExactly(UPDATE);
    }

    @Test
    void withoutObserverNothingIsRegistered() {
        VehiclePositionNotifier notifier = notifier();
        TransactionSynchronizationManager.initSynchronization();

        notifier.notifyAfterCommit(UPDATE);

        assertThat(TransactionSynchronizationManager.getSynchronizations()).isEmpty();
    }

    /**
     * Lots simultanés, pool de connexions simulé de la taille du nombre de lots : chaque lot tient sa connexion pendant
     * {@code afterCommit}, et l'observateur en réclame une seconde. Si l'observateur tournait sur le fil du lot, chaque
     * lot attendrait une connexion que les autres tiennent (délai d'acquisition) ; sur l'exécuteur, la connexion du lot
     * est restituée et l'appel rend la main sans attendre.
     */
    @Test
    void concurrentBatchesNeverWaitForASecondConnection() throws Exception {
        int batches = 4;
        Semaphore connections = new Semaphore(batches);
        AtomicInteger starved = new AtomicInteger();
        VehiclePositionNotifier notifier = new VehiclePositionNotifier(() -> List.<VehiclePositionObserver>of(update -> {
            try {
                if (connections.tryAcquire(2, TimeUnit.SECONDS)) {
                    connections.release();
                    received.add(update);
                } else {
                    starved.incrementAndGet();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }), 2, 16);
        notifiers.add(notifier);
        CountDownLatch allHoldAConnection = new CountDownLatch(batches);
        ExecutorService requests = Executors.newFixedThreadPool(batches);
        try {
            List<java.util.concurrent.Future<Long>> calls = new ArrayList<>();
            for (int i = 0; i < batches; i++) {
                VehiclePositionUpdate update = update(UUID.randomUUID(), i, 12.0, -16.0);
                calls.add(requests.submit(() -> {
                    connections.acquire();
                    allHoldAConnection.countDown();
                    allHoldAConnection.await();
                    long start = System.nanoTime();
                    // Ce que fait afterCommit : la connexion est encore tenue à ce moment.
                    notifier.notifyAfterCommit(update);
                    long elapsed = System.nanoTime() - start;
                    connections.release();
                    return elapsed;
                }));
            }
            for (java.util.concurrent.Future<Long> call : calls) {
                assertThat(Duration.ofNanos(call.get(5, TimeUnit.SECONDS))).isLessThan(Duration.ofMillis(500));
            }
        } finally {
            requests.shutdownNow();
        }

        awaitReceived(batches);
        assertThat(starved).hasValue(0);
    }

    /** Un observateur lent ne retient pas le fil de la requête. */
    @Test
    void theRequestThreadDoesNotWaitForASlowObserver() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        VehiclePositionNotifier notifier = notifier(update -> {
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            received.add(update);
        });

        long start = System.nanoTime();
        notifier.notifyAfterCommit(UPDATE);
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertThat(elapsed).isLessThan(Duration.ofMillis(500));
        assertThat(received).isEmpty();
        release.countDown();
        awaitReceived(1);
    }

    /** Un seul véhicule, un observateur bloqué : seule la position la plus récente en attente est ensuite livrée, dans l'ordre. */
    @Test
    void theOrderOfAVehiclePositionsIsKeptAndOnlyTheNewestPendingOneIsDelivered() throws Exception {
        CountDownLatch firstStarted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        VehiclePositionNotifier notifier = notifier(update -> {
            if (received.isEmpty()) {
                firstStarted.countDown();
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            received.add(update);
        });

        notifier.notifyAfterCommit(update(VEHICLE, 1, 12.1, -16.1));
        assertThat(firstStarted.await(5, TimeUnit.SECONDS)).isTrue();
        notifier.notifyAfterCommit(update(VEHICLE, 2, 12.2, -16.2));
        notifier.notifyAfterCommit(update(VEHICLE, 4, 12.4, -16.4));
        notifier.notifyAfterCommit(update(VEHICLE, 3, 12.3, -16.3)); // plus ancienne que la 4e : écartée
        release.countDown();

        awaitReceived(2);
        Thread.sleep(100);
        assertThat(received).extracting(VehiclePositionUpdate::recordedAt)
                .containsExactly(T0.plusSeconds(1), T0.plusSeconds(4));
    }

    /** Beaucoup de positions d'un même véhicule, plusieurs fils : jamais deux appels en même temps, heures croissantes. */
    @Test
    void positionsOfOneVehicleNeverRunConcurrentlyAndNeverGoBackInTime() throws Exception {
        AtomicInteger running = new AtomicInteger();
        AtomicInteger overlaps = new AtomicInteger();
        List<Instant> order = Collections.synchronizedList(new ArrayList<>());
        VehiclePositionNotifier notifier = new VehiclePositionNotifier(() -> List.<VehiclePositionObserver>of(update -> {
            if (running.incrementAndGet() > 1) {
                overlaps.incrementAndGet();
            }
            try {
                Thread.sleep(1);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            order.add(update.recordedAt());
            running.decrementAndGet();
        }), 4, 16);
        notifiers.add(notifier);

        for (int i = 1; i <= 200; i++) {
            notifier.notifyAfterCommit(update(VEHICLE, i, 12.0, -16.0));
        }

        await().atMost(Duration.ofSeconds(10)).until(() -> order.contains(T0.plusSeconds(200)));
        assertThat(overlaps).hasValue(0);
        assertThat(order).isSorted();
        assertThat(order.get(order.size() - 1)).isEqualTo(T0.plusSeconds(200));
    }

    /**
     * Saturation : un fil, une place en file. Véhicule A en cours, véhicule B en file, véhicule C abandonné ; le fil de
     * la requête rend la main à chaque fois, A et B sont livrés, C jamais, l'abandon est compté et journalisé sans
     * coordonnée ni identifiant.
     */
    @Test
    void whenSaturatedANewVehiclePositionIsDroppedWithoutBlockingAndWithoutCoordinatesInTheLogs() throws Exception {
        UUID a = UUID.fromString("0190d0a0-0000-7000-8000-00000000aaa1");
        UUID b = UUID.fromString("0190d0a0-0000-7000-8000-00000000bbb1");
        UUID c = UUID.fromString("0190d0a0-0000-7000-8000-00000000ccc1");
        CountDownLatch aStarted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        VehiclePositionNotifier notifier = new VehiclePositionNotifier(() -> List.<VehiclePositionObserver>of(update -> {
            if (update.vehicleId().equals(a)) {
                aStarted.countDown();
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            received.add(update);
        }), 1, 1);
        notifiers.add(notifier);

        long start = System.nanoTime();
        notifier.notifyAfterCommit(update(a, 1, 12.3456, -16.7891));
        assertThat(aStarted.await(5, TimeUnit.SECONDS)).isTrue();
        notifier.notifyAfterCommit(update(b, 1, 12.3456, -16.7891));
        notifier.notifyAfterCommit(update(c, 1, 12.3456, -16.7891));
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
        assertThat(notifier.droppedCount()).isEqualTo(1);

        release.countDown();
        awaitReceived(2);
        Thread.sleep(100);
        assertThat(received).extracting(VehiclePositionUpdate::vehicleId).containsExactlyInAnyOrder(a, b);
        assertThat(logMessages()).anyMatch(message -> message.contains("saturé"));
        assertNoPersonalDataInLogs();

        // Une fois la saturation passée, le véhicule abandonné repart à sa position suivante.
        notifier.notifyAfterCommit(update(c, 2, 12.0, -16.0));
        awaitReceived(3);
        assertThat(received.get(2).vehicleId()).isEqualTo(c);
    }

    /** Véhicule au repos (plus de tâche) : une position plus ancienne que la dernière livrée est écartée. */
    @Test
    void anOlderPositionIsDiscardedEvenAfterTheVehicleWentIdle() throws Exception {
        VehiclePositionNotifier notifier = notifier(received::add);
        notifier.notifyAfterCommit(update(VEHICLE, 10, 12.1, -16.1));
        awaitReceived(1);
        Thread.sleep(100); // la tâche est terminée : plus aucun slot pour le véhicule

        notifier.notifyAfterCommit(update(VEHICLE, 5, 12.0, -16.0));
        notifier.notifyAfterCommit(update(VEHICLE, 10, 12.1, -16.1));
        Thread.sleep(200);
        assertThat(received).extracting(VehiclePositionUpdate::recordedAt).containsExactly(T0.plusSeconds(10));

        notifier.notifyAfterCommit(update(VEHICLE, 11, 12.2, -16.2));
        awaitReceived(2);
    }

    /** Une position abandonnée par saturation n'a pas été acceptée : l'heure acceptée ne bouge pas. */
    @Test
    void aDroppedPositionDoesNotAdvanceTheAcceptedTime() throws Exception {
        UUID a = UUID.fromString("0190d0a0-0000-7000-8000-00000000aaa1");
        UUID b = UUID.fromString("0190d0a0-0000-7000-8000-00000000bbb1");
        UUID c = UUID.fromString("0190d0a0-0000-7000-8000-00000000ccc1");
        CountDownLatch aStarted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        VehiclePositionNotifier notifier = new VehiclePositionNotifier(() -> List.<VehiclePositionObserver>of(update -> {
            if (update.vehicleId().equals(a)) {
                aStarted.countDown();
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            received.add(update);
        }), 1, 1);
        notifiers.add(notifier);
        notifier.notifyAfterCommit(update(a, 1, 12.0, -16.0));
        assertThat(aStarted.await(5, TimeUnit.SECONDS)).isTrue();
        notifier.notifyAfterCommit(update(b, 1, 12.0, -16.0));
        notifier.notifyAfterCommit(update(c, 20, 12.0, -16.0)); // abandonnée
        assertThat(notifier.droppedCount()).isEqualTo(1);
        release.countDown();
        awaitReceived(2);

        // Une position de C plus ancienne que l'abandonnée, mais jamais acceptée, est livrée.
        notifier.notifyAfterCommit(update(c, 10, 12.0, -16.0));
        awaitReceived(3);
        assertThat(received.get(2).vehicleId()).isEqualTo(c);
        assertThat(received.get(2).recordedAt()).isEqualTo(T0.plusSeconds(10));
    }

    /** Le garde d'ordre repart de zéro au changement de service du véhicule. */
    @Test
    void theOrderGuardStartsOverWhenTheVehicleChangesShift() throws Exception {
        UUID otherShift = UUID.fromString("0190d0a0-0000-7000-8000-0000000008b2");
        VehiclePositionNotifier notifier = notifier(received::add);
        notifier.notifyAfterCommit(update(VEHICLE, 10, 12.1, -16.1));
        awaitReceived(1);
        Thread.sleep(100);

        VehiclePositionUpdate nextShift = new VehiclePositionUpdate(
                VEHICLE, otherShift, T0.plusSeconds(2), new GeoPoint(12.0, -16.0), null);
        notifier.notifyAfterCommit(nextShift);

        awaitReceived(2);
        assertThat(received.get(1)).isEqualTo(nextShift);
    }

    /** Après l'arrêt : plus aucun appel, et le refus n'est ni compté ni journalisé comme une saturation. */
    @Test
    void afterTheShutdownNothingIsDeliveredAndNothingIsCountedAsSaturation() throws Exception {
        VehiclePositionNotifier notifier = notifier(received::add);
        notifier.close();

        notifier.notifyAfterCommit(update(VEHICLE, 1, 12.0, -16.0));

        Thread.sleep(100);
        assertThat(received).isEmpty();
        assertThat(notifier.droppedCount()).isZero();
        assertThat(logMessages()).noneMatch(message -> message.contains("saturé"));
    }

    @Test
    void thePropertiesRefuseAnUnboundedOrEmptyPool() {
        assertThat(new VehiclePositionObserverProperties(2, 64).threads()).isEqualTo(2);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new VehiclePositionObserverProperties(0, 64))
                .isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new VehiclePositionObserverProperties(2, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private VehiclePositionNotifier notifier(VehiclePositionObserver... observers) {
        VehiclePositionNotifier notifier = new VehiclePositionNotifier(() -> List.of(observers), 2, 16);
        notifiers.add(notifier);
        return notifier;
    }

    private void awaitReceived(int count) {
        await().atMost(Duration.ofSeconds(5)).until(() -> received.size() >= count);
    }

    private List<String> logMessages() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    private void assertNoPersonalDataInLogs() {
        assertThat(logMessages())
                .noneMatch(message -> message.contains("12.") || message.contains("-16.") || message.contains("95.0"))
                .noneMatch(message -> message.contains(SHIFT.toString()));
        assertThat(logs.list).allMatch(event -> event.getThrowableProxy() == null);
    }

    private static VehiclePositionUpdate update(UUID vehicle, int seconds, double latitude, double longitude) {
        return new VehiclePositionUpdate(
                vehicle, SHIFT, T0.plusSeconds(seconds), new GeoPoint(latitude, longitude), 95.0);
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
