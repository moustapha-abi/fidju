package sn.fidju.shared;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Composant technique partagé du temps réel ({@code docs/conception/evenements-modules.md}, règle 8) : chaque module
 * publie lui-même les messages STOMP de ses destinations, à partir de son propre état, par ce composant qui pose
 * l'enveloppe ({@link RealtimeMessage} : {@code type}, {@code messageId}, {@code sentAt}).
 *
 * <p><strong>Après validation de la transaction</strong> : le contenu est figé par l'appelant dans sa transaction (état
 * de la ressource à cet instant), puis envoyé au courtier seulement si la transaction est validée, dans l'ordre des
 * appels ; rien n'est envoyé si elle est annulée. Ce n'est pas un événement entre modules : rien n'entre au registre de
 * publications (règle 5), et le courtier en mémoire ne conserve aucun message (section 5 de {@code websocket.md}).
 *
 * <p>Un échec d'envoi ne remonte jamais à l'appelant (la transaction est déjà validée) : il est journalisé avec le
 * type, la destination et la classe de l'erreur, jamais le contenu.
 */
@Component
public class RealtimePublisher {

    private static final Logger LOG = LoggerFactory.getLogger(RealtimePublisher.class);

    private final SimpMessagingTemplate messaging;
    private final IdGenerator ids;
    private final Clock clock;

    RealtimePublisher(SimpMessagingTemplate messaging, IdGenerator ids, Clock clock) {
        this.messaging = messaging;
        this.ids = ids;
        this.clock = clock;
    }

    /**
     * Publie {@code data} sous le type {@code type} sur {@code destination}, après validation de la transaction en
     * cours, ou aussitôt hors transaction. {@code messageId} et {@code sentAt} sont fixés à l'envoi.
     */
    public void publishAfterCommit(String destination, String type, Object data) {
        Objects.requireNonNull(destination, "destination");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(data, "data");
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            send(destination, type, data);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                send(destination, type, data);
            }
        });
    }

    private void send(String destination, String type, Object data) {
        RealtimeMessage message =
                new RealtimeMessage(type, ids.newId(), clock.instant().truncatedTo(ChronoUnit.MILLIS), data);
        try {
            messaging.convertAndSend(destination, message);
        } catch (RuntimeException e) {
            LOG.warn("Message {} {} non publié sur {} : {}.", type, message.messageId(), destination,
                    e.getClass().getSimpleName());
        }
    }
}
