package sn.fidju.account.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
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
 * Autorisation des abonnements par rôle ({@code docs/api/websocket.md}, section 4), sans serveur : trame
 * {@code SUBSCRIBE} d'une session déjà authentifiée par {@code CONNECT} (authentification posée dans ses attributs).
 *
 * <p>{@code /topic/fleet/positions} : {@code OPERATOR}, {@code FLEET_MANAGER}, {@code SUPPORT} et {@code ADMIN} admis
 * (ADR 0043 et 0044, C5) ; {@code PASSENGER}, {@code DRIVER} et {@code TABLET} refusés ({@code FORBIDDEN}). Le rôle
 * {@code TABLET} n'ouvre en pratique aucune session (refus au {@code CONNECT}, test d'intégration) : ce test vérifie
 * aussi la défense au {@code SUBSCRIBE}.
 *
 * <p>{@code /topic/alerts} (sections 3.3 et 4, L1-TRK-02) : mêmes quatre rôles admis, mêmes refus ; correspondance exacte
 * de la destination.
 *
 * <p>{@code /topic/alerts/driver-records} (section 3.7) : {@code FLEET_MANAGER} et {@code ADMIN}.
 *
 * <p>{@code /topic/alerts/driver-activity} (section 3.8) : {@code FLEET_MANAGER} seul.
 */
class StompAccessInterceptorSubscribeTests {

    private static final Instant NOW = Instant.parse("2026-11-08T10:00:00Z");
    private static final String FLEET_POSITIONS = "/topic/fleet/positions";
    private static final String FLEET_RIDES = "/topic/fleet/rides";
    private static final String ALERTS = "/topic/alerts";
    private static final String DRIVER_ACTIVITY = "/topic/alerts/driver-activity";

