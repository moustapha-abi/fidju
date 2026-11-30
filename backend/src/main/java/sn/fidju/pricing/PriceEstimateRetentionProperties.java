package sn.fidju.pricing;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import sn.fidju.shared.IdempotentResponsePurge;

/**
 * Conservation des estimations du prix (préfixe {@code fidju.pricing.estimates}), voir {@link PriceEstimatePurge}.
 * Valeur par défaut fixée par l'ADR 0035, point 3 : 24 heures après l'échéance ({@code expires_at}). Réglable ; une
 * valeur nulle ou négative empêche le cœur de démarrer, avec un message qui nomme la propriété.
 *
 * @param retention durée de conservation d'une estimation après son échéance ; format Spring des durées ({@code 24h}
 *     ou {@code PT24H} pour 24 heures)
 */
@ConfigurationProperties("fidju.pricing.estimates")
record PriceEstimateRetentionProperties(@DefaultValue("24h") Duration retention) {

    PriceEstimateRetentionProperties {
        IdempotentResponsePurge.requirePositiveRetention(retention, "fidju.pricing.estimates.retention");
    }
}
