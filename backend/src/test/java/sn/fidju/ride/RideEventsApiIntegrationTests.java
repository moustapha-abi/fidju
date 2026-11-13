package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Journal des transitions d'une course ({@code listRideEvents}, L1-RID-04) de bout en bout dans le cœur : jetons signés
 * localement et contrôles réels de la sécurité, contrôleur, service, et vraie base PostgreSQL avec PostGIS
 * (Testcontainers). Les courses et leurs événements sont écrits directement en base, pour fixer leurs statuts, leurs
 * auteurs et leurs heures.
 *
 * <p>Le contrôle d'accès est comparé à celui de {@code getRide}, rôle par rôle et course par course : les deux routes
 * doivent donner le même statut de réponse.
 *
 * <p>Chaque test part de tables de courses vides, avec deux véhicules actifs et un service ouvert par chauffeur, et
 * laisse les tables de courses vides.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0, numéro de test
 * ({@code +22170000000x}), nom et motif inventés qui ne désignent personne, identifiants tirés au hasard ou fabriqués.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class RideEventsApiIntegrationTests {

    private static final String RIDES = "/api/v1/rides/";

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-000000000de1");
    private static final UUID V2 = UUID.fromString("0190d0a0-0000-7000-8000-000000000de2");

    /** Tablettes des véhicules V1 et V2 (ADR 0040). */
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-000000000df1");
    private static final UUID T2 = UUID.fromString("0190d0a0-0000-7000-8000-000000000df2");

    private static final String PHONE = "+221700000013";
    private static final String CUSTOMER_NAME = "Client Fictif Journal";

    /** Motif fictif et reconnaissable, cherché dans les réponses et les journaux. */
    private static final String REASON = "Motif fictif du journal de course";

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");
    private static final Set<String> READ_ROLES = Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT");

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    private UUID operator;
    private UUID driverA;
    private UUID driverB;
    private UUID shiftA;
    private UUID shiftB;

    @BeforeEach
    void twoDriversOnShift() {
        emptyRideTables();
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
        // Les créneaux planifiés (V12) référencent les véhicules et les services : supprimés d'abord.
        jdbc.update("DELETE FROM fidju.planned_shift_changes");
        jdbc.update("DELETE FROM fidju.planned_shifts");
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
        insertVehicle(V1, "ZG-1301");
        insertVehicle(V2, "ZG-1302");
        TestTablets.insert(jdbc, T1, V1);
        TestTablets.insert(jdbc, T2, V2);
        operator = UUID.randomUUID();
        driverA = UUID.randomUUID();
        driverB = UUID.randomUUID();
        shiftA = insertOpenShift(driverA, V1);
        shiftB = insertOpenShift(driverB, V2);
        TestTablets.ensureRoleTablet(jdbc);
    }

    @AfterEach
    void leaveNoRide() {
        emptyRideTables();
    }

    private void emptyRideTables() {
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        jdbc.update("DELETE FROM fidju.ride_idempotent_requests");
    }

    // ---------------------------------------------------------------- rôles (x-roles du contrat)

    static Stream<String> allRoles() {
        return ALL_ROLES.stream().sorted();
    }

    @Test
    void theRouteRequiresAToken() throws Exception {
        UUID ride = insertHailedWithEvent(driverA, V1, shiftA);

        mvc.perform(get(events(ride)))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    /**
     * listRideEvents : PASSENGER, DRIVER, OPERATOR, FLEET_MANAGER, SUPPORT ; ni ADMIN ni TABLET (refusés au filtre,
     * 403). Course inconnue : 404 pour les rôles autorisés, comme getRide.
     */
    @ParameterizedTest(name = "listRideEvents en {0}")
    @MethodSource("allRoles")
    void listRideEventsAcceptsExactlyTheRolesOfTheContract(String role) throws Exception {
        var response = as(UUID.randomUUID(), role, get(events(UUID.randomUUID()))).andReturn().getResponse();

        String code = JsonPath.read(response.getContentAsString(), "$.code");
        if (READ_ROLES.contains(role)) {
            assertThat(response.getStatus()).as(role).isEqualTo(404);
            assertThat(code).isEqualTo("RESOURCE_NOT_FOUND");
        } else {
            assertThat(response.getStatus()).as(role).isEqualTo(403);
            assertThat(code).isEqualTo("FORBIDDEN");
        }
    }

    /**
     * Même accès que getRide, pour chaque rôle et chaque cas : course du chauffeur appelant, course d'un autre
     * chauffeur, course sans chauffeur, course inconnue, identifiant mal formé.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("allRoles")
    void theAccessIsExactlyTheAccessOfGetRide(String role) throws Exception {
        UUID ownRide = insertHailedWithEvent(driverA, V1, shiftA);
        UUID othersRide = insertHailedWithEvent(driverB, V2, shiftB);
        UUID unassigned = insertOperatorRide(UUID.randomUUID(), null, null, null, "DISPATCH_OPERATEUR", 1);
        insertEvent(unassigned, 1, null, "DISPATCH_OPERATEUR", operator, "OPERATOR", null, "2026-10-30T08:00:00Z");

        UUID caller = role.equals("DRIVER") ? driverA : UUID.randomUUID();
        for (String rideId : List.of(
                ownRide.toString(), othersRide.toString(), unassigned.toString(), UUID.randomUUID().toString(),
                "pas-un-uuid")) {
            int getRide = as(caller, role, get(RIDES + rideId)).andReturn().getResponse().getStatus();
            var listed = as(caller, role, get(RIDES + rideId + "/events")).andReturn().getResponse();

            assertThat(listed.getStatus()).as(role + " sur " + rideId).isEqualTo(getRide);
            if (getRide != 200) {
                assertThat((String) JsonPath.read(listed.getContentAsString(), "$.code"))
                        .isEqualTo(getRide == 404 ? "RESOURCE_NOT_FOUND" : "FORBIDDEN");
            }
        }
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"OPERATOR", "FLEET_MANAGER", "SUPPORT"})
    void theBackOfficeReadsTheEventsOfEveryRide(String role) throws Exception {
        UUID ride = insertHailedWithEvent(driverB, V2, shiftB);

        as(UUID.randomUUID(), role, get(events(ride)))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].rideId").value(ride.toString()));
    }

    /**
     * Règle « Tablette appelante » de getRide (contrat 3.2.0, ADR 0040 point 5) : le chauffeur ne lit que le journal de
     * ses courses rattachées au véhicule de la tablette d'où il appelle.
     */
    @Test
    void aDriverReadsOnlyTheEventsOfHisRidesOfTheVehicleOfTheCallingTablet() throws Exception {
        UUID onV1 = insertHailedWithEvent(driverA, V1, shiftA);

        mvc.perform(get(events(onV1)).header(HttpHeaders.AUTHORIZATION,
                        TestTokens.driverOn(T1).subject(driverA.toString()).bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1));
        expectProblem(
                mvc.perform(get(events(onV1)).header(HttpHeaders.AUTHORIZATION,
                        TestTokens.driverOn(T2).subject(driverA.toString()).bearer())),
                404,
                "RESOURCE_NOT_FOUND");
        expectProblem(
                mvc.perform(get(events(onV1)).header(HttpHeaders.AUTHORIZATION,
                        TestTokens.driverOn(TestTokens.ROLE_TABLET).subject(driverA.toString()).bearer())),
                404,
                "RESOURCE_NOT_FOUND");
        expectProblem(as(driverB, "DRIVER", get(events(onV1))), 404, "RESOURCE_NOT_FOUND");
    }

    /** Aucune course n'a encore de compte passager (L1-RID-01 non réalisée) : 404, comme getRide. */
    @Test
    void aPassengerReadsNoRideWhileNoRideIsLinkedToAPassengerAccount() throws Exception {
        UUID ride = insertCancelledRide();

        String body = expectProblem(as(UUID.randomUUID(), "PASSENGER", get(events(ride))), 404, "RESOURCE_NOT_FOUND")
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain(REASON);
    }

    /** Course inconnue, d'autrui, identifiant mal formé : la même réponse, rien n'est révélé. */
    @Test
    void anotherDriversRideLooksExactlyLikeAnUnknownRide() throws Exception {
        UUID ride = insertHailedWithEvent(driverA, V1, shiftA);

        JsonNode otherDriver = problemOf(expectProblem(as(driverB, "DRIVER", get(events(ride))), 404,
                "RESOURCE_NOT_FOUND"));
        JsonNode unknown = problemOf(expectProblem(as(driverB, "DRIVER", get(events(UUID.randomUUID()))), 404,
                "RESOURCE_NOT_FOUND"));
        JsonNode malformed = problemOf(expectProblem(as(driverB, "DRIVER", get(RIDES + "pas-un-uuid/events")), 404,
                "RESOURCE_NOT_FOUND"));

        for (JsonNode other : List.of(unknown, malformed)) {
            for (String field : List.of("type", "title", "status", "detail", "code")) {
                assertThat(other.get(field)).as(field).isEqualTo(otherDriver.get(field));
            }
        }
    }

    // ---------------------------------------------------------------- contenu et ordre

    /**
     * Ordre chronologique croissant de {@code sequence}, quel que soit l'ordre d'écriture ; champs du schéma
     * {@code RideEvent} : création sans statut de départ, action du système sans compte, {@code occurredAt} repris de
     * l'heure d'enregistrement quand l'appareil n'en a pas donné, {@code position} toujours nulle.
     */
    @Test
    void theEventsComeInIncreasingSequenceWithTheFieldsOfTheContract() throws Exception {
        UUID ride = insertOperatorRide(UUID.randomUUID(), driverA, V1, shiftA, "SUR_PLACE", 5);
        // Écrits dans le désordre.
        insertEvent(ride, 3, "RECHERCHE", "DISPATCH_OPERATEUR", null, "SYSTEM", null, "2026-10-30T08:00:02Z");
        insertEvent(ride, 1, null, "DEMANDEE", operator, "OPERATOR", null, "2026-10-30T08:00:00Z");
        insertEvent(ride, 5, "ACCEPTEE", "SUR_PLACE", driverA, "DRIVER", "2026-10-30T08:09:58Z",
                "2026-10-30T08:10:00Z");
        insertEvent(ride, 2, "DEMANDEE", "RECHERCHE", null, "SYSTEM", null, "2026-10-30T08:00:01Z");
        insertEvent(ride, 4, "DISPATCH_OPERATEUR", "ACCEPTEE", operator, "OPERATOR", null, "2026-10-30T08:02:00Z");

        String page = as(UUID.randomUUID(), "OPERATOR", get(events(ride)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat((List<Integer>) JsonPath.read(page, "$.items[*].sequence")).containsExactly(1, 2, 3, 4, 5);
        assertThat((List<String>) JsonPath.read(page, "$.items[*].toStatus"))
                .containsExactly("DEMANDEE", "RECHERCHE", "DISPATCH_OPERATEUR", "ACCEPTEE", "SUR_PLACE");
        assertThat((Object) JsonPath.read(page, "$.nextCursor")).isNull();

        JsonNode items = JSON.readTree(page).get("items");
        JsonNode creation = items.get(0);
        assertThat(creation.get("rideId").asText()).isEqualTo(ride.toString());
        assertThat(creation.get("id").asText()).matches("[0-9a-f-]{36}");
        assertThat(creation.get("fromStatus").isNull()).isTrue();
        assertThat(creation.get("actor").get("role").asText()).isEqualTo("OPERATOR");
        assertThat(creation.get("actor").get("userId").asText()).isEqualTo(operator.toString());
        assertThat(creation.get("actor").get("displayName").isNull()).isTrue();
        assertThat(creation.get("occurredAt").asText()).isEqualTo("2026-10-30T08:00:00Z");
        assertThat(creation.get("recordedAt").asText()).isEqualTo("2026-10-30T08:00:00Z");

        JsonNode system = items.get(1);
        assertThat(system.get("fromStatus").asText()).isEqualTo("DEMANDEE");
        assertThat(system.get("actor").get("role").asText()).isEqualTo("SYSTEM");
        assertThat(system.get("actor").get("userId").isNull()).isTrue();

        JsonNode arrival = items.get(4);
        assertThat(arrival.get("actor").get("userId").asText()).isEqualTo(driverA.toString());
        // Heure de l'appareil, distincte de l'heure d'enregistrement.
        assertThat(arrival.get("occurredAt").asText()).isEqualTo("2026-10-30T08:09:58Z");
        assertThat(arrival.get("recordedAt").asText()).isEqualTo("2026-10-30T08:10:00Z");

        for (JsonNode item : items) {
            assertThat(item.has("position")).isTrue();
            assertThat(item.get("position").isNull()).as("position").isTrue();
            assertThat(item.get("reason").isNull()).as("reason").isTrue();
        }
    }

    @Test
    void onlyTheEventsOfTheRequestedRideAreServed() throws Exception {
        UUID ride = insertHailedWithEvent(driverA, V1, shiftA);
        insertHailedWithEvent(driverB, V2, shiftB);

        String page = as(UUID.randomUUID(), "SUPPORT", get(events(ride))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat((List<String>) JsonPath.read(page, "$.items[*].rideId")).containsExactly(ride.toString());
    }

    // ---------------------------------------------------------------- motif d'annulation

    /**
     * Motif d'annulation (V13) sur l'événement vers {@code ANNULEE} seulement, servi aux mêmes lecteurs que
     * {@code Ride.cancellation.reason} dans getRide : back-office et chauffeur attribué (ADR 0046, option A pour le
     * gestionnaire de flotte).
     */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"OPERATOR", "FLEET_MANAGER", "SUPPORT", "DRIVER"})
    void theCancellationReasonIsServedOnTheCancellationEventToTheReadersOfGetRide(String role) throws Exception {
        UUID ride = insertCancelledRide();
        UUID caller = role.equals("DRIVER") ? driverA : UUID.randomUUID();

        String read = as(caller, role, get(RIDES + ride)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String page = as(caller, role, get(events(ride))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat((String) JsonPath.read(read, "$.cancellation.reason")).isEqualTo(REASON);
        JsonNode items = JSON.readTree(page).get("items");
        assertThat(items.size()).isEqualTo(5);
        for (JsonNode item : items) {
            if (item.get("toStatus").asText().equals("ANNULEE")) {
                assertThat(item.get("reason").asText()).isEqualTo(REASON);
                assertThat(item.get("fromStatus").asText()).isEqualTo("ACCEPTEE");
                assertThat(item.get("actor").get("role").asText()).isEqualTo("DRIVER");
                assertThat(item.get("actor").get("userId").asText()).isEqualTo(driverA.toString());
                assertThat(item.get("occurredAt").asText()).isEqualTo("2026-10-30T08:04:58Z");
            } else {
                assertThat(item.get("reason").isNull()).as("motif hors annulation").isTrue();
            }
        }
        // L'auteur opérateur de l'attribution est vu comme dans getRide (cancelledBy.userId sert les mêmes lecteurs).
        assertThat(items.get(3).get("actor").get("userId").asText()).isEqualTo(operator.toString());
    }

    /** Rôles sans accès à la course : ni le motif, ni rien d'autre. */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"PASSENGER", "ADMIN", "TABLET"})
    void theCancellationReasonNeverReachesACallerWithoutAccessToTheRide(String role) throws Exception {
        UUID ride = insertCancelledRide();

        var response = as(UUID.randomUUID(), role, get(events(ride))).andReturn().getResponse();

        assertThat(response.getStatus()).isIn(403, 404);
        assertThat(response.getContentAsString()).doesNotContain(REASON).doesNotContain("\"items\"");
        // Un autre chauffeur non plus.
        assertThat(as(driverB, "DRIVER", get(events(ride))).andReturn().getResponse().getContentAsString())
                .doesNotContain(REASON);
    }

    // ---------------------------------------------------------------- pagination

    @Test
    void pagesFollowEachOtherWithoutGapNorDuplicate() throws Exception {
        UUID ride = insertCancelledRide();

        List<Integer> seen = new ArrayList<>();
        String cursor = null;
        int pages = 0;
        do {
            MockHttpServletRequestBuilder request = get(events(ride)).param("limit", "2");
            if (cursor != null) {
                request.param("cursor", cursor);
            }
            String page = as(UUID.randomUUID(), "OPERATOR", request).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            List<Integer> items = JsonPath.read(page, "$.items[*].sequence");
            assertThat(items).hasSizeLessThanOrEqualTo(2);
            seen.addAll(items);
            cursor = JsonPath.read(page, "$.nextCursor");
            pages++;
        } while (cursor != null && pages < 10);

        assertThat(pages).isEqualTo(3);
        assertThat(seen).containsExactly(1, 2, 3, 4, 5);

        // Une page pleine sans suite : pas de curseur.
        String exact = as(UUID.randomUUID(), "OPERATOR", get(events(ride)).param("limit", "5"))
                .andReturn().getResponse().getContentAsString();
        assertThat((List<Integer>) JsonPath.read(exact, "$.items[*].sequence")).hasSize(5);
        assertThat((Object) JsonPath.read(exact, "$.nextCursor")).isNull();
        // Taille par défaut : 20.
        String all = as(UUID.randomUUID(), "OPERATOR", get(events(ride)))
                .andReturn().getResponse().getContentAsString();
        assertThat((List<Integer>) JsonPath.read(all, "$.items[*].sequence")).hasSize(5);
    }

    @Test
    void theDefaultPageHolds20Events() throws Exception {
        UUID ride = insertOperatorRide(UUID.randomUUID(), null, null, null, "DISPATCH_OPERATEUR", 21);
        insertEvent(ride, 1, null, "DEMANDEE", operator, "OPERATOR", null, "2026-10-30T08:00:00Z");
        // Rangs 2 à 21 : allers-retours fictifs entre deux statuts, seul le rang compte ici.
        for (int sequence = 2; sequence <= 21; sequence++) {
            boolean even = sequence % 2 == 0;
            insertEvent(ride, sequence, even ? "DEMANDEE" : "RECHERCHE", even ? "RECHERCHE" : "DEMANDEE", null,
                    "SYSTEM", null, "2026-10-30T08:00:00Z");
        }

        String first = as(UUID.randomUUID(), "OPERATOR", get(events(ride))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat((List<Integer>) JsonPath.read(first, "$.items[*].sequence")).hasSize(20).startsWith(1).endsWith(20);
        String cursor = JsonPath.read(first, "$.nextCursor");
        assertThat(cursor).isNotNull();

        String second = as(UUID.randomUUID(), "OPERATOR", get(events(ride)).param("cursor", cursor))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat((List<Integer>) JsonPath.read(second, "$.items[*].sequence")).containsExactly(21);
        assertThat((Object) JsonPath.read(second, "$.nextCursor")).isNull();
    }

    @Test
    void aCursorOfAnotherRideOrOfAnotherListIsRefused() throws Exception {
        UUID ride = insertCancelledRide();
        UUID other = insertHailedWithEvent(driverB, V2, shiftB);
        insertEvent(other, 2, "EN_COURSE", "TERMINEE", driverB, "DRIVER", null, "2026-10-30T09:00:00Z");
        jdbc.update("UPDATE fidju.rides SET status = 'TERMINEE', version = 2, revision = 2 WHERE id = ?", other);

        String otherCursor = JsonPath.read(
                as(UUID.randomUUID(), "OPERATOR", get(events(other)).param("limit", "1"))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString(),
                "$.nextCursor");
        assertThat(otherCursor).isNotNull();

        expectProblem(as(UUID.randomUUID(), "OPERATOR", get(events(ride)).param("cursor", otherCursor)), 400,
                        "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("cursor"));
        String ridesCursor = RideCursor.of(Instant.parse("2026-10-30T08:00:00Z"), ride);
        expectProblem(as(UUID.randomUUID(), "OPERATOR", get(events(ride)).param("cursor", ridesCursor)), 400,
                        "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("cursor"));
    }

    @ParameterizedTest(name = "{0}={1}")
    @CsvSource({"limit,0", "limit,101", "limit,beaucoup", "cursor,pas-un-curseur"})
    void anInvalidParameterIsRefused(String name, String value) throws Exception {
        UUID ride = insertHailedWithEvent(driverA, V1, shiftA);
        expectProblem(as(UUID.randomUUID(), "OPERATOR", get(events(ride)).param(name, value)), 400,
                "VALIDATION_ERROR");
    }

    @Test
    void aTooLongCursorIsRefused() throws Exception {
        UUID ride = insertHailedWithEvent(driverA, V1, shiftA);
        expectProblem(as(UUID.randomUUID(), "OPERATOR", get(events(ride)).param("cursor", "a".repeat(513))), 400,
                        "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("cursor"));
    }

    // ---------------------------------------------------------------- journaux

    @Test
    void neitherTheReasonNorTheCustomerReachesTheLogs(CapturedOutput output) throws Exception {
        UUID ride = insertCancelledRide();

        for (String role : List.of("OPERATOR", "FLEET_MANAGER", "SUPPORT", "PASSENGER")) {
            as(UUID.randomUUID(), role, get(events(ride)));
        }
        as(driverA, "DRIVER", get(events(ride))).andExpect(status().isOk());

        for (String secret : List.of(REASON, PHONE, "700000013", CUSTOMER_NAME)) {
            assertThat(output.getAll()).as("journaux").doesNotContain(secret);
        }
    }

    // ---------------------------------------------------------------- outils

    private static String events(UUID ride) {
        return RIDES + ride + "/events";
    }

    /** Jeton du rôle ; un chauffeur appelle depuis la tablette du véhicule de son service ({@link #tabletOfDriver}). */
    private String bearer(UUID subject, String role) {
        TestTokens.Builder token = role.equals("DRIVER")
                ? TestTokens.driverOn(tabletOfDriver(subject))
                : TestTokens.tokenFor(role);
        return token.subject(subject.toString()).bearer();
    }

    private ResultActions as(UUID subject, String role, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer(subject, role)));
    }

    private static ResultActions expectProblem(ResultActions actions, int status, String code) throws Exception {
        return actions.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.type").value(
                        "https://fidju.sn/problems/" + code.toLowerCase(Locale.ROOT).replace('_', '-')));
    }

    private static JsonNode problemOf(ResultActions actions) throws Exception {
        return JSON.readTree(actions.andReturn().getResponse().getContentAsString());
    }

    private void insertVehicle(UUID id, String plate) {
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status, created_at)"
                        + " VALUES (?, ?, 'Modèle fictif', 3, 1000, 'ACTIVE', now())",
                id,
                plate);
    }

    private UUID insertOpenShift(UUID driver, UUID vehicle) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                        + " VALUES (?, ?, ?, 'OPEN', '2026-10-30T06:00:00Z', 1000)",
                id,
                driver,
                vehicle);
        return id;
    }

    /** Course hélée {@code EN_COURSE} et son événement de création par le chauffeur. */
    private UUID insertHailedWithEvent(UUID driver, UUID vehicle, UUID shift) {
        UUID id = UUID.randomUUID();
        UUID fare = currentFare();
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, fare_id, announced_price_xof, discount_xof, amount_due_xof, payment_method,"
                        + " created_at, started_at) VALUES (?, 'HELEE', 'EN_COURSE', 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography, ?, 500, 0, 500, 'CASH',"
                        + " '2026-10-30T08:00:00Z', '2026-10-30T08:00:00Z')",
                id,
                driver,
                vehicle,
                shift,
                fare);
        insertEvent(id, 1, null, "EN_COURSE", driver, "DRIVER", null, "2026-10-30T08:00:00Z");
        return id;
    }

    /**
     * Course saisie par l'opérateur, écrite directement (client fictif, estimation tirée au hasard), au statut et à la
     * version donnés ; sans événement.
     */
    private UUID insertOperatorRide(UUID id, UUID driver, UUID vehicle, UUID shift, String status, long version) {
        UUID fare = currentFare();
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, customer_phone, customer_name, customer_language, price_estimate_id,"
                        + " created_at, accepted_at) VALUES (?, 'OPERATEUR', ?, ?, ?, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH', ?, ?, 'fr', ?,"
                        + " '2026-10-30T08:00:00Z', ?::timestamptz)",
                id,
                status,
                version,
                version,
                driver,
                vehicle,
                shift,
                fare,
                PHONE,
                CUSTOMER_NAME,
                UUID.randomUUID(),
                driver == null ? null : "2026-10-30T08:02:00Z");
        return id;
    }

    /**
     * Course saisie par l'opérateur, attribuée par l'opérateur au chauffeur A puis annulée par lui depuis
     * {@code ACCEPTEE}, avec ses cinq événements : création, recherche, bascule, attribution, annulation.
     */
    private UUID insertCancelledRide() {
        // Écrite ACCEPTEE puis annulée en une seule mise à jour : l'annulation est complète si et seulement si la course
        // est ANNULEE (rides_cancellation_ck, V13).
        UUID ride = insertOperatorRide(UUID.randomUUID(), driverA, V1, shiftA, "ACCEPTEE", 5);
        jdbc.update(
                "UPDATE fidju.rides SET status = 'ANNULEE', cancelled_at = '2026-10-30T08:05:00Z',"
                        + " cancelled_by_user_id = ?,"
                        + " cancelled_by_role = 'DRIVER', cancellation_reason = ?,"
                        + " cancelled_from_status = 'ACCEPTEE' WHERE id = ?",
                driverA,
                REASON,
                ride);
        insertEvent(ride, 1, null, "DEMANDEE", operator, "OPERATOR", null, "2026-10-30T08:00:00Z");
        insertEvent(ride, 2, "DEMANDEE", "RECHERCHE", null, "SYSTEM", null, "2026-10-30T08:00:00Z");
        insertEvent(ride, 3, "RECHERCHE", "DISPATCH_OPERATEUR", null, "SYSTEM", null, "2026-10-30T08:00:01Z");
        insertEvent(ride, 4, "DISPATCH_OPERATEUR", "ACCEPTEE", operator, "OPERATOR", null, "2026-10-30T08:02:00Z");
        insertEvent(ride, 5, "ACCEPTEE", "ANNULEE", driverA, "DRIVER", "2026-10-30T08:04:58Z",
                "2026-10-30T08:05:00Z");
        return ride;
    }

    private void insertEvent(
            UUID ride, long sequence, String fromStatus, String toStatus, UUID actor, String actorRole,
            String occurredAt, String recordedAt) {
        jdbc.update(
                "INSERT INTO fidju.ride_events (id, ride_id, sequence, from_status, to_status, actor_user_id,"
                        + " actor_role, occurred_at, recorded_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?::timestamptz,"
                        + " ?::timestamptz)",
                UUID.randomUUID(),
                ride,
                sequence,
                fromStatus,
                toStatus,
                actor,
                actorRole,
                occurredAt,
                recordedAt);
    }

    private UUID currentFare() {
        return jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
    }

    /**
     * Tablette du véhicule du service le plus récent du chauffeur, celle de V1 s'il n'en a pas : le chauffeur appelle
     * depuis la tablette de son véhicule (règle « Tablette appelante », ADR 0040).
     */
    private UUID tabletOfDriver(UUID driver) {
        List<UUID> vehicles = jdbc.query(
                "SELECT vehicle_id FROM fidju.shifts WHERE driver_id = ? ORDER BY started_at DESC",
                (row, index) -> row.getObject(1, UUID.class),
                driver);
        return !vehicles.isEmpty() && V2.equals(vehicles.get(0)) ? T2 : T1;
    }
}
