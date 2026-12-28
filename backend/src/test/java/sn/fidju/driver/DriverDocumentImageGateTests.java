package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Une seule image traitée à la fois, avec une attente bornée. */
class DriverDocumentImageGateTests {

    private final ExecutorService threads = Executors.newFixedThreadPool(2);
    private final CountDownLatch started = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);

    @AfterEach
    void stop() {
        release.countDown();
        threads.shutdownNow();
    }

    private Future<String> blockingFirst(DriverDocumentImageGate gate) throws InterruptedException {
        Future<String> first = threads.submit(() -> gate.run(() -> {
            started.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return "première";
        }));
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
        return first;
    }

    @Test
    void theSecondCallStartsOnlyAfterTheFirstOne() throws Exception {
        DriverDocumentImageGate gate = new DriverDocumentImageGate(Duration.ofSeconds(30));
        Future<String> first = blockingFirst(gate);
        AtomicBoolean decoded = new AtomicBoolean();

        Future<String> second = threads.submit(() -> gate.run(() -> {
            decoded.set(true);
            return "seconde";
        }));

        assertThatThrownBy(() -> second.get(300, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
        assertThat(decoded).isFalse();
        release.countDown();
        assertThat(first.get(5, TimeUnit.SECONDS)).isEqualTo("première");
        assertThat(second.get(5, TimeUnit.SECONDS)).isEqualTo("seconde");
    }

    @Test
    void anExpiredWaitRefusesWithoutProcessing() throws Exception {
        DriverDocumentImageGate gate = new DriverDocumentImageGate(Duration.ofMillis(50));
        blockingFirst(gate);
        AtomicBoolean decoded = new AtomicBoolean();

        assertThatThrownBy(() -> gate.run(() -> decoded.getAndSet(true)))
                .isInstanceOfSatisfying(
                        DriverDocumentImageGate.Busy.class,
                        busy -> assertThat(busy.retryAfterSeconds()).isEqualTo(1));
        assertThat(decoded).isFalse();
    }

    @Test
    void theSlotIsFreedWhenTheProcessingFails() {
        DriverDocumentImageGate gate = new DriverDocumentImageGate(Duration.ZERO);

        assertThatThrownBy(() -> gate.run(() -> {
                    throw new IllegalStateException("échec factice");
                }))
                .isInstanceOf(IllegalStateException.class);

        assertThat(gate.<String>run(() -> "suivante")).isEqualTo("suivante");
    }
}
