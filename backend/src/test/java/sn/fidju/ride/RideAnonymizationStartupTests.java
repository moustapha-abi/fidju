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
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.boot.convert.DurationStyle;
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
        assertThatThrownBy(() -> start(Period.ofYears(2), new MockEnvironment()))
                .isInstanceOf(IllegalStateException.class);
        assertThatCode(() -> start(Period.ofYears(1), new MockEnvironment())).doesNotThrowAnyException();
    }

    @Test
    void aRetentionOfThreeHundredSixtyFourDaysOrLessIsRefused() {
        assertThatThrownBy(() -> start(Period.ofMonths(6), new MockEnvironment()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("364 jours");
        assertThatThrownBy(() -> start(Period.ofMonths(11), new MockEnvironment()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aRetentionExpressedInDaysIsRefused() {
        for (Period period :
                new Period[] {Period.ofDays(365), Period.ofDays(366), Period.of(0, 12, 1), Period.of(1, 0, 1)}) {
            assertThatThrownBy(() -> new RideAnonymizationProperties(period, 500))
                    .as(period.toString())
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("fidju.ride.anonymization.retention")
                    .hasMessageContaining("sans jours");
        }
    }

    @Test
    void anIdempotentResponseRetentionThatReachesTheAnonymizationIsRefused() {
        for (String module : RideAnonymization.KNOWN_IDEMPOTENT_MODULES) {
            String property = "fidju." + module + ".idempotent-responses.retention";
            // 365 jours : exactement la durée d'anonymisation de P12M à la date du test, donc atteinte.
            MockEnvironment environment = new MockEnvironment().withProperty(property, "365d");
            assertThatThrownBy(() -> start(Period.ofMonths(12), environment))
                    .as(module)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining(property);
            MockEnvironment above = new MockEnvironment().withProperty(property, "400d");
            assertThatThrownBy(() -> start(Period.ofMonths(12), above))
                    .as(module)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining(property);
            MockEnvironment below = new MockEnvironment().withProperty(property, "364d");
            assertThatCode(() -> start(Period.ofMonths(12), below)).as(module).doesNotThrowAnyException();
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
                        environment,
                        null))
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

    @Test
    void theConstraintNameIsTheOnlyThingTakenFromADatabaseMessage() {
        String english = "ERROR: new row for relation \"rides\" violates check constraint \"rides_anonymized_ck\"\n"
                + "  Detail: Failing row contains (0190d0a0-0000-7000-8000-0000000007a1, OPERATEUR, +221700000007,"
                + " Nom fictif, fr, Indication fictive).";
        org.springframework.dao.DataIntegrityViolationException wrapped =
                new org.springframework.dao.DataIntegrityViolationException(
                        "PreparedStatementCallback; SQL [UPDATE ...]; " + english, new RuntimeException(english));
        assertThat(RideAnonymization.constraintOf(wrapped)).isEqualTo("rides_anonymized_ck");
    }

    @Test
    void theConstraintNameIsReadFromAFrenchMessage() {
        String french = "ERREUR: la nouvelle ligne de la relation \u00ab rides \u00bb viole la contrainte de"
                + " v\u00e9rification \u00ab rides_anonymized_ck \u00bb\n  D\u00e9tail : La ligne en \u00e9chec"
                + " contient (+221700000007, Nom fictif).";
        assertThat(RideAnonymization.constraintOf(new RuntimeException(french))).isEqualTo("rides_anonymized_ck");
        assertThat(RideAnonymization.constraintOf(new RuntimeException(
                        "ERREUR: doublon, contrainte d'unicit\u00e9 \u00ab rides_pk \u00bb")))
                .isEqualTo("rides_pk");
    }

    @Test
    void theGuardMessageNamesTheGuardAndAnythingElseIsUnknown() {
        assertThat(RideAnonymization.constraintOf(new RuntimeException(
                        "ERROR: rides_anonymized_guard : une colonne effac\u00e9e ne se r\u00e9\u00e9crit pas")))
                .isEqualTo("rides_anonymized_guard");
        assertThat(RideAnonymization.constraintOf(new RuntimeException("connexion perdue +221700000007")))
                .isEqualTo("inconnue");
        assertThat(RideAnonymization.constraintOf(new RuntimeException((String) null))).isEqualTo("inconnue");
    }

    /**
     * Le contrôle ne dépend d'aucun inventaire tenu à la main : chaque module du code qui déclare des réponses
     * mémorisées ({@code fidju.<module>.idempotent-responses}) figure dans la liste des modules connus. Un nouveau module
     * qui oublierait la liste serait quand même découvert dans l'environnement, mais ce test rappelle de la tenir à jour.
     */
    @Test
    void everyIdempotentResponsePropertiesOfTheCoreIsListed() throws ReflectiveOperationException {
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
                    assertThat(defaultRetention(type))
                            .as("valeur par défaut de %s", type.getSimpleName())
                            .isLessThan(Duration.ofDays(365));
                }
            } catch (ClassNotFoundException e) {
                throw new IllegalStateException(e);
            }
        }
        assertThat(found).isNotEmpty().containsAll(Set.of(
                "account", "dispatch", "driver", "notification", "payment", "pricing", "ride", "safety", "tracking"));
        assertThat(RideAnonymization.KNOWN_IDEMPOTENT_MODULES).containsAll(found);
    }

    /**
     * Valeur du {@code @DefaultValue} du composant {@code retention} d'un record de réponses mémorisées, convertie comme
     * le fait Spring : une valeur par défaut qui atteindrait 365 jours échapperait au contrôle du démarrage, qui ne
     * lit que les valeurs réglées.
     */
    private static Duration defaultRetention(Class<?> type) throws ReflectiveOperationException {
        java.lang.reflect.RecordComponent[] components = type.getRecordComponents();
        Class<?>[] types = new Class<?>[components.length];
        for (int i = 0; i < components.length; i++) {
            types[i] = components[i].getType();
        }
        java.lang.reflect.Constructor<?> constructor = type.getDeclaredConstructor(types);
        for (int i = 0; i < components.length; i++) {
            if (components[i].getName().equals("retention")) {
                DefaultValue defaultValue = constructor.getParameters()[i].getAnnotation(DefaultValue.class);
                assertThat(defaultValue).as("@DefaultValue de %s", type.getSimpleName()).isNotNull();
                return DurationStyle.detectAndParse(defaultValue.value()[0]);
            }
        }
        throw new AssertionError("pas de composant retention dans " + type.getSimpleName());
    }
}
