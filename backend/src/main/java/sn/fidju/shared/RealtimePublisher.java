package sn.fidju.shared;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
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

    /**
     * Publie le même message ({@code type}, {@code messageId}, {@code sentAt} et {@code data} identiques) sur chacune
     * des {@code destinations}, après validation de la transaction en cours, ou aussitôt hors transaction : un client
     * abonné à plusieurs de ces destinations reconnaît le doublon à son {@code messageId} ({@code websocket.md},
     * section 2). Un échec d'envoi sur une destination n'empêche pas l'envoi sur les autres.
     */
    public void publishAfterCommit(List<String> destinations, String type, Object data) {
        Objects.requireNonNull(destinations, "destinations");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(data, "data");
        List<String> targets = List.copyOf(destinations);
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            send(targets, type, data);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                send(targets, type, data);
            }
        });
    }

    /**
     * Publie {@code data} sous le type {@code type} sur la destination personnelle {@code destination} (par exemple
     * {@code /queue/dispatch/offers}, que le client reçoit en s'abonnant à {@code /user/queue/dispatch/offers}) de
     * l'utilisateur {@code userName}, le nom du principal de sa session (identifiant du compte, sujet du jeton). Après
     * validation de la transaction en cours, ou aussitôt hors transaction ; rien n'est envoyé si elle est annulée. Les
     * sessions des autres utilisateurs ne reçoivent rien.
     */
    public void publishToUserAfterCommit(String userName, String destination, String type, Object data) {
        publishToUserAfterCommit(userName, destination, type, data, null);
    }

    /**
     * Comme {@link #publishToUserAfterCommit(String, String, String, Object)}, restreint aux sessions de l'utilisateur
     * dont la tablette est associée au véhicule {@code vehicleId} : le message porte l'en-tête interne
     * {@link RealtimeAudience#VEHICLE_HEADER}, que le contrôle d'accès STOMP lit au canal sortant (refus par défaut :
     * une session sans véhicule connu ne reçoit rien). Sans {@code vehicleId} ({@code null}), aucune restriction.
     */
    public void publishToUserAfterCommit(
            String userName, String destination, String type, Object data, UUID vehicleId) {
        Objects.requireNonNull(userName, "userName");
        Objects.requireNonNull(destination, "destination");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(data, "data");
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            sendToUser(userName, destination, type, data, vehicleId);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                sendToUser(userName, destination, type, data, vehicleId);
            }
        });
    }

    /**
     * Une vue d'un même message pour une catégorie d'abonnés : {@code data} part sur chacune des {@code destinations},
     * avec l'en-tête interne {@link RealtimeAudience#HEADER} à la valeur de {@code audience}.
     */
    public record Delivery(RealtimeAudience audience, List<String> destinations, Object data) {

        public Delivery {
            Objects.requireNonNull(audience, "audience");
            Objects.requireNonNull(data, "data");
            destinations = List.copyOf(destinations);
        }

        /** Ni destination ni contenu : la catégorie seulement. */
        @Override
        public String toString() {
            return "Delivery[audience=" + audience + "]";
        }
    }

    /**
     * Publie un message dont le contenu dépend de la catégorie d'abonnés ({@code websocket.md}, section 3.4) : une vue
     * par {@link Delivery}, mais un seul message au sens du contrat, donc le même {@code type}, le même
     * {@code messageId} et le même {@code sentAt} pour toutes les vues. Chaque vue porte l'en-tête interne
     * {@link RealtimeAudience#HEADER}, que le contrôle d'accès STOMP lit au canal sortant pour ne la remettre qu'aux
     * sessions de sa catégorie. Après validation de la transaction en cours, ou aussitôt hors transaction ; un échec
     * d'envoi sur une destination n'empêche pas les autres.
     */
    public void publishAfterCommit(String type, List<Delivery> deliveries) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(deliveries, "deliveries");
        List<Delivery> views = List.copyOf(deliveries);
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            sendViews(type, views);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                sendViews(type, views);
            }
        });
    }

    private void sendViews(String type, List<Delivery> deliveries) {
        UUID messageId = ids.newId();
        Instant sentAt = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        for (Delivery delivery : deliveries) {
            RealtimeMessage message = new RealtimeMessage(type, messageId, sentAt, delivery.data());
            for (String destination : delivery.destinations()) {
                try {
                    // Un accesseur d'en-têtes joint aux en-têtes passés : SimpMessagingTemplate transforme une Map
                    // simple en en-têtes NATIFS STOMP (écrits dans la trame envoyée au client, et invisibles pour
                    // message.getHeaders().get(...)). Ici l'en-tête est un en-tête de message (non natif) : le courtier
                    // le recopie (copyHeadersIfAbsent) dans le message de chaque abonné, et il n'est jamais écrit
                    // dans la trame. Un accesseur par envoi : il reste modifiable et est complété par le modèle.
                    SimpMessageHeaderAccessor accessor = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
                    accessor.setHeader(RealtimeAudience.HEADER, delivery.audience().name());
                    accessor.setLeaveMutable(true);
                    messaging.convertAndSend(destination, message, accessor.getMessageHeaders());
                } catch (RuntimeException e) {
                    // Pas de destination : elle contient l'identifiant de la course.
                    LOG.warn("Message {} {} non publié (vue {}) : {}.", type, messageId, delivery.audience(),
                            e.getClass().getSimpleName());
                }
            }
        }
    }

    private void sendToUser(String userName, String destination, String type, Object data, UUID vehicleId) {
        RealtimeMessage message =
                new RealtimeMessage(type, ids.newId(), clock.instant().truncatedTo(ChronoUnit.MILLIS), data);
        try {
            if (vehicleId == null) {
                messaging.convertAndSendToUser(userName, destination, message);
            } else {
                // En-tête de message (non natif), comme pour la catégorie d'abonnés : jamais écrit dans la trame.
                SimpMessageHeaderAccessor accessor = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
                accessor.setHeader(RealtimeAudience.VEHICLE_HEADER, vehicleId.toString());
                accessor.setLeaveMutable(true);
                messaging.convertAndSendToUser(userName, destination, message, accessor.getMessageHeaders());
            }
        } catch (RuntimeException e) {
            // Ni l'utilisateur ni la destination : ils identifient un chauffeur.
            LOG.warn("Message {} {} non publié à un utilisateur : {}.", type, message.messageId(),
                    e.getClass().getSimpleName());
        }
    }

    private void send(String destination, String type, Object data) {
        send(List.of(destination), type, data);
    }

    private void send(List<String> destinations, String type, Object data) {
        RealtimeMessage message =
                new RealtimeMessage(type, ids.newId(), clock.instant().truncatedTo(ChronoUnit.MILLIS), data);
        for (String destination : destinations) {
            try {
                messaging.convertAndSend(destination, message);
            } catch (RuntimeException e) {
                LOG.warn("Message {} {} non publié sur {} : {}.", type, message.messageId(), destination,
                        e.getClass().getSimpleName());
            }
        }
    }
}
