package sn.fidju.ride;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import sn.fidju.shared.GeoPoint;

/**
 * Dépôt interne des courses et de leur journal (tables {@code rides} et {@code ride_events}, migration V10), en SQL
 * direct dans la transaction en cours (même connexion que JPA) : les points sont écrits et lus par les fonctions de
 * PostGIS ({@code ST_MakePoint}, {@code ST_X}, {@code ST_Y}), sans type spatial côté Java.
 *
 * <p>Toutes les valeurs passent en paramètres liés, jamais concaténées au SQL. Aucun point n'est journalisé.
 */
@Repository
class RideRepository {

    /** Point WGS84 en geography ; {@code NULL} si la longitude et la latitude sont nulles. */
    private static final String POINT = "ST_SetSRID(ST_MakePoint(CAST(:%1$sLng AS double precision),"
            + " CAST(:%1$sLat AS double precision)), 4326)::geography";

    private static final String INSERT_RIDE = "INSERT INTO fidju.rides"
            + " (id, origin, status, version, revision, driver_id, vehicle_id, shift_id, pickup_point, dropoff_point,"
            + " dropoff_label, dropoff_landmark_id, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
            + " payment_method, created_at, started_at)"
            + " VALUES (:id, :origin, :status, :version, :revision, :driverId, :vehicleId, :shiftId, "
            + POINT.formatted("pickup") + ", " + POINT.formatted("dropoff") + ","
            + " :dropoffLabel, :dropoffLandmarkId, :fareId, :announcedPriceXof, :discountXof, :amountDueXof,"
            + " :paymentMethod, :createdAt, :startedAt)";

    private static final String INSERT_EVENT = "INSERT INTO fidju.ride_events"
            + " (id, ride_id, sequence, from_status, to_status, actor_user_id, actor_role, occurred_at, recorded_at)"
            + " VALUES (:id, :rideId, :sequence, :fromStatus, :toStatus, :actorUserId, :actorRole, :occurredAt,"
            + " :recordedAt)";

    private static final String SELECT_RIDE = "SELECT id, origin, status, version, revision, driver_id, vehicle_id,"
            + " shift_id, ST_Y(pickup_point::geometry) AS pickup_lat, ST_X(pickup_point::geometry) AS pickup_lng,"
            + " ST_Y(dropoff_point::geometry) AS dropoff_lat, ST_X(dropoff_point::geometry) AS dropoff_lng,"
            + " dropoff_label, dropoff_landmark_id, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
            + " payment_method, created_at, started_at"
            + " FROM fidju.rides WHERE id = :id";

    private static final String ACTIVE_RIDE_OF_DRIVER = "SELECT EXISTS (SELECT 1 FROM fidju.rides"
            + " WHERE driver_id = :driverId AND status IN ('ACCEPTEE', 'SUR_PLACE', 'EN_COURSE'))";

    private final NamedParameterJdbcTemplate jdbc;

    RideRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Événement de course à écrire dans le journal (schéma {@code RideEvent}). */
    record NewRideEvent(
            UUID id,
            UUID rideId,
            long sequence,
            RideStatus fromStatus,
            RideStatus toStatus,
            UUID actorUserId,
            String actorRole,
            Instant occurredAt,
            Instant recordedAt) {}

    /** Vrai si le chauffeur a une course {@code ACCEPTEE}, {@code SUR_PLACE} ou {@code EN_COURSE}. */
    boolean hasActiveRide(UUID driverId) {
        Boolean exists = jdbc.queryForObject(
                ACTIVE_RIDE_OF_DRIVER, new MapSqlParameterSource("driverId", driverId), Boolean.class);
        return Boolean.TRUE.equals(exists);
    }

    void insert(StoredRide ride) {
        Place dropoff = ride.dropoff();
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("id", ride.id())
                .addValue("origin", ride.origin().name())
                .addValue("status", ride.status().name())
                .addValue("version", ride.version())
                .addValue("revision", ride.revision())
                .addValue("driverId", ride.driverId(), Types.OTHER)
                .addValue("vehicleId", ride.vehicleId(), Types.OTHER)
                .addValue("shiftId", ride.shiftId(), Types.OTHER)
                .addValue("pickupLat", ride.pickup().lat(), Types.DOUBLE)
                .addValue("pickupLng", ride.pickup().lng(), Types.DOUBLE)
                .addValue("dropoffLat", dropoff == null ? null : dropoff.point().lat(), Types.DOUBLE)
                .addValue("dropoffLng", dropoff == null ? null : dropoff.point().lng(), Types.DOUBLE)
                .addValue("dropoffLabel", dropoff == null ? null : dropoff.label(), Types.VARCHAR)
                .addValue("dropoffLandmarkId", dropoff == null ? null : dropoff.landmarkId(), Types.OTHER)
                .addValue("fareId", ride.fareId())
                .addValue("announcedPriceXof", ride.announcedPriceXof())
                .addValue("discountXof", ride.discountXof())
                .addValue("amountDueXof", ride.amountDueXof())
                .addValue("paymentMethod", ride.paymentMethod().name())
                .addValue("createdAt", utc(ride.createdAt()), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("startedAt", utc(ride.startedAt()), Types.TIMESTAMP_WITH_TIMEZONE);
        jdbc.update(INSERT_RIDE, parameters);
    }

    void insert(NewRideEvent event) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("id", event.id())
                .addValue("rideId", event.rideId())
                .addValue("sequence", event.sequence())
                .addValue("fromStatus", event.fromStatus() == null ? null : event.fromStatus().name(), Types.VARCHAR)
                .addValue("toStatus", event.toStatus().name())
                .addValue("actorUserId", event.actorUserId(), Types.OTHER)
                .addValue("actorRole", event.actorRole())
                .addValue("occurredAt", utc(event.occurredAt()), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("recordedAt", utc(event.recordedAt()), Types.TIMESTAMP_WITH_TIMEZONE);
        jdbc.update(INSERT_EVENT, parameters);
    }

    Optional<StoredRide> findById(UUID id) {
        return jdbc.query(SELECT_RIDE, new MapSqlParameterSource("id", id), RideRepository::ride).stream()
                .findFirst();
    }

    private static StoredRide ride(ResultSet rs, int row) throws SQLException {
        Double dropoffLat = rs.getObject("dropoff_lat", Double.class);
        Double dropoffLng = rs.getObject("dropoff_lng", Double.class);
        Place dropoff = dropoffLat == null || dropoffLng == null
                ? null
                : new Place(
                        new GeoPoint(dropoffLat, dropoffLng),
                        rs.getString("dropoff_label"),
                        rs.getObject("dropoff_landmark_id", UUID.class));
        return new StoredRide(
                rs.getObject("id", UUID.class),
                RideOrigin.valueOf(rs.getString("origin")),
                RideStatus.valueOf(rs.getString("status")),
                rs.getLong("version"),
                rs.getLong("revision"),
                rs.getObject("driver_id", UUID.class),
                rs.getObject("vehicle_id", UUID.class),
                rs.getObject("shift_id", UUID.class),
                new GeoPoint(rs.getDouble("pickup_lat"), rs.getDouble("pickup_lng")),
                dropoff,
                rs.getObject("fare_id", UUID.class),
                rs.getLong("announced_price_xof"),
                rs.getLong("discount_xof"),
                rs.getLong("amount_due_xof"),
                PaymentMethod.valueOf(rs.getString("payment_method")),
                instant(rs, "created_at"),
                instant(rs, "started_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }
}
