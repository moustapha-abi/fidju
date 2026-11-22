package sn.fidju.payment;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Horloge simulée de {@link UnpaidRidesApiIntegrationTests} : elle remplace l'horloge du cœur, pour que les courses aux
 * dates écrites en dur ne sortent pas de la liste avec le temps (borne de séjour de 90 jours, ADR 0061, décision 9) et
 * pour franchir la borne à la seconde près. Chaque test la règle.
 */
@TestConfiguration(proxyBeanMethods = false)
class UnpaidRideTestClockConfiguration {

    @Bean
    @Primary
    SettableClock unpaidRideTestClock() {
        return new SettableClock();
    }

    /** Horloge en UTC, réglée par le test. */
    static final class SettableClock extends Clock {

        private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-11-06T09:00:00Z"));

        void set(Instant instant) {
            now.set(instant);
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
