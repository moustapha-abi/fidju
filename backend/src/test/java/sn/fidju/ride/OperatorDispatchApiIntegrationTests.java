package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.Role;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Bascule en dispatch opérateur, file des demandes sans chauffeur ({@code listUnassignedRides}) et attribution manuelle
 * ({@code assignRideManually}) (L1-DSP-02, partie 1) de bout en bout dans le cœur : jetons signés localement et
 * contrôles réels de la sécurité, contrôleur, idempotence, service, modules Chauffeurs (disponibilité), Flotte (statut
 * du véhicule) et Attribution (écouteur de la bascule), et vraie base PostgreSQL avec PostGIS (Testcontainers).
 *
 * <p>La bascule est éprouvée sur des courses créées par la vraie route {@code createOperatorRide} : l'écouteur du module
 * {@code dispatch} ({@code @ApplicationModuleListener}) s'exécute après la validation de la transaction de création,
 * dans un autre fil. Le test attend donc, dans une limite de temps, que la livraison de chaque événement de la
 * course soit terminée, c'est-à-dire supprimée du registre de publications ({@code fidju.event_publication}), avant
 * de lire le statut. Les événements publiés dans ce fil sont relevés par un écouteur de test synchrone
 * ({@link PublishedRideEvents}), {@link ApplicationEvents} ne voyant que les événements du fil du test. Les courses des
 * autres tests sont écrites directement en base, pour fixer leur statut, leur chauffeur et leur heure de création.
 *
 * <p>Chaque test part de tables de courses vides, avec une zone de service de test, deux véhicules actifs, un véhicule
 * en entretien et un service ouvert par véhicule actif, et laisse les tables de courses vides.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0, zone de service carrée
 * arbitraire, numéro de test ({@code +22170000000x}) et nom inventé qui ne désignent personne.
 */
@SpringBootTest(properties = {
    "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
    // Valeur d'essai des tests (aucune valeur décidée, issue #117), comme OperatorRideApiIntegrationTests.
    "fidju.pricing.estimate-validity=10m"
})
@AutoConfigureMockMvc
@Import({
    TestJwtDecoderConfiguration.class,
    TestDatabaseConfiguration.class,
    PublishedRideEvents.class
})
@RecordApplicationEvents
@ExtendWith(OutputCaptureExtension.class)
class OperatorDispatchApiIntegrationTests {

    private static final String UNASSIGNED = "/api/v1/dispatch/unassigned-rides";
    private static final String OPERATOR_RIDES = "/api/v1/operator/rides";
    private static final String ESTIMATES = "/api/v1/pricing/estimates";
    private static final String RIDES = "/api/v1/rides";
    private static final String KEY = "Idempotency-Key";
    private static final String REPLAYED = "Idempotent-Replayed";
    private static final String UTC_INSTANT = "\\d{4}-\\d{2}-\\d{2}T[0-9:.]+Z";

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000006e1");
    private static final UUID V2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000006e2");

    /** Tablettes des véhicules V1 et V2 (ADR 0040). */
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000006f1");
    private static final UUID T2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000006f2");
    private static final UUID V3 = UUID.fromString("0190d0a0-0000-7000-8000-0000000006e3");

    /** Données de test fictives : carré arbitraire de 1 degré de côté autour de (0,5 ; 0,5). */
    private static final String TEST_SERVICE_SQUARE =
            "{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1,0],[1,1],[0,1],[0,0]]]}";

    /** Numéro et nom fictifs et reconnaissables, cherchés dans les journaux. */
    private static final String PHONE = "+221700000009";
    private static final String CUSTOMER_NAME = "Client Fictif Dispatch";

    /**
     * Coordonnées et libellés fictifs et reconnaissables (dans la zone de service de test), cherchés dans les journaux :
     * assez de décimales pour ne pas se confondre avec une durée ou un compteur journalisé.
     */
    private static final double PICKUP_LAT = 0.4343434343;
    private static final double PICKUP_LNG = 0.7171717171;
    private static final double DROPOFF_LAT = 0.5252525252;
    private static final double DROPOFF_LNG = 0.6161616161;
    private static final String PICKUP_LABEL = "Départ fictif dispatch";
    private static final String DROPOFF_LABEL = "Arrivée fictive dispatch";

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");

    private static final ObjectMapper JSON = new ObjectMapper();

    /** Attente maximale de la fin d'une livraison asynchrone (écouteur de la bascule). */
    private static final Duration DELIVERY_WAIT = Duration.ofSeconds(20);

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationEvents events;

    @Autowired
    private PublishedRideEvents recorder;

    @Autowired
    private RideAssignment assignment;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private UUID operator;
    private UUID driverA;
    private UUID driverB;
    private UUID shiftA;
    private UUID shiftB;

