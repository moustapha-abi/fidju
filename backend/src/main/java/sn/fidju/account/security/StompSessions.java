package sn.fidju.account.security;

import java.time.Instant;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Lazy;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;
import sn.fidju.shared.RealtimeRefusal.Code;

/**
 * Registre des sessions STOMP admises par {@link StompAccessInterceptor} (en mémoire, une seule instance au pilote,
 * ADR 0006) : pour chaque session, le compte ({@code sub} du jeton) et la fermeture programmée à l'expiration du jeton.
 * Une entrée naît au {@code CONNECT} admis et disparaît à la déconnexion de la session, à son expiration ou à sa
 * fermeture par {@link #close}.
 *
 * <p>Toute fermeture envoie à la session une trame {@code ERROR} (code dans l'en-tête {@code message}, corps vide) sur
 * le canal sortant des clients ; Spring ferme la session après l'envoi. Journal : code, motif fixe, session, compte ;
 * jamais le jeton.
 *
 * <p>Le planificateur du courtier et le canal sortant sont injectés à la demande ({@code @Lazy}) : ils sont créés par la
 * configuration du courtier, qui dépend de la sécurité.
 */
@Component
final class StompSessions implements AccountSessions {

    private static final Logger LOG = LoggerFactory.getLogger(StompSessions.class);

    private static final byte[] EMPTY = new byte[0];

    private final TaskScheduler scheduler;
    private final MessageChannel clientOutbound;

    /** Sessions ouvertes, par identifiant de session. */
    private final Map<String, Open> sessions = new ConcurrentHashMap<>();

    /** Identifiants des sessions de chaque compte ; les ensembles ne sont lus ni modifiés hors de {@code compute}. */
    private final Map<UUID, Set<String>> byAccount = new ConcurrentHashMap<>();

    StompSessions(
            @Lazy @Qualifier("messageBrokerTaskScheduler") TaskScheduler scheduler,
            @Lazy @Qualifier("clientOutboundChannel") MessageChannel clientOutbound) {
        this.scheduler = scheduler;
        this.clientOutbound = clientOutbound;
    }

    /** Session ouverte : la tâche d'expiration est posée après l'enregistrement de l'entrée. */
    private static final class Open {
        private final UUID accountId;
        /** Tablette résolue au CONNECT ({@code DRIVER}), {@code null} pour les autres sessions. */
        private final UUID tabletId;
        private volatile ScheduledFuture<?> task;

        Open(UUID accountId, UUID tabletId) {
            this.accountId = accountId;
            this.tabletId = tabletId;
        }

        void cancel() {
            ScheduledFuture<?> current = task;
            if (current != null) {
                current.cancel(false);
            }
        }
    }

    /**
     * Enregistre la session du compte et programme sa fermeture à l'expiration du jeton. L'entrée est posée avant la
     * programmation de la tâche : une tâche qui se déclenche aussitôt (jeton expiré entre le contrôle et la
     * programmation) trouve déjà sa session.
     */
    void open(String sessionId, UUID accountId, Instant expiresAt) {
        open(sessionId, accountId, expiresAt, null);
    }

    /** Comme {@link #open(String, UUID, Instant)}, avec la tablette de la session ({@code null} si elle n'en a pas). */
    void open(String sessionId, UUID accountId, Instant expiresAt, UUID tabletId) {
        if (sessionId == null) {
            return;
        }
        Open open = new Open(accountId, tabletId);
        Open previous = sessions.put(sessionId, open);
        if (previous != null) {
            previous.cancel();
            detach(sessionId, previous.accountId);
        }
        byAccount.compute(accountId, (id, ids) -> {
            Set<String> updated = ids == null ? new HashSet<>() : ids;
            updated.add(sessionId);
            return updated;
        });
        open.task = scheduler.schedule(() -> expire(sessionId, open), expiresAt);
        if (sessions.get(sessionId) != open) {
            // Session retirée entre l'enregistrement et la programmation : la tâche posée n'a plus lieu d'être, et
            // l'entrée du compte ajoutée entre-temps ne doit pas rester orpheline.
            open.cancel();
            detach(sessionId, accountId);
        }
    }

    /**
     * Retire la session du registre et annule sa tâche d'expiration si elle est déjà posée ; une tâche posée ensuite
     * ne trouve plus son entrée et ne fait rien.
     */
    void forget(String sessionId) {
        if (sessionId == null) {
            return;
        }
        Open open = sessions.remove(sessionId);
        if (open != null) {
            open.cancel();
            detach(sessionId, open.accountId);
        }
    }

