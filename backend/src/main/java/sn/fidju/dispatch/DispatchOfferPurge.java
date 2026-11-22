package sn.fidju.dispatch;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Conservation des propositions de course ({@code dispatch_offers}, migration V34) : une proposition close est
 * conservée 3 mois après sa clôture ({@link DispatchOfferRetentionProperties} ; décision du product owner titulaire du
 * 21 novembre 2026, Q3 = A, PR #364), puis supprimée. L'historique des refus et des expirations ne sert qu'à
 * l'exploitation et au réglage (Q4 = A).
 *
 * <p>Une fois par heure, la première une heure après le démarrage, les propositions closes ({@code status <> 'PENDING'},
 * donc {@code closed_at} renseigné) dont la clôture est strictement antérieure à l'heure du cœur ({@link Clock}) moins
 * la durée de conservation sont supprimées. Une proposition {@code PENDING} n'est jamais supprimée, quel que soit son
 * âge : elle est close par {@link OfferExpiry}. Le journal applicatif ne donne que le nombre de lignes et la date
 * limite, jamais un identifiant de chauffeur, de course ou de véhicule. {@code fidju_app} garde le droit
 * {@code DELETE} sur la table ({@code afterMigrate.sql} ne le retire pas).
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(DispatchOfferRetentionProperties.class)
class DispatchOfferPurge {

    private static final Logger log = LoggerFactory.getLogger(DispatchOfferPurge.class);

    private static final String DELETE = "DELETE FROM fidju.dispatch_offers"
            + " WHERE status <> 'PENDING' AND closed_at IS NOT NULL AND closed_at < :cutoff";

    private final NamedParameterJdbcTemplate jdbc;
    private final DispatchOfferRetentionProperties properties;
    private final Clock clock;

    DispatchOfferPurge(NamedParameterJdbcTemplate jdbc, DispatchOfferRetentionProperties properties, Clock clock) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.clock = clock;
    }

    @Scheduled(initialDelay = 1, fixedDelay = 1, timeUnit = TimeUnit.HOURS)
    public void purgeOnSchedule() {
        purge();
    }

    /**
     * Supprime les propositions closes depuis plus longtemps que la durée de conservation.
     *
     * @return nombre de lignes supprimées
     */
    int purge() {
        Instant cutoff = cutoff(clock.instant());
        int deleted = jdbc.update(
                DELETE, new MapSqlParameterSource("cutoff", cutoff.atOffset(ZoneOffset.UTC)));
        if (deleted > 0) {
            log.info(
                    "{} proposition(s) de course close(s) supprimée(s) : clôture antérieure à {} (conservation {}).",
                    deleted,
                    cutoff,
                    properties.retention());
        }
        return deleted;
    }

    /** Limite de conservation : une proposition close avant cet instant (strictement) est supprimée. */
    Instant cutoff(Instant now) {
        return now.atOffset(ZoneOffset.UTC).minus(properties.retention()).toInstant();
    }
}
