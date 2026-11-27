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
import sn.fidju.ride.RideStatus;

/**
 * Un SMS de secours au plus par course et par étape (table {@code ride_sms_notifications}, V44). La réservation
 * s'écrit avant l'envoi, dans la transaction de l'écouteur : un événement rejoué, ou une course qui repasse par la même
 * étape, ne réserve rien. Aucune donnée sur le destinataire ni sur le texte n'est conservée.
 */
@Repository
class SmsFallbackLedger {

    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;

    SmsFallbackLedger(NamedParameterJdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** @return vrai si l'envoi de cette étape pour cette course est réservé maintenant, faux s'il l'était déjà */
    boolean reserve(UUID rideId, RideStatus status) {
        OffsetDateTime now = clock.instant().truncatedTo(ChronoUnit.MILLIS).atOffset(ZoneOffset.UTC);
        return jdbc.update(
                        "INSERT INTO fidju.ride_sms_notifications (ride_id, status, created_at)"
                                + " VALUES (:rideId, :status, :now) ON CONFLICT (ride_id, status) DO NOTHING",
                        new MapSqlParameterSource()
                                .addValue("rideId", rideId)
                                .addValue("status", status.name())
                                .addValue("now", now, Types.TIMESTAMP_WITH_TIMEZONE))
                > 0;
    }
}
