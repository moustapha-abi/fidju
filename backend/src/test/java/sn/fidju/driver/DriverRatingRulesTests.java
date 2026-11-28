package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import sn.fidju.driver.DriverRatingProvider.RatingTotals;

/**
 * Règle de la note du chauffeur (ADR 0033, L1-SAF-02) : arrondi au dixième, la moitié vers le haut, en nombres entiers,
 * et seuil.
 */
class DriverRatingRulesTests {

    static Stream<Arguments> examplesOfTheDecision() {
        return Stream.of(
                // n notes, somme s, dixièmes attendus, valeur JSON exacte
                Arguments.of(20L, 87L, 44L, "4.4"), // 4,35 : la moitié monte
                Arguments.of(20L, 93L, 47L, "4.7"), // 4,65
                Arguments.of(8L, 38L, 48L, "4.8"), // 4,75
                Arguments.of(5L, 25L, 50L, "5.0"), // 5 garde sa décimale
                Arguments.of(5L, 5L, 10L, "1.0"),
                Arguments.of(7L, 29L, 41L, "4.1"), // 4,142857...
                Arguments.of(3L, 14L, 47L, "4.7")); // 4,666... (seuil non appliqué par tenths)
    }

    @ParameterizedTest(name = "{0} notes de total {1} : {2} dixièmes")
    @MethodSource("examplesOfTheDecision")
    void roundsToTheNearestTenthHalfUpWithIntegersOnly(long count, long sum, long tenths, String json) {
        assertThat(DriverRatingRules.tenths(count, sum)).isEqualTo(tenths);
        assertThat(DriverRatingRules.average(new RatingTotals(count, sum), 1))
                .hasValueSatisfying(value -> assertThat(value.toPlainString()).isEqualTo(json));
    }

    @Test
    void theValueIsSerialisedExactlyAsOneDecimal() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        assertThat(mapper.writeValueAsString(DriverRatingRules.average(new RatingTotals(20, 87), 5).orElseThrow()))
                .isEqualTo("4.4");
        assertThat(mapper.writeValueAsString(DriverRatingRules.average(new RatingTotals(20, 93), 5).orElseThrow()))
                .isEqualTo("4.7");
        assertThat(mapper.writeValueAsString(DriverRatingRules.average(new RatingTotals(8, 38), 5).orElseThrow()))
                .isEqualTo("4.8");
        assertThat(mapper.writeValueAsString(DriverRatingRules.average(new RatingTotals(5, 25), 5).orElseThrow()))
                .isEqualTo("5.0");
    }

    @Test
    void valuesAreBigDecimalsOfScaleOne() {
        BigDecimal value = DriverRatingRules.average(new RatingTotals(20, 87), 5).orElseThrow();
        assertThat(value).isEqualByComparingTo("4.4");
        assertThat(value.scale()).isEqualTo(1);
    }

    @Test
    void fourRatingsGiveNoValueAndFiveGiveTheAverage() {
        assertThat(DriverRatingRules.average(new RatingTotals(4, 20), 5)).isEmpty();
        assertThat(DriverRatingRules.average(new RatingTotals(0, 0), 5)).isEmpty();
        assertThat(DriverRatingRules.average(new RatingTotals(5, 24), 5)).hasValue(new BigDecimal("4.8"));
        assertThat(DriverRatingRules.average(new RatingTotals(5, 25), 5)).hasValue(new BigDecimal("5.0"));
    }

    @Test
    void theThresholdIsAParameter() {
        assertThat(DriverRatingRules.average(new RatingTotals(2, 9), 3)).isEmpty();
        assertThat(DriverRatingRules.average(new RatingTotals(3, 14), 3)).hasValue(new BigDecimal("4.7"));
    }

    @Test
    void everyAverageOfRatingsBetweenOneAndFiveMatchesExactDecimalArithmetic() {
        for (long count = 1; count <= 200; count++) {
            for (long sum = count; sum <= 5 * count; sum++) {
                // Référence : division décimale exacte (BigDecimal, aucun double), arrondie au dixième, moitié vers le haut.
                BigDecimal expected = new BigDecimal(sum).divide(new BigDecimal(count), 1, RoundingMode.HALF_UP);
                BigDecimal actual = BigDecimal.valueOf(DriverRatingRules.tenths(count, sum), 1);
                assertThat(actual).as(count + " notes de total " + sum).isEqualByComparingTo(expected);
            }
        }
    }

    @Test
    void refusesInvalidInput() {
        assertThatThrownBy(() -> DriverRatingRules.tenths(0, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DriverRatingRules.tenths(1, -1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DriverRatingRules.average(new RatingTotals(5, 25), 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RatingTotals(-1, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RatingTotals(0, -1)).isInstanceOf(IllegalArgumentException.class);
    }
}
