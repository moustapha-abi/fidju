package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.shared.GeoPoint;

/**
 * API publique {@link ServiceZones} et contraintes de la table {@code zones} (migration V6), sur une vraie base
 * PostgreSQL avec PostGIS (Testcontainers), sous le rôle d'exécution {@code fidju_app}.
 *
 * <p><strong>Données de test fictives</strong> : carrés arbitraires autour du point 0, 0 (golfe de Guinée) ; aucun
 * polygone ne décrit une zone réelle, et aucun ne décrit Ziguinchor.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class ServiceZonesIntegrationTests {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** Données de test fictives : carré arbitraire de 1 degré de côté. */
    private static final String TEST_SQUARE =
            "{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1,0],[1,1],[0,1],[0,0]]]}";

    /** Données de test fictives : autre carré arbitraire, disjoint du premier. */
    private static final String OTHER_TEST_SQUARE =
            "{\"type\":\"Polygon\",\"coordinates\":[[[2,2],[3,2],[3,3],[2,3],[2,2]]]}";

    /** Données de test fictives : carré arbitraire percé d'un trou carré en son centre. */
    private static final String TEST_SQUARE_WITH_HOLE = "{\"type\":\"Polygon\",\"coordinates\":["
            + "[[0,0],[1,0],[1,1],[0,1],[0,0]],"
            + "[[0.4,0.4],[0.6,0.4],[0.6,0.6],[0.4,0.6],[0.4,0.4]]]}";

    private static final GeoPoint INSIDE = new GeoPoint(0.5, 0.5);
    private static final GeoPoint OUTSIDE = new GeoPoint(1.5, 1.5);
    private static final GeoPoint INSIDE_OTHER = new GeoPoint(2.5, 2.5);

    @Autowired
    private ServiceZones serviceZones;

    @Autowired
    private ZoneService zones;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void emptyZonesAndAuthenticateAFleetManager() {
        jdbc.update("DELETE FROM fidju.zones");
        authenticateAs(UUID.randomUUID().toString());
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    // ---------------------------------------------------------------- auteur obligatoire (même règle que C79)

    @Test
    void writingWithoutAnAuthorIsRefusedAndWritesNothing() throws Exception {
        Zone zone = create("Zone de service de test", ZoneType.SERVICE, TEST_SQUARE);
        String before = state(zone.id());

        SecurityContextHolder.clearContext();
        assertThatThrownBy(() -> create("Autre zone de test", ZoneType.SERVICE, OTHER_TEST_SQUARE))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> zones.update(zone.id(), "Autre nom", JSON.readTree(OTHER_TEST_SQUARE)))
                .isInstanceOf(AccessDeniedException.class);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.zones", Long.class)).isEqualTo(1);
        assertThat(state(zone.id())).isEqualTo(before);
    }

    @Test
    void writingWithASubjectThatIsNotAnAccountIdentifierIsRefused(CapturedOutput output) throws Exception {
        authenticateAs("770000999");

        assertThatThrownBy(() -> create("Zone de service de test", ZoneType.SERVICE, TEST_SQUARE))
                .isInstanceOf(AccessDeniedException.class)
                .message()
                .doesNotContain("770000999");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.zones", Long.class)).isZero();
        assertThat(output.getAll()).doesNotContain("770000999");
    }

    // ---------------------------------------------------------------- appartenance à la zone de service

    @Test
    void withoutAnyServiceZoneEveryPointIsOutside(CapturedOutput output) {
        assertThat(serviceZones.isInServiceArea(INSIDE)).isFalse();
        assertThat(serviceZones.isInServiceArea(OUTSIDE)).isFalse();
        assertThat(output).contains("Aucune zone de service enregistrée");
    }

    @Test
    void pointInsideTheServiceZoneIsInAndPointOutsideIsOut() throws Exception {
        create("Zone de service de test", ZoneType.SERVICE, TEST_SQUARE);

        assertThat(serviceZones.isInServiceArea(INSIDE)).isTrue();
        assertThat(serviceZones.isInServiceArea(OUTSIDE)).isFalse();
        assertThat(serviceZones.isInServiceArea(new GeoPoint(0.5, -0.5))).isFalse();
    }

    @Test
    void pointOnTheEdgeIsIn() throws Exception {
        create("Zone de service de test", ZoneType.SERVICE, TEST_SQUARE);

        // Bord ouest, sur le méridien 0 : arête exacte aussi bien en géodésique qu'en plan.
        assertThat(serviceZones.isInServiceArea(new GeoPoint(0.5, 0))).isTrue();
    }

    @Test
    void forbiddenZoneDoesNotCountAsServiceArea() throws Exception {
        create("Zone interdite de test", ZoneType.FORBIDDEN, TEST_SQUARE);

        assertThat(serviceZones.isInServiceArea(INSIDE)).isFalse();
    }

    @Test
    void pointInAHoleIsOutside() throws Exception {
        create("Zone de service de test", ZoneType.SERVICE, TEST_SQUARE_WITH_HOLE);

        assertThat(serviceZones.isInServiceArea(INSIDE)).isFalse();
        assertThat(serviceZones.isInServiceArea(new GeoPoint(0.2, 0.2))).isTrue();
    }

    @Test
    void severalServiceZonesFormOneServiceArea() throws Exception {
        create("Zone de service de test 1", ZoneType.SERVICE, TEST_SQUARE);
        create("Zone de service de test 2", ZoneType.SERVICE, OTHER_TEST_SQUARE);

        assertThat(serviceZones.isInServiceArea(INSIDE)).isTrue();
        assertThat(serviceZones.isInServiceArea(INSIDE_OTHER)).isTrue();
        assertThat(serviceZones.isInServiceArea(OUTSIDE)).isFalse();
    }

    @Test
    void updatedPolygonIsUsedAtOnce() throws Exception {
        Zone zone = create("Zone de service de test", ZoneType.SERVICE, TEST_SQUARE);

        zones.update(zone.id(), zone.name(), JSON.readTree(OTHER_TEST_SQUARE));

        assertThat(serviceZones.isInServiceArea(INSIDE)).isFalse();
        assertThat(serviceZones.isInServiceArea(INSIDE_OTHER)).isTrue();
    }

    @Test
    void thePointIsNeverLogged(CapturedOutput output) throws Exception {
        create("Zone de service de test", ZoneType.SERVICE, TEST_SQUARE);

        serviceZones.isInServiceArea(new GeoPoint(0.271828, 0.314159));
        serviceZones.isInServiceArea(new GeoPoint(1.271828, 1.314159));

        assertThat(output).doesNotContain("0.271828", "0.314159", "1.271828", "1.314159");
    }

    // ---------------------------------------------------------------- contraintes de la table (V6)

    @Test
    void tableRefusesAnInvalidPolygonEvenWithoutTheService() {
        assertThatThrownBy(() -> insert("SERVICE",
                        "{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1,1],[1,0],[0,1],[0,0]]]}"))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("zones_geometry_valid_ck");
    }

    @Test
    void tableRefusesAnUnknownTypeAndABlankName() {
        assertThatThrownBy(() -> insert("PRICING", TEST_SQUARE))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("zones_type_ck");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO fidju.zones (id, name, type, geometry, created_at, updated_at)"
                        + " VALUES ('0190d0a0-0000-7000-8000-00000000b002', '  ', 'SERVICE',"
                        + " ST_SetSRID(ST_GeomFromGeoJSON(?), 4326)::geography, now(), now())", TEST_SQUARE))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("zones_name_not_blank_ck");
    }

    @Test
    void columnOnlyAcceptsAPolygonInWgs84() {
        assertThatThrownBy(() -> jdbc.update("INSERT INTO fidju.zones (id, name, type, geometry, created_at, updated_at)"
                        + " VALUES ('0190d0a0-0000-7000-8000-00000000b003', 'Zone de test', 'SERVICE',"
                        + " ST_SetSRID(ST_MakePoint(0, 0), 4326)::geography, now(), now())"))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void migrationInsertsNoZone() {
        // Aucun polygone dans les migrations : la zone de service est tracée au back-office (issue #111). Le test vide
        // la table avant chaque cas ; il vérifie donc ici la migration elle-même, relue dans son texte.
        assertThat(migrationText()).doesNotContainIgnoringCase("INSERT INTO");
    }

    // ---------------------------------------------------------------- outils

    private Zone create(String name, ZoneType type, String geometry) throws Exception {
        return zones.create(name, type, JSON.readTree(geometry));
    }

    private static void authenticateAs(String subject) {
        Jwt jwt = Jwt.withTokenValue("jeton-de-test").header("alg", "none").subject(subject).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    private String state(UUID id) {
        return jdbc.queryForObject(
                "SELECT name || '|' || ST_AsText(geometry) || '|' || updated_at FROM fidju.zones WHERE id = ?",
                String.class, id);
    }

    private void insert(String type, String geometry) {
        jdbc.update("INSERT INTO fidju.zones (id, name, type, geometry, created_at, updated_at)"
                        + " VALUES ('0190d0a0-0000-7000-8000-00000000b001', 'Zone de test', ?,"
                        + " ST_SetSRID(ST_GeomFromGeoJSON(?), 4326)::geography, now(), now())",
                type, geometry);
    }

    private static String migrationText() {
        try (var in = ServiceZonesIntegrationTests.class.getResourceAsStream("/db/migration/V6__zones.sql")) {
            assertThat(in).as("migration V6").isNotNull();
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
