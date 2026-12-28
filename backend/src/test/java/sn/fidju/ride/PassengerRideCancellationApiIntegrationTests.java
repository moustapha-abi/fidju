package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jayway.jsonpath.JsonPath;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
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
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.Role;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Annulation d'une course par son passager ({@code cancelRide} en rôle {@code PASSENGER}, L1-RID-04, issue #646) de
 * bout en bout dans le cœur : jetons signés localement et contrôles réels de la sécurité, contrôleur, idempotence,
 * service, module {@code dispatch} (propositions) et vraie base PostgreSQL avec PostGIS (Testcontainers).
 *
 * <p>Les courses de l'app sont écrites directement en base, pour fixer leur statut, leur chauffeur et leur compte
 * passager ; les routes appelées sont les vraies ({@code cancelRide}, {@code getRide}, {@code listRideEvents},
 * {@code startRide}, {@code acceptDispatchOffer}, {@code createPassengerRide}). Les autres rôles de {@code cancelRide}
 * sont couverts par {@link RideCancellationApiIntegrationTests}, la diffusion STOMP par {@link
 * FleetRidesWebSocketIntegrationTests}.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0, motifs et identifiants
 * inventés qui ne désignent personne.
 */
@SpringBootTest(properties = {
    "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
    "fidju.pricing.estimate-validity=10m"
})
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@RecordApplicationEvents
@ExtendWith(OutputCaptureExtension.class)
class PassengerRideCancellationApiIntegrationTests {

    private static final String RIDES = "/api/v1/rides";
    private static final String OFFERS = "/api/v1/dispatch/offers";
    private static final String KEY = "Idempotency-Key";

    /** Données de test fictives : carré arbitraire de 1 degré de côté autour de (0,5 ; 0,5). */
    private static final String TEST_SERVICE_SQUARE =
            "{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1,0],[1,1],[0,1],[0,0]]]}";

    private static final Duration WAIT = Duration.ofSeconds(20);

    private static final String REASON = "Motif fictif d'annulation par le passager";
    private static final double POSITION_LAT = 0.4848484848;
    private static final double POSITION_LNG = 0.5959595959;
    private static final String PICKUP_LABEL = "Départ fictif de test";
    private static final String DROPOFF_LABEL = "Arrivée fictive de test";

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationEvents events;

    private UUID passenger;
    private UUID driver;
    private UUID vehicle;
    private UUID shift;
    private UUID tablet;

