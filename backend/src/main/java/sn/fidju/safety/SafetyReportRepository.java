package sn.fidju.safety;

import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Table {@code ride_reports} (V49) : écriture d'un signalement. Un signalement est écrit une fois ; seul l'effacement
 * d'un compte passager ({@link SafetyPassengerDataEraser}) détache ensuite son auteur ({@code fidju_app} n'a le droit
 * {@code UPDATE} que sur cette colonne, {@code afterMigrate.sql}). Aucun journal : la description est un texte libre sur
 * une personne.
 */
@Repository
class SafetyReportRepository {

    private static final String INSERT = "INSERT INTO fidju.ride_reports"
            + " (id, ride_id, reporter_user_id, reporter_role, description, created_at)"
            + " VALUES (:id, :rideId, :reporterUserId, :reporterRole, :description, :createdAt)";

    private final NamedParameterJdbcTemplate jdbc;

    SafetyReportRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Écrit le signalement. */
    void insert(UUID id, UUID rideId, UUID reporterUserId, String reporterRole, String description, Instant createdAt) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("id", id)
                .addValue("rideId", rideId)
                .addValue("reporterUserId", reporterUserId)
                .addValue("reporterRole", reporterRole)
                .addValue("description", description, Types.VARCHAR)
                .addValue(
                        "createdAt",
                        OffsetDateTime.ofInstant(createdAt, ZoneOffset.UTC),
                        Types.TIMESTAMP_WITH_TIMEZONE);
        jdbc.update(INSERT, parameters);
    }
}
