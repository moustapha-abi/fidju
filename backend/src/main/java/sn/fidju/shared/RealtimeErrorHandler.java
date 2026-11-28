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
 *
 * <p>Deux refus sont prononcés par Spring lui-même, avant le canal entrant et donc avant le contrôle d'accès du module
 * Comptes ({@code StompSubProtocolHandler.handleMessageFromClient}, Spring Framework 6.2) : une trame autre que
 * {@code CONNECT} sur une session sans {@code CONNECT} admis ({@code Assert.state(..., "Unknown session")}) et un
 * second {@code CONNECT} sur une session ouverte ({@code Assert.state(..., "Session already exists")}). Dans les deux
 * cas, Spring lève une {@link IllegalStateException} avant de poser l'identifiant de session sur la trame : c'est à ce
 * signe, et non au texte de l'exception, que ces refus sont reconnus ; ils reçoivent le code du document
 * ({@code UNAUTHENTICATED}, {@code FORBIDDEN}), comme s'ils venaient du contrôle d'accès.
 */
class RealtimeErrorHandler extends StompSubProtocolErrorHandler {

    /** Code d'une erreur qui n'est pas un refus prévu par le document (question ouverte : absent du contrat). */
    static final String INTERNAL_ERROR = "INTERNAL_ERROR";

    private static final byte[] EMPTY = new byte[0];

    @Override
    @Nullable
    public Message<byte[]> handleClientMessageProcessingError(@Nullable Message<byte[]> clientMessage, Throwable ex) {
        StompHeaderAccessor error = StompHeaderAccessor.create(StompCommand.ERROR);
        error.setMessage(codeOf(clientMessage, ex));
        if (clientMessage != null) {
            StompHeaderAccessor client = MessageHeaderAccessor.getAccessor(clientMessage, StompHeaderAccessor.class);
            if (client != null && client.getReceipt() != null) {
                error.setReceiptId(client.getReceipt());
            }
        }
        error.setLeaveMutable(true);
        return MessageBuilder.createMessage(EMPTY, error.getMessageHeaders());
    }

    /**
     * Code de la trame {@code ERROR} : celui du refus du contrôle d'accès s'il y en a un, sinon celui d'un refus de
     * Spring avant le canal entrant (voir la description de la classe), sinon {@link #INTERNAL_ERROR}.
     */
    static String codeOf(@Nullable Message<byte[]> clientMessage, Throwable ex) {
        String code = codeOf(ex);
        if (!INTERNAL_ERROR.equals(code) || clientMessage == null || !(ex instanceof IllegalStateException)) {
            return code;
        }
        StompHeaderAccessor client = MessageHeaderAccessor.getAccessor(clientMessage, StompHeaderAccessor.class);
        if (client == null || client.getSessionId() != null) {
            // Trame déjà remise au canal entrant : l'erreur ne vient pas des contrôles de session de Spring.
            return code;
        }
        StompCommand command = client.getCommand();
        if (command == StompCommand.CONNECT || command == StompCommand.STOMP) {
            // Second CONNECT sur une session ouverte : aucun renouvellement de jeton (section 1).
            return RealtimeRefusal.Code.FORBIDDEN.name();
        }
        // Trame reçue sur une session sans CONNECT admis.
        return RealtimeRefusal.Code.UNAUTHENTICATED.name();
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
