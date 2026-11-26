package sn.fidju.safety;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.Period;
import java.time.ZoneOffset;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import sn.fidju.driver.DriverRatingPolicy;

/**
 * Durée de conservation des notes et refus de démarrer si la fenêtre de calcul de la note du chauffeur la dépasse
 * (ADR 0033, L1-SAF-02 : test de démarrage). La règle du module Chauffeurs est une doublure ({@link DriverRatingPolicy}).
 */
class SafetyRatingRetentionTests {

    private static final String RETENTION = "fidju.safety.ratings.retention";
    private static final Instant NOW = Instant.parse("2026-11-26T10:00:00Z");

    @Configuration(proxyBeanMethods = false)
    static class Collaborators {

        static Period window = Period.ofMonths(12);

        @Bean
        Clock clock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }

        @Bean
        DriverRatingPolicy policy() {
            Period configured = window;
            return new DriverRatingPolicy() {
                @Override
                public Period window() {
                    return configured;
                }

                @Override
                public int minimumRatings() {
                    return 5;
                }
            };
        }
    }

    @Test
    void theRetentionDefaultsToTwelveMonths() {
        assertThat(bind(Map.of()).retention()).isEqualTo(Period.ofMonths(12));
        assertThat(bind(Map.of(RETENTION, "18m")).retention()).isEqualTo(Period.ofMonths(18));
    }

    @Test
    void aZeroOrNegativeRetentionStopsTheCoreWithThePropertyName() {
        for (String value : new String[] {"P0D", "-P1M"}) {
            assertThatThrownBy(() -> bind(Map.of(RETENTION, value)))
                    .as(value)
                    .isInstanceOf(BindException.class)
                    .rootCause()
                    .hasMessageContaining(RETENTION);
        }
    }

    @Test
    void aWindowEqualToOrShorterThanTheRetentionIsAccepted() {
        SafetyRatingRetention.requireWindowWithinRetention(Period.ofMonths(12), Period.ofMonths(12), NOW);
        SafetyRatingRetention.requireWindowWithinRetention(Period.ofMonths(6), Period.ofMonths(12), NOW);
        SafetyRatingRetention.requireWindowWithinRetention(Period.ofMonths(12), Period.ofMonths(18), NOW);
    }

    @Test
    void aWindowLongerThanTheRetentionIsRefusedWithBothPropertyNames() {
        assertThatThrownBy(() ->
                        SafetyRatingRetention.requireWindowWithinRetention(Period.ofMonths(13), Period.ofMonths(12), NOW))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("fidju.driver.rating.window")
                .hasMessageContaining(RETENTION);
        assertThatThrownBy(() ->
                        SafetyRatingRetention.requireWindowWithinRetention(Period.ofMonths(12), Period.ofDays(30), NOW))
                .isInstanceOf(IllegalStateException.class);
    }

    /** Test de démarrage : le contexte ne démarre pas si la fenêtre dépasse la conservation, il démarre sinon. */
    @Test
    void theContextDoesNotStartWhenTheWindowExceedsTheRetention() {
        Collaborators.window = Period.ofMonths(12);
        new ApplicationContextRunner()
                .withUserConfiguration(Collaborators.class, SafetyRatingRetention.class)
                .withPropertyValues(RETENTION + "=6m")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).rootCause().hasMessageContaining(RETENTION);
                });
    }

    @Test
    void theContextStartsWithTheDecidedValues() {
        Collaborators.window = Period.ofMonths(12);
        new ApplicationContextRunner()
                .withUserConfiguration(Collaborators.class, SafetyRatingRetention.class)
                .run(context -> assertThat(context).hasNotFailed());
    }

    private static SafetyRatingProperties bind(Map<String, String> values) {
        return new Binder(new MapConfigurationPropertySource(values))
                .bindOrCreate("fidju.safety.ratings", Bindable.of(SafetyRatingProperties.class));
    }
}
