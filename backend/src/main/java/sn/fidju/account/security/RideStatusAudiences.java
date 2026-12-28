package sn.fidju.account.security;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;
import sn.fidju.shared.RealtimeAudience;

/**
 * Filtrage par catégorie de la destination partagée {@code /topic/rides/{rideId}/status}
 * ({@code docs/api/websocket.md}, section 3.4, « Filtrage de la destination partagée »).
 *
 * <p><strong>À l'abonnement</strong>, {@link StompAccessInterceptor} fixe la catégorie de l'abonnement
 * ({@link #register}) d'après le jeton et la course en base : passager de la course, chauffeur attribué, ou back-office. Elle est gardée
 * ici, par session et par identifiant d'abonnement, et non dans les attributs de la session STOMP : le message que le
 * courtier remet à un abonné ne porte pas ces attributs, que le canal sortant ne peut donc pas lire.
 *
 * <p><strong>À l'envoi</strong>, cet intercepteur du canal sortant ({@link #outbound}) compare la catégorie du message,
 * posée par le module qui publie dans l'en-tête interne {@link RealtimeAudience#HEADER}, à celle de l'abonnement :
 * seule la vue de la catégorie de l'abonné lui est remise. Un message sans catégorie, ou d'une autre catégorie, n'est
 * pas remis (point 3 du document : « un message que le serveur ne sait pas rattacher à la catégorie de la session n'est
 * pas remis »), comme un abonnement dont la catégorie est inconnue. L'en-tête est un en-tête de message Spring, pas un
 * en-tête STOMP natif : il n'est jamais écrit dans la trame envoyée au client. Les autres destinations ne sont pas
 * touchées.
 *
 * <p><strong>File personnelle des propositions</strong> ({@code /user/queue/dispatch/offers}, section 3.6) : même
 * mécanisme, par véhicule. Une proposition est adressée à un chauffeur, mais seulement à ses sessions dont la tablette
 * est associée au véhicule de la proposition (règle « Tablette appelante » du contrat, applicable à la connexion
 * STOMP). {@link #registerVehicle} garde, par session, le véhicule de la tablette appelante résolue au {@code CONNECT}
 * ; le module Attribution pose le véhicule destinataire dans l'en-tête interne
 * {@link RealtimeAudience#VEHICLE_HEADER} ; le canal sortant ne remet le message qu'à la session de ce véhicule. Refus
 * par défaut : un message sans véhicule, une session sans véhicule connu (tablette libre, session inconnue) ou d'un
 * autre véhicule n'est pas remis. L'en-tête est un en-tête de message Spring : il n'est jamais écrit dans la trame.
 *
 * <p>Une entrée disparaît au {@code UNSUBSCRIBE}, à la déconnexion et à toute fermeture de la session.
 */
@Component
final class RideStatusAudiences {

    /** Destination du statut d'une course : l'identifiant n'est pas contrôlé ici, l'abonnement l'a déjà été. */
    private static final Pattern RIDE_STATUS = Pattern.compile("/topic/rides/[^/]+/status");

    /**
     * File personnelle des propositions, telle que le canal sortant la voit : {@code /user/queue/dispatch/offers}, ou
     * sa forme résolue par session ({@code /queue/dispatch/offers-user<session>}).
     */
    private static final Pattern DISPATCH_OFFERS = Pattern.compile("(/user)?/queue/dispatch/offers(-user.*)?");

    /** En-tête de message qui garde la destination demandée par l'émetteur, avant résolution par session. */
    private static final String ORIGINAL_DESTINATION = "simpOrigDestination";

    /** Véhicule de la tablette de chaque session de chauffeur, posé au {@code CONNECT} ; absent si la tablette est libre. */
    private final Map<String, UUID> vehicles = new ConcurrentHashMap<>();

    /** Catégorie de chaque abonnement, par session puis par identifiant d'abonnement. */
    private final Map<String, Map<String, RealtimeAudience>> subscriptions = new ConcurrentHashMap<>();

