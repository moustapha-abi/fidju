package sn.fidju.pricing;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import sn.fidju.shared.IdempotentResponsePurge;

/**
 * Conservation des réponses mémorisées du module (préfixe {@code fidju.pricing.idempotent-responses}), voir {@link
 * PricingIdempotentResponsePurge}. Valeur par défaut fixée par l'ADR 0035, point 3, maintenu par l'ADR 0048, point 6 :
 * 24 heures après la création. Réglable ; une valeur nulle ou négative empêche le cœur de démarrer, avec un message qui
 * nomme la propriété.
 *
 * @param retention durée de conservation d'une réponse mémorisée après sa création ; format Spring des durées
 *     ({@code 24h} ou {@code PT24H} pour 24 heures)
 */
@ConfigurationProperties("fidju.pricing.idempotent-responses")
record PricingIdempotentResponseProperties(@DefaultValue("24h") Duration retention) {

    PricingIdempotentResponseProperties {
        IdempotentResponsePurge.requirePositiveRetention(retention, "fidju.pricing.idempotent-responses.retention");
    }
}
