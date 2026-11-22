package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import java.sql.Connection;
import java.sql.PreparedStatement;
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
import javax.sql.DataSource;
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
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.Role;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Annulation d'une course avec motif ({@code cancelRide}, L1-RID-04, partie 1) de bout en bout dans le cœur : jetons
 * signés localement et contrôles réels de la sécurité, contrôleur, idempotence, service, et vraie base PostgreSQL avec
 * PostGIS (Testcontainers). La course saisie par l'opérateur du cas nominal est créée par la vraie route
 * ({@code createOperatorRide}, après {@code createPriceEstimate}) ; les autres courses sont écrites directement en
 * base, pour fixer leur statut et leur chauffeur. Après la validation de la création, le module {@code dispatch} fait
 * basculer la course en {@code DISPATCH_OPERATEUR}, dans un autre fil (L1-DSP-02 : aussitôt, tant que l'attribution
 * automatique n'existe pas) : le cas nominal attend la fin de cette livraison avant d'annuler, et chaque test attend la
 * fin des livraisons avant de vider les tables.
 *
 * <p>Chaque test part de tables de courses vides, avec une zone de service de test, deux véhicules actifs et un service
 * ouvert par chauffeur, et laisse les tables de courses vides.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0, zone de service carrée
 * arbitraire, numéros de test ({@code +22170000000x}), noms et motifs inventés qui ne désignent personne.
 */
@SpringBootTest(properties = {
    "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
    // Valeur d'essai des tests (aucune valeur décidée, issue #117), comme OperatorRideApiIntegrationTests.
    "fidju.pricing.estimate-validity=10m"
})
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@RecordApplicationEvents
@ExtendWith(OutputCaptureExtension.class)
class RideCancellationApiIntegrationTests {

    private static final String RIDES = "/api/v1/rides";
    private static final String OPERATOR_RIDES = "/api/v1/operator/rides";
    private static final String ESTIMATES = "/api/v1/pricing/estimates";
    private static final String KEY = "Idempotency-Key";
    private static final String UTC_INSTANT = "\\d{4}-\\d{2}-\\d{2}T[0-9:.]+Z";

    /** Attente maximale de la fin d'une livraison asynchrone (écouteur de la bascule). */
    private static final Duration DELIVERY_WAIT = Duration.ofSeconds(20);

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000004e1");
    private static final UUID V2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000004e2");

    /** Tablettes des véhicules V1 et V2 (ADR 0040). */
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000004f1");
    private static final UUID T2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000004f2");

    /** Données de test fictives : carré arbitraire de 1 degré de côté autour de (0,5 ; 0,5). */
    private static final String TEST_SERVICE_SQUARE =
            "{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1,0],[1,1],[0,1],[0,0]]]}";

    /** Motifs, coordonnées, numéro et nom fictifs et reconnaissables, cherchés dans les journaux. */
    private static final String REASON = "Motif fictif d'annulation de test";
    private static final String OTHER_REASON = "Autre motif fictif";
    private static final double POSITION_LAT = 0.4848484848;
    private static final double POSITION_LNG = 0.5959595959;
    private static final String PHONE = "+221700000007";
    private static final String CUSTOMER_NAME = "Client Fictif Annulation";

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");
    private static final Set<String> CANCEL_ROLES = Set.of("PASSENGER", "DRIVER", "OPERATOR");

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private ApplicationEvents events;

    private UUID operator;
    private UUID driverA;
    private UUID driverB;
    private UUID shiftA;
    private UUID shiftB;

    @BeforeEach
    void aServiceZoneAndTwoDriversOnShift() {
        emptyRideTables();
        jdbc.update("DELETE FROM fidju.zones");
        jdbc.update(
                "INSERT INTO fidju.zones (id, name, type, geometry, created_at, updated_at) VALUES (?,"
                        + " 'Zone de test fictive', 'SERVICE', ST_SetSRID(ST_GeomFromGeoJSON(?), 4326)::geography,"
                        + " now(), now())",
                UUID.randomUUID(),
                TEST_SERVICE_SQUARE);
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
        insertVehicle(V1, "ZG-601");
        insertVehicle(V2, "ZG-602");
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
        // L'écouteur de la bascule tourne dans un autre fil : ses livraisons sont terminées avant de vider les tables.
        await().atMost(DELIVERY_WAIT).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.event_publication p WHERE EXISTS (SELECT 1 FROM fidju.rides r"
                                + " WHERE p.serialized_event LIKE '%' || r.id::text || '%')",
                        Integer.class))
                .isZero());
        emptyRideTables();
    }

    private void emptyRideTables() {
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        jdbc.update("DELETE FROM fidju.ride_idempotent_requests");
        jdbc.update("DELETE FROM fidju.pricing_idempotent_requests");
        jdbc.update("DELETE FROM fidju.price_estimates");
    }

    // ---------------------------------------------------------------- rôles (x-roles du contrat)

    static Stream<String> allRoles() {
        return ALL_ROLES.stream().sorted();
    }

    @Test
    void theRouteRequiresAToken() throws Exception {
        UUID ride = insertOperatorRide(null, null, null, "RECHERCHE");

        mvc.perform(post(cancelPath(ride))
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(REASON)))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        assertStatus(ride, "RECHERCHE");
    }

    /**
     * cancelRide : PASSENGER, DRIVER, OPERATOR ; les autres rôles sont refusés par le filtre (403). Sur une course
     * sans chauffeur ni compte passager, seul l'opérateur l'annule ; le chauffeur et le passager reçoivent la réponse
     * d'une course inconnue.
     */
    @ParameterizedTest(name = "cancelRide en {0}")
    @MethodSource("allRoles")
    void cancelRideAcceptsExactlyTheRolesOfTheContract(String role) throws Exception {
        UUID ride = insertOperatorRide(null, null, null, "RECHERCHE");

        var response = cancel(UUID.randomUUID(), role, ride, UUID.randomUUID(), body(REASON)).andReturn().getResponse();

        switch (role) {
            case "OPERATOR" -> assertThat(response.getStatus()).isEqualTo(200);
            case "DRIVER", "PASSENGER" -> {
                assertThat(response.getStatus()).as(role).isEqualTo(404);
                assertThat((String) JsonPath.read(response.getContentAsString(), "$.code"))
                        .isEqualTo("RESOURCE_NOT_FOUND");
            }
            default -> {
                assertThat(response.getStatus()).as(role).isEqualTo(403);
                assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("FORBIDDEN");
            }
        }
        assertStatus(ride, role.equals("OPERATOR") ? "ANNULEE" : "RECHERCHE");
        assertEventCount(ride, role.equals("OPERATOR") ? 1 : 0);
        // Un refus du filtre ne lit pas la requête : rien n'est mémorisé.
        assertStoredResponseCount(CANCEL_ROLES.contains(role) ? 1 : 0);
    }

    // ---------------------------------------------------------------- annulation nominale

    /**
     * Course saisie par la vraie route : elle bascule chez l'opérateur après sa création (L1-DSP-02), puis l'opérateur
     * l'annule depuis {@code DISPATCH_OPERATEUR}.
     */
    @Test
    void theOperatorCancelsARideHeEnteredWithAReasonAJournalLineAndAnEvent() throws Exception {
        String created = createOperatorRide();
        String rideId = JsonPath.read(created, "$.id");
        assertThat((String) JsonPath.read(created, "$.status")).isEqualTo("RECHERCHE");
        awaitDelivered(rideId);
        long published = events.stream(RideStatusChanged.class).count();
        String occurredAt = "2026-10-31T08:59:59.123Z";

        String cancelled = cancel(operator, "OPERATOR", UUID.fromString(rideId), UUID.randomUUID(),
                        body(REASON, ",\"position\":{\"lat\":" + POSITION_LAT + ",\"lng\":" + POSITION_LNG + "},"
                                + "\"occurredAt\":\"" + occurredAt + "\""))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(header().doesNotExist(RideIdempotency.REPLAYED_HEADER))
                .andExpect(jsonPath("$.id").value(rideId))
                .andExpect(jsonPath("$.status").value("ANNULEE"))
                .andExpect(jsonPath("$.version").value(4))
                .andExpect(jsonPath("$.revision").value(4))
                .andExpect(jsonPath("$.cancellation.cancelledBy.userId").value(operator.toString()))
                .andExpect(jsonPath("$.cancellation.cancelledBy.role").value("OPERATOR"))
                .andExpect(jsonPath("$.cancellation.cancelledBy.displayName").value(nullValue()))
                .andExpect(jsonPath("$.cancellation.reason").value(REASON))
                .andExpect(jsonPath("$.cancellation.fromStatus").value("DISPATCH_OPERATEUR"))
                .andExpect(jsonPath("$.cancellation.cancelledAt").value(matchesPattern(UTC_INSTANT)))
                .andExpect(jsonPath("$.cancelledAt").value(matchesPattern(UTC_INSTANT)))
                // Comportement actuel, provisoire : le numéro du client reste servi au back-office après ANNULEE ; sa
                // visibilité après la fin de la course n'est pas tranchée (issue #29).
                .andExpect(jsonPath("$.passenger.phoneNumber").value(PHONE))
                .andReturn().getResponse().getContentAsString();
        assertThat((String) JsonPath.read(cancelled, "$.cancelledAt"))
                .isEqualTo(JsonPath.read(cancelled, "$.cancellation.cancelledAt"));
        // La position reçue n'est ni conservée ni renvoyée.
        assertThat(cancelled).doesNotContain(String.valueOf(POSITION_LAT)).doesNotContain(String.valueOf(POSITION_LNG));

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT status, version, revision, cancelled_by_user_id::text AS author, cancelled_by_role,"
                        + " cancellation_reason, cancelled_from_status, cancelled_at FROM fidju.rides WHERE id = ?::uuid",
                rideId);
        assertThat(row).containsEntry("status", "ANNULEE")
                .containsEntry("version", 4L)
                .containsEntry("revision", 4L)
                .containsEntry("author", operator.toString())
                .containsEntry("cancelled_by_role", "OPERATOR")
                .containsEntry("cancellation_reason", REASON)
                .containsEntry("cancelled_from_status", "DISPATCH_OPERATEUR");
        assertThat(row.get("cancelled_at")).isNotNull();

        // Journal : création, passage à RECHERCHE, bascule en DISPATCH_OPERATEUR, puis l'annulation par l'opérateur,
        // avec l'heure du geste.
        List<Map<String, Object>> journal = jdbc.queryForList(
                "SELECT sequence, from_status, to_status, actor_user_id::text AS actor, actor_role,"
                        + " to_char(occurred_at AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS.MS\"Z\"') AS occurred,"
                        + " recorded_at FROM fidju.ride_events WHERE ride_id = ?::uuid ORDER BY sequence",
                rideId);
        assertThat(journal).hasSize(4);
        assertThat(journal.get(3)).containsEntry("sequence", 4L)
                .containsEntry("from_status", "DISPATCH_OPERATEUR")
                .containsEntry("to_status", "ANNULEE")
                .containsEntry("actor", operator.toString())
                .containsEntry("actor_role", "OPERATOR")
                .containsEntry("occurred", occurredAt);
        assertThat(journal.get(3).get("recorded_at")).isNotNull();

        // Un événement publié pour l'annulation, sans motif ni position.
        List<RideStatusChanged> statusChanges = events.stream(RideStatusChanged.class).toList();
        assertThat(statusChanges).hasSize((int) published + 1);
        RideStatusChanged change = statusChanges.get(statusChanges.size() - 1);
        assertThat(change.rideId()).hasToString(rideId);
        assertThat(change.version()).isEqualTo(4L);
        assertThat(change.revision()).isEqualTo(4L);
        assertThat(change.origin()).isEqualTo(RideOrigin.OPERATEUR);
        assertThat(change.fromStatus()).isEqualTo(RideStatus.DISPATCH_OPERATEUR);
        assertThat(change.toStatus()).isEqualTo(RideStatus.ANNULEE);
        assertThat(change.actor()).isEqualTo(new RideStatusChanged.Actor(operator, Role.OPERATOR));
        assertThat(change.passengerId()).isNull();
        assertThat(change.driverId()).isNull();
        assertThat(change.occurredAt()).hasToString(occurredAt);

        // getRide et listRides servent ensuite la course annulée et son annulation.
        as(UUID.randomUUID(), "SUPPORT", get(RIDES + "/" + rideId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ANNULEE"))
                .andExpect(jsonPath("$.version").value(4))
                .andExpect(jsonPath("$.revision").value(4))
                .andExpect(jsonPath("$.cancellation.reason").value(REASON))
                .andExpect(jsonPath("$.cancellation.fromStatus").value("DISPATCH_OPERATEUR"))
                .andExpect(jsonPath("$.cancellation.cancelledBy.role").value("OPERATOR"))
                .andExpect(jsonPath("$.cancelledAt").value(notNullValue()));
        as(UUID.randomUUID(), "OPERATOR", get(RIDES).param("status", "ANNULEE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(rideId))
                .andExpect(jsonPath("$.items[0].status").value("ANNULEE"))
                .andExpect(jsonPath("$.items[0].cancellation.reason").value(REASON))
                .andExpect(jsonPath("$.items[0].cancellation.cancelledBy.userId").value(operator.toString()));
    }

    /** Statuts annulables du contrat, jusqu'à la prise en charge. */
    @ParameterizedTest(name = "depuis {0}")
    @ValueSource(strings = {"DEMANDEE", "RECHERCHE", "DISPATCH_OPERATEUR", "ACCEPTEE", "SUR_PLACE"})
    void aRideIsCancellableUntilPickUp(String from) throws Exception {
        boolean assigned = from.equals("ACCEPTEE") || from.equals("SUR_PLACE");
        UUID ride = assigned
                ? insertOperatorRide(driverA, V1, shiftA, from)
                : insertOperatorRide(null, null, null, from);

        cancel(operator, "OPERATOR", ride, UUID.randomUUID(), body(REASON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ANNULEE"))
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.revision").value(2))
                .andExpect(jsonPath("$.cancellation.fromStatus").value(from));

        assertStatus(ride, "ANNULEE");
        assertThat(jdbc.queryForMap(
                        "SELECT sequence, from_status, to_status FROM fidju.ride_events WHERE ride_id = ?", ride))
                .containsEntry("sequence", 2L)
                .containsEntry("from_status", from)
                .containsEntry("to_status", "ANNULEE");
    }

    /** Le chauffeur annule une course qui lui est attribuée ; il n'a plus de course active. */
    @Test
    void theAssignedDriverCancelsHisRide() throws Exception {
        UUID ride = insertOperatorRide(driverA, V1, shiftA, "ACCEPTEE");

        cancel(driverA, "DRIVER", ride, UUID.randomUUID(), body(REASON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ANNULEE"))
                .andExpect(jsonPath("$.cancellation.cancelledBy.userId").value(driverA.toString()))
                .andExpect(jsonPath("$.cancellation.cancelledBy.role").value("DRIVER"))
                .andExpect(jsonPath("$.cancellation.reason").value(REASON))
                .andExpect(jsonPath("$.cancellation.fromStatus").value("ACCEPTEE"))
                // Numéro du client livré au chauffeur en ACCEPTEE et SUR_PLACE seulement (ADR 0019).
                .andExpect(jsonPath("$.passenger.phoneNumber").value(nullValue()))
                .andExpect(jsonPath("$.passenger.displayName").value(CUSTOMER_NAME));

        assertThat(jdbc.queryForMap(
                        "SELECT actor_user_id::text AS actor, actor_role, occurred_at FROM fidju.ride_events"
                                + " WHERE ride_id = ?",
                        ride))
                .containsEntry("actor", driverA.toString())
                .containsEntry("actor_role", "DRIVER")
                .containsEntry("occurred_at", null);
        RideStatusChanged change = events.stream(RideStatusChanged.class).reduce((a, b) -> b).orElseThrow();
        assertThat(change.actor()).isEqualTo(new RideStatusChanged.Actor(driverA, Role.DRIVER));
        assertThat(change.driverId()).isEqualTo(driverA);
        assertThat(change.vehicleId()).isEqualTo(V1);
        assertThat(change.shiftId()).isEqualTo(shiftA);
        assertThat(change.occurredAt()).isNotNull();

        // La course annulée ne retient plus le chauffeur (index rides_active_driver_uk) ; il la voit encore.
        insertOperatorRide(driverA, V1, shiftA, "ACCEPTEE");
        as(driverA, "DRIVER", get(RIDES + "/" + ride))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ANNULEE"))
                .andExpect(jsonPath("$.cancellation.reason").value(REASON));
    }

    @Test
    void aDriverCannotCancelTheRideOfAnotherDriverNorAPassengerARideNotHis() throws Exception {
        UUID ride = insertOperatorRide(driverA, V1, shiftA, "ACCEPTEE");

        expectProblem(cancel(driverB, "DRIVER", ride, UUID.randomUUID(), body(REASON)), 404, "RESOURCE_NOT_FOUND");
        expectProblem(cancel(UUID.randomUUID(), "PASSENGER", ride, UUID.randomUUID(), body(REASON)), 404,
                "RESOURCE_NOT_FOUND");

        assertStatus(ride, "ACCEPTEE");
        assertEventCount(ride, 0);
        assertThat(events.stream(RideStatusChanged.class)).isEmpty();
    }

    /** Règle « Tablette appelante » : depuis la tablette d'un autre véhicule, la course du chauffeur est inconnue. */
    @Test
    void aDriverCancelsHisRideOnlyFromTheTabletOfItsVehicle() throws Exception {
        UUID ride = insertOperatorRide(driverA, V1, shiftA, "ACCEPTEE");

        String fromOtherTablet = TestTokens.driverOn(T2).subject(driverA.toString()).bearer();
        expectProblem(mvc.perform(post(cancelPath(ride)).header(HttpHeaders.AUTHORIZATION, fromOtherTablet)
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(body(REASON))),
                404, "RESOURCE_NOT_FOUND");
        assertStatus(ride, "ACCEPTEE");
        assertEventCount(ride, 0);

        cancel(driverA, "DRIVER", ride, UUID.randomUUID(), body(REASON)).andExpect(status().isOk());
        assertStatus(ride, "ANNULEE");
    }

    @Test
    void anUnknownOrMalformedRideIsNotFound() throws Exception {
        expectProblem(cancel(operator, "OPERATOR", UUID.randomUUID(), UUID.randomUUID(), body(REASON)), 404,
                "RESOURCE_NOT_FOUND");
        expectProblem(
                as(operator, "OPERATOR", post(RIDES + "/pas-un-uuid/cancel")
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(REASON))),
                404,
                "RESOURCE_NOT_FOUND");
    }

    // ---------------------------------------------------------------- statuts non annulables

    @ParameterizedTest(name = "course hélée {0}")
    @ValueSource(strings = {"EN_COURSE", "TERMINEE", "PAYEE"})
    void aRideTakenInChargeOrClosedIsNotCancellable(String status) throws Exception {
        UUID ride = insertHailed(driverA, V1, shiftA, status);

        expectProblem(cancel(operator, "OPERATOR", ride, UUID.randomUUID(), body(REASON)), 409, "RIDE_NOT_CANCELLABLE");
        expectProblem(cancel(driverA, "DRIVER", ride, UUID.randomUUID(), body(REASON)), 409, "RIDE_NOT_CANCELLABLE");

        assertStatus(ride, status);
        assertEventCount(ride, 0);
        assertThat(events.stream(RideStatusChanged.class)).isEmpty();
    }

    @Test
    void aCancelledRideIsNotCancelledTwice() throws Exception {
        UUID ride = insertOperatorRide(null, null, null, "RECHERCHE");
        cancel(operator, "OPERATOR", ride, UUID.randomUUID(), body(REASON)).andExpect(status().isOk());

        expectProblem(cancel(operator, "OPERATOR", ride, UUID.randomUUID(), body(OTHER_REASON)), 409,
                "RIDE_NOT_CANCELLABLE");

        assertEventCount(ride, 1);
        assertThat(jdbc.queryForObject("SELECT cancellation_reason FROM fidju.rides WHERE id = ?", String.class, ride))
                .isEqualTo(REASON);
        assertThat(events.stream(RideStatusChanged.class)).hasSize(1);
    }

    // ---------------------------------------------------------------- corps et en-tête invalides

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
        "motif absent|{}|reason",
        "motif nul|{\"reason\":null}|reason",
        "motif vide|{\"reason\":\"\"}|reason",
        "position invalide|{\"reason\":\"Motif fictif\",\"position\":{\"lat\":91,\"lng\":0.2}}|position.lat",
        "heure sans fuseau|{\"reason\":\"Motif fictif\",\"occurredAt\":\"2026-10-31T08:00:00\"}|occurredAt",
    })
    void anInvalidBodyIsRefusedOnItsField(String name, String body, String field) throws Exception {
        UUID ride = insertOperatorRide(null, null, null, "RECHERCHE");

        expectProblem(cancel(operator, "OPERATOR", ride, UUID.randomUUID(), body), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value(field));

        assertStatus(ride, "RECHERCHE");
        assertStoredResponseCount(0);
    }

    @Test
    void theReasonHasAtMost500Characters() throws Exception {
        UUID ride = insertOperatorRide(null, null, null, "RECHERCHE");

        expectProblem(cancel(operator, "OPERATOR", ride, UUID.randomUUID(), body("m".repeat(501))), 400,
                        "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("reason"));
        assertStatus(ride, "RECHERCHE");

        // À la limite, en caractères et non en octets : accepté.
        cancel(operator, "OPERATOR", ride, UUID.randomUUID(), body("é".repeat(500)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cancellation.reason").value("é".repeat(500)));
    }

    /** U+0000 ferait échouer PostgreSQL (500) : refusé en 400 sur reason, comme les autres caractères de contrôle. */
    @ParameterizedTest(name = "caractère {0}")
    @ValueSource(strings = {"\\u0000", "\\u001b", "\\u007f"})
    void aControlCharacterInTheReasonIsRefused(String escaped) throws Exception {
        UUID ride = insertOperatorRide(null, null, null, "RECHERCHE");

        expectProblem(cancel(operator, "OPERATOR", ride, UUID.randomUUID(), body("Motif" + escaped + "fictif")), 400,
                        "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("reason"));

        assertStatus(ride, "RECHERCHE");
        assertEventCount(ride, 0);
        assertStoredResponseCount(0);

        // Tabulation, saut de ligne et retour chariot restent acceptés.
        cancel(operator, "OPERATOR", ride, UUID.randomUUID(), body("Motif\\tfictif\\r\\nsur deux lignes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cancellation.reason").value("Motif\tfictif\r\nsur deux lignes"));
    }

    @Test
    void aMissingBodyIsRefused() throws Exception {
        UUID ride = insertOperatorRide(null, null, null, "RECHERCHE");

        expectProblem(
                as(operator, "OPERATOR", post(cancelPath(ride))
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)),
                400,
                "VALIDATION_ERROR");
        assertStatus(ride, "RECHERCHE");
    }

    @Test
    void theIdempotencyKeyIsRequiredAndIsAUuid() throws Exception {
        UUID ride = insertOperatorRide(null, null, null, "RECHERCHE");

        expectProblem(
                as(operator, "OPERATOR", post(cancelPath(ride))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(REASON))),
                400,
                "IDEMPOTENCY_KEY_MISSING");
        expectProblem(
                as(operator, "OPERATOR", post(cancelPath(ride))
                        .header(KEY, "pas-un-uuid")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(REASON))),
                400,
                "VALIDATION_ERROR");

        assertStatus(ride, "RECHERCHE");
        assertStoredResponseCount(0);
    }

    // ---------------------------------------------------------------- idempotence

    @Test
    void replayingTheSameCancellationReturnsTheSameResponseWithoutASecondTransition() throws Exception {
        UUID ride = insertOperatorRide(null, null, null, "RECHERCHE");
        UUID key = UUID.randomUUID();

        String first = cancel(operator, "OPERATOR", ride, key, body(REASON)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String replay = cancel(operator, "OPERATOR", ride, key, body(REASON))
                .andExpect(status().isOk())
                .andExpect(header().string(RideIdempotency.REPLAYED_HEADER, "true"))
                .andReturn().getResponse().getContentAsString();

        assertThat(JSON.readTree(replay)).isEqualTo(JSON.readTree(first));
        assertEventCount(ride, 1);
        assertThat(events.stream(RideStatusChanged.class)).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT revision FROM fidju.rides WHERE id = ?", Long.class, ride))
                .isEqualTo(2L);

        // Même clé, autre motif ou autre course : refusé, rien n'est traité.
        expectProblem(cancel(operator, "OPERATOR", ride, key, body(OTHER_REASON)), 422, "IDEMPOTENCY_KEY_REUSED");
        UUID other = insertOperatorRide(null, null, null, "RECHERCHE");
        expectProblem(cancel(operator, "OPERATOR", other, key, body(REASON)), 422, "IDEMPOTENCY_KEY_REUSED");
        assertStatus(other, "RECHERCHE");
        assertEventCount(ride, 1);
        assertThat(jdbc.queryForObject("SELECT cancellation_reason FROM fidju.rides WHERE id = ?", String.class, ride))
                .isEqualTo(REASON);
    }

    @Test
    void aRefusalIsStoredAndReplayedWithTheSameKey() throws Exception {
        UUID ride = insertHailed(driverA, V1, shiftA, "EN_COURSE");
        UUID key = UUID.randomUUID();

        expectProblem(cancel(driverA, "DRIVER", ride, key, body(REASON)), 409, "RIDE_NOT_CANCELLABLE");
        expectProblem(cancel(driverA, "DRIVER", ride, key, body(REASON)), 409, "RIDE_NOT_CANCELLABLE")
                .andExpect(header().string(RideIdempotency.REPLAYED_HEADER, "true"));

        assertStoredResponseCount(1);
        assertStatus(ride, "EN_COURSE");
    }

    // ---------------------------------------------------------------- concurrence

    @Test
    void twoSimultaneousCancellationsMakeOnlyOneTransition() throws Exception {
        UUID ride = insertOperatorRide(driverA, V1, shiftA, "ACCEPTEE");
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Callable<MvcResult>> calls = List.of(
                    () -> {
                        start.await();
                        return cancel(operator, "OPERATOR", ride, UUID.randomUUID(), body(REASON)).andReturn();
                    },
                    () -> {
                        start.await();
                        return cancel(driverA, "DRIVER", ride, UUID.randomUUID(), body(OTHER_REASON)).andReturn();
                    });
            List<Future<MvcResult>> futures = new ArrayList<>();
            for (Callable<MvcResult> call : calls) {
                futures.add(pool.submit(call));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<MvcResult> future : futures) {
                statuses.add(future.get(30, TimeUnit.SECONDS).getResponse().getStatus());
            }
            assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        } finally {
            pool.shutdownNow();
        }
        assertStatus(ride, "ANNULEE");
        assertEventCount(ride, 1);
        assertThat(jdbc.queryForObject("SELECT revision FROM fidju.rides WHERE id = ?", Long.class, ride))
                .isEqualTo(2L);
    }

    /**
     * Une autre écriture de la course (ici une prise en charge simulée, qui verrouille la ligne) passe d'abord :
     * l'annulation attend le verrou, relit la course validée et la refuse, sans écraser la transition.
     */
    @Test
    void aCancellationWaitsForAConcurrentWriteAndSeesItsResult() throws Exception {
        UUID ride = insertOperatorRide(driverA, V1, shiftA, "SUR_PLACE");
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (Connection other = dataSource.getConnection()) {
            other.setAutoCommit(false);
            try (PreparedStatement lock = other.prepareStatement(
                    "UPDATE fidju.rides SET status = 'EN_COURSE', started_at = now(), version = version + 1,"
                            + " revision = revision + 1 WHERE id = ?")) {
                lock.setObject(1, ride);
                assertThat(lock.executeUpdate()).isEqualTo(1);
            }

            Future<MvcResult> cancellation = pool.submit(
                    () -> cancel(operator, "OPERATOR", ride, UUID.randomUUID(), body(REASON)).andReturn());
            waitForALockWait();
            assertThat(cancellation.isDone()).isFalse();

            other.commit();
            MvcResult result = cancellation.get(30, TimeUnit.SECONDS);
            assertThat(result.getResponse().getStatus()).isEqualTo(409);
            assertThat((String) JsonPath.read(result.getResponse().getContentAsString(), "$.code"))
                    .isEqualTo("RIDE_NOT_CANCELLABLE");
        } finally {
            pool.shutdownNow();
        }
        assertStatus(ride, "EN_COURSE");
        assertEventCount(ride, 0);
    }

    // ---------------------------------------------------------------- journaux

    @Test
    void neitherTheReasonNorThePositionReachTheLogs(CapturedOutput output) throws Exception {
        UUID ride = insertOperatorRide(driverA, V1, shiftA, "ACCEPTEE");
        String withPosition =
                body(REASON, ",\"position\":{\"lat\":" + POSITION_LAT + ",\"lng\":" + POSITION_LNG + "}");

        cancel(driverA, "DRIVER", ride, UUID.randomUUID(), withPosition).andExpect(status().isOk());
        expectProblem(cancel(driverA, "DRIVER", ride, UUID.randomUUID(), body(OTHER_REASON)), 409,
                "RIDE_NOT_CANCELLABLE");
        expectProblem(cancel(driverA, "DRIVER", ride, UUID.randomUUID(), body(REASON + "x".repeat(500))), 400,
                "VALIDATION_ERROR");

        assertThat(output.getAll()).contains("Course " + ride + " annulée par " + driverA + " (DRIVER)");
        for (String secret : List.of(REASON, OTHER_REASON, String.valueOf(POSITION_LAT), String.valueOf(POSITION_LNG),
                PHONE, "700000007", CUSTOMER_NAME)) {
            assertThat(output.getAll()).as("journaux").doesNotContain(secret);
        }
    }

    // ---------------------------------------------------------------- outils

    private static String cancelPath(UUID ride) {
        return RIDES + "/" + ride + "/cancel";
    }

    private static String body(String reason) {
        return body(reason, "");
    }

    /** Corps {@code RideCancellation} avec le motif, suivi des champs {@code extra} (« ,"champ":valeur »). */
    private static String body(String reason, String extra) {
        return "{\"reason\":\"" + reason + "\"" + extra + "}";
    }

    private ResultActions cancel(UUID subject, String role, UUID ride, UUID key, String body) throws Exception {
        return as(subject, role, post(cancelPath(ride))
                .header(KEY, key.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    /**
     * Attend que toutes les livraisons des événements de la course soient terminées : plus aucune ligne du registre de
     * publications ne la porte (mode de complétion par suppression), comme {@code OperatorDispatchApiIntegrationTests}.
     */
    private void awaitDelivered(String rideId) {
        await().atMost(DELIVERY_WAIT).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.event_publication WHERE serialized_event LIKE ?",
                        Integer.class,
                        "%" + rideId + "%"))
                .isZero());
    }

    /** Course saisie par l'opérateur {@link #operator} par les vraies routes : estimation puis création. */
    private String createOperatorRide() throws Exception {
        String point = "{\"lat\":0.42,\"lng\":0.73}";
        String dropoff = "{\"lat\":0.51,\"lng\":0.62}";
        String estimate = as(operator, "OPERATOR", post(ESTIMATES)
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pickup\":" + point + ",\"dropoff\":" + dropoff + ",\"customerPhone\":\"" + PHONE
                                + "\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String body = "{\"priceEstimateId\":\"" + JsonPath.read(estimate, "$.id") + "\","
                + "\"customerPhone\":\"" + PHONE + "\",\"customerName\":\"" + CUSTOMER_NAME + "\","
                + "\"pickup\":{\"point\":" + point + "},\"dropoff\":{\"point\":" + dropoff + "}}";
        return as(operator, "OPERATOR", post(OPERATOR_RIDES)
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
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
                        "https://fidju.sn/problems/" + code.toLowerCase(Locale.ROOT).replace('_', '-')))
                .andExpect(jsonPath("$.title").value(notNullValue()))
                .andExpect(jsonPath("$.detail").value(notNullValue()));
    }

    /** Attend qu'une session de la base attende un verrou (l'annulation bloquée sur la ligne de la course). */
    private void waitForALockWait() throws InterruptedException {
        for (int attempt = 0; attempt < 100; attempt++) {
            Integer waiting = jdbc.queryForObject("SELECT count(*) FROM pg_locks WHERE NOT granted", Integer.class);
            if (waiting != null && waiting > 0) {
                return;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("Aucune requête n'attend le verrou de la course.");
    }

    private void assertStatus(UUID ride, String expected) {
        assertThat(jdbc.queryForObject("SELECT status FROM fidju.rides WHERE id = ?", String.class, ride))
                .isEqualTo(expected);
    }

    private void assertEventCount(UUID ride, int expected) {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.ride_events WHERE ride_id = ?", Integer.class, ride))
                .isEqualTo(expected);
    }

    private void assertStoredResponseCount(int expected) {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.ride_idempotent_requests", Integer.class))
                .isEqualTo(expected);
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
                        + " VALUES (?, ?, ?, 'OPEN', '2026-10-31T06:00:00Z', 1000)",
                id,
                driver,
                vehicle);
        return id;
    }

    private UUID insertHailed(UUID driver, UUID vehicle, UUID shift, String status) {
        return insertRide("HELEE", status, driver, vehicle, shift, null);
    }

    private UUID insertOperatorRide(UUID driver, UUID vehicle, UUID shift, String status) {
        return insertRide("OPERATEUR", status, driver, vehicle, shift, PHONE);
    }

    /**
     * Course écrite directement, version et révision à 1 (aucun événement de création : le test ne lit que les
     * événements qu'il provoque) ; client saisi (nom fictif, langue fr) et estimation seulement avec un numéro.
     */
    private UUID insertRide(String origin, String status, UUID driver, UUID vehicle, UUID shift, String phone) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        boolean started = origin.equals("HELEE") || status.equals("EN_COURSE");
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, customer_phone, customer_name, customer_language, price_estimate_id,"
                        + " created_at, started_at) VALUES (?, ?, ?, 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH', ?, ?, ?, ?,"
                        + " now(), CASE WHEN ? THEN now() END)",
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
                started);
        return id;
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
