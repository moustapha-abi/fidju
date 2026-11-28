package sn.fidju.tracking;

import java.time.LocalDate;
import java.time.Period;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Conservation des points bruts en service (préfixe {@code fidju.tracking.in-service-positions}), voir {@link
 * InServicePositionPurge}. Valeur décidée par l'ADR 0022 (option A) : 3 mois après la mesure. Réglable à la baisse seulement : une durée nulle,
 * négative ou supérieure à 3 mois (politique de confidentialité publiée), ou un lot de moins d'une ligne, empêche le cœur de démarrer, avec un message qui nomme la propriété.
 *
 * @param retention durée après la mesure ({@code recorded_at}) au-delà de laquelle un point en service est supprimé ;
 *     format Spring des périodes ({@code P3M}, ou {@code 3m} pour 3 mois), en mois calendaires comme
 *     {@code fidju.ride.anonymization.retention}
 * @param batchSize nombre maximal de points supprimés par transaction (au moins 1) : valeur technique, elle limite la
 *     durée des verrous et le volume de journal de transactions d'un premier passage sur un arriéré, pas le résultat
 */
@ConfigurationProperties("fidju.tracking.in-service-positions")
record InServicePositionRetentionProperties(
        @DefaultValue("P3M") Period retention, @DefaultValue("5000") int batchSize) {

    InServicePositionRetentionProperties {
        if (retention == null || retention.isNegative() || retention.isZero()) {
            throw new IllegalArgumentException(
                    "fidju.tracking.in-service-positions.retention doit être une durée strictement positive, reçu : "
                            + retention);
        }
        if (exceedsThreeMonths(retention)) {
            throw new IllegalArgumentException(
                    "fidju.tracking.in-service-positions.retention ne peut pas dépasser 3 mois (P3M) : la politique de"
                            + " confidentialité publiée (site/confidentialite.html, section 7) annonce 3 mois, et une"
                            + " durée de 12 mois ou plus annulerait l'anonymisation des courses (ADR 0022), reçu : "
                            + retention);
        }
        if (batchSize < 1) {
            throw new IllegalArgumentException(
                    "fidju.tracking.in-service-positions.batch-size doit valoir au moins 1, reçu : " + batchSize);
        }
    }

    /**
     * Vrai si la période remonte plus loin que 3 mois calendaires à au moins une date (années bissextiles comprises) :
     * {@code P3M1D}, {@code P4M} et {@code P1Y} sont refusées ; {@code P3M}, {@code P2M} et {@code P10D} passent.
     */
    private static boolean exceedsThreeMonths(Period retention) {
        for (LocalDate day = LocalDate.of(2024, 1, 1); day.getYear() < 2028; day = day.plusDays(1)) {
            if (day.minus(retention).isBefore(day.minusMonths(3))) {
                return true;
            }
        }
        return false;
    }
}
