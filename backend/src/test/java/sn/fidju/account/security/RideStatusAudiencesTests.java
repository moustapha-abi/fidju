package sn.fidju.account.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;
import sn.fidju.shared.RealtimeAudience;

/**
 * Filtrage par catégorie du canal sortant ({@code docs/api/websocket.md}, section 3.4, « Filtrage de la destination
 * partagée »), sans serveur : seule la vue de la catégorie de l'abonnement est remise ; un message sans catégorie, d'une
 * autre catégorie ou vers un abonnement inconnu n'est pas remis ; les autres destinations ne sont pas touchées.
 */
class RideStatusAudiencesTests {

    private static final String DESTINATION = "/topic/rides/" + UUID.randomUUID() + "/status";
    private static final MessageChannel CHANNEL = mock(MessageChannel.class);

    private final RideStatusAudiences audiences = new RideStatusAudiences();
    private final ChannelInterceptor outbound = audiences.outbound();

    @Test
    void aSubscriptionReceivesOnlyTheViewOfItsCategory() {
        audiences.register("passager", "0", RealtimeAudience.PASSENGER);
        audiences.register("support", "0", RealtimeAudience.BACK_OFFICE);

        assertThat(outbound.preSend(message("passager", "0", DESTINATION, "PASSENGER"), CHANNEL)).isNotNull();
        assertThat(outbound.preSend(message("passager", "0", DESTINATION, "BACK_OFFICE"), CHANNEL)).isNull();
        assertThat(outbound.preSend(message("support", "0", DESTINATION, "BACK_OFFICE"), CHANNEL)).isNotNull();
        assertThat(outbound.preSend(message("support", "0", DESTINATION, "PASSENGER"), CHANNEL)).isNull();
    }

    /** Les trois catégories sont étanches : la vue du chauffeur n'atteint que le chauffeur, et lui que sa vue. */
    @Test
    void theDriverViewIsDeliveredToTheDriverSubscriptionOnly() {
        audiences.register("chauffeur", "0", RealtimeAudience.DRIVER);
        audiences.register("passager", "0", RealtimeAudience.PASSENGER);
        audiences.register("support", "0", RealtimeAudience.BACK_OFFICE);

        assertThat(outbound.preSend(message("chauffeur", "0", DESTINATION, "DRIVER"), CHANNEL)).isNotNull();
        assertThat(outbound.preSend(message("chauffeur", "0", DESTINATION, "PASSENGER"), CHANNEL)).isNull();
        assertThat(outbound.preSend(message("chauffeur", "0", DESTINATION, "BACK_OFFICE"), CHANNEL)).isNull();
        assertThat(outbound.preSend(message("passager", "0", DESTINATION, "DRIVER"), CHANNEL)).isNull();
        assertThat(outbound.preSend(message("support", "0", DESTINATION, "DRIVER"), CHANNEL)).isNull();
        // Sans catégorie, rien n'est remis au chauffeur non plus.
        assertThat(outbound.preSend(message("chauffeur", "0", DESTINATION, null), CHANNEL)).isNull();
    }

    /** « Un message que le serveur ne sait pas rattacher à la catégorie de la session n'est pas remis. » */
    @Test
    void aMessageWithoutCategoryIsNeverDelivered() {
        audiences.register("support", "0", RealtimeAudience.BACK_OFFICE);

        assertThat(outbound.preSend(message("support", "0", DESTINATION, null), CHANNEL)).isNull();
    }

    @Test
    void aMessageForAnUnknownSubscriptionIsNeverDelivered() {
        audiences.register("support", "0", RealtimeAudience.BACK_OFFICE);

        assertThat(outbound.preSend(message("support", "1", DESTINATION, "BACK_OFFICE"), CHANNEL)).isNull();
        assertThat(outbound.preSend(message("inconnue", "0", DESTINATION, "BACK_OFFICE"), CHANNEL)).isNull();
    }

