package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.Period;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.mock.env.MockEnvironment;

/**
 * Contrôles au démarrage de l'anonymisation des courses (L1-RID-05 partie 2, sections 5.2 et 5.6 du modèle), sans base
 * ni contexte Spring : durée de 12 mois au plus, de plus de 364 jours, au-dessus de toute durée de réponses
 * mémorisées du cœur.
 */
class RideAnonymizationStartupTests {

    private static final Instant NOW = Instant.parse("2027-03-15T10:00:00Z");

    private static RideAnonymizationProperties retention(Period period) {
        return new RideAnonymizationProperties(period, 500);
    }

    private static void start(Period period, MockEnvironment environment) {
        RideAnonymization.checkStartup(retention(period), NOW, RideAnonymization.idempotentRetentions(environment));
    }

    @Test
    void theDefaultsAreAccepted() {
        assertThatCode(() -> start(Period.ofMonths(12), new MockEnvironment())).doesNotThrowAnyException();
        RideAnonymizationProperties defaults = new RideAnonymizationProperties(Period.ofMonths(12), 500);
        assertThat(defaults.batchSize()).isEqualTo(500);
    }

    @Test
    void aRetentionLongerThanTwelveMonthsIsRefused() {
        assertThatThrownBy(() -> start(Period.ofMonths(13), new MockEnvironment()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("fidju.ride.anonymization.retention")
                .hasMessageContaining("12 mois");
        assertThatThrownBy(() -> start(Period.of(1, 0, 1), new MockEnvironment()))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> start(Period.ofMonths(12).plusDays(1), new MockEnvironment()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aRetentionOfThreeHundredSixtyFourDaysOrLessIsRefused() {
        assertThatThrownBy(() -> start(Period.ofDays(364), new MockEnvironment()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("364 jours");
        assertThatThrownBy(() -> start(Period.ofMonths(6), new MockEnvironment()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("364 jours");
        assertThatCode(() -> start(Period.ofDays(365), new MockEnvironment())).doesNotThrowAnyException();
    }

    @Test
    void anIdempotentResponseRetentionThatReachesTheAnonymizationIsRefused() {
        for (String module : RideAnonymization.KNOWN_IDEMPOTENT_MODULES) {
            String property = "fidju." + module + ".idempotent-responses.retention";
            // 365 jours : exactement la durée d'anonymisation de P365D, donc atteinte.
            MockEnvironment environment = new MockEnvironment().withProperty(property, "365d");
            assertThatThrownBy(() -> start(Period.ofDays(365), environment))
                    .as(module)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining(property);
            MockEnvironment above = new MockEnvironment().withProperty(property, "400d");
            assertThatThrownBy(() -> start(Period.ofMonths(12), above))
                    .as(module)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining(property);
            MockEnvironment below = new MockEnvironment().withProperty(property, "364d");
            assertThatCode(() -> start(Period.ofDays(365), below)).as(module).doesNotThrowAnyException();
        }
    }

    @Test
    void aModuleNotInTheListIsFoundInTheEnvironment() {
        MockEnvironment valid = new MockEnvironment().withProperty("fidju.futur.idempotent-responses.retention", "400d");
        assertThat(RideAnonymization.idempotentRetentions(valid))
                .containsEntry("fidju.futur.idempotent-responses.retention", Duration.ofDays(400));
        assertThatThrownBy(() -> start(Period.ofMonths(12), valid))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("fidju.futur.idempotent-responses.retention");
    }

    @Test
    void theStartupFailsThroughTheBeanConstructor() {
        MockEnvironment environment =
                new MockEnvironment().withProperty("fidju.pricing.idempotent-responses.retention", "366d");
        assertThatThrownBy(() -> new RideAnonymization(
                        null,
                        null,
                        retention(Period.ofMonths(12)),
                        Clock.fixed(NOW, ZoneOffset.UTC),
                        environment))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("fidju.pricing.idempotent-responses.retention");
    }

    @Test
    void invalidPropertiesAreRefusedWithTheirName() {
        assertThatThrownBy(() -> new RideAnonymizationProperties(Period.ofMonths(12), 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("fidju.ride.anonymization.batch-size");
        assertThatThrownBy(() -> new RideAnonymizationProperties(Period.ZERO, 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("fidju.ride.anonymization.retention");
        assertThatThrownBy(() -> new RideAnonymizationProperties(Period.ofMonths(-12), 1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /**
     * Le contrôle ne dépend d'aucun inventaire tenu à la main : chaque module du code qui déclare des réponses
     * mémorisées ({@code fidju.<module>.idempotent-responses}) figure dans la liste des modules connus. Un nouveau module
     * qui oublierait la liste serait quand même découvert dans l'environnement, mais ce test rappelle de la tenir à jour.
     */
    @Test
    void everyIdempotentResponsePropertiesOfTheCoreIsListed() {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(ConfigurationProperties.class));
        Pattern prefix = Pattern.compile("^fidju\\.([a-z0-9-]+)\\.idempotent-responses$");
        Set<String> found = new HashSet<>();
        for (BeanDefinition candidate : scanner.findCandidateComponents("sn.fidju")) {
            try {
                Class<?> type = Class.forName(candidate.getBeanClassName());
                Matcher matcher = prefix.matcher(type.getAnnotation(ConfigurationProperties.class).value());
                if (matcher.matches()) {
                    found.add(matcher.group(1));
                }
            } catch (ClassNotFoundException e) {
                throw new IllegalStateException(e);
            }
        }
        assertThat(found).isNotEmpty().containsAll(Set.of("account", "driver", "payment", "pricing", "ride", "safety", "tracking"));
        assertThat(RideAnonymization.KNOWN_IDEMPOTENT_MODULES).containsAll(found);
    }
}
