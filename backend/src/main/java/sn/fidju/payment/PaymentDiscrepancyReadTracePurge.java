package sn.fidju.payment;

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
 * Conservation de la trace des lectures du motif d'écart (ADR 0063, décision 18 ; ADR 0046, point 6) : chaque ligne est
 * conservée 3 mois après la lecture ({@link PaymentDiscrepancyReadTraceProperties}), puis supprimée. Même mécanisme que
 * la purge de la trace de la vue de caisse.
 *
 * <p>Une fois par heure, la première une heure après le démarrage, les lignes dont la lecture ({@code accessed_at}) est
 * antérieure à l'heure du cœur ({@link Clock}) moins la durée de conservation sont supprimées. Le journal applicatif ne
 * donne que leur nombre. {@code fidju_app} garde le droit {@code DELETE} sur la table ({@code afterMigrate.sql}).
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(PaymentDiscrepancyReadTraceProperties.class)
class PaymentDiscrepancyReadTracePurge {

    private static final Logger log = LoggerFactory.getLogger(PaymentDiscrepancyReadTracePurge.class);

    private static final String DELETE =
            "DELETE FROM fidju.payment_discrepancy_read_traces WHERE accessed_at < :cutoff";

    private final NamedParameterJdbcTemplate jdbc;
    private final PaymentDiscrepancyReadTraceProperties properties;
    private final Clock clock;

    PaymentDiscrepancyReadTracePurge(
            NamedParameterJdbcTemplate jdbc, PaymentDiscrepancyReadTraceProperties properties, Clock clock) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.clock = clock;
    }

    @Scheduled(initialDelay = 1, fixedDelay = 1, timeUnit = TimeUnit.HOURS)
    public void purgeOnSchedule() {
        purge();
    }

    /**
     * Supprime les lignes de la trace plus anciennes que la durée de conservation.
     *
     * @return nombre de lignes supprimées
     */
    int purge() {
        Instant cutoff = cutoff(clock.instant());
        int deleted = jdbc.update(DELETE, new MapSqlParameterSource("cutoff", cutoff.atOffset(ZoneOffset.UTC)));
        if (deleted > 0) {
            log.info(
                    "{} ligne(s) de la trace des lectures du motif d'écart supprimée(s) : lecture antérieure à {}"
                            + " (conservation {}).",
                    deleted,
                    cutoff,
                    properties.retention());
        }
        return deleted;
    }

    /** Limite de conservation : une ligne dont la lecture est antérieure à cet instant est supprimée. */
    Instant cutoff(Instant now) {
        return now.atOffset(ZoneOffset.UTC).minus(properties.retention()).toInstant();
    }
}
