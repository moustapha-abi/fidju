package sn.fidju.tracking;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Horloge simulée des tests des alertes ({@link SilentTabletIntegrationTests}, {@link AlertApiIntegrationTests}) : elle
 * remplace l'horloge du cœur, et chaque test la règle puis l'avance à la main pour franchir le délai de la tablette
 * silencieuse sans attendre.
 */
@TestConfiguration(proxyBeanMethods = false)
class AlertTestClockConfiguration {

    @Bean
    @Primary
    SettableClock alertTestClock() {
        return new SettableClock();
    }

    /** Horloge en UTC, réglée et avancée par le test. */
    static final class SettableClock extends Clock {

        private final AtomicReference<Instant> now =
                new AtomicReference<>(Instant.now().truncatedTo(ChronoUnit.MILLIS));

        void set(Instant instant) {
            now.set(instant);
        }

        void advance(Duration duration) {
            now.updateAndGet(current -> current.plus(duration));
        }

        @Override
        public Instant instant() {
            return now.get();
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
