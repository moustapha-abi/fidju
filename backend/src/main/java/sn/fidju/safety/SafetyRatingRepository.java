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
 * Table {@code ratings} (V42) : écriture d'une note. Une note est écrite une fois ; seul l'effacement d'un compte passager
 * ({@link SafetyPassengerDataEraser}) la détache ensuite du compte et efface son commentaire ({@code fidju_app} n'a le
 * droit {@code UPDATE} que sur ces colonnes, {@code afterMigrate.sql}). Aucun journal : ni note, ni commentaire.
 */
@Repository
class SafetyRatingRepository {

    /**
     * {@code ON CONFLICT ... DO NOTHING} : une seconde note du même auteur sur la même course n'écrit rien et ne fait pas
     * échouer la transaction (elle porte aussi la réponse d'idempotence mémorisée).
     */
    private static final String INSERT = "INSERT INTO fidju.ratings"
            + " (id, ride_id, rater_user_id, rater_role, target_user_id, score, comment, created_at)"
            + " VALUES (:id, :rideId, :raterUserId, :raterRole, :targetUserId, :score, :comment, :createdAt)"
            + " ON CONFLICT ON CONSTRAINT ratings_ride_rater_uk DO NOTHING";

    private final NamedParameterJdbcTemplate jdbc;

    SafetyRatingRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Écrit la note.
     *
     * @param targetUserId personne notée, {@code null} pour un client sans compte
     * @param comment commentaire, {@code null} s'il est absent
     * @return vrai si la note est écrite, faux si cet auteur a déjà noté cette course
     */
    boolean insert(
            UUID id,
            UUID rideId,
            UUID raterUserId,
            String raterRole,
            UUID targetUserId,
            int score,
            String comment,
            Instant createdAt) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("id", id)
                .addValue("rideId", rideId)
                .addValue("raterUserId", raterUserId)
                .addValue("raterRole", raterRole)
                .addValue("targetUserId", targetUserId, Types.OTHER)
                .addValue("score", score)
                .addValue("comment", comment, Types.VARCHAR)
                .addValue(
                        "createdAt",
                        OffsetDateTime.ofInstant(createdAt, ZoneOffset.UTC),
                        Types.TIMESTAMP_WITH_TIMEZONE);
        return jdbc.update(INSERT, parameters) == 1;
    }
}
