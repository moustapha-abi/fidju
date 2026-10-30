package sn.fidju.tracking;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import sn.fidju.shared.GeoPoint;

/**
 * Dépôt interne des zones (table {@code zones}, migration V6), en SQL direct : le polygone est lu et écrit par les
 * fonctions de PostGIS ({@code ST_GeomFromGeoJSON}, {@code ST_AsGeoJSON}, {@code ST_IsValid}, {@code ST_Covers}),
 * sans bibliothèque géométrique côté Java ni type spatial Hibernate.
 *
 * <p>Toutes les valeurs passent en paramètres liés, jamais concaténées au SQL. Aucun point ni polygone n'est journalisé.
 */
@Repository
class ZoneRepository {

    /** Polygone GeoJSON reçu (déjà normalisé par {@link ZoneGeometry}), en geometry WGS84. */
    private static final String GEOMETRY_PARAM = "ST_SetSRID(ST_GeomFromGeoJSON(?), 4326)";

    private static final String COLUMNS = "id, name, type, ST_AsGeoJSON(geometry) AS geometry_json, updated_at";

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final RowMapper<Zone> zoneMapper = this::zone;

    ZoneRepository(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /**
     * Vrai si PostGIS tient le polygone pour valide ({@code ST_IsValid}) : pas d'auto-intersection, anneau non
     * dégénéré, trous à l'intérieur de l'enveloppe et disjoints. Un GeoJSON que PostGIS refuse de lire est invalide.
     */
    boolean isValidPolygon(String geoJson) {
        try {
            Boolean valid = jdbc.queryForObject("SELECT ST_IsValid(" + GEOMETRY_PARAM + ")", Boolean.class, geoJson);
            return Boolean.TRUE.equals(valid);
        } catch (DataAccessException e) {
            // Erreur de lecture de PostGIS (anneau trop court après lecture, valeur refusée) : rien d'autre ne peut
            // échouer ici, le GeoJSON étant construit par le module à partir de nombres contrôlés. Le message de la
            // base, qui peut citer une coordonnée, n'est ni journalisé ni renvoyé.
            return false;
        }
    }

    void insert(UUID id, String name, ZoneType type, String geoJson, Instant now) {
        jdbc.update(
                "INSERT INTO zones (id, name, type, geometry, created_at, updated_at)"
                        + " VALUES (?, ?, ?, " + GEOMETRY_PARAM + "::geography, ?, ?)",
                id, name, type.name(), geoJson, utc(now), utc(now));
    }

    /**
     * Remplace le nom et le polygone ; le type ne change pas. La date de modification ne recule jamais sous la date de
     * création (horloge du serveur remise en arrière). Renvoie faux si la zone n'existe pas.
     */
    boolean update(UUID id, String name, String geoJson, Instant now) {
        return jdbc.update(
                        "UPDATE zones SET name = ?, geometry = " + GEOMETRY_PARAM + "::geography,"
                                + " updated_at = GREATEST(?, created_at) WHERE id = ?",
                        name, geoJson, utc(now), id)
                == 1;
    }

    /** Zone verrouillée jusqu'à la fin de la transaction ({@code SELECT ... FOR UPDATE}). */
    Optional<Zone> findByIdForUpdate(UUID id) {
        return jdbc.query("SELECT " + COLUMNS + " FROM zones WHERE id = ? FOR UPDATE", zoneMapper, id).stream()
                .findFirst();
    }

    Optional<Zone> findById(UUID id) {
        return jdbc.query("SELECT " + COLUMNS + " FROM zones WHERE id = ?", zoneMapper, id).stream().findFirst();
    }

    /** Nom de la zone, clé de tri de la liste, pour reprendre la pagination après un curseur. */
    Optional<String> findNameById(UUID id) {
        return jdbc.queryForList("SELECT name FROM zones WHERE id = ?", String.class, id).stream().findFirst();
    }

    /**
     * Au plus {@code limit} zones situées après la clé ({@code afterName}, {@code afterId}) dans l'ordre (nom,
     * identifiant), toutes ou d'un seul type. Clé {@code null} : depuis le début.
     */
    List<Zone> findPage(ZoneType type, String afterName, UUID afterId, int limit) {
        StringBuilder sql = new StringBuilder("SELECT ").append(COLUMNS).append(" FROM zones WHERE TRUE");
        List<Object> args = new ArrayList<>();
        if (type != null) {
            sql.append(" AND type = ?");
            args.add(type.name());
        }
        if (afterId != null) {
            sql.append(" AND (name, id) > (?, ?)");
            args.add(afterName);
            args.add(afterId);
        }
        sql.append(" ORDER BY name, id LIMIT ?");
        args.add(limit);
        return jdbc.query(sql.toString(), zoneMapper, args.toArray());
    }

    /** Nombre de zones {@code SERVICE} et appartenance du point à l'une d'elles (bord compris). */
    ServiceAreaCheck checkServiceArea(GeoPoint point) {
        return jdbc.queryForObject(
                "SELECT count(*) AS zones,"
                        + " coalesce(bool_or(ST_Covers(geometry, ST_SetSRID(ST_MakePoint(?, ?), 4326)::geography)),"
                        + " FALSE) AS covered"
                        + " FROM zones WHERE type = 'SERVICE'",
                (rs, row) -> new ServiceAreaCheck(rs.getLong("zones"), rs.getBoolean("covered")),
                point.lng(),
                point.lat());
    }

    record ServiceAreaCheck(long serviceZones, boolean covered) {}

    private Zone zone(ResultSet rs, int row) throws SQLException {
        try {
            return new Zone(
                    rs.getObject("id", UUID.class),
                    rs.getString("name"),
                    ZoneType.valueOf(rs.getString("type")),
                    json.readTree(rs.getString("geometry_json")),
                    rs.getObject("updated_at", OffsetDateTime.class).toInstant());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Polygone illisible restitué par PostGIS.");
        }
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
