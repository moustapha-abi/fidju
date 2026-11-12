package sn.fidju.safety;

import java.time.Clock;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import sn.fidju.shared.IdempotentResponsePurge;

/**
 * Conservation des réponses mémorisées du module ({@link SafetyIdempotency}, table {@code safety_idempotent_requests}) :
 * chaque ligne est conservée 30 jours après sa création ({@link SafetyIdempotentResponseProperties} ; ADR 0047, point 6),
 * puis supprimée. Même mécanisme que celle des autres modules ({@code RideIdempotentResponsePurge}). La réponse
 * mémorisée est l'alerte avec la position du déclenchement : sa suppression est le seul sort de cette copie.
 *
 * <p>Une fois par heure, la première une heure après le démarrage, les lignes dont la création ({@code created_at})
 * est antérieure à l'heure du cœur ({@link Clock}) moins la durée de conservation sont supprimées
 * ({@link IdempotentResponsePurge}). Le journal applicatif ne donne que leur nombre. Après la suppression, un renvoi
 * avec la même clé est traité comme une nouvelle requête.
 *
 * <p>Ne concerne que cette table : la durée de conservation des alertes {@code SAFETY} du registre elles-mêmes n'est pas
 * fixée (question ouverte de l'issue #291, issue #59).
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(SafetyIdempotentResponseProperties.class)
class SafetyIdempotentResponsePurge {

    static final String TABLE = "safety_idempotent_requests";

    private final IdempotentResponsePurge purge;

    SafetyIdempotentResponsePurge(
            NamedParameterJdbcTemplate jdbc, SafetyIdempotentResponseProperties properties, Clock clock) {
        this.purge = new IdempotentResponsePurge(jdbc, TABLE, properties.retention(), clock);
    }

    @Scheduled(initialDelay = 1, fixedDelay = 1, timeUnit = TimeUnit.HOURS)
    public void purgeOnSchedule() {
        purge();
    }

    /**
     * Supprime les réponses mémorisées plus anciennes que la durée de conservation.
     *
     * @return nombre de lignes supprimées
     */
    int purge() {
        return purge.purge();
    }

    /** Purge partagée configurée pour ce module : table et durée (tests). */
    IdempotentResponsePurge delegate() {
        return purge;
    }
}
