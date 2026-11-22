package sn.fidju.tracking;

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
 * Conservation des positions hors service ({@code vehicle_positions}, migration V9) : une position hors service
 * ({@code on_duty = false}, donc {@code shift_id IS NULL}, contrainte {@code vehicle_positions_on_duty_shift_ck}) est
 * conservée 7 jours après sa mesure, puis supprimée ({@link OffDutyPositionRetentionProperties} ; ADR 0022, qui complète
 * l'ADR 0011). Pendant le pilote, le téléphone ne mesure ni n'envoie de position hors service (ADR 0065) : cette purge
 * est un garde-fou, elle ne supprime en pratique rien.
 *
 * <p>Alerte de circulation hors service. L'ADR 0022 conserve 30 jours après la fermeture d'une alerte
 * {@code OFF_DUTY_MOVEMENT} les positions qui la fondent. Le registre ({@code alerts}, V22) ne dit pas lesquelles : il
 * garde le véhicule, la date de création, la dernière position et la fermeture ({@code resolved_at}), pas la fenêtre
 * de temps des positions retenues, et aucun code ne produit encore ce type d'alerte. Plutôt que d'inventer une règle de
 * rattachement, la purge retient l'option la plus protectrice pour la preuve : ne sont pas supprimées les positions
 * hors service d'un véhicule ayant une alerte {@code OFF_DUTY_MOVEMENT} non fermée (jamais supprimées tant que
 * l'alerte n'est pas résolue, qu'elle soit ouverte ou prise en charge) ou fermée depuis moins de 30 jours
 * ({@code resolved_at >= maintenant - 30 jours}, la limite exacte est gardée), et mesurées au plus tard à la
 * fermeture de l'alerte (une position mesurée après la fermeture ne peut pas la fonder). Cette règle sera resserrée
 * quand la fenêtre de l'alerte sera définie (question ouverte).
 *
 * <p>Périmètre. Seules les positions hors service sont concernées. Les points en service (3 mois, puis agrégats sans
 * identifiant, ADR 0022) ne sont pas traités ici : les agrégats ne sont définis nulle part. Aucun point en service
 * n'est jamais supprimé par cette classe, et la suppression est un {@code DELETE} borné, pas un {@code drop_chunks}, qui
 * supprimerait aussi les points en service d'un même morceau.
 *
 * <p>Une fois par heure, la première une heure après le démarrage ({@code fixedDelay} : jamais deux passes en même
 * temps), les positions hors service mesurées strictement avant l'heure du cœur ({@link Clock}) moins 7 jours sont
 * supprimées ; une position mesurée exactement à la limite est gardée.
 *
 * <p>Le journal applicatif ne donne que le nombre de lignes, la date limite et la durée de conservation : jamais un
 * identifiant de véhicule ni une coordonnée. {@code fidju_app} garde le droit {@code DELETE} sur la table ({@code
 * afterMigrate.sql} ne retire que {@code UPDATE} et {@code TRUNCATE}).
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(OffDutyPositionRetentionProperties.class)
class OffDutyPositionPurge {

    private static final Logger log = LoggerFactory.getLogger(OffDutyPositionPurge.class);

    static final String DELETE = """
            DELETE FROM fidju.vehicle_positions p
             WHERE p.on_duty = false
               AND p.shift_id IS NULL
               AND p.recorded_at < :cutoff
               AND NOT EXISTS (
                   SELECT 1 FROM fidju.alerts a
                    WHERE a.type = 'OFF_DUTY_MOVEMENT'
                      AND a.vehicle_id = p.vehicle_id
                      AND (a.resolved_at IS NULL OR a.resolved_at >= :alertCutoff)
                      AND p.recorded_at <= COALESCE(a.resolved_at, p.recorded_at))
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final OffDutyPositionRetentionProperties properties;
    private final Clock clock;

    OffDutyPositionPurge(
            NamedParameterJdbcTemplate jdbc, OffDutyPositionRetentionProperties properties, Clock clock) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.clock = clock;
    }

    @Scheduled(initialDelay = 1, fixedDelay = 1, timeUnit = TimeUnit.HOURS)
    public void purgeOnSchedule() {
        purge();
    }

    /**
     * Supprime les positions hors service plus anciennes que la durée de conservation, sauf celles que protège une
     * alerte {@code OFF_DUTY_MOVEMENT}.
     *
     * @return nombre de lignes supprimées
     */
    int purge() {
        Instant now = clock.instant();
        Instant cutoff = cutoff(now);
        int deleted = jdbc.update(
                DELETE,
                new MapSqlParameterSource("cutoff", cutoff.atOffset(ZoneOffset.UTC))
                        .addValue("alertCutoff", alertCutoff(now).atOffset(ZoneOffset.UTC)));
        if (deleted > 0) {
            log.info(
                    "{} position(s) hors service supprimée(s) : mesure antérieure à {} (conservation {}).",
                    deleted,
                    cutoff,
                    properties.retention());
        }
        return deleted;
    }

    /** Limite de conservation : une position hors service mesurée avant cet instant (strictement) est supprimée. */
    Instant cutoff(Instant now) {
        return now.minus(properties.retention());
    }

    /** Une alerte fermée avant cet instant (strictement) ne protège plus les positions de son véhicule. */
    Instant alertCutoff(Instant now) {
        return now.minus(properties.alertRetention());
    }
}
