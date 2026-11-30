package sn.fidju.safety;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Conservation des notes et de leurs commentaires ({@code ratings}, migration V42) et des signalements après la course
 * ({@code ride_reports}, migration V49) : une note est conservée 12 mois après son enregistrement
 * ({@link SafetyRatingProperties#retention()}, politique de confidentialité publiée, PR #92 ; L1-SAF-02), puis
 * supprimée avec son commentaire ; un signalement est conservé 12 mois après son dépôt (arbitrage du 31 octobre 2026),
 * puis supprimé avec sa description, par la même passe et la même limite. Les notes données par les passagers comme
 * celles données par les chauffeurs sont dans la même table et suivent la même durée ; de même les signalements des
 * passagers et des chauffeurs.
 *
 * <p>Chaque nuit, au passage de minuit dans le fuseau métier ({@value #CRON}, zone {@code fidju.business-zone},
 * {@code Africa/Dakar} : ADR 0033, « Conservation »), les notes dont l'enregistrement ({@code created_at}) est
 * strictement antérieur à la limite sont supprimées, par lots de {@value #BATCH_SIZE} au plus (une requête par lot,
 * parcours par l'index {@code ratings_created_at_idx}) ; de même les signalements dont le dépôt ({@code created_at}) est
 * strictement antérieur à la limite (index {@code ride_reports_created_at_idx}). Une défaillance de la purge des notes
 * n'empêche pas celle des signalements : la seconde passe est tentée, puis l'erreur est relancée.
 *
 * <p>Limite : minuit UTC du jour de l'horloge du cœur ({@link Clock}) moins la durée de conservation, avec la même
 * arithmétique calendaire que {@link SafetyRatingRetention} (période sur un instant UTC). {@code Africa/Dakar} est à
 * UTC : minuit y est minuit UTC. La passe de minuit supprime donc ce que la limite du jour rend échu : une note est
 * supprimée dans les 24 heures qui suivent ses 12 mois. Si le cœur est arrêté à minuit, la passe de la nuit suivante
 * rattrape l'arriéré. Elle n'est jamais plus récente que « maintenant moins la conservation » :
 * une note encore comptée dans la fenêtre de la note du chauffeur ({@code created_at >= maintenant moins la fenêtre},
 * fenêtre au plus égale à la conservation) n'est jamais supprimée. Une note enregistrée exactement à la limite est
 * gardée ; de même un signalement déposé exactement à la limite.
 *
 * <p>Le journal applicatif ne donne que des nombres et la date limite : ni identifiant de personne ou de course, ni note,
 * ni commentaire, ni description de signalement. {@code fidju_app} garde le droit {@code DELETE} sur les deux tables
 * ({@code afterMigrate.sql} ne retire que {@code UPDATE} et {@code TRUNCATE}).
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(SafetyRatingProperties.class)
class SafetyRatingPurge {

    /** Chaque jour à 00:00:00, dans le fuseau métier (zone de {@link #purgeOnSchedule}). */
    static final String CRON = "0 0 0 * * *";

    /** Nombre maximal de notes supprimées par requête (borne technique, pas une règle métier). */
    static final int BATCH_SIZE = 1000;

    private static final Logger log = LoggerFactory.getLogger(SafetyRatingPurge.class);

    private static final String DELETE_BATCH = "DELETE FROM fidju.ratings WHERE id IN ("
            + "SELECT id FROM fidju.ratings WHERE created_at < :cutoff ORDER BY created_at LIMIT :batch)";

    private static final String DELETE_REPORTS_BATCH = "DELETE FROM fidju.ride_reports WHERE id IN ("
            + "SELECT id FROM fidju.ride_reports WHERE created_at < :cutoff ORDER BY created_at LIMIT :batch)";

    private final NamedParameterJdbcTemplate jdbc;
    private final SafetyRatingProperties properties;
    private final Clock clock;

    SafetyRatingPurge(NamedParameterJdbcTemplate jdbc, SafetyRatingProperties properties, Clock clock) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.clock = clock;
    }

    @Scheduled(cron = CRON, zone = "${fidju.business-zone}")
    public void purgeOnSchedule() {
        RuntimeException failure = null;
        try {
            purge();
        } catch (RuntimeException e) {
            failure = e;
        }
        try {
            purgeReports();
        } catch (RuntimeException e) {
            if (failure == null) {
                failure = e;
            } else {
                failure.addSuppressed(e);
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    /**
     * Supprime les notes enregistrées avant la limite de conservation.
     *
     * @return nombre de notes supprimées
     */
    int purge() {
        return purge(DELETE_BATCH, "note(s) de course");
    }

    /**
     * Supprime les signalements déposés avant la limite de conservation.
     *
     * @return nombre de signalements supprimés
     */
    int purgeReports() {
        return purge(DELETE_REPORTS_BATCH, "signalement(s) de course");
    }

    private int purge(String deleteBatch, String label) {
        Instant cutoff = cutoff(clock.instant());
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("cutoff", OffsetDateTime.ofInstant(cutoff, ZoneOffset.UTC))
                .addValue("batch", BATCH_SIZE);
        int total = 0;
        int batches = 0;
        int deleted;
        do {
            deleted = jdbc.update(deleteBatch, parameters);
            total += deleted;
            batches++;
        } while (deleted == BATCH_SIZE);
        if (total > 0) {
            log.info(
                    "{} {} supprimée(s) en {} lot(s) : enregistrement antérieur à {} (conservation {}).",
                    total,
                    label,
                    batches,
                    cutoff,
                    properties.retention());
        }
        return total;
    }

    /** Limite de conservation : une note ou un signalement antérieur à cet instant (strictement) est supprimé. */
    Instant cutoff(Instant now) {
        return now.atOffset(ZoneOffset.UTC)
                .truncatedTo(ChronoUnit.DAYS)
                .minus(properties.retention())
                .toInstant();
    }
}
