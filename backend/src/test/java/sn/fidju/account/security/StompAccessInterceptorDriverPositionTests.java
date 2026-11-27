package sn.fidju.account.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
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
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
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
import sn.fidju.shared.RealtimeRefusal;
import sn.fidju.shared.RealtimeRefusal.Code;

/**
 * Autorisation de l'abonnement à {@code /topic/rides/{rideId}/driver-position} ({@code docs/api/websocket.md}, sections
 * 3.5 et 4 ; L1-RID-04), sans serveur : trame {@code SUBSCRIBE} d'une session déjà authentifiée par {@code CONNECT}, état
 * de la course fourni par un faux de la SPI {@link RideRealtimeAccess} (la règle de statut elle-même est testée du côté
 * du module {@code ride}).
 *
 * <p>Passager : admis seulement si la SPI dit qu'il peut suivre cette course ; {@code OPERATOR}, {@code FLEET_MANAGER}
 * et {@code SUPPORT} : toute course existante ; {@code DRIVER}, {@code ADMIN} et {@code TABLET} : jamais, même sur une
 * course existante ; course inconnue et identifiant mal formé : refus, comme pour tout autre refus.
 */
class StompAccessInterceptorDriverPositionTests {

    private static final Instant NOW = Instant.parse("2026-11-08T10:00:00Z");
    private static final UUID USER = UUID.fromString("7d1f6a5e-3b0c-4c55-9a2e-0f3a1b2c4d5e");
    private static final UUID RIDE = UUID.fromString("0192b6f0-7777-7000-8000-000000000007");
    private static final String DESTINATION = "/topic/rides/" + RIDE + "/driver-position";

    private final RideRealtimeAccess rides = mock(RideRealtimeAccess.class);

    private final StompAccessInterceptor interceptor = new StompAccessInterceptor(
            token -> {
                throw new AssertionError("Aucun CONNECT dans ces tests.");
            },
            jwt -> null,
            new TabletEntryControls(null, null),
            mock(UserDirectory.class),
            Clock.fixed(NOW, ZoneOffset.UTC),
            new StompSessions(mock(TaskScheduler.class), mock(MessageChannel.class)),
            rides);

    private final Logger interceptorLogger = (Logger) LoggerFactory.getLogger(StompAccessInterceptor.class);
    private final ListAppender<ILoggingEvent> log = new ListAppender<>();

    @BeforeEach
    void captureLog() {
        interceptorLogger.setLevel(Level.DEBUG);
        log.start();
        interceptorLogger.addAppender(log);
    }

    @AfterEach
    void detachTheAppender() {
        interceptorLogger.detachAppender(log);
        log.stop();
    }

