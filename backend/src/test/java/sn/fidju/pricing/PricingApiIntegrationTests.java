package sn.fidju.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static sn.fidju.pricing.PricingSchemaIntegrationTests.INITIAL_FARE;

import com.jayway.jsonpath.JsonPath;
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
 * Routes du tarif (L1-PRC-01, partie 1) de bout en bout dans le cœur : jetons signés localement et contrôles réels de
 * la sécurité, contrôleur, service et vraie base PostgreSQL (Testcontainers). Chaque test part du seul tarif initial.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class PricingApiIntegrationTests {

    private static final String FARE = "/api/v1/pricing/fare";
    private static final String ADMIN_FARE = "/api/v1/admin/pricing/fare";
    private static final String HISTORY = "/api/v1/admin/pricing/fares";
    private static final String UUID_V7 = "[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[0-9a-f]{4}-[0-9a-f]{12}";
    private static final String UTC_INSTANT = "\\d{4}-\\d{2}-\\d{2}T[0-9:.]+Z";

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");
    private static final Set<String> FARE_READERS =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN");
    private static final Set<String> ADMIN_ONLY = Set.of("ADMIN");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void keepOnlyTheInitialFare() {
        PricingSchemaIntegrationTests.resetToInitialFare();
    }

    // ---------------------------------------------------------------- rôles (x-roles du contrat)

    /** Une route du contrat, appelée avec un corps valide pour que seul le rôle décide du refus. */
    record Route(String operation, HttpMethod method, String path, String body, Set<String> allowed) {

        MockHttpServletRequestBuilder toRequest() {
            MockHttpServletRequestBuilder builder = request(method, path);
            return body == null ? builder : builder.contentType(MediaType.APPLICATION_JSON).content(body);
        }

        @Override
        public String toString() {
            return operation;
        }
    }

    static List<Route> routes() {
        return List.of(
                new Route("getCurrentFare", HttpMethod.GET, FARE, null, FARE_READERS),
                new Route("updateFare", HttpMethod.PUT, ADMIN_FARE, "{\"priceXof\":600}", ADMIN_ONLY),
                new Route("listFareHistory", HttpMethod.GET, HISTORY, null, ADMIN_ONLY));
    }

    static Stream<Arguments> routesAndRoles() {
        return routes().stream().flatMap(route -> ALL_ROLES.stream().sorted().map(role -> Arguments.of(route, role)));
    }

    @ParameterizedTest(name = "{0} sans jeton")
    @MethodSource("routes")
    void everyRouteRequiresAToken(Route route) throws Exception {
        mvc.perform(route.toRequest())
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        assertOnlyTheInitialFare();
    }

    @ParameterizedTest(name = "{0} en {1}")
    @MethodSource("routesAndRoles")
    void everyRouteAcceptsExactlyTheRolesOfTheContract(Route route, String role) throws Exception {
        var response = mvc.perform(route.toRequest().header(HttpHeaders.AUTHORIZATION, bearer(role)))
                .andReturn()
                .getResponse();

        if (route.allowed().contains(role)) {
            assertThat(response.getStatus()).as("%s en %s", route, role).isEqualTo(200);
        } else {
            assertThat(response.getStatus()).as("%s en %s", route, role).isEqualTo(403);
            assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("FORBIDDEN");
            assertOnlyTheInitialFare();
        }
    }

    /**
     * Les routes d'administration du tarif sont réservées à {@code ADMIN} dès le filtre de sécurité, avant toute
     * lecture de la requête (comme la flotte, C57) : un corps illisible ou un paramètre invalide reçoivent 403.
     */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "TABLET"})
    void nonAdministratorsAreRefusedBeforeTheRequestIsRead(String role) throws Exception {
        expectForbidden(as(role, put(ADMIN_FARE).contentType(MediaType.APPLICATION_JSON).content("{")));
        expectForbidden(as(role, put(ADMIN_FARE).contentType(MediaType.TEXT_PLAIN).content("600")));
        expectForbidden(as(role, put(ADMIN_FARE).contentType(MediaType.APPLICATION_JSON)
                .header("Idempotency-Key", "pas-un-uuid").content("{\"priceXof\":0}")));
        expectForbidden(as(role, get(HISTORY).param("limit", "dix").param("cursor", "pas un curseur !")));
        expectForbidden(as(role, get("/api/v1/admin/pricing/inconnu")));
        // Revue de #102 (R87) : racine sans suffixe, barre finale, méthodes HEAD et OPTIONS.
        expectForbidden(as(role, get("/api/v1/admin/pricing")));
        expectForbidden(as(role, put("/api/v1/admin/pricing/fare/")
                .contentType(MediaType.APPLICATION_JSON).content("{\"priceXof\":600}")));
        as(role, request(HttpMethod.HEAD, HISTORY)).andExpect(status().isForbidden());
        as(role, request(HttpMethod.OPTIONS, HISTORY)).andExpect(status().isForbidden());
        as(role, request(HttpMethod.OPTIONS, ADMIN_FARE)).andExpect(status().isForbidden());
        assertOnlyTheInitialFare();
    }

    // ---------------------------------------------------------------- tarif en vigueur

    @Test
    void initialFareIs500XofInWholeFrancs() throws Exception {
        for (String reader : FARE_READERS) {
            as(reader, get(FARE))
                    .andExpect(status().isOk())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                    .andExpect(jsonPath("$.id").value(INITIAL_FARE.toString()))
                    .andExpect(jsonPath("$.priceXof").value(500))
                    .andExpect(jsonPath("$.currency").value("XOF"))
                    .andExpect(jsonPath("$.effectiveFrom").value(matchesPattern(UTC_INSTANT)))
                    // Un entier JSON, jamais 500.0 ; le schéma Fare n'a pas d'historique ni d'auteur.
                    .andExpect(content().string(containsString("\"priceXof\":500,")))
                    .andExpect(jsonPath("$.effectiveUntil").doesNotExist())
                    .andExpect(jsonPath("$.createdBy").doesNotExist());
        }
    }

    // ---------------------------------------------------------------- modification

    @Test
    void administratorChangesTheFareAndTheOldOneIsClosed(CapturedOutput output) throws Exception {
        String sub = UUID.randomUUID().toString();
        String updated = mvc.perform(put(ADMIN_FARE)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.token("fidju-backoffice", "ADMIN")
                                .subject(sub).bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"priceXof\":750}"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.id").value(matchesPattern(UUID_V7)))
                .andExpect(jsonPath("$.id").value(not(INITIAL_FARE.toString())))
                .andExpect(jsonPath("$.priceXof").value(750))
                .andExpect(jsonPath("$.currency").value("XOF"))
                .andExpect(jsonPath("$.effectiveFrom").value(matchesPattern(UTC_INSTANT)))
                .andExpect(content().string(containsString("\"effectiveUntil\":null")))
                .andExpect(jsonPath("$.createdBy.userId").value(sub))
                .andExpect(jsonPath("$.createdBy.role").value("ADMIN"))
                .andExpect(content().string(containsString("\"displayName\":null")))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String id = JsonPath.read(updated, "$.id");
        String effectiveFrom = JsonPath.read(updated, "$.effectiveFrom");

        as("PASSENGER", get(FARE))
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.priceXof").value(750))
                .andExpect(jsonPath("$.effectiveFrom").value(effectiveFrom));

        String history = as("ADMIN", get(HISTORY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()))
                .andExpect(content().string(containsString("\"nextCursor\":null")))
                // Le plus récent d'abord : le tarif en vigueur, sans fin de validité.
                .andExpect(jsonPath("$.items[0].id").value(id))
                .andExpect(jsonPath("$.items[0].priceXof").value(750))
                .andExpect(jsonPath("$.items[0].effectiveUntil").value(nullValue()))
                .andExpect(jsonPath("$.items[0].createdBy.userId").value(sub))
                .andExpect(jsonPath("$.items[0].createdBy.role").value("ADMIN"))
                // Le tarif initial, clos à la date d'effet du nouveau, auteur système.
                .andExpect(jsonPath("$.items[1].id").value(INITIAL_FARE.toString()))
                .andExpect(jsonPath("$.items[1].priceXof").value(500))
                .andExpect(jsonPath("$.items[1].effectiveUntil").value(effectiveFrom))
                .andExpect(jsonPath("$.items[1].createdBy.userId").value(nullValue()))
                .andExpect(jsonPath("$.items[1].createdBy.role").value("SYSTEM"))
                .andExpect(jsonPath("$.items[1].createdBy.displayName").value(nullValue()))
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(history).contains("\"userId\":null");

        assertThat(output.getAll())
                .contains("Tarif modifié par le compte " + sub + " : 500 XOF -> 750 XOF (version " + id + ").");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.fares WHERE effective_until IS NULL", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void theSamePriceCreatesNoNewVersion() throws Exception {
        as("ADMIN", put(ADMIN_FARE).contentType(MediaType.APPLICATION_JSON).content("{\"priceXof\":500}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(INITIAL_FARE.toString()))
                .andExpect(jsonPath("$.priceXof").value(500))
                .andExpect(jsonPath("$.createdBy.role").value("SYSTEM"));

        assertOnlyTheInitialFare();
    }

    @Test
    void replayingTheSameUpdateCreatesASingleVersion() throws Exception {
        String key = UUID.randomUUID().toString();
        for (int i = 0; i < 2; i++) {
            as("ADMIN", put(ADMIN_FARE).header("Idempotency-Key", key)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"priceXof\":650}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.priceXof").value(650));
        }

        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.fares", Integer.class)).isEqualTo(2);
    }

    /**
     * Constat C79 : un administrateur dont le {@code sub} n'est pas un identifiant de compte (UUID) ne modifie pas le
     * tarif. Refus 403 au format habituel, aucune version créée, {@code sub} recopié ni dans la réponse ni dans les
     * journaux.
     */
    @Test
    void aSubjectThatIsNotAnAccountIdentifierIsNotRecordedNorLogged(CapturedOutput output) throws Exception {
        String response = expectForbidden(mvc.perform(put(ADMIN_FARE)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.token("fidju-backoffice", "ADMIN")
                                .subject("770000999").bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"priceXof\":600}")))
                .andExpect(jsonPath("$.status").value(403))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(response).doesNotContain("770000999");
        assertOnlyTheInitialFare();
        assertThat(output.getAll()).doesNotContain("770000999").doesNotContain("Tarif modifié");
    }

    // ---------------------------------------------------------------- validations

    /** Prix absent, nul, inférieur à 1, décimal, texte, booléen ou hors d'un entier 64 bits : 400 sur priceXof. */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
        "{\"priceXof\":0}",
        "{\"priceXof\":-500}",
        "{\"priceXof\":2.5}",
        "{\"priceXof\":500.0}",
        "{\"priceXof\":1e3}",
        "{\"priceXof\":\"600\"}",
        "{\"priceXof\":true}",
        "{\"priceXof\":null}",
        "{\"priceXof\":99999999999999999999}",
        "{}",
        "{\"price\":600}"
    })
    void invalidPricesAreRefused(String body) throws Exception {
        expectValidationError(
                as("ADMIN", put(ADMIN_FARE).contentType(MediaType.APPLICATION_JSON).content(body)), "priceXof");
        assertOnlyTheInitialFare();
    }

    @Test
    void unreadableBodiesAreRefused() throws Exception {
        expectProblem(as("ADMIN", put(ADMIN_FARE).contentType(MediaType.APPLICATION_JSON).content("{")))
                .andExpect(jsonPath("$.errors").doesNotExist());
        expectProblem(as("ADMIN", put(ADMIN_FARE).contentType(MediaType.APPLICATION_JSON).content("[600]")));
        expectProblem(as("ADMIN", put(ADMIN_FARE).contentType(MediaType.APPLICATION_JSON)));
        expectProblem(as("ADMIN", put(ADMIN_FARE).contentType(MediaType.TEXT_PLAIN).content("600")));
        assertOnlyTheInitialFare();
    }

    @Test
    void idempotencyKeyMustBeAUuid() throws Exception {
        expectValidationError(
                as("ADMIN", put(ADMIN_FARE).header("Idempotency-Key", "pas-un-uuid")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"priceXof\":600}")),
                "Idempotency-Key");
        assertOnlyTheInitialFare();

        as("ADMIN", put(ADMIN_FARE).header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"priceXof\":600}"))
                .andExpect(status().isOk());
    }

    // ---------------------------------------------------------------- historique paginé

    @Test
    void historyIsPagedFromTheMostRecent() throws Exception {
        for (int price : new int[] {600, 700, 800}) {
            as("ADMIN", put(ADMIN_FARE).contentType(MediaType.APPLICATION_JSON).content("{\"priceXof\":" + price + "}"))
                    .andExpect(status().isOk());
        }

        String first = as("ADMIN", get(HISTORY).param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].priceXof").value(contains(800, 700)))
                .andExpect(jsonPath("$.items[0].effectiveUntil").value(nullValue()))
                .andExpect(jsonPath("$.items[1].effectiveUntil").value(notNullValue()))
                .andExpect(jsonPath("$.nextCursor").value(notNullValue()))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String cursor = JsonPath.read(first, "$.nextCursor");

        as("ADMIN", get(HISTORY).param("limit", "2").param("cursor", cursor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].priceXof").value(contains(600, 500)))
                .andExpect(jsonPath("$.items[1].id").value(INITIAL_FARE.toString()))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));

        as("ADMIN", get(HISTORY))
                .andExpect(jsonPath("$.items", hasSize(4)))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
    }

    @ParameterizedTest(name = "limit={0}")
    @ValueSource(strings = {"0", "101", "-1", "dix", "2.5"})
    void invalidLimitIsRefused(String limit) throws Exception {
        expectValidationError(as("ADMIN", get(HISTORY).param("limit", limit)), "limit");
    }

    @ParameterizedTest(name = "cursor={0}")
    @ValueSource(strings = {
        "pas un curseur !",
        "Zm9v",
        // Curseur de la liste des véhicules (v1:<identifiant>:ZG-001).
        "djE6MDE5MGQwYTAtMDAwMC03MDAwLTgwMDAtMDAwMDAwMDAwMDAxOlpHLTAwMQ"
    })
    void invalidCursorIsRefused(String cursor) throws Exception {
        expectValidationError(as("ADMIN", get(HISTORY).param("cursor", cursor)), "cursor");
    }

    // ---------------------------------------------------------------- outils

    private void assertOnlyTheInitialFare() {
        assertThat(jdbc.queryForList("SELECT id FROM fidju.fares", UUID.class)).containsExactly(INITIAL_FARE);
        assertThat(jdbc.queryForObject(
                        "SELECT effective_until IS NULL FROM fidju.fares WHERE id = ?", Boolean.class, INITIAL_FARE))
                .isTrue();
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

    private static ResultActions expectProblem(ResultActions actions) throws Exception {
        return actions.andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.type").value("https://fidju.sn/problems/validation-error"))
                .andExpect(jsonPath("$.title").value(notNullValue()))
                .andExpect(jsonPath("$.detail").value(notNullValue()));
    }

    private static ResultActions expectValidationError(ResultActions actions, String field) throws Exception {
        return expectProblem(actions)
                .andExpect(jsonPath("$.errors[0].field").value(field))
                .andExpect(jsonPath("$.errors[0].message").value(notNullValue()));
    }

    private static ResultActions expectForbidden(ResultActions actions) throws Exception {
        return actions.andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }
}
