package sn.fidju.account.security;

import java.time.Clock;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import sn.fidju.account.RideRealtimeAccess;
import sn.fidju.account.UserDirectory;

/**
 * Sécurité du canal entrant STOMP : pose {@link StompAccessInterceptor} en tête des intercepteurs du canal des trames
 * reçues des clients. Le point de connexion et le courtier sont configurés par le paquet partagé
 * ({@code sn.fidju.shared.RealtimeConfiguration}).
 *
 * <p>Le décodeur des jetons et le convertisseur des rôles sont ceux de l'API REST ({@link SecurityConfiguration}). Le
 * registre des sessions ouvertes ({@link StompSessions}) porte l'expiration des jetons et la fermeture des sessions d'un
 * compte ({@link AccountSessions}) ; il reçoit à la demande le planificateur du courtier et le canal sortant.
 * {@link RideStatusAudiences} pose, sur le canal sortant, le filtre par catégorie de {@code /topic/rides/{rideId}/status}.
 */
@Configuration(proxyBeanMethods = false)
@Order(Ordered.HIGHEST_PRECEDENCE + 99)
class StompSecurityConfiguration implements WebSocketMessageBrokerConfigurer {

    private final StompAccessInterceptor interceptor;
    private final RideStatusAudiences audiences;

    StompSecurityConfiguration(
            JwtDecoder jwtDecoder,
            ClientRolePolicy policy,
            TabletEntryControls tabletEntryControls,
            UserDirectory users,
            Clock clock,
            StompSessions sessions,
            RideRealtimeAccess rides,
            RideStatusAudiences audiences) {
        this.audiences = audiences;
        this.interceptor = new StompAccessInterceptor(
                jwtDecoder,
                SecurityConfiguration.jwtAuthenticationConverter(policy),
                tabletEntryControls,
                users,
                clock,
                sessions,
                rides,
                audiences);
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(interceptor);
    }

    /** Filtrage par catégorie de {@code /topic/rides/{rideId}/status} ({@code websocket.md}, section 3.4). */
    @Override
    public void configureClientOutboundChannel(ChannelRegistration registration) {
        registration.interceptors(audiences.outbound());
    }
}
