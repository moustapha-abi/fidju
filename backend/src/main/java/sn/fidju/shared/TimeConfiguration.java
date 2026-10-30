package sn.fidju.shared;

import java.time.Clock;
import java.time.ZoneId;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Horloge du cœur (ADR 0015, point 3) : l'heure courante vient toujours de ce {@link Clock} en UTC, remplacé par une
 * horloge fixe dans les tests. Fuseau métier (point 5) : {@link BusinessZone}, lu dans {@code fidju.business-zone}.
 */
@Configuration(proxyBeanMethods = false)
class TimeConfiguration {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    /** Propriété obligatoire (fixée dans {@code application.yml}) ; un fuseau inconnu empêche le démarrage. */
    @Bean
    BusinessZone businessZone(@Value("${fidju.business-zone}") String zone) {
        return new BusinessZone(ZoneId.of(zone));
    }
}
