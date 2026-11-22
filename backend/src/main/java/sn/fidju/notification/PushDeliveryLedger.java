package sn.fidju.notification;

import java.sql.Types;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Déduplication des notifications d'étape (règle 7 de {@code docs/conception/evenements-modules.md}) : une ligne par
 * couple {@code rideId} et {@code version} déjà traité (table {@code ride_push_notifications}, V40). Un événement livré
 * deux fois (rejeu du registre de publications) ne produit qu'un envoi. Aucune donnée sur le destinataire, le jeton ou le
 * texte n'est conservée.
 */
@Repository
class PushDeliveryLedger {

    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;

    PushDeliveryLedger(NamedParameterJdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /**
     * Note le couple dans la transaction de l'écouteur.
     *
     * @return vrai si le couple est nouveau (envoyer), faux s'il était déjà noté (ne rien envoyer)
     */
    boolean firstTime(UUID rideId, long version) {
        OffsetDateTime now = clock.instant().truncatedTo(ChronoUnit.MILLIS).atOffset(ZoneOffset.UTC);
        return jdbc.update(
                        "INSERT INTO fidju.ride_push_notifications (ride_id, version, created_at)"
                                + " VALUES (:rideId, :version, :now) ON CONFLICT (ride_id, version) DO NOTHING",
                        new MapSqlParameterSource()
                                .addValue("rideId", rideId)
                                .addValue("version", version)
                                .addValue("now", now, Types.TIMESTAMP_WITH_TIMEZONE))
                > 0;
    }
}
