package sn.fidju.driver;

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
 * Conservation du journal des créneaux planifiés (ADR 0038, point 3 ; contrat, {@code createPlannedShift}) : chaque
 * ligne est conservée 12 mois après l'action ({@link PlannedShiftJournalProperties}), puis supprimée.
 *
 * <p>Une fois par heure, la première une heure après le démarrage, les lignes dont l'action ({@code occurred_at}) est
 * antérieure à l'heure du cœur ({@link Clock}) moins la durée de conservation sont supprimées. Le journal applicatif ne
 * donne que leur nombre. {@code fidju_app} garde le droit {@code DELETE} sur la table ({@code afterMigrate.sql}).
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(PlannedShiftJournalProperties.class)
class PlannedShiftJournalPurge {

    private static final Logger log = LoggerFactory.getLogger(PlannedShiftJournalPurge.class);

    private static final String DELETE =
            "DELETE FROM fidju.planned_shift_changes WHERE occurred_at < :cutoff";

    private final NamedParameterJdbcTemplate jdbc;
    private final PlannedShiftJournalProperties properties;
    private final Clock clock;

    PlannedShiftJournalPurge(NamedParameterJdbcTemplate jdbc, PlannedShiftJournalProperties properties, Clock clock) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.clock = clock;
    }

    @Scheduled(initialDelay = 1, fixedDelay = 1, timeUnit = TimeUnit.HOURS)
    public void purgeOnSchedule() {
        purge();
    }

    /**
     * Supprime les lignes du journal plus anciennes que la durée de conservation.
     *
     * @return nombre de lignes supprimées
     */
    int purge() {
        Instant cutoff = cutoff(clock.instant());
        int deleted = jdbc.update(
                DELETE, new MapSqlParameterSource("cutoff", cutoff.atOffset(ZoneOffset.UTC)));
        if (deleted > 0) {
            log.info(
                    "{} ligne(s) du journal des créneaux supprimée(s) : action antérieure à {} (conservation {}).",
                    deleted,
                    cutoff,
                    properties.retention());
        }
        return deleted;
    }

    /** Limite de conservation : une ligne dont l'action est antérieure à cet instant est supprimée. */
    Instant cutoff(Instant now) {
        return now.atOffset(ZoneOffset.UTC).minus(properties.retention()).toInstant();
    }
}
