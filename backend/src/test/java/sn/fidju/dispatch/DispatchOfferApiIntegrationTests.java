package sn.fidju.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.closeTo;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.time.Duration;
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
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.Role;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;
import sn.fidju.ride.RideStatus;
import sn.fidju.ride.RideStatusChanged;

/**
 * Réponses du chauffeur à une proposition de course (L1-DSP-01, partie 4b) de bout en bout dans le cœur : jetons signés
 * localement et contrôles réels de la sécurité (rôle et tablette appelante), contrôleur, idempotence, module Courses
 * (transition réelle, journal des événements de course) et vraie base PostgreSQL avec PostGIS (Testcontainers).
 *
 * <p>Les courses, les propositions, les services et les positions sont écrits directement en base, pour fixer leur
 * statut et leur échéance. La tâche d'expiration est espacée d'une heure : seuls les tests qui l'appellent la font
 * tourner. Les valeurs de paramètres sont celles du test, pas des valeurs de départ du produit.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0 (départ 0,1 ; 0,2), numéro de
 * test ({@code +22170000000x}), nom et motif inventés qui ne désignent personne.
 */
@SpringBootTest(
        properties = {
            "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
            "fidju.dispatch.offer-expiry.interval=1h"
        })
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@RecordApplicationEvents
@ExtendWith(OutputCaptureExtension.class)
class DispatchOfferApiIntegrationTests {

    private static final String BASE = "/api/v1/dispatch/offers";
    private static final String CURRENT = BASE + "/current";
    private static final String KEY = "Idempotency-Key";
    private static final String UTC_INSTANT = "\\d{4}-\\d{2}-\\d{2}T[0-9:.]+Z";

    private static final Duration DELIVERY_WAIT = Duration.ofSeconds(20);

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000006e1");
    private static final UUID V2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000006e2");
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000006f1");
    private static final UUID T2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000006f2");

    /** Coordonnées, numéro, nom et motif fictifs et reconnaissables, cherchés dans les réponses et les journaux. */
    private static final double POSITION_LAT = 0.4747474747;
    private static final double POSITION_LNG = 0.5858585858;
    private static final String PHONE = "+221700000007";
    private static final String CUSTOMER_NAME = "Client Fictif Proposition";
    private static final String REASON = "Motif fictif de refus tres reconnaissable";

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationEvents events;

    @Autowired
    private OfferExpiry expiry;

    private UUID driverA;
    private UUID driverB;
    private UUID shiftA;
    private UUID shiftB;

    @BeforeEach
    void twoDriversOnShift() {
        emptyTables();
        TestDatabase.owner().update("DELETE FROM fidju.dispatch_settings");
        TestDatabase.owner().update("DELETE FROM fidju.dispatch_idempotent_requests");
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.vehicle_positions");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
        insertVehicle(V1, "ZG-801");
        insertVehicle(V2, "ZG-802");
        TestTablets.insert(jdbc, T1, V1);
        TestTablets.insert(jdbc, T2, V2);
        driverA = UUID.randomUUID();
        driverB = UUID.randomUUID();
        shiftA = insertOpenShift(driverA, V1);
        shiftB = insertOpenShift(driverB, V2);
        TestTablets.ensureRoleTablet(jdbc);
    }

