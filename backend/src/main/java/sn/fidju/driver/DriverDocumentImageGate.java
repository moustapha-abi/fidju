package sn.fidju.driver;

import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Une seule image décodée et ré-encodée à la fois dans le cœur, pour que la mémoire de ces traitements ne s'additionne
 * pas : un manque de mémoire arrêterait tout le cœur. Les envois suivants attendent leur tour, dans l'ordre d'arrivée,
 * au plus {@code fidju.driver.documents.image-wait-timeout}.
 */
@Component
class DriverDocumentImageGate {

    /** Attente expirée ou interrompue : rien n'a été traité ni écrit, l'envoi est à recommencer. */
    static final class Busy extends RuntimeException {

        private static final long serialVersionUID = 1L;

        private final long retryAfterSeconds;

        private Busy(long retryAfterSeconds) {
            super("Traitement d'image occupé.");
            this.retryAfterSeconds = retryAfterSeconds;
        }

        long retryAfterSeconds() {
            return retryAfterSeconds;
        }
    }

    private final Semaphore permit = new Semaphore(1, true);
    private final Duration waitTimeout;

    @Autowired
    DriverDocumentImageGate(DriverDocumentProperties properties) {
        this(properties.imageWaitTimeout());
    }

    DriverDocumentImageGate(Duration waitTimeout) {
        this.waitTimeout = waitTimeout;
    }

    /**
     * Exécute le traitement quand aucun autre n'est en cours, et libère la place quelle que soit son issue.
     *
     * @throws Busy si la place ne se libère pas à temps ; le traitement n'est alors pas exécuté
     */
    <T> T run(Supplier<T> processing) {
        try {
            if (!permit.tryAcquire(waitTimeout.toNanos(), TimeUnit.NANOSECONDS)) {
                throw busy();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw busy();
        }
        try {
            return processing.get();
        } finally {
            permit.release();
        }
    }

    private Busy busy() {
        return new Busy(Math.max(1, waitTimeout.toSeconds()));
    }
}
