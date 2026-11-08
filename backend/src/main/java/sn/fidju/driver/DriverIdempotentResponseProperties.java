package sn.fidju.driver;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import sn.fidju.shared.IdempotentResponsePurge;

/**
 * Conservation des réponses mémorisées du module (préfixe {@code fidju.driver.idempotent-responses}), voir {@link
 * DriverIdempotentResponsePurge}. Valeur par défaut fixée par l'ADR 0047, point 6 ; issue #238 : 30 jours après la
 * création. Réglable ; une valeur nulle ou négative empêche le cœur de démarrer, avec un message qui nomme la
 * propriété.
 *
 * @param retention durée de conservation d'une réponse mémorisée après sa création ; format Spring des durées
 *     ({@code 30d} ou {@code P30D} pour 30 jours)
 */
@ConfigurationProperties("fidju.driver.idempotent-responses")
record DriverIdempotentResponseProperties(@DefaultValue("30d") Duration retention) {

    DriverIdempotentResponseProperties {
        IdempotentResponsePurge.requirePositiveRetention(retention, "fidju.driver.idempotent-responses.retention");
    }
}
