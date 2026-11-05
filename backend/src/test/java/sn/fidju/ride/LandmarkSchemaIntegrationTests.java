package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;

/**
 * Migration V20 : table {@code landmarks} et son contenu, comparé ligne à ligne à
 * {@code docs/cartographie/reperes-initiaux.csv} (liste validée par le product owner titulaire le 23 octobre 2026,
 * issue #61), et droits du rôle d'exécution {@code fidju_app}, réduits à la lecture par {@code afterMigrate.sql}.
 *
 * <p>Aucun test ne modifie la table : les tentatives d'écriture sous {@code fidju_app} sont toutes refusées.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class LandmarkSchemaIntegrationTests {

    private static final String PERMISSION_DENIED = "permission denied";

    /** Les tests tournent depuis backend/ (répertoire de travail de Maven Surefire), comme {@link TestDatabase}. */
    private static final Path CSV = Path.of("..", "docs", "cartographie", "reperes-initiaux.csv");

    @Autowired
    private JdbcTemplate jdbc;

    /** Ligne du CSV : nom, quartier, categorie, lat, lon, source, id_osm, a_valider. */
    record CsvLandmark(
            String name, String neighborhood, String category, double lat, double lon, String source, String osmId) {}

    // ---------------------------------------------------------------- contenu

    @Test
    void theTableHoldsExactlyTheSixtyLandmarksOfTheValidatedList() throws IOException {
        List<CsvLandmark> csv = readCsv();
        assertThat(csv).hasSize(60);

        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, name, neighborhood, category, ST_Y(point::geometry) AS lat, ST_X(point::geometry) AS lon,"
                        + " source, osm_id, ST_SRID(point::geometry) AS srid, GeometryType(point::geometry) AS kind,"
                        + " created_at FROM fidju.landmarks");
        assertThat(rows).hasSize(60);

        Map<String, Map<String, Object>> byName =
                rows.stream().collect(Collectors.toMap(row -> (String) row.get("name"), Function.identity()));
        assertThat(byName.keySet()).containsExactlyInAnyOrderElementsOf(csv.stream().map(CsvLandmark::name).toList());

        for (CsvLandmark expected : csv) {
            Map<String, Object> row = byName.get(expected.name());
            assertThat(row.get("neighborhood")).as(expected.name()).isEqualTo(expected.neighborhood());
            assertThat(row.get("category")).as(expected.name()).isEqualTo(expected.category());
            // Ordre des coordonnées : la latitude du CSV est l'ordonnée (ST_Y), la longitude l'abscisse (ST_X).
            assertThat(((Number) row.get("lat")).doubleValue()).as(expected.name()).isEqualTo(expected.lat());
            assertThat(((Number) row.get("lon")).doubleValue()).as(expected.name()).isEqualTo(expected.lon());
            assertThat(row.get("source")).as(expected.name()).isEqualTo(expected.source());
            assertThat(row.get("osm_id")).as(expected.name()).isEqualTo(expected.osmId());
            assertThat(((Number) row.get("srid")).intValue()).isEqualTo(4326);
            assertThat(row.get("kind")).isEqualTo("POINT");
            assertThat(row.get("created_at")).isNotNull();
            assertThat(((UUID) row.get("id")).version()).as(expected.name()).isEqualTo(7);
        }
    }

    /** Identifiants fixés par la migration, croissants dans l'ordre du CSV (UUID v7 triables). */
    @Test
    void identifiersAreFixedAndFollowTheOrderOfTheList() throws IOException {
        List<String> csvNames = readCsv().stream().map(CsvLandmark::name).toList();
        List<String> namesById = jdbc.queryForList("SELECT name FROM fidju.landmarks ORDER BY id", String.class);
        assertThat(namesById).containsExactlyElementsOf(csvNames);
        assertThat(jdbc.queryForObject(
                        "SELECT name FROM fidju.landmarks WHERE id = '01a1aa0a-d8c0-7828-ab21-e1dc89ba3289'",
                        String.class))
                .isEqualTo("Gare routière de Ziguinchor");
    }

    /** Tri par nom selon la collation française de la colonne, quelle que soit la collation par défaut de la base. */
    @Test
    void namesAreSortedWithTheFrenchCollationOfTheColumn() {
        assertThat(jdbc.queryForObject(
                        "SELECT c.collname FROM pg_attribute a JOIN pg_collation c ON c.oid = a.attcollation"
                                + " WHERE a.attrelid = 'fidju.landmarks'::regclass AND a.attname = 'name'",
                        String.class))
                .isEqualTo("fr-x-icu");
        assertThat(jdbc.queryForList("SELECT name FROM fidju.landmarks ORDER BY name, id", String.class))
                .containsExactlyElementsOf(LandmarkApiIntegrationTests.NAMES_IN_ORDER);
    }

    // ---------------------------------------------------------------- droits de fidju_app

    @Test
    void theAppRoleCanOnlyReadLandmarks() {
        assertThat(jdbc.queryForObject("SELECT current_user", String.class)).isEqualTo("fidju_app");
        assertReadOnlyPrivileges();

        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO fidju.landmarks (id, name, category, point, source, created_at) VALUES (?,"
                                + " 'Repère de test', 'transport', ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                                + " 'terrain', now())",
                        UUID.randomUUID()))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining(PERMISSION_DENIED);
        assertThatThrownBy(() -> jdbc.update("UPDATE fidju.landmarks SET name = 'Autre nom'"))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining(PERMISSION_DENIED);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM fidju.landmarks"))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining(PERMISSION_DENIED);
        assertThatThrownBy(() -> jdbc.execute("TRUNCATE fidju.landmarks"))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining(PERMISSION_DENIED);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.landmarks", Long.class)).isEqualTo(60);
    }

    /** Le déploiement rejoue roles-coeur.sh, qui redonne l'écriture ; le démarrage du cœur la retire de nouveau. */
    @Test
    void writePrivilegesAreRemovedAgainAfterEachDeployment() {
        TestDatabase.replayRolesScript();
        assertThat(jdbc.queryForObject("SELECT has_table_privilege('fidju.landmarks', 'INSERT')", Boolean.class))
                .isTrue();

        Flyway.configure()
                .dataSource(TestDatabase.container().getJdbcUrl(), TestDatabase.MIGRATION_USER,
                        TestDatabase.MIGRATION_PASSWORD)
                .schemas("fidju")
                .defaultSchema("fidju")
                .createSchemas(false)
                .locations("classpath:db/migration")
                .load()
                .migrate();

        assertReadOnlyPrivileges();
    }

    // ---------------------------------------------------------------- outils

    private void assertReadOnlyPrivileges() {
        assertThat(jdbc.queryForObject("SELECT has_table_privilege('fidju.landmarks', 'SELECT')", Boolean.class))
                .isTrue();
        for (String revoked : new String[] {"INSERT", "UPDATE", "DELETE", "TRUNCATE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.landmarks', ?)", Boolean.class, revoked))
                    .as(revoked)
                    .isFalse();
        }
    }

    /** Lecture du CSV : aucun champ ne contient de virgule ni de guillemet (vérifié par le nombre de colonnes). */
    private static List<CsvLandmark> readCsv() throws IOException {
        List<String> lines = Files.readAllLines(CSV.toAbsolutePath().normalize(), StandardCharsets.UTF_8);
        assertThat(lines.get(0)).isEqualTo("nom,quartier,categorie,lat,lon,source,id_osm,a_valider");
        return lines.stream()
                .skip(1)
                .filter(line -> !line.isBlank())
                .map(line -> {
                    String[] cells = line.split(",", -1);
                    assertThat(cells).as(line).hasSize(8);
                    return new CsvLandmark(
                            cells[0],
                            cells[1].isEmpty() ? null : cells[1],
                            cells[2],
                            Double.parseDouble(cells[3]),
                            Double.parseDouble(cells[4]),
                            cells[5],
                            cells[6].isEmpty() ? null : cells[6]);
                })
                .toList();
    }
}
