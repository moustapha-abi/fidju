package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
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
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Récapitulatif d'un service ({@code getShiftSummary}, L1-DRV-01) de bout en bout dans le cœur : jetons signés
 * localement et contrôles réels de la sécurité (tablette appelante comprise), compteurs lus dans le module Courses
 * ({@code ShiftRideStatistics}), espèces et paiements mobiles lus dans le module Paiement ({@code ShiftCollections}),
 * encaissements faits par la vraie route {@code recordCashPayment}, fermeture par la vraie route {@code closeShift}, et
 * vraie base PostgreSQL (Testcontainers).
 *
 * <p>Chaque test part de tables de courses, de paiements et de remises vides, avec trois véhicules actifs et leurs
 * tablettes, et un service ouvert par chauffeur (A sur V1, B sur V2) ; il laisse ces tables vides, pour que les autres
 * classes de tests puissent vider la table des services.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0, numéro de test
 * ({@code +22170000000x}), nom et motifs inventés qui ne désignent personne.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class ShiftSummaryApiIntegrationTests {

    private static final String SHIFTS = "/api/v1/driver/shifts";
    private static final String CASH = "/api/v1/payments/cash";
    private static final String HANDOVERS = "/api/v1/cash-handovers";
    private static final String KEY = "Idempotency-Key";

    /** Attente maximale de la fin d'une livraison asynchrone des événements de course. */
    private static final Duration DELIVERY_WAIT = Duration.ofSeconds(20);

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000008e1");
    private static final UUID V2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000008e2");
    private static final UUID V3 = UUID.fromString("0190d0a0-0000-7000-8000-0000000008e3");

    /** Tablettes des véhicules V1, V2 et V3 (ADR 0040). */
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000008f1");
    private static final UUID T2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000008f2");
    private static final UUID T3 = UUID.fromString("0190d0a0-0000-7000-8000-0000000008f3");

    private static final String REASON = "Motif fictif d'ecart de recapitulatif";
    private static final String PHONE = "+221700000008";
    private static final String CUSTOMER_NAME = "Client Fictif Recapitulatif";

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");

    /** {@code x-roles} de {@code getShiftSummary}. */
    private static final Set<String> SUMMARY_ROLES = Set.of("DRIVER", "FLEET_MANAGER", "ADMIN");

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
        emptyTables();
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
        // Les créneaux planifiés (V12) référencent les véhicules et les services : supprimés d'abord.
        jdbc.update("DELETE FROM fidju.planned_shift_changes");
        jdbc.update("DELETE FROM fidju.planned_shifts");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
        insertVehicle(V1, "ZG-901");
        insertVehicle(V2, "ZG-902");
        insertVehicle(V3, "ZG-903");
        TestTablets.insert(jdbc, T1, V1);
        TestTablets.insert(jdbc, T2, V2);
        TestTablets.insert(jdbc, T3, V3);
        TestTablets.ensureRoleTablet(jdbc);
        driverA = UUID.randomUUID();
        driverB = UUID.randomUUID();
        shiftA = insertOpenShift(driverA, V1);
        shiftB = insertOpenShift(driverB, V2);
    }

    @AfterEach
    void leaveNoRidePaymentNorHandover() {
        // Les écouteurs des événements de course tournent dans un autre fil : leurs livraisons sont terminées avant de
        // vider les tables.
        await().atMost(DELIVERY_WAIT).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.event_publication p WHERE EXISTS (SELECT 1 FROM fidju.rides r"
                                + " WHERE p.serialized_event LIKE '%' || r.id::text || '%')",
                        Integer.class))
                .isZero());
        emptyTables();
    }

    private void emptyTables() {
        jdbc.update("DELETE FROM fidju.payment_idempotent_requests");
        jdbc.update("DELETE FROM fidju.payments");
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        jdbc.update("DELETE FROM fidju.ride_idempotent_requests");
        // Les remises référencent les services (cash_handovers_shift_fk) : supprimées avant eux.
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
    }

    // ---------------------------------------------------------------- rôles (x-roles du contrat)

    @Test
    void theRouteRequiresAToken() throws Exception {
        mvc.perform(get(summary(shiftA)))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    static Stream<String> allRoles() {
        return ALL_ROLES.stream().sorted();
    }

    /**
     * {@code DRIVER}, {@code FLEET_MANAGER} et {@code ADMIN} admis ; les autres rôles, {@code TABLET} compris :
     * {@code 403 FORBIDDEN}. Le chauffeur du jeton de rôle est connecté sur une tablette libre : le service d'autrui lui
     * est caché ({@code 404}).
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("allRoles")
    void theRouteAcceptsExactlyTheRolesOfTheContract(String role) throws Exception {
        var response = mvc.perform(get(summary(shiftA))
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).bearer()))
                .andReturn()
                .getResponse();

        if (role.equals("DRIVER")) {
            assertThat(response.getStatus()).as(role).isEqualTo(404);
        } else if (SUMMARY_ROLES.contains(role)) {
            assertThat(response.getStatus()).as(role).isEqualTo(200);
        } else {
            assertThat(response.getStatus()).as(role).isEqualTo(403);
            assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("FORBIDDEN");
        }
    }

    // ---------------------------------------------------------------- périmètre du chauffeur

    @Test
    void aDriverReadsTheSummaryOfHisOwnShift() throws Exception {
        asDriver(driverA, T1, get(summary(shiftA)))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.shift.id").value(shiftA.toString()))
                .andExpect(jsonPath("$.shift.driverId").value(driverA.toString()))
                .andExpect(jsonPath("$.shift.vehicle.id").value(V1.toString()))
                .andExpect(jsonPath("$.shift.vehicle.plateNumber").value("ZG-901"));
    }

    /** Service d'un autre chauffeur : même réponse qu'un service inconnu (règle du contrat sur les ressources d'autrui). */
    @Test
    void theShiftOfAnotherDriverIsNotFound() throws Exception {
        expectProblem(asDriver(driverA, T1, get(summary(shiftB))), 404, "RESOURCE_NOT_FOUND");
        expectProblem(asDriver(driverB, T2, get(summary(shiftA))), 404, "RESOURCE_NOT_FOUND");
    }

    /** Règle « Tablette appelante » : son propre service, demandé depuis la tablette d'un autre véhicule. */
    @Test
    void aDriverDoesNotReadHisShiftFromTheTabletOfAnotherVehicle() throws Exception {
        expectProblem(asDriver(driverA, T3, get(summary(shiftA))), 404, "RESOURCE_NOT_FOUND");
    }

    @ParameterizedTest
    @ValueSource(strings = {"FLEET_MANAGER", "ADMIN"})
    void anUnknownShiftIsNotFound(String role) throws Exception {
        expectProblem(asRole(role, get(summary(UUID.randomUUID()))), 404, "RESOURCE_NOT_FOUND");
    }

    @Test
    void anUnknownShiftIsNotFoundForADriverToo() throws Exception {
        expectProblem(asDriver(driverA, T1, get(summary(UUID.randomUUID()))), 404, "RESOURCE_NOT_FOUND");
    }

    // ---------------------------------------------------------------- service ouvert

    /** Service ouvert sans course : tout à zéro, aucune remise. */
    @Test
    void anOpenShiftWithoutRideHasNoHandoverAndZeroCounters() throws Exception {
        asRole("FLEET_MANAGER", get(summary(shiftA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shift.status").value("OPEN"))
                .andExpect(jsonPath("$.shift.endedAt").value(nullValue()))
                .andExpect(jsonPath("$.rideCount").value(0))
                .andExpect(jsonPath("$.ridesByOrigin.APP").value(0))
                .andExpect(jsonPath("$.ridesByOrigin.OPERATEUR").value(0))
                .andExpect(jsonPath("$.ridesByOrigin.HELEE").value(0))
                .andExpect(jsonPath("$.cancelledRideCount").value(0))
                .andExpect(jsonPath("$.cashCollectedXof").value(0))
                .andExpect(jsonPath("$.mobileMoneyCollectedXof").value(0))
                .andExpect(jsonPath("$.unpaidRideCount").value(0))
                .andExpect(jsonPath("$.cashHandoverId").value(nullValue()));
    }

    /**
     * Comptes par origine des courses terminées ou payées, courses annulées du service, course terminée non payée,
     * espèces à remettre (montants dus des courses payées en espèces) et paiements mobiles réussis. N'y entrent ni la
     * course en cours, ni la course annulée avant toute attribution (sans service), ni les courses du service de l'autre
     * chauffeur.
     */
    @Test
    void anOpenShiftCountsItsRidesByOriginItsCancelledAndUnpaidRidesAndItsCollections() throws Exception {
        rideActivityOfShiftA();

        asDriver(driverA, T1, get(summary(shiftA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shift.status").value("OPEN"))
                .andExpect(jsonPath("$.rideCount").value(5))
                .andExpect(jsonPath("$.ridesByOrigin.APP").value(1))
                .andExpect(jsonPath("$.ridesByOrigin.OPERATEUR").value(1))
                .andExpect(jsonPath("$.ridesByOrigin.HELEE").value(3))
                .andExpect(jsonPath("$.cancelledRideCount").value(1))
                // 500 (APP) + 400 (OPERATEUR, réduction de 100) + 500 (HELEE, 450 déclarés) : montants dus.
                .andExpect(jsonPath("$.cashCollectedXof").value(1_400))
                .andExpect(jsonPath("$.mobileMoneyCollectedXof").value(500))
                .andExpect(jsonPath("$.unpaidRideCount").value(1))
                .andExpect(jsonPath("$.cashHandoverId").value(nullValue()))
                .andExpect(noPersonalData());

        // Le service de l'autre chauffeur ne voit que sa propre course.
        asDriver(driverB, T2, get(summary(shiftB)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rideCount").value(1))
                .andExpect(jsonPath("$.ridesByOrigin.HELEE").value(1))
                .andExpect(jsonPath("$.cancelledRideCount").value(0))
                .andExpect(jsonPath("$.cashCollectedXof").value(500))
                .andExpect(jsonPath("$.mobileMoneyCollectedXof").value(0))
                .andExpect(jsonPath("$.unpaidRideCount").value(0));
    }

    /** Une course terminée et non payée compte dans {@code rideCount} et dans {@code unpaidRideCount}, jamais en espèces. */
    @Test
    void anUnpaidRideIsCountedAsCompletedAndUnpaid() throws Exception {
        insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0);

        asRole("ADMIN", get(summary(shiftA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rideCount").value(1))
                .andExpect(jsonPath("$.ridesByOrigin.HELEE").value(1))
                .andExpect(jsonPath("$.unpaidRideCount").value(1))
                .andExpect(jsonPath("$.cashCollectedXof").value(0));
    }

    // ---------------------------------------------------------------- service fermé

    /**
     * Service fermé : la remise créée à la fermeture est donnée, les espèces à remettre sont égales à son montant
     * attendu ({@code CashHandover.expectedAmountXof}, ADR 0012), et le récapitulatif relu est celui rendu par
     * {@code closeShift}.
     */
    @Test
    void aClosedShiftGivesItsHandoverAndTheCashEqualToItsExpectedAmount() throws Exception {
        rideActivityOfShiftAWithoutActiveRide();

        String closing = asDriver(driverA, T1, post(SHIFTS + "/" + shiftA + "/close")
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"endOdometerKm\":1010}"))
                .andExpect(status().isOk())
                // closeShift rend le même récapitulatif, compteurs compris.
                .andExpect(jsonPath("$.rideCount").value(5))
                .andExpect(jsonPath("$.ridesByOrigin.HELEE").value(3))
                .andExpect(jsonPath("$.cancelledRideCount").value(1))
                .andExpect(jsonPath("$.unpaidRideCount").value(1))
                .andExpect(jsonPath("$.mobileMoneyCollectedXof").value(500))
                .andExpect(jsonPath("$.cashCollectedXof").value(1_400))
                .andExpect(noPersonalData())
                .andReturn().getResponse().getContentAsString();
        String handoverId = JsonPath.read(closing, "$.cashHandoverId");
        assertThat(handoverId).isNotNull();

        String handover = asRole("FLEET_MANAGER", get(HANDOVERS + "/" + handoverId))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        Number expected = JsonPath.read(handover, "$.expectedAmountXof");

        for (String role : Set.of("FLEET_MANAGER", "ADMIN")) {
            asRole(role, get(summary(shiftA)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.shift.status").value("CLOSED"))
                    .andExpect(jsonPath("$.shift.endedAt").value(notNullValue()))
                    .andExpect(jsonPath("$.shift.startOdometerKm").value(1000))
                    .andExpect(jsonPath("$.shift.endOdometerKm").value(1010))
                    .andExpect(jsonPath("$.cashHandoverId").value(handoverId))
                    .andExpect(jsonPath("$.cashCollectedXof").value(expected.intValue()))
                    .andExpect(jsonPath("$.rideCount").value(5))
                    .andExpect(jsonPath("$.ridesByOrigin.APP").value(1))
                    .andExpect(jsonPath("$.ridesByOrigin.OPERATEUR").value(1))
                    .andExpect(jsonPath("$.ridesByOrigin.HELEE").value(3))
                    .andExpect(jsonPath("$.cancelledRideCount").value(1))
                    .andExpect(jsonPath("$.mobileMoneyCollectedXof").value(500))
                    .andExpect(jsonPath("$.unpaidRideCount").value(1))
                    .andExpect(noPersonalData());
        }
        assertThat(expected.longValue()).isEqualTo(1_400L);
        // Le chauffeur relit son service fermé depuis la tablette du véhicule.
        asDriver(driverA, T1, get(summary(shiftA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cashHandoverId").value(handoverId))
                .andExpect(noPersonalData());
    }

    /** Tablette enregistrée mais associée à aucun véhicule : le chauffeur ne voit pas son service. */
    @Test
    void aDriverOnAFreeTabletDoesNotReadHisShift() throws Exception {
        UUID freeTablet = TestTablets.insertFree(jdbc);

        expectProblem(asDriver(driverA, freeTablet, get(summary(shiftA))), 404, "RESOURCE_NOT_FOUND");
    }

    /**
     * Journaux : la lecture du récapitulatif, au back-office comme sur la tablette, n'écrit ni le motif d'écart, ni le
     * numéro, ni le nom du client des courses du service.
     */
    @Test
    void readingTheSummaryLogsNoPersonalData(CapturedOutput output) throws Exception {
        rideActivityOfShiftAWithoutActiveRide();
        // Seule la sortie des deux lectures est examinée, pas celle de la préparation.
        int before = output.getAll().length();

        asRole("FLEET_MANAGER", get(summary(shiftA))).andExpect(status().isOk());
        asDriver(driverA, T1, get(summary(shiftA))).andExpect(status().isOk());

        assertThat(output.getAll().substring(before))
                .doesNotContain(REASON)
                .doesNotContain(PHONE)
                .doesNotContain(PHONE.substring(4))
                .doesNotContain(CUSTOMER_NAME);
    }

    /** Le récapitulatif ne porte aucune donnée d'une course ni d'un paiement : ni motif, ni client, ni passager. */
    private static ResultMatcher noPersonalData() {
        return ResultMatcher.matchAll(
                jsonPath("$..discrepancyReason").doesNotExist(),
                jsonPath("$..customerPhone").doesNotExist(),
                jsonPath("$..customerName").doesNotExist(),
                jsonPath("$..passengerId").doesNotExist());
    }

    /**
     * Encaissement en espèces fait après la fermeture (rejeu de la file de la tablette, ADR 0012) : la remise est
     * recalculée et le récapitulatif suit son montant attendu ; la course ne compte plus comme non payée.
     */
    @Test
    void aCashPaymentAfterClosingIsFollowedByTheSummary() throws Exception {
        UUID unpaid = insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0);
        String closing = asDriver(driverA, T1, post(SHIFTS + "/" + shiftA + "/close")
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"endOdometerKm\":1010}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cashCollectedXof").value(0))
                .andExpect(jsonPath("$.unpaidRideCount").value(1))
                .andReturn().getResponse().getContentAsString();
        String handoverId = JsonPath.read(closing, "$.cashHandoverId");

        pay(driverA, T1, cashBody(unpaid, 500, null)).andExpect(status().isCreated());

        asRole("FLEET_MANAGER", get(HANDOVERS + "/" + handoverId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.expectedAmountXof").value(500));
        asRole("FLEET_MANAGER", get(summary(shiftA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cashHandoverId").value(handoverId))
                .andExpect(jsonPath("$.cashCollectedXof").value(500))
                .andExpect(jsonPath("$.rideCount").value(1))
                .andExpect(jsonPath("$.unpaidRideCount").value(0));
    }

    // ---------------------------------------------------------------- jeux de courses

    /** Activité du service A, avec une course en cours. Voir {@link #rideActivityOfShiftAWithoutActiveRide()}. */
    private void rideActivityOfShiftA() throws Exception {
        rideActivityOfShiftAWithoutActiveRide();
        // Course en cours : n'entre dans aucun compteur.
        insertRide("HELEE", "ACCEPTEE", driverA, V1, shiftA, 0);
    }

    /**
     * Service A : une course de chaque origine payée en espèces (APP 500 dus ; OPERATEUR 400 dus après une réduction de
     * 100 ; HELEE 500 dus, 450 déclarés avec un motif), une course hélée payée par paiement mobile (500), une course
     * hélée terminée non payée, une course annulée après attribution (rattachée au service) et une course annulée avant
     * toute attribution (sans service). Service B : une course hélée payée en espèces (500).
     */
    private void rideActivityOfShiftAWithoutActiveRide() throws Exception {
        UUID app = insertRide("APP", "TERMINEE", driverA, V1, shiftA, 0);
        pay(driverA, T1, cashBody(app, 500, null)).andExpect(status().isCreated());
        UUID operator = insertRide("OPERATEUR", "TERMINEE", driverA, V1, shiftA, 100);
        pay(driverA, T1, cashBody(operator, 400, null)).andExpect(status().isCreated());
        UUID shortPaid = insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0);
        pay(driverA, T1, cashBody(shortPaid, 450, REASON)).andExpect(status().isCreated());
        insertRidePaidByWave(driverA, V1, shiftA);
        insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0);
        insertCancelledRide(driverA, V1, shiftA);
        insertCancelledRide(null, null, null);

        UUID other = insertRide("HELEE", "TERMINEE", driverB, V2, shiftB, 0);
        pay(driverB, T2, cashBody(other, 500, null)).andExpect(status().isCreated());
    }

    // ---------------------------------------------------------------- outils

    private static String summary(UUID shift) {
        return "/api/v1/shifts/" + shift + "/summary";
    }

    private ResultActions asDriver(UUID driver, UUID tablet, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(
                HttpHeaders.AUTHORIZATION, TestTokens.driverOn(tablet).subject(driver.toString()).bearer()));
    }

    private ResultActions asRole(String role, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(
                HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).subject(UUID.randomUUID().toString()).bearer()));
    }

    /** Encaissement en espèces par le chauffeur, connecté sur la tablette donnée (route réelle du module Paiement). */
    private ResultActions pay(UUID driver, UUID tablet, String body) throws Exception {
        return asDriver(driver, tablet, post(CASH).header(KEY, UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static String cashBody(UUID ride, long amount, String reason) {
        return "{\"rideId\":\"" + ride + "\",\"amountXof\":" + amount
                + (reason == null ? "" : ",\"discrepancyReason\":\"" + reason + "\"") + "}";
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
                        + " VALUES (?, ?, ?, 'OPEN', '2026-11-05T06:00:00Z', 1000)",
                id,
                driver,
                vehicle);
        return id;
    }

    /**
     * Course hélée passée à {@code PAYEE} par un paiement Wave réussi de 500, écrits directement (le paiement Wave,
     * L1-PAY-02, n'existe pas encore) : paiement, puis prix final, heure, statut et identifiant du dernier paiement sur
     * la course, comme le fait le passage à {@code PAYEE} du cœur.
     */
    private void insertRidePaidByWave(UUID driver, UUID vehicle, UUID shift) {
        UUID ride = insertRide("HELEE", "TERMINEE", driver, vehicle, shift, 0);
        UUID payment = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.payments (id, ride_id, shift_id, method, status, revision, amount_xof,"
                        + " announced_price_xof, amount_due_xof, created_at, completed_at)"
                        + " VALUES (?, ?, ?, 'WAVE', 'SUCCEEDED', 1, 500, 500, 500, now(), now())",
                payment,
                ride,
                shift);
        jdbc.update(
                "UPDATE fidju.rides SET status = 'PAYEE', version = 2, revision = 2, final_price_xof = 500,"
                        + " paid_at = now(), payment_status = 'SUCCEEDED', last_payment_id = ? WHERE id = ?",
                payment,
                ride);
    }

    /**
     * Course saisie par l'opérateur puis annulée : après attribution (chauffeur, véhicule et service gardés, annulée par
     * le chauffeur depuis {@code ACCEPTEE}) ou, sans chauffeur, avant toute attribution (annulée par l'opérateur depuis
     * {@code DISPATCH_OPERATEUR}).
     */
    private void insertCancelledRide(UUID driver, UUID vehicle, UUID shift) {
        UUID ride = insertRide("OPERATEUR", "ANNULEE", driver, vehicle, shift, 0);
        boolean assigned = driver != null;
        // Annulation insérée par l'opérateur depuis DISPATCH_OPERATEUR (rides_cancellation_ck) ; précisée ici.
        jdbc.update(
                "UPDATE fidju.rides SET cancelled_at = now(), cancelled_by_user_id = ?, cancelled_by_role = ?,"
                        + " cancellation_reason = 'Motif fictif d''annulation', cancelled_from_status = ?"
                        + " WHERE id = ?",
                assigned ? driver : UUID.randomUUID(),
                assigned ? "DRIVER" : "OPERATOR",
                assigned ? "ACCEPTEE" : "DISPATCH_OPERATEUR",
                ride);
    }

    /**
     * Course écrite directement, version et révision à 1 ; prix annoncé 500 XOF, réduction donnée, montant dû en
     * conséquence. Une course saisie par l'opérateur a un client fictif et une estimation. Une course annulée est
     * insérée avec ses champs d'annulation par {@link #insertCancelledRide}.
     */
    private UUID insertRide(String origin, String status, UUID driver, UUID vehicle, UUID shift, long discount) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        boolean operator = origin.equals("OPERATEUR");
        boolean cancelled = status.equals("ANNULEE");
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, customer_phone, customer_name, customer_language, price_estimate_id,"
                        + " created_at, started_at, cancelled_at, cancelled_by_user_id, cancelled_by_role,"
                        + " cancellation_reason, cancelled_from_status, passenger_id) VALUES (?, ?, ?, 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, ?, ?, 'CASH', ?, ?, ?, ?,"
                        + " now(), now(), ?, ?, ?, ?, ?, ?)",
                id,
                origin,
                status,
                driver,
                vehicle,
                shift,
                fare,
                discount,
                500 - discount,
                operator ? PHONE : null,
                operator ? CUSTOMER_NAME : null,
                operator ? "fr" : null,
                operator ? UUID.randomUUID() : null,
                cancelled ? Timestamp.from(Instant.now()) : null,
                cancelled ? UUID.randomUUID() : null,
                cancelled ? "OPERATOR" : null,
                cancelled ? "Motif fictif d'annulation" : null,
                cancelled ? "DISPATCH_OPERATEUR" : null,
                origin.equals("APP") ? UUID.randomUUID() : null);
        return id;
    }
}
