package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** Limite globale des SMS de code, sans Spring, avec une horloge que le test avance à la main. */
class OtpSmsBudgetTests {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-01T08:00:00Z"));

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    private OtpSmsBudget budget(Integer limit, Duration window) {
        return new OtpSmsBudget(
                new OtpProperties(6, Duration.ofMinutes(5), 5, Duration.ofMinutes(15), 3, Duration.ofHours(1), null,
                        limit, window, null, 4, 100),
                clock,
                meters);
    }

    /** N3 : chaque refus de la limite globale est compté ; une demande admise ne l'est pas. */
    @Test
    void countsEveryRefusalInTheGlobalLimitReachedMetric() {
        OtpSmsBudget budget = budget(1, Duration.ofMinutes(10));

        assertThat(budget.tryAcquire()).isEmpty();
        assertThat(meters.counter(OtpSmsBudget.METER_REACHED).count()).isZero();
        assertThat(budget.tryAcquire()).isPresent();
        assertThat(budget.tryAcquire()).isPresent();

        assertThat(meters.counter(OtpSmsBudget.METER_REACHED).count()).isEqualTo(2.0);
    }

    @Test
    void admitsUpToTheLimitThenRefusesWithTheTimeLeftInTheWindow() {
        OtpSmsBudget budget = budget(2, Duration.ofMinutes(10));

        assertThat(budget.tryAcquire()).isEmpty();
        assertThat(budget.tryAcquire()).isEmpty();
        clock.advance(Duration.ofMinutes(4));
        assertThat(budget.tryAcquire()).contains(Duration.ofMinutes(6));
    }

    @Test
    void aRefusalDoesNotCount() {
        OtpSmsBudget budget = budget(1, Duration.ofMinutes(10));
        assertThat(budget.tryAcquire()).isEmpty();
        for (int i = 0; i < 5; i++) {
            assertThat(budget.tryAcquire()).isPresent();
        }
        clock.advance(Duration.ofMinutes(10));

        assertThat(budget.tryAcquire()).isEmpty();
        assertThat(budget.tryAcquire()).isPresent();
    }

    @Test
    void theCounterRestartsWhenTheWindowHasPassed() {
        OtpSmsBudget budget = budget(1, Duration.ofMinutes(1));
        assertThat(budget.tryAcquire()).isEmpty();
        assertThat(budget.tryAcquire()).isPresent();

        clock.advance(Duration.ofMinutes(1));

        assertThat(budget.tryAcquire()).isEmpty();
    }

    @Test
    void withoutConfigurationNothingIsCountedNorRefused() {
        OtpSmsBudget budget = budget(null, null);

        assertThat(budget.isConfigured()).isFalse();
        for (int i = 0; i < 100; i++) {
            assertThat(budget.tryAcquire()).isEmpty();
        }
    }
}
