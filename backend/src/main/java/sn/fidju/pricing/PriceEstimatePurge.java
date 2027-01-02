package sn.fidju.pricing;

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
 * Conservation des estimations du prix ({@code price_estimates}, migration V8) : une estimation est conservée 24 heures
 * après son échéance ({@code expires_at}, {@link PriceEstimateRetentionProperties} ; ADR 0035, point 3, décision du
 * product owner titulaire du 31 octobre 2026), puis supprimée. La table porte le numéro du client saisi par un
 * opérateur et les points de départ et d'arrivée : sans cette purge, l'anonymisation des courses se contournerait par
 * elle.
 *
 * <p>Une fois par heure, la première une heure après le démarrage ({@code fixedDelay} : jamais deux passes en même
 * temps), les estimations dont l'échéance est strictement antérieure à l'heure du cœur ({@link Clock}) moins la durée
 * de conservation sont supprimées. Une estimation encore valable, ou échue depuis moins longtemps, n'est jamais
 * supprimée ; une échéance exactement à la limite est gardée.
 *
 * <p>Les estimations d'un compte passager supprimé sont en outre effacées à l'échéance de sa suppression
 * ({@code PricingPassengerDataEraser}, L1-ACC-03).
 *
 * <p>Aucune clé étrangère ne pointe vers {@code price_estimates} : la course garde seulement l'identifiant de
 * l'estimation reprise ({@code rides.price_estimate_id}, V11) et ne la relit qu'à sa création ({@link PriceEstimates}).
 * Passé le délai, une estimation inconnue est refusée comme une estimation qui n'a jamais existé.
 *
 * <p>Le journal applicatif ne donne que le nombre de lignes, la date limite et la durée de conservation : jamais un
 * numéro, un point ni un identifiant. {@code fidju_app} garde le droit {@code DELETE} sur la table ({@code afterMigrate.sql} ne retire que
 * {@code UPDATE} et {@code TRUNCATE}).
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(PriceEstimateRetentionProperties.class)
class PriceEstimatePurge {

    private static final Logger log = LoggerFactory.getLogger(PriceEstimatePurge.class);

    static final String DELETE = "DELETE FROM fidju.price_estimates WHERE expires_at < :cutoff";

    private final NamedParameterJdbcTemplate jdbc;
    private final PriceEstimateRetentionProperties properties;
    private final Clock clock;

    PriceEstimatePurge(NamedParameterJdbcTemplate jdbc, PriceEstimateRetentionProperties properties, Clock clock) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.clock = clock;
    }

    @Scheduled(initialDelay = 1, fixedDelay = 1, timeUnit = TimeUnit.HOURS)
    public void purgeOnSchedule() {
        purge();
    }

    /**
     * Supprime les estimations échues depuis plus longtemps que la durée de conservation.
     *
     * @return nombre de lignes supprimées
     */
    int purge() {
        Instant cutoff = cutoff(clock.instant());
        int deleted = jdbc.update(DELETE, new MapSqlParameterSource("cutoff", cutoff.atOffset(ZoneOffset.UTC)));
        if (deleted > 0) {
            log.info(
                    "{} estimation(s) du prix supprimée(s) : échéance antérieure à {} (conservation {}).",
                    deleted,
                    cutoff,
                    properties.retention());
        }
        return deleted;
    }

    /** Limite de conservation : une estimation échue avant cet instant (strictement) est supprimée. */
    Instant cutoff(Instant now) {
        return now.minus(properties.retention());
    }
}
