package sn.fidju.notification;

import java.time.Clock;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import sn.fidju.shared.IdempotentResponsePurge;

/**
 * Conservation des réponses mémorisées du module ({@link PushDeviceIdempotency}, table
 * {@code notification_idempotent_requests}) : chaque ligne est conservée 30 jours après sa création
 * ({@link PushDeviceIdempotentResponseProperties} ; ADR 0047, point 6), puis supprimée. Même mécanisme que celle des
 * autres modules ({@code SafetyIdempotentResponsePurge}). La réponse mémorisée ne contient pas le jeton push.
 *
 * <p>Une fois par heure, la première une heure après le démarrage ({@link IdempotentResponsePurge}). Le journal
 * applicatif ne donne que le nombre de lignes supprimées. Ne concerne que cette table : aucune durée de conservation
 * des installations push n'est fixée (question ouverte de l'issue #372), aucune purge ne les touche.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(PushDeviceIdempotentResponseProperties.class)
class PushDeviceIdempotentResponsePurge {

    static final String TABLE = "notification_idempotent_requests";

    private final IdempotentResponsePurge purge;

    PushDeviceIdempotentResponsePurge(
            NamedParameterJdbcTemplate jdbc, PushDeviceIdempotentResponseProperties properties, Clock clock) {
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
