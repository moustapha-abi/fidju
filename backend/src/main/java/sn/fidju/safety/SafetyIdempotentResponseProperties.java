package sn.fidju.safety;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import sn.fidju.shared.IdempotentResponsePurge;

/**
 * Conservation des réponses mémorisées du module (préfixe {@code fidju.safety.idempotent-responses}), voir {@link
 * SafetyIdempotentResponsePurge}. Valeur par défaut fixée par l'ADR 0047, point 6 : 30 jours après la création. Réglable
 * ; une valeur nulle ou négative empêche le cœur de démarrer, avec un message qui nomme la propriété.
 *
 * @param retention durée de conservation d'une réponse mémorisée après sa création ; format Spring des durées
 *     ({@code 30d} ou {@code P30D} pour 30 jours)
 */
@ConfigurationProperties("fidju.safety.idempotent-responses")
record SafetyIdempotentResponseProperties(@DefaultValue("30d") Duration retention) {

    SafetyIdempotentResponseProperties {
        IdempotentResponsePurge.requirePositiveRetention(retention, "fidju.safety.idempotent-responses.retention");
    }
}
