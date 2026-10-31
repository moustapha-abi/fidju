package sn.fidju.tracking;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Dépôt interne des positions (hypertable TimescaleDB {@code vehicle_positions}, migration V9), en SQL direct : le point
 * est écrit par PostGIS ({@code ST_MakePoint}, ordre longitude puis latitude), sans type spatial côté Java.
 *
 * <p>Dédoublonnage par (véhicule, source, heure de mesure), clé naturelle des positions (ADR 0015) : un point déjà
 * enregistré, par un lot précédent ou plus haut dans le même lot, n'est pas réécrit ({@code ON CONFLICT DO NOTHING}).
 *
 * <p>Toutes les valeurs passent en paramètres liés, jamais concaténées au SQL. Aucune coordonnée n'est journalisée.
 */
@Repository
class PositionRepository {

    static final String INSERT = "INSERT INTO vehicle_positions (vehicle_id, source, recorded_at, received_at, point,"
            + " speed_mps, heading_degrees, accuracy_meters, on_duty, shift_id)"
            + " VALUES (?, ?, ?, ?, ST_SetSRID(ST_MakePoint(?, ?), 4326)::geography, ?, ?, ?, ?, ?)"
            + " ON CONFLICT (vehicle_id, source, recorded_at) DO NOTHING";

    private final JdbcTemplate jdbc;

    PositionRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Position à enregistrer, déjà contrôlée.
     *
     * @param shiftId service de rattachement, {@code null} pour une position hors service
     */
    record NewPosition(
            UUID vehicleId,
            PositionSource source,
            Instant recordedAt,
            Instant receivedAt,
            double lat,
            double lng,
            Double speedMetersPerSecond,
            Double headingDegrees,
            Double accuracyMeters,
            UUID shiftId) {

        NewPosition {
            Objects.requireNonNull(vehicleId, "vehicleId");
            Objects.requireNonNull(source, "source");
            Objects.requireNonNull(recordedAt, "recordedAt");
            Objects.requireNonNull(receivedAt, "receivedAt");
        }

        boolean onDuty() {
            return shiftId != null;
        }

        /** Ni coordonnée, ni vitesse, ni cap dans un journal. */
        @Override
        public String toString() {
            return "NewPosition[vehicleId=" + vehicleId + ", source=" + source + ", recordedAt=" + recordedAt
                    + ", shiftId=" + shiftId + ", coordonnées masquées]";
        }
    }

    /**
     * Enregistre les positions dans l'ordre, en ignorant celles déjà connues.
     *
     * @return nombre de positions réellement enregistrées ; les autres sont des doublons
     */
    int insertIgnoringDuplicates(List<NewPosition> positions) {
        if (positions.isEmpty()) {
            return 0;
        }
        int[] counts = jdbc.batchUpdate(INSERT, new BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement ps, int i) throws SQLException {
                NewPosition position = positions.get(i);
                ps.setObject(1, position.vehicleId());
                ps.setString(2, position.source().name());
                ps.setObject(3, utc(position.recordedAt()));
                ps.setObject(4, utc(position.receivedAt()));
                ps.setDouble(5, position.lng());
                ps.setDouble(6, position.lat());
                setNullableDouble(ps, 7, position.speedMetersPerSecond());
                setNullableDouble(ps, 8, position.headingDegrees());
                setNullableDouble(ps, 9, position.accuracyMeters());
                ps.setBoolean(10, position.onDuty());
                if (position.shiftId() == null) {
                    ps.setNull(11, Types.OTHER);
                } else {
                    ps.setObject(11, position.shiftId());
                }
            }

            @Override
            public int getBatchSize() {
                return positions.size();
            }
        });
        int inserted = 0;
        for (int count : counts) {
            if (count < 0) {
                // Nombre de lignes inconnu (lots réécrits par le pilote) : le dédoublonnage ne serait plus compté.
                throw new IllegalStateException("Nombre de positions enregistrées inconnu.");
            }
            inserted += count;
        }
        return inserted;
    }

    private static void setNullableDouble(PreparedStatement ps, int index, Double value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.DOUBLE);
        } else {
            ps.setDouble(index, value);
        }
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