    @Override
    public void close(UUID accountId, Closure closure) {
        try {
            for (String sessionId : sessionIdsOf(accountId)) {
                Open open = sessions.get(sessionId);
                if (open == null) {
                    continue;
                }
                if (sendError(sessionId, closure.code())) {
                    // La tâche d'expiration n'est annulée qu'après un envoi réussi : si l'envoi échoue, la session reste
                    // inscrite avec son expiration et sera fermée au plus tard à l'expiration de son jeton.
                    if (sessions.remove(sessionId, open)) {
                        open.cancel();
                        detach(sessionId, accountId);
                    }
                    LOG.info("Session STOMP {} fermée ({}) : {}, compte {}.", sessionId, closure.code(),
                            closure.reason(), accountId);
                } else {
                    LOG.warn("Session STOMP {} : fermeture impossible ({}) : {}, compte {}.", sessionId,
                            closure.code(), closure.reason(), accountId);
                }
            }
        } catch (RuntimeException e) {
            LOG.warn("Fermeture des sessions STOMP du compte {} impossible ({}) : {}.", accountId,
                    closure.code(), e.getClass().getSimpleName());
        }
    }

    @Override
    public void closeTablet(UUID tabletId, Closure closure) {
        try {
            // Au plus une poignée de sessions au pilote (ADR 0006) : parcours du registre, sans second index.
            for (Map.Entry<String, Open> entry : Map.copyOf(sessions).entrySet()) {
                Open open = entry.getValue();
                String sessionId = entry.getKey();
                if (!tabletId.equals(open.tabletId)) {
                    continue;
                }
                if (sendError(sessionId, closure.code())) {
                    if (sessions.remove(sessionId, open)) {
                        open.cancel();
                        detach(sessionId, open.accountId);
                    }
                    LOG.info("Session STOMP {} fermée ({}) : {}, tablette {}.", sessionId, closure.code(),
                            closure.reason(), tabletId);
                } else {
                    LOG.warn("Session STOMP {} : fermeture impossible ({}) : {}, tablette {}.", sessionId,
                            closure.code(), closure.reason(), tabletId);
                }
            }
        } catch (RuntimeException e) {
            LOG.warn("Fermeture des sessions STOMP de la tablette {} impossible ({}) : {}.", tabletId,
                    closure.code(), e.getClass().getSimpleName());
        }
    }

    /** Copie des identifiants de session du compte, prise sous le verrou de l'entrée. */
    private Set<String> sessionIdsOf(UUID accountId) {
        Set<String> copy = new HashSet<>();
        byAccount.computeIfPresent(accountId, (id, ids) -> {
            copy.addAll(ids);
            return ids;
        });
        return copy;
    }

    /** Trame {@code ERROR} {@code TOKEN_EXPIRED} à la session, une seule fois ; sans effet si l'entrée a été retirée. */
    private void expire(String sessionId, Open open) {
        if (!sessions.remove(sessionId, open)) {
            return;
        }
        detach(sessionId, open.accountId);
        if (sendError(sessionId, Code.TOKEN_EXPIRED)) {
            LOG.info("Session STOMP {} fermée : jeton expiré.", sessionId);
        } else {
            LOG.warn("Session STOMP {} : fermeture à l'expiration du jeton impossible.", sessionId);
        }
    }

    private void detach(String sessionId, UUID accountId) {
        byAccount.computeIfPresent(accountId, (id, ids) -> {
            ids.remove(sessionId);
            return ids.isEmpty() ? null : ids;
        });
    }

    /** Envoie la trame {@code ERROR} ; faux si le canal la refuse. Le journal ne porte que le type de l'échec. */
    private boolean sendError(String sessionId, Code code) {
        StompHeaderAccessor error = StompHeaderAccessor.create(StompCommand.ERROR);
        error.setMessage(code.name());
        error.setSessionId(sessionId);
        error.setLeaveMutable(true);
        try {
            boolean sent = clientOutbound.send(MessageBuilder.createMessage(EMPTY, error.getMessageHeaders()));
            // Le canal peut refuser la trame sans lever d'exception : même traitement qu'un échec.
            return sent;
        } catch (RuntimeException e) {
            LOG.debug("Envoi de la trame ERROR à la session {} en échec ({}).", sessionId, e.getClass().getSimpleName());
            return false;
        }
    }

    /** Nombre de fermetures programmées en attente (une par session ouverte), pour les tests. */
    int pendingExpiries() {
        return sessions.size();
    }

    /** Nombre de comptes ayant une entrée dans le registre par compte, pour les tests (aucune entrée vide). */
    int accountsTracked() {
        return byAccount.size();
    }

    /** Nombre de sessions enregistrées pour ce compte, pour les tests. */
    int sessionsOf(UUID accountId) {
        return (int) sessions.values().stream().filter(s -> s.accountId.equals(accountId)).count();
    }
}
