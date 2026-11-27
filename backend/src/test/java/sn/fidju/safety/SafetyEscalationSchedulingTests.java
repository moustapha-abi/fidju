package sn.fidju.safety;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.transaction.PlatformTransactionManager;
import sn.fidju.notification.SafetyEscalationSms;
import sn.fidju.tracking.AlertEscalations;

/**
 * La passe d'escalade tourne sur son planificateur dédié (un fil {@code safety-escalation-}), pas sur le planificateur
 * commun du cœur ({@code scheduling-}), sans base : le vrai {@link SafetyEscalationRunner} est câblé avec des
 * collaborateurs simulés dans un petit contexte Spring.
 */
class SafetyEscalationSchedulingTests {

    @Test
    void theScheduledPassRunsOnTheDedicatedSingleThreadScheduler() throws Exception {
        CompletableFuture<String> thread = new CompletableFuture<>();
        SafetyEscalationQueue queue = mock(SafetyEscalationQueue.class);
        when(queue.due(any(), anyInt(), any())).thenAnswer(invocation -> {
            thread.complete(Thread.currentThread().getName());
            return List.of();
        });

        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            TestPropertyValues.of("fidju.safety.escalation.poll-interval=PT0.1S").applyTo(context);
            context.registerBean(SafetyEscalationQueue.class, () -> queue);
            context.registerBean(AlertEscalations.class, () -> mock(AlertEscalations.class));
            context.registerBean(SafetyEscalationSettingsService.class, () -> mock(SafetyEscalationSettingsService.class));
            context.registerBean(SafetyEscalationSms.class, () -> mock(SafetyEscalationSms.class));
            context.registerBean(Clock.class, Clock::systemUTC);
            context.registerBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class));
            // Planificateur commun du cœur, comme shared/SchedulingConfiguration : c'est lui que l'injection doit rendre.
            ThreadPoolTaskScheduler shared = new ThreadPoolTaskScheduler();
            shared.setThreadNamePrefix("scheduling-");
            context.registerBean("taskScheduler", ThreadPoolTaskScheduler.class, () -> shared);
            context.register(SafetyEscalationRunner.class, SafetyEscalationScheduling.class);
            context.refresh();

            assertThat(thread.get(15, TimeUnit.SECONDS))
                    .startsWith(SafetyEscalationScheduling.THREAD_NAME_PREFIX)
                    .doesNotStartWith("scheduling-");
            ThreadPoolTaskScheduler scheduler =
                    context.getBean(SafetyEscalationScheduling.SCHEDULER_BEAN, ThreadPoolTaskScheduler.class);
            // Un seul fil : deux passes ne se chevauchent pas.
            assertThat(scheduler.getScheduledThreadPoolExecutor().getCorePoolSize()).isEqualTo(1);
            // Ce planificateur ne devient jamais celui des autres tâches planifiées.
            // (stream() énumère aussi les beans non candidats, et un bean non candidat resté seul de son type peut encore
            // être rendu par getIfAvailable() : on vérifie la définition, puis qu'à côté du planificateur commun,
            // l'injection par type rend toujours ce dernier.)
            assertThat(context.getBeanFactory()
                            .getBeanDefinition(SafetyEscalationScheduling.SCHEDULER_BEAN)
                            .isAutowireCandidate())
                    .isFalse();
            assertThat(context.getBeanProvider(TaskScheduler.class).getIfAvailable()).isSameAs(shared);
            assertThat(context.getBean(TaskScheduler.class)).isSameAs(shared);
        }
    }

    @Test
    void theSchedulerStopsWithTheContext() {
        ThreadPoolTaskScheduler scheduler;
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.registerBean(
                    SafetyEscalationProperties.class,
                    () -> new SafetyEscalationProperties(
                            Duration.ofSeconds(10), 20, Duration.ofSeconds(10), Duration.ofSeconds(30)));
            context.register(SafetyEscalationScheduling.class);
            context.refresh();
            scheduler = context.getBean(SafetyEscalationScheduling.SCHEDULER_BEAN, ThreadPoolTaskScheduler.class);
            assertThat(scheduler.getScheduledThreadPoolExecutor().isShutdown()).isFalse();
        }
        assertThat(scheduler.getScheduledThreadPoolExecutor().isShutdown()).isTrue();
    }
}
