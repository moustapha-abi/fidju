package sn.fidju.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.messaging.support.MessageHeaderAccessor;

/**
 * Trame {@code ERROR} d'un refus ({@code docs/api/websocket.md}, sections 1 et 4) et réglages des battements de cœur :
 * code du contrat dans l'en-tête {@code message}, rien de la trame reçue ni de l'exception, {@code receipt-id} repris.
 */
class RealtimeErrorHandlerTests {

    private final RealtimeErrorHandler handler = new RealtimeErrorHandler();

    @ParameterizedTest
    @EnumSource(RealtimeRefusal.Code.class)
    void aRefusalGivesItsCodeAndAnEmptyBody(RealtimeRefusal.Code code) {
        Message<byte[]> error = handler.handleClientMessageProcessingError(null, new RealtimeRefusal(code));

        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(error, StompHeaderAccessor.class);
        assertThat(accessor).isNotNull();
        assertThat(accessor.getCommand()).isEqualTo(StompCommand.ERROR);
        assertThat(accessor.getMessage()).isEqualTo(code.name());
        assertThat(error.getPayload()).isEmpty();
    }

    @Test
    void aRefusalWrappedByTheChannelKeepsItsCode() {
        Exception wrapped = new MessageDeliveryException(
                MessageBuilder.withPayload(new byte[0]).build(),
                "Échec d'envoi",
                new RealtimeRefusal(RealtimeRefusal.Code.TABLET_REVOKED));

        assertThat(RealtimeErrorHandler.codeOf(wrapped)).isEqualTo("TABLET_REVOKED");
    }

    @Test
    void anyOtherErrorRevealsNothing() {
        Message<byte[]> error = handler.handleClientMessageProcessingError(
                null, new IllegalStateException("détail interne Bearer secret"));

        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(error, StompHeaderAccessor.class);
        assertThat(accessor.getMessage()).isEqualTo(RealtimeErrorHandler.INTERNAL_ERROR);
        assertThat(error.getPayload()).isEmpty();
    }

    /**
     * Refus de Spring avant le canal entrant ({@code StompSubProtocolHandler}) : trame sans identifiant de session et
     * {@link IllegalStateException}, dont le texte n'est jamais repris.
     */
    @ParameterizedTest
    @EnumSource(value = StompCommand.class, names = {"SUBSCRIBE", "SEND", "UNSUBSCRIBE", "DISCONNECT"})
    void aFrameRefusedBySpringBeforeAnyConnectIsUnauthenticated(StompCommand command) {
        Message<byte[]> error = handler.handleClientMessageProcessingError(
                clientFrame(command, null), new IllegalStateException("Unknown session: s-1"));

        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(error, StompHeaderAccessor.class);
        assertThat(accessor.getMessage()).isEqualTo("UNAUTHENTICATED");
        assertThat(error.getPayload()).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(value = StompCommand.class, names = {"CONNECT", "STOMP"})
    void aSecondConnectRefusedBySpringIsForbidden(StompCommand command) {
        Message<byte[]> error = handler.handleClientMessageProcessingError(
                clientFrame(command, null), new IllegalStateException("Session already exists"));

        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(error, StompHeaderAccessor.class);
        assertThat(accessor.getMessage()).isEqualTo("FORBIDDEN");
    }

    @Test
    void anErrorOnAFrameAlreadyHandedToTheChannelRevealsNothing() {
        assertThat(RealtimeErrorHandler.codeOf(
                        clientFrame(StompCommand.SUBSCRIBE, "s-1"), new IllegalStateException("détail interne")))
                .isEqualTo(RealtimeErrorHandler.INTERNAL_ERROR);
        assertThat(RealtimeErrorHandler.codeOf(
                        clientFrame(StompCommand.SUBSCRIBE, null), new IllegalArgumentException("détail interne")))
                .isEqualTo(RealtimeErrorHandler.INTERNAL_ERROR);
    }

    @Test
    void aRefusalOnAFrameWithoutSessionKeepsItsCode() {
        assertThat(RealtimeErrorHandler.codeOf(
                        clientFrame(StompCommand.CONNECT, null),
                        new RealtimeRefusal(RealtimeRefusal.Code.ACCOUNT_DISABLED)))
                .isEqualTo("ACCOUNT_DISABLED");
    }

    private static Message<byte[]> clientFrame(StompCommand command, String sessionId) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(command);
        if (sessionId != null) {
            accessor.setSessionId(sessionId);
        }
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    @Test
    void theReceiptOfTheRefusedFrameIsAcknowledged() {
        StompHeaderAccessor subscribe = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        subscribe.setReceipt("r-1");
        subscribe.setLeaveMutable(true);
        Message<byte[]> clientMessage = MessageBuilder.createMessage(new byte[0], subscribe.getMessageHeaders());

        Message<byte[]> error = handler.handleClientMessageProcessingError(
                clientMessage, new RealtimeRefusal(RealtimeRefusal.Code.FORBIDDEN));

        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(error, StompHeaderAccessor.class);
        assertThat(accessor.getReceiptId()).isEqualTo("r-1");
    }

    @Test
    void theRefusalMessageIsTheCodeOnly() {
        assertThat(new RealtimeRefusal(RealtimeRefusal.Code.UNAUTHENTICATED))
                .hasMessage("UNAUTHENTICATED")
                .hasNoCause();
    }

    @Test
    void heartbeatsAreRequiredInBothDirections() {
        assertThat(new RealtimeProperties.Heartbeat(Duration.ofSeconds(10), Duration.ofSeconds(20)).toMillis())
                .containsExactly(10_000L, 20_000L);
        assertThatThrownBy(() -> new RealtimeProperties.Heartbeat(Duration.ZERO, Duration.ofSeconds(10)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("fidju.realtime.heartbeat.outgoing");
        assertThatThrownBy(() -> new RealtimeProperties.Heartbeat(Duration.ofSeconds(10), null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("fidju.realtime.heartbeat.incoming");
    }
}
