package sn.fidju.ride;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.FixedDelayTask;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

/**
 * Retrait du jeton et de l'{@code url} de la réponse mémorisée de {@code createRideShareLink}, une fois le lien expiré
 * ({@code expiresAt}, issue #894).
 *
 * <p>Jusque-là, la réponse est gardée en clair, pour rendre le même lien après une réponse perdue. Ensuite, le jeton est
 * remplacé par {@link #ERASED_TOKEN}, dans {@code token} et dans {@code url} ; {@code expiresAt} et {@code smsSent}
 * restent. La ligne n'est pas supprimée : un renvoi avec la même clé reste un rejeu, sans second lien ni second SMS. Elle
 * part avec les autres réponses du module ({@link RideIdempotentResponsePurge}).
 *
 * <p>Deux passages : la base est réécrite à chaque pause ({@link RideShareLinkErasureScheduleProperties}, une minute par
 * défaut), et un rejeu reçu après l'échéance ne rend plus le jeton, même avant cette réécriture.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(RideShareLinkErasureScheduleProperties.class)
class RideShareLinkResponseErasure implements SchedulingConfigurer {

    static final String OPERATION = "createRideShareLink";

    /** Valeur fixe, publique, au format du schéma (16 à 128 caractères) : elle n'ouvre aucun lien. */
    static final String ERASED_TOKEN = "jeton-efface-lien-expire";

    private static final Logger log = LoggerFactory.getLogger(RideShareLinkResponseErasure.class);

    // Les refus mémorisés (4xx) ne portent ni jeton ni échéance : seuls les succès sont réécrits.
    private static final String ERASE = """
            UPDATE fidju.ride_idempotent_requests
            SET response_body = CAST(jsonb_set(
                    jsonb_set(
                            CAST(response_body AS jsonb),
                            '{url}',
                            to_jsonb(replace(
                                    CAST(response_body AS jsonb) ->> 'url',
                                    CAST(response_body AS jsonb) ->> 'token',
                                    CAST(:erased AS text)))),
                    '{token}',
                    to_jsonb(CAST(:erased AS text))) AS text)
            WHERE operation = :operation
              AND response_status < 400
              AND CAST(CAST(response_body AS jsonb) ->> 'expiresAt' AS timestamptz) <= :now
              AND CAST(response_body AS jsonb) ->> 'token' <> :erased
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;
    private final Duration interval;

    RideShareLinkResponseErasure(
            NamedParameterJdbcTemplate jdbc, Clock clock, RideShareLinkErasureScheduleProperties properties) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.interval = properties.responseErasureInterval();
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        registrar.addFixedDelayTask(new FixedDelayTask(this::erase, interval, interval));
    }

    /**
     * Retire le jeton des réponses mémorisées dont le lien a expiré.
     *
     * @return nombre de réponses réécrites
     */
    int erase() {
        int erased = jdbc.update(ERASE, new MapSqlParameterSource()
                .addValue("operation", OPERATION)
                .addValue("erased", ERASED_TOKEN)
                .addValue("now", clock.instant().atOffset(ZoneOffset.UTC)));
        if (erased > 0) {
            log.info("Jeton retiré de {} réponse(s) mémorisée(s) de lien(s) de partage expiré(s).", erased);
        }
        return erased;
    }

    /** Réponse de succès rejouée : sans le jeton si le lien a expiré. */
    JsonNode atReplay(JsonNode body) {
        if (Instant.parse(body.path("expiresAt").asText()).isAfter(clock.instant())) {
            return body;
        }
        ObjectNode redacted = body.deepCopy();
        redacted.put("url", body.path("url").asText().replace(body.path("token").asText(), ERASED_TOKEN));
        redacted.put("token", ERASED_TOKEN);
        return redacted;
    }
}
