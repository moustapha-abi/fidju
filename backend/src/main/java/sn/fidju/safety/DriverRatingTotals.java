package sn.fidju.safety;

import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.driver.DriverRatingProvider;

/**
 * Implémentation de la SPI {@link DriverRatingProvider} du module Chauffeurs (ADR 0033, L1-SAF-02) : pour un chauffeur
 * et une fenêtre {@code [from, to[}, le nombre et la somme des notes que les passagers lui ont données, deux entiers. Le
 * module Chauffeurs applique le seuil, l'arrondi et la fenêtre ; ni moyenne, ni note individuelle, ni commentaire, ni
 * auteur ne sortent de ce module par ce chemin.
 *
 * <p>Seules comptent les notes données par un passager ({@code rater_role = 'PASSENGER'}), à l'instant enregistré par le
 * serveur ({@code created_at}). Index {@code ratings_driver_received_idx} (V42). Aucun journal.
 */
@Component
class DriverRatingTotals implements DriverRatingProvider {

    private static final String TOTALS = "SELECT count(*) AS n, COALESCE(sum(score), 0) AS s FROM fidju.ratings"
            + " WHERE target_user_id = :driverId AND rater_role = 'PASSENGER'"
            + " AND created_at >= :from AND created_at < :to";

    private final NamedParameterJdbcTemplate jdbc;

    DriverRatingTotals(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(readOnly = true)
    public RatingTotals totals(UUID driverId, Instant from, Instant to) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("driverId", driverId, Types.OTHER)
                .addValue("from", OffsetDateTime.ofInstant(from, ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("to", OffsetDateTime.ofInstant(to, ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE);
        return jdbc.queryForObject(
                TOTALS, parameters, (rs, row) -> new RatingTotals(rs.getLong("n"), rs.getLong("s")));
    }
}
