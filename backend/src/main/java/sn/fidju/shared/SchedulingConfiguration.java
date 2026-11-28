package sn.fidju.shared;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.task.ThreadPoolTaskSchedulerBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * Planificateur des tâches {@code @Scheduled} et {@code SchedulingConfigurer} du cœur (purges, alerte « tablette
 * silencieuse », échéances d'entretien par date, reprise des livraisons d'événements).
 *
 * <p>Le temps réel ({@link RealtimeConfiguration}) crée le planificateur du courtier STOMP
 * ({@code messageBrokerTaskScheduler}, fils {@code MessageBroker-}) ; sa seule présence ferait renoncer Spring Boot à
 * son planificateur par défaut, et les tâches planifiées tourneraient alors sur le pool du courtier. Ce bean, nommé
 * {@code taskScheduler} (nom que Spring cherche quand plusieurs planificateurs existent) et principal, rétablit un
 * planificateur dédié, construit par le constructeur de Spring Boot : il reprend les réglages
 * {@code spring.task.scheduling.*} (un fil, préfixe {@code scheduling-} par défaut), comme avant le temps réel. Le
 * courtier garde le sien, injecté par son nom.
 */
@Configuration(proxyBeanMethods = false)
class SchedulingConfiguration {

    @Bean(name = "taskScheduler")
    @Primary
    ThreadPoolTaskScheduler taskScheduler(ObjectProvider<ThreadPoolTaskSchedulerBuilder> builder) {
        return builder.getIfAvailable(ThreadPoolTaskSchedulerBuilder::new).build();
    }
}