    /** La catégorie est celle de l'abonnement : deux abonnements d'une même session, deux catégories possibles. */
    @Test
    void theCategoryIsKeptPerSubscription() {
        audiences.register("mixte", "0", RealtimeAudience.PASSENGER);
        audiences.register("mixte", "1", RealtimeAudience.BACK_OFFICE);

        assertThat(outbound.preSend(message("mixte", "0", DESTINATION, "PASSENGER"), CHANNEL)).isNotNull();
        assertThat(outbound.preSend(message("mixte", "0", DESTINATION, "BACK_OFFICE"), CHANNEL)).isNull();
        assertThat(outbound.preSend(message("mixte", "1", DESTINATION, "BACK_OFFICE"), CHANNEL)).isNotNull();
    }

    @Test
    void otherDestinationsAndOtherFramesAreLeftAlone() {
        assertThat(outbound.preSend(message("support", "0", "/topic/fleet/rides", null), CHANNEL)).isNotNull();
        assertThat(outbound.preSend(message("support", "0", "/topic/rides/" + UUID.randomUUID() + "/driver-position", null), CHANNEL))
                .isNotNull();

        StompHeaderAccessor error = StompHeaderAccessor.create(StompCommand.ERROR);
        error.setSessionId("support");
        error.setLeaveMutable(true);
        assertThat(outbound.preSend(MessageBuilder.createMessage(new byte[0], error.getMessageHeaders()), CHANNEL))
                .isNotNull();
    }

    @Test
    void unregisterAndForgetStopTheDelivery() {
        audiences.register("a", "0", RealtimeAudience.PASSENGER);
        audiences.register("a", "1", RealtimeAudience.PASSENGER);

        audiences.unregister("a", "0");
        assertThat(outbound.preSend(message("a", "0", DESTINATION, "PASSENGER"), CHANNEL)).isNull();
        assertThat(outbound.preSend(message("a", "1", DESTINATION, "PASSENGER"), CHANNEL)).isNotNull();

        audiences.forget("a");
        assertThat(outbound.preSend(message("a", "1", DESTINATION, "PASSENGER"), CHANNEL)).isNull();
        assertThat(audiences.sessionsTracked()).isZero();
        // Sans effet sur ce qui n'existe pas.
        audiences.unregister("a", "9");
        audiences.unregister(null, null);
        audiences.forget(null);
    }

    /** Même identifiant d'abonnement enregistré deux fois, puis retiré : plus rien n'est remis à cet abonnement. */
    @Test
    void aSubscriptionRegisteredTwiceThenUnregisteredReceivesNothing() {
        audiences.register("a", "0", RealtimeAudience.PASSENGER);
        audiences.register("a", "0", RealtimeAudience.PASSENGER);
        assertThat(outbound.preSend(message("a", "0", DESTINATION, "PASSENGER"), CHANNEL)).isNotNull();

        audiences.unregister("a", "0");

        assertThat(outbound.preSend(message("a", "0", DESTINATION, "PASSENGER"), CHANNEL)).isNull();
        assertThat(outbound.preSend(message("a", "0", DESTINATION, "BACK_OFFICE"), CHANNEL)).isNull();
        assertThat(audiences.sessionsTracked()).isZero();
    }

    /** Fermeture quelle qu'en soit la cause (perte de connexion comprise) : l'entrée de la session disparaît. */
    @Test
    void aClosedSessionIsForgotten() {
        audiences.register("a", "0", RealtimeAudience.PASSENGER);

        audiences.onDisconnect(new SessionDisconnectEvent(
                this,
                MessageBuilder.createMessage(new byte[0], disconnectHeaders("a")),
                "a",
                CloseStatus.GOING_AWAY));

        assertThat(audiences.sessionsTracked()).isZero();
    }

    // ------------------------------------------------ file personnelle des propositions (par véhicule)

    private static final String OFFERS = "/user/queue/dispatch/offers";
    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-0000000007e1");
    private static final UUID OTHER_VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-0000000007e2");

