package sn.fidju.account.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ScheduledFuture;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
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

/**
 * Fermeture de la session STOMP à l'expiration du jeton ({@code websocket.md}, section 1) : l'expiration est
 * enregistrée avant la programmation de sa tâche, pour qu'une tâche déclenchée aussitôt ferme bien la session.
 */
class StompAccessInterceptorExpiryTests {

    private static final Instant NOW = Instant.parse("2026-11-07T10:00:00Z");
    private static final String SESSION = "session-1";

    private final MessageChannel outbound = mock(MessageChannel.class);
    private final TaskScheduler scheduler = mock(TaskScheduler.class);
    private final ScheduledFuture<?> future = mock(ScheduledFuture.class);
    private final List<Runnable> scheduled = new ArrayList<>();

    private final StompAccessInterceptor interceptor = new StompAccessInterceptor(
            token -> jwt(),
            jwt -> new JwtAuthenticationToken(
                    jwt, List.of(new SimpleGrantedAuthority(Role.OPERATOR.authority())), jwt.getSubject()),
            // Jeton OPERATOR : ni DRIVER ni TABLET, les contrôles des tablettes ne lisent aucun annuaire.
            new TabletEntryControls(null, null),
            mock(UserDirectory.class),
            Clock.fixed(NOW, ZoneOffset.UTC),
            new StompSessions(scheduler, outbound),
            mock(RideRealtimeAccess.class),
            new RideStatusAudiences());

    /**
     * Jeton expiré entre le contrôle du {@code CONNECT} et la programmation : le planificateur exécute la tâche dans
     * {@code schedule(...)}. La trame {@code ERROR} {@code TOKEN_EXPIRED} part quand même et rien ne reste en attente.
     */
    @Test
    void expiryFiredDuringSchedulingStillClosesTheSession() {
        when(scheduler.schedule(any(Runnable.class), any(Instant.class))).thenAnswer(invocation -> {
            invocation.getArgument(0, Runnable.class).run();
            return future;
        });

        interceptor.preSend(connect(), mock(MessageChannel.class));

        ArgumentCaptor<Message<?>> sent = messages();
        verify(outbound).send(sent.capture());
        StompHeaderAccessor error = StompHeaderAccessor.wrap(sent.getValue());
        assertThat(error.getCommand()).isEqualTo(StompCommand.ERROR);
        assertThat(error.getMessage()).isEqualTo("TOKEN_EXPIRED");
        assertThat(error.getSessionId()).isEqualTo(SESSION);
        assertThat(interceptor.pendingExpiries()).isZero();
    }

    /** Session fermée par le client avant l'expiration : la tâche est annulée et, déclenchée malgré tout, n'envoie rien. */
    @Test
    void disconnectBeforeExpiryCancelsAndSendsNothing() {
        when(scheduler.schedule(any(Runnable.class), any(Instant.class))).thenAnswer(invocation -> {
            scheduled.add(invocation.getArgument(0, Runnable.class));
            return future;
        });

        interceptor.preSend(connect(), mock(MessageChannel.class));
        assertThat(interceptor.pendingExpiries()).isEqualTo(1);

        interceptor.preSend(disconnect(), mock(MessageChannel.class));
        verify(future).cancel(false);
        assertThat(interceptor.pendingExpiries()).isZero();

        assertThat(scheduled).hasSize(1);
        scheduled.get(0).run();
        verify(outbound, never()).send(any());
    }

    /** Expiration atteinte sur une session ouverte : trame {@code ERROR} {@code TOKEN_EXPIRED}, une seule fois. */
    @Test
    void expiryOnAnOpenSessionSendsTokenExpiredOnce() {
        when(scheduler.schedule(any(Runnable.class), any(Instant.class))).thenAnswer(invocation -> {
            scheduled.add(invocation.getArgument(0, Runnable.class));
            return future;
        });

        interceptor.preSend(connect(), mock(MessageChannel.class));
        scheduled.get(0).run();
        scheduled.get(0).run();

        verify(outbound).send(any());
        assertThat(interceptor.pendingExpiries()).isZero();
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static ArgumentCaptor<Message<?>> messages() {
        return (ArgumentCaptor) ArgumentCaptor.forClass(Message.class);
    }

    private static Jwt jwt() {
        return Jwt.withTokenValue("jeton")
                .header("alg", "none")
                .subject(UUID.fromString("7d1f6a5e-3b0c-4c55-9a2e-0f3a1b2c4d5e").toString())
                .issuedAt(NOW.minusSeconds(240))
                .expiresAt(NOW.plusSeconds(60))
                .build();
    }

    private static Message<byte[]> connect() {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        accessor.setSessionId(SESSION);
        accessor.setSessionAttributes(new HashMap<>());
        accessor.setNativeHeader(HttpHeaders.AUTHORIZATION, "Bearer jeton");
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private static Message<byte[]> disconnect() {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.DISCONNECT);
        accessor.setSessionId(SESSION);
        accessor.setSessionAttributes(new HashMap<>());
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }
}
