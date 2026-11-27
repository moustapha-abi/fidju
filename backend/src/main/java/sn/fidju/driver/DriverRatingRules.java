package sn.fidju.driver;

import java.math.BigDecimal;
import java.util.Optional;
import sn.fidju.driver.DriverRatingProvider.RatingTotals;

/**
 * Règle de calcul de la note du chauffeur (ADR 0033), en nombres entiers : aucune moyenne n'est calculée en virgule
 * flottante, car 4,35 n'a pas de valeur exacte en binaire et un arrondi fait sur un {@code double} peut donner 4,3.
 */
final class DriverRatingRules {

    private DriverRatingRules() {}

    /**
     * Note, en dixièmes, de {@code count} notes de somme {@code sum} : {@code ⌊(20 × sum + count) / (2 × count)⌋}, c'est-à-dire
     * la moyenne {@code sum / count} arrondie au dixième le plus proche, la moitié vers le haut (la division entière
     * arrondit vers le bas pour des valeurs positives).
     *
     * @param count nombre de notes, au moins 1
     * @param sum somme des notes, positive ou nulle
     */
    static long tenths(long count, long sum) {
        if (count < 1 || sum < 0) {
            throw new IllegalArgumentException("Au moins une note et une somme positive attendues.");
        }
        return Math.addExact(Math.multiplyExact(20L, sum), count) / Math.multiplyExact(2L, count);
    }

    /**
     * Note moyenne rendue par l'API, ou vide sous le seuil. La valeur est produite à partir des dixièmes
     * ({@code BigDecimal.valueOf(dixièmes, 1)}) : {@code 4.4}, {@code 4.7}, {@code 5.0}, jamais un {@code double}.
     *
     * @param minimumRatings seuil, au moins 1 : en dessous, aucune moyenne
     */
    static Optional<BigDecimal> average(RatingTotals totals, int minimumRatings) {
        if (minimumRatings < 1) {
            throw new IllegalArgumentException("Le seuil est d'au moins 1.");
        }
        if (totals.count() < minimumRatings) {
            return Optional.empty();
        }
        return Optional.of(BigDecimal.valueOf(tenths(totals.count(), totals.sum()), 1));
    }
}