    private final StompAccessInterceptor interceptor = new StompAccessInterceptor(
            token -> {
                throw new AssertionError("Aucun CONNECT dans ces tests.");
            },
            jwt -> null,
            new TabletEntryControls(null, null),
            mock(UserDirectory.class),
            Clock.fixed(NOW, ZoneOffset.UTC),
            new StompSessions(mock(TaskScheduler.class), mock(MessageChannel.class)),
            mock(RideRealtimeAccess.class),
            new RideStatusAudiences());

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN"})
    void theBackOfficeRolesSubscribeToFleetPositions(Role role) {
        Message<byte[]> subscribe = subscribe(role, FLEET_POSITIONS);

        assertThat(interceptor.preSend(subscribe, mock(MessageChannel.class))).isSameAs(subscribe);
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"PASSENGER", "DRIVER", "TABLET"})
    void theOtherRolesCannotSubscribeToFleetPositions(Role role) {
        assertThatThrownBy(() -> interceptor.preSend(subscribe(role, FLEET_POSITIONS), mock(MessageChannel.class)))
                .isInstanceOfSatisfying(RealtimeRefusal.class, e -> assertThat(e.code()).isEqualTo(Code.FORBIDDEN));
    }

    /** Les quatre rôles du contrat, et eux seuls : la table des abonnés suit la section 4. */
    @Test
    void theSubscribersOfFleetPositionsAreTheFourBackOfficeRoles() {
        assertThat(StompAccessInterceptor.SUBSCRIBERS.get(FLEET_POSITIONS))
                .containsExactlyInAnyOrder(Role.OPERATOR, Role.FLEET_MANAGER, Role.SUPPORT, Role.ADMIN);
    }

    /** L'ouverture de {@code /topic/fleet/positions} à {@code ADMIN} ne change rien à {@code /topic/fleet/rides}. */
    @Test
    void anAdminStillCannotSubscribeToFleetRides() {
        assertThatThrownBy(() -> interceptor.preSend(subscribe(Role.ADMIN, FLEET_RIDES), mock(MessageChannel.class)))
                .isInstanceOfSatisfying(RealtimeRefusal.class, e -> assertThat(e.code()).isEqualTo(Code.FORBIDDEN));
    }

    /** Destination voisine, par préfixe ou suffixe : refusée, la table ne connaît que les destinations exactes. */
    @Test
    void aNeighbouringDestinationIsRefused() {
        assertThatThrownBy(() -> interceptor.preSend(
                        subscribe(Role.OPERATOR, FLEET_POSITIONS + "/0190d0a0-0000-7000-8000-000000000001"),
                        mock(MessageChannel.class)))
                .isInstanceOfSatisfying(RealtimeRefusal.class, e -> assertThat(e.code()).isEqualTo(Code.FORBIDDEN));
    }

    // ---------------------------------------------------------------- /user/queue/dispatch/offers

    private static final String DISPATCH_OFFERS = "/user/queue/dispatch/offers";

    /** Propositions de course (section 3.6) : le chauffeur seul s'abonne à sa file personnelle. */
    @Test
    void theDriverSubscribesToItsDispatchOffers() {
        Message<byte[]> subscribe = subscribe(Role.DRIVER, DISPATCH_OFFERS);

        assertThat(interceptor.preSend(subscribe, mock(MessageChannel.class))).isSameAs(subscribe);
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"PASSENGER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET"})
    void theOtherRolesCannotSubscribeToDispatchOffers(Role role) {
        assertThatThrownBy(() -> interceptor.preSend(subscribe(role, DISPATCH_OFFERS), mock(MessageChannel.class)))
                .isInstanceOfSatisfying(RealtimeRefusal.class, e -> assertThat(e.code()).isEqualTo(Code.FORBIDDEN));
    }

    @Test
    void theSubscribersOfDispatchOffersAreTheDriversOnly() {
        assertThat(StompAccessInterceptor.SUBSCRIBERS.get(DISPATCH_OFFERS)).containsExactly(Role.DRIVER);
    }

    /** La file du courtier et la file d'un autre utilisateur ne sont pas des destinations de client : refusées. */
    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {
        "/queue/dispatch/offers", "/queue/dispatch/offers-user1", "/user/queue/dispatch/offers/", "/user/queue/dispatch",
        "/user/0190d0a0-0000-7000-8000-000000000001/queue/dispatch/offers"
    })
    void theBrokerQueueAndNeighbouringDestinationsAreRefusedToTheDriver(String destination) {
        assertThatThrownBy(() -> interceptor.preSend(subscribe(Role.DRIVER, destination), mock(MessageChannel.class)))
                .isInstanceOfSatisfying(RealtimeRefusal.class, e -> assertThat(e.code()).isEqualTo(Code.FORBIDDEN));
    }

    // ---------------------------------------------------------------- /topic/alerts

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN"})
    void theBackOfficeRolesSubscribeToAlerts(Role role) {
        Message<byte[]> subscribe = subscribe(role, ALERTS);

        assertThat(interceptor.preSend(subscribe, mock(MessageChannel.class))).isSameAs(subscribe);
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"PASSENGER", "DRIVER", "TABLET"})
    void theOtherRolesCannotSubscribeToAlerts(Role role) {
        assertThatThrownBy(() -> interceptor.preSend(subscribe(role, ALERTS), mock(MessageChannel.class)))
                .isInstanceOfSatisfying(RealtimeRefusal.class, e -> assertThat(e.code()).isEqualTo(Code.FORBIDDEN));
    }

    /** Les quatre rôles du contrat, et eux seuls : la table des abonnés suit la section 4. */
    @Test
    void theSubscribersOfAlertsAreTheFourBackOfficeRoles() {
        assertThat(StompAccessInterceptor.SUBSCRIBERS.get(ALERTS))
                .containsExactlyInAnyOrder(Role.OPERATOR, Role.FLEET_MANAGER, Role.SUPPORT, Role.ADMIN);
    }

    // ---------------------------------------------------------------- /topic/alerts/driver-activity

    @Test
    void theFleetManagerSubscribesToDriverActivityAlerts() {
        Message<byte[]> subscribe = subscribe(Role.FLEET_MANAGER, DRIVER_ACTIVITY);

        assertThat(interceptor.preSend(subscribe, mock(MessageChannel.class))).isSameAs(subscribe);
        assertThat(StompAccessInterceptor.SUBSCRIBERS.get(DRIVER_ACTIVITY)).containsExactly(Role.FLEET_MANAGER);
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"PASSENGER", "DRIVER", "TABLET", "OPERATOR", "SUPPORT", "ADMIN"})
    void theOtherRolesCannotSubscribeToDriverActivityAlerts(Role role) {
        assertThatThrownBy(() -> interceptor.preSend(subscribe(role, DRIVER_ACTIVITY), mock(MessageChannel.class)))
                .isInstanceOfSatisfying(RealtimeRefusal.class, e -> assertThat(e.code()).isEqualTo(Code.FORBIDDEN));
    }

    /** Plusieurs rôles : un seul rôle admis suffit. */
    @Test
    void aTokenWithFleetManagerAmongItsRolesSubscribesToDriverActivityAlerts() {
        Message<byte[]> subscribe = subscribe(Set.of(Role.FLEET_MANAGER, Role.OPERATOR), DRIVER_ACTIVITY);

        assertThat(interceptor.preSend(subscribe, mock(MessageChannel.class))).isSameAs(subscribe);
    }

    /** Le cumul des autres rôles du back-office n'ouvre pas la destination. */
    @Test
    void theOtherBackOfficeRolesTogetherCannotSubscribeToDriverActivityAlerts() {
        Message<byte[]> subscribe = subscribe(Set.of(Role.OPERATOR, Role.SUPPORT, Role.ADMIN), DRIVER_ACTIVITY);

        assertThatThrownBy(() -> interceptor.preSend(subscribe, mock(MessageChannel.class)))
                .isInstanceOfSatisfying(RealtimeRefusal.class, e -> assertThat(e.code()).isEqualTo(Code.FORBIDDEN));
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"FLEET_MANAGER", "ADMIN"})
    void theFleetManagerAndTheAdminSubscribeToDriverRecordsAlerts(Role role) {
        Message<byte[]> subscribe = subscribe(role, ALERTS + "/driver-records");

        assertThat(interceptor.preSend(subscribe, mock(MessageChannel.class))).isSameAs(subscribe);
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"FLEET_MANAGER", "ADMIN"}, mode = EnumSource.Mode.EXCLUDE)
    void theOtherRolesCannotSubscribeToDriverRecordsAlerts(Role role) {
        assertThatThrownBy(() -> interceptor.preSend(
                        subscribe(role, ALERTS + "/driver-records"), mock(MessageChannel.class)))
                .isInstanceOfSatisfying(RealtimeRefusal.class, e -> assertThat(e.code()).isEqualTo(Code.FORBIDDEN));
    }

    /** Toute destination voisine est refusée ; {@code /topic/alerts} ne vaut pas préfixe. */
    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN"})
    void theReservedAndNeighbouringAlertDestinationsAreRefused(Role role) {
        for (String destination : List.of(
                ALERTS + "/driver-records/", DRIVER_ACTIVITY + "/", DRIVER_ACTIVITY + "*", ALERTS + "/driver-*",
                ALERTS + "/", ALERTS + "/*", ALERTS + "/**", "/topic/alerts*", "/topic/alert",
                "/topic/alerts/" + UUID.randomUUID())) {
            assertThatThrownBy(() -> interceptor.preSend(subscribe(role, destination), mock(MessageChannel.class)))
                    .as(destination)
                    .isInstanceOfSatisfying(
                            RealtimeRefusal.class, e -> assertThat(e.code()).isEqualTo(Code.FORBIDDEN));
        }
    }

    private static Message<byte[]> subscribe(Role role, String destination) {
        return subscribe(Set.of(role), destination);
    }

    private static Message<byte[]> subscribe(Set<Role> roles, String destination) {
        Jwt jwt = Jwt.withTokenValue("jeton")
                .header("alg", "none")
                .subject(UUID.fromString("7d1f6a5e-3b0c-4c55-9a2e-0f3a1b2c4d5e").toString())
                .issuedAt(NOW.minusSeconds(60))
                .expiresAt(NOW.plusSeconds(600))
                .build();
        JwtAuthenticationToken authentication =
                new JwtAuthenticationToken(
                jwt,
                roles.stream().map(role -> new SimpleGrantedAuthority(role.authority())).toList(),
                jwt.getSubject());
        Map<String, Object> attributes = new HashMap<>();
        attributes.put(StompAccessInterceptor.AUTHENTICATION_ATTRIBUTE, authentication);
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        accessor.setSessionId("session-" + roles);
        accessor.setSessionAttributes(attributes);
        accessor.setSubscriptionId("0");
        accessor.setDestination(destination);
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }
}
