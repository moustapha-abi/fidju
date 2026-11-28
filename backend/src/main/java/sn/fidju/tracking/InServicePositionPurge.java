package sn.fidju.tracking;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Conservation des points bruts en service ({@code vehicle_positions}, migration V9) : un point en service
 * ({@code on_duty = true}, donc rattaché à un service, contrainte {@code vehicle_positions_on_duty_shift_ck}) est
 * conservé 3 mois après sa mesure, puis supprimé ({@link InServicePositionRetentionProperties} ; ADR 0022, option A,
 * qui complète l'ADR 0011). Sans cette purge, le croisement des points avec le véhicule et les heures d'une course
 * gardée redonne son départ et son arrivée après l'anonymisation de {@code rides}
 * ({@code docs/conception/anonymisation-courses.md}, sections 2.2 et 5.7).
 *
 * <p>Périmètre. Seuls les points en service sont concernés : la purge des positions hors service
 * ({@link OffDutyPositionPurge}) est indépendante, et aucun point hors service n'est jamais supprimé ici. Les
 * agrégats sans identifiant que l'ADR 0022 prévoit à la place des points ne sont définis nulle part : ils ne sont pas
 * produits, les points sont simplement supprimés. Aucune position n'est rattachée à une course (aucune colonne
 * {@code ride_id}) : la règle « positions liées à une course conservées avec la course » n'a pas d'objet, tous les
 * points en service suivent les 3 mois. Le dernier point de chaque véhicule n'est pas conservé au-delà (question
 * ouverte) : un véhicule resté plus de 3 mois sans service n'a plus de dernière position.
 *
 * <p>La suppression est un {@code DELETE} borné par lots, pas un {@code drop_chunks}, qui supprimerait aussi les points
 * hors service d'un même morceau. Chaque lot est sa propre transaction ({@code batch-size} lignes au plus, les plus
 * anciennes d'abord) ; la passe s'arrête au premier lot incomplet. Un point mesuré exactement à la limite est gardé.
 *
 * <p>Limite. Elle se calcule en UTC, comme l'anonymisation des courses ({@code RideAnonymization}) : l'heure du cœur
 * ({@link Clock}), moins la période en mois calendaires. Les dates sont stockées en UTC ; le fuseau
 * {@code Africa/Dakar} (UTC+0, sans heure d'été) ne change rien au résultat.
 *
 * <p>Une fois par heure, la première une heure après le démarrage ({@code fixedDelay} : jamais deux passes en même
 * temps). Une passe en échec est journalisée et n'empêche pas la suivante ; les lots déjà validés restent supprimés.
 * Le journal applicatif ne donne que des nombres (lignes supprimées, lots, durée), la limite et la période de
 * conservation : jamais un identifiant de véhicule ou de chauffeur, ni une coordonnée, ni un message de la base (il
 * peut citer une ligne). {@code fidju_app} garde le droit {@code DELETE} sur la table.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(InServicePositionRetentionProperties.class)
class InServicePositionPurge {

    private static final Logger log = LoggerFactory.getLogger(InServicePositionPurge.class);

    /** Supprime au plus {@code :batch} points en service plus anciens que {@code :cutoff}, les plus anciens d'abord. */
    static final String DELETE_BATCH = """
            DELETE FROM fidju.vehicle_positions p
             WHERE p.on_duty = true
               AND p.recorded_at < :cutoff
               AND (p.vehicle_id, p.source, p.recorded_at) IN (
                   SELECT d.vehicle_id, d.source, d.recorded_at
                     FROM fidju.vehicle_positions d
                    WHERE d.on_duty = true
                      AND d.recorded_at < :cutoff
                    ORDER BY d.recorded_at
                    LIMIT :batch)
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final InServicePositionRetentionProperties properties;
    private final Clock clock;

    InServicePositionPurge(
            NamedParameterJdbcTemplate jdbc, InServicePositionRetentionProperties properties, Clock clock) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.clock = clock;
    }

    @Scheduled(initialDelay = 1, fixedDelay = 1, timeUnit = TimeUnit.HOURS)
    public void purgeOnSchedule() {
        try {
            purge();
        } catch (RuntimeException e) {
            // Déjà journalisé par purge() sans donnée de la base ; la passe suivante reprend où celle-ci s'est arrêtée.
            log.warn("Purge des positions en service abandonnée, reprise à la prochaine passe.");
        }
    }

    /**
     * Supprime, par lots, les points en service plus anciens que la durée de conservation.
     *
     * @return nombre de lignes supprimées
     * @throws IllegalStateException si la base refuse un lot ; les lots précédents restent supprimés
     */
    int purge() {
        long started = System.nanoTime();
        Instant cutoff = cutoff(clock.instant());
        int deleted = 0;
        int batches = 0;
        try {
            while (true) {
                int done = jdbc.update(
                        DELETE_BATCH,
                        new MapSqlParameterSource("cutoff", cutoff.atOffset(ZoneOffset.UTC))
                                .addValue("batch", properties.batchSize()));
                if (done > 0) {
                    deleted += done;
                    batches++;
                }
                if (done < properties.batchSize()) {
                    break;
                }
            }
        } catch (DataAccessException e) {
            // Le message de la base peut citer une ligne : seuls des nombres et le type de l'erreur sont journalisés.
            log.error(
                    "Purge des positions en service interrompue après {} ligne(s) en {} lot(s) : {}.",
                    deleted,
                    batches,
                    e.getClass().getSimpleName());
            throw new IllegalStateException("Purge des positions en service interrompue");
        }
        if (deleted > 0) {
            log.info(
                    "{} position(s) en service supprimée(s) en {} lot(s) : mesure antérieure à {} (conservation {}),"
                            + " durée {} ms.",
                    deleted,
                    batches,
                    cutoff,
                    properties.retention(),
                    Duration.ofNanos(System.nanoTime() - started).toMillis());
        }
        return deleted;
    }

    /** Limite de conservation : un point en service mesuré avant cet instant (strictement) est supprimé. */
    Instant cutoff(Instant now) {
        return now.atOffset(ZoneOffset.UTC).minus(properties.retention()).toInstant();
    }
}