    /** Fixe la catégorie de l'abonnement {@code subscriptionId} de la session {@code sessionId}. */
    void register(String sessionId, String subscriptionId, RealtimeAudience audience) {
        subscriptions.computeIfAbsent(sessionId, id -> new ConcurrentHashMap<>()).put(subscriptionId, audience);
    }

    /**
     * Fixe le véhicule de la tablette appelante de la session {@code sessionId}, résolue au {@code CONNECT} ; sans
     * effet si la session ou le véhicule est inconnu (la session ne recevra alors aucune proposition).
     */
    void registerVehicle(String sessionId, UUID vehicleId) {
        if (sessionId != null && vehicleId != null) {
            vehicles.put(sessionId, vehicleId);
        }
    }

    /** Retire l'abonnement (un {@code UNSUBSCRIBE} d'un abonnement inconnu est sans effet). */
    void unregister(String sessionId, String subscriptionId) {
        if (sessionId == null || subscriptionId == null) {
            return;
        }
        subscriptions.computeIfPresent(sessionId, (id, byId) -> {
            byId.remove(subscriptionId);
            return byId.isEmpty() ? null : byId;
        });
    }

    /** Retire tous les abonnements de la session. */
    void forget(String sessionId) {
        if (sessionId != null) {
            subscriptions.remove(sessionId);
            vehicles.remove(sessionId);
        }
    }

    /** Fermeture de la session, quelle qu'en soit la cause (déconnexion, perte de connexion, expiration du jeton). */
    @EventListener
    void onDisconnect(SessionDisconnectEvent event) {
        forget(event.getSessionId());
    }

    /** Nombre de sessions dont le véhicule est suivi, pour les tests. */
    int vehiclesTracked() {
        return vehicles.size();
    }

    /** Nombre de sessions qui ont au moins un abonnement suivi, pour les tests. */
    int sessionsTracked() {
        return subscriptions.size();
    }

    /** Intercepteur du canal sortant des clients. */
    ChannelInterceptor outbound() {
        return new ChannelInterceptor() {
            @Override
            public Message<?> preSend(Message<?> message, MessageChannel channel) {
                return deliverable(message) ? message : null;
            }
        };
    }

    private static boolean isDispatchOffers(Object destination) {
        return destination instanceof String text && DISPATCH_OFFERS.matcher(text).matches();
    }

    /** Vrai si le véhicule du message est celui de la tablette de la session qu'il vise (refus par défaut). */
    private boolean deliverableToVehicle(Message<?> message) {
        Object tag = message.getHeaders().get(RealtimeAudience.VEHICLE_HEADER);
        String sessionId = SimpMessageHeaderAccessor.getSessionId(message.getHeaders());
        if (tag == null || sessionId == null) {
            return false;
        }
        UUID sessionVehicle = vehicles.get(sessionId);
        return sessionVehicle != null && sessionVehicle.toString().equals(tag.toString());
    }

    /** Vrai si le message peut être remis à l'abonnement qu'il vise. */
    private boolean deliverable(Message<?> message) {
        if (SimpMessageHeaderAccessor.getMessageType(message.getHeaders()) != SimpMessageType.MESSAGE) {
            return true;
        }
        String destination = SimpMessageHeaderAccessor.getDestination(message.getHeaders());
        if (isDispatchOffers(destination) || isDispatchOffers(message.getHeaders().get(ORIGINAL_DESTINATION))) {
            return deliverableToVehicle(message);
        }
        if (destination == null || !RIDE_STATUS.matcher(destination).matches()) {
            return true;
        }
        Object tag = message.getHeaders().get(RealtimeAudience.HEADER);
        String sessionId = SimpMessageHeaderAccessor.getSessionId(message.getHeaders());
        String subscriptionId = SimpMessageHeaderAccessor.getSubscriptionId(message.getHeaders());
        if (tag == null || sessionId == null || subscriptionId == null) {
            return false;
        }
        Map<String, RealtimeAudience> byId = subscriptions.get(sessionId);
        RealtimeAudience subscribed = byId == null ? null : byId.get(subscriptionId);
        return subscribed != null && subscribed.name().equals(tag.toString());
    }
}
