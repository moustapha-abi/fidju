package sn.fidju.driver;

import java.sql.Types;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Insertion d'un service ouvert, dans la transaction en cours (même connexion que JPA).
 *
 * <p>{@code INSERT ... ON CONFLICT DO NOTHING} : si le chauffeur ou le véhicule a déjà un service ouvert (index uniques
 * partiels {@code shifts_open_driver_uk} et {@code shifts_open_vehicle_uk}), rien n'est inséré et la transaction reste
 * utilisable, ce qui permet de mémoriser le refus avec la clé d'idempotence. Une ouverture concurrente encore en cours
 * est attendue par PostgreSQL avant de décider.
 */
@Component
class ShiftInsertion {

    private static final String INSERT = "INSERT INTO fidju.shifts"
            + " (id, driver_id, vehicle_id, status, started_at, start_odometer_km, start_occurred_at)"
            + " VALUES (:id, :driverId, :vehicleId, 'OPEN', :startedAt, :startOdometerKm, :startOccurredAt)"
            + " ON CONFLICT DO NOTHING";

    private final NamedParameterJdbcTemplate jdbc;

    ShiftInsertion(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** @return vrai si le service est inséré, faux si un service ouvert du chauffeur ou du véhicule l'en empêche */
    boolean insertIfNoOpenShift(
            UUID id, UUID driverId, UUID vehicleId, Instant startedAt, long startOdometerKm, Instant startOccurredAt) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("id", id)
                .addValue("driverId", driverId)
                .addValue("vehicleId", vehicleId)
                .addValue("startedAt", startedAt.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("startOdometerKm", startOdometerKm)
                .addValue(
                        "startOccurredAt",
                        startOccurredAt == null ? null : startOccurredAt.atOffset(ZoneOffset.UTC),
                        Types.TIMESTAMP_WITH_TIMEZONE);
        return jdbc.update(INSERT, parameters) == 1;
    }
}
