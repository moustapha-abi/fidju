package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Contrôle de forme et de géométrie d'un polygone reçu, sans base. Toutes les coordonnées sont des données de test
 * fictives (carrés arbitraires autour du point 0, 0, dans le golfe de Guinée) : aucune ne décrit une zone réelle.
 */
class ZoneGeometryTests {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** Données de test fictives : carré arbitraire de 1 degré de côté. */
    static final String TEST_SQUARE = "{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1,0],[1,1],[0,1],[0,0]]]}";

    @Test
    void closedSquareIsAcceptedAndNormalized() throws Exception {
        String geoJson = ZoneGeometry.toGeoJson(node(TEST_SQUARE));

        JsonNode result = JSON.readTree(geoJson);
        assertThat(result.get("type").asText()).isEqualTo("Polygon");
        assertThat(result.get("coordinates")).hasSize(1);
        assertThat(result.get("coordinates").get(0)).hasSize(5);
        assertThat(result.get("coordinates").get(0).get(2).get(0).doubleValue()).isEqualTo(1.0);
        assertThat(result.get("coordinates").get(0).get(2).get(1).doubleValue()).isEqualTo(1.0);
    }

    @Test
    void polygonWithAHoleIsAccepted() throws Exception {
        String withHole = "{\"type\":\"Polygon\",\"coordinates\":["
                + "[[0,0],[1,0],[1,1],[0,1],[0,0]],"
                + "[[0.4,0.4],[0.6,0.4],[0.6,0.6],[0.4,0.6],[0.4,0.4]]]}";

        JsonNode result = JSON.readTree(ZoneGeometry.toGeoJson(node(withHole)));
        assertThat(result.get("coordinates")).hasSize(2);
    }

    @Test
    void otherMembersOfTheObjectAreDropped() throws Exception {
        String withExtras = "{\"type\":\"Polygon\",\"bbox\":[0,0,1,1],\"crs\":{\"type\":\"name\"},"
                + "\"coordinates\":[[[0,0],[1,0],[1,1],[0,1],[0,0]]],\"extra\":true}";

        JsonNode result = JSON.readTree(ZoneGeometry.toGeoJson(node(withExtras)));
        assertThat(result.fieldNames()).toIterable().containsExactly("type", "coordinates");
    }

    @Test
    void ringClosedWithAnIntegerAndADecimalOfTheSameValueIsClosed() throws Exception {
        String mixed = "{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1,0],[1,1],[0,1],[0.0,-0.0]]]}";

        assertThat(ZoneGeometry.toGeoJson(node(mixed))).contains("Polygon");
    }

    // ---------------------------------------------------------------- forme : 400 VALIDATION_ERROR

