package sn.fidju.shared;

import org.springframework.lang.Nullable;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.web.socket.messaging.StompSubProtocolErrorHandler;

/**
 * Trame {@code ERROR} renvoyée au client quand le traitement de l'une de ses trames échoue
 * ({@code docs/api/websocket.md}, sections 1 et 4). Spring ferme ensuite la session.
 *
 * <p>L'en-tête {@code message} porte le code du refus ({@link RealtimeRefusal}) ; toute autre erreur reçoit le code
 * générique {@code INTERNAL_ERROR}, sans le message de l'exception, pour ne rien révéler de la trame reçue ni du
 * serveur. Le corps est vide. L'en-tête {@code receipt-id} reprend le {@code receipt} de la trame refusée, s'il y en a
 * un (STOMP 1.2).
 */
class RealtimeErrorHandler extends StompSubProtocolErrorHandler {

    /** Code d'une erreur qui n'est pas un refus prévu par le document (question ouverte : absent du contrat). */
    static final String INTERNAL_ERROR = "INTERNAL_ERROR";

    private static final byte[] EMPTY = new byte[0];

    @Override
    @Nullable
    public Message<byte[]> handleClientMessageProcessingError(@Nullable Message<byte[]> clientMessage, Throwable ex) {
        StompHeaderAccessor error = StompHeaderAccessor.create(StompCommand.ERROR);
        error.setMessage(codeOf(ex));
        if (clientMessage != null) {
            StompHeaderAccessor client = MessageHeaderAccessor.getAccessor(clientMessage, StompHeaderAccessor.class);
            if (client != null && client.getReceipt() != null) {
                error.setReceiptId(client.getReceipt());
            }
        }
        error.setLeaveMutable(true);
        return MessageBuilder.createMessage(EMPTY, error.getMessageHeaders());
    }

    /** Code du refus, cherché dans la chaîne des causes ; {@link #INTERNAL_ERROR} pour toute autre erreur. */
    static String codeOf(Throwable ex) {
        for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
            if (cause instanceof RealtimeRefusal refusal) {
                return refusal.code().name();
            }
        }
        return INTERNAL_ERROR;
    }
}
