package sn.fidju.dispatch;

import java.sql.Types;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Accès JDBC à la table {@code dispatch_offers} (migration V34). Aucune coordonnée n'y est lue ni écrite. Toutes les
 * valeurs passent en paramètres liés.
 */
@Component
class JdbcDispatchOffers implements DispatchOffers {

    /** Clé du verrou consultatif de transaction des propositions (préfixe propre au module, distinct de celui des paramètres). */
    static final long LOCK_KEY = 0x44535052_4f504f53L;

    private static final String LOCK = "SELECT pg_advisory_xact_lock(:lockKey)";

    private static final String COUNT_FOR_RIDE = "SELECT count(*) FROM fidju.dispatch_offers WHERE ride_id = :rideId";

    private static final String HAS_PENDING =
            "SELECT EXISTS (SELECT 1 FROM fidju.dispatch_offers WHERE ride_id = :rideId AND status = 'PENDING')";

    private static final String DRIVERS_OF_RIDE = "SELECT driver_id FROM fidju.dispatch_offers WHERE ride_id = :rideId";

    private static final String DRIVERS_PENDING = "SELECT driver_id FROM fidju.dispatch_offers WHERE status = 'PENDING'";

    private static final String COLUMNS = "id, ride_id, driver_id, vehicle_id, shift_id, attempt, status,"
            + " pickup_eta_seconds, pickup_distance_meters, offered_at, expires_at";

    private static final String BY_ID = "SELECT " + COLUMNS + " FROM fidju.dispatch_offers WHERE id = :id";

    private static final String PENDING_OF_DRIVER =
            "SELECT " + COLUMNS + " FROM fidju.dispatch_offers WHERE driver_id = :driverId AND status = 'PENDING'";

    private static final String INSERT = "INSERT INTO fidju.dispatch_offers (id, ride_id, driver_id, vehicle_id,"
            + " shift_id, attempt, status, pickup_eta_seconds, pickup_distance_meters, offered_at, expires_at)"
            + " VALUES (:id, :rideId, :driverId, :vehicleId, :shiftId, :attempt, 'PENDING', :eta, :distance,"
            + " :offeredAt, :expiresAt)";

    private static final String NEXT_DUE = "SELECT id, ride_id, driver_id, vehicle_id, attempt FROM fidju.dispatch_offers"
            + " WHERE status = 'PENDING' AND expires_at <= :now ORDER BY expires_at, id LIMIT 1"
            + " FOR UPDATE SKIP LOCKED";

    private static final String CLOSE = "UPDATE fidju.dispatch_offers SET status = :status, closed_at = :closedAt"
            + " WHERE id = :id AND status = 'PENDING'";

    private static final String WITHDRAW = "UPDATE fidju.dispatch_offers SET status = 'WITHDRAWN',"
            + " closed_at = :closedAt WHERE ride_id = :rideId AND status = 'PENDING'"
            + " RETURNING id, driver_id, vehicle_id";

    private final NamedParameterJdbcTemplate jdbc;

    JdbcDispatchOffers(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void lockProposals() {
        jdbc.query(LOCK, Map.of("lockKey", LOCK_KEY), (ResultSetExtractor<Void>) resultSet -> null);
    }

    @Override
    public int countForRide(UUID rideId) {
        Integer count = jdbc.queryForObject(COUNT_FOR_RIDE, Map.of("rideId", rideId), Integer.class);
        return count == null ? 0 : count;
    }

    @Override
    public boolean hasPending(UUID rideId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(HAS_PENDING, Map.of("rideId", rideId), Boolean.class));
    }

    @Override
    public Set<UUID> driversOfferedForRide(UUID rideId) {
        List<UUID> drivers = jdbc.queryForList(DRIVERS_OF_RIDE, Map.of("rideId", rideId), UUID.class);
        return new HashSet<>(drivers);
    }

    @Override
    public Set<UUID> driversWithPendingOffer() {
        List<UUID> drivers = jdbc.queryForList(DRIVERS_PENDING, Map.<String, Object>of(), UUID.class);
        return new HashSet<>(drivers);
    }

    @Override
    public Optional<StoredOffer> findById(UUID offerId) {
        return jdbc.query(BY_ID, Map.of("id", offerId), JdbcDispatchOffers::stored).stream().findFirst();
    }

    @Override
    public Optional<StoredOffer> findPendingOfDriver(UUID driverId) {
        return jdbc.query(PENDING_OF_DRIVER, Map.of("driverId", driverId), JdbcDispatchOffers::stored).stream()
                .findFirst();
    }

    private static StoredOffer stored(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new StoredOffer(
                rs.getObject("id", UUID.class),
                rs.getObject("ride_id", UUID.class),
                rs.getObject("driver_id", UUID.class),
                rs.getObject("vehicle_id", UUID.class),
                rs.getObject("shift_id", UUID.class),
                rs.getInt("attempt"),
                OfferStatus.valueOf(rs.getString("status")),
                rs.getInt("pickup_eta_seconds"),
                rs.getInt("pickup_distance_meters"),
                rs.getObject("offered_at", java.time.OffsetDateTime.class).toInstant(),
                rs.getObject("expires_at", java.time.OffsetDateTime.class).toInstant());
    }

    @Override
    public void insert(NewOffer offer) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("id", offer.id())
                .addValue("rideId", offer.rideId())
                .addValue("driverId", offer.driverId())
                .addValue("vehicleId", offer.vehicleId())
                .addValue("shiftId", offer.shiftId())
                .addValue("attempt", offer.attempt())
                .addValue("eta", offer.pickupEtaSeconds())
                .addValue("distance", offer.pickupDistanceMeters())
                .addValue("offeredAt", utc(offer.offeredAt()), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("expiresAt", utc(offer.expiresAt()), Types.TIMESTAMP_WITH_TIMEZONE);
        jdbc.update(INSERT, parameters);
    }

    @Override
    public Optional<DueOffer> lockNextDue(Instant now) {
        MapSqlParameterSource parameters =
                new MapSqlParameterSource().addValue("now", utc(now), Types.TIMESTAMP_WITH_TIMEZONE);
        return jdbc.query(NEXT_DUE, parameters, (rs, row) -> new DueOffer(
                        rs.getObject("id", UUID.class), rs.getObject("ride_id", UUID.class), rs.getObject("driver_id", UUID.class),
                        rs.getObject("vehicle_id", UUID.class), rs.getInt("attempt")))
                .stream()
                .findFirst();
    }

    @Override
    public boolean close(UUID offerId, OfferStatus finalStatus, Instant closedAt) {
        if (finalStatus == OfferStatus.PENDING) {
            throw new IllegalArgumentException("Un statut final est attendu.");
        }
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("id", offerId)
                .addValue("status", finalStatus.name())
                .addValue("closedAt", utc(closedAt), Types.TIMESTAMP_WITH_TIMEZONE);
        return jdbc.update(CLOSE, parameters) == 1;
    }

    @Override
    public List<WithdrawnOffer> withdrawPendingOfRide(UUID rideId, Instant closedAt) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("rideId", rideId)
                .addValue("closedAt", utc(closedAt), Types.TIMESTAMP_WITH_TIMEZONE);
        return jdbc.query(WITHDRAW, parameters, (rs, row) ->
                new WithdrawnOffer(rs.getObject("id", UUID.class), rs.getObject("driver_id", UUID.class),
                        rs.getObject("vehicle_id", UUID.class)));
    }

    private static java.time.OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
