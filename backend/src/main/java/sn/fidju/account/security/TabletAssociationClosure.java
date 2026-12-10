package sn.fidju.account.security;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import sn.fidju.fleet.TabletAssociationChanged;

/**
 * Ferme les sessions STOMP d'une tablette dont l'association à un véhicule vient de changer : le véhicule d'une
 * session est enregistré au {@code CONNECT} ({@code RideStatusAudiences}), et le filtre sortant des propositions de
 * course ({@code /user/queue/dispatch/offers}) ne livrerait plus les bonnes propositions. Le client reçoit
 * {@code TOKEN_EXPIRED}, renouvelle son jeton et se reconnecte avec le véhicule courant (section 5 de
 * {@code docs/api/websocket.md}). Même forme que {@link TabletRevocationClosure} : {@code @ApplicationModuleListener}
 * (après la validation, transaction propre, registre de publications), classe non {@code final}.
 */
@Component
class TabletAssociationClosure {

    private final AccountSessions sessions;

    TabletAssociationClosure(AccountSessions sessions) {
        this.sessions = sessions;
    }

    @ApplicationModuleListener
    public void onTabletAssociationChanged(TabletAssociationChanged event) {
        sessions.closeTablet(event.tabletId(), AccountSessions.Closure.TABLET_REASSOCIATED);
    }
}
