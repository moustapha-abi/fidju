package sn.fidju.account.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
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
import sn.fidju.shared.CallingTablet;
import sn.fidju.shared.PhoneNumber;
import sn.fidju.shared.RealtimeAudience;
import sn.fidju.shared.RealtimeRefusal;
import sn.fidju.shared.RealtimeRefusal.Code;

/**
 * Autorisation de l'abonnement à {@code /topic/rides/{rideId}/status} ({@code docs/api/websocket.md}, sections 3.4 et 4 ;
 * L1-RID-04), vues du back-office, du passager et du chauffeur, sans serveur : trame {@code SUBSCRIBE} d'une session déjà
 * authentifiée par {@code CONNECT}, course fournie par un faux de la SPI {@link RideRealtimeAccess}.
 *
 * <p>{@code OPERATOR}, {@code FLEET_MANAGER} et {@code SUPPORT} : toute course existante ; {@code PASSENGER} : sa course
 * seulement, à tout statut ; {@code DRIVER} : la course attribuée à ce chauffeur sur le véhicule de la tablette de la
 * session, à tout statut ; {@code ADMIN} et {@code TABLET} : jamais, même sur une course existante et même pour le
 * passager de la course ; course inconnue, course d'un autre passager, d'un autre chauffeur ou d'un autre véhicule,
 * identifiant mal formé et compte désactivé : refus. La catégorie de l'abonnement est fixée à
 * l'abonnement.
 */
class StompAccessInterceptorRideStatusTests {

    private static final Instant NOW = Instant.parse("2026-11-29T10:00:00Z");
    private static final UUID USER = UUID.fromString("7d1f6a5e-3b0c-4c55-9a2e-0f3a1b2c4d5e");
    private static final UUID RIDE = UUID.fromString("0192b6f0-7777-7000-8000-000000000007");
    private static final String DESTINATION = "/topic/rides/" + RIDE + "/status";
    private static final UUID VEHICLE = UUID.fromString("0192b6f0-7777-7000-8000-0000000000bb");

    private final RideRealtimeAccess rides = mock(RideRealtimeAccess.class);
    private final UserDirectory users = mock(UserDirectory.class);

    private final RideStatusAudiences audiences = new RideStatusAudiences();

    private final StompAccessInterceptor interceptor = new StompAccessInterceptor(
            token -> {
                throw new AssertionError("Aucun CONNECT dans ces tests.");
            },
            jwt -> null,
            new TabletEntryControls(null, null),
            users,
            Clock.fixed(NOW, ZoneOffset.UTC),
            new StompSessions(mock(TaskScheduler.class), mock(MessageChannel.class)),
            rides,
            audiences);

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

