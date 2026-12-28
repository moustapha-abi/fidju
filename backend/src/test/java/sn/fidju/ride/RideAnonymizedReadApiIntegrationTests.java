package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.Period;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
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
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Lecture des courses anonymisées (L1-RID-05, partie 4, issue #322), de bout en bout : jetons signés localement,
 * sécurité, contrôleur, service, module Flotte et vraie base PostgreSQL (Testcontainers). Les courses sont écrites avec
 * toutes les données visées, puis anonymisées par la vraie tâche ({@link RideAnonymization}, horloge simulée) : la forme
 * lue est celle que la base contient réellement après l'effacement.
 *
 * <p><strong>Données de test fictives</strong> : numéros {@code +22170000000x}, noms et libellés inventés, points
 * arbitraires autour du point 0, 0.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@RecordApplicationEvents
@ExtendWith(OutputCaptureExtension.class)
class RideAnonymizedReadApiIntegrationTests {

    private static final String RIDES = "/api/v1/rides";
    private static final String KEY = "Idempotency-Key";

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000007e1");
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000007f1");

    private static final String PHONE = "+221700000008";
    private static final String NAME = "Cliente Fictive Anonymisation";
    private static final String PICKUP_LABEL = "Départ fictif de lecture";
    private static final String DROPOFF_LABEL = "Arrivée fictive de lecture";
    private static final String NOTE = "Indication fictive de lecture";
    private static final String REASON = "Motif fictif de lecture";

    /** Courses créées il y a plus de 12 mois au moment de la passe. */
    private static final String OLD = "2025-10-30T08:00:00Z";
    /** Heure du cœur pendant la passe : 13 mois après {@link #OLD}. */
    private static final Instant PASS_AT = Instant.parse("2026-11-29T10:00:00.000Z");

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private NamedParameterJdbcTemplate namedJdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private Environment environment;

    @Autowired
    private RideRepository rideRepository;

    @Autowired
    private RideQueries rideQueries;

    @Autowired
    private ApplicationEvents events;

    private UUID passenger;
    private UUID otherPassenger;
    private UUID driver;
    private UUID shift;
    private UUID fare;

    /** Courses anonymisées. */
    private UUID appCancelled;
    private UUID appSearching;
    private UUID operatorSearching;
    private UUID operatorNoLandmark;
    private UUID operatorTerminated;
    private UUID hailedNoDestination;
    private UUID operatorCancelled;
    /** Course récente, non anonymisée, du même numéro de client. */
    private UUID recentOperator;

    @BeforeEach
    void seedAndAnonymize() {
        emptyTables();
        insertVehicleAndShift();
        fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        passenger = UUID.randomUUID();
        otherPassenger = UUID.randomUUID();

        appCancelled = seed("APP", "ANNULEE", passenger, false, false, true, true, true);
        appSearching = seed("APP", "RECHERCHE", passenger, false, false, false, true, false);
        operatorSearching = seed("OPERATEUR", "RECHERCHE", null, false, true, true, true, false);
        operatorNoLandmark = seed("OPERATEUR", "DISPATCH_OPERATEUR", null, false, true, false, true, false);
        operatorTerminated = seed("OPERATEUR", "TERMINEE", null, true, true, false, true, false);
        hailedNoDestination = seed("HELEE", "EN_COURSE", null, true, false, false, false, false);
        operatorCancelled = seed("OPERATEUR", "ANNULEE", null, false, true, true, true, true);
        // Autre passager : jamais visible du premier.
        seed("APP", "RECHERCHE", otherPassenger, false, false, false, true, false);

        assertThat(task().anonymize().rides()).isEqualTo(8);

        // Course récente du même client : la passe ne la touche pas.
        recentOperator = seedAt("OPERATEUR", "RECHERCHE", null, false, true, false, true, false, "2026-11-20T08:00:00Z");
    }

    @AfterEach
    void leaveNoRide() {
        emptyTables();
    }

    private void emptyTables() {
        jdbc.update("DELETE FROM fidju.payments");
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        jdbc.update("DELETE FROM fidju.ride_idempotent_requests");
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
        jdbc.update("DELETE FROM fidju.planned_shift_changes");
        jdbc.update("DELETE FROM fidju.planned_shifts");
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
    }

    private RideAnonymization task() {
        return new RideAnonymization(
                namedJdbc,
                transactionManager,
                new RideAnonymizationProperties(Period.ofMonths(12), 50),
                Clock.fixed(PASS_AT, ZoneOffset.UTC),
                environment,
                new SimpleMeterRegistry());
    }

    // ---------------------------------------------------------------- getRide, par rôle

    @ParameterizedTest(name = "getRide en {0}")
    @ValueSource(strings = {"OPERATOR", "FLEET_MANAGER", "SUPPORT"})
    void theBackOfficeReadsEveryAnonymizedRideWithoutError(String role) throws Exception {
        for (UUID id : List.of(
                appCancelled,
                appSearching,
                operatorSearching,
                operatorNoLandmark,
                operatorTerminated,
                hailedNoDestination,
                operatorCancelled)) {
            JsonNode ride = body(as(UUID.randomUUID(), role, get(RIDES + "/" + id)).andExpect(status().isOk()));
            assertThat(ride.path("id").asText()).isEqualTo(id.toString());
            assertAnonymizedForm(ride);
        }
    }

    @Test
    void anAnonymizedOperatorRideKeepsAnEmptyPassengerSummaryAndNoLanguage() throws Exception {
        JsonNode ride = body(as(UUID.randomUUID(), "OPERATOR", get(RIDES + "/" + operatorSearching))
                .andExpect(status().isOk()));

        assertThat(ride.path("passenger").isObject()).isTrue();
        assertThat(ride.path("passenger").path("displayName").isNull()).isTrue();
        assertThat(ride.path("passenger").path("phoneNumber").isNull()).isTrue();
        assertThat(ride.has("customerLanguage")).isTrue();
        assertThat(ride.path("customerLanguage").isNull()).isTrue();
    }

    @Test
    void anAnonymizedAppRideKeepsThePassengerAccountForTheBackOfficeAndThePassenger() throws Exception {
        JsonNode forBackOffice =
                body(as(UUID.randomUUID(), "OPERATOR", get(RIDES + "/" + appSearching)).andExpect(status().isOk()));
        JsonNode forPassenger =
                body(as(passenger, "PASSENGER", get(RIDES + "/" + appSearching)).andExpect(status().isOk()));

        for (JsonNode ride : List.of(forBackOffice, forPassenger)) {
            assertAnonymizedForm(ride);
            assertThat(ride.path("passenger").path("id").asText()).isEqualTo(passenger.toString());
            assertThat(ride.path("passenger").path("displayName").isNull()).isTrue();
            assertThat(ride.path("passenger").path("phoneNumber").isNull()).isTrue();
        }
        // Le passager ne reçoit pas l'identifiant du service (minimisation inchangée).
        assertThat(forPassenger.path("shiftId").isNull()).isTrue();
    }

    @Test
    void aPassengerStillCannotReadTheAnonymizedRideOfAnotherPassenger() throws Exception {
        as(otherPassenger, "PASSENGER", get(RIDES + "/" + appSearching)).andExpect(status().isNotFound());
    }

    @Test
    void theAssignedDriverReadsHisAnonymizedRidesWithoutThePassengerAccount() throws Exception {
        JsonNode operatorRide = body(as(driver, "DRIVER", get(RIDES + "/" + operatorTerminated)).andExpect(status().isOk()));
        assertAnonymizedForm(operatorRide);
        // Vue du chauffeur : ni nom, ni numéro, ni identifiant de compte.
        assertThat(operatorRide.path("passenger").path("phoneNumber").isNull()).isTrue();
        assertThat(absentOrNull(operatorRide.path("passenger").path("id"))).isTrue();

        // Course hélée sans destination : aucun passager, arrivée à null.
        JsonNode hailed = body(as(driver, "DRIVER", get(RIDES + "/" + hailedNoDestination)).andExpect(status().isOk()));
        assertAnonymizedForm(hailed);
        assertThat(hailed.path("passenger").isNull()).isTrue();
        assertThat(hailed.path("dropoff").isNull()).isTrue();
    }

    @Test
    void aCancelledAnonymizedRideKeepsItsCancellationWithoutTheReason() throws Exception {
        for (UUID id : List.of(appCancelled, operatorCancelled)) {
            JsonNode ride = body(as(UUID.randomUUID(), "OPERATOR", get(RIDES + "/" + id)).andExpect(status().isOk()));
            JsonNode cancellation = ride.path("cancellation");
            assertThat(ride.path("status").asText()).isEqualTo("ANNULEE");
            assertThat(cancellation.isObject()).isTrue();
            assertThat(cancellation.has("reason")).isFalse();
            assertThat(cancellation.path("fromStatus").asText()).isEqualTo("RECHERCHE");
            assertThat(cancellation.path("cancelledAt").isTextual()).isTrue();
            assertThat(cancellation.path("cancelledBy").path("role").asText()).isEqualTo("OPERATOR");
            assertThat(ride.path("cancelledAt").isTextual()).isTrue();
        }
        // Le passager lit aussi sa course annulée, sans motif.
        JsonNode forPassenger = body(as(passenger, "PASSENGER", get(RIDES + "/" + appCancelled)).andExpect(status().isOk()));
        assertThat(forPassenger.path("cancellation").has("reason")).isFalse();
    }

    @Test
    void anUnpaidTerminatedAnonymizedRideKeepsItsAmountsAndItsStatus() throws Exception {
        JsonNode ride =
                body(as(UUID.randomUUID(), "FLEET_MANAGER", get(RIDES + "/" + operatorTerminated)).andExpect(status().isOk()));

        assertThat(ride.path("status").asText()).isEqualTo("TERMINEE");
        assertThat(ride.path("announcedPriceXof").asLong()).isEqualTo(500L);
        assertThat(ride.path("discountXof").asLong()).isZero();
        assertThat(ride.path("amountDueXof").asLong()).isEqualTo(500L);
        assertThat(ride.path("paymentMethod").asText()).isEqualTo("CASH");
        assertThat(ride.path("paidAt").isNull()).isTrue();
        assertThat(ride.path("driver").isNull()).isTrue();
        assertThat(ride.path("vehicle").path("plateNumber").asText()).isEqualTo("ZG-701");
        assertThat(ride.path("shiftId").asText()).isEqualTo(shift.toString());
        // Révision : 1 à l'écriture + 1 à l'anonymisation ; version inchangée.
        assertThat(ride.path("revision").asLong()).isEqualTo(2L);
        assertThat(ride.path("version").asLong()).isEqualTo(1L);
    }

    // ---------------------------------------------------------------- listRides

    @ParameterizedTest(name = "listRides en {0}")
    @ValueSource(strings = {"OPERATOR", "FLEET_MANAGER", "SUPPORT"})
    void theBackOfficeListsEveryAnonymizedRideWithoutError(String role) throws Exception {
        JsonNode page = body(as(UUID.randomUUID(), role, get(RIDES).param("limit", "50")).andExpect(status().isOk()));

        List<JsonNode> items = items(page);
        assertThat(items).hasSize(9);
        int anonymized = 0;
        for (JsonNode ride : items) {
            if (ride.path("id").asText().equals(recentOperator.toString())) {
                assertThat(ride.has("anonymizedAt") && !ride.path("anonymizedAt").isNull()).isFalse();
                assertThat(ride.path("pickup").path("label").asText()).isEqualTo(PICKUP_LABEL);
                assertThat(ride.path("passenger").path("phoneNumber").asText()).isEqualTo(PHONE);
            } else {
                assertAnonymizedForm(ride);
                anonymized++;
            }
        }
        assertThat(anonymized).isEqualTo(8);
    }

    @Test
    void thePassengerHistoryListsItsAnonymizedRidesWithoutPlacesNorError() throws Exception {
        JsonNode page = body(as(passenger, "PASSENGER", get(RIDES)).andExpect(status().isOk()));

        List<JsonNode> items = items(page);
        assertThat(items.stream().map(item -> item.path("id").asText()).collect(Collectors.toList()))
                .containsExactlyInAnyOrder(appCancelled.toString(), appSearching.toString());
        items.forEach(RideAnonymizedReadApiIntegrationTests::assertAnonymizedForm);
    }

    @Test
    void theDriverListsHisAnonymizedRidesWithoutPlacesNorError() throws Exception {
        JsonNode page = body(as(driver, "DRIVER", get(RIDES)).andExpect(status().isOk()));

        List<JsonNode> items = items(page);
        assertThat(items.stream().map(item -> item.path("id").asText()).collect(Collectors.toList()))
                .containsExactlyInAnyOrder(operatorTerminated.toString(), hailedNoDestination.toString());
        items.forEach(RideAnonymizedReadApiIntegrationTests::assertAnonymizedForm);
    }

    @Test
    void theOtherFiltersStillFindAnAnonymizedRide() throws Exception {
        assertThat(ids(get(RIDES).param("status", "TERMINEE"))).containsExactly(operatorTerminated.toString());
        assertThat(ids(get(RIDES).param("origin", "HELEE"))).containsExactly(hailedNoDestination.toString());
        assertThat(ids(get(RIDES).param("shiftId", shift.toString())))
                .containsExactlyInAnyOrder(operatorTerminated.toString(), hailedNoDestination.toString());
        assertThat(ids(get(RIDES).param("vehicleId", V1.toString())))
                .containsExactlyInAnyOrder(operatorTerminated.toString(), hailedNoDestination.toString());
        assertThat(ids(get(RIDES).param("driverId", driver.toString())))
                .containsExactlyInAnyOrder(operatorTerminated.toString(), hailedNoDestination.toString());
        assertThat(ids(get(RIDES).param("from", "2025-10-30T00:00:00Z").param("to", "2025-10-31T00:00:00Z")))
                .hasSize(8)
                .doesNotContain(recentOperator.toString());
        assertThat(ids(get(RIDES).param("status", "ANNULEE")))
                .containsExactlyInAnyOrder(appCancelled.toString(), operatorCancelled.toString());
    }

    @Test
    void theCustomerPhoneFilterFindsOnlyTheRideThatKeepsItsNumber() throws Exception {
        // Quatre courses anonymisées portaient ce numéro avant la passe ; seule la course récente le garde.
        assertThat(ids(get(RIDES).param("customerPhone", PHONE))).containsExactly(recentOperator.toString());
        assertThat(ids(get(RIDES).param("customerPhone", PHONE).param("status", "TERMINEE"))).isEmpty();
        assertThat(ids(get(RIDES).param("customerPhone", PHONE).param("origin", "OPERATEUR")))
                .containsExactly(recentOperator.toString());
    }

    // ---------------------------------------------------------------- lecture sans effet ni trace

    @Test
    void readingAnonymizedRidesChangesNothingAndPublishesNothing() throws Exception {
        String before = snapshot();
        int eventsBefore = count("SELECT count(*) FROM fidju.ride_events");

        for (String role : List.of("OPERATOR", "FLEET_MANAGER", "SUPPORT")) {
            as(UUID.randomUUID(), role, get(RIDES).param("limit", "50")).andExpect(status().isOk());
            as(UUID.randomUUID(), role, get(RIDES + "/" + operatorTerminated)).andExpect(status().isOk());
            as(UUID.randomUUID(), role, get(RIDES + "/" + operatorTerminated + "/events")).andExpect(status().isOk());
        }
        as(passenger, "PASSENGER", get(RIDES)).andExpect(status().isOk());
        as(driver, "DRIVER", get(RIDES + "/" + hailedNoDestination)).andExpect(status().isOk());

        assertThat(snapshot()).isEqualTo(before);
        assertThat(count("SELECT count(*) FROM fidju.ride_events")).isEqualTo(eventsBefore);
        assertThat(events.stream(RideStatusChanged.class).count()).isZero();
    }

    @Test
    void aReadOfAnAnonymizedRideLeavesNoNumberNameOrPlaceInTheLogs(CapturedOutput output) throws Exception {
        for (UUID id : List.of(appCancelled, operatorTerminated, hailedNoDestination, operatorCancelled)) {
            as(UUID.randomUUID(), "OPERATOR", get(RIDES + "/" + id)).andExpect(status().isOk());
            as(UUID.randomUUID(), "FLEET_MANAGER", get(RIDES + "/" + id)).andExpect(status().isOk());
            as(UUID.randomUUID(), "SUPPORT", get(RIDES + "/" + id)).andExpect(status().isOk());
        }
        as(passenger, "PASSENGER", get(RIDES + "/" + appCancelled)).andExpect(status().isOk());
        as(driver, "DRIVER", get(RIDES + "/" + operatorTerminated)).andExpect(status().isOk());
        as(UUID.randomUUID(), "OPERATOR", get(RIDES).param("limit", "50")).andExpect(status().isOk());
        as(UUID.randomUUID(), "FLEET_MANAGER", get(RIDES).param("limit", "50")).andExpect(status().isOk());
        as(passenger, "PASSENGER", get(RIDES)).andExpect(status().isOk());

        String logs = output.getAll();
        for (String secret : List.of(PHONE, "700000008", NAME, PICKUP_LABEL, DROPOFF_LABEL, NOTE, REASON)) {
            assertThat(logs).as("journaux").doesNotContain(secret);
        }
        // Aucun identifiant de course : la lecture n'écrit aucune ligne de journal applicatif.
        for (UUID id : List.of(appCancelled, appSearching, operatorTerminated, hailedNoDestination, operatorCancelled)) {
            assertThat(logs).as("journaux").doesNotContain(id.toString());
        }
    }

    @Test
    void theSupportAuditLineOfTheListHoldsIdentifiersOnly(CapturedOutput output) throws Exception {
        UUID support = UUID.randomUUID();

        as(support, "SUPPORT", get(RIDES).param("customerPhone", PHONE)).andExpect(status().isOk());

        // Trace d'accès exigée par le contrat (listRides) : comptes et identifiants de courses, jamais de donnée du client.
        assertThat(output.getAll())
                .contains("Accès du support " + support + " à la liste des courses : 1 course(s) servie(s) ["
                        + recentOperator + "], filtre par numéro du client : oui.");
        for (String secret : List.of(PHONE, "700000008", NAME, PICKUP_LABEL, DROPOFF_LABEL)) {
            assertThat(output.getAll()).as("journaux").doesNotContain(secret);
        }
    }

    // ---------------------------------------------------------------- lectures des autres modules

    @Test
    void theOtherModulesNeverGetAPlaceNorANumberFromAnAnonymizedRide() {
        assertThat(rideQueries.findSearch(operatorSearching)).isEmpty();
        assertThat(rideQueries.findOffered(operatorSearching)).isEmpty();
        assertThat(rideQueries.findOperatorCustomerPhone(operatorSearching)).isEmpty();
        assertThat(rideQueries.findOperatorCustomerPhone(recentOperator)).isPresent();
        // Identifiants gardés : le module de sécurité et la caisse lisent toujours statut et personnes.
        assertThat(rideQueries.findParties(appSearching).orElseThrow().passengerId()).isEqualTo(passenger);
    }

    @Test
    void theUnpaidRideListKeepsAnAnonymizedUnpaidRideWithoutPlaces() {
        List<RideQueries.UnpaidRide> unpaid = rideQueries.findUnpaidRides(RideQueries.UnpaidRideCriteria.none(), null, 10);

        assertThat(unpaid).hasSize(1);
        assertThat(unpaid.get(0).rideId()).isEqualTo(operatorTerminated);
        JsonNode ride = unpaid.get(0).ride();
        assertAnonymizedForm(ride);
    }

    // ---------------------------------------------------------------- écritures sur une course anonymisée

    @Test
    void theCancellationOfAnAnonymizedRideIsServedInTheAnonymizedFormWithoutItsReason() throws Exception {
        JsonNode cancelled = body(as(UUID.randomUUID(), "OPERATOR", post(RIDES + "/" + operatorSearching + "/cancel")
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"" + REASON + "\"}"))
                .andExpect(status().isOk()));

        assertThat(cancelled.path("status").asText()).isEqualTo("ANNULEE");
        assertAnonymizedForm(cancelled);
        assertThat(cancelled.path("cancellation").has("reason")).isFalse();
        assertThat(cancelled.toString()).doesNotContain(REASON);
        // La transition est journalisée comme toute transition, mais le motif et les lieux ne sont pas réécrits.
        assertThat(count("SELECT count(*) FROM fidju.ride_events WHERE ride_id = '" + operatorSearching
                        + "' AND to_status = 'ANNULEE'"))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                        "SELECT cancellation_reason IS NULL AND pickup_point IS NULL AND anonymized_at IS NOT NULL"
                                + " FROM fidju.rides WHERE id = ?",
                        Boolean.class,
                        operatorSearching))
                .isTrue();
    }

    @Test
    void aLatePaymentStillMovesAnAnonymizedTerminatedRideToPaidAndItStaysAnonymized() throws Exception {
        StoredRide paid = new TransactionTemplate(transactionManager).execute(transaction -> {
            StoredRide ride = rideRepository.lockById(operatorTerminated).orElseThrow();
            return rideRepository.updateStatus(ride, ride.paid(UUID.randomUUID(), 500L, PASS_AT));
        });

        assertThat(paid.status()).isEqualTo(RideStatus.PAYEE);
        assertThat(paid.anonymizedAt()).isNotNull();
        assertThat(paid.pickup()).isNull();

        JsonNode ride = body(as(UUID.randomUUID(), "OPERATOR", get(RIDES + "/" + operatorTerminated))
                .andExpect(status().isOk()));
        assertThat(ride.path("status").asText()).isEqualTo("PAYEE");
        assertThat(ride.path("paymentStatus").asText()).isEqualTo("SUCCEEDED");
        assertThat(ride.path("finalPriceXof").asLong()).isEqualTo(500L);
        assertThat(ride.path("paidAt").isTextual()).isTrue();
        assertAnonymizedForm(ride);
    }

    // ---------------------------------------------------------------- journal et cas limite du chauffeur

    @Test
    void theCancellationEventOfAnAnonymizedRideHasNoReasonNorPositionForBackOfficePassengerAndDriver() throws Exception {
        UUID assignedCancelled = seed("OPERATEUR", "ANNULEE", null, true, true, true, true, true);
        assertThat(task().anonymize().rides()).isEqualTo(1);
        for (UUID id : List.of(appCancelled, operatorCancelled, assignedCancelled)) {
            insertCancellationEvent(id);
        }

        for (String role : List.of("OPERATOR", "FLEET_MANAGER", "SUPPORT")) {
            for (UUID id : List.of(appCancelled, operatorCancelled, assignedCancelled)) {
                assertCancellationEvent(
                        body(as(UUID.randomUUID(), role, get(RIDES + "/" + id + "/events")).andExpect(status().isOk())));
            }
        }
        assertCancellationEvent(
                body(as(passenger, "PASSENGER", get(RIDES + "/" + appCancelled + "/events")).andExpect(status().isOk())));
        assertCancellationEvent(
                body(as(driver, "DRIVER", get(RIDES + "/" + assignedCancelled + "/events")).andExpect(status().isOk())));
    }

    @ParameterizedTest(name = "course opérateur anonymisée {0}, attribuée au chauffeur")
    @ValueSource(strings = {"ACCEPTEE", "SUR_PLACE"})
    void aDriverNeverSeesTheNumberOrNameOfAnAnonymizedOperatorRideEvenWhereHeNormallyWould(String status)
            throws Exception {
        // Un chauffeur n'a qu'une course active (rides_active_driver_uk) : la course hélée en cours de la préparation
        // commune est terminée avant de semer la course attribuée.
        jdbc.update("UPDATE fidju.rides SET status = 'TERMINEE' WHERE id = ?", hailedNoDestination);
        UUID id = seed("OPERATEUR", status, null, true, true, false, true, false);
        assertThat(task().anonymize().rides()).isEqualTo(1);

        JsonNode ride = body(as(driver, "DRIVER", get(RIDES + "/" + id)).andExpect(status().isOk()));
        assertAnonymizedForm(ride);
        assertThat(ride.path("status").asText()).isEqualTo(status);
        assertThat(ride.path("passenger").path("phoneNumber").isNull()).isTrue();
        assertThat(ride.path("passenger").path("displayName").isNull()).isTrue();

        JsonNode listed = items(body(as(driver, "DRIVER", get(RIDES).param("limit", "50")).andExpect(status().isOk())))
                .stream()
                .filter(item -> item.path("id").asText().equals(id.toString()))
                .findFirst()
                .orElseThrow();
        assertAnonymizedForm(listed);
        assertThat(listed.path("passenger").path("phoneNumber").isNull()).isTrue();
        assertThat(listed.path("passenger").path("displayName").isNull()).isTrue();
    }

    /** Journal conforme : création (séquence 1, sans statut de départ), puis annulation (séquence 2). */
    private void insertCancellationEvent(UUID rideId) {
        UUID actor = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.ride_events (id, ride_id, sequence, from_status, to_status, actor_user_id,"
                        + " actor_role, occurred_at, recorded_at) VALUES (?, ?, 1, NULL, 'RECHERCHE', ?, 'OPERATOR',"
                        + " ?::timestamptz, ?::timestamptz)",
                UUID.randomUUID(),
                rideId,
                actor,
                "2025-10-30T08:00:00Z",
                "2025-10-30T08:00:00Z");
        jdbc.update(
                "INSERT INTO fidju.ride_events (id, ride_id, sequence, from_status, to_status, actor_user_id,"
                        + " actor_role, occurred_at, recorded_at) VALUES (?, ?, 2, 'RECHERCHE', 'ANNULEE', ?, 'OPERATOR',"
                        + " ?::timestamptz, ?::timestamptz)",
                UUID.randomUUID(),
                rideId,
                actor,
                "2025-10-30T08:05:00Z",
                "2025-10-30T08:05:00Z");
    }

    private static void assertCancellationEvent(JsonNode page) {
        List<JsonNode> cancellations = items(page).stream()
                .filter(item -> item.path("toStatus").asText().equals("ANNULEE"))
                .collect(Collectors.toList());
        assertThat(cancellations).hasSize(1);
        JsonNode event = cancellations.get(0);
        assertThat(event.has("reason") && event.path("reason").isNull()).as("reason null").isTrue();
        assertThat(event.has("position") && event.path("position").isNull()).as("position null").isTrue();
        assertThat(event.toString()).doesNotContain(REASON);
    }

    // ---------------------------------------------------------------- outils

    /** Forme d'une course anonymisée (contrat 3.12.0, schéma {@code Ride}, « Course anonymisée »). */
    private static void assertAnonymizedForm(JsonNode ride) {
        assertThat(ride.path("anonymizedAt").isTextual()).as("anonymizedAt").isTrue();
        // pickup : clé absente ; dropoff et langue : null.
        assertThat(ride.has("pickup")).as("pickup absent").isFalse();
        assertThat(ride.has("dropoff") && ride.path("dropoff").isNull()).as("dropoff null").isTrue();
        assertThat(ride.has("customerLanguage") && ride.path("customerLanguage").isNull())
                .as("customerLanguage null")
                .isTrue();
        JsonNode passenger = ride.path("passenger");
        if (passenger.isObject()) {
            assertThat(passenger.path("displayName").isNull()).as("displayName null").isTrue();
            assertThat(passenger.path("phoneNumber").isNull()).as("phoneNumber null").isTrue();
        }
        if (ride.path("cancellation").isObject()) {
            assertThat(ride.path("cancellation").has("reason")).as("motif absent").isFalse();
        }
        String text = ride.toString();
        for (String secret : List.of(PHONE, NAME, PICKUP_LABEL, DROPOFF_LABEL, NOTE, REASON, "\"point\"", "\"lat\"")) {
            assertThat(text).as("corps de réponse").doesNotContain(secret);
        }
    }

    private static boolean absentOrNull(JsonNode node) {
        return node.isMissingNode() || node.isNull();
    }

    private static List<JsonNode> items(JsonNode page) {
        List<JsonNode> items = new ArrayList<>();
        page.path("items").forEach(items::add);
        return items;
    }

    private List<String> ids(MockHttpServletRequestBuilder request) throws Exception {
        JsonNode page = body(as(UUID.randomUUID(), "OPERATOR", request.param("limit", "50")).andExpect(status().isOk()));
        return items(page).stream().map(item -> item.path("id").asText()).collect(Collectors.toList());
    }

    private static JsonNode body(ResultActions actions) throws Exception {
        return JSON.readTree(actions.andReturn().getResponse().getContentAsString());
    }

    private String snapshot() {
        return jdbc.queryForList("SELECT to_jsonb(r)::text FROM fidju.rides r ORDER BY id", String.class).toString();
    }

    private int count(String sql) {
        return jdbc.queryForObject(sql, Integer.class);
    }

    private String bearer(UUID subject, String role) {
        TestTokens.Builder token =
                role.equals("DRIVER") ? TestTokens.driverOn(T1) : TestTokens.tokenFor(role);
        return token.subject(subject.toString()).bearer();
    }

    private ResultActions as(UUID subject, String role, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer(subject, role)));
    }

    private void insertVehicleAndShift() {
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status, created_at)"
                        + " VALUES (?, 'ZG-701', 'Modèle fictif', 3, 1000, 'ACTIVE', now())",
                V1);
        TestTablets.insert(jdbc, T1, V1);
        TestTablets.ensureRoleTablet(jdbc);
        driver = UUID.randomUUID();
        shift = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                        + " VALUES (?, ?, ?, 'OPEN', '2025-10-30T06:00:00Z', 1000)",
                shift,
                driver,
                V1);
    }

    private UUID seed(
            String origin,
            String status,
            UUID owner,
            boolean assigned,
            boolean customer,
            boolean landmarks,
            boolean dropoff,
            boolean cancelled) {
        return seedAt(origin, status, owner, assigned, customer, landmarks, dropoff, cancelled, OLD);
    }

    /**
     * Course écrite avec toutes les données visées par l'anonymisation : client et indication si {@code customer},
     * repères si {@code landmarks}, arrivée si {@code dropoff}, annulation complète (par un opérateur, avec un motif) si
     * {@code cancelled}.
     */
    private UUID seedAt(
            String origin,
            String status,
            UUID owner,
            boolean assigned,
            boolean customer,
            boolean landmarks,
            boolean dropoff,
            boolean cancelled,
            String createdAt) {
        UUID id = UUID.randomUUID();
        boolean started = origin.equals("HELEE") || status.equals("EN_COURSE") || status.equals("TERMINEE");
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, passenger_id, driver_id, vehicle_id,"
                        + " shift_id, pickup_point, pickup_label, pickup_landmark_id, dropoff_point, dropoff_label,"
                        + " dropoff_landmark_id, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, customer_phone, customer_name, customer_language, price_estimate_id,"
                        + " driver_note, cancelled_at, cancelled_by_user_id, cancelled_by_role, cancelled_from_status,"
                        + " cancellation_reason, created_at, started_at)"
                        + " VALUES (?, ?, ?, 1, 1, ?, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography, ?, ?,"
                        + " CASE WHEN ? THEN ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography END,"
                        + " CASE WHEN ? THEN CAST(? AS varchar) END, CASE WHEN ? AND ? THEN CAST(? AS uuid) END,"
                        + " ?, 500, 0, 500, 'CASH', ?, ?, ?, ?, ?,"
                        + " CASE WHEN ? THEN CAST(? AS timestamptz) END, CASE WHEN ? THEN CAST(? AS uuid) END,"
                        + " CASE WHEN ? THEN 'OPERATOR' END, CASE WHEN ? THEN 'RECHERCHE' END,"
                        + " CASE WHEN ? THEN CAST(? AS varchar) END, ?::timestamptz, ?::timestamptz)",
                id,
                origin,
                status,
                owner,
                assigned ? driver : null,
                assigned ? V1 : null,
                assigned ? shift : null,
                PICKUP_LABEL,
                landmarks ? UUID.randomUUID() : null,
                dropoff,
                dropoff,
                DROPOFF_LABEL,
                dropoff,
                landmarks,
                landmarks ? UUID.randomUUID() : null,
                fare,
                customer ? PHONE : null,
                customer ? NAME : null,
                customer ? "fr" : null,
                customer ? UUID.randomUUID() : null,
                customer ? NOTE : null,
                cancelled,
                "2025-10-30T08:05:00Z",
                cancelled,
                UUID.randomUUID(),
                cancelled,
                cancelled,
                cancelled,
                REASON,
                createdAt,
                started ? createdAt : null);
        return id;
    }
}
