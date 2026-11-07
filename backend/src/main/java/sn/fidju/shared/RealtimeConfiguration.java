package sn.fidju.shared;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

/**
 * Point de connexion temps réel du cœur ({@code docs/api/websocket.md}, section 1) :
 *
 * <ul>
 *   <li>{@code /ws}, STOMP sur WebSocket natif, sans repli SockJS ; la poignée de main HTTP n'est pas authentifiée (un
 *       navigateur ne peut pas y poser l'en-tête {@code Authorization}) : le jeton est vérifié à la trame
 *       {@code CONNECT}, par la sécurité du module Comptes ;
 *   <li>courtier simple en mémoire de Spring (ADR 0006), sous {@code /topic} seulement ; aucune destination
 *       d'application : les clients ne font que s'abonner, toute trame {@code SEND} est refusée ;
 *   <li>battements de cœur dans les deux sens, valeurs de {@link RealtimeProperties} ;
 *   <li>ordre de publication conservé pour chaque client ({@code preservePublishOrder}) : deux transitions d'une même
 *       course validées dans la même transaction arrivent dans l'ordre (la règle de fusion par {@code revision} reste
 *       la référence, section 2).
 * </ul>
 *
 * <p>Refus d'une trame : trame {@code ERROR} au code du contrat ({@link RealtimeErrorHandler}), puis fermeture de la
 * session. Les messages sont écrits en JSON par le convertisseur de Spring Boot, avec l'{@code ObjectMapper} des
 * réponses REST (mêmes formats de dates et de nombres).
 *
 * <p>Origine de la poignée de main : réglage par défaut de Spring (même origine que le cœur, ou sans en-tête
 * {@code Origin}, cas des apps mobiles) ; le back-office de recette est servi sous le même nom que {@code /ws}.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSocketMessageBroker
@EnableConfigurationProperties(RealtimeProperties.class)
class RealtimeConfiguration implements WebSocketMessageBrokerConfigurer {

    /** Point de connexion STOMP. */
    static final String ENDPOINT = "/ws";

    /** Préfixe des destinations servies par le courtier en mémoire. */
    static final String TOPIC_PREFIX = "/topic";

    private final RealtimeProperties properties;
    private final TaskScheduler brokerScheduler;

    RealtimeConfiguration(
            RealtimeProperties properties,
            @Lazy @Qualifier("messageBrokerTaskScheduler") TaskScheduler brokerScheduler) {
        this.properties = properties;
        this.brokerScheduler = brokerScheduler;
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint(ENDPOINT);
        registry.setErrorHandler(new RealtimeErrorHandler());
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableSimpleBroker(TOPIC_PREFIX)
                .setHeartbeatValue(properties.heartbeat().toMillis())
                .setTaskScheduler(brokerScheduler);
        registry.setPreservePublishOrder(true);
    }
}
