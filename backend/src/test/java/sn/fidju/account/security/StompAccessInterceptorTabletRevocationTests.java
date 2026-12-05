package sn.fidju.account.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ScheduledFuture;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import sn.fidju.account.RideRealtimeAccess;
import sn.fidju.account.Role;
import sn.fidju.account.UserDirectory;
import sn.fidju.account.security.AccountSessions.Closure;
import sn.fidju.fleet.TabletDirectory;
import sn.fidju.fleet.TabletIdentity;

/**
 * CONNECT d'une session {@code DRIVER} : la tablette résolue est inscrite au registre (pour {@code closeTablet}), et
 * une révocation validée entre le premier contrôle et l'inscription refuse le CONNECT sans laisser d'entrée (issue
 * #349). Données fictives.
 */
class StompAccessInterceptorTabletRevocationTests {

    private static final Instant NOW = Instant.parse("2026-11-18T10:00:00Z");
    private static final UUID TABLET = UUID.fromString("7d1f6a5e-3b0c-4c55-9a2e-0f3a1b2c4e01");
    private static final String CLIENT = "fidju-tablette-" + TABLET;

    private final TabletDirectory directory = mock(TabletDirectory.class);
    private final MessageChannel outbound = outbound();
    private final StompSessions sessions = new StompSessions(scheduler(), outbound);
    private final StompAccessInterceptor interceptor = new StompAccessInterceptor(
            token -> jwt(),
            jwt -> new JwtAuthenticationToken(
                    jwt, List.of(new SimpleGrantedAuthority(Role.DRIVER.authority())), jwt.getSubject()),
            new TabletEntryControls(directory, new ServiceAccountTokens("client_id")),
            mock(UserDirectory.class),
            Clock.fixed(NOW, ZoneOffset.UTC),
            sessions,
            mock(RideRealtimeAccess.class),
            new RideStatusAudiences());

    @Test
    void theConnectedDriverSessionIsRegisteredAgainstItsTablet() {
        when(directory.findByClientId(CLIENT)).thenReturn(Optional.of(new TabletIdentity(TABLET, null, null, null)));

        interceptor.preSend(connect(), mock(MessageChannel.class));
        assertThat(interceptor.pendingExpiries()).isEqualTo(1);

        // Fermée par la tablette : preuve que la session est inscrite avec elle.
        sessions.closeTablet(TABLET, Closure.TABLET_REVOKED);

        verify(outbound).send(any());
        assertThat(interceptor.pendingExpiries()).isZero();
    }

    /** Tablette révoquée entre le contrôle d'entrée et l'inscription : refus, aucune session inscrite. */
    @Test
    void aRevocationCommittedAfterTheFirstCheckRefusesTheConnectAndLeavesNoEntry() {
        TabletIdentity ok = new TabletIdentity(TABLET, null, null, null);
        TabletIdentity revoked = new TabletIdentity(TABLET, null, null, NOW);
        when(directory.findByClientId(CLIENT)).thenReturn(Optional.of(ok), Optional.of(revoked));

        assertThatThrownBy(() -> interceptor.preSend(connect(), mock(MessageChannel.class)))
                .hasMessageContaining("TABLET_REVOKED");

        assertThat(interceptor.pendingExpiries()).isZero();
    }

    private static MessageChannel outbound() {
        MessageChannel channel = mock(MessageChannel.class);
        when(channel.send(any())).thenReturn(true);
        return channel;
    }

    private static TaskScheduler scheduler() {
        TaskScheduler scheduler = mock(TaskScheduler.class);
        when(scheduler.schedule(any(Runnable.class), any(Instant.class))).thenReturn(mock(ScheduledFuture.class));
        return scheduler;
    }

    private static Jwt jwt() {
        return Jwt.withTokenValue("jeton")
                .header("alg", "none")
                .subject("7d1f6a5e-3b0c-4c55-9a2e-0f3a1b2c4d5e")
                .claim("azp", CLIENT)
                .claim("realm_access", Map.of("roles", List.of("DRIVER")))
                .issuedAt(NOW.minusSeconds(240))
                .expiresAt(NOW.plusSeconds(60))
                .build();
    }

    private static Message<byte[]> connect() {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        accessor.setSessionId("session-1");
        accessor.setSessionAttributes(new HashMap<>());
        accessor.setNativeHeader(HttpHeaders.AUTHORIZATION, "Bearer jeton");
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }
}