    @BeforeEach
    void aServiceZoneAndTwoAvailableDrivers() {
        emptyRideTables();
        jdbc.update("DELETE FROM fidju.zones");
        jdbc.update(
                "INSERT INTO fidju.zones (id, name, type, geometry, created_at, updated_at) VALUES (?,"
                        + " 'Zone de test fictive', 'SERVICE', ST_SetSRID(ST_GeomFromGeoJSON(?), 4326)::geography,"
                        + " now(), now())",
                UUID.randomUUID(),
                TEST_SERVICE_SQUARE);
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
        insertVehicle(V1, "ZG-801", "ACTIVE");
        insertVehicle(V2, "ZG-802", "ACTIVE");
        TestTablets.insert(jdbc, T1, V1);
        TestTablets.insert(jdbc, T2, V2);
        insertVehicle(V3, "ZG-803", "MAINTENANCE");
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

    static Stream<String> allRoles() {
        return ALL_ROLES.stream().sorted();
    }

    // ---------------------------------------------------------------- bascule en dispatch opérateur

    /**
     * Aucun chauffeur en service : la course saisie par l'opérateur passe de {@code RECHERCHE} à
     * {@code DISPATCH_OPERATEUR}, action du système, journalisée et publiée, et entre dans la file.
     */
    @Test
    void withoutAnyDriverOnShiftTheRideIsHandedOverToTheOperator() throws Exception {
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.shifts");

        String created = createOperatorRide();
        String rideId = JsonPath.read(created, "$.id");
        // La réponse de la création donne la course en RECHERCHE : la bascule suit la validation de la création.
        assertThat((String) JsonPath.read(created, "$.status")).isEqualTo("RECHERCHE");
        awaitDelivered(rideId);

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT status, version, revision, driver_id, accepted_at FROM fidju.rides WHERE id = ?::uuid",
                rideId);
        assertThat(row).containsEntry("status", "DISPATCH_OPERATEUR")
                .containsEntry("version", 3L)
                .containsEntry("revision", 3L)
                .containsEntry("driver_id", null)
                .containsEntry("accepted_at", null);

        // Journal : création par l'opérateur, RECHERCHE puis DISPATCH_OPERATEUR par le système.
        List<Map<String, Object>> journal = journal(rideId);
        assertThat(journal).hasSize(3);
        assertThat(journal.get(2)).containsEntry("sequence", 3L)
                .containsEntry("from_status", "RECHERCHE")
                .containsEntry("to_status", "DISPATCH_OPERATEUR")
                .containsEntry("actor", null)
                .containsEntry("actor_role", "SYSTEM");
        assertThat(journal.get(2).get("recorded_at")).isNotNull();

        List<RideStatusChanged> published = recorder.of(rideId);
        assertThat(published).extracting(RideStatusChanged::toStatus)
                .containsExactly(RideStatus.DEMANDEE, RideStatus.RECHERCHE, RideStatus.DISPATCH_OPERATEUR);
        RideStatusChanged handedOver = published.get(2);
        assertThat(handedOver.rideId()).hasToString(rideId);
        assertThat(handedOver.version()).isEqualTo(3L);
        assertThat(handedOver.revision()).isEqualTo(3L);
        assertThat(handedOver.origin()).isEqualTo(RideOrigin.OPERATEUR);
        assertThat(handedOver.fromStatus()).isEqualTo(RideStatus.RECHERCHE);
        assertThat(handedOver.toStatus()).isEqualTo(RideStatus.DISPATCH_OPERATEUR);
        assertThat(handedOver.actor()).isNull();
        assertThat(handedOver.driverId()).isNull();

        as(operator, "OPERATOR", get(UNASSIGNED))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(rideId))
                .andExpect(jsonPath("$.items[0].status").value("DISPATCH_OPERATEUR"))
                .andExpect(jsonPath("$.items[0].version").value(3));
    }

    /**
     * Deux chauffeurs disponibles : la course bascule quand même chez l'opérateur, aussitôt, tant que l'attribution
     * automatique (L1-DSP-01) n'existe pas (décision du product owner du 1er novembre 2026).
     */
    @Test
    void withAvailableDriversTheRideIsStillHandedOverToTheOperator() throws Exception {
        String rideId = JsonPath.read(createOperatorRide(), "$.id");
        awaitDelivered(rideId);

        assertStatus(UUID.fromString(rideId), "DISPATCH_OPERATEUR");
        List<Map<String, Object>> journal = journal(rideId);
        assertThat(journal).hasSize(3);
        assertThat(journal.get(2)).containsEntry("from_status", "RECHERCHE")
                .containsEntry("to_status", "DISPATCH_OPERATEUR")
                .containsEntry("actor", null)
                .containsEntry("actor_role", "SYSTEM");
        as(operator, "OPERATOR", get(UNASSIGNED))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(rideId));
    }

    /**
     * Un chauffeur en service sur un véhicule en entretien, un autre déjà en course : la course bascule chez
     * l'opérateur, comme dans tous les cas tant que l'attribution automatique n'existe pas.
     */
    @Test
    void driversOnAVehicleUnderMaintenanceOrAlreadyOnARideAreNotAvailable() throws Exception {
        jdbc.update("DELETE FROM fidju.cash_handovers WHERE shift_id = ?", shiftA);
        jdbc.update("DELETE FROM fidju.shifts WHERE id = ?", shiftA);
        insertOpenShift(driverA, V3);
        insertOperatorRide(driverB, V2, shiftB, "ACCEPTEE", "2026-10-31T07:00:00Z");

        String rideId = JsonPath.read(createOperatorRide(), "$.id");
        awaitDelivered(rideId);

        assertStatus(UUID.fromString(rideId), "DISPATCH_OPERATEUR");
        assertThat(journal(rideId)).hasSize(3);
    }

    /**
     * Un chauffeur en course n'est pas disponible ; il le redevient quand sa course est annulée : l'opérateur peut alors
     * lui attribuer la course suivante.
     */
    @Test
    void aDriverWhoseRideIsCancelledIsAvailableAgain() throws Exception {
        UUID busy = insertOperatorRide(driverA, V1, shiftA, "ACCEPTEE", "2026-10-31T07:00:00Z");
        UUID next = insertOperatorRide(null, null, null, "DISPATCH_OPERATEUR", "2026-10-31T07:30:00Z");
        expectProblem(assign(operator, next, UUID.randomUUID(), driverA), 409, "DRIVER_NOT_AVAILABLE");
        as(operator, "OPERATOR", post(RIDES + "/" + busy + "/cancel")
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Motif fictif\"}"))
                .andExpect(status().isOk());

        assign(operator, next, UUID.randomUUID(), driverA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTEE"))
                .andExpect(jsonPath("$.shiftId").value(shiftA.toString()));
        assertStatus(next, "ACCEPTEE");
    }

    /**
     * La bascule n'agit que sur une course encore en RECHERCHE : un événement livré deux fois, ou une course attribuée,
     * annulée ou inconnue, ne provoque aucune transition.
     */
    @Test
    void theHandOverOnlyMovesARideStillSearching() {
        UUID searching = insertOperatorRide(null, null, null, "RECHERCHE", "2026-10-31T07:00:00Z");
        UUID accepted = insertOperatorRide(driverA, V1, shiftA, "ACCEPTEE", "2026-10-31T07:01:00Z");
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        assertThat(transaction.<Boolean>execute(status -> assignment.handOverToOperator(searching))).isTrue();
        assertThat(transaction.<Boolean>execute(status -> assignment.handOverToOperator(searching))).isFalse();
        assertThat(transaction.<Boolean>execute(status -> assignment.handOverToOperator(accepted))).isFalse();
        assertThat(transaction.<Boolean>execute(status -> assignment.handOverToOperator(UUID.randomUUID()))).isFalse();

        assertStatus(searching, "DISPATCH_OPERATEUR");
        assertEventCount(searching, 1);
        assertStatus(accepted, "ACCEPTEE");
        assertEventCount(accepted, 0);
    }

    // ---------------------------------------------------------------- listUnassignedRides

    @Test
    void theQueueRequiresAToken() throws Exception {
        mvc.perform(get(UNASSIGNED))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    /** listUnassignedRides : x-roles [OPERATOR] ; tout autre rôle est refusé par le filtre (403). */
    @ParameterizedTest(name = "listUnassignedRides en {0}")
    @MethodSource("allRoles")
    void onlyOperatorsReadTheQueue(String role) throws Exception {
        var response = as(UUID.randomUUID(), role, get(UNASSIGNED)).andReturn().getResponse();

        if (role.equals("OPERATOR")) {
            assertThat(response.getStatus()).isEqualTo(200);
        } else {
            assertThat(response.getStatus()).as(role).isEqualTo(403);
            assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("FORBIDDEN");
        }
    }

    /** Seules les courses DISPATCH_OPERATEUR, des plus anciennes aux plus récentes, page par page. */
    @Test
    void theQueueServesRidesAwaitingTheOperatorOldestFirstPageByPage() throws Exception {
        UUID newest = insertOperatorRide(null, null, null, "DISPATCH_OPERATEUR", "2026-10-31T09:00:00Z");
        UUID oldest = insertOperatorRide(null, null, null, "DISPATCH_OPERATEUR", "2026-10-31T07:00:00Z");
        UUID middle = insertOperatorRide(null, null, null, "DISPATCH_OPERATEUR", "2026-10-31T08:00:00Z");
        insertOperatorRide(null, null, null, "RECHERCHE", "2026-10-31T06:00:00Z");
        insertOperatorRide(driverA, V1, shiftA, "ACCEPTEE", "2026-10-31T06:30:00Z");

        String first = as(operator, "OPERATOR", get(UNASSIGNED).param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.nextCursor").value(notNullValue()))
                .andReturn().getResponse().getContentAsString();
        assertThat(ids(first)).containsExactly(oldest.toString(), middle.toString());
        // Le back-office voit le client saisi par l'opérateur ; ni chauffeur ni note du chauffeur (ADR 0033).
        assertThat((String) JsonPath.read(first, "$.items[0].passenger.phoneNumber")).isEqualTo(PHONE);
        assertThat((Object) JsonPath.read(first, "$.items[0].driver")).isNull();
        assertThat(first).doesNotContain("averageRating");

        String second = as(operator, "OPERATOR", get(UNASSIGNED)
                        .param("limit", "2")
                        .param("cursor", (String) JsonPath.read(first, "$.nextCursor")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nextCursor").value(nullValue()))
                .andReturn().getResponse().getContentAsString();
        assertThat(ids(second)).containsExactly(newest.toString());
    }

    @Test
    void anInvalidCursorOrLimitIsRefused() throws Exception {
        insertOperatorRide(null, null, null, "RECHERCHE", "2026-10-31T06:00:00Z");
        insertOperatorRide(null, null, null, "RECHERCHE", "2026-10-31T07:00:00Z");
        // Curseur de listRides : il appartient à une autre liste.
        String ridesCursor = JsonPath.read(
                as(operator, "OPERATOR", get(RIDES).param("limit", "1")).andReturn().getResponse()
                        .getContentAsString(),
                "$.nextCursor");

        expectProblem(as(operator, "OPERATOR", get(UNASSIGNED).param("cursor", ridesCursor)), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("cursor"));
        expectProblem(as(operator, "OPERATOR", get(UNASSIGNED).param("cursor", "pas-un-curseur")), 400,
                        "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("cursor"));
        expectProblem(as(operator, "OPERATOR", get(UNASSIGNED).param("limit", "0")), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("limit"));
        expectProblem(as(operator, "OPERATOR", get(UNASSIGNED).param("limit", "101")), 400, "VALIDATION_ERROR");
    }

    // ---------------------------------------------------------------- assignRideManually : succès

    @Test
    void theOperatorAssignsARideToAnAvailableDriver() throws Exception {
        UUID ride = insertOperatorRide(null, null, null, "DISPATCH_OPERATEUR", "2026-10-31T07:00:00Z");
        long before = events.stream(RideStatusChanged.class).count();

        String assigned = assign(operator, ride, null, driverA)
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(header().doesNotExist(REPLAYED))
                .andExpect(jsonPath("$.id").value(ride.toString()))
                .andExpect(jsonPath("$.status").value("ACCEPTEE"))
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.revision").value(2))
                .andExpect(jsonPath("$.shiftId").value(shiftA.toString()))
                .andExpect(jsonPath("$.vehicle.id").value(V1.toString()))
                .andExpect(jsonPath("$.vehicle.plateNumber").value("ZG-801"))
                .andExpect(jsonPath("$.driver").value(nullValue()))
                .andExpect(jsonPath("$.acceptedAt").value(matchesPattern(UTC_INSTANT)))
                .andExpect(jsonPath("$.cancellation").value(nullValue()))
                .andReturn().getResponse().getContentAsString();
        // La note du chauffeur n'apparaît nulle part (ADR 0033, L1-DSP-02).
        assertThat(assigned).doesNotContain("averageRating");

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT status, version, revision, driver_id, vehicle_id, shift_id, accepted_at FROM fidju.rides"
                        + " WHERE id = ?",
                ride);
        assertThat(row).containsEntry("status", "ACCEPTEE")
                .containsEntry("version", 2L)
                .containsEntry("revision", 2L)
                .containsEntry("driver_id", driverA)
                .containsEntry("vehicle_id", V1)
                .containsEntry("shift_id", shiftA);
        assertThat(row.get("accepted_at")).isNotNull();

        // Journal : la transition, avec l'opérateur pour auteur.
        List<Map<String, Object>> journal = journal(ride.toString());
        assertThat(journal).hasSize(1);
        assertThat(journal.get(0)).containsEntry("sequence", 2L)
                .containsEntry("from_status", "DISPATCH_OPERATEUR")
                .containsEntry("to_status", "ACCEPTEE")
                .containsEntry("actor", operator.toString())
                .containsEntry("actor_role", "OPERATOR")
                .containsEntry("occurred_at", null);

        // Événement de domaine, que le module notification écoutera pour prévenir le chauffeur (L1-NOT-01).
        List<RideStatusChanged> published = events.stream(RideStatusChanged.class).toList();
        assertThat(published).hasSize((int) before + 1);
        RideStatusChanged change = published.get(published.size() - 1);
        assertThat(change.rideId()).isEqualTo(ride);
        assertThat(change.version()).isEqualTo(2L);
        assertThat(change.revision()).isEqualTo(2L);
        assertThat(change.fromStatus()).isEqualTo(RideStatus.DISPATCH_OPERATEUR);
        assertThat(change.toStatus()).isEqualTo(RideStatus.ACCEPTEE);
        assertThat(change.actor()).isEqualTo(new RideStatusChanged.Actor(operator, Role.OPERATOR));
        assertThat(change.driverId()).isEqualTo(driverA);
        assertThat(change.vehicleId()).isEqualTo(V1);
        assertThat(change.shiftId()).isEqualTo(shiftA);

        // La course quitte la file ; elle est désormais visible du chauffeur attribué.
        as(operator, "OPERATOR", get(UNASSIGNED)).andExpect(jsonPath("$.items.length()").value(0));
        as(driverA, "DRIVER", get(RIDES + "/" + ride))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTEE"))
                .andExpect(jsonPath("$.acceptedAt").value(notNullValue()));
    }

    /** Bout en bout : course saisie sans chauffeur disponible, puis attribuée au chauffeur qui prend son service. */
    @Test
    void aRideHandedOverToTheOperatorIsAssignedOnceADriverIsOnShift() throws Exception {
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.shifts");
        String rideId = JsonPath.read(createOperatorRide(), "$.id");
        awaitDelivered(rideId);
        assertStatus(UUID.fromString(rideId), "DISPATCH_OPERATEUR");
        UUID shift = insertOpenShift(driverA, V1);

        assign(operator, UUID.fromString(rideId), UUID.randomUUID(), driverA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTEE"))
                .andExpect(jsonPath("$.version").value(4))
                .andExpect(jsonPath("$.shiftId").value(shift.toString()));
        assertThat(journal(rideId)).extracting(line -> line.get("to_status"))
                .containsExactly("DEMANDEE", "RECHERCHE", "DISPATCH_OPERATEUR", "ACCEPTEE");
    }

    // ---------------------------------------------------------------- assignRideManually : refus

    @Test
    void theAssignmentRequiresAToken() throws Exception {
        UUID ride = insertOperatorRide(null, null, null, "DISPATCH_OPERATEUR", "2026-10-31T07:00:00Z");

        mvc.perform(put(assignmentPath(ride)).contentType(MediaType.APPLICATION_JSON).content(body(driverA)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        assertStatus(ride, "DISPATCH_OPERATEUR");
    }

    /** assignRideManually : x-roles [OPERATOR] ; tout autre rôle est refusé par le filtre (403), sans transition. */
    @ParameterizedTest(name = "assignRideManually en {0}")
    @MethodSource("allRoles")
    void onlyOperatorsAssignRides(String role) throws Exception {
        UUID ride = insertOperatorRide(null, null, null, "DISPATCH_OPERATEUR", "2026-10-31T07:00:00Z");

        var response = as(UUID.randomUUID(), role, put(assignmentPath(ride))
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(driverA)))
                .andReturn().getResponse();

        if (role.equals("OPERATOR")) {
            assertThat(response.getStatus()).isEqualTo(200);
            assertStatus(ride, "ACCEPTEE");
        } else {
            assertThat(response.getStatus()).as(role).isEqualTo(403);
            assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("FORBIDDEN");
            assertStatus(ride, "DISPATCH_OPERATEUR");
            assertEventCount(ride, 0);
            assertStoredResponseCount(0);
        }
    }

    @Test
    void anUnknownOrMalformedRideIsNotFound() throws Exception {
        expectProblem(assign(operator, UUID.randomUUID(), UUID.randomUUID(), driverA), 404, "RESOURCE_NOT_FOUND");
        expectProblem(
                as(operator, "OPERATOR", put("/api/v1/dispatch/rides/pas-un-uuid/assignment")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(driverA))),
                404,
                "RESOURCE_NOT_FOUND");
    }

    /** Toute course qui n'est pas en DISPATCH_OPERATEUR est refusée, avant tout contrôle du chauffeur. */
    @ParameterizedTest(name = "depuis {0}")
    @ValueSource(strings = {"DEMANDEE", "RECHERCHE", "ACCEPTEE", "SUR_PLACE", "EN_COURSE", "TERMINEE", "PAYEE"})
    void aRideThatDoesNotAwaitTheOperatorIsRefused(String from) throws Exception {
        boolean assigned = !from.equals("DEMANDEE") && !from.equals("RECHERCHE");
        UUID ride = assigned
                ? insertOperatorRide(driverB, V2, shiftB, from, "2026-10-31T07:00:00Z")
                : insertOperatorRide(null, null, null, from, "2026-10-31T07:00:00Z");

        expectProblem(assign(operator, ride, UUID.randomUUID(), driverA), 409, "RIDE_NOT_AWAITING_OPERATOR");

        assertStatus(ride, from);
        assertEventCount(ride, 0);
    }

    @Test
    void aCancelledRideIsRefused() throws Exception {
        UUID ride = insertOperatorRide(null, null, null, "DISPATCH_OPERATEUR", "2026-10-31T07:00:00Z");
        as(operator, "OPERATOR", post(RIDES + "/" + ride + "/cancel")
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Motif fictif\"}"))
                .andExpect(status().isOk());

        expectProblem(assign(operator, ride, UUID.randomUUID(), driverA), 409, "RIDE_NOT_AWAITING_OPERATOR");
        assertStatus(ride, "ANNULEE");
    }

    /** Chauffeur hors service (ou inconnu), déjà en course, ou en service sur un véhicule en entretien. */
    @Test
    void aDriverWhoIsNotAvailableIsRefused() throws Exception {
        UUID ride = insertOperatorRide(null, null, null, "DISPATCH_OPERATEUR", "2026-10-31T07:00:00Z");
        UUID offDuty = UUID.randomUUID();
        insertOperatorRide(driverB, V2, shiftB, "SUR_PLACE", "2026-10-31T06:00:00Z");
        UUID onMaintenance = UUID.randomUUID();
        insertOpenShift(onMaintenance, V3);

        for (UUID driver : List.of(offDuty, driverB, onMaintenance)) {
            expectProblem(assign(operator, ride, UUID.randomUUID(), driver), 409, "DRIVER_NOT_AVAILABLE");
        }

        assertStatus(ride, "DISPATCH_OPERATEUR");
        assertEventCount(ride, 0);
        assertThat(jdbc.queryForObject("SELECT revision FROM fidju.rides WHERE id = ?", Long.class, ride))
                .isEqualTo(1L);
    }

    @Test
    void anInvalidBodyIsRefused() throws Exception {
        UUID ride = insertOperatorRide(null, null, null, "DISPATCH_OPERATEUR", "2026-10-31T07:00:00Z");

        expectProblem(assignWithBody(ride, "{}"), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("driverId"));
        expectProblem(assignWithBody(ride, "{\"driverId\":null}"), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("driverId"));
        expectProblem(assignWithBody(ride, "{\"driverId\":\"pas-un-uuid\"}"), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("driverId"));
        expectProblem(assignWithBody(ride, ""), 400, "VALIDATION_ERROR");
        expectProblem(
                as(operator, "OPERATOR", put(assignmentPath(ride))
                        .header(KEY, "pas-un-uuid")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(driverA))),
                400,
                "VALIDATION_ERROR");

        assertStatus(ride, "DISPATCH_OPERATEUR");
        assertStoredResponseCount(0);
    }

    // ---------------------------------------------------------------- idempotence

    @Test
    void replayingTheSameAssignmentReturnsTheSameResponseWithoutASecondTransition() throws Exception {
        UUID ride = insertOperatorRide(null, null, null, "DISPATCH_OPERATEUR", "2026-10-31T07:00:00Z");
        UUID key = UUID.randomUUID();

        String first = assign(operator, ride, key, driverA).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String replay = assign(operator, ride, key, driverA)
                .andExpect(status().isOk())
                .andExpect(header().string(REPLAYED, "true"))
                .andReturn().getResponse().getContentAsString();

        assertThat(JSON.readTree(replay)).isEqualTo(JSON.readTree(first));
        assertEventCount(ride, 1);
        assertStoredResponseCount(1);

        // Même clé, autre chauffeur : refusé, rien n'est traité.
        expectProblem(assign(operator, ride, key, driverB), 422, "IDEMPOTENCY_KEY_REUSED");
        assertThat(jdbc.queryForObject("SELECT driver_id FROM fidju.rides WHERE id = ?", UUID.class, ride))
                .isEqualTo(driverA);
    }

    @Test
    void aRefusalIsStoredAndReplayedWithTheSameKey() throws Exception {
        UUID ride = insertOperatorRide(null, null, null, "DISPATCH_OPERATEUR", "2026-10-31T07:00:00Z");
        UUID key = UUID.randomUUID();
        UUID offDuty = UUID.randomUUID();

        expectProblem(assign(operator, ride, key, offDuty), 409, "DRIVER_NOT_AVAILABLE");
        // Le chauffeur prend son service entre-temps : le rejeu de la même clé renvoie le refus mémorisé.
        insertOpenShift(offDuty, V3);
        jdbc.update("UPDATE fidju.vehicles SET status = 'ACTIVE' WHERE id = ?", V3);
        expectProblem(assign(operator, ride, key, offDuty), 409, "DRIVER_NOT_AVAILABLE")
                .andExpect(header().string(REPLAYED, "true"));

        assertStoredResponseCount(1);
        assertStatus(ride, "DISPATCH_OPERATEUR");
    }

    /** Sans clé, rien n'est mémorisé ; un renvoi trouve la course déjà attribuée et ne crée aucun doublon. */
    @Test
    void withoutKeyAResentAssignmentIsRefusedWithoutASecondTransition() throws Exception {
        UUID ride = insertOperatorRide(null, null, null, "DISPATCH_OPERATEUR", "2026-10-31T07:00:00Z");

        assign(operator, ride, null, driverA).andExpect(status().isOk());
        expectProblem(assign(operator, ride, null, driverA), 409, "RIDE_NOT_AWAITING_OPERATOR");

        assertEventCount(ride, 1);
        assertStoredResponseCount(0);
    }

    // ---------------------------------------------------------------- concurrence

    /** Deux opérateurs attribuent la même course en même temps : une seule attribution. */
    @Test
    void twoSimultaneousAssignmentsOfTheSameRideMakeOnlyOneTransition() throws Exception {
        UUID ride = insertOperatorRide(null, null, null, "DISPATCH_OPERATEUR", "2026-10-31T07:00:00Z");

        List<MvcResult> results = simultaneously(
                () -> assign(UUID.randomUUID(), ride, UUID.randomUUID(), driverA).andReturn(),
                () -> assign(UUID.randomUUID(), ride, UUID.randomUUID(), driverB).andReturn());

        assertThat(results).extracting(result -> result.getResponse().getStatus()).containsExactlyInAnyOrder(200, 409);
        assertThat(codes(results)).contains("RIDE_NOT_AWAITING_OPERATOR");
        assertStatus(ride, "ACCEPTEE");
        assertEventCount(ride, 1);
        assertThat(jdbc.queryForObject("SELECT revision FROM fidju.rides WHERE id = ?", Long.class, ride))
                .isEqualTo(2L);
    }

    /** Le même chauffeur attribué à deux courses en même temps : une seule course active. */
    @Test
    void twoSimultaneousAssignmentsOfTheSameDriverGiveHimOnlyOneRide() throws Exception {
        UUID first = insertOperatorRide(null, null, null, "DISPATCH_OPERATEUR", "2026-10-31T07:00:00Z");
        UUID second = insertOperatorRide(null, null, null, "DISPATCH_OPERATEUR", "2026-10-31T07:01:00Z");

        List<MvcResult> results = simultaneously(
                () -> assign(operator, first, UUID.randomUUID(), driverA).andReturn(),
                () -> assign(operator, second, UUID.randomUUID(), driverA).andReturn());

        assertThat(results).extracting(result -> result.getResponse().getStatus()).containsExactlyInAnyOrder(200, 409);
        assertThat(codes(results)).contains("DRIVER_NOT_AVAILABLE");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.rides WHERE driver_id = ? AND status = 'ACCEPTEE'",
                        Integer.class,
                        driverA))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.rides WHERE status = 'DISPATCH_OPERATEUR'", Integer.class))
                .isEqualTo(1);
    }

    // ---------------------------------------------------------------- journaux

    @Test
    void neitherTheCustomerPhoneNorHisNameReachTheLogs(CapturedOutput output) throws Exception {
        jdbc.update("DELETE FROM fidju.cash_handovers WHERE shift_id = ?", shiftB);
        jdbc.update("DELETE FROM fidju.shifts WHERE id = ?", shiftB);
        UUID ride = insertOperatorRide(null, null, null, "DISPATCH_OPERATEUR", "2026-10-31T07:00:00Z");

        assign(operator, ride, UUID.randomUUID(), driverA).andExpect(status().isOk());
        expectProblem(assign(operator, ride, UUID.randomUUID(), driverB), 409, "RIDE_NOT_AWAITING_OPERATOR");
        String handedOver = JsonPath.read(createOperatorRide(), "$.id");
        awaitDelivered(handedOver);
        assertStatus(UUID.fromString(handedOver), "DISPATCH_OPERATEUR");
        as(operator, "OPERATOR", get(UNASSIGNED)).andExpect(status().isOk());

        assertThat(output.getAll()).contains("Course " + ride + " attribuée par l'opérateur " + operator
                + " au chauffeur " + driverA);
        assertThat(output.getAll()).contains("Course " + handedOver + " basculée en dispatch opérateur : version 3");
        for (String secret : List.of(PHONE, "700000009", CUSTOMER_NAME, String.valueOf(PICKUP_LAT),
                String.valueOf(PICKUP_LNG), String.valueOf(DROPOFF_LAT), String.valueOf(DROPOFF_LNG), PICKUP_LABEL,
                DROPOFF_LABEL)) {
            assertThat(output.getAll()).as("journaux").doesNotContain(secret);
        }
    }

    // ---------------------------------------------------------------- outils

    private static String assignmentPath(UUID ride) {
        return "/api/v1/dispatch/rides/" + ride + "/assignment";
    }

    private static String body(UUID driver) {
        return "{\"driverId\":\"" + driver + "\"}";
    }

    /** Attribution par l'opérateur {@code subject}, avec la clé {@code key} si elle n'est pas nulle. */
    private ResultActions assign(UUID subject, UUID ride, UUID key, UUID driver) throws Exception {
        MockHttpServletRequestBuilder request = put(assignmentPath(ride))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(driver));
        if (key != null) {
            request.header(KEY, key.toString());
        }
        return as(subject, "OPERATOR", request);
    }

    private ResultActions assignWithBody(UUID ride, String body) throws Exception {
        return as(operator, "OPERATOR", put(assignmentPath(ride))
                .header(KEY, UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    /** Course saisie par l'opérateur {@link #operator} par les vraies routes : estimation puis création. */
    private String createOperatorRide() throws Exception {
        String point = "{\"lat\":" + PICKUP_LAT + ",\"lng\":" + PICKUP_LNG + "}";
        String dropoff = "{\"lat\":" + DROPOFF_LAT + ",\"lng\":" + DROPOFF_LNG + "}";
        String estimate = as(operator, "OPERATOR", post(ESTIMATES)
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pickup\":" + point + ",\"dropoff\":" + dropoff + ",\"customerPhone\":\"" + PHONE
                                + "\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String body = "{\"priceEstimateId\":\"" + JsonPath.read(estimate, "$.id") + "\","
                + "\"customerPhone\":\"" + PHONE + "\",\"customerName\":\"" + CUSTOMER_NAME + "\","
                + "\"pickup\":{\"point\":" + point + ",\"label\":\"" + PICKUP_LABEL + "\"},"
                + "\"dropoff\":{\"point\":" + dropoff + ",\"label\":\"" + DROPOFF_LABEL + "\"}}";
        return as(operator, "OPERATOR", post(OPERATOR_RIDES)
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
    }

    /** Lance les deux appels en même temps et attend leurs réponses. */
    private static List<MvcResult> simultaneously(Callable<MvcResult> one, Callable<MvcResult> other)
            throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<MvcResult>> futures = new ArrayList<>();
            for (Callable<MvcResult> call : List.of(one, other)) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return call.call();
                }));
            }
            start.countDown();
            List<MvcResult> results = new ArrayList<>();
            for (Future<MvcResult> future : futures) {
                results.add(future.get(30, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private static List<String> codes(List<MvcResult> results) throws Exception {
        List<String> codes = new ArrayList<>();
        for (MvcResult result : results) {
            if (result.getResponse().getStatus() >= 400) {
                codes.add(JsonPath.read(result.getResponse().getContentAsString(), "$.code"));
            }
        }
        return codes;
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
                        "https://fidju.sn/problems/" + code.toLowerCase(Locale.ROOT).replace('_', '-')))
                .andExpect(jsonPath("$.title").value(notNullValue()))
                .andExpect(jsonPath("$.detail").value(notNullValue()));
    }

    /**
     * Attend que toutes les livraisons des événements de la course soient terminées : plus aucune ligne du registre de
     * publications ne la porte (mode de complétion par suppression). La bascule écrit sa propre publication avant que
     * celle de RECHERCHE soit supprimée : le registre n'est jamais vide pour la course entre les deux.
     */
    private void awaitDelivered(String rideId) {
        await().atMost(DELIVERY_WAIT).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.event_publication WHERE serialized_event LIKE ?",
                        Integer.class,
                        "%" + rideId + "%"))
                .isZero());
    }

    private List<Map<String, Object>> journal(String rideId) {
        return jdbc.queryForList(
                "SELECT sequence, from_status, to_status, actor_user_id::text AS actor, actor_role, occurred_at,"
                        + " recorded_at FROM fidju.ride_events WHERE ride_id = ?::uuid ORDER BY sequence",
                rideId);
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

    private void insertVehicle(UUID id, String plate, String status) {
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status, created_at)"
                        + " VALUES (?, ?, 'Modèle fictif', 3, 1000, ?, now())",
                id,
                plate,
                status);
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

    /**
     * Course saisie par l'opérateur écrite directement, version et révision à 1 (aucun événement de création : le test
     * ne lit que les événements qu'il provoque), client fictif, heure de création fixée.
     */
    private UUID insertOperatorRide(UUID driver, UUID vehicle, UUID shift, String status, String createdAt) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        boolean started = status.equals("EN_COURSE") || status.equals("TERMINEE") || status.equals("PAYEE");
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, customer_phone, customer_name, customer_language, price_estimate_id,"
                        + " created_at, started_at) VALUES (?, 'OPERATEUR', ?, 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH', ?, ?, 'fr', ?,"
                        + " ?::timestamptz, CASE WHEN ? THEN now() END)",
                id,
                status,
                driver,
                vehicle,
                shift,
                fare,
                PHONE,
                CUSTOMER_NAME,
                UUID.randomUUID(),
                createdAt,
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
