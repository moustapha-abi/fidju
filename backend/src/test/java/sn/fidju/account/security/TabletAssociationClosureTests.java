package sn.fidju.account.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.modulith.events.ApplicationModuleListener;
import sn.fidju.account.security.AccountSessions.Closure;
import sn.fidju.fleet.TabletAssociationChanged;
import sn.fidju.shared.RealtimeRefusal;

/** Écouteur de {@link TabletAssociationChanged} : délégation au registre et forme exigée par la convention du dépôt. */
class TabletAssociationClosureTests {

    private static final UUID TABLET = UUID.fromString("7d1f6a5e-3b0c-4c55-9a2e-0f3a1b2c4e02");

    @Test
    void closesTheTabletSessionsWithTokenExpiredSoTheClientReconnects() {
        AccountSessions sessions = mock(AccountSessions.class);

        new TabletAssociationClosure(sessions).onTabletAssociationChanged(
                new TabletAssociationChanged(TABLET, Instant.parse("2026-12-10T10:00:00Z")));

        verify(sessions).closeTablet(TABLET, Closure.TABLET_REASSOCIATED);
        assertThat(Closure.TABLET_REASSOCIATED.code()).isEqualTo(RealtimeRefusal.Code.TOKEN_EXPIRED);
    }

    @Test
    void isAProxyableApplicationModuleListener() throws NoSuchMethodException {
        Method method = TabletAssociationClosure.class.getDeclaredMethod(
                "onTabletAssociationChanged", TabletAssociationChanged.class);

        assertThat(AnnotatedElementUtils.hasAnnotation(method, ApplicationModuleListener.class)).isTrue();
        assertThat(Modifier.isFinal(TabletAssociationClosure.class.getModifiers())).isFalse();
        assertThat(Modifier.isFinal(method.getModifiers()) || Modifier.isPrivate(method.getModifiers())).isFalse();
    }
}
