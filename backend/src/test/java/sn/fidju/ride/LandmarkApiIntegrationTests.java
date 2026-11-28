package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Liste des repères locaux ({@code listLandmarks}, L1-RID-02, partie 4a) de bout en bout dans le cœur : jetons signés
 * localement et contrôles réels de la sécurité, contrôleur, service et vraie base PostgreSQL avec PostGIS
 * (Testcontainers), remplie par la migration V20. Les repères sont ceux de {@code docs/cartographie/reperes-initiaux.csv},
 * lieux publics de Ziguinchor : aucune donnée personnelle. Aucun test n'écrit dans la table.
 *
 * <p>Les jetons {@code DRIVER} et {@code TABLET} sont émis depuis la tablette de test enregistrée
 * ({@link TestTokens#ROLE_TABLET}, fiche posée par {@link TestTablets#ensureRoleTablet}) : ils passent les contrôles
 * d'entrée de {@code CallingTabletFilter} (ADR 0040), et seul le rôle de la route décide.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
class LandmarkApiIntegrationTests {

    private static final String LANDMARKS = "/api/v1/places/landmarks";
    private static final String PROBLEMS = "https://fidju.sn/problems/";

    private static final Set<String> READERS = Set.of("PASSENGER", "DRIVER", "OPERATOR");

    /**
     * Les 60 noms de la liste validée, dans l'ordre alphabétique français attendu (collation {@code fr-x-icu} de la
     * colonne) : accents et casse ne changent pas la place d'une lettre (« Église » parmi les E, « CBAO » entre
     * « Cathédrale » et « Centre »).
     */
    static final List<String> NAMES_IN_ORDER = List.of(
            "Aéroport de Ziguinchor",
            "Alliance franco-sénégalaise",
            "Ancien Daral",
            "Cathédrale Saint-Antoine-de-Padoue",
            "CBAO Escale",
            "Centre culturel régional",
            "Clandos pour Mpack",
            "Collège Saint-Charles Lwanga",
            "Commissariat urbain",
            "Cour d'appel",
            "Dispensaire municipal Colette Senghor",
            "Église Saint-Benoît",
            "Garage Banjul",
            "Gare Dakar Dem Dikk",
            "Gare maritime de Ziguinchor (embarcadère)",
            "Gare routière de Ziguinchor",
            "Gouvernance",
            "Hôpital de la Paix",
            "Hôpital régional de Ziguinchor",
            "Hôtel Kadiandoumagne",
            "Hôtel Sangamar",
            "La Poste",
            "Lycée Djignabo Bassène",
            "Lycée El Hadj Omar Lamine Badji",
            "Lycée Peyrissac",
            "Mairie de Ziguinchor (Boucotte)",
            "Mairie de Ziguinchor (Escale)",
            "Marché de Colobane",
            "Marché de Kandé (Banéto)",
            "Marché de l'Ancien Bac",
            "Marché de l'Escale",
            "Marché de Tilène",
            "Marché Mancagne",
            "Marché Maracana",
            "Marché Saint-Maur",
            "Mosquée de Boucotte Centre",
            "Mosquée de Grand-Dakar",
            "Mosquée de Kadior",
            "Mosquée de Santhiaba",
            "Pharmacie de la Paix",
            "Pharmacie du Rond-Point",
            "Pharmacie du Stade",
            "Place des Naufragés",
            "Pont Émile Badiane",
            "Poste de santé de Colobane",
            "Poste de santé de Kandé",
            "Poste de santé de Santhiaba Ouest",
            "Poste de santé Santa Yalla",
            "Préfecture",
            "Rond-point Aline Sitoé Diatta",
            "Rond-point Boucotte Sindiang",
            "Rond-point de Kandé",
            "Rond-point Jean-Paul II",
            "Stade Aline Sitoé Diatta",
            "Stade Jules François Bocandé",
            "Stade municipal",
            "Station Shell de Santhiaba",
            "Station Total du rond-point Jean-Paul II",
            "Université Assane Seck de Ziguinchor",
            "Université catholique de l'Afrique de l'Ouest");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void registerTheRoleTablet() {
        TestTablets.ensureRoleTablet(jdbc);
    }

    // ---------------------------------------------------------------- rôles (x-roles du contrat)

    @Test
    void aTokenIsRequired() throws Exception {
        expectProblem(mvc.perform(get(LANDMARKS)), 401, "UNAUTHENTICATED");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET"})
    void exactlyTheRolesOfTheContractAreServed(String role) throws Exception {
        ResultActions response = as(role, get(LANDMARKS));
        if (READERS.contains(role)) {
            response.andExpect(status().isOk()).andExpect(jsonPath("$.items", hasSize(20)));
        } else {
            expectProblem(response, 403, "FORBIDDEN");
        }
    }

    /**
     * Les rôles hors {@code x-roles}, {@code TABLET} compris, sont refusés au filtre de sécurité, avant toute lecture
     * des paramètres (même principe que C57) : un curseur ou une taille de page invalides reçoivent aussi 403.
     */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET"})
    void otherRolesAreRefusedBeforeTheParametersAreRead(String role) throws Exception {
        expectProblem(as(role, get(LANDMARKS).param("limit", "dix").param("cursor", "pas un curseur !")), 403,
                "FORBIDDEN");
        expectProblem(as(role, get(LANDMARKS + "/" + UUID.randomUUID())), 403, "FORBIDDEN");
        expectProblem(as(role, request(HttpMethod.POST, LANDMARKS).contentType(MediaType.APPLICATION_JSON)
                .content("{}")), 403, "FORBIDDEN");
        expectProblem(as(role, request(HttpMethod.HEAD, LANDMARKS)), 403, "FORBIDDEN");
    }

    /**
     * Le {@code 403 FORBIDDEN} de {@code TABLET} vient de la règle de rôle de la route, pas des contrôles d'entrée : le
     * même jeton émis par une tablette sans fiche dans la flotte est refusé plus tôt, avec
     * {@code TABLET_IDENTITY_REQUIRED}, comme le chauffeur connecté sur cette tablette ; dans les deux cas avant toute
     * lecture des paramètres.
     */
    @Test
    void theTabletRefusalComesFromTheRoleRuleOfTheRoute() throws Exception {
        expectProblem(mvc.perform(get(LANDMARKS).header(HttpHeaders.AUTHORIZATION,
                TestTokens.tokenFor("TABLET").bearer())), 403, "FORBIDDEN");

        UUID unknownTablet = UUID.randomUUID();
        expectProblem(mvc.perform(get(LANDMARKS).param("limit", "dix").header(HttpHeaders.AUTHORIZATION,
                TestTokens.tabletAccount(unknownTablet).bearer())), 403, "TABLET_IDENTITY_REQUIRED");
        expectProblem(mvc.perform(get(LANDMARKS).param("limit", "dix").header(HttpHeaders.AUTHORIZATION,
                TestTokens.driverOn(unknownTablet).bearer())), 403, "TABLET_IDENTITY_REQUIRED");
    }

    /** Un compte back-office ou chauffeur connecté par un autre client perd ce rôle (issue #50) : refusé. */
    @Test
    void aRoleClaimedThroughTheWrongClientIsRefused() throws Exception {
        String token = TestTokens.token(TestTokens.tabletClient(TestTokens.ROLE_TABLET), "OPERATOR").bearer();
        expectProblem(mvc.perform(get(LANDMARKS).header(HttpHeaders.AUTHORIZATION, token)), 403, "FORBIDDEN");
    }

    // ---------------------------------------------------------------- contenu et forme de la réponse

    @Test
    void theSixtyValidatedLandmarksAreServedSortedByName() throws Exception {
        String body = as("OPERATOR", get(LANDMARKS).param("limit", "100"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.items", hasSize(60)))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()))
                .andReturn()
                .getResponse()
                .getContentAsString();

        List<String> names = JsonPath.read(body, "$.items[*].name");
        assertThat(names).containsExactlyElementsOf(NAMES_IN_ORDER);
        List<String> ids = JsonPath.read(body, "$.items[*].id");
        assertThat(ids).doesNotHaveDuplicates().allSatisfy(id -> assertThat(UUID.fromString(id).version())
                .isEqualTo(7));
    }

    /** Schéma {@code LandmarkPage} exact : {@code items} et {@code nextCursor}, rien d'autre. */
    @Test
    void thePageHasExactlyTheFieldsOfTheContract() throws Exception {
        String body = as("PASSENGER", get(LANDMARKS).param("limit", "1"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();

        Map<String, Object> page = JsonPath.read(body, "$");
        assertThat(page).containsOnlyKeys("items", "nextCursor");
        Map<String, Object> first = JsonPath.read(body, "$.items[0]");
        assertThat(first).containsOnlyKeys("id", "name", "neighborhood", "point");
        Map<String, Object> point = JsonPath.read(body, "$.items[0].point");
        assertThat(point).containsOnlyKeys("lat", "lng");
    }

    /**
     * Latitude et longitude dans le bon ordre : ligne « Gare routière de Ziguinchor » du CSV (lat 12.583667,
     * lon -16.261920), identifiant fixé par la migration.
     */
    @Test
    void aLandmarkIsServedWithItsIdentifierNeighborhoodAndPoint() throws Exception {
        Map<String, Object> landmark = landmarkNamed("Gare routière de Ziguinchor");

        assertThat(landmark.get("id")).isEqualTo("01a1aa0a-d8c0-7828-ab21-e1dc89ba3289");
        assertThat(landmark.get("neighborhood")).isEqualTo("Goumel");
        @SuppressWarnings("unchecked")
        Map<String, Object> point = (Map<String, Object>) landmark.get("point");
        assertThat(((Number) point.get("lat")).doubleValue()).isEqualTo(12.583667);
        assertThat(((Number) point.get("lng")).doubleValue()).isEqualTo(-16.261920);
    }

    /** Quartier vide dans le CSV : {@code neighborhood} présent et nul (schéma {@code [string, 'null']}). */
    @Test
    void aLandmarkWithoutNeighborhoodHasANullNeighborhood() throws Exception {
        Map<String, Object> landmark = landmarkNamed("Université Assane Seck de Ziguinchor");

        assertThat(landmark).containsKey("neighborhood");
        assertThat(landmark.get("neighborhood")).isNull();
        @SuppressWarnings("unchecked")
        Map<String, Object> point = (Map<String, Object>) landmark.get("point");
        assertThat(((Number) point.get("lat")).doubleValue()).isEqualTo(12.550067);
        assertThat(((Number) point.get("lng")).doubleValue()).isEqualTo(-16.283748);
    }

    // ---------------------------------------------------------------- pagination

    @Test
    void defaultPageHasTwentyLandmarksAndACursor() throws Exception {
        String body = as("DRIVER", get(LANDMARKS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(20)))
                .andExpect(jsonPath("$.nextCursor").value(notNullValue()))
                .andReturn()
                .getResponse()
                .getContentAsString();

        List<String> names = JsonPath.read(body, "$.items[*].name");
        assertThat(names).containsExactlyElementsOf(NAMES_IN_ORDER.subList(0, 20));
    }

    /** Pages de 7 : chaque repère une fois, dans l'ordre, et {@code nextCursor} nul sur la dernière page seulement. */
    @Test
    void walkingThePagesServesEachLandmarkOnceInOrder() throws Exception {
        List<String> names = new ArrayList<>();
        String cursor = null;
        int pages = 0;
        do {
            MockHttpServletRequestBuilder page = get(LANDMARKS).param("limit", "7");
            if (cursor != null) {
                page.param("cursor", cursor);
            }
            String body = as("PASSENGER", page)
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsString();
            List<String> pageNames = JsonPath.read(body, "$.items[*].name");
            names.addAll(pageNames);
            cursor = JsonPath.read(body, "$.nextCursor");
            pages++;
            if (cursor != null) {
                assertThat(pageNames).hasSize(7);
                assertThat(cursor).hasSizeLessThanOrEqualTo(LandmarkCursor.MAX_LENGTH);
            }
        } while (cursor != null && pages < 20);

        assertThat(pages).isEqualTo(9);
        assertThat(names).containsExactlyElementsOf(NAMES_IN_ORDER);
    }

    /** Dernière page pleine : 60 repères en pages de 30, la seconde page se termine par un curseur nul. */
    @Test
    void aFullLastPageHasNoCursor() throws Exception {
        String first = as("OPERATOR", get(LANDMARKS).param("limit", "30"))
                .andExpect(jsonPath("$.items", hasSize(30)))
                .andExpect(jsonPath("$.nextCursor").value(notNullValue()))
                .andReturn()
                .getResponse()
                .getContentAsString();

        as("OPERATOR", get(LANDMARKS).param("limit", "30").param("cursor", (String) JsonPath.read(first,
                        "$.nextCursor")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(30)))
                .andExpect(jsonPath("$.items[0].name").value(NAMES_IN_ORDER.get(30)))
                .andExpect(jsonPath("$.items[29].name").value(NAMES_IN_ORDER.get(59)))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
    }

    @Test
    void anEmptyCursorMeansTheFirstPage() throws Exception {
        as("DRIVER", get(LANDMARKS).param("cursor", "").param("limit", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].name").value(NAMES_IN_ORDER.get(0)));
    }

    // ---------------------------------------------------------------- paramètres invalides

    @ParameterizedTest(name = "limit={0}")
    @ValueSource(strings = {"0", "101", "-1", "dix", "1.5"})
    void anInvalidLimitIsRefused(String limit) throws Exception {
        expectValidationError(as("PASSENGER", get(LANDMARKS).param("limit", limit)), "limit");
    }

    @Test
    void anInvalidCursorIsRefused() throws Exception {
        expectValidationError(as("PASSENGER", get(LANDMARKS).param("cursor", "pas un curseur !")), "cursor");
        expectValidationError(as("PASSENGER", get(LANDMARKS).param("cursor", "A".repeat(513))), "cursor");
        // Curseur d'une autre liste (liste des courses) : refusé.
        expectValidationError(
                as("OPERATOR", get(LANDMARKS).param("cursor", RideCursor.of(Instant.now(), UUID.randomUUID()))),
                "cursor");
        // Curseur bien formé qui désigne un repère inconnu : refusé, comme un curseur illisible.
        expectValidationError(
                as("DRIVER", get(LANDMARKS).param("cursor", LandmarkCursor.of(UUID.randomUUID()))), "cursor");
    }

    // ---------------------------------------------------------------- outils

    private Map<String, Object> landmarkNamed(String name) throws Exception {
        String body = as("OPERATOR", get(LANDMARKS).param("limit", "100"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        List<Map<String, Object>> found = JsonPath.read(body, "$.items[?(@.name == '" + name + "')]");
        assertThat(found).as(name).hasSize(1);
        return found.get(0);
    }

    private static String bearer(String role) {
        return TestTokens.tokenFor(role).bearer();
    }

    private ResultActions as(String role, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer(role)));
    }

    private static void expectValidationError(ResultActions actions, String field) throws Exception {
        expectProblem(actions, 400, "VALIDATION_ERROR").andExpect(jsonPath("$.errors[0].field").value(field));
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
}
