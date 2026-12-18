package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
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
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Liste des courses ({@code listRides}, L1-RID-02, partie 2) de bout en bout dans le cœur : jetons signés localement et
 * contrôles réels de la sécurité, contrôleur, service, module Flotte, et vraie base PostgreSQL avec PostGIS
 * (Testcontainers). Les courses sont écrites directement en base, pour fixer leurs heures de création et leurs statuts.
 *
 * <p>Chaque test part de tables vides, avec deux véhicules actifs et un service ouvert par chauffeur, et laisse les
 * tables de courses vides.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0, numéros de test
 * ({@code +22170000000x}) et noms inventés qui ne désignent personne, identifiants tirés au hasard ou fabriqués.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@RecordApplicationEvents
@ExtendWith(OutputCaptureExtension.class)
class RideListApiIntegrationTests {

    private static final String RIDES = "/api/v1/rides";

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000003e1");
    private static final UUID V2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000003e2");

    /** Tablettes des véhicules V1 et V2 (ADR 0040). */
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000003f1");
    private static final UUID T2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000003f2");

    private static final String PHONE = "+221700000003";
    private static final String OTHER_PHONE = "+221700000004";
    private static final String CUSTOMER_NAME = "Cliente Fictive Liste";

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");
    private static final Set<String> READ_ROLES = Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT");

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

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
        insertVehicle(V1, "ZG-501");
        insertVehicle(V2, "ZG-502");
        TestTablets.insert(jdbc, T1, V1);
        TestTablets.insert(jdbc, T2, V2);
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
    void theListRequiresAToken() throws Exception {
        mvc.perform(get(RIDES))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    /** listRides : PASSENGER, DRIVER, OPERATOR, FLEET_MANAGER, SUPPORT ; ni ADMIN ni TABLET. */
    @ParameterizedTest(name = "listRides en {0}")
    @MethodSource("allRoles")
    void listRidesAcceptsExactlyTheRolesOfTheContract(String role) throws Exception {
        var response = as(UUID.randomUUID(), role, get(RIDES)).andReturn().getResponse();

        if (READ_ROLES.contains(role)) {
            assertThat(response.getStatus()).as(role).isEqualTo(200);
            assertThat((Object) JsonPath.read(response.getContentAsString(), "$.nextCursor")).isNull();
        } else {
            assertThat(response.getStatus()).as(role).isEqualTo(403);
            assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("FORBIDDEN");
        }
    }

    // ---------------------------------------------------------------- vue par rôle

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"OPERATOR", "FLEET_MANAGER", "SUPPORT"})
    void theBackOfficeSeesEveryRideNewestFirst(String role) throws Exception {
        UUID hailed = insertHailed(driverA, V1, shiftA, "TERMINEE", "2026-10-30T08:00:00Z");
        UUID searching = insertOperatorRide(null, null, null, "RECHERCHE", PHONE, "2026-10-30T10:00:00Z");
        UUID othersHailed = insertHailed(driverB, V2, shiftB, "EN_COURSE", "2026-10-30T09:00:00Z");

        String page = as(UUID.randomUUID(), role, get(RIDES))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.nextCursor").value(org.hamcrest.Matchers.nullValue()))
                .andReturn().getResponse().getContentAsString();

        assertThat(ids(page)).containsExactly(searching.toString(), othersHailed.toString(), hailed.toString());
        // Le back-office voit le client saisi par l'opérateur, numéro compris.
        assertThat((String) JsonPath.read(page, "$.items[0].passenger.phoneNumber")).isEqualTo(PHONE);
        assertThat((String) JsonPath.read(page, "$.items[0].passenger.displayName")).isEqualTo(CUSTOMER_NAME);
        assertThat((String) JsonPath.read(page, "$.items[0].customerLanguage")).isEqualTo("fr");
        assertThat((String) JsonPath.read(page, "$.items[1].vehicle.plateNumber")).isEqualTo("ZG-502");
        assertThat((Object) JsonPath.read(page, "$.items[1].passenger")).isNull();
    }

    /** ADR 0019 : numéro du client livré au chauffeur en ACCEPTEE et SUR_PLACE seulement. */
    @Test
    void aDriverSeesOnlyHisRidesAndTheCustomerPhoneOnlyUntilArrival() throws Exception {
        UUID hailed = insertHailed(driverA, V1, shiftA, "TERMINEE", "2026-10-30T08:00:00Z");
        UUID arrived = insertOperatorRide(driverA, V1, shiftA, "SUR_PLACE", PHONE, "2026-10-30T09:00:00Z");
        UUID completed = insertOperatorRide(driverA, V1, shiftA, "TERMINEE", PHONE, "2026-10-30T07:30:00Z");
        UUID paid = insertOperatorRide(driverA, V1, shiftA, "PAYEE", OTHER_PHONE, "2026-10-30T07:00:00Z");
        UUID inProgress = insertOperatorRide(driverB, V2, shiftB, "EN_COURSE", PHONE, "2026-10-30T10:00:00Z");
        insertOperatorRide(null, null, null, "RECHERCHE", PHONE, "2026-10-30T11:00:00Z");

        String page = as(driverA, "DRIVER", get(RIDES)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(ids(page))
                .containsExactly(arrived.toString(), hailed.toString(), completed.toString(), paid.toString());
        assertThat((String) JsonPath.read(page, "$.items[0].passenger.phoneNumber")).isEqualTo(PHONE);
        assertThat((Object) JsonPath.read(page, "$.items[2].passenger.phoneNumber")).isNull();
        assertThat((String) JsonPath.read(page, "$.items[2].passenger.displayName")).isEqualTo(CUSTOMER_NAME);
        assertThat((Object) JsonPath.read(page, "$.items[3].passenger.phoneNumber")).isNull();

        String driverBPage = as(driverB, "DRIVER", get(RIDES)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(ids(driverBPage)).containsExactly(inProgress.toString());
        assertThat((Object) JsonPath.read(driverBPage, "$.items[0].passenger.phoneNumber")).isNull();
        assertThat((String) JsonPath.read(driverBPage, "$.items[0].passenger.displayName")).isEqualTo(CUSTOMER_NAME);

        // Un filtre sur un autre chauffeur ne sort pas du périmètre.
        String others = as(driverA, "DRIVER", get(RIDES).param("driverId", driverB.toString()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(ids(others)).isEmpty();
    }

    /**
     * Règle « Tablette appelante » (contrat 3.2.0, ADR 0038 point 4) : le chauffeur ne voit que ses courses du véhicule
     * de la tablette d'où il appelle ; une tablette libre n'en montre aucune.
     */
    @Test
    void aDriverSeesOnlyHisRidesOfTheVehicleOfTheCallingTablet() throws Exception {
        UUID earlierShift = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km, ended_at,"
                        + " end_odometer_km, closed_by_role) VALUES (?, ?, ?, 'CLOSED', '2026-10-29T06:00:00Z', 1000,"
                        + " '2026-10-29T18:00:00Z', 1010, 'DRIVER')",
                earlierShift,
                driverA,
                V2);
        UUID onV1 = insertHailed(driverA, V1, shiftA, "TERMINEE", "2026-10-30T08:00:00Z");
        UUID onV2 = insertHailed(driverA, V2, earlierShift, "TERMINEE", "2026-10-29T08:00:00Z");

        String fromV1 = mvc.perform(get(RIDES).header(HttpHeaders.AUTHORIZATION,
                        TestTokens.driverOn(T1).subject(driverA.toString()).bearer()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(ids(fromV1)).containsExactly(onV1.toString());

        String fromV2 = mvc.perform(get(RIDES).header(HttpHeaders.AUTHORIZATION,
                        TestTokens.driverOn(T2).subject(driverA.toString()).bearer()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(ids(fromV2)).containsExactly(onV2.toString());

        // Un filtre sur un autre véhicule ne sort pas du périmètre de la tablette.
        String filtered = mvc.perform(get(RIDES).param("vehicleId", V2.toString()).header(HttpHeaders.AUTHORIZATION,
                        TestTokens.driverOn(T1).subject(driverA.toString()).bearer()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(ids(filtered)).isEmpty();

        String fromFreeTablet = mvc.perform(get(RIDES).header(HttpHeaders.AUTHORIZATION,
                        TestTokens.driverOn(TestTokens.ROLE_TABLET).subject(driverA.toString()).bearer()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(ids(fromFreeTablet)).isEmpty();
    }

    /**
     * Les courses hélées et saisies par l'opérateur n'ont pas de compte passager : un passager ne les voit jamais (page
     * vide, comme avant ; sa lecture de ses propres courses est éprouvée par
     * {@code PassengerRideReadApiIntegrationTests}).
     */
    @Test
    void aPassengerNeverSeesRidesWithoutAPassengerAccount() throws Exception {
        insertHailed(driverA, V1, shiftA, "TERMINEE", "2026-10-30T08:00:00Z");
        insertOperatorRide(null, null, null, "RECHERCHE", PHONE, "2026-10-30T09:00:00Z");

        as(UUID.randomUUID(), "PASSENGER", get(RIDES))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.nextCursor").value(org.hamcrest.Matchers.nullValue()));
        // Les paramètres restent contrôlés.
        expectProblem(as(UUID.randomUUID(), "PASSENGER", get(RIDES).param("limit", "0")), 400, "VALIDATION_ERROR");
    }

    /** La note du chauffeur (ADR 0033) n'apparaît dans aucune vue de la liste. */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT"})
    void noViewOfTheListCarriesTheDriverRating(String role) throws Exception {
        insertHailed(driverA, V1, shiftA, "EN_COURSE", "2026-10-30T08:00:00Z");
        insertOperatorRide(driverB, V2, shiftB, "ACCEPTEE", PHONE, "2026-10-30T09:00:00Z");

        UUID caller = role.equals("DRIVER") ? driverA : UUID.randomUUID();
        String page = as(caller, role, get(RIDES)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(ids(page)).isNotEmpty();
        assertThat(page).doesNotContain("averageRating");
        for (JsonNode item : JSON.readTree(page).get("items")) {
            assertThat(item.get("driver").isNull()).isTrue();
        }
    }

    // ---------------------------------------------------------------- filtres

    @Test
    void theFiltersOfTheContractAreApplied() throws Exception {
        UUID hailedA = insertHailed(driverA, V1, shiftA, "TERMINEE", "2026-10-30T08:00:00Z");
        UUID hailedB = insertHailed(driverB, V2, shiftB, "EN_COURSE", "2026-10-30T09:00:00Z");
        UUID searching = insertOperatorRide(null, null, null, "RECHERCHE", PHONE, "2026-10-30T10:00:00Z");
        UUID acceptedA = insertOperatorRide(driverA, V1, shiftA, "ACCEPTEE", OTHER_PHONE, "2026-10-30T11:00:00Z");

        assertThat(list(get(RIDES).param("status", "RECHERCHE").param("status", "ACCEPTEE")))
                .containsExactly(acceptedA.toString(), searching.toString());
        assertThat(list(get(RIDES).param("status", "TERMINEE,EN_COURSE")))
                .containsExactly(hailedB.toString(), hailedA.toString());
        assertThat(list(get(RIDES).param("origin", "HELEE")))
                .containsExactly(hailedB.toString(), hailedA.toString());
        assertThat(list(get(RIDES).param("origin", "OPERATEUR")))
                .containsExactly(acceptedA.toString(), searching.toString());
        assertThat(list(get(RIDES).param("driverId", driverA.toString())))
                .containsExactly(acceptedA.toString(), hailedA.toString());
        assertThat(list(get(RIDES).param("vehicleId", V2.toString()))).containsExactly(hailedB.toString());
        assertThat(list(get(RIDES).param("shiftId", shiftA.toString())))
                .containsExactly(acceptedA.toString(), hailedA.toString());
        assertThat(list(get(RIDES).param("customerPhone", PHONE))).containsExactly(searching.toString());
        // from inclus, to exclu.
        assertThat(list(get(RIDES).param("from", "2026-10-30T09:00:00Z").param("to", "2026-10-30T11:00:00Z")))
                .containsExactly(searching.toString(), hailedB.toString());
        // Filtres combinés.
        assertThat(list(get(RIDES).param("origin", "OPERATEUR").param("driverId", driverA.toString())))
                .containsExactly(acceptedA.toString());
        assertThat(list(get(RIDES).param("status", "ANNULEE"))).isEmpty();
    }

    @Test
    void theCustomerPhoneFilterIsForTheBackOfficeOnly() throws Exception {
        expectProblem(as(driverA, "DRIVER", get(RIDES).param("customerPhone", PHONE)), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("customerPhone"));
        expectProblem(as(UUID.randomUUID(), "PASSENGER", get(RIDES).param("customerPhone", PHONE)), 400,
                        "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("customerPhone"));
    }

    @ParameterizedTest(name = "{0}={1}")
    @CsvSource({
        "limit,0",
        "limit,101",
        "limit,beaucoup",
        "cursor,pas-un-curseur",
        "status,INCONNU",
        "origin,TELEPHONE",
        "driverId,pas-un-uuid",
        "customerPhone,+33612345678",
        "from,2026-10-30",
    })
    void anInvalidParameterIsRefused(String name, String value) throws Exception {
        expectProblem(as(UUID.randomUUID(), "OPERATOR", get(RIDES).param(name, value)), 400, "VALIDATION_ERROR");
    }

    @Test
    void aTooLongCursorIsRefused() throws Exception {
        expectProblem(as(UUID.randomUUID(), "OPERATOR", get(RIDES).param("cursor", "a".repeat(513))), 400,
                        "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("cursor"));
    }

    // ---------------------------------------------------------------- pagination

    @Test
    void pagesFollowEachOtherWithoutGapNorDuplicate() throws Exception {
        // Deux courses à la même heure : départagées par l'identifiant décroissant.
        UUID tieLow = UUID.fromString("0190d0a0-0000-7000-8000-000000000a01");
        UUID tieHigh = UUID.fromString("0190d0a0-0000-7000-8000-000000000a02");
        UUID newest = insertOperatorRide(null, null, null, "RECHERCHE", PHONE, "2026-10-30T12:00:00Z");
        insertOperatorRide(tieLow, null, null, null, "RECHERCHE", PHONE, "2026-10-30T11:00:00Z");
        insertOperatorRide(tieHigh, null, null, null, "RECHERCHE", PHONE, "2026-10-30T11:00:00Z");
        UUID hailed = insertHailed(driverA, V1, shiftA, "TERMINEE", "2026-10-30T10:00:00Z");
        UUID oldest = insertHailed(driverB, V2, shiftB, "TERMINEE", "2026-10-30T09:00:00Z");

        List<String> seen = new ArrayList<>();
        String cursor = null;
        int pages = 0;
        do {
            MockHttpServletRequestBuilder request = get(RIDES).param("limit", "2");
            if (cursor != null) {
                request.param("cursor", cursor);
            }
            String page = as(UUID.randomUUID(), "OPERATOR", request).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            List<String> items = ids(page);
            assertThat(items).hasSizeLessThanOrEqualTo(2);
            seen.addAll(items);
            cursor = JsonPath.read(page, "$.nextCursor");
            pages++;
        } while (cursor != null && pages < 10);

        assertThat(pages).isEqualTo(3);
        assertThat(seen).containsExactly(
                newest.toString(), tieHigh.toString(), tieLow.toString(), hailed.toString(), oldest.toString());

        // Une page pleine sans suite : pas de curseur.
        String exact = as(UUID.randomUUID(), "OPERATOR", get(RIDES).param("limit", "5"))
                .andReturn().getResponse().getContentAsString();
        assertThat(ids(exact)).hasSize(5);
        assertThat((Object) JsonPath.read(exact, "$.nextCursor")).isNull();
        // Taille par défaut : 20.
        assertThat(list(get(RIDES))).hasSize(5);
    }

    // ---------------------------------------------------------------- journaux

    @Test
    void theSupportAccessIsLoggedWithoutTheCustomerPhone(CapturedOutput output) throws Exception {
        UUID ride = insertOperatorRide(null, null, null, "RECHERCHE", PHONE, "2026-10-30T10:00:00Z");
        UUID support = UUID.randomUUID();

        as(support, "SUPPORT", get(RIDES).param("customerPhone", PHONE)).andExpect(status().isOk());
        as(UUID.randomUUID(), "OPERATOR", get(RIDES)).andExpect(status().isOk());

        assertThat(output.getAll())
                .contains("Accès du support " + support + " à la liste des courses : 1 course(s) servie(s) [" + ride
                        + "], filtre par numéro du client : oui.");
        assertThat(output.getAll()).containsOnlyOnce("Accès du support");
        for (String secret : List.of(PHONE, "700000003", CUSTOMER_NAME)) {
            assertThat(output.getAll()).as("journaux").doesNotContain(secret);
        }
    }

    // ---------------------------------------------------------------- outils

    private List<String> list(MockHttpServletRequestBuilder request) throws Exception {
        String page = as(UUID.randomUUID(), "OPERATOR", request).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return ids(page);
    }

    private static List<String> ids(String page) {
        return JsonPath.read(page, "$.items[*].id");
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

    private UUID insertHailed(UUID driver, UUID vehicle, UUID shift, String status, String createdAt) {
        UUID id = UUID.randomUUID();
        insertRide(id, "HELEE", status, driver, vehicle, shift, null, createdAt);
        return id;
    }

    private UUID insertOperatorRide(
            UUID driver, UUID vehicle, UUID shift, String status, String phone, String createdAt) {
        UUID id = UUID.randomUUID();
        insertOperatorRide(id, driver, vehicle, shift, status, phone, createdAt);
        return id;
    }

    private void insertOperatorRide(
            UUID id, UUID driver, UUID vehicle, UUID shift, String status, String phone, String createdAt) {
        insertRide(id, "OPERATEUR", status, driver, vehicle, shift, phone, createdAt);
    }

    /** Course écrite directement ; client saisi (nom fictif, langue fr) et estimation seulement avec un numéro. */
    private void insertRide(
            UUID id, String origin, String status, UUID driver, UUID vehicle, UUID shift, String phone,
            String createdAt) {
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        boolean started = origin.equals("HELEE") || status.equals("EN_COURSE");
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, customer_phone, customer_name, customer_language, price_estimate_id,"
                        + " created_at, started_at) VALUES (?, ?, ?, 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH', ?, ?, ?, ?,"
                        + " ?::timestamptz, ?::timestamptz)",
                id,
                origin,
                status,
                driver,
                vehicle,
                shift,
                fare,
                phone,
                phone == null ? null : CUSTOMER_NAME,
                phone == null ? null : "fr",
                phone == null ? null : UUID.randomUUID(),
                createdAt,
                started ? createdAt : null);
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