    @AfterEach
    void leaveNothing() {
        // Les écouteurs de RideStatusChanged tournent dans un autre fil : leurs livraisons sont terminées avant de vider
        // les tables.
        await().atMost(DELIVERY_WAIT).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.event_publication p WHERE EXISTS (SELECT 1 FROM fidju.rides r"
                                + " WHERE p.serialized_event LIKE '%' || r.id::text || '%')",
                        Integer.class))
                .isZero());
        emptyTables();
        TestDatabase.owner().update("DELETE FROM fidju.dispatch_settings");
    }

    private void emptyTables() {
        jdbc.update("DELETE FROM fidju.dispatch_offers");
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        jdbc.update("DELETE FROM fidju.ride_idempotent_requests");
    }

    // ---------------------------------------------------------------- rôles (x-roles du contrat : DRIVER)

    static Stream<Arguments> routesAndRoles() {
        return Stream.of("GET " + CURRENT, "POST " + BASE + "/" + UUID.randomUUID() + "/accept",
                        "POST " + BASE + "/" + UUID.randomUUID() + "/decline")
                .flatMap(route -> ALL_ROLES.stream().filter(role -> !role.equals("DRIVER")).sorted()
                        .map(role -> Arguments.of(route, role)));
    }

    /** {@code x-roles: [DRIVER]} : les six autres rôles sont refusés (403) avant toute lecture de la clé et du corps. */
    @ParameterizedTest(name = "{0} en {1}")
    @MethodSource("routesAndRoles")
    void onlyTheDriverRoleIsAccepted(String route, String role) throws Exception {
        UUID ride = insertRide(null, null, null, "RECHERCHE");
        UUID offer = insertOffer(ride, driverA, V1, shiftA, 1, "PENDING", -5, 3600);

        var response = mvc.perform(request(route).header(HttpHeaders.AUTHORIZATION, bearerOf(UUID.randomUUID(), role)))
                .andReturn().getResponse();

        assertThat(response.getStatus()).as(role).isEqualTo(403);
        assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("FORBIDDEN");
        assertThat(offerStatus(offer)).isEqualTo("PENDING");
        assertThat(storedResponseCount()).isZero();
    }

    @ParameterizedTest(name = "{0} sans jeton")
    @MethodSource("anonymousRoutes")
    void theRoutesRequireAToken(String route) throws Exception {
        mvc.perform(request(route).header(KEY, UUID.randomUUID().toString()))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    static Stream<String> anonymousRoutes() {
        return Stream.of("GET " + CURRENT, "POST " + BASE + "/" + UUID.randomUUID() + "/accept",
                "POST " + BASE + "/" + UUID.randomUUID() + "/decline");
    }

    // ---------------------------------------------------------------- getCurrentDispatchOffer

    @Test
    void withoutAPendingOfferTheCurrentOfferIs204() throws Exception {
        as(driverA, get(CURRENT)).andExpect(status().isNoContent()).andExpect(content().string(""));
    }

    @Test
    void thePendingOfferIsServedWithTheRideDetailsAndNoCustomerData() throws Exception {
        UUID ride = insertRide(null, null, null, "RECHERCHE");
        UUID offer = insertOffer(ride, driverA, V1, shiftA, 1, "PENDING", -5, 3600);

        String body = as(driverA, get(CURRENT))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.id").value(offer.toString()))
                .andExpect(jsonPath("$.rideId").value(ride.toString()))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.attempt").value(1))
                .andExpect(jsonPath("$.pickup.point.lat").value(closeTo(0.1, 1e-9)))
                .andExpect(jsonPath("$.pickup.point.lng").value(closeTo(0.2, 1e-9)))
                .andExpect(jsonPath("$.dropoff.point.lat").value(closeTo(0.3, 1e-9)))
                .andExpect(jsonPath("$.announcedPriceXof").value(500))
                .andExpect(jsonPath("$.amountDueXof").value(500))
                .andExpect(jsonPath("$.paymentMethod").value("CASH"))
                .andExpect(jsonPath("$.pickupEtaSeconds").value(240))
                .andExpect(jsonPath("$.pickupDistanceMeters").value(900))
                .andExpect(jsonPath("$.offeredAt").value(matchesPattern(UTC_INSTANT)))
                .andExpect(jsonPath("$.expiresAt").value(matchesPattern(UTC_INSTANT)))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain(PHONE).doesNotContain(CUSTOMER_NAME).doesNotContain("700000007");
    }

    @Test
    void theCurrentOfferIsOnlyTheCallersAndOnlyFromTheTabletOfItsVehicle() throws Exception {
        UUID ride = insertRide(null, null, null, "RECHERCHE");
        insertOffer(ride, driverA, V1, shiftA, 1, "PENDING", -5, 3600);

        // Autre chauffeur : aucune proposition.
        as(driverB, get(CURRENT)).andExpect(status().isNoContent());
        // Le chauffeur A depuis la tablette d'un autre véhicule : la proposition n'est pas rattachée à ce véhicule.
        mvc.perform(get(CURRENT).header(
                        HttpHeaders.AUTHORIZATION,
                        TestTokens.driverOn(T2).subject(driverA.toString()).bearer()))
                .andExpect(status().isNoContent());
    }

    @Test
    void anOfferWhoseDeadlineIsPassedOrAlreadyClosedIsNotTheCurrentOne() throws Exception {
        UUID ride = insertRide(null, null, null, "RECHERCHE");
        insertOffer(ride, driverA, V1, shiftA, 1, "PENDING", -7200, -3600);
        as(driverA, get(CURRENT)).andExpect(status().isNoContent());

        jdbc.update("DELETE FROM fidju.dispatch_offers");
        insertOffer(ride, driverA, V1, shiftA, 1, "DECLINED", -5, 3600);
        as(driverA, get(CURRENT)).andExpect(status().isNoContent());
    }

    // ---------------------------------------------------------------- acceptDispatchOffer : chemin nominal

    @Test
    void acceptingWithinTheDelayAssignsTheRideToTheDriverWithAJournalLineAndAnEvent(CapturedOutput output)
            throws Exception {
        UUID ride = insertRide(null, null, null, "RECHERCHE");
        UUID offer = insertOffer(ride, driverA, V1, shiftA, 1, "PENDING", -5, 3600);
        String occurredAt = "2026-11-22T08:04:59.123Z";

        String body = accept(driverA, offer, UUID.randomUUID(),
                        "{\"position\":" + position() + ",\"occurredAt\":\"" + occurredAt + "\"}")
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(header().doesNotExist(DispatchIdempotency.REPLAYED_HEADER))
                .andExpect(jsonPath("$.id").value(ride.toString()))
                .andExpect(jsonPath("$.status").value("ACCEPTEE"))
                .andExpect(jsonPath("$.version").value(3))
                .andExpect(jsonPath("$.revision").value(3))
                .andExpect(jsonPath("$.vehicle.id").value(V1.toString()))
                .andExpect(jsonPath("$.shiftId").value(shiftA.toString()))
                .andExpect(jsonPath("$.acceptedAt").value(matchesPattern(UTC_INSTANT)))
                // Numéro du client livré à la tablette à l'attribution (ADR 0019).
                .andExpect(jsonPath("$.passenger.phoneNumber").value(PHONE))
                .andReturn().getResponse().getContentAsString();
        // La position reçue n'est ni conservée ni renvoyée.
        assertThat(body).doesNotContain(String.valueOf(POSITION_LAT)).doesNotContain(String.valueOf(POSITION_LNG));

        assertThat(jdbc.queryForMap(
                        "SELECT status, version, revision, driver_id, vehicle_id, shift_id FROM fidju.rides WHERE id = ?",
                        ride))
                .containsEntry("status", "ACCEPTEE")
                .containsEntry("version", 3L)
                .containsEntry("revision", 3L)
                .containsEntry("driver_id", driverA)
                .containsEntry("vehicle_id", V1)
                .containsEntry("shift_id", shiftA);

        // Transition journalisée avec le chauffeur pour auteur et l'heure du geste.
        Map<String, Object> line = journalLine(ride);
        assertThat(line).containsEntry("from_status", "RECHERCHE")
                .containsEntry("to_status", "ACCEPTEE")
                .containsEntry("actor", driverA.toString())
                .containsEntry("actor_role", "DRIVER")
                .containsEntry("occurred", occurredAt);

        Map<String, Object> closed = jdbc.queryForMap(
                "SELECT status, closed_at IS NOT NULL AS closed FROM fidju.dispatch_offers WHERE id = ?", offer);
        assertThat(closed).containsEntry("status", "ACCEPTED").containsEntry("closed", true);

        List<RideStatusChanged> changes = events.stream(RideStatusChanged.class).toList();
        assertThat(changes).hasSize(1);
        RideStatusChanged change = changes.get(0);
        assertThat(change.fromStatus()).isEqualTo(RideStatus.RECHERCHE);
        assertThat(change.toStatus()).isEqualTo(RideStatus.ACCEPTEE);
        assertThat(change.actor()).isEqualTo(new RideStatusChanged.Actor(driverA, Role.DRIVER));
        assertThat(change.driverId()).isEqualTo(driverA);
        assertThat(change.vehicleId()).isEqualTo(V1);
        assertThat(change.shiftId()).isEqualTo(shiftA);

        // getRide sert la course attribuée au chauffeur.
        as(driverA, get("/api/v1/rides/" + ride))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTEE"));

        assertThat(output.getAll())
                .doesNotContain(PHONE).doesNotContain("700000007").doesNotContain(CUSTOMER_NAME)
                .doesNotContain(String.valueOf(POSITION_LAT)).doesNotContain(String.valueOf(POSITION_LNG));
    }

    /** Minimisation : la ligne mémorisée avec la clé ne garde ni le nom ni le numéro du client, ni les lieux. */
    @Test
    void theStoredAcceptanceResponseIsReducedToTheRideIdentifier() throws Exception {
        UUID ride = insertRide(null, null, null, "RECHERCHE");
        UUID offer = insertOffer(ride, driverA, V1, shiftA, 1, "PENDING", -5, 3600);
        accept(driverA, offer, UUID.randomUUID(), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passenger.phoneNumber").value(PHONE));

        String stored = TestDatabase.owner()
                .queryForObject("SELECT response_body::text FROM fidju.dispatch_idempotent_requests", String.class);

        assertThat(stored).contains(ride.toString())
                .doesNotContain(PHONE).doesNotContain("700000007").doesNotContain(CUSTOMER_NAME)
                .doesNotContain("pickup").doesNotContain("passenger");
    }

    /**
     * ADR 0069, décision 3 : sur une course commandée depuis l'app (compte passager renseigné), la réponse de
     * l'acceptation comme son rejeu n'ont ni {@code passenger.id}, ni l'identifiant du compte nulle part dans le corps.
     */
    @Test
    void acceptingAnAppRideNeverGivesTheDriverThePassengerAccountNorOnReplay() throws Exception {
        UUID passengerAccount = UUID.randomUUID();
        UUID ride = insertAppRide(passengerAccount);
        UUID offer = insertOffer(ride, driverA, V1, shiftA, 1, "PENDING", -5, 3600);
        UUID key = UUID.randomUUID();

        String first = accept(driverA, offer, key, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(ride.toString()))
                .andExpect(jsonPath("$.status").value("ACCEPTEE"))
                .andExpect(jsonPath("$.passenger.id").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        String replay = accept(driverA, offer, key, null)
                .andExpect(status().isOk())
                .andExpect(header().string(DispatchIdempotency.REPLAYED_HEADER, "true"))
                .andExpect(jsonPath("$.id").value(ride.toString()))
                .andExpect(jsonPath("$.passenger.id").doesNotExist())
                .andReturn().getResponse().getContentAsString();

        assertThat(first).doesNotContain(passengerAccount.toString());
        assertThat(replay).doesNotContain(passengerAccount.toString());
    }

    @Test
    void theBodyIsOptional() throws Exception {
        UUID ride = insertRide(null, null, null, "RECHERCHE");
        UUID offer = insertOffer(ride, driverA, V1, shiftA, 1, "PENDING", -5, 3600);

        accept(driverA, offer, UUID.randomUUID(), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTEE"));

        Map<String, Object> line = journalLine(ride);
        assertThat(line).containsEntry("occurred", null).containsEntry("actor", driverA.toString());
    }

    // ---------------------------------------------------------------- acceptDispatchOffer : refus

    @Test
    void acceptingAfterTheDelayIsExpiredAndNothingIsAssigned() throws Exception {
        UUID ride = insertRide(null, null, null, "RECHERCHE");
        UUID offer = insertOffer(ride, driverA, V1, shiftA, 1, "PENDING", -7200, -3600);

        expectProblem(accept(driverA, offer, UUID.randomUUID(), null), 409, "OFFER_EXPIRED");

        assertThat(rideStatus(ride)).isEqualTo("RECHERCHE");
        assertThat(eventCount(ride)).isZero();
        assertThat(events.stream(RideStatusChanged.class)).isEmpty();
        assertThat(offerStatus(offer)).isNotEqualTo("ACCEPTED");
    }

    @Test
    void acceptingAnOfferTheExpiryTaskClosedIsExpired() throws Exception {
        UUID ride = insertRide(null, null, null, "RECHERCHE");
        UUID offer = insertOffer(ride, driverA, V1, shiftA, 1, "EXPIRED", -7200, -3600);

        expectProblem(accept(driverA, offer, UUID.randomUUID(), null), 409, "OFFER_EXPIRED");

        assertThat(rideStatus(ride)).isEqualTo("RECHERCHE");
    }

    @Test
    void aSecondResponseToTheSameOfferIsAlreadyAnswered() throws Exception {
        UUID ride = insertRide(null, null, null, "RECHERCHE");
        UUID offer = insertOffer(ride, driverA, V1, shiftA, 1, "PENDING", -5, 3600);
        accept(driverA, offer, UUID.randomUUID(), null).andExpect(status().isOk());

        // Autre clé d'idempotence : c'est une autre action du chauffeur, qui trouve la proposition déjà traitée.
        expectProblem(accept(driverA, offer, UUID.randomUUID(), null), 409, "OFFER_ALREADY_ANSWERED");
        expectProblem(decline(driverA, offer, UUID.randomUUID(), null), 409, "OFFER_ALREADY_ANSWERED");

        assertThat(eventCount(ride)).isEqualTo(1);
        assertThat(offerStatus(offer)).isEqualTo("ACCEPTED");
    }

    @Test
    void anOfferAlreadyDeclinedOrWithdrawnIsAlreadyAnswered() throws Exception {
        UUID ride = insertRide(null, null, null, "RECHERCHE");
        UUID declined = insertOffer(ride, driverA, V1, shiftA, 1, "DECLINED", -5, 3600);
        expectProblem(accept(driverA, declined, UUID.randomUUID(), null), 409, "OFFER_ALREADY_ANSWERED");
        expectProblem(decline(driverA, declined, UUID.randomUUID(), null), 409, "OFFER_ALREADY_ANSWERED");

        UUID withdrawn = insertOffer(ride, driverA, V1, shiftA, 2, "WITHDRAWN", -5, 3600);
        expectProblem(accept(driverA, withdrawn, UUID.randomUUID(), null), 409, "OFFER_ALREADY_ANSWERED");

        assertThat(rideStatus(ride)).isEqualTo("RECHERCHE");
        assertThat(eventCount(ride)).isZero();
    }

    /** Une proposition d'un autre chauffeur, d'un autre véhicule ou inconnue : même réponse, qui ne révèle rien. */
    @Test
    void anotherDriversOfferIsNotFoundForBothResponses() throws Exception {
        UUID ride = insertRide(null, null, null, "RECHERCHE");
        UUID offer = insertOffer(ride, driverA, V1, shiftA, 1, "PENDING", -5, 3600);

        expectProblem(accept(driverB, offer, UUID.randomUUID(), null), 404, "RESOURCE_NOT_FOUND");
        expectProblem(decline(driverB, offer, UUID.randomUUID(), null), 404, "RESOURCE_NOT_FOUND");
        // Le chauffeur A depuis la tablette d'un autre véhicule (ADR 0040).
        String fromOtherTablet = TestTokens.driverOn(T2).subject(driverA.toString()).bearer();
        expectProblem(mvc.perform(post(BASE + "/" + offer + "/accept")
                        .header(HttpHeaders.AUTHORIZATION, fromOtherTablet)
                        .header(KEY, UUID.randomUUID().toString())), 404, "RESOURCE_NOT_FOUND");
        expectProblem(accept(driverA, UUID.randomUUID(), UUID.randomUUID(), null), 404, "RESOURCE_NOT_FOUND");

        assertThat(offerStatus(offer)).isEqualTo("PENDING");
        assertThat(rideStatus(ride)).isEqualTo("RECHERCHE");
        assertThat(eventCount(ride)).isZero();
    }

    @Test
    void whenTheRideWasCancelledMeanwhileTheOfferIsWithdrawnAndTheAnswerIsAlreadyAnswered() throws Exception {
        UUID ride = insertRide(null, null, null, "ANNULEE");
        UUID offer = insertOffer(ride, driverA, V1, shiftA, 1, "PENDING", -5, 3600);

        expectProblem(accept(driverA, offer, UUID.randomUUID(), null), 409, "OFFER_ALREADY_ANSWERED");

        assertThat(offerStatus(offer)).isEqualTo("WITHDRAWN");
        assertThat(rideStatus(ride)).isEqualTo("ANNULEE");
        assertThat(eventCount(ride)).isZero();
    }

    @Test
    void aDriverAlreadyOnARideIsNotAvailableAndTheOfferStaysPending() throws Exception {
        UUID ride = insertRide(null, null, null, "RECHERCHE");
        UUID offer = insertOffer(ride, driverA, V1, shiftA, 1, "PENDING", -5, 3600);
        UUID active = insertRide(driverA, V1, shiftA, "ACCEPTEE");

        expectProblem(accept(driverA, offer, UUID.randomUUID(), null), 409, "DRIVER_NOT_AVAILABLE");

        assertThat(offerStatus(offer)).isEqualTo("PENDING");
        assertThat(rideStatus(ride)).isEqualTo("RECHERCHE");
        assertThat(rideStatus(active)).isEqualTo("ACCEPTEE");
        assertThat(eventCount(ride)).isZero();
    }

    @Test
    void acceptingWithTheServiceClosedIsNotAvailableAndTheOfferStaysPending() throws Exception {
        UUID ride = insertRide(null, null, null, "RECHERCHE");
        UUID offer = insertOffer(ride, driverA, V1, shiftA, 1, "PENDING", -5, 3600);
        closeShift(shiftA);

        expectProblem(accept(driverA, offer, UUID.randomUUID(), null), 409, "DRIVER_NOT_AVAILABLE");

        assertNothingAssigned(ride, offer);
    }

    /**
     * Le service ouvert du chauffeur n'est pas celui de la proposition : {@code lockIfAvailable} relit son service ouvert
     * et l'attribution exige que son service et son véhicule soient ceux de la proposition.
     */
    @Test
    void acceptingWhileOnAnotherShiftOfTheSameVehicleIsNotAvailableAndTheOfferStaysPending() throws Exception {
        UUID ride = insertRide(null, null, null, "RECHERCHE");
        UUID offer = insertOffer(ride, driverA, V1, shiftA, 1, "PENDING", -5, 3600);
        closeShift(shiftA);
        insertOpenShift(driverA, V1);

        expectProblem(accept(driverA, offer, UUID.randomUUID(), null), 409, "DRIVER_NOT_AVAILABLE");

        assertNothingAssigned(ride, offer);
    }

    @Test
    void acceptingWhileOnAShiftOfAnotherVehicleIsNotAvailableAndTheOfferStaysPending() throws Exception {
        UUID ride = insertRide(null, null, null, "RECHERCHE");
        UUID offer = insertOffer(ride, driverA, V1, shiftA, 1, "PENDING", -5, 3600);
        UUID otherVehicle = UUID.fromString("0190d0a0-0000-7000-8000-0000000006e3");
        insertVehicle(otherVehicle, "ZG-803");
        closeShift(shiftA);
        insertOpenShift(driverA, otherVehicle);

        // La tablette appelante reste celle du véhicule de la proposition : la proposition est bien trouvée.
        expectProblem(accept(driverA, offer, UUID.randomUUID(), null), 409, "DRIVER_NOT_AVAILABLE");

        assertNothingAssigned(ride, offer);
    }

    @ParameterizedTest
    @ValueSource(strings = {"MAINTENANCE", "RETIRED"})
    void acceptingOnAVehicleThatIsNotActiveIsNotAvailableAndTheOfferStaysPending(String vehicleStatus)
            throws Exception {
        UUID ride = insertRide(null, null, null, "RECHERCHE");
        UUID offer = insertOffer(ride, driverA, V1, shiftA, 1, "PENDING", -5, 3600);
        jdbc.update("UPDATE fidju.vehicles SET status = ? WHERE id = ?", vehicleStatus, V1);

        expectProblem(accept(driverA, offer, UUID.randomUUID(), null), 409, "DRIVER_NOT_AVAILABLE");

        assertNothingAssigned(ride, offer);
    }

    /** Un refus métier est mémorisé avec la clé et rejoué à l'identique, sans nouvelle écriture. */
    @Test
    void aNotAvailableRefusalIsStoredWithTheKeyAndReplayedIdentically() throws Exception {
        UUID ride = insertRide(null, null, null, "RECHERCHE");
        UUID offer = insertOffer(ride, driverA, V1, shiftA, 1, "PENDING", -5, 3600);
        closeShift(shiftA);
        UUID key = UUID.randomUUID();
        expectProblem(accept(driverA, offer, key, null), 409, "DRIVER_NOT_AVAILABLE");

        expectProblem(accept(driverA, offer, key, null), 409, "DRIVER_NOT_AVAILABLE")
                .andExpect(header().string(DispatchIdempotency.REPLAYED_HEADER, "true"));

        assertThat(storedResponseCount()).isEqualTo(1);
        assertNothingAssigned(ride, offer);
    }

    // ---------------------------------------------------------------- declineDispatchOffer

    /** Refus depuis la tablette d'un autre véhicule que celui de la proposition (ADR 0040) : même 404 que l'acceptation. */
    @Test
    void decliningFromTheTabletOfAnotherVehicleIsNotFoundAndNothingIsWritten() throws Exception {
        saveSettings(1500, 3600, 3);
        UUID ride = insertRide(null, null, null, "RECHERCHE");
        UUID offer = insertOffer(ride, driverA, V1, shiftA, 1, "PENDING", -5, 3600);
        // Un candidat suivant existe : s'il y avait traitement, une deuxième proposition apparaîtrait.
        insertPosition(V2, shiftB, 0.1005);
        String fromOtherTablet = TestTokens.driverOn(T2).subject(driverA.toString()).bearer();

        expectProblem(mvc.perform(post(BASE + "/" + offer + "/decline")
                        .header(HttpHeaders.AUTHORIZATION, fromOtherTablet)
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"" + REASON + "\"}")), 404, "RESOURCE_NOT_FOUND");

        assertThat(offerStatus(offer)).isEqualTo("PENDING");
        assertThat(offersOf(ride)).hasSize(1);
        assertThat(rideStatus(ride)).isEqualTo("RECHERCHE");
        assertThat(eventCount(ride)).isZero();
        assertThat(events.stream(RideStatusChanged.class)).isEmpty();
        // Seul le refus lui-même est mémorisé avec la clé (DispatchIdempotency) ; la proposition reste celle du chauffeur.
        assertThat(storedResponseCount()).isEqualTo(1);
        as(driverA, get(CURRENT)).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(offer.toString()));
        as(driverB, get(CURRENT)).andExpect(status().isNoContent());
    }

    @Test
    void decliningProposesTheRideToTheNextCandidateAndLeavesTheRideStatusUnchanged(CapturedOutput output)
            throws Exception {
        saveSettings(1500, 3600, 3);
        UUID ride = insertRide(null, null, null, "RECHERCHE");
        UUID offerA = insertOffer(ride, driverA, V1, shiftA, 1, "PENDING", -5, 3600);
        insertPosition(V2, shiftB, 0.1005);

        String body = decline(driverA, offerA, UUID.randomUUID(), "{\"reason\":\"" + REASON + "\"}")
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.id").value(offerA.toString()))
                .andExpect(jsonPath("$.rideId").value(ride.toString()))
                .andExpect(jsonPath("$.status").value("DECLINED"))
                .andExpect(jsonPath("$.attempt").value(1))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain(REASON).doesNotContain(PHONE);

        List<Map<String, Object>> offers = offersOf(ride);
        assertThat(offers).hasSize(2);
        assertThat(offers.get(0)).containsEntry("status", "DECLINED").containsEntry("closed", true);
        assertThat(offers.get(1))
                .containsEntry("attempt", 2)
                .containsEntry("driver_id", driverB)
                .containsEntry("status", "PENDING");
        // Le refus ne change pas le statut de la course et n'écrit aucune ligne de journal.
        assertThat(rideStatus(ride)).isEqualTo("RECHERCHE");
        assertThat(eventCount(ride)).isZero();
        assertThat(events.stream(RideStatusChanged.class)).isEmpty();
        // Le chauffeur qui a refusé n'a plus de proposition en attente ; le suivant a la sienne.
        as(driverA, get(CURRENT)).andExpect(status().isNoContent());
        as(driverB, get(CURRENT)).andExpect(status().isOk()).andExpect(jsonPath("$.attempt").value(2));

        assertThat(output.getAll()).doesNotContain(REASON).doesNotContain(PHONE).doesNotContain("700000007");
    }

    @Test
    void theDriverWhoDeclinedIsNeverOfferedTheSameRideAgain() throws Exception {
        saveSettings(1500, 3600, 5);
        UUID ride = insertRide(null, null, null, "RECHERCHE");
        UUID offerA = insertOffer(ride, driverA, V1, shiftA, 1, "PENDING", -5, 3600);
        // Seul le chauffeur A a une position : après son refus, aucun autre candidat.
        insertPosition(V1, shiftA, 0.1005);

        decline(driverA, offerA, UUID.randomUUID(), null).andExpect(status().isOk());

        assertThat(offersOf(ride)).hasSize(1);
        assertThat(rideStatus(ride)).isEqualTo("DISPATCH_OPERATEUR");
    }

    @Test
    void decliningWithNoCandidateLeftHandsTheRideToTheOperatorWithAJournalLine() throws Exception {
        saveSettings(1500, 3600, 3);
        UUID ride = insertRide(null, null, null, "RECHERCHE");
        UUID offerA = insertOffer(ride, driverA, V1, shiftA, 1, "PENDING", -5, 3600);

        decline(driverA, offerA, UUID.randomUUID(), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DECLINED"));

        assertThat(rideStatus(ride)).isEqualTo("DISPATCH_OPERATEUR");
        assertThat(offersOf(ride)).hasSize(1);
        Map<String, Object> line = journalLine(ride);
        assertThat(line).containsEntry("from_status", "RECHERCHE")
                .containsEntry("to_status", "DISPATCH_OPERATEUR")
                .containsEntry("actor_role", "SYSTEM")
                .containsEntry("actor", null);
        List<RideStatusChanged> changes = events.stream(RideStatusChanged.class).toList();
        assertThat(changes).hasSize(1);
        assertThat(changes.get(0).toStatus()).isEqualTo(RideStatus.DISPATCH_OPERATEUR);
    }

    @Test
    void decliningTheLastAllowedAttemptHandsTheRideToTheOperatorEvenWithAnotherCandidate() throws Exception {
        saveSettings(1500, 3600, 1);
        UUID ride = insertRide(null, null, null, "RECHERCHE");
        UUID offerA = insertOffer(ride, driverA, V1, shiftA, 1, "PENDING", -5, 3600);
        insertPosition(V2, shiftB, 0.1005);

        decline(driverA, offerA, UUID.randomUUID(), null).andExpect(status().isOk());

        assertThat(offersOf(ride)).hasSize(1);
        assertThat(rideStatus(ride)).isEqualTo("DISPATCH_OPERATEUR");
        assertThat(journalLine(ride)).containsEntry("actor_role", "SYSTEM");
    }

    @Test
    void decliningAfterTheDelayIsExpiredAndTheOfferIsLeftToTheExpiryTask() throws Exception {
        saveSettings(1500, 3600, 3);
        UUID ride = insertRide(null, null, null, "RECHERCHE");
        UUID offerA = insertOffer(ride, driverA, V1, shiftA, 1, "PENDING", -7200, -3600);

        expectProblem(decline(driverA, offerA, UUID.randomUUID(), null), 409, "OFFER_EXPIRED");

        assertThat(offerStatus(offerA)).isEqualTo("PENDING");
        assertThat(rideStatus(ride)).isEqualTo("RECHERCHE");
    }

    // ---------------------------------------------------------------- idempotence

    @Test
    void theSameKeyReplayedAcceptsOnceAndRepliesTheStoredResponse() throws Exception {
        UUID ride = insertRide(null, null, null, "RECHERCHE");
        UUID offer = insertOffer(ride, driverA, V1, shiftA, 1, "PENDING", -5, 3600);
        UUID key = UUID.randomUUID();
        String body = "{\"occurredAt\":\"2026-11-22T08:04:59.123Z\"}";

        String first = accept(driverA, offer, key, body).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        accept(driverA, offer, key, body)
                .andExpect(status().isOk())
                .andExpect(header().string(DispatchIdempotency.REPLAYED_HEADER, "true"))
                .andExpect(jsonPath("$.id").value(ride.toString()))
                .andExpect(jsonPath("$.status").value("ACCEPTEE"))
                .andExpect(jsonPath("$.acceptedAt").value(JsonPath.read(first, "$.acceptedAt").toString()));

        assertThat(eventCount(ride)).isEqualTo(1);
        assertThat(storedResponseCount()).isEqualTo(1);
        assertThat(events.stream(RideStatusChanged.class)).hasSize(1);
    }

    /** Le rejeu relit la course dans son état actuel : plus de numéro du client une fois la course en cours (ADR 0019). */
    @Test
    void aReplayedAcceptanceNoLongerCarriesTheCustomerNumberOnceTheRideIsInProgress() throws Exception {
        UUID ride = insertRide(null, null, null, "RECHERCHE");
        UUID offer = insertOffer(ride, driverA, V1, shiftA, 1, "PENDING", -5, 3600);
        UUID key = UUID.randomUUID();
        accept(driverA, offer, key, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passenger.phoneNumber").value(PHONE));
        jdbc.update("UPDATE fidju.rides SET status = 'EN_COURSE', started_at = now() WHERE id = ?", ride);

        String replayed = accept(driverA, offer, key, null)
                .andExpect(status().isOk())
                .andExpect(header().string(DispatchIdempotency.REPLAYED_HEADER, "true"))
                .andExpect(jsonPath("$.passenger.phoneNumber").value(nullValue()))
                .andReturn().getResponse().getContentAsString();

        assertThat(replayed).doesNotContain(PHONE).doesNotContain("700000007");
    }

    @Test
    void aReplayedAcceptanceIsRefusedOnceTheRideIsNoLongerTheDriversOnThisVehicle() throws Exception {
        UUID ride = insertRide(null, null, null, "RECHERCHE");
        UUID offer = insertOffer(ride, driverA, V1, shiftA, 1, "PENDING", -5, 3600);
        UUID key = UUID.randomUUID();
        accept(driverA, offer, key, null).andExpect(status().isOk());
        jdbc.update("UPDATE fidju.rides SET driver_id = NULL, vehicle_id = NULL, shift_id = NULL, accepted_at = NULL,"
                + " status = 'RECHERCHE' WHERE id = ?", ride);

        expectProblem(accept(driverA, offer, key, null), 404, "RESOURCE_NOT_FOUND");
    }

    @Test
    void theSameKeyReplayedDeclinesOnceAndProposesToTheNextCandidateOnce() throws Exception {
        saveSettings(1500, 3600, 3);
        UUID ride = insertRide(null, null, null, "RECHERCHE");
        UUID offerA = insertOffer(ride, driverA, V1, shiftA, 1, "PENDING", -5, 3600);
        insertPosition(V2, shiftB, 0.1005);
        UUID key = UUID.randomUUID();

        decline(driverA, offerA, key, "{\"reason\":\"Trop loin\"}").andExpect(status().isOk());
        decline(driverA, offerA, key, "{\"reason\":\"Trop loin\"}")
                .andExpect(status().isOk())
                .andExpect(header().string(DispatchIdempotency.REPLAYED_HEADER, "true"))
                .andExpect(jsonPath("$.status").value("DECLINED"));

        assertThat(offersOf(ride)).hasSize(2);
        assertThat(storedResponseCount()).isEqualTo(1);
    }

    @Test
    void aRefusalIsStoredWithTheKeyAndReplayedIdentically() throws Exception {
        UUID ride = insertRide(null, null, null, "RECHERCHE");
        UUID offer = insertOffer(ride, driverA, V1, shiftA, 1, "PENDING", -7200, -3600);
        UUID key = UUID.randomUUID();
        expectProblem(accept(driverA, offer, key, null), 409, "OFFER_EXPIRED");

        expectProblem(accept(driverA, offer, key, null), 409, "OFFER_EXPIRED")
                .andExpect(header().string(DispatchIdempotency.REPLAYED_HEADER, "true"));

        assertThat(storedResponseCount()).isEqualTo(1);
    }

    @Test
    void theSameKeyWithAnotherBodyOrAnotherOfferIsReused() throws Exception {
        UUID ride = insertRide(null, null, null, "RECHERCHE");
        UUID offer = insertOffer(ride, driverA, V1, shiftA, 1, "PENDING", -5, 3600);
        UUID key = UUID.randomUUID();
        accept(driverA, offer, key, "{\"occurredAt\":\"2026-11-22T08:04:59.123Z\"}").andExpect(status().isOk());

        expectProblem(accept(driverA, offer, key, "{\"occurredAt\":\"2026-11-22T09:00:00Z\"}"), 422,
                "IDEMPOTENCY_KEY_REUSED");
        expectProblem(decline(driverA, offer, key, null), 422, "IDEMPOTENCY_KEY_REUSED");
        expectProblem(accept(driverA, UUID.randomUUID(), key, "{\"occurredAt\":\"2026-11-22T08:04:59.123Z\"}"), 422,
                "IDEMPOTENCY_KEY_REUSED");

        assertThat(eventCount(ride)).isEqualTo(1);
    }

    @Test
    void theSameKeyFromAnotherTabletIsAnotherRequest() throws Exception {
        UUID ride = insertRide(null, null, null, "RECHERCHE");
        UUID offer = insertOffer(ride, driverA, V1, shiftA, 1, "PENDING", -5, 3600);
        UUID key = UUID.randomUUID();
        accept(driverA, offer, key, null).andExpect(status().isOk());

        // Même chauffeur et même clé depuis la tablette d'un autre véhicule : refusée, la réponse n'est jamais rejouée.
        String fromOtherTablet = TestTokens.driverOn(T2).subject(driverA.toString()).bearer();
        expectProblem(mvc.perform(post(BASE + "/" + offer + "/accept")
                        .header(HttpHeaders.AUTHORIZATION, fromOtherTablet)
                        .header(KEY, key.toString())), 422, "IDEMPOTENCY_KEY_REUSED");
    }

    // ---------------------------------------------------------------- corps et en-tête invalides

    @Test
    void theIdempotencyKeyIsRequired() throws Exception {
        UUID ride = insertRide(null, null, null, "RECHERCHE");
        UUID offer = insertOffer(ride, driverA, V1, shiftA, 1, "PENDING", -5, 3600);

        expectProblem(mvc.perform(post(BASE + "/" + offer + "/accept")
                        .header(HttpHeaders.AUTHORIZATION, bearerOf(driverA, "DRIVER"))), 400,
                "IDEMPOTENCY_KEY_MISSING");
        expectProblem(mvc.perform(post(BASE + "/" + offer + "/decline")
                        .header(HttpHeaders.AUTHORIZATION, bearerOf(driverA, "DRIVER"))), 400,
                "IDEMPOTENCY_KEY_MISSING");
        expectProblem(mvc.perform(post(BASE + "/" + offer + "/accept")
                        .header(HttpHeaders.AUTHORIZATION, bearerOf(driverA, "DRIVER"))
                        .header(KEY, "pas-un-uuid")), 400, "VALIDATION_ERROR");

        assertThat(offerStatus(offer)).isEqualTo("PENDING");
        assertThat(storedResponseCount()).isZero();
    }

    @Test
    void anInvalidBodyOrOfferIdentifierIsAValidationErrorAndNothingIsStored() throws Exception {
        UUID ride = insertRide(null, null, null, "RECHERCHE");
        UUID offer = insertOffer(ride, driverA, V1, shiftA, 1, "PENDING", -5, 3600);

        expectProblem(accept(driverA, offer, UUID.randomUUID(), "{\"position\":{\"lat\":91,\"lng\":0}}"), 400,
                        "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("position.lat"));
        expectProblem(accept(driverA, offer, UUID.randomUUID(), "{\"position\":{\"lat\":1}}"), 400,
                        "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("position.lng"));
        expectProblem(accept(driverA, offer, UUID.randomUUID(), "{\"occurredAt\":\"hier\"}"), 400,
                "VALIDATION_ERROR");
        expectProblem(decline(driverA, offer, UUID.randomUUID(), "{\"reason\":\"" + "x".repeat(501) + "\"}"), 400,
                        "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("reason"));
        expectProblem(as(driverA, post(BASE + "/pas-un-uuid/accept").header(KEY, UUID.randomUUID().toString())), 400,
                "VALIDATION_ERROR");

        assertThat(offerStatus(offer)).isEqualTo("PENDING");
        assertThat(rideStatus(ride)).isEqualTo("RECHERCHE");
        assertThat(storedResponseCount()).isZero();
    }

    @Test
    void aReasonOfExactlyFiveHundredCharactersIsAccepted() throws Exception {
        UUID ride = insertRide(null, null, null, "RECHERCHE");
        UUID offer = insertOffer(ride, driverA, V1, shiftA, 1, "PENDING", -5, 3600);

        decline(driverA, offer, UUID.randomUUID(), "{\"reason\":\"" + "x".repeat(500) + "\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DECLINED"));
    }

    // ---------------------------------------------------------------- concurrence

    /** Deux acceptations simultanées de la même proposition : une seule réussit, l'autre la trouve déjà traitée. */
    @Test
    void twoSimultaneousAcceptancesProduceASingleAssignment() throws Exception {
        UUID ride = insertRide(null, null, null, "RECHERCHE");
        UUID offer = insertOffer(ride, driverA, V1, shiftA, 1, "PENDING", -5, 3600);

        List<Integer> statuses = runTogether(
                () -> accept(driverA, offer, UUID.randomUUID(), null).andReturn().getResponse().getStatus(),
                () -> accept(driverA, offer, UUID.randomUUID(), null).andReturn().getResponse().getStatus());

        assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        assertThat(eventCount(ride)).isEqualTo(1);
        assertThat(rideStatus(ride)).isEqualTo("ACCEPTEE");
        assertThat(offerStatus(offer)).isEqualTo("ACCEPTED");
    }

    /**
     * Acceptation et expiration simultanées d'une proposition dont l'échéance est atteinte : une seule issue. La réponse
     * du chauffeur est {@code 409 OFFER_EXPIRED}, la proposition est close une seule fois et la course n'est jamais
     * attribuée ; elle est proposée au suivant ou basculée chez l'opérateur, une seule fois.
     */
    @Test
    void anAcceptanceAndTheExpiryRunningTogetherHaveASingleOutcome() throws Exception {
        saveSettings(1500, 3600, 3);
        UUID ride = insertRide(null, null, null, "RECHERCHE");
        UUID offer = insertOffer(ride, driverA, V1, shiftA, 1, "PENDING", -7200, -3600);

        List<Integer> results = runTogether(
                () -> accept(driverA, offer, UUID.randomUUID(), null).andReturn().getResponse().getStatus(),
                () -> expiry.expireDue());

        assertThat(results.get(0)).isEqualTo(409);
        assertThat(offerStatus(offer)).isEqualTo("EXPIRED");
        assertThat(rideStatus(ride)).isNotEqualTo("ACCEPTEE");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.ride_events WHERE ride_id = ? AND to_status = 'ACCEPTEE'",
                        Integer.class, ride))
                .isZero();
        // Une seule bascule chez l'opérateur (aucun autre candidat) : pas deux lignes de journal.
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.ride_events WHERE ride_id = ? AND to_status = 'DISPATCH_OPERATEUR'",
                        Integer.class, ride))
                .isEqualTo(1);
    }

    private List<Integer> runTogether(Callable<Integer> first, Callable<Integer> second) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch go = new CountDownLatch(1);
            Future<Integer> a = pool.submit(() -> {
                go.await();
                return first.call();
            });
            Future<Integer> b = pool.submit(() -> {
                go.await();
                return second.call();
            });
            go.countDown();
            List<Integer> results = new ArrayList<>();
            results.add(a.get(60, TimeUnit.SECONDS));
            results.add(b.get(60, TimeUnit.SECONDS));
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    // ---------------------------------------------------------------- outils

    /** Proposition encore en attente, course encore en recherche, rien d'attribué ni de journalisé. */
    private void assertNothingAssigned(UUID ride, UUID offer) {
        assertThat(offerStatus(offer)).isEqualTo("PENDING");
        assertThat(rideStatus(ride)).isEqualTo("RECHERCHE");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.rides WHERE id = ? AND driver_id IS NULL AND vehicle_id IS NULL"
                                + " AND shift_id IS NULL AND accepted_at IS NULL",
                        Integer.class,
                        ride))
                .isEqualTo(1);
        assertThat(eventCount(ride)).isZero();
        assertThat(events.stream(RideStatusChanged.class)).isEmpty();
        assertThat(offersOf(ride)).hasSize(1);
    }

    private void closeShift(UUID shift) {
        jdbc.update(
                "UPDATE fidju.shifts SET status = 'CLOSED', closed_by_role = 'DRIVER', ended_at = now(), end_odometer_km = start_odometer_km"
                        + " WHERE id = ?",
                shift);
    }

    private static String position() {
        return "{\"lat\":" + POSITION_LAT + ",\"lng\":" + POSITION_LNG + "}";
    }

    private static MockHttpServletRequestBuilder request(String route) {
        String[] parts = route.split(" ", 2);
        return parts[0].equals("GET") ? get(parts[1]) : post(parts[1]);
    }

    private ResultActions accept(UUID subject, UUID offer, UUID key, String body) throws Exception {
        return respond(subject, BASE + "/" + offer + "/accept", key, body);
    }

    private ResultActions decline(UUID subject, UUID offer, UUID key, String body) throws Exception {
        return respond(subject, BASE + "/" + offer + "/decline", key, body);
    }

    /** Réponse du chauffeur ; {@code body} nul : requête sans corps ni type de contenu. */
    private ResultActions respond(UUID subject, String path, UUID key, String body) throws Exception {
        MockHttpServletRequestBuilder request = post(path).header(KEY, key.toString());
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return as(subject, request);
    }

    /** Jeton du rôle ; un chauffeur appelle depuis la tablette du véhicule de son service. */
    private String bearerOf(UUID subject, String role) {
        TestTokens.Builder token = role.equals("DRIVER")
                ? TestTokens.driverOn(subject.equals(driverB) ? T2 : T1)
                : TestTokens.tokenFor(role);
        return token.subject(subject.toString()).bearer();
    }

    private ResultActions as(UUID subject, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearerOf(subject, "DRIVER")));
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

    private void saveSettings(int radiusMeters, int timeoutSeconds, int maxAttempts) {
        TestDatabase.owner().update("DELETE FROM fidju.dispatch_settings");
        TestDatabase.owner().update("INSERT INTO fidju.dispatch_settings (id, search_radius_meters,"
                + " offer_timeout_seconds, max_attempts, updated_by_user_id, updated_at)"
                + " VALUES (1, ?, ?, ?, ?, now())", radiusMeters, timeoutSeconds, maxAttempts, UUID.randomUUID());
    }

    /** Dernière position en service du véhicule, à la latitude donnée, sur la longitude du départ des courses de test. */
    private void insertPosition(UUID vehicle, UUID shift, double lat) {
        jdbc.update("INSERT INTO fidju.vehicle_positions (vehicle_id, source, recorded_at, received_at, point,"
                + " on_duty, shift_id) VALUES (?, 'TABLET', now(), now(),"
                + " ST_SetSRID(ST_MakePoint(0.2, ?), 4326)::geography, true, ?)", vehicle, lat, shift);
    }

    private List<Map<String, Object>> offersOf(UUID ride) {
        return jdbc.queryForList(
                "SELECT driver_id, attempt, status, closed_at IS NOT NULL AS closed FROM fidju.dispatch_offers"
                        + " WHERE ride_id = ? ORDER BY attempt",
                ride);
    }

    private String offerStatus(UUID offer) {
        return jdbc.queryForObject("SELECT status FROM fidju.dispatch_offers WHERE id = ?", String.class, offer);
    }

    private String rideStatus(UUID ride) {
        return jdbc.queryForObject("SELECT status FROM fidju.rides WHERE id = ?", String.class, ride);
    }

    private int eventCount(UUID ride) {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.ride_events WHERE ride_id = ?", Integer.class, ride);
    }

    private int storedResponseCount() {
        return TestDatabase.owner()
                .queryForObject("SELECT count(*) FROM fidju.dispatch_idempotent_requests", Integer.class);
    }

    /** Dernière ligne du journal des événements de la course, heures au format du contrat (UTC, millisecondes). */
    private Map<String, Object> journalLine(UUID ride) {
        return jdbc.queryForMap(
                "SELECT sequence, from_status, to_status, actor_user_id::text AS actor, actor_role,"
                        + " to_char(occurred_at AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS.MS\"Z\"') AS occurred"
                        + " FROM fidju.ride_events WHERE ride_id = ? ORDER BY sequence DESC LIMIT 1",
                ride);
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
                        + " VALUES (?, ?, ?, 'OPEN', now() - interval '2 hours', 1000)",
                id,
                driver,
                vehicle);
        return id;
    }

    /**
     * Proposition écrite directement. {@code offeredAfterSeconds} et {@code expiresAfterSeconds} sont comptées à partir de
     * maintenant (négatives : dans le passé) ; une proposition non {@code PENDING} porte une heure de clôture.
     */
    private UUID insertOffer(
            UUID ride, UUID driver, UUID vehicle, UUID shift, int attempt, String status, int offeredAfterSeconds,
            int expiresAfterSeconds) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.dispatch_offers (id, ride_id, driver_id, vehicle_id, shift_id, attempt, status,"
                        + " pickup_eta_seconds, pickup_distance_meters, offered_at, expires_at, closed_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, 240, 900, now() + make_interval(secs => ?),"
                        + " now() + make_interval(secs => ?), CASE WHEN ? = 'PENDING' THEN NULL ELSE now() END)",
                id,
                ride,
                driver,
                vehicle,
                shift,
                attempt,
                status,
                offeredAfterSeconds,
                expiresAfterSeconds,
                status);
        return id;
    }

    /** Course commandée depuis l'app par {@code passenger}, en recherche, sans client saisi. */
    private UUID insertAppRide(UUID passenger) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, passenger_id, pickup_point,"
                        + " dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof, payment_method,"
                        + " price_estimate_id, created_at) VALUES (?, 'APP', 'RECHERCHE', 2, 2, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH', ?, now())",
                id,
                passenger,
                fare,
                UUID.randomUUID());
        return id;
    }

    /**
     * Course saisie par l'opérateur, écrite directement, version et révision à 2 (aucun événement de création : le test ne
     * lit que les événements qu'il provoque). Sans chauffeur tant qu'elle est en recherche ; une course
     * {@code ANNULEE} porte une annulation fictive de l'opérateur.
     */
    private UUID insertRide(UUID driver, UUID vehicle, UUID shift, String status) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        boolean accepted = driver != null;
        boolean cancelled = status.equals("ANNULEE");
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, customer_phone, customer_name, customer_language, price_estimate_id,"
                        + " created_at, accepted_at, cancelled_at, cancelled_by_user_id, cancelled_by_role,"
                        + " cancellation_reason, cancelled_from_status) VALUES (?, 'OPERATEUR', ?, 2, 2, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH', ?, ?, 'fr', ?,"
                        + " now(), CASE WHEN ? THEN now() END, CASE WHEN ? THEN now() END, ?, ?, ?, ?)",
                id,
                status,
                driver,
                vehicle,
                shift,
                fare,
                PHONE,
                CUSTOMER_NAME,
                UUID.randomUUID(),
                accepted,
                cancelled,
                cancelled ? UUID.randomUUID() : null,
                cancelled ? "OPERATOR" : null,
                cancelled ? "Motif fictif" : null,
                cancelled ? "RECHERCHE" : null);
        return id;
    }
}
