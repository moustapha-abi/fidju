package sn.fidju.account;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Horloge de test, en UTC, que le test avance à la main. Figée par défaut ; {@link #run()} la fait avancer en temps réel
 * à partir de l'heure courante, pour les tests où le temps qui passe pendant la requête compte ; {@link #set} et
 * {@link #freeze()} la figent de nouveau.
 */
final class MutableClock extends Clock {

    private final AtomicReference<Instant> now;

    MutableClock(Instant start) {
        now = new AtomicReference<>(start);
    }

    private volatile long runningSinceNanos = NOT_RUNNING;

    private static final long NOT_RUNNING = Long.MIN_VALUE;

    void set(Instant instant) {
        runningSinceNanos = NOT_RUNNING;
        now.set(instant);
    }

    void advance(Duration duration) {
        now.updateAndGet(current -> current.plus(duration));
    }

    /** L'heure s'écoule désormais comme le temps réel, depuis l'heure courante. */
    synchronized void run() {
        if (runningSinceNanos == NOT_RUNNING) {
            runningSinceNanos = System.nanoTime();
        }
    }

    /** Fige l'heure à sa valeur courante. */
    synchronized void freeze() {
        Instant current = instant();
        runningSinceNanos = NOT_RUNNING;
        now.set(current);
    }

    @Override
    public Instant instant() {
        long since = runningSinceNanos;
        Instant base = now.get();
        return since == NOT_RUNNING ? base : base.plusNanos(System.nanoTime() - since);
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return this;
    }
}
