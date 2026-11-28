package sn.fidju.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.Scheduled;
import sn.fidju.TestDatabaseConfiguration;

/**
 * Les tâches planifiées du cœur ({@code @Scheduled}) ne tournent pas sur le planificateur du courtier STOMP
 * ({@code messageBrokerTaskScheduler}, fils {@code MessageBroker-}), mais sur le planificateur dédié
 * {@code taskScheduler} ({@link SchedulingConfiguration}), aux réglages {@code spring.task.scheduling.*} de Spring Boot
 * (préfixe {@code scheduling-} par défaut).
 */
@SpringBootTest
@Import({TestDatabaseConfiguration.class, ScheduledTasksSchedulerIntegrationTests.ProbeConfiguration.class})
class ScheduledTasksSchedulerIntegrationTests {

    @Autowired
    private ApplicationContext context;

    @Test
    void scheduledTasksRunOnTheDedicatedSchedulerNotOnTheBrokerOne() throws Exception {
        String thread = ProbeTask.THREAD.get(15, TimeUnit.SECONDS);

        assertThat(thread).doesNotStartWith("MessageBroker").startsWith("scheduling-");
        assertThat(context.getBean("taskScheduler")).isNotSameAs(context.getBean("messageBrokerTaskScheduler"));
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ProbeConfiguration {

        @Bean
        ProbeTask schedulerProbeTask() {
            return new ProbeTask();
        }
    }

    /** Tâche témoin : retient le nom du fil de sa première exécution. */
    static class ProbeTask {

        static final CompletableFuture<String> THREAD = new CompletableFuture<>();

        // Première exécution aussitôt le contexte prêt, puis rarement : le contexte reste en cache pendant les tests.
        @Scheduled(fixedDelay = 60_000)
        void run() {
            THREAD.complete(Thread.currentThread().getName());
        }
    }
}