    /** Journal de l'accès du support (section 4) : compte et course, aucune coordonnée, pour {@code SUPPORT} seulement. */
    @Test
    void theSupportSubscriptionIsLoggedWithTheAccountAndTheRideOnly() {
        when(rides.rideExists(RIDE)).thenReturn(true);

        interceptor.preSend(subscribe(Role.SUPPORT, DESTINATION), mock(MessageChannel.class));

        assertThat(log.list).hasSize(1);
        String line = log.list.get(0).getFormattedMessage();
        assertThat(line).contains(USER.toString()).contains(RIDE.toString());
        assertThat(line).doesNotContainPattern("-?\\d+\\.\\d{3,}");
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"OPERATOR", "FLEET_MANAGER", "PASSENGER"})
    void noSupportLogLineForTheOtherRoles(Role role) {
        when(rides.rideExists(RIDE)).thenReturn(true);
        when(rides.passengerMayFollowDriver(USER, RIDE)).thenReturn(true);

        interceptor.preSend(subscribe(role, DESTINATION), mock(MessageChannel.class));

        assertThat(log.list).isEmpty();
    }

    @Test
    void aPassengerWhoMayFollowTheDriverSubscribes() {
        when(rides.passengerMayFollowDriver(USER, RIDE)).thenReturn(true);
        Message<byte[]> subscribe = subscribe(Role.PASSENGER, DESTINATION);

        assertThat(interceptor.preSend(subscribe, mock(MessageChannel.class))).isSameAs(subscribe);
    }

    /** Autre passager, course hors statut ou inconnue : la SPI répond non, l'abonnement est refusé. */
    @Test
    void aPassengerWhoMayNotFollowTheDriverIsRefused() {
        when(rides.passengerMayFollowDriver(USER, RIDE)).thenReturn(false);
        // Même si la course existe : l'existence ne suffit pas à un passager.
        when(rides.rideExists(RIDE)).thenReturn(true);

        assertRefused(Role.PASSENGER, DESTINATION);
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"OPERATOR", "FLEET_MANAGER", "SUPPORT"})
    void theBackOfficeStaffSubscribesToAnyExistingRide(Role role) {
        when(rides.rideExists(RIDE)).thenReturn(true);
        Message<byte[]> subscribe = subscribe(role, DESTINATION);

        assertThat(interceptor.preSend(subscribe, mock(MessageChannel.class))).isSameAs(subscribe);
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"OPERATOR", "FLEET_MANAGER", "SUPPORT"})
    void theBackOfficeStaffIsRefusedOnAnUnknownRide(Role role) {
        when(rides.rideExists(RIDE)).thenReturn(false);

        assertRefused(role, DESTINATION);
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"DRIVER", "ADMIN", "TABLET"})
    void theOtherRolesAreNeverAdmitted(Role role) {
        when(rides.rideExists(RIDE)).thenReturn(true);
        when(rides.passengerMayFollowDriver(USER, RIDE)).thenReturn(true);

        assertRefused(role, DESTINATION);
    }

    /** Un passager n'est pas admis par la règle du personnel, et le personnel pas par celle du passager. */
    @Test
    void aStaffRoleDoesNotBorrowThePassengerRule() {
        when(rides.passengerMayFollowDriver(USER, RIDE)).thenReturn(true);
        when(rides.rideExists(RIDE)).thenReturn(false);

        assertRefused(Role.OPERATOR, DESTINATION);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "/topic/rides/pas-un-uuid/driver-position",
        "/topic/rides//driver-position",
        "/topic/rides/0192b6f0-7777-7000-8000-000000000007/driver-position/",
        "/topic/rides/0192b6f0-7777-7000-8000-000000000007/driver-position/autre",
        "/topic/rides/0192b6f0-7777-7000-8000-000000000007/driver-positions",
        "/topic/rides/0192b6f0-7777-7000-8000-000000000007/driver-position*",
        "/topic/rides/0192b6f0-7777-7000-8000-000000000007/status",
        "/topic/rides/*/driver-position",
        "/topic/rides/0192b6f0-7777-7000-8000-000000000007"
    })
    void aMalformedOrNeighbouringRideDestinationIsRefused(String destination) {
        when(rides.rideExists(RIDE)).thenReturn(true);
        when(rides.passengerMayFollowDriver(USER, RIDE)).thenReturn(true);

        assertRefused(Role.OPERATOR, destination);
        assertRefused(Role.PASSENGER, destination);
    }

    private void assertRefused(Role role, String destination) {
        assertThatThrownBy(() -> interceptor.preSend(subscribe(role, destination), mock(MessageChannel.class)))
                .as(role + " " + destination)
                .isInstanceOfSatisfying(RealtimeRefusal.class, e -> assertThat(e.code()).isEqualTo(Code.FORBIDDEN));
    }

    private static Message<byte[]> subscribe(Role role, String destination) {
        Jwt jwt = Jwt.withTokenValue("jeton")
                .header("alg", "none")
                .subject(USER.toString())
                .issuedAt(NOW.minusSeconds(60))
                .expiresAt(NOW.plusSeconds(600))
                .build();
        JwtAuthenticationToken authentication =
                new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority(role.authority())), jwt.getSubject());
        Map<String, Object> attributes = new HashMap<>();
        attributes.put(StompAccessInterceptor.AUTHENTICATION_ATTRIBUTE, authentication);
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        accessor.setSessionId("session-" + role);
        accessor.setSessionAttributes(attributes);
        accessor.setSubscriptionId("0");
        accessor.setDestination(destination);
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }
}
