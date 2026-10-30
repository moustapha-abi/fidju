package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Routes des zones (L1-TRK-03, partie 1) de bout en bout dans le cœur : jetons signés localement et contrôles réels de
 * la sécurité, contrôleur, service et vraie base PostgreSQL avec PostGIS (Testcontainers). Chaque test part d'une table
 * vide.
 *
 * <p><strong>Données de test fictives</strong> : carrés arbitraires autour du point 0, 0 (golfe de Guinée) ; aucun
 * polygone ne décrit une zone réelle, et aucun ne décrit Ziguinchor.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class ZoneApiIntegrationTests {

    private static final String ZONES = "/api/v1/zones";
    private static final String PROBLEMS = "https://fidju.sn/problems/";
    private static final String UUID_V7 = "[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[0-9a-f]{4}-[0-9a-f]{12}";
    private static final String UTC_INSTANT = "\\d{4}-\\d{2}-\\d{2}T[0-9:.]+Z";

    /** Données de test fictives : carré arbitraire de 1 degré de côté. */
    static final String TEST_SQUARE = "{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1,0],[1,1],[0,1],[0,0]]]}";

    /** Données de test fictives : autre carré arbitraire, décalé. */
    static final String OTHER_TEST_SQUARE =
            "{\"type\":\"Polygon\",\"coordinates\":[[[2,2],[3,2],[3,3],[2,3],[2,2]]]}";

    /** Données de test fictives : « nœud papillon », anneau fermé qui se recoupe. */
    static final String TEST_BOWTIE = "{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1,1],[1,0],[0,1],[0,0]]]}";

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");
    private static final Set<String> READERS =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN");
    private static final Set<String> WRITERS = Set.of("FLEET_MANAGER", "ADMIN");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void emptyZones() {
        jdbc.update("DELETE FROM fidju.zones");
    }

    // ---------------------------------------------------------------- rôles (x-roles du contrat)

    /** Une route du contrat, appelée avec un corps valide pour que seul le rôle décide du refus. */
    record Route(String operation, HttpMethod method, String path, String body, Set<String> allowed, int success) {

        MockHttpServletRequestBuilder toRequest() {
            MockHttpServletRequestBuilder builder = request(method, path);
            return body == null ? builder : builder.contentType(MediaType.APPLICATION_JSON).content(body);
        }

        @Override
        public String toString() {
            return operation;
        }
    }

    /** Zone existante pour les routes {@code /api/v1/zones/{zoneId}} : créée une fois, avant chaque appel. */
    private static final UUID EXISTING = UUID.fromString("0190d0a0-0000-7000-8000-00000000a001");

    static List<Route> routes() {
        String create = zoneJson("Zone de test", "SERVICE", TEST_SQUARE);
        String update = "{\"name\":\"Zone de test modifiée\",\"geometry\":" + OTHER_TEST_SQUARE + "}";
        return List.of(
                new Route("listZones", HttpMethod.GET, ZONES, null, READERS, 200),
                new Route("createZone", HttpMethod.POST, ZONES, create, WRITERS, 201),
                new Route("getZone", HttpMethod.GET, ZONES + "/" + EXISTING, null, READERS, 200),
                new Route("updateZone", HttpMethod.PUT, ZONES + "/" + EXISTING, update, WRITERS, 200));
    }

    static Stream<Arguments> routesAndRoles() {
        return routes().stream().flatMap(route -> ALL_ROLES.stream().sorted().map(role -> Arguments.of(route, role)));
    }

    @ParameterizedTest(name = "{0} sans jeton")
    @MethodSource("routes")
    void everyRouteRequiresAToken(Route route) throws Exception {
        insertExistingZone();
        mvc.perform(route.toRequest())
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        assertThat(zoneCount()).isEqualTo(1);
    }

    @ParameterizedTest(name = "{0} en {1}")
    @MethodSource("routesAndRoles")
    void everyRouteAcceptsExactlyTheRolesOfTheContract(Route route, String role) throws Exception {
        insertExistingZone();
        String before = existingZoneState();

        var response = mvc.perform(route.toRequest().header(HttpHeaders.AUTHORIZATION, bearer(role)))
                .andReturn()
                .getResponse();

        if (route.allowed().contains(role)) {
            assertThat(response.getStatus()).as("%s en %s", route, role).isEqualTo(route.success());
        } else {
            assertThat(response.getStatus()).as("%s en %s", route, role).isEqualTo(403);
            assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("FORBIDDEN");
            assertThat(zoneCount()).isEqualTo(1);
            assertThat(existingZoneState()).isEqualTo(before);
        }
    }

    /**
     * Les rôles sans droit d'écriture sont refusés dès le filtre de sécurité, avant toute lecture de la requête (même
     * principe que C57) : un corps illisible, un identifiant qui n'est pas un UUID ou un en-tête invalide reçoivent 403.
     */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"PASSENGER", "DRIVER", "OPERATOR", "SUPPORT", "TABLET"})
    void nonWritersAreRefusedBeforeTheRequestIsRead(String role) throws Exception {
        expectForbidden(as(role, post(ZONES).contentType(MediaType.APPLICATION_JSON).content("{")));
        expectForbidden(as(role, post(ZONES).contentType(MediaType.TEXT_PLAIN).content("zone")));
        expectForbidden(as(role, post(ZONES).contentType(MediaType.APPLICATION_JSON)
                .header("Idempotency-Key", "pas-un-uuid").content(zoneJson("Zone", "SERVICE", TEST_BOWTIE))));
        expectForbidden(as(role, put(ZONES + "/pas-un-uuid").contentType(MediaType.APPLICATION_JSON).content("{")));
        expectForbidden(as(role, put(ZONES + "/").contentType(MediaType.APPLICATION_JSON).content("{}")));
        expectForbidden(as(role, request(HttpMethod.DELETE, ZONES + "/" + EXISTING)));
        assertThat(zoneCount()).isZero();
    }

    /** {@code TABLET} n'a aucune route des zones : refus au filtre, même en lecture et avec des paramètres invalides. */
    @Test
    void tabletIsRefusedOnReadsBeforeTheRequestIsRead() throws Exception {
        expectForbidden(as("TABLET", get(ZONES).param("limit", "dix").param("type", "PRICING")));
        expectForbidden(as("TABLET", get(ZONES + "/pas-un-uuid")));
        expectForbidden(as("TABLET", get(ZONES + "/")));
    }

    /**
     * Règle R87 du tarif, reprise pour les zones : {@code HEAD} et {@code OPTIONS} ne sont pas des {@code GET}, ils
     * relèvent donc de la règle d'écriture du filtre. Comportement constaté : refusés en 403 pour tout rôle sans droit
     * d'écriture, y compris les rôles de lecture ; acceptés pour {@code FLEET_MANAGER} et {@code ADMIN} ({@code HEAD}
     * répond comme le {@code GET}, {@code OPTIONS} renvoie les méthodes admises).
     */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"PASSENGER", "DRIVER", "OPERATOR", "SUPPORT", "TABLET"})
    void headAndOptionsAreRefusedToRolesWithoutWriteAccess(String role) throws Exception {
        insertExistingZone();
        for (String path : List.of(ZONES, ZONES + "/" + EXISTING, ZONES + "/", ZONES + "/pas-un-uuid")) {
            expectForbidden(as(role, request(HttpMethod.HEAD, path)));
            expectForbidden(as(role, request(HttpMethod.OPTIONS, path)));
        }
        assertThat(zoneCount()).isEqualTo(1);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"FLEET_MANAGER", "ADMIN"})
    void headAndOptionsAreAnsweredForWriters(String role) throws Exception {
        insertExistingZone();
        String before = existingZoneState();

        as(role, request(HttpMethod.HEAD, ZONES)).andExpect(status().isOk());
        as(role, request(HttpMethod.HEAD, ZONES + "/" + EXISTING)).andExpect(status().isOk());
        as(role, request(HttpMethod.OPTIONS, ZONES))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ALLOW, containsString("POST")));
        as(role, request(HttpMethod.OPTIONS, ZONES + "/" + EXISTING))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ALLOW, containsString("PUT")));

        assertThat(zoneCount()).isEqualTo(1);
        assertThat(existingZoneState()).isEqualTo(before);
    }

    // ---------------------------------------------------------------- auteur obligatoire (même règle que C79)

    /**
     * Un {@code FLEET_MANAGER} ou un {@code ADMIN} dont le {@code sub} n'est pas un identifiant de compte (UUID) ne
     * crée ni ne modifie de zone : 403 au format habituel, rien d'écrit, {@code sub} absent de la réponse et des
     * journaux.
     */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"FLEET_MANAGER", "ADMIN"})
    void aSubjectThatIsNotAnAccountIdentifierCannotWrite(String role, CapturedOutput output) throws Exception {
        insertExistingZone();
        String before = existingZoneState();
        String token = TestTokens.token("fidju-backoffice", role).subject("770000999").bearer();

        String created = expectForbidden(mvc.perform(post(ZONES)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(zoneJson("Zone de test", "SERVICE", TEST_SQUARE))))
                .andExpect(jsonPath("$.status").value(403))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String updated = expectForbidden(mvc.perform(put(ZONES + "/" + EXISTING)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Autre nom\",\"geometry\":" + OTHER_TEST_SQUARE + "}")))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(created).doesNotContain("770000999");
        assertThat(updated).doesNotContain("770000999");
        assertThat(zoneCount()).isEqualTo(1);
        assertThat(existingZoneState()).isEqualTo(before);
        assertThat(output.getAll()).doesNotContain("770000999").doesNotContain("créée par").doesNotContain("modifiée par");
    }

    // ---------------------------------------------------------------- création

    @Test
    void fleetManagerCreatesAServiceZone(CapturedOutput output) throws Exception {
        String sub = UUID.randomUUID().toString();
        String created = mvc.perform(post(ZONES)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.token("fidju-backoffice", "FLEET_MANAGER").subject(sub).bearer())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(zoneJson("  Zone de test fictive  ", "SERVICE", TEST_SQUARE)))
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.id").value(matchesPattern(UUID_V7)))
                .andExpect(jsonPath("$.name").value("Zone de test fictive"))
                .andExpect(jsonPath("$.type").value("SERVICE"))
                .andExpect(jsonPath("$.geometry.type").value("Polygon"))
                .andExpect(jsonPath("$.geometry.coordinates", hasSize(1)))
                .andExpect(jsonPath("$.geometry.coordinates[0]", hasSize(5)))
                .andExpect(jsonPath("$.geometry.coordinates[0][2][0]").value(1))
                .andExpect(jsonPath("$.geometry.coordinates[0][2][1]").value(1))
                .andExpect(jsonPath("$.updatedAt").value(matchesPattern(UTC_INSTANT)))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String id = JsonPath.read(created, "$.id");

        assertThat(jdbc.queryForObject(
                        "SELECT GeometryType(geometry::geometry) || ':' || ST_SRID(geometry::geometry)"
                                + " FROM fidju.zones WHERE id = ?::uuid",
                        String.class, id))
                .isEqualTo("POLYGON:4326");
        // Journal applicatif : identifiant, type et sub ; ni le nom, ni une coordonnée.
        assertThat(output).contains("Zone " + id + " créée par le compte " + sub + ", type SERVICE.");
        assertThat(output).doesNotContain("Zone de test fictive");
    }

    @Test
    void administratorCreatesAForbiddenZoneWithAHole() throws Exception {
        String withHole = "{\"type\":\"Polygon\",\"coordinates\":["
                + "[[0,0],[1,0],[1,1],[0,1],[0,0]],"
                + "[[0.4,0.4],[0.6,0.4],[0.6,0.6],[0.4,0.6],[0.4,0.4]]]}";

        as("ADMIN", post(ZONES).contentType(MediaType.APPLICATION_JSON)
                        .content(zoneJson("Zone interdite de test", "FORBIDDEN", withHole)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.type").value("FORBIDDEN"))
                .andExpect(jsonPath("$.geometry.coordinates", hasSize(2)))
                .andExpect(jsonPath("$.geometry.coordinates[1][0][0]").value(0.4));
    }

    // ---------------------------------------------------------------- validation : 400 et 422

    @Test
    void missingOrInvalidFieldsAreValidationErrors() throws Exception {
        expectValidationError(create("{\"type\":\"SERVICE\",\"geometry\":" + TEST_SQUARE + "}"), "name");
        expectValidationError(create(zoneJson("   ", "SERVICE", TEST_SQUARE)), "name");
        expectValidationError(create(zoneJson("a".repeat(101), "SERVICE", TEST_SQUARE)), "name");
        expectValidationError(create(zoneJson("Zone\nde test", "SERVICE", TEST_SQUARE)), "name");
        expectValidationError(create("{\"name\":\"Zone\",\"geometry\":" + TEST_SQUARE + "}"), "type");
        expectValidationError(create(zoneJson("Zone", "PRICING", TEST_SQUARE)), "type");
        expectValidationError(create("{\"name\":\"Zone\",\"type\":\"SERVICE\"}"), "geometry");
        expectValidationError(create(zoneJson("Zone", "SERVICE", "null")), "geometry");
        expectValidationError(
                create(zoneJson("Zone", "SERVICE", "{\"type\":\"Point\",\"coordinates\":[0,0]}")), "geometry.type");
        expectValidationError(
                create(zoneJson("Zone", "SERVICE", "{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1,0],[0,0]]]}")),
                "geometry.coordinates[0]");
        expectValidationError(
                create(zoneJson("Zone", "SERVICE",
                        "{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1,0],[1,\"1\"],[0,0]]]}")),
                "geometry.coordinates[0][2]");
        assertThat(zoneCount()).isZero();
    }

    @Test
    void unreadableBodyOrWrongContentTypeIsAValidationErrorWithoutField() throws Exception {
        expectProblem(create("{"), 400, "VALIDATION_ERROR").andExpect(jsonPath("$.errors").doesNotExist());
        expectProblem(create("[]"), 400, "VALIDATION_ERROR");
        expectProblem(as("ADMIN", post(ZONES).contentType(MediaType.TEXT_PLAIN).content("zone")), 400,
                        "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors").doesNotExist());
        expectValidationError(
                as("ADMIN", post(ZONES).header("Idempotency-Key", "pas-un-uuid")
                        .contentType(MediaType.APPLICATION_JSON).content(zoneJson("Zone", "SERVICE", TEST_SQUARE))),
                "Idempotency-Key");
        assertThat(zoneCount()).isZero();
    }

    @Test
    void ringNotClosedIsRefusedWith422() throws Exception {
        expectProblem(
                        create(zoneJson("Zone", "SERVICE",
                                "{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1,0],[1,1],[0,1]]]}")),
                        422,
                        "ZONE_GEOMETRY_INVALID")
                .andExpect(jsonPath("$.type").value(PROBLEMS + "zone-geometry-invalid"))
                .andExpect(jsonPath("$.errors[0].field").value("geometry.coordinates[0]"));
        assertThat(zoneCount()).isZero();
    }

    @Test
    void coordinatesOutOfBoundsAreRefusedWith422() throws Exception {
        expectProblem(
                        create(zoneJson("Zone", "SERVICE",
                                "{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1,0],[1,91],[0,0]]]}")),
                        422,
                        "ZONE_GEOMETRY_INVALID")
                .andExpect(jsonPath("$.errors[0].field").value("geometry.coordinates[0][2]"));
        assertThat(zoneCount()).isZero();
    }

    @Test
    void selfIntersectingPolygonIsRefusedByPostgisWith422() throws Exception {
        expectProblem(create(zoneJson("Zone", "SERVICE", TEST_BOWTIE)), 422, "ZONE_GEOMETRY_INVALID")
                .andExpect(jsonPath("$.errors[0].field").value("geometry"))
                .andExpect(jsonPath("$.detail").value(containsString("auto-intersection")));
        assertThat(zoneCount()).isZero();
    }

    @Test
    void degenerateRingAndHoleOutsideTheShellAreRefusedWith422() throws Exception {
        // Anneau fermé de 4 positions, mais toutes alignées : surface nulle.
        expectProblem(
                create(zoneJson("Zone", "SERVICE",
                        "{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1,0],[2,0],[0,0]]]}")),
                422,
                "ZONE_GEOMETRY_INVALID");
        // Trou hors de l'enveloppe.
        expectProblem(
                create(zoneJson("Zone", "SERVICE", "{\"type\":\"Polygon\",\"coordinates\":["
                        + "[[0,0],[1,0],[1,1],[0,1],[0,0]],"
                        + "[[2,2],[3,2],[3,3],[2,3],[2,2]]]}")),
                422,
                "ZONE_GEOMETRY_INVALID");
        assertThat(zoneCount()).isZero();
    }

    @Test
    void errorResponsesNeverQuoteACoordinateOrTheName() throws Exception {
        String body = create(zoneJson("Nom de test 4242", "SERVICE",
                        "{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[0.987654,0],[0.987654,0.123456],[0,0.5]]]}"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(body).contains("ZONE_GEOMETRY_INVALID").doesNotContain("0.987654", "0.123456", "4242");
    }

    // ---------------------------------------------------------------- lecture et liste

    @Test
    void getReturnsTheZoneAndUnknownOrMalformedIdsAre404() throws Exception {
        String id = createZone("Zone de test", "SERVICE", TEST_SQUARE);

        as("PASSENGER", get(ZONES + "/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.name").value("Zone de test"))
                .andExpect(jsonPath("$.type").value("SERVICE"))
                .andExpect(jsonPath("$.geometry.type").value("Polygon"))
                .andExpect(jsonPath("$.updatedAt").value(matchesPattern(UTC_INSTANT)));

        expectProblem(as("OPERATOR", get(ZONES + "/" + UUID.randomUUID())), 404, "RESOURCE_NOT_FOUND")
                .andExpect(jsonPath("$.errors").doesNotExist());
        expectProblem(as("OPERATOR", get(ZONES + "/pas-un-uuid")), 404, "RESOURCE_NOT_FOUND");
    }

    @Test
    void listIsSortedByNameFilteredByTypeAndPaginated() throws Exception {
        String c = createZone("C zone de test", "SERVICE", TEST_SQUARE);
        String a = createZone("A zone de test", "FORBIDDEN", OTHER_TEST_SQUARE);
        String b = createZone("B zone de test", "SERVICE", OTHER_TEST_SQUARE);

        as("DRIVER", get(ZONES))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id").value(org.hamcrest.Matchers.contains(a, b, c)))
                .andExpect(content().string(containsString("\"nextCursor\":null")));

        String first = as("DRIVER", get(ZONES).param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id").value(org.hamcrest.Matchers.contains(a, b)))
                .andExpect(jsonPath("$.nextCursor").value(notNullValue()))
                .andReturn()
                .getResponse()
                .getContentAsString();
        as("DRIVER", get(ZONES).param("limit", "2").param("cursor", (String) JsonPath.read(first, "$.nextCursor")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id").value(org.hamcrest.Matchers.contains(c)))
                .andExpect(content().string(containsString("\"nextCursor\":null")));

        as("PASSENGER", get(ZONES).param("type", "SERVICE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id").value(org.hamcrest.Matchers.contains(b, c)));
        as("PASSENGER", get(ZONES).param("type", "FORBIDDEN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id").value(org.hamcrest.Matchers.contains(a)));
    }

    @Test
    void cursorStaysWithinTheContractLimitForTheLongestNameAndTheNextPageIsServed() throws Exception {
        // 100 caractères hors du plan de base (4 octets chacun en UTF-8) : le plus long nom accepté en octets, qui
        // donnait un curseur de 587 caractères avec l'ancien format. Les deux zones portent ce même nom : quelle que
        // soit la collation de la base, la première page se termine par une zone à ce nom, et le départage se fait
        // par l'identifiant.
        String longestName = "🚕".repeat(ZoneRules.NAME_MAX);
        String one = createZone(longestName, "SERVICE", TEST_SQUARE);
        String two = createZone(longestName, "FORBIDDEN", OTHER_TEST_SQUARE);

        String first = as("PASSENGER", get(ZONES).param("limit", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].name").value(longestName))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String firstId = JsonPath.read(first, "$.items[0].id");
        String cursor = JsonPath.read(first, "$.nextCursor");

        assertThat(cursor).isNotNull().hasSizeLessThanOrEqualTo(ZoneCursor.MAX_LENGTH);
        assertThat(new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8))
                .isEqualTo("z2:" + firstId)
                .doesNotContain("🚕");
        as("PASSENGER", get(ZONES).param("limit", "1").param("cursor", cursor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id")
                        .value(org.hamcrest.Matchers.contains(firstId.equals(one) ? two : one)))
                .andExpect(content().string(containsString("\"nextCursor\":null")));
    }

    @Test
    void cursorOfAnUnknownOrDeletedZoneIsRefused() throws Exception {
        createZone("A zone de test", "SERVICE", TEST_SQUARE);
        createZone("B zone de test", "SERVICE", OTHER_TEST_SQUARE);
        String first = as("DRIVER", get(ZONES).param("limit", "1"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String cursor = JsonPath.read(first, "$.nextCursor");
        jdbc.update("DELETE FROM fidju.zones WHERE id = ?::uuid", (String) JsonPath.read(first, "$.items[0].id"));

        expectValidationError(as("DRIVER", get(ZONES).param("cursor", cursor)), "cursor");
        expectValidationError(as("DRIVER", get(ZONES).param("cursor", ZoneCursor.of(UUID.randomUUID()))), "cursor");
    }

    @Test
    void cursorOfThePreviousFormatIsRefused() throws Exception {
        String id = createZone("A zone de test", "SERVICE", TEST_SQUARE);
        String previous = Base64.getUrlEncoder().withoutPadding().encodeToString(
                ("z1:" + id + ":A zone de test").getBytes(StandardCharsets.UTF_8));

        expectValidationError(as("DRIVER", get(ZONES).param("cursor", previous)), "cursor");
    }

    @Test
    void invalidListParametersAreValidationErrors() throws Exception {
        expectValidationError(as("SUPPORT", get(ZONES).param("limit", "0")), "limit");
        expectValidationError(as("SUPPORT", get(ZONES).param("limit", "101")), "limit");
        expectValidationError(as("SUPPORT", get(ZONES).param("limit", "dix")), "limit");
        expectValidationError(as("SUPPORT", get(ZONES).param("type", "PRICING")), "type");
        expectValidationError(as("SUPPORT", get(ZONES).param("cursor", "pas un curseur !")), "cursor");
    }

    // ---------------------------------------------------------------- modification

    @Test
    void updateReplacesNameAndPolygonButNeverTheType(CapturedOutput output) throws Exception {
        String id = createZone("Zone de test", "SERVICE", TEST_SQUARE);
        Instant createdAt = updatedAt(id);
        String sub = UUID.randomUUID().toString();

        mvc.perform(put(ZONES + "/" + id)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.token("fidju-backoffice", "ADMIN").subject(sub).bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Zone de test renommée\",\"type\":\"FORBIDDEN\",\"geometry\":"
                                + OTHER_TEST_SQUARE + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.name").value("Zone de test renommée"))
                .andExpect(jsonPath("$.type").value("SERVICE"))
                .andExpect(jsonPath("$.geometry.coordinates[0][0][0]").value(2))
                .andExpect(jsonPath("$.updatedAt").value(matchesPattern(UTC_INSTANT)));

        assertThat(updatedAt(id)).isAfterOrEqualTo(createdAt);
        assertThat(jdbc.queryForObject("SELECT type FROM fidju.zones WHERE id = ?::uuid", String.class, id))
                .isEqualTo("SERVICE");
        assertThat(output).contains("Zone " + id + " (SERVICE) modifiée par le compte " + sub + " : [name, geometry].");
        assertThat(output).doesNotContain("Zone de test renommée");
    }

    @Test
    void invalidUpdateLeavesTheZoneUnchanged() throws Exception {
        String id = createZone("Zone de test", "SERVICE", TEST_SQUARE);
        String before = zoneState(id);

        expectProblem(update(id, "{\"name\":\"Autre\",\"geometry\":" + TEST_BOWTIE + "}"), 422,
                "ZONE_GEOMETRY_INVALID");
        expectValidationError(update(id, "{\"geometry\":" + OTHER_TEST_SQUARE + "}"), "name");
        expectValidationError(update(id, "{\"name\":\"Autre\"}"), "geometry");

        assertThat(zoneState(id)).isEqualTo(before);
    }

    @Test
    void updateOfAnUnknownZoneIs404() throws Exception {
        expectProblem(update(UUID.randomUUID().toString(),
                        "{\"name\":\"Zone\",\"geometry\":" + TEST_SQUARE + "}"), 404, "RESOURCE_NOT_FOUND");
        expectProblem(update("pas-un-uuid", "{\"name\":\"Zone\",\"geometry\":" + TEST_SQUARE + "}"), 404,
                "RESOURCE_NOT_FOUND");
        assertThat(zoneCount()).isZero();
    }

    // ---------------------------------------------------------------- outils

    static String zoneJson(String name, String type, String geometry) {
        return "{\"name\":\"" + name.replace("\n", "\\n") + "\",\"type\":\"" + type + "\",\"geometry\":" + geometry
                + "}";
    }

    private String createZone(String name, String type, String geometry) throws Exception {
        String body = create(zoneJson(name, type, geometry))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    private ResultActions create(String body) throws Exception {
        return as("FLEET_MANAGER", post(ZONES).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions update(String id, String body) throws Exception {
        return as("FLEET_MANAGER", put(ZONES + "/" + id).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private void insertExistingZone() {
        jdbc.update("INSERT INTO fidju.zones (id, name, type, geometry, created_at, updated_at)"
                        + " VALUES (?, 'Zone existante de test', 'SERVICE',"
                        + " ST_SetSRID(ST_GeomFromGeoJSON(?), 4326)::geography, now(), now())",
                EXISTING, TEST_SQUARE);
    }

    private String existingZoneState() {
        return zoneState(EXISTING.toString());
    }

    private String zoneState(String id) {
        return jdbc.queryForObject(
                "SELECT name || '|' || type || '|' || ST_AsText(geometry) || '|' || updated_at"
                        + " FROM fidju.zones WHERE id = ?::uuid",
                String.class, id);
    }

    private Instant updatedAt(String id) {
        return jdbc.queryForObject("SELECT updated_at FROM fidju.zones WHERE id = ?::uuid",
                java.sql.Timestamp.class, id).toInstant();
    }

    private long zoneCount() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.zones", Long.class);
    }

    private static String bearer(String role) {
        String client = switch (role) {
            case "PASSENGER" -> "fidju-passenger-app";
            case "DRIVER" -> "fidju-driver-app";
            case "TABLET" -> "fidju-tablette-zg-001";
            default -> "fidju-backoffice";
        };
        return TestTokens.token(client, role).bearer();
    }

    private ResultActions as(String role, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer(role)));
    }

    private static ResultActions expectProblem(ResultActions actions, int status, String code) throws Exception {
        return actions.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.type").value(PROBLEMS + code.toLowerCase().replace('_', '-')))
                .andExpect(jsonPath("$.title").value(notNullValue()))
                .andExpect(jsonPath("$.detail").value(notNullValue()));
    }

    private static ResultActions expectValidationError(ResultActions actions, String field) throws Exception {
        return expectProblem(actions, 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value(field))
                .andExpect(jsonPath("$.errors[0].message").value(notNullValue()));
    }

    private static ResultActions expectForbidden(ResultActions actions) throws Exception {
        return actions.andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }
}
