package sn.fidju.account.security;

import java.time.Clock;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import sn.fidju.account.UserDirectory;

/**
 * Sécurité du canal entrant STOMP : pose {@link StompAccessInterceptor} en tête des intercepteurs du canal des trames
 * reçues des clients. Le point de connexion et le courtier sont configurés par le paquet partagé
 * ({@code sn.fidju.shared.RealtimeConfiguration}).
 *
 * <p>Le décodeur des jetons et le convertisseur des rôles sont ceux de l'API REST ({@link SecurityConfiguration}). Le
 * planificateur du courtier et le canal sortant sont injectés à la demande ({@code @Lazy}) : ils sont créés par la même
 * configuration que le canal entrant.
 */
@Configuration(proxyBeanMethods = false)
@Order(Ordered.HIGHEST_PRECEDENCE + 99)
class StompSecurityConfiguration implements WebSocketMessageBrokerConfigurer {

    private final StompAccessInterceptor interceptor;

    StompSecurityConfiguration(
            JwtDecoder jwtDecoder,
            ClientRolePolicy policy,
            TabletEntryControls tabletEntryControls,
            UserDirectory users,
            Clock clock,
            @Lazy @Qualifier("messageBrokerTaskScheduler") TaskScheduler brokerScheduler,
            @Lazy @Qualifier("clientOutboundChannel") MessageChannel clientOutboundChannel) {
        this.interceptor = new StompAccessInterceptor(
                jwtDecoder,
                SecurityConfiguration.jwtAuthenticationConverter(policy),
                tabletEntryControls,
                users,
                clock,
                brokerScheduler,
                clientOutboundChannel);
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(interceptor);
    }
}
