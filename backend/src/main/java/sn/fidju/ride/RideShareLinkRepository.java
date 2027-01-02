package sn.fidju.ride;

import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** Table {@code ride_share_links} (V72) : condensat du jeton seulement, ni jeton ni numéro. */
@Repository
class RideShareLinkRepository {

    private static final String LOCK_PASSENGER = "SELECT pg_advisory_xact_lock(:lockKey)";

    private static final String INSERT = "INSERT INTO fidju.ride_share_links"
            + " (id, ride_id, token_hash, created_at, expires_at)"
            + " VALUES (:id, :rideId, :tokenHash, :createdAt, :expiresAt)";

    private static final String NTH_RECENT_OF_RIDE = "SELECT l.created_at FROM fidju.ride_share_links l"
            + " WHERE l.ride_id = :id AND l.created_at > :since ORDER BY l.created_at DESC OFFSET :skip LIMIT 1";

    private static final String NTH_RECENT_OF_PASSENGER = "SELECT l.created_at FROM fidju.ride_share_links l"
            + " JOIN fidju.rides r ON r.id = l.ride_id"
            + " WHERE r.passenger_id = :id AND l.created_at > :since ORDER BY l.created_at DESC OFFSET :skip LIMIT 1";

    private static final String FIND_BY_TOKEN_HASH = "SELECT l.ride_id, l.expires_at,"
            + " (SELECT max(e.recorded_at) FROM fidju.ride_events e WHERE e.ride_id = l.ride_id) AS updated_at"
            + " FROM fidju.ride_share_links l WHERE l.token_hash = :tokenHash";

    private final NamedParameterJdbcTemplate jdbc;

    /**
     * Lien retrouvé par le condensat de son jeton.
     *
     * @param lastTransitionAt heure de la dernière transition journalisée de la course, ou {@code null}
     */
    record StoredShareLink(UUID rideId, Instant expiresAt, Instant lastTransitionAt) {}

    RideShareLinkRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Sérialise, jusqu'à la fin de la transaction, les créations de liens d'un passager : sans cela, des requêtes
     * simultanées passeraient ensemble sous les plafonds.
     */
    void lockPassenger(long lockKey) {
        jdbc.query(LOCK_PASSENGER, new MapSqlParameterSource("lockKey", lockKey), rs -> {});
    }

    /** Création du {@code rank}-ième lien le plus récent de la course depuis {@code since}, s'il existe. */
    Optional<Instant> nthRecentOfRide(UUID rideId, int rank, Instant since) {
        return nthRecent(NTH_RECENT_OF_RIDE, rideId, rank, since);
    }

    /** Comme {@link #nthRecentOfRide}, sur toutes les courses du passager. */
    Optional<Instant> nthRecentOfPassenger(UUID passengerId, int rank, Instant since) {
        return nthRecent(NTH_RECENT_OF_PASSENGER, passengerId, rank, since);
    }

    void insert(UUID id, UUID rideId, byte[] tokenHash, Instant createdAt, Instant expiresAt) {
        jdbc.update(INSERT, new MapSqlParameterSource()
                .addValue("id", id)
                .addValue("rideId", rideId)
                .addValue("tokenHash", tokenHash, Types.BINARY)
                .addValue("createdAt", utc(createdAt), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("expiresAt", utc(expiresAt), Types.TIMESTAMP_WITH_TIMEZONE));
    }

    Optional<StoredShareLink> findByTokenHash(byte[] tokenHash) {
        MapSqlParameterSource parameters = new MapSqlParameterSource().addValue("tokenHash", tokenHash, Types.BINARY);
        return jdbc.query(FIND_BY_TOKEN_HASH, parameters, (rs, row) -> {
                    OffsetDateTime updatedAt = rs.getObject("updated_at", OffsetDateTime.class);
                    return new StoredShareLink(
                            rs.getObject("ride_id", UUID.class),
                            rs.getObject("expires_at", OffsetDateTime.class).toInstant(),
                            updatedAt == null ? null : updatedAt.toInstant());
                })
                .stream()
                .findFirst();
    }

    private Optional<Instant> nthRecent(String query, UUID id, int rank, Instant since) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("id", id)
                .addValue("since", utc(since), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("skip", rank - 1);
        return jdbc.query(query, parameters, (rs, row) -> rs.getObject("created_at", OffsetDateTime.class).toInstant())
                .stream()
                .findFirst();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
