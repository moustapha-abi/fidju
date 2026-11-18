package sn.fidju.account.security;

import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import sn.fidju.fleet.TabletRevoked;

/**
 * Ferme les sessions STOMP d'une tablette révoquée ({@code docs/api/websocket.md}, section 1, « Tablette révoquée en
 * cours de session »), sans attendre l'expiration du jeton. L'écoute a lieu après la validation de la transaction de
 * {@code revokeTablet} : c'est cette validation qui fait refuser les jetons de la tablette ; sur un refus ou une
 * erreur, l'événement n'est pas livré et aucune session n'est fermée.
 */
@Component
final class TabletRevocationClosure {

    private final AccountSessions sessions;

    TabletRevocationClosure(AccountSessions sessions) {
        this.sessions = sessions;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void onTabletRevoked(TabletRevoked event) {
        sessions.closeTablet(event.tabletId(), AccountSessions.Closure.TABLET_REVOKED);
    }
}