    /** Deux sessions du même chauffeur : seule celle du véhicule de la proposition la reçoit. */
    @Test
    void anOfferIsDeliveredOnlyToTheSessionOfTheOfferedVehicle() {
        audiences.registerVehicle("tablette-1", VEHICLE);
        audiences.registerVehicle("tablette-2", OTHER_VEHICLE);

        assertThat(outbound.preSend(offer("tablette-1", OFFERS, VEHICLE), CHANNEL)).isNotNull();
        assertThat(outbound.preSend(offer("tablette-2", OFFERS, VEHICLE), CHANNEL)).isNull();
        assertThat(outbound.preSend(offer("tablette-2", OFFERS, OTHER_VEHICLE), CHANNEL)).isNotNull();
        assertThat(outbound.preSend(offer("tablette-1", OFFERS, OTHER_VEHICLE), CHANNEL)).isNull();
    }

    /** La destination résolue par session (forme vue par le courtier) est filtrée de la même façon. */
    @Test
    void theSessionResolvedFormOfTheQueueIsFilteredToo() {
        audiences.registerVehicle("tablette-1", VEHICLE);
        String resolved = "/queue/dispatch/offers-usertablette-1";

        assertThat(outbound.preSend(offer("tablette-1", resolved, VEHICLE), CHANNEL)).isNotNull();
        assertThat(outbound.preSend(offer("tablette-1", resolved, OTHER_VEHICLE), CHANNEL)).isNull();
        assertThat(outbound.preSend(offer("tablette-1", resolved, null), CHANNEL)).isNull();
    }

    /** Refus par défaut : session sans véhicule connu (tablette libre, session inconnue) ou message sans véhicule. */
    @Test
    void anOfferIsNeverDeliveredWithoutAKnownVehicleOnBothSides() {
        audiences.registerVehicle("libre", null);
        audiences.registerVehicle("tablette-1", VEHICLE);

        assertThat(outbound.preSend(offer("libre", OFFERS, VEHICLE), CHANNEL)).isNull();
        assertThat(outbound.preSend(offer("inconnue", OFFERS, VEHICLE), CHANNEL)).isNull();
        assertThat(outbound.preSend(offer("tablette-1", OFFERS, null), CHANNEL)).isNull();
        assertThat(audiences.vehiclesTracked()).isEqualTo(1);
    }

    /** L'en-tête du véhicule est un en-tête de message : jamais un en-tête natif, donc jamais écrit dans la trame. */
    @Test
    void theVehicleHeaderIsNeverANativeStompHeader() {
        audiences.registerVehicle("tablette-1", VEHICLE);

        Message<?> delivered = outbound.preSend(offer("tablette-1", OFFERS, VEHICLE), CHANNEL);

        assertThat(delivered).isNotNull();
        StompHeaderAccessor frame = StompHeaderAccessor.wrap(delivered);
        assertThat(frame.toNativeHeaderMap()).doesNotContainKey(RealtimeAudience.VEHICLE_HEADER);
    }

    @Test
    void forgettingASessionStopsItsOffers() {
        audiences.registerVehicle("tablette-1", VEHICLE);

        audiences.forget("tablette-1");

        assertThat(outbound.preSend(offer("tablette-1", OFFERS, VEHICLE), CHANNEL)).isNull();
        assertThat(audiences.vehiclesTracked()).isZero();
    }

    private static Message<byte[]> offer(String sessionId, String destination, UUID vehicle) {
        SimpMessageHeaderAccessor accessor = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
        accessor.setSessionId(sessionId);
        accessor.setSubscriptionId("0");
        accessor.setDestination(destination);
        if (vehicle != null) {
            accessor.setHeader(RealtimeAudience.VEHICLE_HEADER, vehicle.toString());
        }
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private static org.springframework.messaging.MessageHeaders disconnectHeaders(String sessionId) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.DISCONNECT);
        accessor.setSessionId(sessionId);
        accessor.setLeaveMutable(true);
        return accessor.getMessageHeaders();
    }

    private static Message<byte[]> message(String sessionId, String subscriptionId, String destination, String audience) {
        SimpMessageHeaderAccessor accessor = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
        accessor.setSessionId(sessionId);
        accessor.setSubscriptionId(subscriptionId);
        accessor.setDestination(destination);
        if (audience != null) {
            accessor.setHeader(RealtimeAudience.HEADER, audience);
        }
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }
}
