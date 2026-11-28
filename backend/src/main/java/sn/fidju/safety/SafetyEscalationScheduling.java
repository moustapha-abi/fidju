package sn.fidju.safety;

import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * Planificateur propre à la tâche d'escalade des alertes de sécurité (voir {@link SafetyEscalationRunner}) : un seul fil
 * nommé {@code safety-escalation-N}, séparé du planificateur commun ({@code shared.SchedulingConfiguration}) et de celui
 * du courtier STOMP. Les appels réseau lents du fournisseur de SMS n'y bloquent donc ni l'expiration des propositions ni
 * l'alerte « téléphone silencieux ».
 *
 * <p>Le bean n'est pas candidat à l'injection par type ({@code autowireCandidate = false}) : il ne remplace pas le
 * planificateur principal pour les autres tâches ; seule la tâche d'escalade le désigne, par son nom
 * ({@code @Scheduled(scheduler = ...)}). Un fil et un délai fixe entre les passes : jamais deux passes en même temps. À la
 * fermeture du contexte, la passe en cours est menée à son terme (au plus son budget plus un appel), puis le fil s'arrête.
 */
@Configuration(proxyBeanMethods = false)
class SafetyEscalationScheduling {

    /** Nom du bean, référencé par {@code @Scheduled(scheduler = ...)}. */
    static final String SCHEDULER_BEAN = "safetyEscalationScheduler";

    /** Préfixe du nom du fil. */
    static final String THREAD_NAME_PREFIX = "safety-escalation-";

    /** Marge d'attente de l'arrêt au-delà du pire cas d'une passe. */
    private static final Duration SHUTDOWN_MARGIN = Duration.ofSeconds(5);

    @Bean(name = SCHEDULER_BEAN, autowireCandidate = false)
    ThreadPoolTaskScheduler safetyEscalationScheduler(SafetyEscalationProperties properties) {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix(THREAD_NAME_PREFIX);
        scheduler.setRemoveOnCancelPolicy(true);
        scheduler.setWaitForTasksToCompleteOnShutdown(true);
        Duration worstCase = properties.passBudget().plus(properties.sendBudget()).plus(SHUTDOWN_MARGIN);
        scheduler.setAwaitTerminationSeconds((int) Math.min(Integer.MAX_VALUE, worstCase.toSeconds()));
        return scheduler;
    }
}
