package sn.fidju.account.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ScheduledFuture;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.scheduling.TaskScheduler;
import sn.fidju.account.security.AccountSessions.Closure;

/**
 * Fermeture des sessions STOMP d'une tablette révoquée ({@link StompSessions#closeTablet}, issue #349), sans serveur :
 * canal sortant et planificateur sont des doublures. Données fictives.
 */
class StompSessionsTabletClosureTests {

    private static final Instant EXPIRY = Instant.parse("2026-11-18T12:00:00Z");
    private static final UUID DRIVER_1 = UUID.fromString("7d1f6a5e-3b0c-4c55-9a2e-0f3a1b2c4d11");
    private static final UUID DRIVER_2 = UUID.fromString("7d1f6a5e-3b0c-4c55-9a2e-0f3a1b2c4d12");
    private static final UUID STAFF = UUID.fromString("7d1f6a5e-3b0c-4c55-9a2e-0f3a1b2c4d13");
    private static final UUID TABLET = UUID.fromString("7d1f6a5e-3b0c-4c55-9a2e-0f3a1b2c4e01");
    private static final UUID OTHER_TABLET = UUID.fromString("7d1f6a5e-3b0c-4c55-9a2e-0f3a1b2c4e02");
    private static final String TOKEN = "eyJfake.token-value.secret";

    private final MessageChannel outbound = mock(MessageChannel.class);
    private final TaskScheduler scheduler = mock(TaskScheduler.class);
    private final List<ScheduledFuture<?>> futures = new ArrayList<>();
    private final StompSessions sessions = new StompSessions(scheduler, outbound);

    private final Logger logger = (Logger) LoggerFactory.getLogger(StompSessions.class);
    private final ListAppender<ILoggingEvent> log = new ListAppender<>();
    private Level previousLevel;

    @BeforeEach
    void doubles() {
        when(scheduler.schedule(any(Runnable.class), any(Instant.class))).thenAnswer(invocation -> {
            ScheduledFuture<?> future = mock(ScheduledFuture.class);
            futures.add(future);
            return future;
        });
        when(outbound.send(any())).thenReturn(true);
        previousLevel = logger.getLevel();
        logger.setLevel(Level.INFO);
        log.start();
        logger.addAppender(log);
    }

    @AfterEach
    void detach() {
        logger.detachAppender(log);
        logger.setLevel(previousLevel);
        log.stop();
    }

    /** Deux sessions de la tablette fermées ; autre tablette et back-office restent ouverts. */
    @Test
    void closesEverySessionOfTheTabletAndLeavesTheOthersOpen() {
        sessions.open("s1", DRIVER_1, EXPIRY, TABLET);
        sessions.open("s2", DRIVER_2, EXPIRY, TABLET);
        sessions.open("s3", DRIVER_1, EXPIRY, OTHER_TABLET);
        sessions.open("s4", STAFF, EXPIRY);

        sessions.closeTablet(TABLET, Closure.TABLET_REVOKED);

        List<StompHeaderAccessor> frames = sentFrames(2);
        assertThat(frames).allSatisfy(frame -> {
            assertThat(frame.getCommand()).isEqualTo(StompCommand.ERROR);
            assertThat(frame.getMessage()).isEqualTo("TABLET_REVOKED");
        });
        assertThat(frames.stream().map(StompHeaderAccessor::getSessionId).collect(Collectors.toSet()))
                .isEqualTo(Set.of("s1", "s2"));
        verify(futures.get(0)).cancel(false);
        verify(futures.get(1)).cancel(false);
        verify(futures.get(2), never()).cancel(false);
        verify(futures.get(3), never()).cancel(false);
        assertThat(sessions.pendingExpiries()).isEqualTo(2);
        assertThat(sessions.sessionsOf(DRIVER_1)).isEqualTo(1);
        assertThat(sessions.sessionsOf(DRIVER_2)).isZero();
        assertThat(sessions.sessionsOf(STAFF)).isEqualTo(1);
    }

    /** Une fois toutes les sessions fermées : plus aucune expiration en attente, plus aucune entrée orpheline. */
    @Test
    void noPendingExpiryRemainsOnceTheTabletSessionsAreClosed() {
        sessions.open("s1", DRIVER_1, EXPIRY, TABLET);
        sessions.open("s2", DRIVER_2, EXPIRY, TABLET);

        sessions.closeTablet(TABLET, Closure.TABLET_REVOKED);
        sessions.closeTablet(TABLET, Closure.TABLET_REVOKED);

        verify(outbound, times(2)).send(any());
        assertThat(sessions.pendingExpiries()).isZero();
        assertThat(sessions.accountsTracked()).isZero();
    }

    /** Un envoi refusé garde la session et son expiration ; les autres sessions de la tablette sont fermées. */
    @Test
    void aFailedSendKeepsThatSessionAndItsExpiry() {
        sessions.open("s1", DRIVER_1, EXPIRY, TABLET);
        sessions.open("s2", DRIVER_2, EXPIRY, TABLET);
        when(outbound.send(any())).thenReturn(false).thenReturn(true);

        sessions.closeTablet(TABLET, Closure.TABLET_REVOKED);

        assertThat(sessions.pendingExpiries()).isEqualTo(1);
        assertThat(log.list.stream().filter(e -> e.getLevel() == Level.WARN)).hasSize(1);
    }

    /** Journal : code, motif fixe, session, tablette ; jamais le jeton. */
    @Test
    void theClosureIsLoggedWithCodeReasonSessionAndTabletButNoToken() {
        sessions.open("session-42", DRIVER_1, EXPIRY, TABLET);

        sessions.closeTablet(TABLET, Closure.TABLET_REVOKED);

        assertThat(log.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.INFO);
            assertThat(event.getFormattedMessage())
                    .contains("session-42", "TABLET_REVOKED", "tablette révoquée", TABLET.toString())
                    .doesNotContain(TOKEN);
        });
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private List<StompHeaderAccessor> sentFrames(int expected) {
        ArgumentCaptor<Message<?>> sent = (ArgumentCaptor) ArgumentCaptor.forClass(Message.class);
        verify(outbound, times(expected)).send(sent.capture());
        return sent.getAllValues().stream().map(StompHeaderAccessor::wrap).toList();
    }
}
