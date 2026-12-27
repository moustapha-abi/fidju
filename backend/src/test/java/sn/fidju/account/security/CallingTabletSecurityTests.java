package sn.fidju.account.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;

/**
 * Contrôles d'entrée des jetons {@code DRIVER} et {@code TABLET} (contrat 3.2.0, section « Sécurité et rôles » ; ADR
 * 0040, points 3 et 5 ; constat C2) : rôle selon le flux, tablette identifiée, tablette non révoquée, puis rôles de la
 * route, dans cet ordre ; refus par défaut de {@code TABLET} sur toutes les routes réalisées. Jetons signés localement
 * (aucun Keycloak), fiches de tablettes dans la vraie base (Testcontainers).
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class CallingTabletSecurityTests {

    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-000000000ce1");
    private static final UUID TABLET = UUID.fromString("0190d0a0-0000-7000-8000-000000000cf1");
    private static final UUID FREE_TABLET = UUID.fromString("0190d0a0-0000-7000-8000-000000000cf2");

    /**
     * Routes qui admettent {@code TABLET} (contrat : {@code submitPositions}, {@code getTabletReportingConfig} et
     * {@code reportHeldDriverActions}, ADR 0092). {@code submitPositions} n'y figure pas encore : l'envoi hors service
     * n'est pas réalisé. Y ajouter une route demande une décision (ADR 0040, point 5).
     */
    private static final Set<String> TABLET_ROUTES =
            Set.of("GET /api/v1/tracking/reporting-config", "PUT /api/v1/tracking/held-driver-actions");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationContext context;

    @BeforeEach
    void oneVehicleAndTwoTablets() {
        // Les autres classes de test laissent services et plans sur leurs véhicules ; seuls les nôtres sont touchés.
        jdbc.update("DELETE FROM fidju.tablets WHERE id IN (?, ?)", TABLET, FREE_TABLET);
        jdbc.update("DELETE FROM fidju.tablets WHERE vehicle_id = ?", VEHICLE);
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings WHERE vehicle_id = ?", VEHICLE);
        jdbc.update("DELETE FROM fidju.vehicles WHERE id = ?", VEHICLE);
        jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status,"
                + " created_at) VALUES (?, 'ZG-SEC-1', 'Modèle fictif', 3, 0, 'ACTIVE', now())", VEHICLE);
        TestTablets.insert(jdbc, TABLET, VEHICLE);
        TestTablets.insert(jdbc, FREE_TABLET, null, TestTablets.ASSOCIATED_AT);
    }

    // ---------------------------------------------------------------- admis

    @Test
    void aDriverConnectedOnATabletOfTheFleetIsAdmittedWithItsCallingTablet() throws Exception {
        call("/api/test/driver", TestTokens.driverOn(TABLET).bearer())
                .andExpect(status().isOk())
                .andExpect(content().json("[\"ROLE_DRIVER\"]", true));
        call("/api/test/calling-tablet", TestTokens.driverOn(TABLET).bearer())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tabletId").value(TABLET.toString()))
                .andExpect(jsonPath("$.vehicleId").value(VEHICLE.toString()));
        // Tablette libre : identifiée, sans véhicule.
        call("/api/test/calling-tablet", TestTokens.driverOn(FREE_TABLET).bearer())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tabletId").value(FREE_TABLET.toString()))
                .andExpect(jsonPath("$.vehicleId").isEmpty());
    }

    @Test
    void aTokenWithoutDriverNorTabletIsNotConcerned() throws Exception {
        call("/api/test/back-office", TestTokens.token("fidju-backoffice", "OPERATOR").bearer())
                .andExpect(status().isOk());
    }

    // ---------------------------------------------------------------- 1. rôle selon le flux

    @Test
    void aTokenCarryingDriverAndTabletIsRefusedWhateverItsClient() throws Exception {
        List<String> bearers = List.of(
                TestTokens.token(TestTokens.tabletClient(TABLET), "DRIVER", "TABLET").bearer(),
                TestTokens.token(TestTokens.tabletClient(TABLET), "DRIVER", "TABLET")
                        .claim("client_id", TestTokens.tabletClient(TABLET))
                        .bearer(),
                // Avant le contrôle de la tablette : même une tablette inconnue reçoit FORBIDDEN.
                TestTokens.driverOn(UUID.randomUUID()).claim("realm_access", Map.of("roles", List.of("DRIVER", "TABLET")))
                        .bearer(),
                TestTokens.token("fidju-driver-app", "DRIVER", "TABLET").bearer(),
                TestTokens.token("fidju-backoffice", "OPERATOR", "DRIVER", "TABLET").bearer());
        for (String bearer : bearers) {
            expectRefusal(call("/api/test/any-role", bearer), "FORBIDDEN");
        }
    }

    @Test
    void theTabletRoleFromAUserTokenIsRefused() throws Exception {
        // Revendication du compte de service absente, ou d'un autre client : jeton d'utilisateur.
        expectRefusal(call("/api/test/any-role", TestTokens.token(TestTokens.tabletClient(TABLET), "TABLET").bearer()),
                "FORBIDDEN");
        expectRefusal(call("/api/test/any-role", TestTokens.token(TestTokens.tabletClient(TABLET), "TABLET")
                        .claim("client_id", TestTokens.tabletClient(FREE_TABLET))
                        .bearer()),
                "FORBIDDEN");
        // Le nom d'utilisateur n'est jamais le critère (constat 3 de l'avis de conformité sur la PR #180).
        expectRefusal(call("/api/test/any-role", TestTokens.token(TestTokens.tabletClient(TABLET), "TABLET")
                        .claim("preferred_username", "service-account-" + TestTokens.tabletClient(TABLET))
                        .bearer()),
                "FORBIDDEN");
        // Avant la révocation : une tablette révoquée reçoit le même refus pour ce jeton.
        TestTablets.revoke(jdbc, TABLET);
        expectRefusal(call("/api/test/any-role", TestTokens.token(TestTokens.tabletClient(TABLET), "TABLET").bearer()),
                "FORBIDDEN");
    }

    @Test
    void theDriverRoleFromTheServiceAccountIsRefused() throws Exception {
        String bearer = TestTokens.driverOn(TABLET).claim("client_id", TestTokens.tabletClient(TABLET)).bearer();
        expectRefusal(call("/api/test/driver", bearer), "FORBIDDEN");
    }

    // ---------------------------------------------------------------- 2. tablette identifiée

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
        "fidju-driver-app",
        "fidju-tablette-dev-1",
        "fidju-tablette-0190d0a0-0000-7000-8000-000000000cf9",
        "fidju-tablette-0190d0a0-0000-7000-8000-000000000cf1-2",
        "fidju-tablette-0190d0a00000700080000000000000cf1"
    })
    void aDriverTokenThatIdentifiesNoTabletOfTheFleetIsRefused(String client) throws Exception {
        expectRefusal(call("/api/test/driver", TestTokens.token(client, "DRIVER").bearer()), "TABLET_IDENTITY_REQUIRED");
    }

    @Test
    void aTabletServiceAccountWithoutRecordIsRefused() throws Exception {
        expectRefusal(call("/api/test/any-role", TestTokens.tabletAccount(UUID.randomUUID()).bearer()),
                "TABLET_IDENTITY_REQUIRED");
    }

    @Test
    void theDevelopmentClientDoesNotIdentifyATablet() throws Exception {
        // Hors du profil dev, ce client est même inconnu (401) ; en dev, voir DevProfileSecurityTests.
        mvc.perform(get("/api/test/driver")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.token("fidju-dev-cli", "DRIVER").bearer()))
                .andExpect(status().isUnauthorized());
    }

    // ---------------------------------------------------------------- 3. tablette non révoquée

    @Test
    void aRevokedTabletIsRefusedAtOnceForTokensAlreadyIssued() throws Exception {
        String driver = TestTokens.driverOn(TABLET).bearer();
        String account = TestTokens.tabletAccount(TABLET).bearer();
        call("/api/test/driver", driver).andExpect(status().isOk());

        TestTablets.revoke(jdbc, TABLET);

        // Mêmes jetons, toujours valides : refus dès la requête suivante, sans cache.
        expectRefusal(call("/api/test/driver", driver), "TABLET_REVOKED");
        expectRefusal(call("/api/test/any-role", account), "TABLET_REVOKED");
        // Le rôle de la route n'est contrôlé qu'ensuite : même une route refusée à DRIVER répond TABLET_REVOKED.
        expectRefusal(call("/api/test/admin", driver), "TABLET_REVOKED");
    }

    // ---------------------------------------------------------------- 4. rôles de la route

    @Test
    void theRolesOfTheRouteComeLast() throws Exception {
        expectRefusal(call("/api/test/admin", TestTokens.driverOn(TABLET).bearer()), "FORBIDDEN");
    }

    /**
     * Refus par défaut de {@code TABLET} (ADR 0040, point 5 ; C11) : parcourt toutes les routes de l'API réellement
     * enregistrées, y compris celles qui seront ajoutées, et les appelle avec le jeton du compte de service d'une tablette
     * de la flotte, qui passe les contrôles d'entrée. Toutes répondent {@code 403 FORBIDDEN}, avant toute lecture de la
     * requête, sauf celles de {@link #TABLET_ROUTES}.
     */
    @Test
    void theTabletRoleIsRefusedByDefaultOnEveryApiRoute() throws Exception {
        String bearer = TestTokens.tabletAccount(TABLET).bearer();
        Set<String> called = new TreeSet<>();
        List<String> violations = new ArrayList<>();
        for (RequestMappingHandlerMapping mapping : context.getBeansOfType(RequestMappingHandlerMapping.class).values()) {
            for (Map.Entry<RequestMappingInfo, HandlerMethod> entry : mapping.getHandlerMethods().entrySet()) {
                RequestMappingInfo info = entry.getKey();
                Set<RequestMethod> methods = info.getMethodsCondition().getMethods();
                for (String pattern : info.getPatternValues()) {
                    if (!pattern.startsWith("/api/")) {
                        continue;
                    }
                    String path = pattern.replaceAll("\\{[^}]+}", UUID.randomUUID().toString());
                    for (RequestMethod method : methods.isEmpty() ? Set.of(RequestMethod.GET) : methods) {
                        String route = method + " " + pattern;
                        called.add(route);
                        MockHttpServletResponse response = mvc.perform(request(HttpMethod.valueOf(method.name()), path)
                                        .header(HttpHeaders.AUTHORIZATION, bearer)
                                        .header("Idempotency-Key", UUID.randomUUID().toString())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{}"))
                                .andReturn()
                                .getResponse();
                        boolean refused = response.getStatus() == 403
                                && "FORBIDDEN".equals(JsonPath.read(response.getContentAsString(), "$.code"));
                        if (!refused && !TABLET_ROUTES.contains(route)) {
                            violations.add(route + " -> " + response.getStatus());
                        }
                    }
                }
            }
        }
        // Garde-fou : le parcours voit bien les routes du chauffeur et des positions.
        assertThat(called).contains("POST /api/v1/tracking/positions", "POST /api/v1/driver/shifts");
        assertThat(violations).as("Routes qui ne refusent pas TABLET").isEmpty();
    }

    // ---------------------------------------------------------------- journaux

    @Test
    void refusalsWriteNeitherTheTokenNorItsClaimsToTheLogs(CapturedOutput output) throws Exception {
        String subject = "sujet-reconnaissable-" + UUID.randomUUID();
        String revoked = TestTokens.driverOn(TABLET).subject(subject).encode();
        String unknown = TestTokens.token("fidju-driver-app", "DRIVER").subject(subject).encode();
        TestTablets.revoke(jdbc, TABLET);

        String body = expectRefusal(call("/api/test/driver", "Bearer " + revoked), "TABLET_REVOKED")
                .andReturn().getResponse().getContentAsString();
        expectRefusal(call("/api/test/driver", "Bearer " + unknown), "TABLET_IDENTITY_REQUIRED");

        assertThat(body).doesNotContain(subject).doesNotContain(TABLET.toString());
        assertThat(output.getAll()).doesNotContain(revoked).doesNotContain(unknown).doesNotContain(subject);
        // Le motif et la tablette sont journalisés, pour l'exploitation.
        assertThat(output.getAll()).contains("TABLET_REVOKED", TABLET.toString());
    }

    // ---------------------------------------------------------------- outils

    private ResultActions call(String path, String authorization) throws Exception {
        return mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, authorization));
    }

    private static ResultActions expectRefusal(ResultActions actions, String code) throws Exception {
        return actions.andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.type").value(
                        "https://fidju.sn/problems/" + code.toLowerCase(java.util.Locale.ROOT).replace('_', '-')))
                .andExpect(jsonPath("$.title").isString())
                .andExpect(jsonPath("$.detail").isString());
    }
}
