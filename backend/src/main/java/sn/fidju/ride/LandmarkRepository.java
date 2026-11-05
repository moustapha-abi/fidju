package sn.fidju.ride;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import sn.fidju.ride.RideViews.PointView;

/**
 * Dépôt interne des repères locaux (table {@code landmarks}, migration V20), en SQL direct et en lecture seule : le
 * contenu ne change que par migration, et {@code fidju_app} n'a que {@code SELECT} sur la table ({@code afterMigrate.sql}).
 * Le point est lu par {@code ST_Y} (latitude) et {@code ST_X} (longitude), sans type spatial côté Java.
 *
 * <p>Le tri par nom suit la collation de la colonne ({@code fr-x-icu}, ordre alphabétique français), la même pour
 * l'{@code ORDER BY} et pour la comparaison de la clé de pagination. Toutes les valeurs passent en paramètres liés.
 */
@Repository
class LandmarkRepository {

    private static final String COLUMNS = "id, name, neighborhood,"
            + " ST_Y(point::geometry) AS lat, ST_X(point::geometry) AS lng";

    private final JdbcTemplate jdbc;
    private final RowMapper<Landmark> mapper = LandmarkRepository::landmark;

    LandmarkRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Nom du repère, clé de tri de la liste, pour reprendre la pagination après un curseur. */
    Optional<String> findNameById(UUID id) {
        return jdbc.queryForList("SELECT name FROM landmarks WHERE id = ?", String.class, id).stream()
                .findFirst();
    }

    /**
     * Au plus {@code limit} repères situés après la clé ({@code afterName}, {@code afterId}) dans l'ordre (nom,
     * identifiant). Clé {@code null} : depuis le début.
     */
    List<Landmark> findPage(String afterName, UUID afterId, int limit) {
        if (afterId == null) {
            return jdbc.query("SELECT " + COLUMNS + " FROM landmarks ORDER BY name, id LIMIT ?", mapper, limit);
        }
        return jdbc.query(
                "SELECT " + COLUMNS + " FROM landmarks WHERE (name, id) > (?, ?) ORDER BY name, id LIMIT ?",
                mapper,
                afterName,
                afterId,
                limit);
    }

    private static Landmark landmark(ResultSet rs, int row) throws SQLException {
        return new Landmark(
                rs.getObject("id", UUID.class),
                rs.getString("name"),
                rs.getString("neighborhood"),
                new PointView(rs.getDouble("lat"), rs.getDouble("lng")));
    }
}
