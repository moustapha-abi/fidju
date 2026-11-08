package sn.fidju.shared;

import java.util.Objects;
import org.springframework.messaging.MessagingException;

/**
 * Refus d'une trame STOMP reçue d'un client ({@code docs/api/websocket.md}, sections 1 et 4) : le serveur répond par une
 * trame {@code ERROR} dont l'en-tête {@code message} porte le code, puis ferme la session.
 *
 * <p>Le message de l'exception est le seul code : il ne recopie rien de la trame reçue (jeton, destination), et
 * l'exception ne porte ni cause ni trame, pour qu'aucun journal ne les écrive.
 */
public final class RealtimeRefusal extends MessagingException {

    private static final long serialVersionUID = 1L;

    /** Codes de refus du document, repris de l'énumération {@code ErrorCode} du contrat, plus {@code TOKEN_EXPIRED}. */
    public enum Code {
        /** Jeton absent ou invalide. */
        UNAUTHENTICATED,
        /** Compte désactivé. */
        ACCOUNT_DISABLED,
        /** Jeton expiré en cours de session (section 1, « Expiration en cours de session »). */
        TOKEN_EXPIRED,
        /** Rôle non admis, trame {@code SEND}, ou abonnement refusé. */
        FORBIDDEN,
        /** Jeton {@code DRIVER} qui n'identifie aucune tablette de la flotte. */
        TABLET_IDENTITY_REQUIRED,
        /** Jeton {@code DRIVER} émis par le client d'une tablette révoquée. */
        TABLET_REVOKED
    }

    private final Code code;

    public RealtimeRefusal(Code code) {
        super(Objects.requireNonNull(code, "code").name());
        this.code = code;
    }

    public Code code() {
        return code;
    }
}
