package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Planning des services (L1-DRV-04, partie 1) de bout en bout dans le cœur : jetons signés localement et contrôles réels
 * de la sécurité, contrôleur, idempotence, service, verrous, journal, module Flotte et vraie base PostgreSQL
 * (Testcontainers). L'horloge est réglable ; chaque test part de tables vides, avec quatre véhicules (deux actifs, un en
 * entretien, un sorti de la flotte).
 *
 * <p>Critères d'acceptation couverts : le gestionnaire crée un créneau (chauffeur, véhicule, début, fin), le modifie ou
 * l'annule ; un créneau qui chevauche un autre créneau du même chauffeur ou du même véhicule est refusé avec un message ;
 * le chauffeur connecté voit son planning ; chaque création, modification ou annulation est journalisée (qui, quand,
 * avant, après).
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class PlannedShiftApiIntegrationTests {

    private static final String PLANNED = "/api/v1/planned-shifts";
    private static final String MINE = "/api/v1/driver/planned-shifts";
    private static final String KEY = "Idempotency-Key";
    private static final String UUID_V7 = "[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[0-9a-f]{4}-[0-9a-f]{12}";

    /** 10 novembre 2026, 6 h UTC (6 h à Dakar). */
    private static final Instant NOW = Instant.parse("2026-11-10T06:00:00Z");

    /** Heure du cœur à laquelle sont planifiés les créneaux passés ou en cours à {@link #NOW}. */
    private static final Instant EARLIER = Instant.parse("2026-11-01T00:00:00Z");

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000006a1");
    private static final UUID V2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000006a2");
    private static final UUID V_MAINTENANCE = UUID.fromString("0190d0a0-0000-7000-8000-0000000006a3");
    private static final UUID V_RETIRED = UUID.fromString("0190d0a0-0000-7000-8000-0000000006a4");

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");
    private static final Set<String> MANAGE_ROLES = Set.of("FLEET_MANAGER", "ADMIN");
    private static final Set<String> DRIVER_ONLY = Set.of("DRIVER");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private SettableClock clock;

    /** Comptes de l'annuaire écrits par le test, supprimés après lui. */
    private final List<UUID> accounts = new ArrayList<>();

    /** Gestionnaire de flotte « Awa Diatta ». */
    private UUID manager;
    /** Chauffeur actif « Lamine Sagna ». */
    private UUID driverA;
    /** Chauffeur actif « Moussa Badji ». */
    private UUID driverB;

    @BeforeEach
    void emptyTables() {
        clock.set(NOW);
        deleteAll();
        insertVehicle(V1, "ZG-601", "T1", "ACTIVE");
        insertVehicle(V2, "ZG-602", null, "ACTIVE");
        insertVehicle(V_MAINTENANCE, "ZG-603", null, "MAINTENANCE");
        insertVehicle(V_RETIRED, "ZG-604", null, "RETIRED");
        accounts.clear();
        manager = insertAccount("Awa", "Diatta", "FLEET_MANAGER", true);
        driverA = insertDriver("Lamine", "Sagna", true);
        driverB = insertDriver("Moussa", "Badji", true);
        TestTablets.ensureRoleTablet(jdbc);
    }

    /** Les autres classes de test vident {@code vehicles} : aucun créneau ne doit rester derrière. */
    @AfterEach
    void removePlannedShifts() {
        deleteAll();
        for (UUID account : accounts) {
            jdbc.update("DELETE FROM fidju.user_driver_profiles WHERE user_id = ?", account);
            jdbc.update("DELETE FROM fidju.users WHERE id = ?", account);
        }
    }

    private void deleteAll() {
        jdbc.update("DELETE FROM fidju.planned_shift_changes");
        jdbc.update("DELETE FROM fidju.planned_shifts");
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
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
        String unknown = PLANNED + "/" + UUID.randomUUID();
        // Véhicule et créneau inconnus pour les écritures : rien n'est écrit, même pour un rôle autorisé.
        String createBody = body(UUID.randomUUID(), UUID.randomUUID(), "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z",
                null);
        return List.of(
                new Route("listPlannedShifts", HttpMethod.GET, PLANNED, null, MANAGE_ROLES),
                new Route("createPlannedShift", HttpMethod.POST, PLANNED, createBody, MANAGE_ROLES),
                new Route("getPlannedShift", HttpMethod.GET, unknown, null, MANAGE_ROLES),
                new Route("updatePlannedShift", HttpMethod.PATCH, unknown, "{\"note\":\"Marché\"}", MANAGE_ROLES),
                new Route("cancelPlannedShift", HttpMethod.POST, unknown + "/cancel", null, MANAGE_ROLES),
                new Route("listMyPlannedShifts", HttpMethod.GET, MINE, null, DRIVER_ONLY));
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
        assertPlannedShiftCount(0);
    }

    @ParameterizedTest(name = "{0} en {1}")
    @MethodSource("routesAndRoles")
    void everyRouteAcceptsExactlyTheRolesOfTheContract(Route route, String role) throws Exception {
        var response = mvc.perform(route.toRequest().header(HttpHeaders.AUTHORIZATION, bearer(role)))
                .andReturn()
                .getResponse();

        if (route.allowed().contains(role)) {
            // Listes : 200 ; écritures et lecture d'un créneau ou d'un véhicule inconnu : 404.
            assertThat(response.getStatus()).as("%s en %s", route, role).isIn(200, 404);
        } else {
            assertThat(response.getStatus()).as("%s en %s", route, role).isEqualTo(403);
            assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("FORBIDDEN");
        }
        assertPlannedShiftCount(0);
        assertJournalCount(0);
    }

    @Test
    void aCallerWhoseSubjectIsNotAnAccountIdentifierIsRefusedWithoutWriting() throws Exception {
        String managerBearer = TestTokens.token("fidju-backoffice", "FLEET_MANAGER").subject("gestionnaire-7").bearer();
        mvc.perform(post(PLANNED).header(HttpHeaders.AUTHORIZATION, managerBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(driverA, V1, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z", null)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("gestionnaire-7"))));
        String driverBearer = TestTokens.driverOn(TestTokens.ROLE_TABLET).subject("chauffeur-42").bearer();
        mvc.perform(get(MINE).header(HttpHeaders.AUTHORIZATION, driverBearer)).andExpect(status().isForbidden());
        assertPlannedShiftCount(0);
        assertJournalCount(0);
    }

    // ---------------------------------------------------------------- création (critère d'acceptation 1)

    @Test
    void theFleetManagerPlansASlotWithDriverVehicleStartAndEnd() throws Exception {
        String id = idOf(create(manager, "FLEET_MANAGER",
                        body(driverA, V1, "2026-11-10T08:00:00.123456Z", "2026-11-10T12:00:00Z", "Marché central"))
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(header().doesNotExist(ShiftIdempotency.REPLAYED_HEADER))
                .andExpect(jsonPath("$.id").value(matchesPattern(UUID_V7)))
                .andExpect(jsonPath("$.driverId").value(driverA.toString()))
                .andExpect(jsonPath("$.driverName").value("Lamine Sagna"))
                .andExpect(jsonPath("$.vehicle.id").value(V1.toString()))
                .andExpect(jsonPath("$.vehicle.plateNumber").value("ZG-601"))
                .andExpect(jsonPath("$.vehicle.fleetNumber").value("T1"))
                // Instant tronqué à la milliseconde (ADR 0015, point 2).
                .andExpect(jsonPath("$.startsAt").value("2026-11-10T08:00:00.123Z"))
                .andExpect(jsonPath("$.endsAt").value("2026-11-10T12:00:00Z"))
                .andExpect(jsonPath("$.status").value("PLANNED"))
                .andExpect(jsonPath("$.shiftId").value(nullValue()))
                .andExpect(jsonPath("$.note").value("Marché central"))
                .andExpect(jsonPath("$.createdBy.userId").value(manager.toString()))
                .andExpect(jsonPath("$.createdBy.role").value("FLEET_MANAGER"))
                .andExpect(jsonPath("$.createdBy.displayName").value("Awa Diatta"))
                // Ni numéro de téléphone ni matricule dans la vue.
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("+22170"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("MAT-P"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("PERMIS"))))
                .andExpect(jsonPath("$.createdAt").value("2026-11-10T06:00:00Z")));

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT driver_id, vehicle_id, status, created_by_id, created_by_role FROM fidju.planned_shifts"
                        + " WHERE id = ?::uuid",
                id);
        assertThat(row).containsEntry("driver_id", driverA).containsEntry("vehicle_id", V1)
                .containsEntry("status", "PLANNED").containsEntry("created_by_id", manager)
                .containsEntry("created_by_role", "FLEET_MANAGER");

        asManager(get(PLANNED + "/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.note").value("Marché central"))
                .andExpect(jsonPath("$.driverName").value("Lamine Sagna"))
                .andExpect(jsonPath("$.createdBy.displayName").value("Awa Diatta"));
    }

    @Test
    void theAdministratorMayPlanToo() throws Exception {
        UUID admin = insertAccount("Fatou", "Sané", "ADMIN", true);
        create(admin, "ADMIN", body(driverA, V1, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z", null))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.createdBy.userId").value(admin.toString()))
                .andExpect(jsonPath("$.createdBy.role").value("ADMIN"))
                .andExpect(jsonPath("$.createdBy.displayName").value("Fatou Sané"))
                .andExpect(jsonPath("$.note").value(nullValue()));
    }

    /** Auteur absent de l'annuaire (compte Keycloak sans fiche locale) : le créneau est écrit, sans nom d'auteur. */
    @Test
    void anAuthorUnknownToTheDirectoryHasNoDisplayName() throws Exception {
        UUID stranger = UUID.randomUUID();
        create(stranger, "FLEET_MANAGER", body(driverA, V1, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z", null))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.driverName").value("Lamine Sagna"))
                .andExpect(jsonPath("$.createdBy.userId").value(stranger.toString()))
                .andExpect(jsonPath("$.createdBy.displayName").value(nullValue()));
    }

    /**
     * Revue de conformité C6 : un créneau historique dont le « chauffeur » est un passager ou un compte back-office sans
     * rôle {@code DRIVER} n'affiche pas son nom ; un auteur passager seul n'a pas de nom, un auteur du personnel en a
     * un. Vrai pour la lecture d'un créneau comme pour la liste.
     */
    @Test
    void historicSlotsShowNamesOnlyForDriverAccountsAndStaffAuthors() throws Exception {
        UUID passenger = insertAccount("Binta", "Coly", "PASSENGER", true);
        UUID operator = insertAccount("Khady", "Faye", "OPERATOR", true);
        String passengerSlot = insertPlannedSlot(passenger, V1, "2026-11-10T08:00:00Z", "2026-11-10T10:00:00Z",
                passenger);
        String managerSlot = insertPlannedSlot(manager, V2, "2026-11-10T09:00:00Z", "2026-11-10T11:00:00Z",
                operator);

        asManager(get(PLANNED + "/" + passengerSlot))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.driverId").value(passenger.toString()))
                .andExpect(jsonPath("$.driverName").value(nullValue()))
                .andExpect(jsonPath("$.createdBy.userId").value(passenger.toString()))
                .andExpect(jsonPath("$.createdBy.displayName").value(nullValue()))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("Coly"))));
        asManager(get(PLANNED + "/" + managerSlot))
                .andExpect(jsonPath("$.driverName").value(nullValue()))
                .andExpect(jsonPath("$.createdBy.displayName").value("Khady Faye"))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("Diatta"))));
        asManager(get(PLANNED))
                .andExpect(jsonPath("$.items[*].id").value(contains(passengerSlot, managerSlot)))
                .andExpect(jsonPath("$.items[0].driverName").value(nullValue()))
                .andExpect(jsonPath("$.items[0].createdBy.displayName").value(nullValue()))
                .andExpect(jsonPath("$.items[1].driverName").value(nullValue()))
                .andExpect(jsonPath("$.items[1].createdBy.displayName").value("Khady Faye"))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("Coly"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("Diatta"))));
    }

    // ---------------------------------------------------------------- chauffeur vérifié (issue #149)

    /**
     * Description de {@code createPlannedShift} : chauffeur inconnu, ou identifiant qui n'est pas celui d'un compte
     * chauffeur (passager, compte back-office, chauffeur sans profil), {@code 404 RESOURCE_NOT_FOUND} sans distinguer
     * ces cas ; chauffeur désactivé, {@code 409 DRIVER_NOT_AVAILABLE}. Rien n'est écrit.
     */
    @Test
    void anUnknownOrNonDriverOrDisabledDriverIsRefusedAtCreation() throws Exception {
        UUID passenger = insertAccount("Binta", "Coly", "PASSENGER", true);
        UUID withoutProfile = insertAccount("Ousmane", "Diédhiou", "DRIVER", true);
        UUID disabled = insertDriver("Ibrahima", "Manga", false);

        for (UUID notADriver : List.of(UUID.randomUUID(), passenger, manager, withoutProfile)) {
            expectProblem(create(manager, "FLEET_MANAGER",
                            body(notADriver, V1, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z", null)),
                    404, "RESOURCE_NOT_FOUND")
                    .andExpect(jsonPath("$.detail").value("Chauffeur inconnu."))
                    // Aucun nom du compte visé n'apparaît dans le refus.
                    .andExpect(content().string(org.hamcrest.Matchers.not(containsString("Coly"))))
                    .andExpect(content().string(org.hamcrest.Matchers.not(containsString("Diatta"))))
                    .andExpect(content().string(org.hamcrest.Matchers.not(containsString("dhiou"))))
                    .andExpect(content().string(org.hamcrest.Matchers.not(containsString("Ousmane"))));
        }
        expectProblem(create(manager, "FLEET_MANAGER",
                        body(disabled, V1, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z", null)),
                409, "DRIVER_NOT_AVAILABLE")
                .andExpect(jsonPath("$.title").value("Chauffeur non disponible"))
                .andExpect(jsonPath("$.detail").value(containsString("désactivé")))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("Manga"))));
        assertPlannedShiftCount(0);
        assertJournalCount(0);
    }

    /** Le chauffeur est contrôlé après le début dans le passé et avant le véhicule. */
    @Test
    void theDriverIsCheckedAfterTheStartAndBeforeTheVehicle() throws Exception {
        UUID disabled = insertDriver("Ibrahima", "Manga", false);
        expectProblem(create(manager, "FLEET_MANAGER",
                        body(UUID.randomUUID(), V1, "2026-11-10T05:00:00Z", "2026-11-10T10:00:00Z", null)),
                422, "PLANNED_SHIFT_START_IN_PAST");
        expectProblem(create(manager, "FLEET_MANAGER",
                        body(UUID.randomUUID(), UUID.randomUUID(), "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z",
                                null)),
                404, "RESOURCE_NOT_FOUND")
                .andExpect(jsonPath("$.detail").value("Chauffeur inconnu."));
        expectProblem(create(manager, "FLEET_MANAGER",
                        body(disabled, V_RETIRED, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z", null)),
                409, "DRIVER_NOT_AVAILABLE");
        assertPlannedShiftCount(0);
    }

    @Test
    void aDriverRefusalIsStoredWithItsKeyAndReplayed() throws Exception {
        UUID disabled = insertDriver("Ibrahima", "Manga", false);
        UUID key = UUID.randomUUID();
        String json = body(disabled, V1, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z", null);
        expectProblem(createWithKey(key, json), 409, "DRIVER_NOT_AVAILABLE")
                .andExpect(header().doesNotExist(ShiftIdempotency.REPLAYED_HEADER));
        // Le chauffeur réactivé entre-temps ne change rien au renvoi de la même requête : réponse mémorisée.
        jdbc.update("UPDATE fidju.users SET enabled = true WHERE id = ?", disabled);
        expectProblem(createWithKey(key, json), 409, "DRIVER_NOT_AVAILABLE")
                .andExpect(header().string(ShiftIdempotency.REPLAYED_HEADER, "true"));
        assertPlannedShiftCount(0);
        // Une nouvelle clé est traitée : le chauffeur, actif, reçoit le créneau.
        createWithKey(UUID.randomUUID(), json)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.driverName").value("Ibrahima Manga"));
    }

    /** Nouveau chauffeur d'un créneau modifié : mêmes refus qu'à la création, et le créneau reste inchangé. */
    @Test
    void anUnknownOrNonDriverOrDisabledNewDriverIsRefusedAtUpdate() throws Exception {
        String id = createdId(driverA, V1, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z");
        UUID passenger = insertAccount("Binta", "Coly", "PASSENGER", true);
        UUID disabled = insertDriver("Ibrahima", "Manga", false);

        for (UUID notADriver : List.of(UUID.randomUUID(), passenger, manager)) {
            expectProblem(patchJson(id, "{\"driverId\":\"" + notADriver + "\"}"), 404, "RESOURCE_NOT_FOUND")
                    .andExpect(jsonPath("$.detail").value("Chauffeur inconnu."));
        }
        expectProblem(patchJson(id, "{\"driverId\":\"" + disabled + "\",\"note\":\"Gare\"}"), 409,
                        "DRIVER_NOT_AVAILABLE")
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("Manga"))));

        asManager(get(PLANNED + "/" + id))
                .andExpect(jsonPath("$.driverId").value(driverA.toString()))
                .andExpect(jsonPath("$.driverName").value("Lamine Sagna"))
                .andExpect(jsonPath("$.note").value(nullValue()));
        assertThat(journal(id)).hasSize(1);
    }

    @Test
    void anUpdateDriverRefusalIsStoredWithItsKeyAndReplayed() throws Exception {
        String id = createdId(driverA, V1, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z");
        UUID disabled = insertDriver("Ibrahima", "Manga", false);
        UUID key = UUID.randomUUID();
        for (int i = 0; i < 2; i++) {
            ResultActions result = expectProblem(
                    asManager(patch(PLANNED + "/" + id).header(KEY, key.toString())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"driverId\":\"" + disabled + "\"}")),
                    409,
                    "DRIVER_NOT_AVAILABLE");
            if (i == 1) {
                result.andExpect(header().string(ShiftIdempotency.REPLAYED_HEADER, "true"));
            }
        }
        assertThat(journal(id)).hasSize(1);
    }

    /**
     * Chauffeur inchangé désactivé après la planification : le contrat ne prévoit aucun refus à la modification
     * (question ouverte de l'issue #149). Le créneau reste modifiable et annulable, comme pour un véhicule sorti de la
     * flotte après coup ; la lecture le montre avec le nom du chauffeur.
     */
    @Test
    void aSlotWhoseUnchangedDriverWasDisabledSinceStaysEditable() throws Exception {
        String id = createdId(driverA, V1, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z");
        jdbc.update("UPDATE fidju.users SET enabled = false WHERE id = ?", driverA);

        asManager(get(PLANNED + "/" + id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.driverName").value("Lamine Sagna"));
        patchJson(id, "{\"note\":\"Gare\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.driverName").value("Lamine Sagna"));
        // Le même chauffeur renvoyé dans le corps n'est pas un changement de chauffeur.
        patchJson(id, "{\"driverId\":\"" + driverA + "\",\"note\":\"Marché\"}").andExpect(status().isOk());
        // Il peut être remplacé par un chauffeur actif.
        patchJson(id, "{\"driverId\":\"" + driverB + "\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.driverName").value("Moussa Badji"));
        assertThat(journal(id)).extracting(row -> row.get("action"))
                .containsExactly("CREATED", "UPDATED", "UPDATED", "UPDATED");
    }

    static Stream<Arguments> invalidCreations() {
        UUID d = UUID.fromString("5d1f0a8e-0000-4000-8000-0000000006d1");
        return Stream.of(
                Arguments.of("{\"vehicleId\":\"" + V1 + "\",\"startsAt\":\"2026-11-10T08:00:00Z\","
                        + "\"endsAt\":\"2026-11-10T12:00:00Z\"}", "driverId"),
                Arguments.of("{\"driverId\":\"" + d + "\",\"startsAt\":\"2026-11-10T08:00:00Z\","
                        + "\"endsAt\":\"2026-11-10T12:00:00Z\"}", "vehicleId"),
                Arguments.of("{\"driverId\":\"" + d + "\",\"vehicleId\":\"" + V1 + "\","
                        + "\"endsAt\":\"2026-11-10T12:00:00Z\"}", "startsAt"),
                Arguments.of("{\"driverId\":\"" + d + "\",\"vehicleId\":\"" + V1 + "\","
                        + "\"startsAt\":\"2026-11-10T08:00:00Z\"}", "endsAt"),
                // Fin égale au début, puis avant le début.
                Arguments.of(body(d, V1, "2026-11-10T08:00:00Z", "2026-11-10T08:00:00Z", null), "endsAt"),
                Arguments.of(body(d, V1, "2026-11-10T12:00:00Z", "2026-11-10T08:00:00Z", null), "endsAt"),
                // Date sans fuseau (ADR 0015, point 4), identifiant qui n'est pas un UUID.
                Arguments.of(body(d, V1, "2026-11-10T08:00:00", "2026-11-10T12:00:00Z", null), "startsAt"),
                Arguments.of("{\"driverId\":\"chauffeur\",\"vehicleId\":\"" + V1 + "\","
                        + "\"startsAt\":\"2026-11-10T08:00:00Z\",\"endsAt\":\"2026-11-10T12:00:00Z\"}", "driverId"),
                Arguments.of(body(d, V1, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z", "a".repeat(501)), "note"));
    }

    @ParameterizedTest
    @MethodSource("invalidCreations")
    void anInvalidCreationIsRefusedOnItsField(String json, String field) throws Exception {
        expectProblem(create(manager, "FLEET_MANAGER", json), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value(field));
        assertPlannedShiftCount(0);
        assertJournalCount(0);
    }

    /** ADR 0038, point 1 : un créneau ne se crée que dans le futur, par rapport à l'heure du cœur. */
    @Test
    void aSlotStartingAtOrBeforeTheCoreTimeIsRefused() throws Exception {
        // Heure exacte du cœur (6 h), début passé, créneau en cours, créneau entièrement passé.
        for (String[] period : new String[][] {
            {"2026-11-10T06:00:00Z", "2026-11-10T10:00:00Z"},
            {"2026-11-10T06:00:00.000999Z", "2026-11-10T10:00:00Z"},
            {"2026-11-10T05:00:00Z", "2026-11-10T10:00:00Z"},
            {"2026-11-09T08:00:00Z", "2026-11-09T12:00:00Z"}
        }) {
            expectProblem(create(manager, "FLEET_MANAGER", body(driverA, V1, period[0], period[1], null)),
                            422, "PLANNED_SHIFT_START_IN_PAST")
                    .andExpect(jsonPath("$.title").value("Début de créneau dans le passé"))
                    .andExpect(jsonPath("$.instance").value(PLANNED));
        }
        // Le refus passe avant le véhicule inconnu.
        expectProblem(create(manager, "FLEET_MANAGER",
                        body(driverA, UUID.randomUUID(), "2026-11-10T05:00:00Z", "2026-11-10T10:00:00Z", null)),
                422, "PLANNED_SHIFT_START_IN_PAST");
        assertPlannedShiftCount(0);
        assertJournalCount(0);

        // Une milliseconde après l'heure du cœur : accepté.
        create(manager, "FLEET_MANAGER", body(driverA, V1, "2026-11-10T06:00:00.001Z", "2026-11-10T10:00:00Z", null))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.startsAt").value("2026-11-10T06:00:00.001Z"));
    }

    @Test
    void aStartInThePastIsStoredWithItsKeyAndReplayed() throws Exception {
        UUID key = UUID.randomUUID();
        String json = body(driverA, V1, "2026-11-10T05:00:00Z", "2026-11-10T10:00:00Z", null);
        expectProblem(createWithKey(key, json), 422, "PLANNED_SHIFT_START_IN_PAST");
        expectProblem(createWithKey(key, json), 422, "PLANNED_SHIFT_START_IN_PAST")
                .andExpect(header().string(ShiftIdempotency.REPLAYED_HEADER, "true"));
        assertPlannedShiftCount(0);
    }

    @Test
    void anUnknownOrRetiredVehicleIsRefusedButAVehicleInMaintenanceIsNot() throws Exception {
        expectProblem(create(manager, "FLEET_MANAGER",
                        body(driverA, UUID.randomUUID(), "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z", null)),
                404, "RESOURCE_NOT_FOUND");
        expectProblem(create(manager, "FLEET_MANAGER",
                        body(driverA, V_RETIRED, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z", null)),
                409, "VEHICLE_NOT_AVAILABLE");
        assertPlannedShiftCount(0);
        // Véhicule en entretien : aucun refus prévu par le contrat (question ouverte de L1-DRV-04).
        create(manager, "FLEET_MANAGER",
                        body(driverA, V_MAINTENANCE, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z", null))
                .andExpect(status().isCreated());
    }

    // ---------------------------------------------------------------- chevauchement (critère d'acceptation 2)

    @Test
    void aSlotOverlappingAnotherSlotOfTheSameDriverIsRefusedWithAMessage() throws Exception {
        createdId(driverA, V1, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z");

        expectProblem(create(manager, "FLEET_MANAGER",
                        body(driverA, V2, "2026-11-10T11:00:00Z", "2026-11-10T14:00:00Z", null)),
                409, "PLANNED_SHIFT_CONFLICT")
                .andExpect(jsonPath("$.title").value("Créneau en conflit avec le planning"))
                .andExpect(jsonPath("$.detail").value(containsString("même chauffeur")));
        // Créneau inclus dans l'autre, puis créneau qui l'englobe.
        expectProblem(create(manager, "FLEET_MANAGER",
                        body(driverA, V2, "2026-11-10T09:00:00Z", "2026-11-10T10:00:00Z", null)),
                409, "PLANNED_SHIFT_CONFLICT");
        expectProblem(create(manager, "FLEET_MANAGER",
                        body(driverA, V2, "2026-11-10T07:00:00Z", "2026-11-10T13:00:00Z", null)),
                409, "PLANNED_SHIFT_CONFLICT");
        assertPlannedShiftCount(1);
        assertJournalCount(1);
    }

    @Test
    void aSlotOverlappingAnotherSlotOfTheSameVehicleIsRefusedWithAMessage() throws Exception {
        createdId(driverA, V1, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z");

        expectProblem(create(manager, "FLEET_MANAGER",
                        body(driverB, V1, "2026-11-10T07:00:00Z", "2026-11-10T08:00:00.001Z", null)),
                409, "PLANNED_SHIFT_CONFLICT")
                .andExpect(jsonPath("$.detail").value(containsString("même véhicule")));
        assertPlannedShiftCount(1);
    }

    @Test
    void consecutiveSlotsAndSlotsOverlappingACancelledOneAreAccepted() throws Exception {
        String first = createdId(driverA, V1, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z");
        // Le créneau suivant commence à la fin du premier : pas de chevauchement (bornes de fin exclues).
        createdId(driverA, V1, "2026-11-10T12:00:00Z", "2026-11-10T16:00:00Z");
        createdId(driverB, V2, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z");

        asManager(post(PLANNED + "/" + first + "/cancel")).andExpect(status().isOk());
        createdId(driverA, V1, "2026-11-10T09:00:00Z", "2026-11-10T11:00:00Z");
        assertPlannedShiftCount(4);
    }

    /**
     * Deux créations concurrentes pour le même chauffeur, sur deux véhicules : une autre session tient le verrou du
     * chauffeur, si bien que les deux requêtes attendent à la même étape ; libérées, elles passent l'une après l'autre
     * et la seconde voit le créneau de la première.
     */
    @Test
    void concurrentOverlappingSlotsOfTheSameDriverAreSerialized() throws Exception {
        long driverKey = PlannedShiftLocks.driverKey(driverA);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try (Connection other = DriverManager.getConnection(
                TestDatabase.container().getJdbcUrl(), TestDatabase.APP_USER, TestDatabase.APP_PASSWORD)) {
            execute(other, "SELECT pg_advisory_lock(?)", driverKey);
            List<Callable<MvcResult>> calls = List.of(
                    () -> {
                        start.await();
                        return create(manager, "FLEET_MANAGER",
                                body(driverA, V1, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z", null)).andReturn();
                    },
                    () -> {
                        start.await();
                        return create(manager, "FLEET_MANAGER",
                                body(driverA, V2, "2026-11-10T10:00:00Z", "2026-11-10T14:00:00Z", null)).andReturn();
                    });
            List<Future<MvcResult>> futures = new ArrayList<>();
            for (Callable<MvcResult> call : calls) {
                futures.add(pool.submit(call));
            }
            start.countDown();
            awaitWaitingAdvisoryLocks(other, 2);
            execute(other, "SELECT pg_advisory_unlock(?)", driverKey);

            List<Integer> statuses = new ArrayList<>();
            for (Future<MvcResult> future : futures) {
                statuses.add(future.get().getResponse().getStatus());
            }
            assertThat(statuses).containsExactlyInAnyOrder(201, 409);
        } finally {
            pool.shutdownNow();
        }
        assertPlannedShiftCount(1);
        assertJournalCount(1);
    }

    @Test
    void concurrentOverlappingSlotsOfTheSameVehicleAreSerialized() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Callable<MvcResult>> calls = List.of(
                    () -> {
                        start.await();
                        return create(manager, "FLEET_MANAGER",
                                body(driverA, V1, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z", null)).andReturn();
                    },
                    () -> {
                        start.await();
                        return create(manager, "ADMIN",
                                body(driverB, V1, "2026-11-10T10:00:00Z", "2026-11-10T14:00:00Z", null)).andReturn();
                    });
            List<Future<MvcResult>> futures = new ArrayList<>();
            for (Callable<MvcResult> call : calls) {
                futures.add(pool.submit(call));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<MvcResult> future : futures) {
                statuses.add(future.get().getResponse().getStatus());
            }
            assertThat(statuses).containsExactlyInAnyOrder(201, 409);
        } finally {
            pool.shutdownNow();
        }
        assertPlannedShiftCount(1);
    }

    // ---------------------------------------------------------------- modification

    @Test
    void theFleetManagerReschedulesAnUpcomingSlotAndTheChangeIsJournaled() throws Exception {
        String id = createdId(driverA, V1, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z");
        UUID other = UUID.randomUUID();
        clock.set(NOW.plusSeconds(60));

        asRole(other, "ADMIN", patch(PLANNED + "/" + id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"driverId\":\"" + driverB + "\",\"vehicleId\":\"" + V2 + "\","
                                + "\"startsAt\":\"2026-11-10T09:00:00Z\",\"endsAt\":\"2026-11-10T13:00:00Z\","
                                + "\"note\":\"Gare routière\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.driverId").value(driverB.toString()))
                .andExpect(jsonPath("$.driverName").value("Moussa Badji"))
                .andExpect(jsonPath("$.createdBy.displayName").value("Awa Diatta"))
                .andExpect(jsonPath("$.vehicle.id").value(V2.toString()))
                .andExpect(jsonPath("$.vehicle.plateNumber").value("ZG-602"))
                .andExpect(jsonPath("$.startsAt").value("2026-11-10T09:00:00Z"))
                .andExpect(jsonPath("$.endsAt").value("2026-11-10T13:00:00Z"))
                .andExpect(jsonPath("$.note").value("Gare routière"))
                .andExpect(jsonPath("$.status").value("PLANNED"))
                // L'auteur du créneau reste son créateur.
                .andExpect(jsonPath("$.createdBy.userId").value(manager.toString()));

        List<Map<String, Object>> journal = journal(id);
        assertThat(journal).hasSize(2);
        Map<String, Object> update = journal.get(1);
        assertThat(update).containsEntry("action", "UPDATED").containsEntry("actor_id", other)
                .containsEntry("actor_role", "ADMIN");
        assertThat(update.get("occurred_at").toString()).isEqualTo("2026-11-10T06:01:00Z");
        String before = (String) update.get("before_state");
        String after = (String) update.get("after_state");
        assertThat((String) JsonPath.read(before, "$.driverId")).isEqualTo(driverA.toString());
        assertThat((String) JsonPath.read(before, "$.vehicleId")).isEqualTo(V1.toString());
        assertThat((String) JsonPath.read(before, "$.startsAt")).isEqualTo("2026-11-10T08:00:00Z");
        assertThat((String) JsonPath.read(before, "$.endsAt")).isEqualTo("2026-11-10T12:00:00Z");
        assertThat((String) JsonPath.read(after, "$.driverId")).isEqualTo(driverB.toString());
        assertThat((String) JsonPath.read(after, "$.vehicleId")).isEqualTo(V2.toString());
        assertThat((String) JsonPath.read(after, "$.startsAt")).isEqualTo("2026-11-10T09:00:00Z");
        assertThat((String) JsonPath.read(after, "$.endsAt")).isEqualTo("2026-11-10T13:00:00Z");
        assertThat((String) JsonPath.read(after, "$.status")).isEqualTo("PLANNED");
        // ADR 0038, point 3 : jamais le texte de la note, seulement l'indicateur « note modifiée ».
        assertThat(before).doesNotContain("\"note\"");
        assertThat(after).doesNotContain("\"note\"").doesNotContain("Gare routière");
        assertThat(update).containsEntry("note_changed", true);
        assertThat(journal.get(0)).containsEntry("note_changed", false);
    }

    @Test
    void theJournalNeverRecordsTheNoteTextAndFlagsOnlyUpdatesThatChangeIt() throws Exception {
        String id = idOf(create(manager, "FLEET_MANAGER",
                body(driverA, V1, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z", "Note confidentielle 91")));
        patchJson(id, "{\"endsAt\":\"2026-11-10T13:00:00Z\"}").andExpect(status().isOk());
        // La note reste sur le créneau lui-même.
        patchJson(id, "{\"note\":\"Note confidentielle 92\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.note").value("Note confidentielle 92"));
        patchJson(id, "{\"note\":null}").andExpect(status().isOk());
        asManager(post(PLANNED + "/" + id + "/cancel")).andExpect(status().isOk());

        List<Map<String, Object>> journal = journal(id);
        assertThat(journal).extracting(row -> row.get("action"))
                .containsExactly("CREATED", "UPDATED", "UPDATED", "UPDATED", "CANCELLED");
        assertThat(journal).extracting(row -> row.get("note_changed"))
                .containsExactly(false, false, true, true, false);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.planned_shift_changes WHERE before_state::text LIKE '%note%'"
                                + " OR after_state::text LIKE '%note%' OR before_state::text LIKE '%confidentielle%'"
                                + " OR after_state::text LIKE '%confidentielle%'",
                        Integer.class))
                .isZero();
    }

    @Test
    void onlyTheFieldsSentAreChangedAndANullNoteIsCleared() throws Exception {
        String id = idOf(create(manager, "FLEET_MANAGER",
                body(driverA, V1, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z", "Marché")));

        patchJson(id, "{\"endsAt\":\"2026-11-10T13:00:00Z\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.startsAt").value("2026-11-10T08:00:00Z"))
                .andExpect(jsonPath("$.endsAt").value("2026-11-10T13:00:00Z"))
                .andExpect(jsonPath("$.note").value("Marché"));
        patchJson(id, "{\"note\":null}").andExpect(status().isOk()).andExpect(jsonPath("$.note").value(nullValue()));
        // Même valeur : rien ne change, rien n'est journalisé.
        patchJson(id, "{\"startsAt\":\"2026-11-10T08:00:00Z\"}").andExpect(status().isOk());
        assertThat(journal(id)).extracting(row -> row.get("action")).containsExactly("CREATED", "UPDATED", "UPDATED");
    }

    @Test
    void aSlotMayBeMovedWithinItsOwnPeriodButNotOntoAnotherSlot() throws Exception {
        String id = createdId(driverA, V1, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z");
        createdId(driverA, V2, "2026-11-10T14:00:00Z", "2026-11-10T18:00:00Z");
        createdId(driverB, V2, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z");

        // Le créneau ne se chevauche pas lui-même.
        patchJson(id, "{\"startsAt\":\"2026-11-10T09:00:00Z\"}").andExpect(status().isOk());
        expectProblem(patchJson(id, "{\"endsAt\":\"2026-11-10T15:00:00Z\"}"), 409, "PLANNED_SHIFT_CONFLICT")
                .andExpect(jsonPath("$.detail").value(containsString("même chauffeur")));
        expectProblem(patchJson(id, "{\"vehicleId\":\"" + V2 + "\"}"), 409, "PLANNED_SHIFT_CONFLICT")
                .andExpect(jsonPath("$.detail").value(containsString("même véhicule")));
        asManager(get(PLANNED + "/" + id))
                .andExpect(jsonPath("$.vehicle.id").value(V1.toString()))
                .andExpect(jsonPath("$.endsAt").value("2026-11-10T12:00:00Z"));
        assertThat(journal(id)).hasSize(2);
    }

    static Stream<Arguments> invalidUpdates() {
        return Stream.of(
                Arguments.of("{}", null),
                Arguments.of("{\"driverId\":null}", "driverId"),
                Arguments.of("{\"vehicleId\":null}", "vehicleId"),
                Arguments.of("{\"startsAt\":null}", "startsAt"),
                Arguments.of("{\"endsAt\":null}", "endsAt"),
                Arguments.of("{\"startsAt\":\"2026-11-10T13:00:00Z\",\"endsAt\":\"2026-11-10T13:00:00Z\"}", "endsAt"),
                // La période résultante est contrôlée avec la valeur enregistrée de l'autre borne.
                Arguments.of("{\"startsAt\":\"2026-11-10T12:00:00Z\"}", "startsAt"),
                Arguments.of("{\"endsAt\":\"2026-11-10T07:00:00Z\"}", "endsAt"),
                Arguments.of("{\"note\":\"" + "a".repeat(501) + "\"}", "note"),
                Arguments.of("{\"startsAt\":\"demain\"}", "startsAt"));
    }

    @ParameterizedTest
    @MethodSource("invalidUpdates")
    void anInvalidUpdateIsRefused(String json, String field) throws Exception {
        String id = createdId(driverA, V1, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z");
        ResultActions result = expectProblem(patchJson(id, json), 400, "VALIDATION_ERROR");
        if (field != null) {
            result.andExpect(jsonPath("$.errors[0].field").value(field));
        }
        assertThat(journal(id)).hasSize(1);
    }

    @Test
    void anUnknownSlotOrVehicleIsNotFoundAndARetiredVehicleIsRefused() throws Exception {
        String id = createdId(driverA, V1, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z");
        expectProblem(patchJson(UUID.randomUUID().toString(), "{\"note\":\"x\"}"), 404, "RESOURCE_NOT_FOUND");
        expectProblem(patchJson("pas-un-uuid", "{\"note\":\"x\"}"), 404, "RESOURCE_NOT_FOUND");
        expectProblem(patchJson(id, "{\"vehicleId\":\"" + UUID.randomUUID() + "\"}"), 404, "RESOURCE_NOT_FOUND");
        expectProblem(patchJson(id, "{\"vehicleId\":\"" + V_RETIRED + "\"}"), 409, "VEHICLE_NOT_AVAILABLE");
        assertThat(journal(id)).hasSize(1);
    }

    @Test
    void aCancelledSlotOrASlotWithAShiftIsNotEditable() throws Exception {
        String cancelled = createdId(driverA, V1, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z");
        asManager(post(PLANNED + "/" + cancelled + "/cancel")).andExpect(status().isOk());
        expectProblem(patchJson(cancelled, "{\"note\":\"x\"}"), 409, "PLANNED_SHIFT_NOT_EDITABLE")
                .andExpect(jsonPath("$.detail").value(containsString("annulé")));

        String started = insertStartedSlot(driverB, V2);
        expectProblem(patchJson(started, "{\"note\":\"x\"}"), 409, "PLANNED_SHIFT_NOT_EDITABLE")
                .andExpect(jsonPath("$.detail").value(containsString("service")));
        expectProblem(asManager(post(PLANNED + "/" + started + "/cancel")), 409, "PLANNED_SHIFT_NOT_EDITABLE");
        asManager(get(PLANNED + "/" + started))
                .andExpect(jsonPath("$.status").value("STARTED"))
                .andExpect(jsonPath("$.shiftId").value(notNullValue()));
    }

    /** ADR 0038, point 1 : un créneau commencé (début atteint) ou passé (exposé MISSED) n'est plus modifiable. */
    @Test
    void aSlotWhoseStartIsReachedOrPassedIsNotEditable() throws Exception {
        String id = createdId(driverA, V1, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z");

        // Début atteint à l'heure exacte, puis créneau en cours.
        for (String now : List.of("2026-11-10T08:00:00Z", "2026-11-10T10:00:00Z")) {
            clock.set(Instant.parse(now));
            asManager(get(PLANNED + "/" + id)).andExpect(jsonPath("$.status").value("PLANNED"));
            expectProblem(patchJson(id, "{\"note\":\"Absent\"}"), 409, "PLANNED_SHIFT_NOT_EDITABLE")
                    .andExpect(jsonPath("$.detail").value(containsString("début de ce créneau est atteint")));
            expectProblem(asManager(post(PLANNED + "/" + id + "/cancel")), 409, "PLANNED_SHIFT_NOT_EDITABLE");
        }
        // Créneau passé sans service : exposé MISSED, refusé de même.
        clock.set(Instant.parse("2026-11-10T12:00:00Z"));
        asManager(get(PLANNED + "/" + id)).andExpect(jsonPath("$.status").value("MISSED"));
        expectProblem(patchJson(id, "{\"note\":\"Absent\"}"), 409, "PLANNED_SHIFT_NOT_EDITABLE");
        expectProblem(asManager(post(PLANNED + "/" + id + "/cancel")), 409, "PLANNED_SHIFT_NOT_EDITABLE");

        asManager(get(PLANNED + "/" + id)).andExpect(jsonPath("$.note").value(nullValue()));
        assertThat(journal(id)).hasSize(1);
    }

    /** Une milliseconde avant son début, le créneau est encore à venir : il se modifie et s'annule. */
    @Test
    void aSlotIsEditableUntilTheMillisecondBeforeItsStart() throws Exception {
        String id = createdId(driverA, V1, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z");
        clock.set(Instant.parse("2026-11-10T07:59:59.999Z"));
        patchJson(id, "{\"note\":\"Retard\"}").andExpect(status().isOk());
        asManager(post(PLANNED + "/" + id + "/cancel")).andExpect(status().isOk());
        assertThat(journal(id)).extracting(row -> row.get("action")).containsExactly("CREATED", "UPDATED", "CANCELLED");
    }

    /** Le contrat contrôle le statut du créneau avant le corps : 409, pas 400, pour un créneau qui n'est plus à venir. */
    @ParameterizedTest
    @MethodSource("invalidUpdates")
    void aSlotThatIsNoLongerUpcomingIsRefusedBeforeTheBodyIsChecked(String json, String field) throws Exception {
        String started = createdId(driverA, V1, "2026-11-10T07:00:00Z", "2026-11-10T09:00:00Z");
        String cancelled = createdId(driverB, V2, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z");
        asManager(post(PLANNED + "/" + cancelled + "/cancel")).andExpect(status().isOk());
        String withShift = insertStartedSlot(driverA, V2);
        clock.set(Instant.parse("2026-11-10T07:30:00Z"));

        for (String id : List.of(started, cancelled, withShift)) {
            expectProblem(patchJson(id, json), 409, "PLANNED_SHIFT_NOT_EDITABLE");
        }
        assertJournalCount(3);
    }

    @Test
    void anAbsentOrNonObjectBodyIsRefusedAfterTheSlotStatus() throws Exception {
        String started = createdId(driverA, V1, "2026-11-10T07:00:00Z", "2026-11-10T09:00:00Z");
        String upcoming = createdId(driverB, V2, "2026-11-11T08:00:00Z", "2026-11-11T12:00:00Z");
        clock.set(Instant.parse("2026-11-10T07:30:00Z"));

        for (String json : List.of("[]", "null", "\"note\"")) {
            expectProblem(patchJson(started, json), 409, "PLANNED_SHIFT_NOT_EDITABLE");
            expectProblem(patchJson(upcoming, json), 400, "VALIDATION_ERROR")
                    .andExpect(jsonPath("$.detail").value(containsString("un objet JSON est attendu")));
        }
        expectProblem(asManager(patch(PLANNED + "/" + started).contentType(MediaType.APPLICATION_JSON)), 409,
                "PLANNED_SHIFT_NOT_EDITABLE");
        expectProblem(asManager(patch(PLANNED + "/" + upcoming).contentType(MediaType.APPLICATION_JSON)), 400,
                "VALIDATION_ERROR");
        // Créneau à venir ou inconnu : le refus du corps reste rendu.
        expectProblem(patchJson(upcoming, "{}"), 400, "VALIDATION_ERROR");
        expectProblem(patchJson(UUID.randomUUID().toString(), "{}"), 400, "VALIDATION_ERROR");
        assertJournalCount(2);
    }

    @Test
    void aNewStartThatIsNotAfterTheCoreTimeIsRefused() throws Exception {
        String id = createdId(driverA, V1, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z");
        // Heure exacte du cœur, puis avant.
        for (String startsAt : List.of("2026-11-10T06:00:00Z", "2026-11-10T05:00:00Z")) {
            expectProblem(patchJson(id, "{\"startsAt\":\"" + startsAt + "\"}"), 422, "PLANNED_SHIFT_START_IN_PAST");
        }
        // Le refus passe avant le contrôle de chevauchement et de la période envoyée.
        createdId(driverA, V2, "2026-11-10T02:00:00Z", "2026-11-10T03:00:00Z", EARLIER);
        expectProblem(patchJson(id, "{\"startsAt\":\"2026-11-10T02:30:00Z\",\"endsAt\":\"2026-11-10T12:00:00Z\"}"),
                422, "PLANNED_SHIFT_START_IN_PAST");
        patchJson(id, "{\"startsAt\":\"2026-11-10T06:00:00.001Z\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.startsAt").value("2026-11-10T06:00:00.001Z"));
        assertThat(journal(id)).hasSize(2);
    }

    // ---------------------------------------------------------------- annulation

    @Test
    void theFleetManagerCancelsASlotAndTheCancellationIsJournaled() throws Exception {
        String id = createdId(driverA, V1, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z");

        asManager(post(PLANNED + "/" + id + "/cancel"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        expectProblem(asManager(post(PLANNED + "/" + id + "/cancel")), 409, "PLANNED_SHIFT_NOT_EDITABLE");
        expectProblem(asManager(post(PLANNED + "/" + UUID.randomUUID() + "/cancel")), 404, "RESOURCE_NOT_FOUND");

        List<Map<String, Object>> journal = journal(id);
        assertThat(journal).extracting(row -> row.get("action")).containsExactly("CREATED", "CANCELLED");
        assertThat(journal.get(0).get("before_state")).isNull();
        assertThat((String) JsonPath.read((String) journal.get(0).get("after_state"), "$.status")).isEqualTo("PLANNED");
        assertThat((String) JsonPath.read((String) journal.get(1).get("before_state"), "$.status")).isEqualTo("PLANNED");
        assertThat((String) JsonPath.read((String) journal.get(1).get("after_state"), "$.status"))
                .isEqualTo("CANCELLED");
        assertThat(journal.get(1)).containsEntry("actor_id", manager).containsEntry("actor_role", "FLEET_MANAGER");
    }

    // ---------------------------------------------------------------- journal applicatif

    @Test
    void theApplicationLogNamesIdentifiersButNeverTheNote(CapturedOutput output) throws Exception {
        String id = idOf(create(manager, "FLEET_MANAGER",
                body(driverA, V1, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z", "Note confidentielle 77")));
        patchJson(id, "{\"note\":\"Autre note confidentielle 78\"}").andExpect(status().isOk());
        asManager(post(PLANNED + "/" + id + "/cancel")).andExpect(status().isOk());

        assertThat(output.getAll())
                .contains("Créneau " + id + " planifié par le compte " + manager)
                .contains("Créneau " + id + " annulé par le compte " + manager)
                .doesNotContain("confidentielle");
    }

    // ---------------------------------------------------------------- affectation de masse (OWASP API3)

    /**
     * Champs hors des schémas {@code PlannedShiftCreate} et {@code PlannedShiftUpdate} : Jackson ignore les champs
     * inconnus (réglage par défaut de Spring Boot), si bien que la requête est acceptée mais qu'aucun de ces champs
     * n'est repris. Identifiant, statut, service rattaché, auteur et date de création restent ceux du serveur.
     */
    @Test
    void serverOwnedFieldsSentOnCreationAreIgnored() throws Exception {
        UUID forgedId = UUID.fromString("0190d0a0-0000-7000-8000-0000000006f1");
        UUID forgedAuthor = UUID.randomUUID();
        String json = "{\"id\":\"" + forgedId + "\",\"driverId\":\"" + driverA + "\",\"vehicleId\":\"" + V1 + "\","
                + "\"startsAt\":\"2026-11-10T08:00:00Z\",\"endsAt\":\"2026-11-10T12:00:00Z\","
                + "\"status\":\"STARTED\",\"shiftId\":\"" + UUID.randomUUID() + "\","
                + "\"createdBy\":{\"userId\":\"" + forgedAuthor + "\",\"role\":\"ADMIN\",\"displayName\":\"X\"},"
                + "\"createdAt\":\"2020-01-01T00:00:00Z\"}";

        String id = idOf(create(manager, "FLEET_MANAGER", json)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(matchesPattern(UUID_V7)))
                .andExpect(jsonPath("$.status").value("PLANNED"))
                .andExpect(jsonPath("$.shiftId").value(nullValue()))
                .andExpect(jsonPath("$.createdBy.userId").value(manager.toString()))
                .andExpect(jsonPath("$.createdBy.role").value("FLEET_MANAGER"))
                // Nom lu dans l'annuaire, jamais celui du corps.
                .andExpect(jsonPath("$.createdBy.displayName").value("Awa Diatta"))
                .andExpect(jsonPath("$.createdAt").value("2026-11-10T06:00:00Z")));

        assertThat(id).isNotEqualTo(forgedId.toString());
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.planned_shifts WHERE id = ?", Integer.class, forgedId))
                .isZero();
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT status, shift_id, created_by_id, created_by_role,"
                        + " to_char(created_at AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"') AS created_at"
                        + " FROM fidju.planned_shifts WHERE id = ?::uuid",
                id);
        assertThat(row).containsEntry("status", "PLANNED").containsEntry("created_by_id", manager)
                .containsEntry("created_by_role", "FLEET_MANAGER").containsEntry("created_at", "2026-11-10T06:00:00Z");
        assertThat(row.get("shift_id")).isNull();
        assertThat(journal(id)).singleElement().satisfies(change -> assertThat(change)
                .containsEntry("actor_id", manager)
                .containsEntry("actor_role", "FLEET_MANAGER"));
    }

    @Test
    void serverOwnedFieldsSentOnUpdateAreIgnored() throws Exception {
        String id = createdId(driverA, V1, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z");
        UUID forgedAuthor = UUID.randomUUID();
        clock.set(NOW.plusSeconds(3_600));
        String json = "{\"id\":\"" + UUID.randomUUID() + "\",\"note\":\"Gare\",\"status\":\"STARTED\","
                + "\"shiftId\":\"" + UUID.randomUUID() + "\","
                + "\"createdBy\":{\"userId\":\"" + forgedAuthor + "\",\"role\":\"ADMIN\"},"
                + "\"createdAt\":\"2020-01-01T00:00:00Z\"}";

        patchJson(id, json)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.note").value("Gare"))
                .andExpect(jsonPath("$.status").value("PLANNED"))
                .andExpect(jsonPath("$.shiftId").value(nullValue()))
                .andExpect(jsonPath("$.createdBy.userId").value(manager.toString()))
                .andExpect(jsonPath("$.createdBy.role").value("FLEET_MANAGER"))
                .andExpect(jsonPath("$.createdAt").value("2026-11-10T06:00:00Z"));

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT status, shift_id, created_by_id FROM fidju.planned_shifts WHERE id = ?::uuid", id);
        assertThat(row).containsEntry("status", "PLANNED").containsEntry("created_by_id", manager);
        assertThat(row.get("shift_id")).isNull();
        assertPlannedShiftCount(1);
        // L'auteur de la modification vient du jeton, pas du corps.
        assertThat(journal(id).get(1)).containsEntry("action", "UPDATED").containsEntry("actor_id", manager)
                .containsEntry("actor_role", "FLEET_MANAGER");
    }

    /** Un corps qui ne porte que des champs hors du schéma ne modifie rien : 400, comme un corps vide. */
    @Test
    void anUpdateWithOnlyServerOwnedFieldsIsRefused() throws Exception {
        String id = createdId(driverA, V1, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z");
        expectProblem(patchJson(id, "{\"status\":\"CANCELLED\",\"shiftId\":\"" + UUID.randomUUID() + "\"}"),
                400, "VALIDATION_ERROR");
        asManager(get(PLANNED + "/" + id)).andExpect(jsonPath("$.status").value("PLANNED"));
        assertThat(journal(id)).hasSize(1);
    }

    // ---------------------------------------------------------------- idempotence

    @Test
    void aReplayedCreationReturnsTheStoredResponseWithoutWritingAgain() throws Exception {
        UUID key = UUID.randomUUID();
        String json = body(driverA, V1, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z", "Marché");
        String first = idOf(createWithKey(key, json).andExpect(status().isCreated())
                .andExpect(header().doesNotExist(ShiftIdempotency.REPLAYED_HEADER)));
        createWithKey(key, json)
                .andExpect(status().isCreated())
                .andExpect(header().string(ShiftIdempotency.REPLAYED_HEADER, "true"))
                .andExpect(jsonPath("$.id").value(first));
        assertPlannedShiftCount(1);
        assertJournalCount(1);

        expectProblem(createWithKey(key, body(driverA, V1, "2026-11-10T08:00:00Z", "2026-11-10T13:00:00Z", "Marché")),
                422, "IDEMPOTENCY_KEY_REUSED");
        assertPlannedShiftCount(1);
    }

    @Test
    void aRefusalIsStoredWithItsKeyAndReplayed() throws Exception {
        createdId(driverA, V1, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z");
        UUID key = UUID.randomUUID();
        String json = body(driverA, V2, "2026-11-10T10:00:00Z", "2026-11-10T14:00:00Z", null);
        expectProblem(createWithKey(key, json), 409, "PLANNED_SHIFT_CONFLICT");
        expectProblem(createWithKey(key, json), 409, "PLANNED_SHIFT_CONFLICT")
                .andExpect(header().string(ShiftIdempotency.REPLAYED_HEADER, "true"));
        assertPlannedShiftCount(1);
    }

    @Test
    void replayedUpdatesAndCancellationsAreNotProcessedTwice() throws Exception {
        String id = createdId(driverA, V1, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z");
        UUID updateKey = UUID.randomUUID();
        for (int i = 0; i < 2; i++) {
            asManager(patch(PLANNED + "/" + id).header(KEY, updateKey.toString())
                            .contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"Gare\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.note").value("Gare"));
        }
        // Même clé pour un autre créneau : autre requête.
        expectProblem(asManager(patch(PLANNED + "/" + UUID.randomUUID()).header(KEY, updateKey.toString())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"Gare\"}")),
                422, "IDEMPOTENCY_KEY_REUSED");

        UUID cancelKey = UUID.randomUUID();
        asManager(post(PLANNED + "/" + id + "/cancel").header(KEY, cancelKey.toString()))
                .andExpect(status().isOk());
        // Le renvoi de la même annulation reçoit la réponse mémorisée, pas 409.
        asManager(post(PLANNED + "/" + id + "/cancel").header(KEY, cancelKey.toString()))
                .andExpect(status().isOk())
                .andExpect(header().string(ShiftIdempotency.REPLAYED_HEADER, "true"))
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        assertThat(journal(id)).extracting(row -> row.get("action")).containsExactly("CREATED", "UPDATED", "CANCELLED");
    }

    @Test
    void anIdempotencyKeyThatIsNotAUuidIsRefused() throws Exception {
        expectProblem(asManager(post(PLANNED).header(KEY, "cle")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(driverA, V1, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z", null))),
                400, "VALIDATION_ERROR");
        assertPlannedShiftCount(0);
    }

    // ---------------------------------------------------------------- liste du back-office

    @Test
    void theListIsSortedByStartAndPaginated() throws Exception {
        String third = createdId(driverA, V1, "2026-11-10T16:00:00Z", "2026-11-10T18:00:00Z");
        String first = createdId(driverA, V1, "2026-11-10T08:00:00Z", "2026-11-10T10:00:00Z");
        String second = createdId(driverB, V2, "2026-11-10T09:00:00Z", "2026-11-10T11:00:00Z");

        String page = asManager(get(PLANNED).param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id").value(contains(first, second)))
                .andExpect(jsonPath("$.items[*].driverName").value(contains("Lamine Sagna", "Moussa Badji")))
                .andExpect(jsonPath("$.items[*].createdBy.displayName").value(contains("Awa Diatta", "Awa Diatta")))
                .andExpect(jsonPath("$.nextCursor").value(notNullValue()))
                .andReturn().getResponse().getContentAsString();
        String cursor = JsonPath.read(page, "$.nextCursor");
        asManager(get(PLANNED).param("limit", "2").param("cursor", cursor))
                .andExpect(jsonPath("$.items[*].id").value(contains(third)))
                .andExpect(jsonPath("$.items[*].driverName").value(contains("Lamine Sagna")))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
    }

    /**
     * Noms de la liste lus en une requête par page dans l'annuaire, quel que soit le nombre de créneaux ; un chauffeur
     * désactivé depuis garde son nom, un compte absent de l'annuaire n'en a pas.
     */
    @Test
    void theListShowsTheNamesOfDriversAndAuthors() throws Exception {
        UUID admin = insertAccount("Fatou", "Sané", "ADMIN", true);
        idOf(create(admin, "ADMIN", body(driverB, V2, "2026-11-10T09:00:00Z", "2026-11-10T11:00:00Z", null))
                .andExpect(status().isCreated()));
        createdId(driverA, V1, "2026-11-10T08:00:00Z", "2026-11-10T10:00:00Z");
        UUID stranger = UUID.randomUUID();
        create(stranger, "FLEET_MANAGER", body(driverA, V1, "2026-11-10T16:00:00Z", "2026-11-10T18:00:00Z", null))
                .andExpect(status().isCreated());
        jdbc.update("UPDATE fidju.users SET enabled = false WHERE id = ?", driverA);

        asManager(get(PLANNED))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].driverName")
                        .value(contains("Lamine Sagna", "Moussa Badji", "Lamine Sagna")))
                .andExpect(jsonPath("$.items[0].createdBy.displayName").value("Awa Diatta"))
                .andExpect(jsonPath("$.items[1].createdBy.displayName").value("Fatou Sané"))
                .andExpect(jsonPath("$.items[2].createdBy.displayName").value(nullValue()))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("+22170"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("MAT-P"))));
    }

    @Test
    void theListIsFilteredByDriverVehicleStatusAndPeriod() throws Exception {
        String done = createdId(driverA, V1, "2026-11-09T08:00:00Z", "2026-11-09T12:00:00Z", EARLIER);
        String upcoming = createdId(driverA, V1, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z");
        String other = createdId(driverB, V2, "2026-11-10T09:00:00Z", "2026-11-10T13:00:00Z");
        String cancelled = createdId(driverB, V2, "2026-11-11T08:00:00Z", "2026-11-11T12:00:00Z");
        asManager(post(PLANNED + "/" + cancelled + "/cancel")).andExpect(status().isOk());

        asManager(get(PLANNED).param("driverId", driverA.toString()))
                .andExpect(jsonPath("$.items[*].id").value(contains(done, upcoming)));
        asManager(get(PLANNED).param("vehicleId", V2.toString()))
                .andExpect(jsonPath("$.items[*].id").value(contains(other, cancelled)));
        asManager(get(PLANNED).param("status", "MISSED"))
                .andExpect(jsonPath("$.items[*].id").value(contains(done)))
                .andExpect(jsonPath("$.items[0].status").value("MISSED"));
        asManager(get(PLANNED).param("status", "PLANNED"))
                .andExpect(jsonPath("$.items[*].id").value(contains(upcoming, other)));
        asManager(get(PLANNED).param("status", "CANCELLED"))
                .andExpect(jsonPath("$.items[*].id").value(contains(cancelled)));
        asManager(get(PLANNED).param("status", "STARTED")).andExpect(jsonPath("$.items", hasSize(0)));
        // Période : créneaux qui recoupent [from, to[ ; un créneau qui finit à from ou commence à to n'y est pas.
        asManager(get(PLANNED).param("from", "2026-11-10T12:00:00Z").param("to", "2026-11-11T08:00:00Z"))
                .andExpect(jsonPath("$.items[*].id").value(contains(other)));
        asManager(get(PLANNED).param("from", "2026-11-10T11:59:59Z").param("to", "2026-11-10T12:00:00Z"))
                .andExpect(jsonPath("$.items[*].id").value(contains(upcoming, other)));
    }

    @Test
    void invalidListParametersAreRefused() throws Exception {
        expectProblem(asManager(get(PLANNED).param("limit", "0")), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("limit"));
        expectProblem(asManager(get(PLANNED).param("limit", "101")), 400, "VALIDATION_ERROR");
        expectProblem(asManager(get(PLANNED).param("cursor", "illisible")), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("cursor"));
        expectProblem(asManager(get(PLANNED).param("status", "OPEN")), 400, "VALIDATION_ERROR");
        expectProblem(asManager(get(PLANNED).param("from", "2026-11-10T08:00:00")), 400, "VALIDATION_ERROR");
        expectProblem(asManager(get(PLANNED).param("driverId", "chauffeur")), 400, "VALIDATION_ERROR");
        expectProblem(asManager(get(PLANNED + "/" + UUID.randomUUID())), 404, "RESOURCE_NOT_FOUND");
    }

    // ---------------------------------------------------------------- planning du chauffeur (critère 3)

    @Test
    void theDriverSeesOnlyHisOwnCurrentAndUpcomingSlotsWithoutCancelledOnes() throws Exception {
        String past = createdId(driverA, V1, "2026-11-09T08:00:00Z", "2026-11-09T12:00:00Z", EARLIER);
        String current = createdId(driverA, V1, "2026-11-10T05:00:00Z", "2026-11-10T09:00:00Z", EARLIER);
        String next = createdId(driverA, V2, "2026-11-11T08:00:00Z", "2026-11-11T12:00:00Z");
        String cancelled = createdId(driverA, V1, "2026-11-12T08:00:00Z", "2026-11-12T12:00:00Z");
        asManager(post(PLANNED + "/" + cancelled + "/cancel")).andExpect(status().isOk());
        createdId(driverB, V2, "2026-11-10T08:00:00Z", "2026-11-10T12:00:00Z");

        // Sans from : à partir de l'heure courante ; le créneau en cours y figure encore.
        asDriver(driverA, get(MINE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id").value(contains(current, next)))
                .andExpect(jsonPath("$.items[0].status").value("PLANNED"))
                .andExpect(jsonPath("$.items[0].vehicle.plateNumber").value("ZG-601"))
                // Vue de la tablette : sans noms (question ouverte de l'issue #149).
                .andExpect(jsonPath("$.items[0].driverName").value(nullValue()))
                .andExpect(jsonPath("$.items[0].createdBy.displayName").value(nullValue()))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
        asDriver(driverA, get(MINE).param("from", "2026-11-09T00:00:00Z").param("to", "2026-11-11T00:00:00Z"))
                .andExpect(jsonPath("$.items[*].id").value(contains(past, current)))
                .andExpect(jsonPath("$.items[0].status").value("MISSED"));
        String page = asDriver(driverA, get(MINE).param("limit", "1"))
                .andExpect(jsonPath("$.items[*].id").value(contains(current)))
                .andReturn().getResponse().getContentAsString();
        asDriver(driverA, get(MINE).param("limit", "1").param("cursor", (String) JsonPath.read(page, "$.nextCursor")))
                .andExpect(jsonPath("$.items[*].id").value(contains(next)));
        asDriver(UUID.randomUUID(), get(MINE)).andExpect(jsonPath("$.items", hasSize(0)));
    }

    // ---------------------------------------------------------------- outils

    static String body(UUID driver, UUID vehicle, String startsAt, String endsAt, String note) {
        return "{\"driverId\":\"" + driver + "\",\"vehicleId\":\"" + vehicle + "\",\"startsAt\":\"" + startsAt
                + "\",\"endsAt\":\"" + endsAt + "\"" + (note == null ? "" : ",\"note\":\"" + note + "\"") + "}";
    }

    private static String bearer(String role) {
        return TestTokens.tokenFor(role).bearer();
    }

    private ResultActions asRole(UUID sub, String role, MockHttpServletRequestBuilder request) throws Exception {
        String token = TestTokens.token("fidju-backoffice", role).subject(sub.toString()).bearer();
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, token));
    }

    private ResultActions asManager(MockHttpServletRequestBuilder request) throws Exception {
        return asRole(manager, "FLEET_MANAGER", request);
    }

    private ResultActions asDriver(UUID driver, MockHttpServletRequestBuilder request) throws Exception {
        String token = TestTokens.driverOn(TestTokens.ROLE_TABLET).subject(driver.toString()).bearer();
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, token));
    }

    private ResultActions create(UUID sub, String role, String json) throws Exception {
        return asRole(sub, role, post(PLANNED).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions createWithKey(UUID key, String json) throws Exception {
        return asManager(post(PLANNED).header(KEY, key.toString()).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions patchJson(String id, String json) throws Exception {
        return asManager(patch(PLANNED + "/" + id).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private String createdId(UUID driver, UUID vehicle, String startsAt, String endsAt) throws Exception {
        return idOf(create(manager, "FLEET_MANAGER", body(driver, vehicle, startsAt, endsAt, null))
                .andExpect(status().isCreated()));
    }

    /**
     * Créneau planifié à l'heure {@code plannedAt} du cœur, l'horloge étant remise ensuite à son heure : seul moyen de
     * disposer d'un créneau passé ou en cours, un créneau ne se créant que dans le futur (ADR 0038, point 1).
     */
    private String createdId(UUID driver, UUID vehicle, String startsAt, String endsAt, Instant plannedAt)
            throws Exception {
        Instant now = clock.instant();
        clock.set(plannedAt);
        try {
            return createdId(driver, vehicle, startsAt, endsAt);
        } finally {
            clock.set(now);
        }
    }

    private static String idOf(ResultActions actions) throws Exception {
        return JsonPath.read(actions.andReturn().getResponse().getContentAsString(), "$.id");
    }

    private static ResultActions expectProblem(ResultActions actions, int status, String code) throws Exception {
        return actions.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.type").value(
                        "https://fidju.sn/problems/" + code.toLowerCase(Locale.ROOT).replace('_', '-')))
                .andExpect(jsonPath("$.title").value(notNullValue()))
                .andExpect(jsonPath("$.detail").value(notNullValue()));
    }

    /** Compte chauffeur fictif (rôle {@code DRIVER} et profil chauffeur), écrit comme le ferait {@code createUser}. */
    private UUID insertDriver(String firstName, String lastName, boolean enabled) {
        UUID id = insertAccount(firstName, lastName, "DRIVER", enabled);
        String employeeNumber = "MAT-P" + id.toString().substring(0, 8);
        jdbc.update(
                "INSERT INTO fidju.user_driver_profiles (user_id, employee_number, license_number) VALUES (?, ?, ?)",
                id,
                employeeNumber,
                "PERMIS-FICTIF-" + employeeNumber);
        return id;
    }

    /** Compte fictif d'un seul rôle, sans profil chauffeur ; numéro tiré au hasard (unique dans la table). */
    private UUID insertAccount(String firstName, String lastName, String role, boolean enabled) {
        UUID id = UUID.randomUUID();
        String phone = "+22170" + ThreadLocalRandom.current().nextInt(1_000_000, 10_000_000);
        Timestamp at = Timestamp.from(Instant.parse("2026-10-01T08:00:00Z"));
        jdbc.update(
                "INSERT INTO fidju.users (id, phone_number, first_name, last_name, roles, enabled, created_at,"
                        + " created_by_id, updated_at, updated_by_id)"
                        + " VALUES (?, ?, ?, ?, ARRAY[?]::varchar(20)[], ?, ?, ?, ?, ?)",
                id, phone, firstName, lastName, role, enabled, at, id, at, id);
        accounts.add(id);
        return id;
    }

    private void insertVehicle(UUID id, String plate, String fleetNumber, String status) {
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, fleet_number, model, seat_capacity, odometer_km, status,"
                        + " created_at) VALUES (?, ?, ?, 'Bajaj RE', 3, 0, ?, now())",
                id,
                plate,
                fleetNumber,
                status);
    }

    /**
     * Créneau à venir inséré directement, avec un chauffeur et un auteur quelconques : seul moyen de reproduire un
     * créneau historique enregistré avant le contrôle du chauffeur (issue #149).
     */
    private String insertPlannedSlot(UUID driver, UUID vehicle, String startsAt, String endsAt, UUID author) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.planned_shifts (id, driver_id, vehicle_id, starts_at, ends_at, status,"
                        + " created_by_id, created_by_role, created_at) VALUES (?, ?, ?, ?::timestamptz,"
                        + " ?::timestamptz, 'PLANNED', ?, 'FLEET_MANAGER', now())",
                id,
                driver,
                vehicle,
                startsAt,
                endsAt,
                author);
        return id.toString();
    }

    /** Créneau commencé, inséré directement : la prise de service sur un créneau arrive avec la partie 2. */
    private String insertStartedSlot(UUID driver, UUID vehicle) {
        UUID shift = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                        + " VALUES (?, ?, ?, 'OPEN', now(), 0)",
                shift,
                driver,
                vehicle);
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.planned_shifts (id, driver_id, vehicle_id, starts_at, ends_at, status, shift_id,"
                        + " created_by_id, created_by_role, created_at) VALUES (?, ?, ?,"
                        + " '2026-11-10T05:00:00Z', '2026-11-10T09:00:00Z', 'STARTED', ?, ?, 'FLEET_MANAGER', now())",
                id,
                driver,
                vehicle,
                shift,
                manager);
        return id.toString();
    }

    /** Lignes du journal d'un créneau, dans l'ordre ; heures en texte ISO UTC, états en JSON. */
    private List<Map<String, Object>> journal(String plannedShiftId) {
        return jdbc.queryForList(
                "SELECT action, actor_id, actor_role,"
                        + " to_char(occurred_at AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"') AS occurred_at,"
                        + " before_state::text AS before_state, after_state::text AS after_state, note_changed"
                        + " FROM fidju.planned_shift_changes WHERE planned_shift_id = ?::uuid ORDER BY occurred_at, id",
                plannedShiftId);
    }

    private void assertPlannedShiftCount(int expected) {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.planned_shifts", Integer.class))
                .isEqualTo(expected);
    }

    private void assertJournalCount(int expected) {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.planned_shift_changes", Integer.class))
                .isEqualTo(expected);
    }

    private static void execute(Connection connection, String sql, long key) throws Exception {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, key);
            statement.execute();
        }
    }

    /** Attend que {@code expected} sessions attendent un verrou consultatif (au plus 10 secondes). */
    private static void awaitWaitingAdvisoryLocks(Connection connection, int expected) throws Exception {
        long deadline = System.nanoTime() + 10_000_000_000L;
        while (System.nanoTime() < deadline) {
            try (PreparedStatement statement = connection.prepareStatement(
                            "SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' AND NOT granted");
                    ResultSet result = statement.executeQuery()) {
                result.next();
                if (result.getInt(1) >= expected) {
                    return;
                }
            }
            Thread.sleep(20);
        }
        throw new AssertionError("Les requêtes n'attendent pas le verrou du chauffeur.");
    }

    static final class SettableClock extends Clock {

        private final AtomicReference<Instant> now = new AtomicReference<>(NOW);

        void set(Instant instant) {
            now.set(instant);
        }

        @Override
        public Instant instant() {
            return now.get();
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ClockConfiguration {

        @Bean
        @Primary
        SettableClock plannedShiftTestClock() {
            return new SettableClock();
        }
    }
}
