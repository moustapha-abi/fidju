package sn.fidju.tracking;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import sn.fidju.shared.IdempotentResponsePurge;

/**
 * Conservation des positions hors service (préfixe {@code fidju.tracking.off-duty-positions}), voir {@link
 * OffDutyPositionPurge}. Valeurs par défaut décidées par l'ADR 0022 : 7 jours pour une position hors service, 30 jours
 * après la fermeture d'une alerte {@code OFF_DUTY_MOVEMENT} pour les positions qu'elle peut fonder. Réglables ; une
 * valeur nulle ou négative empêche le cœur de démarrer, avec un message qui nomme la propriété.
 *
 * @param retention durée de conservation d'une position hors service après sa mesure ({@code recorded_at}) ; format
 *     Spring des durées ({@code 7d} ou {@code P7D})
 * @param alertRetention durée de conservation des positions hors service d'un véhicule après la fermeture d'une
 *     alerte {@code OFF_DUTY_MOVEMENT} ({@code resolved_at}) ; format Spring des durées ({@code 30d} ou {@code P30D})
 */
@ConfigurationProperties("fidju.tracking.off-duty-positions")
record OffDutyPositionRetentionProperties(
        @DefaultValue("7d") Duration retention, @DefaultValue("30d") Duration alertRetention) {

    OffDutyPositionRetentionProperties {
        IdempotentResponsePurge.requirePositiveRetention(retention, "fidju.tracking.off-duty-positions.retention");
        IdempotentResponsePurge.requirePositiveRetention(
                alertRetention, "fidju.tracking.off-duty-positions.alert-retention");
    }
}
