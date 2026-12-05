package sn.fidju.account.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ScheduledFuture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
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
import sn.fidju.account.DirectoryUser;
import sn.fidju.account.RideRealtimeAccess;
import sn.fidju.account.Role;
import sn.fidju.account.UserDirectory;
import sn.fidju.account.security.AccountSessions.Closure;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;
import sn.fidju.shared.RealtimeRefusal;
import sn.fidju.shared.RealtimeRefusal.Code;

/**
 * Interception des trames STOMP et fermeture des sessions d'un compte ({@code docs/api/websocket.md}, section 1), sans
 * serveur : {@code CONNECT} admis ou refusé pour un compte désactivé, inscription de la session au registre,
 * {@code DISCONNECT}, {@code SUBSCRIBE} qui relit l'état actif du compte à chaque trame, journal sans jeton.
 * Déterministe : aucune attente, canal sortant et planificateur en doublures.
 *
 * <p><strong>Données de test fictives</strong> : identifiants et numéro inventés.
 */
class StompAccessInterceptorAccountClosureTests {

    private static final Instant NOW = Instant.parse("2026-11-18T10:00:00Z");
    private static final UUID ALICE = UUID.fromString("7d1f6a5e-3b0c-4c55-9a2e-0f3a1b2c4d01");
    private static final UUID BOB = UUID.fromString("7d1f6a5e-3b0c-4c55-9a2e-0f3a1b2c4d02");
    private static final String RIDES = "/topic/fleet/rides";

    /** Valeur de jeton reconnaissable : elle ne doit apparaître dans aucune ligne de journal. */
    private static final String ALICE_TOKEN = "JETON-ALICE-A-NE-JAMAIS-JOURNALISER";

    private static final String BOB_TOKEN = "JETON-BOB-A-NE-JAMAIS-JOURNALISER";

    private final MessageChannel outbound = mock(MessageChannel.class);
    private final TaskScheduler scheduler = mock(TaskScheduler.class);
    private final UserDirectory users = mock(UserDirectory.class);
    private final StompSessions sessions = new StompSessions(scheduler, outbound);

    private final StompAccessInterceptor interceptor = new StompAccessInterceptor(
            token -> jwt(token),
            jwt -> new JwtAuthenticationToken(
                    jwt, List.of(new SimpleGrantedAuthority(Role.OPERATOR.authority())), jwt.getSubject()),
            // Jetons OPERATOR : ni DRIVER ni TABLET, les contrôles des tablettes ne lisent aucun annuaire.
            new TabletEntryControls(null, null),
            users,
            Clock.fixed(NOW, ZoneOffset.UTC),
            sessions,
            mock(RideRealtimeAccess.class),
            new RideStatusAudiences());

    private final Logger interceptorLogger = (Logger) LoggerFactory.getLogger(StompAccessInterceptor.class);
    private final Logger sessionsLogger = (Logger) LoggerFactory.getLogger(StompSessions.class);
    private final ListAppender<ILoggingEvent> log = new ListAppender<>();

    @BeforeEach
    void schedulerAndLog() {
        when(scheduler.schedule(any(Runnable.class), any(Instant.class))).thenAnswer(invocation -> mock(ScheduledFuture.class));
        when(outbound.send(any())).thenReturn(true);
        interceptorLogger.setLevel(Level.DEBUG);
        sessionsLogger.setLevel(Level.DEBUG);
        log.start();
        interceptorLogger.addAppender(log);
        sessionsLogger.addAppender(log);
    }

    @AfterEach
    void detachTheAppender() {
        interceptorLogger.detachAppender(log);
        sessionsLogger.detachAppender(log);
        log.stop();
    }

    // ---------------------------------------------------------------- registre

    /** {@code CONNECT} admis : la session est inscrite sous le compte ; {@code DISCONNECT} la retire. */
    @Test
    void anAdmittedConnectRegistersTheSessionAndDisconnectRemovesIt() {
        interceptor.preSend(connect("s1", ALICE_TOKEN), mock(MessageChannel.class));

        assertThat(sessions.sessionsOf(ALICE)).isEqualTo(1);
        assertThat(interceptor.pendingExpiries()).isEqualTo(1);

        interceptor.preSend(disconnect("s1"), mock(MessageChannel.class));

        assertThat(sessions.sessionsOf(ALICE)).isZero();
        assertThat(interceptor.pendingExpiries()).isZero();
    }

