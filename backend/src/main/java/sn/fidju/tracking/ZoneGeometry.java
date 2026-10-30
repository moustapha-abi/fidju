package sn.fidju.tracking;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import sn.fidju.shared.GeoPoint;

/**
 * Contrôle d'un polygone reçu (schéma {@code GeoJsonPolygon} du contrat, RFC 7946) avant son passage à PostGIS, en deux
 * temps :
 *
 * <ol>
 *   <li><strong>forme</strong> ({@code 400 VALIDATION_ERROR}, champ en cause) : objet présent, {@code type} égal à
 *       {@code Polygon}, {@code coordinates} tableau d'au moins un anneau, chaque anneau d'au moins 4 positions, chaque
 *       position de exactement 2 nombres JSON ({@code [lng, lat]}) ;
 *   <li><strong>géométrie</strong> ({@code 422 ZONE_GEOMETRY_INVALID}) : longitude de -180 à 180, latitude de -90 à 90,
 *       chaque anneau fermé (première position égale à la dernière).
 * </ol>
 *
 * <p>La validité au sens de PostGIS (auto-intersection, anneau dégénéré, trou hors de l'enveloppe…) est vérifiée ensuite
 * par la base ({@code ST_IsValid}), avant l'écriture. Aucun message ne recopie une coordonnée reçue.
 *
 * <p>Le résultat est un GeoJSON reconstruit à partir des seuls nombres contrôlés : aucun autre membre de l'objet reçu
 * ({@code crs}, {@code bbox}, propriétés inconnues) n'atteint la base.
 */
final class ZoneGeometry {

    static final String FIELD = "geometry";
    static final String POLYGON = "Polygon";
    static final int MIN_RING_POSITIONS = 4;

    private ZoneGeometry() {}

    /**
     * GeoJSON normalisé du polygone ({@code {"type":"Polygon","coordinates":[...]}}).
     *
     * @throws ZoneException {@code VALIDATION_ERROR} ou {@code ZONE_GEOMETRY_INVALID}, voir la description de la classe
     */
    static String toGeoJson(JsonNode geometry) {
        JsonNode rings = checkShape(geometry);
        ObjectNode polygon = JsonNodeFactory.instance.objectNode();
        polygon.put("type", POLYGON);
        ArrayNode coordinates = polygon.putArray("coordinates");
        for (int r = 0; r < rings.size(); r++) {
            JsonNode ring = rings.get(r);
            ArrayNode positions = coordinates.addArray();
            for (int p = 0; p < ring.size(); p++) {
                double lng = ring.get(p).get(0).doubleValue();
                double lat = ring.get(p).get(1).doubleValue();
                if (!GeoPoint.isLongitude(lng) || !GeoPoint.isLatitude(lat)) {
                    throw ZoneException.geometryInvalid(
                            position(r, p),
                            "Coordonnée hors bornes : longitude de -180 à 180 et latitude de -90 à 90, dans l'ordre"
                                    + " [lng, lat].");
                }
                positions.addArray().add(lng).add(lat);
            }
            if (!samePosition(ring.get(0), ring.get(ring.size() - 1))) {
                throw ZoneException.geometryInvalid(
                        ring(r), "Anneau non fermé : la première et la dernière position doivent être identiques.");
            }
        }
        return polygon.toString();
    }

    /** Forme du schéma {@code GeoJsonPolygon} ; renvoie le tableau des anneaux. */
    private static JsonNode checkShape(JsonNode geometry) {
        if (geometry == null || geometry.isNull() || geometry.isMissingNode()) {
            throw ZoneException.invalid(FIELD, "Le champ geometry est obligatoire.");
        }
        if (!geometry.isObject()) {
            throw ZoneException.invalid(FIELD, "Le champ geometry doit être un polygone GeoJSON.");
        }
        JsonNode type = geometry.get("type");
        if (type == null || !type.isTextual() || !POLYGON.equals(type.textValue())) {
            throw ZoneException.invalid(FIELD + ".type", "Le champ geometry.type doit valoir Polygon.");
        }
        JsonNode rings = geometry.get("coordinates");
        if (rings == null || !rings.isArray() || rings.isEmpty()) {
            throw ZoneException.invalid(
                    FIELD + ".coordinates", "Le champ geometry.coordinates doit contenir au moins un anneau.");
        }
        for (int r = 0; r < rings.size(); r++) {
            JsonNode ring = rings.get(r);
            if (!ring.isArray() || ring.size() < MIN_RING_POSITIONS) {
                throw ZoneException.invalid(
                        ring(r), "Chaque anneau doit compter au moins " + MIN_RING_POSITIONS + " positions.");
            }
            for (int p = 0; p < ring.size(); p++) {
                JsonNode position = ring.get(p);
                if (!position.isArray()
                        || position.size() != 2
                        || !position.get(0).isNumber()
                        || !position.get(1).isNumber()) {
                    throw ZoneException.invalid(
                            position(r, p), "Chaque position doit être un tableau de deux nombres [lng, lat].");
                }
            }
        }
        return rings;
    }

    private static boolean samePosition(JsonNode first, JsonNode last) {
        // Comparaison numérique : 0 et 0.0, ou -0.0 et 0.0, désignent la même position.
        return first.get(0).doubleValue() == last.get(0).doubleValue()
                && first.get(1).doubleValue() == last.get(1).doubleValue();
    }

    private static String ring(int r) {
        return FIELD + ".coordinates[" + r + "]";
    }

    private static String position(int r, int p) {
        return ring(r) + "[" + p + "]";
    }
}