    @Test
    void missingGeometryIsAValidationError() {
        expectValidationError(null, "geometry");
        expectValidationError(JSON.nullNode(), "geometry");
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
        // Objet attendu.
        "[]|geometry",
        "\"Polygon\"|geometry",
        // type absent ou autre que Polygon.
        "{\"coordinates\":[[[0,0],[1,0],[1,1],[0,0]]]}|geometry.type",
        "{\"type\":\"MultiPolygon\",\"coordinates\":[[[0,0],[1,0],[1,1],[0,0]]]}|geometry.type",
        "{\"type\":\"polygon\",\"coordinates\":[[[0,0],[1,0],[1,1],[0,0]]]}|geometry.type",
        // coordinates absent, vide ou pas un tableau.
        "{\"type\":\"Polygon\"}|geometry.coordinates",
        "{\"type\":\"Polygon\",\"coordinates\":[]}|geometry.coordinates",
        "{\"type\":\"Polygon\",\"coordinates\":{}}|geometry.coordinates",
        // Anneau de moins de 4 positions.
        "{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1,0],[0,0]]]}|geometry.coordinates[0]",
        "{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1,0],[1,1],[0,0]],[[0,0],[0,0]]]}|geometry.coordinates[1]",
        "{\"type\":\"Polygon\",\"coordinates\":[7]}|geometry.coordinates[0]",
        // Position qui n'est pas un tableau de deux nombres.
        "{\"type\":\"Polygon\",\"coordinates\":[[[0,0,5],[1,0],[1,1],[0,0]]]}|geometry.coordinates[0][0]",
        "{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1],[1,1],[0,0]]]}|geometry.coordinates[0][1]",
        "{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1,0],[\"1\",1],[0,0]]]}|geometry.coordinates[0][2]",
        "{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1,0],[1,null],[0,0]]]}|geometry.coordinates[0][2]",
        "{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1,0],[1,true],[0,0]]]}|geometry.coordinates[0][2]",
        "{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1,0],[1,1],{}]]}|geometry.coordinates[0][3]"
    })
    void shapeErrorsAreValidationErrorsOnTheField(String geometry, String field) throws Exception {
        expectValidationError(node(geometry), field);
    }

    @Test
    void shapeIsCheckedOnEveryRingBeforeTheCoordinates() throws Exception {
        // Le premier anneau n'est pas fermé (422), mais le second a une position mal formée (400) : 400 l'emporte.
        String geometry = "{\"type\":\"Polygon\",\"coordinates\":["
                + "[[0,0],[1,0],[1,1],[0,1]],"
                + "[[0,0],[1,0],[1,1],[\"x\",0]]]}";

        expectValidationError(node(geometry), "geometry.coordinates[1][3]");
    }

    // ---------------------------------------------------------------- géométrie : 422 ZONE_GEOMETRY_INVALID

    @Test
    void ringNotClosedIsAGeometryError() throws Exception {
        expectGeometryError(
                node("{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1,0],[1,1],[0,1]]]}"), "geometry.coordinates[0]");
        expectGeometryError(
                node("{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1,0],[1,1],[0,1],[0,0]],"
                        + "[[0.4,0.4],[0.6,0.4],[0.6,0.6],[0.4,0.6]]]}"),
                "geometry.coordinates[1]");
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
        "[[[0,0],[180.5,0],[1,1],[0,0]]]|geometry.coordinates[0][1]",
        "[[[0,0],[-181,0],[1,1],[0,0]]]|geometry.coordinates[0][1]",
        "[[[0,0],[1,0],[1,90.01],[0,0]]]|geometry.coordinates[0][2]",
        "[[[0,0],[1,0],[1,-91],[0,0]]]|geometry.coordinates[0][2]",
        // Latitude et longitude inversées pour un point du Sénégal (ordre GeoJSON [lng, lat]) : latitude hors bornes.
        "[[[12,-160],[13,-160],[13,-161],[12,-160]]]|geometry.coordinates[0][0]",
        "[[[0,0],[1e400,0],[1,1],[0,0]]]|geometry.coordinates[0][1]"
    })
    void coordinatesOutOfBoundsAreGeometryErrors(String coordinates, String field) throws Exception {
        expectGeometryError(node("{\"type\":\"Polygon\",\"coordinates\":" + coordinates + "}"), field);
    }

    @Test
    void boundsAreInclusive() throws Exception {
        String edges = "{\"type\":\"Polygon\",\"coordinates\":[[[-180,-90],[180,-90],[180,90],[-180,-90]]]}";

        assertThat(ZoneGeometry.toGeoJson(node(edges))).contains("Polygon");
    }

    @Test
    void messagesNeverQuoteACoordinate() throws Exception {
        assertThatThrownBy(() -> ZoneGeometry.toGeoJson(
                        node("{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[123.456789,0],[1,99.87654],[0,0]]]}")))
                .isInstanceOf(ZoneException.class)
                .message()
                .doesNotContain("123.456789", "99.87654");
    }

    // ---------------------------------------------------------------- outils

    private static JsonNode node(String json) throws Exception {
        return JSON.readTree(json);
    }

    private static void expectValidationError(JsonNode geometry, String field) {
        assertThatThrownBy(() -> ZoneGeometry.toGeoJson(geometry))
                .isInstanceOfSatisfying(ZoneException.class, e -> {
                    assertThat(e.code()).isEqualTo(ZoneErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo(field);
                });
    }

    private static void expectGeometryError(JsonNode geometry, String field) {
        assertThatThrownBy(() -> ZoneGeometry.toGeoJson(geometry))
                .isInstanceOfSatisfying(ZoneException.class, e -> {
                    assertThat(e.code()).isEqualTo(ZoneErrorCode.ZONE_GEOMETRY_INVALID);
                    assertThat(e.field()).isEqualTo(field);
                });
    }
}
