package sn.fidju.account;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Planificateur dédié à l'attente minimale de {@code requestOtp} (ADR 0078, réserve R5, issue #516) : il achève, à
 * l'échéance, la réponse asynchrone d'une demande, au lieu qu'un fil du serveur dorme jusque-là. Une demande en
 * attente ne tient donc ni fil Tomcat, ni connexion PostgreSQL : elle ne coûte qu'une entrée ici, un marqueur en mémoire
 * ({@link AccountIdempotency}) et la connexion du client.
 *
 * <p><b>Borné</b> : {@value #THREADS} fils fixes ({@code otp-wait-*}), qui n'exécutent que l'achèvement de la réponse
 * (retrait du marqueur, résultat remis à Spring MVC, qui rend la main au serveur pour écrire la réponse). Le nombre
 * d'entrées n'a pas de plafond propre : il est borné par le nombre de connexions que le serveur accepte ({@code
 * server.tomcat.max-connections}) et par les limites par adresse et globale de la route, car chaque entrée est une
 * requête dont la connexion reste ouverte.
 *
 * <p><b>Arrêt du cœur</b> : le serveur web s'arrête avant ce bean (il attend les demandes en cours si l'arrêt est
 * ordonné). À la destruction, les attentes restantes sont achevées aussitôt, sans attendre leur échéance : la réponse
 * peut partir avant {@code min-response-time}, si la connexion existe encore. Écart accepté, propre à l'arrêt.
 */
@Component
class OtpResponseTimer {

    /** Nombre de fils du planificateur : l'achèvement d'une réponse est instantané, deux fils absorbent un à-coup. */
    static final int THREADS = 2;

    static final String METER_WAITING = "fidju.account.otp.request.waiting";

    private static final Logger log = LoggerFactory.getLogger(OtpResponseTimer.class);

    private final ScheduledThreadPoolExecutor executor;
    private final Set<Waiting> waiting = ConcurrentHashMap.newKeySet();

    OtpResponseTimer(MeterRegistry meters) {
        AtomicInteger threadNumber = new AtomicInteger();
        ThreadFactory threads = task -> {
            Thread thread = new Thread(task, "otp-wait-" + threadNumber.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
        this.executor = new ScheduledThreadPoolExecutor(THREADS, threads);
        // Une attente annulée (client parti, délai du conteneur) quitte aussitôt la file du planificateur.
        this.executor.setRemoveOnCancelPolicy(true);
        Gauge.builder(METER_WAITING, waiting, Set::size)
                .description("Demandes de requestOtp en attente de leur durée minimale de réponse.")
                .register(meters);
    }

    /** Une attente planifiée : achevée une seule fois, à l'échéance ou par {@link #cancel()}. */
    final class Waiting implements Runnable {
        private final Runnable completion;
        private final AtomicBoolean finished = new AtomicBoolean();
        private volatile ScheduledFuture<?> future;

        private Waiting(Runnable completion) {
            this.completion = completion;
        }

        /** Exécute l'achèvement, une seule fois. */
        @Override
        public void run() {
            if (finished.compareAndSet(false, true)) {
                waiting.remove(this);
                try {
                    completion.run();
                } catch (RuntimeException e) {
                    log.warn("Achèvement d'une attente de requestOtp échoué : {}.", e.getClass().getSimpleName());
                }
            }
        }

        /** Abandonne l'attente sans exécuter l'achèvement (réponse déjà achevée par ailleurs). Sans effet après coup. */
        void cancel() {
            if (finished.compareAndSet(false, true)) {
                waiting.remove(this);
                ScheduledFuture<?> scheduled = future;
                if (scheduled != null) {
                    scheduled.cancel(false);
                }
            }
        }
    }

    /**
     * Achève {@code completion} dans {@code delayNanos} nanosecondes, sur un fil du planificateur. Planificateur arrêté :
     * achèvement immédiat, dans le fil de l'appelant.
     */
    Waiting schedule(long delayNanos, Runnable completion) {
        Waiting entry = new Waiting(completion);
        waiting.add(entry);
        try {
            entry.future = executor.schedule(entry, Math.max(0, delayNanos), TimeUnit.NANOSECONDS);
        } catch (RejectedExecutionException stopped) {
            entry.run();
        }
        return entry;
    }

    /** Nombre d'attentes en cours (pour les tests et la jauge). */
    int size() {
        return waiting.size();
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
        for (Waiting entry : new ArrayList<>(waiting)) {
            entry.run();
        }
    }
}