    /** Deux sessions du compte fermées ; la session d'un autre compte reste inscrite. */
    @Test
    void closingAnAccountClosesItsSessionsOnly() {
        interceptor.preSend(connect("s1", ALICE_TOKEN), mock(MessageChannel.class));
        interceptor.preSend(connect("s2", ALICE_TOKEN), mock(MessageChannel.class));
        interceptor.preSend(connect("s3", BOB_TOKEN), mock(MessageChannel.class));

        sessions.close(ALICE, Closure.ACCOUNT_DISABLED);

        ArgumentCaptor<Message<?>> sent = messages();
        verify(outbound, times(2)).send(sent.capture());
        assertThat(sent.getAllValues()).allSatisfy(message -> {
            StompHeaderAccessor frame = StompHeaderAccessor.wrap(message);
            assertThat(frame.getCommand()).isEqualTo(StompCommand.ERROR);
            assertThat(frame.getMessage()).isEqualTo("ACCOUNT_DISABLED");
            assertThat(frame.getSessionId()).isIn("s1", "s2");
        });
        assertThat(interceptor.pendingExpiries()).isEqualTo(1);
        assertThat(sessions.sessionsOf(BOB)).isEqualTo(1);
    }

    /** Session fermée par le serveur : un abonnement tardif de sa part ne la rouvre pas (aucune entrée). */
    @Test
    void aClosedSessionIsNoLongerRegistered() {
        interceptor.preSend(connect("s1", ALICE_TOKEN), mock(MessageChannel.class));
        sessions.close(ALICE, Closure.ROLES_CHANGED);

        assertThat(sessions.sessionsOf(ALICE)).isZero();
        assertThat(interceptor.pendingExpiries()).isZero();
        // La déconnexion qui suit la fermeture est sans effet.
        interceptor.preSend(disconnect("s1"), mock(MessageChannel.class));
        assertThat(interceptor.pendingExpiries()).isZero();
    }

    // ---------------------------------------------------------------- CONNECT et SUBSCRIBE d'un compte désactivé

    /** {@code CONNECT} d'un compte désactivé : {@code ACCOUNT_DISABLED}, aucune session inscrite. */
    @Test
    void aConnectOfADisabledAccountIsRefusedAndNotRegistered() {
        when(users.findById(ALICE)).thenReturn(Optional.of(user(ALICE, false)));

        assertThatThrownBy(() -> interceptor.preSend(connect("s1", ALICE_TOKEN), mock(MessageChannel.class)))
                .isInstanceOfSatisfying(RealtimeRefusal.class, e -> assertThat(e.code()).isEqualTo(Code.ACCOUNT_DISABLED));
        assertThat(sessions.sessionsOf(ALICE)).isZero();
        assertThat(interceptor.pendingExpiries()).isZero();
    }

    /**
     * {@code SUBSCRIBE} d'une session encore ouverte après la désactivation : refusé ({@code ACCOUNT_DISABLED}).
     * L'état est relu à chaque trame, sans cache : un compte réactivé s'abonne de nouveau.
     */
    @Test
    void aSubscribeReadsTheActiveStateOfTheAccountEveryTime() {
        when(users.findById(ALICE)).thenReturn(Optional.of(user(ALICE, true)));
        interceptor.preSend(connect("s1", ALICE_TOKEN), mock(MessageChannel.class));
        Message<byte[]> admitted = subscribe("s1");
        assertThat(interceptor.preSend(admitted, mock(MessageChannel.class))).isSameAs(admitted);

        when(users.findById(ALICE)).thenReturn(Optional.of(user(ALICE, false)));
        assertThatThrownBy(() -> interceptor.preSend(subscribe("s1"), mock(MessageChannel.class)))
                .isInstanceOfSatisfying(RealtimeRefusal.class, e -> assertThat(e.code()).isEqualTo(Code.ACCOUNT_DISABLED));

        when(users.findById(ALICE)).thenReturn(Optional.of(user(ALICE, true)));
        Message<byte[]> again = subscribe("s1");
        assertThat(interceptor.preSend(again, mock(MessageChannel.class))).isSameAs(again);

        // CONNECT (deux lectures : avant et après l'inscription) + 3 SUBSCRIBE : jamais mis en cache.
        verify(users, times(5)).findById(ALICE);
    }

    /**
     * Désactivation validée entre la première lecture de l'annuaire et l'inscription de la session : la relecture après
     * l'inscription la voit, la session est retirée du registre et le {@code CONNECT} est refusé.
     */
    @Test
    void aDeactivationCommittedDuringTheConnectIsSeenByTheSecondRead() {
        when(users.findById(ALICE))
                .thenReturn(Optional.of(user(ALICE, true)))
                .thenReturn(Optional.of(user(ALICE, false)));

        assertThatThrownBy(() -> interceptor.preSend(connect("s1", ALICE_TOKEN), mock(MessageChannel.class)))
                .isInstanceOfSatisfying(RealtimeRefusal.class, e -> assertThat(e.code()).isEqualTo(Code.ACCOUNT_DISABLED));

        assertThat(sessions.sessionsOf(ALICE)).isZero();
        assertThat(sessions.accountsTracked()).isZero();
        assertThat(interceptor.pendingExpiries()).isZero();
    }

