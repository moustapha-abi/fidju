package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Period;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * Seuil et fenêtre de la note du chauffeur (ADR 0033) : valeurs par défaut décidées (5 notes, 12 mois), et refus de
 * démarrer sur une valeur invalide, avec le nom de la propriété (L1-SAF-02, test de démarrage).
 */
class DriverRatingPropertiesTests {

    private static final String PREFIX = "fidju.driver.rating";

    @Test
    void theDefaultsAreTheDecidedValues() {
        DriverRatingProperties properties = bind(Map.of());

        assertThat(properties.minimumRatings()).isEqualTo(5);
        assertThat(properties.window()).isEqualTo(Period.ofMonths(12));
    }

    @Test
    void theValuesCanBeSetInSpringOrIsoFormat() {
        assertThat(bind(Map.of(PREFIX + ".window", "6m", PREFIX + ".minimum-ratings", "3")))
                .isEqualTo(new DriverRatingProperties(3, Period.ofMonths(6)));
        assertThat(bind(Map.of(PREFIX + ".window", "P12M")).window()).isEqualTo(Period.ofMonths(12));
    }

    @Test
    void aThresholdBelowOneStopsTheCoreWithThePropertyName() {
        for (String value : new String[] {"0", "-1"}) {
            assertThatThrownBy(() -> bind(Map.of(PREFIX + ".minimum-ratings", value)))
                    .as(value)
                    .isInstanceOf(BindException.class)
                    .rootCause()
                    .hasMessageContaining(PREFIX + ".minimum-ratings");
        }
    }

    @Test
    void aZeroOrNegativeWindowStopsTheCoreWithThePropertyName() {
        for (String value : new String[] {"P0D", "-P1M"}) {
            assertThatThrownBy(() -> bind(Map.of(PREFIX + ".window", value)))
                    .as(value)
                    .isInstanceOf(BindException.class)
                    .rootCause()
                    .hasMessageContaining(PREFIX + ".window");
        }
    }

    /** Test de démarrage : un contexte déclarant la règle échoue à son démarrage sur un seuil inférieur à 1. */
    @Test
    void theContextDoesNotStartWithAThresholdBelowOne() {
        new ApplicationContextRunner()
                .withUserConfiguration(DriverRatingConfiguration.class)
                .withPropertyValues(PREFIX + ".minimum-ratings=0")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).rootCause().hasMessageContaining(PREFIX + ".minimum-ratings");
                });
    }

    @Test
    void theContextStartsWithTheDefaultsAndExposesThePolicy() {
        new ApplicationContextRunner()
                .withUserConfiguration(DriverRatingConfiguration.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    DriverRatingPolicy policy = context.getBean(DriverRatingPolicy.class);
                    assertThat(policy.minimumRatings()).isEqualTo(5);
                    assertThat(policy.window()).isEqualTo(Period.ofMonths(12));
                });
    }

    private static DriverRatingProperties bind(Map<String, String> values) {
        return new Binder(new MapConfigurationPropertySource(values))
                .bindOrCreate(PREFIX, Bindable.of(DriverRatingProperties.class));
    }
}
