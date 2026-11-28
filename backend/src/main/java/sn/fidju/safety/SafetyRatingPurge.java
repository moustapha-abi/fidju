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
 * Conservation des notes et de leurs commentaires ({@code ratings}, migration V42) : une note est conservée 12 mois
 * après son enregistrement ({@link SafetyRatingProperties#retention()}, politique de confidentialité publiée, PR #92 ;
 * L1-SAF-02), puis supprimée avec son commentaire. Les notes données par les passagers comme celles données par les
 * chauffeurs sont dans la même table et suivent la même durée.
 *
 * <p>Chaque nuit, au passage de minuit dans le fuseau métier ({@value #CRON}, zone {@code fidju.business-zone},
 * {@code Africa/Dakar} : ADR 0033, « Conservation »), les notes dont l'enregistrement ({@code created_at}) est
 * strictement antérieur à la limite sont supprimées, par lots de {@value #BATCH_SIZE} au plus (une requête par lot,
 * parcours par l'index {@code ratings_created_at_idx}).
 *
 * <p>Limite : minuit UTC du jour de l'horloge du cœur ({@link Clock}) moins la durée de conservation, avec la même
 * arithmétique calendaire que {@link SafetyRatingRetention} (période sur un instant UTC). {@code Africa/Dakar} est à
 * UTC : minuit y est minuit UTC. La passe de minuit supprime donc ce que la limite du jour rend échu : une note est
 * supprimée dans les 24 heures qui suivent ses 12 mois. Si le cœur est arrêté à minuit, la passe de la nuit suivante
 * rattrape l'arriéré. Elle n'est jamais plus récente que « maintenant moins la conservation » :
 * une note encore comptée dans la fenêtre de la note du chauffeur ({@code created_at >= maintenant moins la fenêtre},
 * fenêtre au plus égale à la conservation) n'est jamais supprimée. Une note enregistrée exactement à la limite est
 * gardée.
 *
 * <p>Le journal applicatif ne donne que des nombres et la date limite : ni identifiant de personne ou de course, ni note,
 * ni commentaire. {@code fidju_app} garde le droit {@code DELETE} sur la table ({@code afterMigrate.sql} ne retire que
 * {@code UPDATE} et {@code TRUNCATE}).
 *
 * <p>Les signalements ({@code reportRideIssue}) n'ont pas encore de table : leur purge à 12 mois s'écrira avec elle.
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
        purge();
    }

    /**
     * Supprime les notes enregistrées avant la limite de conservation.
     *
     * @return nombre de notes supprimées
     */
    int purge() {
        Instant cutoff = cutoff(clock.instant());
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("cutoff", OffsetDateTime.ofInstant(cutoff, ZoneOffset.UTC))
                .addValue("batch", BATCH_SIZE);
        int total = 0;
        int batches = 0;
        int deleted;
        do {
            deleted = jdbc.update(DELETE_BATCH, parameters);
            total += deleted;
            batches++;
        } while (deleted == BATCH_SIZE);
        if (total > 0) {
            log.info(
                    "{} note(s) de course supprimée(s) en {} lot(s) : enregistrement antérieur à {} (conservation {}).",
                    total,
                    batches,
                    cutoff,
                    properties.retention());
        }
        return total;
    }

    /** Limite de conservation : une note enregistrée avant cet instant (strictement) est supprimée. */
    Instant cutoff(Instant now) {
        return now.atOffset(ZoneOffset.UTC)
                .truncatedTo(ChronoUnit.DAYS)
                .minus(properties.retention())
                .toInstant();
    }
}
