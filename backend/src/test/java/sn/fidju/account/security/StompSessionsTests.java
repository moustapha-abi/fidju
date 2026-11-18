package sn.fidju.account.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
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
 * Registre des sessions STOMP et fermeture des sessions d'un compte ({@link StompSessions}), sans serveur : trames
 * {@code ERROR} envoyées sur le canal sortant, tâches d'expiration annulées, entrées retirées, journal sans jeton.
 * Déterministe : le canal et le planificateur sont des doublures, aucune attente.
 */
class StompSessionsTests {

    private static final Instant EXPIRY = Instant.parse("2026-11-18T12:00:00Z");
    private static final UUID ALICE = UUID.fromString("7d1f6a5e-3b0c-4c55-9a2e-0f3a1b2c4d01");
    private static final UUID BOB = UUID.fromString("7d1f6a5e-3b0c-4c55-9a2e-0f3a1b2c4d02");

    private final MessageChannel outbound = mock(MessageChannel.class);
    private final TaskScheduler scheduler = mock(TaskScheduler.class);
    private final List<ScheduledFuture<?>> futures = new ArrayList<>();
    private final List<Runnable> tasks = new ArrayList<>();
    private final StompSessions sessions = new StompSessions(scheduler, outbound);

    private final Logger logger = (Logger) LoggerFactory.getLogger(StompSessions.class);
    private final ListAppender<ILoggingEvent> log = new ListAppender<>();
    private Level previousLevel;

    @BeforeEach
    void scheduleWithDoubles() {
        when(scheduler.schedule(any(Runnable.class), any(Instant.class))).thenAnswer(invocation -> {
            ScheduledFuture<?> future = mock(ScheduledFuture.class);
            futures.add(future);
            tasks.add(invocation.getArgument(0, Runnable.class));
            return future;
        });
        when(outbound.send(any())).thenReturn(true);
        previousLevel = logger.getLevel();
        logger.setLevel(Level.INFO);
        log.start();
        logger.addAppender(log);
    }

    @AfterEach
    void detachTheAppender() {
        logger.detachAppender(log);
        logger.setLevel(previousLevel);
        log.stop();
    }

    /** Deux sessions du compte fermées ; celle d'un autre compte reste ouverte, avec son expiration. */
    @Test
    void closesEverySessionOfTheAccountAndLeavesTheOtherAccountsOpen() {
        sessions.open("s1", ALICE, EXPIRY);
        sessions.open("s2", ALICE, EXPIRY);
        sessions.open("s3", BOB, EXPIRY);

        sessions.close(ALICE, Closure.ACCOUNT_DISABLED);

        List<StompHeaderAccessor> frames = sentFrames(2);
        assertThat(frames).allSatisfy(frame -> {
            assertThat(frame.getCommand()).isEqualTo(StompCommand.ERROR);
            assertThat(frame.getMessage()).isEqualTo("ACCOUNT_DISABLED");
        });
        assertThat(frames.stream().map(StompHeaderAccessor::getSessionId).collect(Collectors.toSet()))
                .isEqualTo(Set.of("s1", "s2"));
        verify(futures.get(0)).cancel(false);
        verify(futures.get(1)).cancel(false);
        verify(futures.get(2), never()).cancel(false);
        assertThat(sessions.sessionsOf(ALICE)).isZero();
        assertThat(sessions.sessionsOf(BOB)).isEqualTo(1);
        assertThat(sessions.pendingExpiries()).isEqualTo(1);

        // Une tâche d'expiration déclenchée malgré son annulation n'envoie rien de plus.
        tasks.get(0).run();
        tasks.get(1).run();
        verify(outbound, times(2)).send(any());
    }

