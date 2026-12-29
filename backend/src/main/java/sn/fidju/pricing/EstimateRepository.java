package sn.fidju.pricing;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import sn.fidju.shared.GeoPoint;
import sn.fidju.shared.PhoneNumber;

/**
 * Dépôt interne des estimations (table {@code price_estimates}, migration V8), en SQL direct : les points sont écrits
 * et lus par les fonctions de PostGIS ({@code ST_MakePoint}, {@code ST_X}, {@code ST_Y}), sans type spatial Hibernate,
 * comme les zones du module {@code tracking}.
 *
 * <p>Toutes les valeurs passent en paramètres liés, jamais concaténées au SQL. Aucun point ni numéro n'est journalisé.
 */
@Repository
class EstimateRepository {

    private static final String POINT_PARAM = "ST_SetSRID(ST_MakePoint(?, ?), 4326)::geography";

    private static final String COLUMNS = "id, fare_id, price_xof, discount_xof, amount_due_xof,"
            + " ST_Y(pickup::geometry) AS pickup_lat, ST_X(pickup::geometry) AS pickup_lng,"
            + " ST_Y(dropoff::geometry) AS dropoff_lat, ST_X(dropoff::geometry) AS dropoff_lng,"
            + " created_by_user_id, created_by_role, customer_phone, created_at, expires_at, promo_code_id,"
            + " (SELECT code FROM promo_codes WHERE promo_codes.id = price_estimates.promo_code_id) AS promo_code";

    private final JdbcTemplate jdbc;

    EstimateRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    void insert(StoredEstimate estimate) {
        jdbc.update(
                "INSERT INTO price_estimates (id, fare_id, price_xof, discount_xof, amount_due_xof, pickup, dropoff,"
                        + " created_by_user_id, created_by_role, customer_phone, created_at, expires_at,"
                        + " promo_code_id)"
                        + " VALUES (?, ?, ?, ?, ?, " + POINT_PARAM + ", " + POINT_PARAM + ", ?, ?, ?, ?, ?, ?)",
                estimate.id(),
                estimate.fareId(),
                estimate.priceXof(),
                estimate.discountXof(),
                estimate.amountDueXof(),
                estimate.pickup().lng(),
                estimate.pickup().lat(),
                estimate.dropoff().lng(),
                estimate.dropoff().lat(),
                estimate.createdByUserId(),
                estimate.createdByRole().name(),
                estimate.customerPhone() == null ? null : estimate.customerPhone().value(),
                utc(estimate.createdAt()),
                utc(estimate.expiresAt()),
                estimate.promo() == null ? null : estimate.promo().id());
    }

    Optional<StoredEstimate> findById(UUID id) {
        return jdbc.query("SELECT " + COLUMNS + " FROM price_estimates WHERE id = ?", this::estimate, id).stream()
                .findFirst();
    }

    private StoredEstimate estimate(ResultSet rs, int row) throws SQLException {
        String phone = rs.getString("customer_phone");
        UUID promoCodeId = rs.getObject("promo_code_id", UUID.class);
        return new StoredEstimate(
                rs.getObject("id", UUID.class),
                rs.getObject("fare_id", UUID.class),
                rs.getLong("price_xof"),
                rs.getLong("discount_xof"),
                rs.getLong("amount_due_xof"),
                new GeoPoint(rs.getDouble("pickup_lat"), rs.getDouble("pickup_lng")),
                new GeoPoint(rs.getDouble("dropoff_lat"), rs.getDouble("dropoff_lng")),
                rs.getObject("created_by_user_id", UUID.class),
                EstimateRequesterRole.valueOf(rs.getString("created_by_role")),
                phone == null ? null : PhoneNumber.of(phone),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("expires_at", OffsetDateTime.class).toInstant(),
                promoCodeId == null ? null : new StoredEstimate.Promo(promoCodeId, rs.getString("promo_code")));
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
