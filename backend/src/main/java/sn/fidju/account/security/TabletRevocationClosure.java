package sn.fidju.account.security;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import sn.fidju.fleet.TabletRevoked;

/**
 * Ferme les sessions STOMP d'une tablette révoquée ({@code docs/api/websocket.md}, section 1, « Tablette révoquée en
 * cours de session »), sans attendre l'expiration du jeton. Écoute {@link TabletRevoked} en
 * {@code @ApplicationModuleListener}, comme les autres écouteurs du dépôt (règle 5 de
 * {@code docs/conception/evenements-modules.md}) : livraison après la validation de la transaction de
 * {@code revokeTablet}, dans sa propre transaction, enregistrée au registre de publications puis marquée terminée ;
 * sur un refus ou une erreur, l'événement n'est pas livré et aucune session n'est fermée. La classe n'est pas
 * {@code final} : Spring Modulith l'enveloppe d'un mandataire.
 */
@Component
class TabletRevocationClosure {

    private final AccountSessions sessions;

    TabletRevocationClosure(AccountSessions sessions) {
        this.sessions = sessions;
    }

    @ApplicationModuleListener
    public void onTabletRevoked(TabletRevoked event) {
        sessions.closeTablet(event.tabletId(), AccountSessions.Closure.TABLET_REVOKED);
    }
}
