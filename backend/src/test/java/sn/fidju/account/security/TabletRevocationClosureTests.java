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
import sn.fidju.fleet.TabletRevoked;

/**
 * Écouteur de {@link TabletRevoked} : délégation au registre, et forme exigée par la convention du dépôt (écouteur
 * {@code @ApplicationModuleListener}, classe et méthode proxifiables). Le moment de la fermeture (après validation) est
 * prouvé de bout en bout par {@code TabletRevocationStompIntegrationTests}.
 */
class TabletRevocationClosureTests {

    private static final UUID TABLET = UUID.fromString("7d1f6a5e-3b0c-4c55-9a2e-0f3a1b2c4e01");

    @Test
    void closesTheTabletSessionsWithTabletRevoked() {
        AccountSessions sessions = mock(AccountSessions.class);

        new TabletRevocationClosure(sessions)
                .onTabletRevoked(new TabletRevoked(TABLET, Instant.parse("2026-11-18T10:00:00Z")));

        verify(sessions).closeTablet(TABLET, Closure.TABLET_REVOKED);
    }

    @Test
    void isAProxyableApplicationModuleListener() throws NoSuchMethodException {
        Method method = TabletRevocationClosure.class.getDeclaredMethod("onTabletRevoked", TabletRevoked.class);

        assertThat(AnnotatedElementUtils.hasAnnotation(method, ApplicationModuleListener.class)).isTrue();
        assertThat(Modifier.isFinal(TabletRevocationClosure.class.getModifiers())).isFalse();
        assertThat(Modifier.isFinal(method.getModifiers()) || Modifier.isPrivate(method.getModifiers())).isFalse();
    }
}
