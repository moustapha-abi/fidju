package sn.fidju.pricing;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

/** Accès aux tables {@code promo_codes} et {@code promo_code_changes} (migration V64). Interne au module. */
@Component
class PromoCodeStore {

    private static final String SELECT = "SELECT id, code, description, discount_type, discount_amount_xof,"
            + " discount_percent, valid_from, valid_until, max_total_uses, max_uses_per_passenger, usage_count,"
            + " first_used_at, active, created_by_user_id, created_at FROM fidju.promo_codes";

    /** {@code ON CONFLICT} : un doublon, même concurrent, n'insère rien et laisse la transaction utilisable. */
    private static final String INSERT = "INSERT INTO fidju.promo_codes (id, code, description, discount_type,"
            + " discount_amount_xof, discount_percent, valid_from, valid_until, max_total_uses,"
            + " max_uses_per_passenger, usage_count, active, created_by_user_id, created_at)"
            + " VALUES (:id, :code, :description, :discountType, :amount, :percent, :validFrom, :validUntil,"
            + " :maxTotalUses, :maxUsesPerPassenger, 0, :active, :authorId, :createdAt)"
            + " ON CONFLICT (code) DO NOTHING";

    private static final String UPDATE = "UPDATE fidju.promo_codes SET description = :description,"
            + " discount_amount_xof = :amount, discount_percent = :percent, valid_from = :validFrom,"
            + " valid_until = :validUntil, max_total_uses = :maxTotalUses,"
            + " max_uses_per_passenger = :maxUsesPerPassenger, active = :active WHERE id = :id";

    private static final String JOURNAL = "INSERT INTO fidju.promo_code_changes"
            + " (id, promo_code_id, changed_by_user_id, changed_at, before_state, after_state)"
            + " VALUES (:id, :promoCodeId, :authorId, :changedAt, CAST(:beforeState AS jsonb),"
            + " CAST(:afterState AS jsonb))";

    /** Ligne lue : le code et la date de son premier usage, {@code null} s'il n'a jamais servi. */
    record Row(PromoCode promoCode, Instant firstUsedAt) {}

    private final NamedParameterJdbcTemplate jdbc;

    PromoCodeStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Row> find(UUID id) {
        return query(SELECT + " WHERE id = :id", new MapSqlParameterSource("id", id)).stream().findFirst();
    }

    /** @param code code en majuscules */
    Optional<Row> findByCode(String code) {
        return query(SELECT + " WHERE code = :code", new MapSqlParameterSource("code", code)).stream().findFirst();
    }

    /** Ligne verrouillée jusqu'à la fin de la transaction : deux modifications passent l'une après l'autre. */
    Optional<Row> findForUpdate(UUID id) {
        return query(SELECT + " WHERE id = :id FOR UPDATE", new MapSqlParameterSource("id", id)).stream()
                .findFirst();
    }

    /**
     * Codes situés après la clé ({@code createdAt}, {@code id}), du plus récent au plus ancien.
     *
     * @param active filtre facultatif sur l'indicateur d'activation
     * @param code filtre facultatif sur le code exact, en majuscules
     */
    List<PromoCode> findPageBefore(Instant createdAt, UUID id, Boolean active, String code, int limit) {
        List<String> conditions = new ArrayList<>(List.of("(created_at, id) < (:createdAt, :id)"));
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("id", id)
                .addValue("limit", limit);
        time(parameters, "createdAt", createdAt);
        if (active != null) {
            conditions.add("active = :active");
            parameters.addValue("active", active);
        }
        if (code != null) {
            conditions.add("code = :code");
            parameters.addValue("code", code);
        }
        String sql = SELECT + " WHERE " + String.join(" AND ", conditions)
                + " ORDER BY created_at DESC, id DESC LIMIT :limit";
        return query(sql, parameters).stream().map(Row::promoCode).toList();
    }

    /** @return faux si le code existe déjà */
    boolean insert(UUID id, PromoCode.State state, UUID authorId, Instant createdAt) {
        MapSqlParameterSource parameters = values(id, state)
                .addValue("code", state.code())
                .addValue("discountType", state.discountType())
                .addValue("authorId", authorId);
        time(parameters, "createdAt", createdAt);
        return jdbc.update(INSERT, parameters) == 1;
    }

    void update(UUID id, PromoCode.State state) {
        jdbc.update(UPDATE, values(id, state));
    }

    /** @param beforeState état avant la modification en JSON, {@code null} à la création */
    void journal(UUID id, UUID promoCodeId, UUID authorId, Instant changedAt, String beforeState, String afterState) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("id", id)
                .addValue("promoCodeId", promoCodeId)
                .addValue("authorId", authorId)
                .addValue("beforeState", beforeState, Types.VARCHAR)
                .addValue("afterState", afterState, Types.VARCHAR);
        time(parameters, "changedAt", changedAt);
        jdbc.update(JOURNAL, parameters);
    }

    private static MapSqlParameterSource values(UUID id, PromoCode.State state) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("id", id)
                .addValue("description", state.description(), Types.VARCHAR)
                .addValue("amount", state.discountAmountXof(), Types.BIGINT)
                .addValue("percent", state.discountPercent(), Types.INTEGER)
                .addValue("maxTotalUses", state.maxTotalUses(), Types.INTEGER)
                .addValue("maxUsesPerPassenger", state.maxUsesPerPassenger(), Types.INTEGER)
                .addValue("active", state.active());
        time(parameters, "validFrom", state.validFrom());
        time(parameters, "validUntil", state.validUntil());
        return parameters;
    }

    private static void time(MapSqlParameterSource parameters, String name, Instant value) {
        parameters.addValue(
                name, value == null ? null : value.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE);
    }

    private List<Row> query(String sql, MapSqlParameterSource parameters) {
        return jdbc.query(sql, parameters, (rs, row) -> row(rs));
    }

    private static Row row(ResultSet rs) throws SQLException {
        PromoCode promoCode = new PromoCode(
                rs.getObject("id", UUID.class),
                rs.getString("code"),
                rs.getString("description"),
                rs.getString("discount_type"),
                rs.getObject("discount_amount_xof", Long.class),
                rs.getObject("discount_percent", Integer.class),
                instant(rs, "valid_from"),
                instant(rs, "valid_until"),
                rs.getObject("max_total_uses", Integer.class),
                rs.getObject("max_uses_per_passenger", Integer.class),
                rs.getInt("usage_count"),
                rs.getBoolean("active"),
                new FareRecord.Author(rs.getObject("created_by_user_id", UUID.class), "ADMIN", null),
                instant(rs, "created_at"));
        return new Row(promoCode, instant(rs, "first_used_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
