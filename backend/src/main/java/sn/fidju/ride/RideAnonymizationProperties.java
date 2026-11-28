package sn.fidju.ride;

import java.time.Period;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Anonymisation des courses (préfixe {@code fidju.ride.anonymization}), voir {@link RideAnonymization}. Durée fixée par
 * l'ADR 0030 (point 3) et l'ADR 0063 (décisions 11 à 17) : 12 mois après la création de la course. Les bornes qui
 * dépendent de l'heure (au plus 12 mois, plus de 364 jours, au-delà des réponses mémorisées) sont contrôlées au
 * démarrage par {@link RideAnonymization} ; ici, seules les valeurs absurdes sont refusées, avec un message qui nomme
 * la propriété.
 *
 * @param retention durée après la création ({@code created_at}) au-delà de laquelle une course est anonymisée ; format
 *     Spring des périodes ({@code P12M}, ou {@code 12m} pour 12 mois), sans jours ; au plus 12 mois, plus de 364 jours
 * @param batchSize nombre maximal de courses traitées par transaction (au moins 1) : valeur technique, elle limite la
 *     durée des verrous, pas le résultat
 */
@ConfigurationProperties("fidju.ride.anonymization")
record RideAnonymizationProperties(@DefaultValue("P12M") Period retention, @DefaultValue("500") int batchSize) {

    RideAnonymizationProperties {
        if (retention == null || retention.isNegative() || retention.isZero()) {
            throw new IllegalArgumentException(
                    "fidju.ride.anonymization.retention doit être une durée strictement positive, reçu : " + retention);
        }
        if (retention.getDays() != 0) {
            throw new IllegalArgumentException("fidju.ride.anonymization.retention s'exprime en mois ou en années, sans"
                    + " jours (P12M ; la durée d'un nombre de jours varie avec la date), reçu : " + retention);
        }
        if (batchSize < 1) {
            throw new IllegalArgumentException(
                    "fidju.ride.anonymization.batch-size doit valoir au moins 1, reçu : " + batchSize);
        }
    }
}
