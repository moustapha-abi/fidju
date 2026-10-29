package sn.fidju.shared;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Horloge du cœur (ADR 0015, point 3) : l'heure courante vient toujours de ce {@link Clock} en UTC, remplacé par une
 * horloge fixe dans les tests.
 */
@Configuration(proxyBeanMethods = false)
class TimeConfiguration {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
