package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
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
 * Vue du chauffeur : identifiant du compte passager masqué (L1-RID-01 / ADR 0069, décision 3 ; contrat 3.15.0), de bout
 * en bout dans le cœur : jetons signés localement, sécurité, contrôleur, service, idempotence et vraie base PostgreSQL
 * avec PostGIS (Testcontainers). Pour chaque route que le chauffeur appelle sur une course commandée depuis l'app, le
 * chauffeur ne reçoit ni {@code passenger.id}, ni le {@code userId} d'un auteur passager ; le passager et le back-office
 * gardent ce que le contrat leur donne. Le masquage vaut aussi pour les réponses rejouées par clé d'idempotence, y
 * compris une réponse mémorisée avant le contrat 3.15.0.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0, identifiants tirés au hasard.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
class DriverRideViewPassengerMaskApiIntegrationTests {

    private static final String RIDES = "/api/v1/rides";
    private static final String KEY = "Idempotency-Key";

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000006e1");
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000006f1");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    private UUID passenger;
    private UUID driver;
    private UUID operator;
    private UUID shift;

    @BeforeEach
    void oneDriverOnShift() {
        emptyRideTables();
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
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status, created_at)"
                        + " VALUES (?, 'ZG-701', 'Modèle fictif', 3, 1000, 'ACTIVE', now())",
                V1);
        TestTablets.insert(jdbc, T1, V1);
        TestTablets.ensureRoleTablet(jdbc);
        passenger = UUID.randomUUID();
        driver = UUID.randomUUID();
        operator = UUID.randomUUID();
        shift = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                        + " VALUES (?, ?, ?, 'OPEN', '2026-10-30T06:00:00Z', 1000)",
                shift,
                driver,
                V1);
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

    // ---------------------------------------------------------------- lecture

    @Test
    void getRideHidesThePassengerAccountFromTheDriverOnly() throws Exception {
        UUID ride = insertAppRide("ACCEPTEE");

        asDriver(get(RIDES + "/" + ride))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(ride.toString()))
                .andExpect(jsonPath("$.passenger.id").doesNotExist());
        as("PASSENGER", passenger, get(RIDES + "/" + ride))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passenger.id").value(passenger.toString()));
        as("OPERATOR", operator, get(RIDES + "/" + ride))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passenger.id").value(passenger.toString()));
    }

    @Test
    void listRidesHidesThePassengerAccountFromTheDriverOnly() throws Exception {
        insertAppRide("ACCEPTEE");

        String forDriver = asDriver(get(RIDES))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].passenger.id").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        assertThat(forDriver).doesNotContain(passenger.toString());
        as("OPERATOR", operator, get(RIDES))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].passenger.id").value(passenger.toString()));
    }

    @Test
    void aCancellationByThePassengerHidesItsAccountFromTheDriverOnly() throws Exception {
        UUID ride = insertAppRide("ACCEPTEE");
        jdbc.update(
                "UPDATE fidju.rides SET status = 'ANNULEE', cancelled_at = now(), cancelled_by_user_id = ?,"
                        + " cancelled_by_role = 'PASSENGER', cancellation_reason = 'Motif fictif',"
                        + " cancelled_from_status = 'ACCEPTEE' WHERE id = ?",
                passenger,
                ride);

        String forDriver = asDriver(get(RIDES + "/" + ride))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cancellation.cancelledBy.role").value("PASSENGER"))
                .andExpect(jsonPath("$.cancellation.cancelledBy.userId").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        assertThat(forDriver).doesNotContain(passenger.toString());
        as("OPERATOR", operator, get(RIDES + "/" + ride))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cancellation.cancelledBy.userId").value(passenger.toString()));
    }

    @Test
    void listRideEventsHidesTheAccountOfAPassengerAuthorFromTheDriverOnly() throws Exception {
        UUID ride = insertAppRide("ACCEPTEE");
        insertEvent(ride, 1, null, "DEMANDEE", passenger, "PASSENGER");
        insertEvent(ride, 2, "DEMANDEE", "ACCEPTEE", driver, "DRIVER");

        String forDriver = asDriver(get(RIDES + "/" + ride + "/events"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].actor.role").value("PASSENGER"))
                .andExpect(jsonPath("$.items[0].actor.userId").doesNotExist())
                .andExpect(jsonPath("$.items[1].actor.role").value("DRIVER"))
                .andExpect(jsonPath("$.items[1].actor.userId").value(driver.toString()))
                .andReturn().getResponse().getContentAsString();
        assertThat(forDriver).doesNotContain(passenger.toString());
        as("OPERATOR", operator, get(RIDES + "/" + ride + "/events"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].actor.userId").value(passenger.toString()));
    }

    // ---------------------------------------------------------------- transitions et rejeux

    @Test
    void theDriverTransitionAndItsReplayNeverCarryThePassengerAccount() throws Exception {
        UUID ride = insertAppRide("ACCEPTEE");
        UUID key = UUID.randomUUID();

        String first = asDriver(post(RIDES + "/" + ride + "/arrive")
                        .header(KEY, key.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUR_PLACE"))
                .andExpect(jsonPath("$.passenger.id").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        assertThat(first).doesNotContain(passenger.toString());

        // Réponse mémorisée avant le contrat 3.15.0 : elle portait l'identifiant. Le masquage est fait au rejeu.
        rewriteStoredResponseWithPassengerAccount(key);
        String replay = asDriver(post(RIDES + "/" + ride + "/arrive")
                        .header(KEY, key.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(header().string(RideIdempotency.REPLAYED_HEADER, "true"))
                .andExpect(jsonPath("$.passenger.id").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        assertThat(replay).doesNotContain(passenger.toString());
    }

    @Test
    void theDriverCancellationAndItsReplayNeverCarryThePassengerAccount() throws Exception {
        UUID ride = insertAppRide("ACCEPTEE");
        UUID key = UUID.randomUUID();
        String body = "{\"reason\":\"Motif fictif\"}";

        String first = asDriver(post(RIDES + "/" + ride + "/cancel")
                        .header(KEY, key.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ANNULEE"))
                .andExpect(jsonPath("$.passenger.id").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        assertThat(first).doesNotContain(passenger.toString());

        rewriteStoredResponseWithPassengerAccount(key);
        String replay = asDriver(post(RIDES + "/" + ride + "/cancel")
                        .header(KEY, key.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(header().string(RideIdempotency.REPLAYED_HEADER, "true"))
                .andExpect(jsonPath("$.passenger.id").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        assertThat(replay).doesNotContain(passenger.toString());
    }

    @Test
    void thePassengerReplayOfItsOwnResponseKeepsItsAccount() throws Exception {
        UUID ride = insertAppRide("ACCEPTEE");
        UUID key = UUID.randomUUID();
        String body = "{\"reason\":\"Motif fictif\"}";

        as("PASSENGER", passenger, post(RIDES + "/" + ride + "/cancel")
                        .header(KEY, key.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passenger.id").value(passenger.toString()));
        as("PASSENGER", passenger, post(RIDES + "/" + ride + "/cancel")
                        .header(KEY, key.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(header().string(RideIdempotency.REPLAYED_HEADER, "true"))
                .andExpect(jsonPath("$.passenger.id").value(passenger.toString()));
    }

    // ---------------------------------------------------------------- outils

    /** Simule une réponse mémorisée par la version précédente, qui écrivait l'identifiant du compte passager. */
    private void rewriteStoredResponseWithPassengerAccount(UUID key) {
        int updated = jdbc.update(
                "UPDATE fidju.ride_idempotent_requests SET response_body = jsonb_set(response_body::jsonb,"
                        + " '{passenger}', jsonb_build_object('id', ?::text))::text WHERE idempotency_key = ?",
                passenger.toString(),
                key);
        assertThat(updated).isEqualTo(1);
    }

    private ResultActions asDriver(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(
                HttpHeaders.AUTHORIZATION,
                TestTokens.driverOn(T1).subject(driver.toString()).bearer()));
    }

    private ResultActions as(String role, UUID subject, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(
                HttpHeaders.AUTHORIZATION,
                TestTokens.tokenFor(role).subject(subject.toString()).bearer()));
    }

    /** Course commandée depuis l'app par {@code passenger}, attribuée au chauffeur du test. */
    private UUID insertAppRide(String status) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, passenger_id, driver_id, vehicle_id,"
                        + " shift_id, pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof,"
                        + " amount_due_xof, payment_method, price_estimate_id, created_at, accepted_at)"
                        + " VALUES (?, 'APP', ?, 1, 1, ?, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH', ?,"
                        + " now(), now())",
                id,
                status,
                passenger,
                driver,
                V1,
                shift,
                fare,
                UUID.randomUUID());
        return id;
    }

    private void insertEvent(UUID ride, long sequence, String from, String to, UUID actor, String actorRole) {
        jdbc.update(
                "INSERT INTO fidju.ride_events (id, ride_id, sequence, from_status, to_status, actor_user_id,"
                        + " actor_role, occurred_at, recorded_at) VALUES (?, ?, ?, ?, ?, ?, ?, now(), now())",
                UUID.randomUUID(),
                ride,
                sequence,
                from,
                to,
                actor,
                actorRole);
    }
}
