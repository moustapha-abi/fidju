package sn.fidju.account;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.UUID;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/**
 * Envoi asynchrone du code de connexion (ADR 0076, décision 1 : « envoi demandé » ; ADR 0078).
 *
 * <p><b>Après la validation, sans événement</b> : {@link #enqueueAfterCommit} enregistre une {@link
 * TransactionSynchronization} dont {@code afterCommit()} met l'envoi en file. Si la transaction de la demande est
 * annulée (échec d'écriture, mémorisation de la réponse impossible), rien n'est envoyé. Le code passe par cet appel
 * direct, <b>jamais par un événement</b> (SPI {@link OtpSender}, {@code docs/conception/evenements-modules.md}) : un
 * écouteur d'événement serait inscrit au registre {@code event_publication} de Spring Modulith, avec le code en clair
 * et le numéro complet. Sans transaction active (cas qui n'existe pas pour {@link OtpService#request}, transactionnel),
 * la mise en file est immédiate : il n'y a rien à annuler.
 *
 * <p><b>Le fil de la requête n'attend jamais le fournisseur</b> : l'écouteur ne fait qu'une mise en file non bloquante
 * dans un exécuteur borné et dédié (fils {@code otp-sms-*}, file de capacité fixe, {@link
 * OtpProperties#sendThreads()} et {@link OtpProperties#sendQueueCapacity()}). <b>Aucun repli synchrone</b> (pas de
 * {@code CallerRunsPolicy}) : file pleine, l'envoi est <b>abandonné</b>, journalisé (identifiant de la demande seul) et compté ({@code
 * fidju.account.otp.sms{outcome=abandoned}}), et la réponse de {@code requestOtp} ne change pas. Le passager
 * redemande après le délai de renvoi.
 *
 * <p><b>Aucune réponse ne dépend du fournisseur</b> : refus de la politique d'envoi (liste fermée, plafond quotidien,
 * ADR 0062, décision 4), panne du fournisseur et abandon sont journalisés et comptés, jamais rendus à l'appelant. Le
 * refus de la politique est demandé ici, à l'envoi, et non plus avant la création du code : la demande est donc
 * enregistrée (code, délai de renvoi, limite par numéro) comme n'importe quelle autre, pour qu'un numéro hors de la
 * liste fermée ne se distingue ni par la réponse ni par le comportement des demandes suivantes.
 *
 * <p>Un numéro de chauffeur ou du back-office suit le même chemin (mise en file) ; le travail de l'exécuteur
 * est vide pour lui.
 *
 * <p>Journaux et métriques : jamais le code ni le numéro, même masqué (ADR 0062, décision 4 : au plus les deux derniers chiffres, et l'identifiant de la demande suffit ici) : l'identifiant de la demande seul ; pour une exception, son seul nom de classe.
 * Le code en attente dans la file n'existe qu'en mémoire ; un arrêt du cœur le perd (le passager redemande).
 */
@Component
class OtpSendDispatcher {

    static final String METER_SMS = "fidju.account.otp.sms";
    static final String METER_QUEUE = "fidju.account.otp.sms.queue";

    private static final Logger log = LoggerFactory.getLogger(OtpSendDispatcher.class);

    private final OtpSender sender;
    private final ThreadPoolExecutor executor;
    private final AtomicInteger pending = new AtomicInteger();
    private final Counter sent;
    private final Counter refused;
    private final Counter failed;
    private final Counter abandoned;

    OtpSendDispatcher(OtpSender sender, OtpProperties properties, MeterRegistry meters) {
        this.sender = sender;
        AtomicInteger threadNumber = new AtomicInteger();
        ThreadFactory threads = task -> {
            Thread thread = new Thread(task, "otp-sms-" + threadNumber.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
        // File bornée et AbortPolicy : file pleine, la mise en file échoue aussitôt, sans bloquer ni exécuter l'envoi
        // dans le fil de l'appelant.
        this.executor = new ThreadPoolExecutor(
                properties.sendThreads(),
                properties.sendThreads(),
                0L,
                TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(properties.sendQueueCapacity()),
                threads,
                new ThreadPoolExecutor.AbortPolicy());
        this.sent = outcome(meters, "sent");
        this.refused = outcome(meters, "refused");
        this.failed = outcome(meters, "failed");
        this.abandoned = outcome(meters, "abandoned");
        Gauge.builder(METER_QUEUE, executor, pool -> pool.getQueue().size())
                .description("Codes de connexion en attente d'envoi.")
                .register(meters);
    }

    private static Counter outcome(MeterRegistry meters, String outcome) {
        return Counter.builder(METER_SMS)
                .description("Envois de code de connexion par SMS, par issue.")
                .tag("outcome", outcome)
                .register(meters);
    }

    /** Envoi demandé : le code (en mémoire seulement), jamais journalisé ni persisté. */
    record Task(UUID requestId, PhoneNumber recipient, LoginCode code, Language language, boolean smsRecipient) {

        /** Jamais le code ni le numéro. */
        @Override
        public String toString() {
            return "Task[" + requestId + "]";
        }
    }

    /**
     * Met l'envoi en file après la validation de la transaction en cours ; rien si elle est annulée. Sans transaction
     * active, met en file aussitôt.
     */
    void enqueueAfterCommit(Task task) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            enqueue(task);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                enqueue(task);
            }
        });
    }

    /** Mise en file non bloquante. Ne lève jamais. */
    void enqueue(Task request) {
        pending.incrementAndGet();
        try {
            executor.execute(() -> {
                try {
                    deliver(request);
                } finally {
                    pending.decrementAndGet();
                }
            });
        } catch (RejectedExecutionException full) {
            pending.decrementAndGet();
            abandoned.increment();
            log.warn("File d'envoi des codes pleine : envoi abandonné (demande {}).", request.requestId());
        } catch (RuntimeException unexpected) {
            pending.decrementAndGet();
            abandoned.increment();
            log.warn(
                    "Envoi abandonné (demande {}) : {}.",
                    request.requestId(),
                    unexpected.getClass().getSimpleName());
        }
    }

    private void deliver(Task request) {
        if (!request.smsRecipient()) {
            return;
        }
        try {
            sender.authorize(request.recipient());
        } catch (OtpSendException refusal) {
            refused.increment();
            log.info("Envoi refusé par la politique d'envoi (demande {}).", request.requestId());
            return;
        } catch (Exception unexpected) {
            failed(request, unexpected);
            return;
        }
        try {
            sender.sendLoginCode(request.recipient(), request.code(), request.language());
            sent.increment();
            log.info("Code de connexion transmis au fournisseur (demande {}).", request.requestId());
        } catch (Exception failure) {
            failed(request, failure);
        }
    }

    private void failed(Task request, Exception failure) {
        failed.increment();
        log.warn(
                "Envoi du code de connexion échoué (demande {}) : {}.",
                request.requestId(),
                failure.getClass().getSimpleName());
    }

    /** Pour les tests : attend qu'aucun envoi ne soit en file ni en cours. */
    boolean awaitIdle(Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() - deadline < 0) {
            if (pending.get() == 0) {
                return true;
            }
            Thread.sleep(10);
        }
        return pending.get() == 0;
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
