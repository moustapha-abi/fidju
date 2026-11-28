package sn.fidju.tracking;

import java.time.Period;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Conservation des points bruts en service (préfixe {@code fidju.tracking.in-service-positions}), voir {@link
 * InServicePositionPurge}. Valeur décidée par l'ADR 0022 (option A) : 3 mois après la mesure. Réglable ; une durée nulle
 * ou négative, ou un lot de moins d'une ligne, empêche le cœur de démarrer, avec un message qui nomme la propriété.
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
        if (batchSize < 1) {
            throw new IllegalArgumentException(
                    "fidju.tracking.in-service-positions.batch-size doit valoir au moins 1, reçu : " + batchSize);
        }
    }
}