    /** Fermeture pour rôles modifiés : le code existant {@code TOKEN_EXPIRED}. */
    @Test
    void aRolesChangeSendsTokenExpired() {
        sessions.open("s1", ALICE, EXPIRY);

        sessions.close(ALICE, Closure.ROLES_CHANGED);

        assertThat(sentFrames(1)).singleElement().satisfies(frame -> {
            assertThat(frame.getMessage()).isEqualTo("TOKEN_EXPIRED");
            assertThat(frame.getSessionId()).isEqualTo("s1");
        });
        assertThat(sessions.pendingExpiries()).isZero();
    }

    /** Aucune session ouverte pour le compte : rien n'est envoyé, rien ne casse ; fermer deux fois n'envoie qu'une trame. */
    @Test
    void closingAnAccountWithoutSessionSendsNothingAndClosingTwiceSendsOnce() {
        sessions.close(ALICE, Closure.ACCOUNT_DISABLED);
        verify(outbound, never()).send(any());

        sessions.open("s1", ALICE, EXPIRY);
        sessions.close(ALICE, Closure.ACCOUNT_DISABLED);
        sessions.close(ALICE, Closure.ACCOUNT_DISABLED);
        verify(outbound, times(1)).send(any());
    }

    /**
     * Envoi en échec sur une session : les autres sont fermées quand même ; la session en échec reste inscrite avec sa
     * tâche d'expiration (non annulée), et une nouvelle fermeture la ferme.
     */
    @Test
    void aFailedSendKeepsTheSessionAndItsExpiryAndDoesNotStopTheOtherSessions() {
        sessions.open("s1", ALICE, EXPIRY);
        sessions.open("s2", ALICE, EXPIRY);
        when(outbound.send(any())).thenAnswer(invocation -> {
            Message<?> message = invocation.getArgument(0);
            if ("s1".equals(StompHeaderAccessor.wrap(message).getSessionId())) {
                throw new IllegalStateException("Échec simulé.");
            }
            return true;
        });

        sessions.close(ALICE, Closure.ACCOUNT_DISABLED);

        verify(outbound, times(2)).send(any());
        assertThat(sessions.pendingExpiries()).isEqualTo(1);
        assertThat(sessions.sessionsOf(ALICE)).isEqualTo(1);
        verify(futures.get(0), never()).cancel(false);
        verify(futures.get(1)).cancel(false);
        assertThat(log.list).anySatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage()).contains("fermeture impossible", "ACCOUNT_DISABLED", "s1");
        });

        // Le canal rétabli, une nouvelle fermeture ferme la session restée ouverte.
        doReturn(true).when(outbound).send(any());
        sessions.close(ALICE, Closure.ACCOUNT_DISABLED);
        verify(futures.get(0)).cancel(false);
        assertThat(sessions.pendingExpiries()).isZero();
        assertThat(sessions.accountsTracked()).isZero();
    }

    /** Canal qui refuse la trame sans exception ({@code send} renvoie faux) : même traitement, session gardée. */
    @Test
    void aRefusedFrameKeepsTheSessionAndItsExpiry() {
        sessions.open("s1", ALICE, EXPIRY);
        doReturn(false).when(outbound).send(any());

        sessions.close(ALICE, Closure.ROLES_CHANGED);

        assertThat(sessions.pendingExpiries()).isEqualTo(1);
        verify(futures.get(0), never()).cancel(false);
        assertThat(log.list).anySatisfy(event -> assertThat(event.getFormattedMessage())
                .contains("fermeture impossible", "TOKEN_EXPIRED"));
    }

    /** Aucune entrée vide dans le registre par compte après déconnexion, expiration et fermeture. */
    @Test
    void noEmptyAccountEntryRemainsAfterDisconnectExpiryOrClosure() {
        sessions.open("s1", ALICE, EXPIRY);
        sessions.open("s2", BOB, EXPIRY);
        sessions.open("s3", ALICE, EXPIRY);
        assertThat(sessions.accountsTracked()).isEqualTo(2);

        sessions.forget("s1");
        assertThat(sessions.accountsTracked()).isEqualTo(2);
        sessions.forget("s3");
        assertThat(sessions.accountsTracked()).isEqualTo(1);

        tasks.get(1).run();
        assertThat(sessions.accountsTracked()).isZero();

        sessions.open("s4", ALICE, EXPIRY);
        sessions.close(ALICE, Closure.ACCOUNT_DISABLED);
        assertThat(sessions.accountsTracked()).isZero();
        assertThat(sessions.pendingExpiries()).isZero();
    }

    /** Un {@code DISCONNECT} qui passe pendant l'inscription ne laisse aucune entrée orpheline. */
    @Test
    void aDisconnectDuringTheSchedulingLeavesNoOrphanEntry() {
        doAnswer(invocation -> {
            sessions.forget("s1");
            return mock(ScheduledFuture.class);
        }).when(scheduler).schedule(any(Runnable.class), any(Instant.class));

        sessions.open("s1", ALICE, EXPIRY);

        assertThat(sessions.pendingExpiries()).isZero();
        assertThat(sessions.accountsTracked()).isZero();
    }

    /** Déconnexion de la session : entrée retirée, tâche annulée, plus rien à fermer. */
    @Test
    void forgettingASessionRemovesItAndCancelsItsExpiry() {
        sessions.open("s1", ALICE, EXPIRY);
        assertThat(sessions.pendingExpiries()).isEqualTo(1);

        sessions.forget("s1");

        verify(futures.get(0)).cancel(false);
        assertThat(sessions.pendingExpiries()).isZero();
        assertThat(sessions.sessionsOf(ALICE)).isZero();
        sessions.close(ALICE, Closure.ACCOUNT_DISABLED);
        verify(outbound, never()).send(any());
    }

    /** Expiration du jeton : TOKEN_EXPIRED une seule fois, entrée retirée. */
    @Test
    void theTokenExpirySendsTokenExpiredOnceAndRemovesTheEntry() {
        sessions.open("s1", ALICE, EXPIRY);

        tasks.get(0).run();
        tasks.get(0).run();

        assertThat(sentFrames(1)).singleElement().satisfies(frame -> assertThat(frame.getMessage())
                .isEqualTo("TOKEN_EXPIRED"));
        assertThat(sessions.pendingExpiries()).isZero();
        assertThat(sessions.sessionsOf(ALICE)).isZero();
    }

    /** Une même session réenregistrée remplace l'entrée et annule l'ancienne tâche. */
    @Test
    void reopeningASessionCancelsThePreviousExpiry() {
        sessions.open("s1", ALICE, EXPIRY);
        sessions.open("s1", ALICE, EXPIRY);

        verify(futures.get(0)).cancel(false);
        assertThat(sessions.pendingExpiries()).isEqualTo(1);
        tasks.get(0).run();
        verify(outbound, never()).send(any());
    }

    /** Journal d'une fermeture : code, motif fixe, session et compte. */
    @Test
    void theClosureIsLoggedWithCodeReasonSessionAndAccount() {
        sessions.open("session-42", ALICE, EXPIRY);

        sessions.close(ALICE, Closure.ROLES_CHANGED);

        assertThat(log.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.INFO);
            assertThat(event.getFormattedMessage())
                    .contains("session-42", "TOKEN_EXPIRED", "rôles modifiés", ALICE.toString());
        });
        log.list.clear();
        sessions.open("session-43", BOB, EXPIRY);
        sessions.close(BOB, Closure.ACCOUNT_DISABLED);
        assertThat(log.list).singleElement().satisfies(event -> assertThat(event.getFormattedMessage())
                .contains("session-43", "ACCOUNT_DISABLED", "compte désactivé", BOB.toString()));
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private List<StompHeaderAccessor> sentFrames(int expected) {
        ArgumentCaptor<Message<?>> sent = (ArgumentCaptor) ArgumentCaptor.forClass(Message.class);
        verify(outbound, times(expected)).send(sent.capture());
        return sent.getAllValues().stream().map(StompHeaderAccessor::wrap).toList();
    }
}
