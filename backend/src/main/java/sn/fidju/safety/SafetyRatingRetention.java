package sn.fidju.safety;

import java.time.Clock;
import java.time.Instant;
import java.time.Period;
import java.time.ZoneOffset;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import sn.fidju.driver.DriverRatingPolicy;

/**
 * Contrôle au démarrage (ADR 0033, L1-SAF-02) : le cœur refuse de démarrer si la fenêtre de calcul de la note du
 * chauffeur ({@link DriverRatingPolicy#window()}, module Chauffeurs) dépasse la durée de conservation des notes
 * ({@link SafetyRatingProperties#retention()}) : une moyenne ne doit jamais porter sur des notes déjà supprimées. Le
 * seuil inférieur à 1 est refusé par le module Chauffeurs, qui le tient.
 *
 * <p>Les deux durées sont en mois et en jours calendaires : elles sont comparées à partir de l'heure du cœur au
 * démarrage ({@link Clock}), en UTC. 12 mois et 12 mois sont égaux, donc acceptés.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(SafetyRatingProperties.class)
class SafetyRatingRetention {

    SafetyRatingRetention(SafetyRatingProperties properties, DriverRatingPolicy policy, Clock clock) {
        requireWindowWithinRetention(policy.window(), properties.retention(), clock.instant());
    }

    /**
     * @param at instant de référence des deux durées
     * @throws IllegalStateException si la fenêtre remonte plus loin dans le temps que la conservation des notes
     */
    static void requireWindowWithinRetention(Period window, Period retention, Instant at) {
        Instant windowStart = at.atOffset(ZoneOffset.UTC).minus(window).toInstant();
        Instant retentionStart = at.atOffset(ZoneOffset.UTC).minus(retention).toInstant();
        if (windowStart.isBefore(retentionStart)) {
            throw new IllegalStateException("La fenêtre de calcul de la note du chauffeur (fidju.driver.rating.window = "
                    + window + ") dépasse la durée de conservation des notes (" + SafetyRatingProperties.RETENTION_PROPERTY
                    + " = " + retention + ") : le cœur ne démarre pas.");
        }
    }
}
