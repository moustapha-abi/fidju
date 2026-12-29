package sn.fidju.pricing;

import java.sql.Types;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import sn.fidju.shared.PhoneNumber;

/**
 * Accès au journal des usages {@code promo_code_redemptions} (migration V67) et aux colonnes d'usage de
 * {@code promo_codes}. Interne au module.
 */
@Component
class PromoCodeRedemptionStore {

    private static final String INSERT = "INSERT INTO fidju.promo_code_redemptions (id, promo_code_id, ride_id,"
            + " passenger_user_id, customer_phone, applied_by_user_id, applied_by_role, discount_xof, status,"
            + " created_at) VALUES (:id, :promoCodeId, :rideId, :passengerUserId, :customerPhone, :appliedBy,"
            + " :appliedByRole, :discountXof, 'APPLIED', :createdAt)";

    private static final String COUNT = "SELECT count(*) FROM fidju.promo_code_redemptions"
            + " WHERE promo_code_id = :promoCodeId AND status = 'APPLIED' AND ";

    private static final String RELEASE = "UPDATE fidju.promo_code_redemptions SET status = 'RELEASED',"
            + " released_at = :releasedAt WHERE ride_id = :rideId AND status = 'APPLIED' RETURNING promo_code_id";

    private static final String COUNT_USAGE = "UPDATE fidju.promo_codes SET usage_count = usage_count + 1,"
            + " first_used_at = COALESCE(first_used_at, :usedAt) WHERE id = :promoCodeId";

    private static final String UNCOUNT_USAGE =
            "UPDATE fidju.promo_codes SET usage_count = usage_count - 1 WHERE id = :promoCodeId";

    private final NamedParameterJdbcTemplate jdbc;

    PromoCodeRedemptionStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Usages non libérés d'un passager : par son compte, sinon par le numéro du client. */
    int countApplied(UUID promoCodeId, UUID passengerUserId, PhoneNumber customerPhone) {
        MapSqlParameterSource parameters = new MapSqlParameterSource("promoCodeId", promoCodeId);
        String condition;
        if (passengerUserId != null) {
            condition = "passenger_user_id = :passengerUserId";
            parameters.addValue("passengerUserId", passengerUserId);
        } else {
            condition = "customer_phone = :customerPhone";
            parameters.addValue("customerPhone", customerPhone.value());
        }
        return jdbc.queryForObject(COUNT + condition, parameters, Integer.class);
    }

    void insert(
            UUID id,
            UUID promoCodeId,
            UUID rideId,
            UUID passengerUserId,
            PhoneNumber customerPhone,
            UUID appliedBy,
            EstimateRequesterRole appliedByRole,
            long discountXof,
            Instant createdAt) {
        jdbc.update(INSERT, new MapSqlParameterSource()
                .addValue("id", id)
                .addValue("promoCodeId", promoCodeId)
                .addValue("rideId", rideId)
                .addValue("passengerUserId", passengerUserId, Types.OTHER)
                .addValue("customerPhone", customerPhone == null ? null : customerPhone.value(), Types.VARCHAR)
                .addValue("appliedBy", appliedBy)
                .addValue("appliedByRole", appliedByRole.name())
                .addValue("discountXof", discountXof)
                .addValue("createdAt", createdAt.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE));
    }

    /** @return le code de l'usage libéré par cet appel, vide s'il n'y avait rien à libérer */
    Optional<UUID> release(UUID rideId, Instant releasedAt) {
        MapSqlParameterSource parameters = new MapSqlParameterSource("rideId", rideId)
                .addValue("releasedAt", releasedAt.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE);
        return jdbc.queryForList(RELEASE, parameters, UUID.class).stream().findFirst();
    }

    void countUsage(UUID promoCodeId, Instant usedAt) {
        jdbc.update(COUNT_USAGE, new MapSqlParameterSource("promoCodeId", promoCodeId)
                .addValue("usedAt", usedAt.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE));
    }

    void uncountUsage(UUID promoCodeId) {
        jdbc.update(UNCOUNT_USAGE, new MapSqlParameterSource("promoCodeId", promoCodeId));
    }
}