    /**
     * Désactivation validée après l'inscription : la fermeture trouve la session déjà inscrite et lui envoie
     * {@code ACCOUNT_DISABLED}.
     */
    @Test
    void aDeactivationCommittedAfterTheRegistrationClosesTheSession() {
        when(users.findById(ALICE)).thenReturn(Optional.of(user(ALICE, true)));
        interceptor.preSend(connect("s1", ALICE_TOKEN), mock(MessageChannel.class));

        sessions.close(ALICE, Closure.ACCOUNT_DISABLED);

        ArgumentCaptor<Message<?>> sent = messages();
        verify(outbound, times(1)).send(sent.capture());
        assertThat(StompHeaderAccessor.wrap(sent.getValue()).getMessage()).isEqualTo("ACCOUNT_DISABLED");
    }

    /** Compte inconnu de l'annuaire : le {@code SUBSCRIBE} suit la règle du {@code CONNECT} (pas de refus d'état). */
    @Test
    void anAccountUnknownToTheDirectoryIsNotRefusedForItsState() {
        when(users.findById(ALICE)).thenReturn(Optional.empty());
        interceptor.preSend(connect("s1", ALICE_TOKEN), mock(MessageChannel.class));

        Message<byte[]> subscribe = subscribe("s1");
        assertThat(interceptor.preSend(subscribe, mock(MessageChannel.class))).isSameAs(subscribe);
    }

    // ---------------------------------------------------------------- journal

    /** Aucune ligne de journal ne contient un jeton : ni au {@code CONNECT}, ni à la fermeture, ni aux refus. */
    @Test
    void noLogLineEverContainsTheToken() {
        when(users.findById(ALICE)).thenReturn(Optional.of(user(ALICE, true)));
        interceptor.preSend(connect("s1", ALICE_TOKEN), mock(MessageChannel.class));
        sessions.close(ALICE, Closure.ACCOUNT_DISABLED);

        interceptor.preSend(connect("s2", BOB_TOKEN), mock(MessageChannel.class));
        when(users.findById(BOB)).thenReturn(Optional.of(user(BOB, false)));
        assertThatThrownBy(() -> interceptor.preSend(subscribe("s2", BOB), mock(MessageChannel.class)))
                .isInstanceOf(RealtimeRefusal.class);
        assertThatThrownBy(() -> interceptor.preSend(connect("s3", BOB_TOKEN), mock(MessageChannel.class)))
                .isInstanceOf(RealtimeRefusal.class);

        assertThat(log.list).isNotEmpty();
        assertThat(log.list).allSatisfy(event -> {
            assertThat(event.getFormattedMessage()).doesNotContain(ALICE_TOKEN, BOB_TOKEN, "Bearer");
            assertThat(event.getThrowableProxy()).isNull();
        });
        assertThat(log.list).anySatisfy(event -> assertThat(event.getFormattedMessage())
                .contains("s1", "ACCOUNT_DISABLED", "compte désactivé", ALICE.toString()));
        verify(outbound, times(1)).send(any());
    }

    // ---------------------------------------------------------------- outils

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static ArgumentCaptor<Message<?>> messages() {
        return (ArgumentCaptor) ArgumentCaptor.forClass(Message.class);
    }

    private static Jwt jwt(String token) {
        UUID subject = token.equals(BOB_TOKEN) ? BOB : ALICE;
        return Jwt.withTokenValue(token)
                .header("alg", "none")
                .subject(subject.toString())
                .issuedAt(NOW.minusSeconds(240))
                .expiresAt(NOW.plusSeconds(600))
                .build();
    }

    private static DirectoryUser user(UUID id, boolean enabled) {
        return new DirectoryUser(
                id, PhoneNumber.of("+221770000991"), "Prénom", "Fictif", Language.FR, Set.of(Role.OPERATOR), enabled, null);
    }

    private static Message<byte[]> connect(String sessionId, String token) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        accessor.setSessionId(sessionId);
        accessor.setSessionAttributes(new HashMap<>());
        accessor.setNativeHeader(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private static Message<byte[]> disconnect(String sessionId) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.DISCONNECT);
        accessor.setSessionId(sessionId);
        accessor.setSessionAttributes(new HashMap<>());
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private static Message<byte[]> subscribe(String sessionId) {
        return subscribe(sessionId, ALICE);
    }

    /** {@code SUBSCRIBE} à {@code /topic/fleet/rides} d'une session déjà authentifiée (jeton OPERATOR du compte). */
    private static Message<byte[]> subscribe(String sessionId, UUID account) {
        Jwt jwt = jwt(account.equals(BOB) ? BOB_TOKEN : ALICE_TOKEN);
        JwtAuthenticationToken authentication = new JwtAuthenticationToken(
                jwt, List.of(new SimpleGrantedAuthority(Role.OPERATOR.authority())), jwt.getSubject());
        Map<String, Object> attributes = new HashMap<>();
        attributes.put(StompAccessInterceptor.AUTHENTICATION_ATTRIBUTE, authentication);
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        accessor.setSessionId(sessionId);
        accessor.setSessionAttributes(attributes);
        accessor.setSubscriptionId("0");
        accessor.setDestination(RIDES);
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }
}
