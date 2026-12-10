package sn.fidju.account.security;

import java.util.Objects;
import java.util.UUID;
import sn.fidju.shared.RealtimeRefusal.Code;

/**
 * Fermeture côté serveur des sessions STOMP {@code /ws} d'un compte ({@code docs/api/websocket.md}, section 1,
 * « Compte désactivé en cours de session » et « Rôles modifiés en cours de session »). Interne au module Comptes :
 * le sous-paquet {@code security} n'est pas exposé aux autres modules.
 *
 * <p>Chaque session ouverte du compte reçoit une trame {@code ERROR} dont l'en-tête {@code message} porte le code de la
 * fermeture ; Spring ferme la session après l'envoi, et l'expiration programmée du jeton de la session est annulée. La
 * fermeture est un meilleur effort : un échec d'envoi sur une session n'empêche pas la fermeture des autres.
 */
public interface AccountSessions {

    /** Cause d'une fermeture : code envoyé au client et motif fixe du journal (jamais le jeton ni ses revendications). */
    enum Closure {
        /** Compte désactivé ({@code deactivateUser}). */
        ACCOUNT_DISABLED(Code.ACCOUNT_DISABLED, "compte désactivé"),
        /** Rôles du compte modifiés ({@code updateUser}) : le client renouvelle son jeton (section 5, étape 3). */
        ROLES_CHANGED(Code.TOKEN_EXPIRED, "rôles modifiés"),
        /** Tablette révoquée ({@code revokeTablet}, ADR 0040, point 9) : ses jetons sont refusés dès lors. */
        TABLET_REVOKED(Code.TABLET_REVOKED, "tablette révoquée"),
        /**
         * Association de la tablette à un véhicule modifiée ({@code assignTablet}, {@code unassignTablet}) : le véhicule
         * d'une session est fixé au {@code CONNECT} ; le client renouvelle son jeton et se reconnecte (section 5,
         * étape 3) avec le véhicule courant.
         */
        TABLET_REASSOCIATED(Code.TOKEN_EXPIRED, "association de la tablette modifiée");

        private final Code code;
        private final String reason;

        Closure(Code code, String reason) {
            this.code = Objects.requireNonNull(code);
            this.reason = Objects.requireNonNull(reason);
        }

        public Code code() {
            return code;
        }

        public String reason() {
            return reason;
        }
    }

    /**
     * Ferme toutes les sessions ouvertes du compte {@code accountId} ({@code sub} des jetons). Sans effet si le compte
     * n'a aucune session ouverte. Ne lève jamais d'exception.
     */
    void close(UUID accountId, Closure closure);

    /**
     * Ferme toutes les sessions ouvertes avec un jeton du client de la tablette {@code tabletId} (la tablette résolue
     * au {@code CONNECT}). Sans effet si la tablette n'a aucune session ouverte. Ne lève jamais d'exception.
     */
    void closeTablet(UUID tabletId, Closure closure);
}