    @BeforeEach
    void aServiceZoneAndAnOpenShiftOnAFleetTablet() {
        emptyRideTables();
        jdbc.update("DELETE FROM fidju.zones");
        jdbc.update(
                "INSERT INTO fidju.zones (id, name, type, geometry, created_at, updated_at) VALUES (?,"
                        + " 'Zone de test fictive', 'SERVICE', ST_SetSRID(ST_GeomFromGeoJSON(?), 4326)::geography,"
                        + " now(), now())",
                UUID.randomUUID(),
                TEST_SERVICE_SQUARE);
        TestTablets.ensureRoleTablet(jdbc);
        passenger = UUID.randomUUID();
        driver = UUID.randomUUID();
        vehicle = UUID.randomUUID();
        shift = UUID.randomUUID();
        tablet = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status, created_at)"
                        + " VALUES (?, ?, 'Modèle fictif', 3, 1000, 'ACTIVE', now())",
                vehicle,
                "ZG-" + vehicle.toString().substring(0, 8));
        TestTablets.insert(jdbc, tablet, vehicle);
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                        + " VALUES (?, ?, ?, 'OPEN', now() - interval '1 hour', 1000)",
                shift,
                driver,
                vehicle);
    }

    @AfterEach
    void leaveNoRide() {
        // Les écouteurs de RideStatusChanged (dispatch) tournent dans un autre fil : leurs livraisons sont terminées
        // avant de vider les tables.
        await().atMost(WAIT).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.event_publication p WHERE EXISTS (SELECT 1 FROM fidju.rides r"
                                + " WHERE p.serialized_event LIKE '%' || r.id::text || '%')",
                        Integer.class))
                .isZero());
        emptyRideTables();
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
        jdbc.update("DELETE FROM fidju.shifts WHERE id = ?", shift);
        jdbc.update("DELETE FROM fidju.tablets WHERE id = ?", tablet);
        jdbc.update("DELETE FROM fidju.vehicles WHERE id = ?", vehicle);
    }

    private void emptyRideTables() {
        jdbc.update("DELETE FROM fidju.dispatch_offers");
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        jdbc.update("DELETE FROM fidju.ride_idempotent_requests");
        jdbc.update("DELETE FROM fidju.pricing_idempotent_requests");
        jdbc.update("DELETE FROM fidju.price_estimates");
    }

    // ---------------------------------------------------------------- annulation nominale

    static Stream<RideStatus> cancellableStatuses() {
        return Stream.of(
                RideStatus.DEMANDEE,
                RideStatus.RECHERCHE,
                RideStatus.DISPATCH_OPERATEUR,
                RideStatus.ACCEPTEE,
                RideStatus.SUR_PLACE);
    }

    /**
     * Critère 1 : la course du passager passe à {@code ANNULEE} depuis chacun des cinq statuts annulables ; réponse
     * {@code Ride} avec son annulation (rôle {@code PASSENGER}, sans l'identifiant du compte, comme le journal pour le
     * passager) ; annulation écrite à son nom, ligne du journal des événements de course, événement publié.
     */
    @ParameterizedTest(name = "annulation depuis {0}")
    @MethodSource("cancellableStatuses")
    void thePassengerCancelsHisRideFromEveryCancellableStatus(RideStatus from) throws Exception {
        UUID ride = insertAppRide(passenger, from);

        String response = cancel(passenger, ride, UUID.randomUUID(), body(REASON, true))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.id").value(ride.toString()))
                .andExpect(jsonPath("$.status").value("ANNULEE"))
                .andExpect(jsonPath("$.passenger.id").value(passenger.toString()))
                .andExpect(jsonPath("$.cancelledAt").value(notNullValue()))
                .andExpect(jsonPath("$.cancellation.cancelledBy.role").value("PASSENGER"))
                .andExpect(jsonPath("$.cancellation.cancelledBy.userId").doesNotExist())
                .andExpect(jsonPath("$.cancellation.reason").value(REASON))
                .andExpect(jsonPath("$.cancellation.fromStatus").value(from.name()))
                .andReturn().getResponse().getContentAsString();

        // La course est écrite à son nom, avec le rôle PASSENGER ; version et révision avancées de 1.
        Map<String, Object> stored = jdbc.queryForMap(
                "SELECT status, cancelled_by_user_id, cancelled_by_role, cancellation_reason, cancelled_from_status,"
                        + " passenger_id, version, revision FROM fidju.rides WHERE id = ?",
                ride);
        assertThat(stored.get("status")).isEqualTo("ANNULEE");
        assertThat(stored.get("cancelled_by_user_id")).isEqualTo(passenger);
        assertThat(stored.get("cancelled_by_role")).isEqualTo("PASSENGER");
        assertThat(stored.get("cancellation_reason")).isEqualTo(REASON);
        assertThat(stored.get("cancelled_from_status")).isEqualTo(from.name());
        assertThat(stored.get("passenger_id")).isEqualTo(passenger);
        assertThat(((Number) stored.get("version")).longValue()).isEqualTo(2L);
        assertThat(((Number) stored.get("revision")).longValue()).isEqualTo(2L);

        // Journal des événements de course : une ligne, auteur le passager.
        Map<String, Object> line = jdbc.queryForMap(
                "SELECT from_status, to_status, actor_user_id, actor_role FROM fidju.ride_events WHERE ride_id = ?",
                ride);
        assertThat(line.get("from_status")).isEqualTo(from.name());
        assertThat(line.get("to_status")).isEqualTo("ANNULEE");
        assertThat(line.get("actor_user_id")).isEqualTo(passenger);
        assertThat(line.get("actor_role")).isEqualTo("PASSENGER");

        // Événement publié pour les consommateurs (dispatch, notification, driver, WebSocket).
        List<RideStatusChanged> published = events.stream(RideStatusChanged.class).toList();
        assertThat(published).hasSize(1);
        RideStatusChanged event = published.get(0);
        assertThat(event.rideId()).isEqualTo(ride);
        assertThat(event.fromStatus()).isEqualTo(from);
        assertThat(event.toStatus()).isEqualTo(RideStatus.ANNULEE);
        assertThat(event.actor()).isEqualTo(new RideStatusChanged.Actor(passenger, Role.PASSENGER));
        assertThat(event.passengerId()).isEqualTo(passenger);

        // Minimisation : ni la position du corps ni le motif ne sont dans la réponse ou la ligne du journal.
        assertThat(response).doesNotContain(String.valueOf(POSITION_LAT)).doesNotContain(String.valueOf(POSITION_LNG));

        // La même vue que getRide sert au passager.
        JsonNode viaGet = JSON.readTree(mvc.perform(get(RIDES + "/" + ride)
                        .header(HttpHeaders.AUTHORIZATION, passengerBearer(passenger)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(JSON.readTree(response)).isEqualTo(viaGet);
    }

    // ---------------------------------------------------------------- statuts non annulables

    @ParameterizedTest(name = "course {0} : 409 RIDE_NOT_CANCELLABLE")
    @EnumSource(value = RideStatus.class, names = {"EN_COURSE", "TERMINEE", "PAYEE", "ANNULEE"})
    void aRideTakenInChargeOrClosedIsNotCancellable(RideStatus current) throws Exception {
        UUID ride = insertAppRide(passenger, current);
        Map<String, Object> before = rideRow(ride);

        expectProblem(cancel(passenger, ride, UUID.randomUUID(), body(REASON, false)), 409, "RIDE_NOT_CANCELLABLE");

        assertThat(rideRow(ride)).isEqualTo(before);
        assertThat(eventCount(ride)).isZero();
        assertThat(events.stream(RideStatusChanged.class)).isEmpty();
    }

    // ---------------------------------------------------------------- périmètre du passager

    /**
     * Critère 3 : la course d'un autre passager, une course sans compte passager (saisie par l'opérateur, hélée) et
     * une course inconnue reçoivent la même réponse {@code 404}, et rien n'est écrit. Les trois premières sont à un
     * statut où {@code 409} serait la réponse si la course était la sienne : le {@code 404} passe avant.
     */
    @Test
    void anotherPassengersRideARideWithoutPassengerAccountAndAnUnknownRideAreTheSameNotFound() throws Exception {
        UUID ofAnother = insertAppRide(UUID.randomUUID(), RideStatus.RECHERCHE);
        UUID operatorRide = insertOperatorRide();
        UUID hailed = insertHailedRide();
        UUID unknown = UUID.randomUUID();

        JsonNode reference = normalized(
                expectProblem(cancel(passenger, unknown, UUID.randomUUID(), body(REASON, false)), 404,
                                "RESOURCE_NOT_FOUND")
                        .andReturn().getResponse().getContentAsString());
        for (UUID ride : List.of(ofAnother, operatorRide, hailed)) {
            Map<String, Object> before = rideRow(ride);

            JsonNode refused = normalized(
                    expectProblem(cancel(passenger, ride, UUID.randomUUID(), body(REASON, false)), 404,
                                    "RESOURCE_NOT_FOUND")
                            .andReturn().getResponse().getContentAsString());

            assertThat(refused).isEqualTo(reference);
            assertThat(rideRow(ride)).isEqualTo(before);
            assertThat(eventCount(ride)).isZero();
        }
        assertThat(events.stream(RideStatusChanged.class)).isEmpty();
    }

    /** Le passager d'une course ne fait pas annuler celle d'un autre : son propre compte ne change rien au périmètre. */
    @Test
    void aPassengerWithARideOfHisOwnStillCannotCancelAnotherOne() throws Exception {
        UUID own = insertAppRide(passenger, RideStatus.RECHERCHE);
        UUID other = insertAppRide(UUID.randomUUID(), RideStatus.RECHERCHE);

        expectProblem(cancel(passenger, other, UUID.randomUUID(), body(REASON, false)), 404, "RESOURCE_NOT_FOUND");

        assertThat(rideStatus(own)).isEqualTo("RECHERCHE");
        assertThat(rideStatus(other)).isEqualTo("RECHERCHE");
    }

    @Test
    void theReasonIsRequiredForAPassengerAsForTheOtherRoles() throws Exception {
        UUID ride = insertAppRide(passenger, RideStatus.RECHERCHE);

        cancel(passenger, ride, UUID.randomUUID(), "{}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        assertThat(rideStatus(ride)).isEqualTo("RECHERCHE");
        assertThat(eventCount(ride)).isZero();
    }

    // ---------------------------------------------------------------- idempotence

    /** Critère 4 : un renvoi avec la même {@code Idempotency-Key} ne fait qu'une annulation, la réponse est rejouée. */
    @Test
    void replayingTheSameKeyCancelsOnlyOnceAndReplaysThePassengerView() throws Exception {
        UUID ride = insertAppRide(passenger, RideStatus.ACCEPTEE);
        UUID key = UUID.randomUUID();
        String body = body(REASON, true);

        String first = cancel(passenger, ride, key, body)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String replay = cancel(passenger, ride, key, body)
                .andExpect(status().isOk())
                .andExpect(header().string(RideIdempotency.REPLAYED_HEADER, "true"))
                // ADR 0084, décision 3 : le passager rejoue sa propre annulation, donc relit son propre motif.
                .andExpect(jsonPath("$.cancellation.reason").value(REASON))
                .andExpect(jsonPath("$.cancellation.cancelledBy.role").value("PASSENGER"))
                .andExpect(jsonPath("$.cancellation.cancelledBy.userId").doesNotExist())
                // ADR 0069 : le masquage du compte ne touche que le chauffeur ; le passager garde le sien au rejeu.
                .andExpect(jsonPath("$.passenger.id").value(passenger.toString()))
                .andReturn().getResponse().getContentAsString();

        assertThat(JSON.readTree(replay)).isEqualTo(JSON.readTree(first));
        assertThat(eventCount(ride)).isEqualTo(1);
        assertThat(events.stream(RideStatusChanged.class)).hasSize(1);
        assertThat(jdbc.queryForObject(
                        "SELECT version FROM fidju.rides WHERE id = ?", Long.class, ride))
                .isEqualTo(2L);

        // Une autre clé sur la course déjà annulée n'est pas un rejeu : 409, et toujours une seule annulation.
        expectProblem(cancel(passenger, ride, UUID.randomUUID(), body), 409, "RIDE_NOT_CANCELLABLE");
        assertThat(eventCount(ride)).isEqualTo(1);
    }

    // ---------------------------------------------------------------- vue du chauffeur

    /**
     * Critère 5 (lecture) : le chauffeur attribué lit la course annulée par son passager avec les mêmes vues que
     * {@code getRide} : le rôle de l'auteur, jamais l'identifiant du compte passager ({@code passenger.id},
     * {@code cancellation.cancelledBy.userId}, {@code actor.userId} du journal), ADR 0069 décision 3.
     */
    @Test
    void theAssignedDriverNeverGetsThePassengerAccountOfACancelledRide() throws Exception {
        UUID ride = insertAppRide(passenger, RideStatus.ACCEPTEE);

        cancel(passenger, ride, UUID.randomUUID(), body(REASON, false)).andExpect(status().isOk());

        String rideBody = mvc.perform(get(RIDES + "/" + ride).header(HttpHeaders.AUTHORIZATION, driverBearer()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode asDriver = JSON.readTree(rideBody);
        assertThat(asDriver.get("status").asText()).isEqualTo("ANNULEE");
        JsonNode cancelledBy = asDriver.get("cancellation").get("cancelledBy");
        assertThat(cancelledBy.get("role").asText()).isEqualTo("PASSENGER");
        assertThat(cancelledBy.has("userId")).isFalse();
        assertThat(asDriver.get("passenger").has("id")).isFalse();
        assertThat(rideBody).doesNotContain(passenger.toString());

        String eventsBody = mvc.perform(get(RIDES + "/" + ride + "/events")
                        .header(HttpHeaders.AUTHORIZATION, driverBearer()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode cancelEvent = null;
        for (JsonNode item : JSON.readTree(eventsBody).get("items")) {
            if ("ANNULEE".equals(item.get("toStatus").asText())) {
                cancelEvent = item;
            }
        }
        assertThat(cancelEvent).isNotNull();
        assertThat(cancelEvent.get("actor").get("role").asText()).isEqualTo("PASSENGER");
        assertThat(cancelEvent.get("actor").has("userId")).isFalse();
        assertThat(eventsBody).doesNotContain(passenger.toString());

        // Le back-office, lui, reçoit le compte de l'auteur (journal d'exploitation).
        String asOperator = mvc.perform(get(RIDES + "/" + ride)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor("OPERATOR").bearer()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat((String) JsonPath.read(asOperator, "$.cancellation.cancelledBy.userId"))
                .isEqualTo(passenger.toString());
    }

    // ---------------------------------------------------------------- motif du chauffeur ou de l'opérateur

    private static final String OTHER_REASON = "Motif fictif saisi par le chauffeur ou l'opérateur";

    /**
     * ADR 0084, décision 3 (contrat 3.25.0), de bout en bout : le chauffeur attribué annule avec un motif ; il le
     * relit dans sa réponse et dans ses lectures (chauffeur et back-office inchangés), le passager ne le reçoit ni dans
     * le détail, ni dans la liste, ni dans le journal, mais voit toujours le rôle de l'auteur, le statut de départ et
     * l'heure. Le motif reste en base.
     */
    @Test
    void theReasonOfTheDriverWhoCancelledNeverReachesThePassenger() throws Exception {
        UUID ride = insertAppRide(passenger, RideStatus.ACCEPTEE);

        String driverResponse = mvc.perform(post(RIDES + "/" + ride + "/cancel")
                        .header(HttpHeaders.AUTHORIZATION, driverBearer())
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(OTHER_REASON, false)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat((String) JsonPath.read(driverResponse, "$.cancellation.reason")).isEqualTo(OTHER_REASON);

        assertThatThePassengerNeverGetsTheReason(ride, "DRIVER");
        assertThat(jdbc.queryForObject("SELECT cancellation_reason FROM fidju.rides WHERE id = ?", String.class, ride))
                .isEqualTo(OTHER_REASON);
        // Le chauffeur et le back-office relisent le motif.
        for (String bearer : List.of(driverBearer(), TestTokens.tokenFor("OPERATOR").bearer())) {
            String detail = mvc.perform(get(RIDES + "/" + ride).header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            String journal = mvc.perform(get(RIDES + "/" + ride + "/events").header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            assertThat((String) JsonPath.read(detail, "$.cancellation.reason")).isEqualTo(OTHER_REASON);
            for (JsonNode item : JSON.readTree(journal).get("items")) {
                if ("ANNULEE".equals(item.get("toStatus").asText())) {
                    assertThat(item.get("reason").asText()).isEqualTo(OTHER_REASON);
                }
            }
        }
    }

    /** Même chose pour l'opérateur, qui annule une course du passager et relit son motif dans sa propre réponse. */
    @Test
    void theReasonOfTheOperatorWhoCancelledNeverReachesThePassenger() throws Exception {
        UUID ride = insertAppRide(passenger, RideStatus.RECHERCHE);

        String operatorResponse = mvc.perform(post(RIDES + "/" + ride + "/cancel")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor("OPERATOR").bearer())
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(OTHER_REASON, false)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat((String) JsonPath.read(operatorResponse, "$.cancellation.reason")).isEqualTo(OTHER_REASON);

        assertThatThePassengerNeverGetsTheReason(ride, "OPERATOR");
    }

    /**
     * Rejeu (contrat 3.25.0 : aucune exception au rejeu à l'identique) : la seule réponse mémorisée pour le passager
     * est celle de sa commande, écrite avant toute annulation ; rejouée après l'annulation par l'opérateur, elle est
     * rendue telle quelle, sans motif ni annulation.
     */
    @Test
    void aReplayedAnswerOfThePassengerNeverCarriesTheReasonOfAnotherAuthor() throws Exception {
        UUID orderKey = UUID.randomUUID();
        String orderBody = body(insertEstimate(passenger));
        String created = order(orderKey, orderBody).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        UUID ride = UUID.fromString(JsonPath.read(created, "$.id"));
        mvc.perform(post(RIDES + "/" + ride + "/cancel")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor("OPERATOR").bearer())
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(OTHER_REASON, false)))
                .andExpect(status().isOk());

        String replay = order(orderKey, orderBody)
                .andExpect(status().isCreated())
                .andExpect(header().string(RideIdempotency.REPLAYED_HEADER, "true"))
                .andReturn().getResponse().getContentAsString();

        assertThat(replay).doesNotContain(OTHER_REASON);
        assertThat(JSON.readTree(replay)).isEqualTo(JSON.readTree(created));
        awaitDelivered(ride.toString());
    }

    /** Détail, liste et journal du passager d'une course annulée par {@code authorRole} (chauffeur ou opérateur). */
    private void assertThatThePassengerNeverGetsTheReason(UUID ride, String authorRole) throws Exception {
        String detail = mvc.perform(get(RIDES + "/" + ride).header(HttpHeaders.AUTHORIZATION, passengerBearer(passenger)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String list = mvc.perform(get(RIDES).header(HttpHeaders.AUTHORIZATION, passengerBearer(passenger)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String journal = mvc.perform(get(RIDES + "/" + ride + "/events")
                        .header(HttpHeaders.AUTHORIZATION, passengerBearer(passenger)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        for (JsonNode cancellation : List.of(
                JSON.readTree(detail).get("cancellation"), JSON.readTree(list).get("items").get(0).get("cancellation"))) {
            assertThat(cancellation.has("reason")).as("clé reason").isFalse();
            assertThat(cancellation.get("cancelledBy").get("role").asText()).isEqualTo(authorRole);
            assertThat(cancellation.get("fromStatus").asText()).isNotEmpty();
            assertThat(cancellation.get("cancelledAt").asText()).isNotEmpty();
        }
        JsonNode cancelEvent = null;
        for (JsonNode item : JSON.readTree(journal).get("items")) {
            assertThat(item.get("reason").isNull()).as("motif du journal").isTrue();
            if ("ANNULEE".equals(item.get("toStatus").asText())) {
                cancelEvent = item;
            }
        }
        assertThat(cancelEvent).isNotNull();
        assertThat(cancelEvent.get("actor").get("role").asText()).isEqualTo(authorRole);
        assertThat(cancelEvent.get("fromStatus").asText()).isNotEmpty();
        assertThat(cancelEvent.get("occurredAt").asText()).isNotEmpty();
        for (String received : List.of(detail, list, journal)) {
            assertThat(received).doesNotContain(OTHER_REASON);
        }
    }

    // ---------------------------------------------------------------- journaux

    @Test
    void neitherTheReasonNorThePositionReachTheLogs(CapturedOutput output) throws Exception {
        UUID ride = insertAppRide(passenger, RideStatus.SUR_PLACE);

        cancel(passenger, ride, UUID.randomUUID(), body(REASON, true)).andExpect(status().isOk());

        assertThat(output.getAll())
                .doesNotContain(REASON)
                .doesNotContain(String.valueOf(POSITION_LAT))
                .doesNotContain(String.valueOf(POSITION_LNG));
    }

    // ---------------------------------------------------------------- proposition de dispatch en cours

    /**
     * Critère 6 : la proposition en cours chez un chauffeur ne peut plus être acceptée une fois la course annulée par
     * son passager ; elle est retirée ({@code WITHDRAWN}) et la course reste {@code ANNULEE}, sans attribution.
     */
    @Test
    void aPendingOfferCannotBeAcceptedOnceThePassengerHasCancelled() throws Exception {
        UUID ride = insertAppRide(passenger, RideStatus.RECHERCHE);
        UUID offer = insertPendingOffer(ride);

        cancel(passenger, ride, UUID.randomUUID(), body(REASON, false)).andExpect(status().isOk());
        expectProblem(accept(offer), 409, "OFFER_ALREADY_ANSWERED");

        assertThat(rideStatus(ride)).isEqualTo("ANNULEE");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.ride_events WHERE ride_id = ? AND to_status = 'ACCEPTEE'",
                        Integer.class, ride))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT driver_id FROM fidju.rides WHERE id = ?", UUID.class, ride)).isNull();
        // Le module dispatch retire la proposition en attente à l'événement vers ANNULEE.
        await().atMost(WAIT).untilAsserted(() -> assertThat(offerStatus(offer)).isEqualTo("WITHDRAWN"));
    }

    // ---------------------------------------------------------------- concurrence

    /**
     * Annulation et acceptation simultanées : une seule issue cohérente. Soit l'annulation passe d'abord (200) et
     * l'acceptation reçoit 409 sans rien attribuer, soit l'acceptation passe d'abord (200) et l'annulation, depuis
     * {@code ACCEPTEE}, passe ensuite (200). Dans les deux cas la course est {@code ANNULEE} et annulée une seule
     * fois.
     */
    @Test
    void aCancellationAndAnAcceptanceRunningTogetherHaveASingleConsistentOutcome() throws Exception {
        UUID ride = insertAppRide(passenger, RideStatus.RECHERCHE);
        UUID offer = insertPendingOffer(ride);

        List<Integer> statuses = runTogether(
                () -> cancel(passenger, ride, UUID.randomUUID(), body(REASON, false))
                        .andReturn().getResponse().getStatus(),
                () -> accept(offer).andReturn().getResponse().getStatus());

        assertThat(statuses.get(0)).isEqualTo(200);
        assertThat(rideStatus(ride)).isEqualTo("ANNULEE");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.ride_events WHERE ride_id = ? AND to_status = 'ANNULEE'",
                        Integer.class, ride))
                .isEqualTo(1);
        int accepted = jdbc.queryForObject(
                "SELECT count(*) FROM fidju.ride_events WHERE ride_id = ? AND to_status = 'ACCEPTEE'",
                Integer.class, ride);
        if (statuses.get(1) == 200) {
            assertThat(accepted).isEqualTo(1);
            assertThat(jdbc.queryForObject(
                            "SELECT cancelled_from_status FROM fidju.rides WHERE id = ?", String.class, ride))
                    .isEqualTo("ACCEPTEE");
        } else {
            assertThat(statuses.get(1)).isEqualTo(409);
            assertThat(accepted).isZero();
            assertThat(jdbc.queryForObject(
                            "SELECT cancelled_from_status FROM fidju.rides WHERE id = ?", String.class, ride))
                    .isEqualTo("RECHERCHE");
        }
    }

    /**
     * Annulation et démarrage simultanés d'une course {@code SUR_PLACE} : le démarrage prend la prise en charge, ou
     * l'annulation passe d'abord ; jamais les deux. La seconde requête voit l'état validé de la première.
     */
    @Test
    void aCancellationAndAStartRunningTogetherHaveASingleConsistentOutcome() throws Exception {
        UUID ride = insertAppRide(passenger, RideStatus.SUR_PLACE);

        List<Integer> statuses = runTogether(
                () -> cancel(passenger, ride, UUID.randomUUID(), body(REASON, false))
                        .andReturn().getResponse().getStatus(),
                () -> start(ride).andReturn().getResponse().getStatus());

        assertThat(eventCount(ride)).isEqualTo(1);
        if (statuses.get(0) == 200) {
            assertThat(statuses.get(1)).isEqualTo(409);
            assertThat(rideStatus(ride)).isEqualTo("ANNULEE");
        } else {
            assertThat(statuses).containsExactly(409, 200);
            assertThat(rideStatus(ride)).isEqualTo("EN_COURSE");
        }
    }

    // ---------------------------------------------------------------- nouvelle course après l'annulation

    /**
     * Critère 7 : la course ouverte du passager bloque une nouvelle commande ({@code 409
     * PASSENGER_RIDE_ALREADY_OPEN}) ; une fois annulée, la contrainte de course ouverte est libérée (V45) et il en
     * commande une nouvelle.
     */
    @Test
    void afterTheCancellationThePassengerCanOrderANewRide() throws Exception {
        UUID cancelled = insertAppRide(passenger, RideStatus.RECHERCHE);
        expectProblem(order(UUID.randomUUID(), body(insertEstimate(passenger))), 409, "PASSENGER_RIDE_ALREADY_OPEN");

        cancel(passenger, cancelled, UUID.randomUUID(), body(REASON, false)).andExpect(status().isOk());

        String created = order(UUID.randomUUID(), body(insertEstimate(passenger)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String newRide = JsonPath.read(created, "$.id");
        assertThat(newRide).isNotEqualTo(cancelled.toString());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.rides", Integer.class)).isEqualTo(2);
        assertThat(rideStatus(cancelled)).isEqualTo("ANNULEE");
        awaitDelivered(newRide);
    }

    // ---------------------------------------------------------------- outils

    private static String passengerBearer(UUID account) {
        return TestTokens.tokenFor("PASSENGER").subject(account.toString()).bearer();
    }

    private String driverBearer() {
        return TestTokens.driverOn(tablet).subject(driver.toString()).bearer();
    }

    private ResultActions cancel(UUID account, UUID ride, UUID key, String body) throws Exception {
        return mvc.perform(post(RIDES + "/" + ride + "/cancel")
                .header(HttpHeaders.AUTHORIZATION, passengerBearer(account))
                .header(KEY, key.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private ResultActions accept(UUID offer) throws Exception {
        return mvc.perform(post(OFFERS + "/" + offer + "/accept")
                .header(HttpHeaders.AUTHORIZATION, driverBearer())
                .header(KEY, UUID.randomUUID().toString()));
    }

    private ResultActions start(UUID ride) throws Exception {
        return mvc.perform(post(RIDES + "/" + ride + "/start")
                .header(HttpHeaders.AUTHORIZATION, driverBearer())
                .header(KEY, UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"));
    }

    private ResultActions order(UUID key, String body) throws Exception {
        return mvc.perform(post(RIDES)
                .header(HttpHeaders.AUTHORIZATION, passengerBearer(passenger))
                .header(KEY, key.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private static String body(String reason, boolean withPositionAndTime) {
        String position = withPositionAndTime
                ? ",\"position\":{\"lat\":" + POSITION_LAT + ",\"lng\":" + POSITION_LNG + "},"
                        + "\"occurredAt\":\"2026-12-15T08:59:59.123Z\""
                : "";
        return "{\"reason\":\"" + reason + "\"" + position + "}";
    }

    private static String body(UUID estimateId) {
        return "{\"priceEstimateId\":\"" + estimateId + "\","
                + "\"pickup\":{\"point\":{\"lat\":0.4242424242,\"lng\":0.7373737373},\"label\":\"" + PICKUP_LABEL + "\"},"
                + "\"dropoff\":{\"point\":{\"lat\":0.5151515151,\"lng\":0.6262626262},\"label\":\"" + DROPOFF_LABEL
                + "\"},\"paymentMethod\":\"WAVE\"}";
    }

    /** Corps d'un {@code Problem} sans {@code instance}, qui porte l'identifiant de la course demandée. */
    private static JsonNode normalized(String problem) throws Exception {
        ObjectNode node = (ObjectNode) JSON.readTree(problem);
        node.remove("instance");
        return node;
    }

    private static ResultActions expectProblem(ResultActions actions, int status, String code) throws Exception {
        return actions.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.type").value(
                        "https://fidju.sn/problems/" + code.toLowerCase(Locale.ROOT).replace('_', '-')));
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

    /** Attend la fin des livraisons des événements de la course (écouteurs d'un autre fil). */
    private void awaitDelivered(String rideId) {
        await().atMost(WAIT).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.event_publication WHERE serialized_event LIKE ?",
                        Integer.class,
                        "%" + rideId + "%"))
                .isZero());
    }

    private String rideStatus(UUID ride) {
        return jdbc.queryForObject("SELECT status FROM fidju.rides WHERE id = ?", String.class, ride);
    }

    private String offerStatus(UUID offer) {
        return jdbc.queryForObject("SELECT status FROM fidju.dispatch_offers WHERE id = ?", String.class, offer);
    }

    private int eventCount(UUID ride) {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.ride_events WHERE ride_id = ?", Integer.class, ride);
    }

    /** État de la course relevé avant et après un refus : rien ne doit changer. */
    private Map<String, Object> rideRow(UUID ride) {
        return jdbc.queryForMap(
                "SELECT status, version, revision, driver_id, cancelled_at, cancelled_by_user_id, cancelled_by_role,"
                        + " cancellation_reason FROM fidju.rides WHERE id = ?",
                ride);
    }

    private UUID insertEstimate(UUID author) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.price_estimates (id, fare_id, price_xof, discount_xof, amount_due_xof, pickup,"
                        + " dropoff, created_by_user_id, created_by_role, customer_phone, created_at, expires_at)"
                        + " SELECT ?, id, price_xof, 0, price_xof, ST_SetSRID(ST_MakePoint(0.5, 0.5), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.5, 0.5), 4326)::geography, ?, 'PASSENGER', NULL, now(),"
                        + " now() + interval '10 minutes' FROM fidju.fares WHERE effective_until IS NULL",
                id,
                author);
        return id;
    }

    /** Proposition en attente de la course au chauffeur du service ouvert, échéance dans une heure. */
    private UUID insertPendingOffer(UUID ride) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.dispatch_offers (id, ride_id, driver_id, vehicle_id, shift_id, attempt, status,"
                        + " pickup_eta_seconds, pickup_distance_meters, offered_at, expires_at, closed_at)"
                        + " VALUES (?, ?, ?, ?, ?, 1, 'PENDING', 240, 900, now() - interval '5 seconds',"
                        + " now() + interval '1 hour', NULL)",
                id,
                ride,
                driver,
                vehicle,
                shift);
        return id;
    }

    /**
     * Course d'origine {@code APP} du passager au statut donné, écrite directement (aucun événement publié) :
     * chauffeur, véhicule et service pour les statuts attribués, heure de prise en charge pour {@code EN_COURSE},
     * annulation complète pour {@code ANNULEE}. Version et révision à 1.
     */
    private UUID insertAppRide(UUID owner, RideStatus rideStatus) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        boolean assigned = rideStatus.isActive() || rideStatus == RideStatus.TERMINEE;
        boolean started = rideStatus == RideStatus.EN_COURSE || rideStatus == RideStatus.TERMINEE;
        boolean cancelled = rideStatus == RideStatus.ANNULEE;
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, price_estimate_id, passenger_id, created_at, started_at, cancelled_at,"
                        + " cancelled_by_user_id, cancelled_by_role, cancellation_reason, cancelled_from_status)"
                        + " VALUES (?, 'APP', ?, 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH', ?, ?,"
                        + " now(), CASE WHEN ? THEN now() END, CASE WHEN ? THEN now() END,"
                        + " CASE WHEN ? THEN gen_random_uuid() END, CASE WHEN ? THEN 'PASSENGER' END,"
                        + " CASE WHEN ? THEN 'Motif fictif' END, CASE WHEN ? THEN 'RECHERCHE' END)",
                id,
                rideStatus.name(),
                assigned ? driver : null,
                assigned ? vehicle : null,
                assigned ? shift : null,
                fare,
                UUID.randomUUID(),
                owner,
                started,
                cancelled,
                cancelled,
                cancelled,
                cancelled,
                cancelled);
        return id;
    }

    /** Course saisie par l'opérateur : un client (numéro fictif), pas de compte passager, en recherche. */
    private UUID insertOperatorRide() {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, pickup_point, dropoff_point, fare_id,"
                        + " announced_price_xof, discount_xof, amount_due_xof, payment_method, customer_phone,"
                        + " price_estimate_id, created_at) VALUES (?, 'OPERATEUR', 'RECHERCHE', 2, 2,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH',"
                        + " '+221700000008', ?, now())",
                id,
                fare,
                UUID.randomUUID());
        return id;
    }

    /** Course hélée en cours : chauffeur, véhicule et service connus, pas de compte passager. */
    private UUID insertHailedRide() {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, fare_id, announced_price_xof, discount_xof, amount_due_xof, payment_method,"
                        + " created_at, started_at) VALUES (?, 'HELEE', 'EN_COURSE', 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography, ?, 500, 0, 500, 'CASH',"
                        + " now(), now())",
                id,
                driver,
                vehicle,
                shift,
                fare);
        return id;
    }
}
