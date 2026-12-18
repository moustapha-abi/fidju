package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Planificateur de l'attente minimale de {@code requestOtp}, sans contexte Spring. */
class OtpResponseTimerTests {

    private static final long MILLIS = 1_000_000L;

    private OtpResponseTimer timer;

    @BeforeEach
    void create() {
        timer = new OtpResponseTimer(new SimpleMeterRegistry());
    }

    @AfterEach
    void stop() {
        timer.shutdown();
    }

    @Test
    void theCompletionRunsOnADedicatedThreadNotBeforeItsDelay() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<String> thread = new AtomicReference<>();
        long begin = System.nanoTime();

        timer.schedule(200 * MILLIS, () -> {
            thread.set(Thread.currentThread().getName());
            done.countDown();
        });
        assertThat(timer.size()).isEqualTo(1);

        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(System.nanoTime() - begin).isGreaterThanOrEqualTo(200 * MILLIS);
        assertThat(thread.get()).startsWith("otp-wait-");
        assertThat(timer.size()).isZero();
    }

    @Test
    void aCancelledWaitNeverCompletesAndLeavesTheTimer() throws Exception {
        AtomicInteger runs = new AtomicInteger();

        OtpResponseTimer.Waiting waiting = timer.schedule(100 * MILLIS, runs::incrementAndGet);
        waiting.cancel();

        assertThat(timer.size()).isZero();
        Thread.sleep(300);
        assertThat(runs).hasValue(0);
    }

    @Test
    void aCompletionRunsOnceEvenIfCancelledAfterwards() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicInteger runs = new AtomicInteger();

        OtpResponseTimer.Waiting waiting = timer.schedule(0, () -> {
            runs.incrementAndGet();
            done.countDown();
        });
        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        waiting.cancel();
        waiting.run();

        assertThat(runs).hasValue(1);
    }

    @Test
    void aFailingCompletionDoesNotStopTheNextOnes() throws Exception {
        CountDownLatch done = new CountDownLatch(1);

        timer.schedule(10 * MILLIS, () -> {
            throw new IllegalStateException("échec simulé");
        });
        timer.schedule(50 * MILLIS, done::countDown);

        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(timer.size()).isZero();
    }

    @Test
    void manyWaitsShareTheFixedThreads() throws Exception {
        int waits = 200;
        CountDownLatch done = new CountDownLatch(waits);
        java.util.Set<String> threads = java.util.concurrent.ConcurrentHashMap.newKeySet();

        for (int i = 0; i < waits; i++) {
            timer.schedule(100 * MILLIS, () -> {
                threads.add(Thread.currentThread().getName());
                done.countDown();
            });
        }

        assertThat(timer.size()).isEqualTo(waits);
        assertThat(done.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(threads).hasSizeLessThanOrEqualTo(OtpResponseTimer.THREADS);
    }

    @Test
    void shutdownCompletesTheRemainingWaitsAtOnceAndLaterOnesImmediately() {
        AtomicInteger runs = new AtomicInteger();
        timer.schedule(60_000 * MILLIS, runs::incrementAndGet);
        timer.schedule(60_000 * MILLIS, runs::incrementAndGet);

        timer.shutdown();

        assertThat(runs).hasValue(2);
        assertThat(timer.size()).isZero();

        timer.schedule(60_000 * MILLIS, runs::incrementAndGet);

        assertThat(runs).hasValue(3);
        assertThat(timer.size()).isZero();
    }
}