    /** {@code ADMIN} exclu (ADR 0048) ; {@code TABLET} jamais. */
    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"ADMIN", "TABLET"})
    void theOtherRolesAreNeverAdmitted(Role role) {
        when(rides.rideExists(RIDE)).thenReturn(true);
        // Même celui qui serait le passager de la course.
        when(rides.passengerMayFollowStatus(USER, RIDE)).thenReturn(true);
        when(rides.passengerMayFollowDriver(USER, RIDE)).thenReturn(true);
        when(rides.driverMayFollowStatus(USER, VEHICLE, RIDE)).thenReturn(true);

        assertRefused(role, DESTINATION);
    }

    /** Chauffeur attribué sur le véhicule de sa tablette : admis, en catégorie chauffeur et en aucune autre. */
    @Test
    void theAssignedDriverSubscribesAndGetsTheDriverCategory() {
        when(rides.driverMayFollowStatus(USER, VEHICLE, RIDE)).thenReturn(true);
        Message<byte[]> subscribe = subscribeFromTablet("session-driver", VEHICLE, Role.DRIVER);

        assertThat(interceptor.preSend(subscribe, mock(MessageChannel.class))).isSameAs(subscribe);
        assertThat(audiences.sessionsTracked()).isEqualTo(1);
        assertThat(delivered("session-driver", RealtimeAudience.DRIVER)).isTrue();
        assertThat(delivered("session-driver", RealtimeAudience.BACK_OFFICE)).isFalse();
        assertThat(delivered("session-driver", RealtimeAudience.PASSENGER)).isFalse();
    }

    /** Course d'un autre chauffeur, non attribuée, inconnue ou d'une autre tablette : le même faux répond faux. */
    @Test
    void aDriverIsRefusedWhenTheRideIsNotAssignedToHimOnThisTablet() {
        when(rides.driverMayFollowStatus(USER, VEHICLE, RIDE)).thenReturn(false);
        // L'existence de la course ne suffit pas, ni le fait d'être son passager.
        when(rides.rideExists(RIDE)).thenReturn(true);
        when(rides.passengerMayFollowStatus(USER, RIDE)).thenReturn(true);

        assertThatThrownBy(() -> interceptor.preSend(
                        subscribeFromTablet("session-driver", VEHICLE, Role.DRIVER), mock(MessageChannel.class)))
                .isInstanceOfSatisfying(RealtimeRefusal.class, e -> assertThat(e.code()).isEqualTo(Code.FORBIDDEN));
        assertThat(audiences.sessionsTracked()).isZero();
    }

    /** Le véhicule demandé à la SPI est celui de la tablette de la session ; sans tablette ou tablette libre, refus. */
    @Test
    void theVehicleAskedIsTheOneOfTheSessionTablet() {
        UUID otherVehicle = UUID.fromString("0192b6f0-7777-7000-8000-0000000000aa");
        when(rides.driverMayFollowStatus(USER, VEHICLE, RIDE)).thenReturn(true);

        assertThatThrownBy(() -> interceptor.preSend(
                        subscribeFromTablet("session-other", otherVehicle, Role.DRIVER), mock(MessageChannel.class)))
                .isInstanceOf(RealtimeRefusal.class);
        assertThatThrownBy(() -> interceptor.preSend(
                        subscribeFromTablet("session-free", null, Role.DRIVER), mock(MessageChannel.class)))
                .isInstanceOf(RealtimeRefusal.class);
        assertThatThrownBy(() -> interceptor.preSend(
                        subscribe("session-no-tablet", DESTINATION, Role.DRIVER), mock(MessageChannel.class)))
                .isInstanceOf(RealtimeRefusal.class);
        verify(rides).driverMayFollowStatus(USER, otherVehicle, RIDE);
        verify(rides, times(2)).driverMayFollowStatus(USER, null, RIDE);
        assertThat(audiences.sessionsTracked()).isZero();
    }

    /** La course est relue en base à chaque abonnement. */
    @Test
    void theDriverRuleIsReadFromTheRideOnEverySubscribe() {
        when(rides.driverMayFollowStatus(USER, VEHICLE, RIDE)).thenReturn(true, false);

        interceptor.preSend(subscribeFromTablet("session-driver", VEHICLE, Role.DRIVER), mock(MessageChannel.class));
        assertThatThrownBy(() -> interceptor.preSend(
                        subscribeFromTablet("session-driver-2", VEHICLE, Role.DRIVER), mock(MessageChannel.class)))
                .isInstanceOf(RealtimeRefusal.class);
    }

    /** Le rôle {@code DRIVER} l'emporte : jamais la vue du back-office ni celle du passager, qui porteraient le compte. */
    @Test
    void aDriverTokenCarryingAnotherRoleGetsOnlyTheDriverView() {
        when(rides.rideExists(RIDE)).thenReturn(true);
        when(rides.passengerMayFollowStatus(USER, RIDE)).thenReturn(true);
        when(rides.driverMayFollowStatus(USER, VEHICLE, RIDE)).thenReturn(false);

        assertThatThrownBy(() -> interceptor.preSend(
                        subscribeFromTablet("session-mixed", VEHICLE, Role.DRIVER, Role.OPERATOR),
                        mock(MessageChannel.class)))
                .isInstanceOf(RealtimeRefusal.class);

        when(rides.driverMayFollowStatus(USER, VEHICLE, RIDE)).thenReturn(true);
        interceptor.preSend(
                subscribeFromTablet("session-mixed", VEHICLE, Role.DRIVER, Role.OPERATOR), mock(MessageChannel.class));
        assertThat(delivered("session-mixed", RealtimeAudience.DRIVER)).isTrue();
        assertThat(delivered("session-mixed", RealtimeAudience.BACK_OFFICE)).isFalse();
    }

    /** Un compte désactivé n'est pas admis, même chauffeur attribué. */
    @Test
    void aDisabledDriverAccountIsRefused() {
        when(rides.driverMayFollowStatus(USER, VEHICLE, RIDE)).thenReturn(true);
        when(users.findById(USER)).thenReturn(Optional.of(disabledUser()));

        assertThatThrownBy(() -> interceptor.preSend(
                        subscribeFromTablet("session-driver", VEHICLE, Role.DRIVER), mock(MessageChannel.class)))
                .isInstanceOfSatisfying(
                        RealtimeRefusal.class, e -> assertThat(e.code()).isEqualTo(Code.ACCOUNT_DISABLED));
    }

    @Test
    void thePassengerOfTheRideSubscribesAndGetsThePassengerCategory() {
        when(rides.passengerMayFollowStatus(USER, RIDE)).thenReturn(true);
        Message<byte[]> subscribe = subscribe(Role.PASSENGER, DESTINATION);

        assertThat(interceptor.preSend(subscribe, mock(MessageChannel.class))).isSameAs(subscribe);
        assertThat(audiences.sessionsTracked()).isEqualTo(1);
        assertThat(delivered("session-PASSENGER", RealtimeAudience.PASSENGER)).isTrue();
        assertThat(delivered("session-PASSENGER", RealtimeAudience.BACK_OFFICE)).isFalse();
    }

    /** Aucun statut n'est exigé (section 4 : « sa course ») ; la course est relue à chaque abonnement. */
    @Test
    void thePassengerRuleIsReadFromTheRideOnEverySubscribe() {
        when(rides.passengerMayFollowStatus(USER, RIDE)).thenReturn(true, false);

        interceptor.preSend(subscribe(Role.PASSENGER, DESTINATION), mock(MessageChannel.class));
        assertRefused(Role.PASSENGER, DESTINATION);
    }

    /** Le faux répond faux pour la course d'un autre passager comme pour une course inconnue. */
    @Test
    void aPassengerIsRefusedOnAnotherPassengersOrAnUnknownRide() {
        when(rides.passengerMayFollowStatus(USER, RIDE)).thenReturn(false);
        // L'existence de la course ne suffit pas au passager.
        when(rides.rideExists(RIDE)).thenReturn(true);

        assertRefused(Role.PASSENGER, DESTINATION);
        assertThat(audiences.sessionsTracked()).isZero();
    }

    /** Comme {@code getRide} : un jeton passager et chauffeur est un chauffeur (jamais la vue du passager). */
    @Test
    void aTokenCarryingPassengerAndDriverIsNotAdmittedAsAPassenger() {
        when(rides.passengerMayFollowStatus(USER, RIDE)).thenReturn(true);

        assertThatThrownBy(() -> interceptor.preSend(
                        subscribe("session-both", DESTINATION, Role.PASSENGER, Role.DRIVER), mock(MessageChannel.class)))
                .isInstanceOfSatisfying(RealtimeRefusal.class, e -> assertThat(e.code()).isEqualTo(Code.FORBIDDEN));
    }

    /** Un jeton passager et back-office suit la course comme le back-office, jamais en vue du passager. */
    @Test
    void aTokenCarryingPassengerAndStaffGetsTheBackOfficeCategory() {
        when(rides.rideExists(RIDE)).thenReturn(true);
        when(rides.passengerMayFollowStatus(USER, RIDE)).thenReturn(true);

        interceptor.preSend(
                subscribe("session-mixed", DESTINATION, Role.PASSENGER, Role.OPERATOR), mock(MessageChannel.class));

        assertThat(delivered("session-mixed", RealtimeAudience.BACK_OFFICE)).isTrue();
        assertThat(delivered("session-mixed", RealtimeAudience.PASSENGER)).isFalse();
    }

    @Test
    void anUnsubscribeAndADisconnectForgetTheCategory() {
        when(rides.rideExists(RIDE)).thenReturn(true);
        when(rides.passengerMayFollowStatus(USER, RIDE)).thenReturn(true);
        interceptor.preSend(subscribe(Role.OPERATOR, DESTINATION), mock(MessageChannel.class));
        interceptor.preSend(subscribe(Role.PASSENGER, DESTINATION), mock(MessageChannel.class));
        assertThat(delivered("session-OPERATOR", RealtimeAudience.BACK_OFFICE)).isTrue();

        interceptor.preSend(frame(StompCommand.UNSUBSCRIBE, "session-OPERATOR"), mock(MessageChannel.class));
        interceptor.preSend(frame(StompCommand.DISCONNECT, "session-PASSENGER"), mock(MessageChannel.class));

        assertThat(delivered("session-OPERATOR", RealtimeAudience.BACK_OFFICE)).isFalse();
        assertThat(delivered("session-PASSENGER", RealtimeAudience.PASSENGER)).isFalse();
        assertThat(audiences.sessionsTracked()).isZero();
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"OPERATOR", "FLEET_MANAGER", "SUPPORT"})
    void aDisabledAccountIsRefused(Role role) {
        when(rides.rideExists(RIDE)).thenReturn(true);
        when(users.findById(USER)).thenReturn(Optional.of(disabledUser()));

        assertThatThrownBy(() -> interceptor.preSend(subscribe(role, DESTINATION), mock(MessageChannel.class)))
                .isInstanceOfSatisfying(
                        RealtimeRefusal.class, e -> assertThat(e.code()).isEqualTo(Code.ACCOUNT_DISABLED));
    }

    /** Journal de l'accès du support (section 4) : compte et course, aucune donnée de course, pour {@code SUPPORT} seulement. */
    @Test
    void theSupportSubscriptionIsLoggedWithTheAccountAndTheRideOnly() {
        when(rides.rideExists(RIDE)).thenReturn(true);

        interceptor.preSend(subscribe(Role.SUPPORT, DESTINATION), mock(MessageChannel.class));

        assertThat(log.list).hasSize(1);
        assertThat(log.list.get(0).getFormattedMessage())
                .contains(USER.toString())
                .contains(RIDE.toString())
                .doesNotContain("+221");
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"OPERATOR", "FLEET_MANAGER"})
    void noSupportLogLineForTheOtherStaffRoles(Role role) {
        when(rides.rideExists(RIDE)).thenReturn(true);

        interceptor.preSend(subscribe(role, DESTINATION), mock(MessageChannel.class));

        assertThat(log.list).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "/topic/rides/pas-un-uuid/status",
        "/topic/rides//status",
        "/topic/rides/0192b6f0-7777-7000-8000-000000000007/status/",
        "/topic/rides/0192b6f0-7777-7000-8000-000000000007/status/autre",
        "/topic/rides/0192b6f0-7777-7000-8000-000000000007/statuses",
        "/topic/rides/0192b6f0-7777-7000-8000-000000000007/status*",
        "/topic/rides/*/status",
        "/topic/rides/{rideId}/status",
        // UUID en majuscules : seule la forme minuscule de getRide est servie.
        "/topic/rides/0192B6F0-7777-7000-8000-000000000007/status",
        "/topic/rides/0192b6f0-7777-7000-8000-000000000007"
    })
    void aMalformedOrNeighbouringRideDestinationIsRefused(String destination) {
        when(rides.rideExists(RIDE)).thenReturn(true);

        assertRefused(Role.OPERATOR, destination);
        assertRefused(Role.SUPPORT, destination);
    }

    private void assertRefused(Role role, String destination) {
        assertThatThrownBy(() -> interceptor.preSend(subscribe(role, destination), mock(MessageChannel.class)))
                .as(role + " " + destination)
                .isInstanceOfSatisfying(RealtimeRefusal.class, e -> assertThat(e.code()).isEqualTo(Code.FORBIDDEN));
    }

    private static DirectoryUser disabledUser() {
        return new DirectoryUser(
                USER, PhoneNumber.of("+221770000003"), "Prénom", "Nom", null, Set.of(Role.OPERATOR), false, null);
    }

    /** Vrai si le canal sortant remet à l'abonnement {@code 0} de la session la vue de {@code audience}. */
    private boolean delivered(String sessionId, RealtimeAudience audience) {
        SimpMessageHeaderAccessor accessor = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
        accessor.setSessionId(sessionId);
        accessor.setSubscriptionId("0");
        accessor.setDestination(DESTINATION);
        accessor.setHeader(RealtimeAudience.HEADER, audience.name());
        accessor.setLeaveMutable(true);
        Message<byte[]> message = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
        return audiences.outbound().preSend(message, mock(MessageChannel.class)) != null;
    }

    private static Message<byte[]> subscribe(Role role, String destination) {
        return subscribe("session-" + role, destination, role);
    }

    /** Abonnement d'une session ouverte depuis la tablette de {@code vehicle} ({@code null} : tablette libre). */
    private static Message<byte[]> subscribeFromTablet(String sessionId, UUID vehicle, Role... roles) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        accessor.setSessionId(sessionId);
        Map<String, Object> attributes = attributes(roles);
        attributes.put(
                CallingTablet.REQUEST_ATTRIBUTE,
                new CallingTablet(UUID.randomUUID(), vehicle, vehicle == null ? null : NOW));
        accessor.setSessionAttributes(attributes);
        accessor.setSubscriptionId("0");
        accessor.setDestination(DESTINATION);
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private static Message<byte[]> subscribe(String sessionId, String destination, Role... roles) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        accessor.setSessionId(sessionId);
        accessor.setSessionAttributes(attributes(roles));
        accessor.setSubscriptionId("0");
        accessor.setDestination(destination);
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    /** Trame {@code UNSUBSCRIBE} de l'abonnement {@code 0}, ou {@code DISCONNECT}, d'une session authentifiée. */
    private static Message<byte[]> frame(StompCommand command, String sessionId) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(command);
        accessor.setSessionId(sessionId);
        accessor.setSessionAttributes(attributes(Role.OPERATOR));
        if (command == StompCommand.UNSUBSCRIBE) {
            accessor.setSubscriptionId("0");
        }
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private static Map<String, Object> attributes(Role... roles) {
        Jwt jwt = Jwt.withTokenValue("jeton")
                .header("alg", "none")
                .subject(USER.toString())
                .issuedAt(NOW.minusSeconds(60))
                .expiresAt(NOW.plusSeconds(600))
                .build();
        JwtAuthenticationToken authentication = new JwtAuthenticationToken(
                jwt,
                Arrays.stream(roles).map(role -> new SimpleGrantedAuthority(role.authority())).toList(),
                jwt.getSubject());
        Map<String, Object> attributes = new HashMap<>();
        attributes.put(StompAccessInterceptor.AUTHENTICATION_ATTRIBUTE, authentication);
        return attributes;
    }
}
