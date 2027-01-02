package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.Period;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.account.PassengerDataEraser;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Effacement à l'échéance des données d'un compte passager tenues par le module Courses (L1-ACC-03,
 * {@link RidePassengerDataEraser}), sur la vraie base PostgreSQL (Testcontainers), sous le rôle {@code fidju_app}.
 *
 * <p><strong>Données de test fictives</strong> : numéros, noms, lieux et identifiants inventés.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class RidePassengerErasureIntegrationTests {

    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-0000000009e1");
    private static final String PHONE = "+221700000009";
    private static final String NAME = "Nom fictif effacement";
    private static final String CREATED = "2026-12-01T08:00:00Z";
    private static final ObjectMapper JSON = new ObjectMapper();

    /** Toutes les tables du module. Une nouvelle table s'ajoute ici et à l'effacement. */
    private static final List<String> MODULE_TABLES = List.of(
            "rides", "ride_events", "ride_share_links", "ride_idempotent_requests", "ride_payment_timeouts",
            "landmarks");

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
    private List<PassengerDataEraser> erasers;

    private final UUID passenger = UUID.randomUUID();
    private final UUID otherPassenger = UUID.randomUUID();
    private final UUID operator = UUID.randomUUID();
    private final UUID driver = UUID.randomUUID();
    private final UUID shift = UUID.randomUUID();
    private UUID fare;

    private UUID paid;
    private UUID cancelledByPassenger;
    private UUID cancelledByOperator;
    private UUID otherRide;
    private UUID operatorRide;
    private UUID hailedRide;

    @BeforeEach
    void seed() {
        emptyTables();
        fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status, created_at)"
                        + " VALUES (?, 'ZG-901', 'Modèle fictif', 3, 1000, 'ACTIVE', now())",
                VEHICLE);
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                        + " VALUES (?, ?, ?, 'OPEN', '2026-12-01T06:00:00Z', 1000)",
                shift, driver, VEHICLE);

        paid = ride("APP", "PAYEE", passenger, null);
        jdbc.update(
                "UPDATE fidju.rides SET final_price_xof = 500, paid_at = ?::timestamptz, payment_status = 'SUCCEEDED'"
                        + " WHERE id = ?",
                CREATED, paid);
        jdbc.update(
                "INSERT INTO fidju.payments (id, ride_id, shift_id, method, status, revision, amount_xof,"
                        + " announced_price_xof, amount_due_xof, recorded_by_user_id, recorded_by_role, created_at,"
                        + " completed_at) VALUES (?, ?, ?, 'CASH', 'SUCCEEDED', 1, 500, 500, 500, ?, 'DRIVER',"
                        + " ?::timestamptz, ?::timestamptz)",
                UUID.randomUUID(), paid, shift, driver, CREATED, CREATED);
        event(paid, 1, null, "DEMANDEE", passenger, "PASSENGER");
        event(paid, 2, "DEMANDEE", "RECHERCHE", null, "SYSTEM");
        event(paid, 3, "RECHERCHE", "ACCEPTEE", driver, "DRIVER");

        cancelledByPassenger = ride("APP", "ANNULEE", passenger, passenger);
        event(cancelledByPassenger, 1, null, "DEMANDEE", passenger, "PASSENGER");
        event(cancelledByPassenger, 2, "DEMANDEE", "ANNULEE", passenger, "PASSENGER");
        cancelledByOperator = ride("APP", "ANNULEE", passenger, operator);

        otherRide = ride("APP", "ANNULEE", otherPassenger, otherPassenger);
        event(otherRide, 1, null, "DEMANDEE", otherPassenger, "PASSENGER");
        operatorRide = ride("OPERATEUR", "DISPATCH_OPERATEUR", null, null);
        hailedRide = ride("HELEE", "TERMINEE", null, null);

        link(paid);
        link(cancelledByPassenger);
        link(otherRide);
    }

    @AfterEach
    void emptyTables() {
        jdbc.update("DELETE FROM fidju.payments");
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        jdbc.update("DELETE FROM fidju.ride_idempotent_requests");
        jdbc.update("DELETE FROM fidju.shifts WHERE id = ?", shift);
        jdbc.update("DELETE FROM fidju.vehicles WHERE id = ?", VEHICLE);
    }

    @Test
    void thePassengerRidesAreDetachedAndNothingOfTheAccountRemainsInTheModule(CapturedOutput output) {
        List<Map<String, Object>> amounts = amounts();
        String payments = rows("payments", "true");
        String untouched = untouched();

        erase(passenger);

        for (UUID ride : List.of(paid, cancelledByPassenger, cancelledByOperator)) {
            Map<String, Object> row = jdbc.queryForMap(
                    "SELECT passenger_id, passenger_detached_at, version, revision FROM fidju.rides WHERE id = ?",
                    ride);
            assertThat(row.get("passenger_id")).isNull();
            assertThat(row.get("passenger_detached_at")).isNotNull();
            assertThat(row.get("version")).isEqualTo(1L);
            assertThat(row.get("revision")).isEqualTo(2L);
        }
        assertThat(canceller(cancelledByPassenger)).isNull();
        assertThat(canceller(cancelledByOperator)).isEqualTo(operator);
        // Motif écrit par le passager effacé avec le compte ; celui de l'opérateur reste (choix 93-2 B).
        assertThat(reason(cancelledByPassenger)).isNull();
        assertThat(reason(cancelledByOperator)).isEqualTo("Motif fictif");
        assertThat(reason(otherRide)).isEqualTo("Motif fictif");
        for (String table : MODULE_TABLES) {
            assertThat(rows(table, "to_jsonb(t)::text LIKE '%" + passenger + "%'")).as(table).isNull();
        }
        assertThat(jdbc.queryForList("SELECT ride_id FROM fidju.ride_share_links", UUID.class))
                .containsExactly(otherRide);
        // Aucune transition effacée : seul le compte du passager auteur est retiré.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.ride_events", Integer.class)).isEqualTo(6);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM fidju.ride_events WHERE actor_detached_at IS NOT NULL AND actor_user_id IS NULL"
                        + " AND actor_role = 'PASSENGER'", Integer.class)).isEqualTo(3);
        assertThat(jdbc.queryForObject(
                "SELECT actor_user_id FROM fidju.ride_events WHERE ride_id = ? AND sequence = 3", UUID.class, paid))
                .isEqualTo(driver);
        assertThat(amounts()).isEqualTo(amounts);
        assertThat(rows("payments", "true")).isEqualTo(payments);
        // Courses saisies par l'opérateur (même numéro), hélées et d'un autre compte : intactes.
        assertThat(untouched()).isEqualTo(untouched);
        assertThat(output.getAll()).doesNotContain(PHONE).doesNotContain(NAME);
    }

    @Test
    void aSecondErasureChangesNothing() {
        erase(passenger);
        String state = state();

        erase(passenger);

        assertThat(state()).isEqualTo(state);
    }

    @Test
    void aRolledBackErasureLeavesEverything() {
        String state = state();

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            eraser().erase(passenger);
            status.setRollbackOnly();
        });

        assertThat(state()).isEqualTo(state);
    }

    @Test
    void memorizedResponsesOfThePassengerAreDeletedAndThoseOfOthersNoLongerNameTheAccount() throws Exception {
        UUID open = ride("APP", "DISPATCH_OPERATEUR", passenger, null);
        event(open, 1, null, "DEMANDEE", passenger, "PASSENGER");
        UUID key = UUID.randomUUID();
        MockHttpServletRequestBuilder cancel = post("/api/v1/rides/" + open + "/cancel")
                .header("Idempotency-Key", key.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"Motif fictif\"}");
        JsonNode first = body(as(operator, "OPERATOR", cancel).andExpect(status().isOk()));
        assertThat(first.at("/passenger/id").asText()).isEqualTo(passenger.toString());
        memorize(passenger, "{\"id\":\"" + open + "\"}");
        memorize(operator, "{\"cancellation\":{\"cancelledBy\":{\"userId\":\"" + passenger
                + "\",\"role\":\"PASSENGER\"}}}");
        // Vue du chauffeur : le compte du passager y est déjà masqué (ADR 0069), son motif non.
        memorize(driver, cancelledView(cancelledByPassenger, "PASSENGER", "Motif du passager"));
        memorize(driver, cancelledView(otherRide, "PASSENGER", "Motif d'un autre passager"));
        memorize(operator, cancelledView(cancelledByOperator, "OPERATOR", "Motif de l'opérateur"));
        memorize(otherPassenger, "{\"passenger\":{\"id\":\"" + otherPassenger + "\"}}");

        erase(passenger);

        assertThat(rows("ride_idempotent_requests", "to_jsonb(t)::text LIKE '%" + passenger + "%'")).isNull();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.ride_idempotent_requests", Integer.class))
                .isEqualTo(6);
        assertThat(rows("ride_idempotent_requests", "true"))
                .doesNotContain("Motif du passager")
                .contains("Motif d'un autre passager", "Motif de l'opérateur");
        assertThat(rows("ride_idempotent_requests", "caller_id = '" + otherPassenger + "'"))
                .contains(otherPassenger.toString());
        // Le renvoi de la même clé reste un rejeu : aucune seconde annulation, le compte n'y est plus.
        JsonNode replayed = body(as(operator, "OPERATOR", cancel).andExpect(status().isOk()));
        assertThat(replayed.get("passenger").isNull()).isTrue();
        assertThat(replayed.get("status").asText()).isEqualTo("ANNULEE");
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM fidju.ride_events WHERE ride_id = ?", Integer.class, open)).isEqualTo(2);
    }

    @Test
    void theBackOfficeStillReadsDetachedRidesWithoutPassenger() throws Exception {
        erase(passenger);

        for (UUID ride : List.of(paid, cancelledByPassenger)) {
            JsonNode view = body(as(operator, "OPERATOR", get("/api/v1/rides/" + ride)).andExpect(status().isOk()));
            assertThat(view.get("passenger").isNull()).isTrue();
            assertThat(view.get("origin").asText()).isEqualTo("APP");
        }
        JsonNode cancellation = body(as(operator, "SUPPORT", get("/api/v1/rides/" + cancelledByPassenger))
                .andExpect(status().isOk())).get("cancellation");
        assertThat(cancellation.at("/cancelledBy/role").asText()).isEqualTo("PASSENGER");
        assertThat(cancellation.at("/cancelledBy/userId").isNull()).isTrue();
        assertThat(cancellation.has("reason")).isFalse();
        JsonNode events = body(as(operator, "FLEET_MANAGER", get("/api/v1/rides/" + cancelledByPassenger + "/events"))
                .andExpect(status().isOk()));
        assertThat(events.get("items")).hasSize(2).allSatisfy(event -> {
            assertThat(event.at("/actor/role").asText()).isEqualTo("PASSENGER");
            assertThat(event.at("/actor/userId").isNull()).isTrue();
        });
        JsonNode list = body(as(operator, "OPERATOR", get("/api/v1/rides")).andExpect(status().isOk()));
        assertThat(list.get("items")).hasSize(6);
    }

    @Test
    void theAnonymizationStillAppliesToADetachedRide() {
        erase(passenger);

        new RideAnonymization(
                        namedJdbc,
                        transactionManager,
                        new RideAnonymizationProperties(Period.ofMonths(12), 50),
                        Clock.fixed(Instant.parse("2028-01-15T10:00:00Z"), ZoneOffset.UTC),
                        environment,
                        new SimpleMeterRegistry())
                .anonymize();

        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM fidju.rides WHERE anonymized_at IS NOT NULL AND pickup_point IS NULL",
                Integer.class)).isEqualTo(6);
    }

    @Test
    void theAuthorOfATransitionCanOnlyBeWithdrawnAndARideCannotBeLeftWithoutAccountUnmarked() {
        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE fidju.ride_events SET actor_user_id = ? WHERE ride_id = ?", UUID.randomUUID(), paid))
                .hasMessageContaining("ride_events_actor_guard");
        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE fidju.ride_events SET actor_user_id = NULL WHERE ride_id = ? AND sequence = 1", paid))
                .hasMessageContaining("ride_events_actor_guard");
        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE fidju.ride_events SET actor_user_id = NULL, actor_detached_at = now()"
                                + " WHERE ride_id = ? AND sequence = 3", paid))
                .hasMessageContaining("ride_events_actor_ck");
        assertThatThrownBy(() -> jdbc.update("UPDATE fidju.rides SET passenger_id = NULL WHERE id = ?", paid))
                .hasMessageContaining("rides_passenger_app_ck");
        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE fidju.rides SET cancellation_reason = NULL WHERE id = ?", cancelledByPassenger))
                .hasMessageContaining("rides_cancellation_ck");
        erase(passenger);
        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE fidju.rides SET passenger_id = ? WHERE id = ?", passenger, paid))
                .hasMessageContaining("rides_passenger_detached_ck");
    }

    // ---------------------------------------------------------------- outils

    /** Par le bean tel que le module {@code account} l'appelle, dans une transaction. */
    private void erase(UUID account) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> eraser().erase(account));
    }

    private PassengerDataEraser eraser() {
        return erasers.stream()
                .filter(candidate -> candidate.module() == PassengerDataEraser.OwningModule.RIDE)
                .findFirst()
                .orElseThrow();
    }

    private UUID ride(String origin, String status, UUID owner, UUID canceller) {
        UUID id = UUID.randomUUID();
        boolean assigned = origin.equals("HELEE") || status.equals("PAYEE");
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, passenger_id, driver_id, vehicle_id,"
                        + " shift_id, pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof,"
                        + " amount_due_xof, payment_method, created_at, started_at, customer_phone, customer_name,"
                        + " price_estimate_id)"
                        + " VALUES (?, ?, ?, 1, 1, ?, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH',"
                        + " ?::timestamptz, ?::timestamptz, ?, ?, ?)",
                id, origin, status.equals("ANNULEE") ? "RECHERCHE" : status, owner,
                assigned ? driver : null, assigned ? VEHICLE : null, assigned ? shift : null,
                fare, CREATED, assigned ? CREATED : null,
                // Course saisie par l'opérateur au numéro du passager, sans compte (rides_operator_ck).
                origin.equals("OPERATEUR") ? PHONE : null,
                origin.equals("OPERATEUR") ? NAME : null,
                origin.equals("OPERATEUR") ? UUID.randomUUID() : null);
        if (status.equals("ANNULEE")) {
            jdbc.update(
                    "UPDATE fidju.rides SET status = 'ANNULEE', cancelled_at = created_at, cancelled_by_user_id = ?,"
                            + " cancelled_by_role = ?, cancellation_reason = 'Motif fictif',"
                            + " cancelled_from_status = 'RECHERCHE' WHERE id = ?",
                    canceller, canceller.equals(operator) ? "OPERATOR" : "PASSENGER", id);
        }
        return id;
    }

    private void event(UUID ride, int sequence, String from, String to, UUID actor, String role) {
        jdbc.update(
                "INSERT INTO fidju.ride_events (id, ride_id, sequence, from_status, to_status, actor_user_id,"
                        + " actor_role, recorded_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?::timestamptz)",
                UUID.randomUUID(), ride, sequence, from, to, actor, role, CREATED);
    }

    private void link(UUID ride) {
        jdbc.update(
                "INSERT INTO fidju.ride_share_links (id, ride_id, token_hash, created_at, expires_at)"
                        + " VALUES (?, ?, sha256(?::bytea), now(), now() + interval '2 hours')",
                UUID.randomUUID(), ride, ride.toString());
    }

    private void memorize(UUID caller, String body) {
        jdbc.update(
                "INSERT INTO fidju.ride_idempotent_requests (id, caller_id, idempotency_key, operation, request_hash,"
                        + " response_status, response_body, created_at)"
                        + " VALUES (?, ?, ?, 'cancelRide', sha256('essai'::bytea), 200, ?, now())",
                UUID.randomUUID(), caller, UUID.randomUUID(), body);
    }

    private static String cancelledView(UUID ride, String role, String reason) {
        return "{\"id\":\"" + ride + "\",\"cancellation\":{\"cancelledBy\":{\"role\":\"" + role
                + "\"},\"reason\":\"" + reason + "\"}}";
    }

    private UUID canceller(UUID ride) {
        return jdbc.queryForObject("SELECT cancelled_by_user_id FROM fidju.rides WHERE id = ?", UUID.class, ride);
    }

    private String reason(UUID ride) {
        return jdbc.queryForObject("SELECT cancellation_reason FROM fidju.rides WHERE id = ?", String.class, ride);
    }

    private List<Map<String, Object>> amounts() {
        return jdbc.queryForList("SELECT id, status, version, announced_price_xof, discount_xof, amount_due_xof,"
                + " final_price_xof, payment_status, paid_at FROM fidju.rides ORDER BY id");
    }

    private String untouched() {
        String ids = "('" + otherRide + "','" + operatorRide + "','" + hailedRide + "')";
        return rows("rides", "id IN " + ids) + rows("ride_events", "ride_id IN " + ids);
    }

    private String state() {
        return String.join("\n", MODULE_TABLES.stream().map(table -> table + rows(table, "true")).toList());
    }

    /** Lignes d'une table qui satisfont la condition, en texte ; {@code null} sans ligne. */
    private String rows(String table, String condition) {
        return jdbc.queryForObject(
                "SELECT string_agg(to_jsonb(t)::text, ',' ORDER BY to_jsonb(t)::text) FROM fidju." + table
                        + " t WHERE " + condition,
                String.class);
    }

    private ResultActions as(UUID subject, String role, MockHttpServletRequestBuilder request) throws Exception {
        request.with(sent -> {
            sent.removeHeader(HttpHeaders.AUTHORIZATION);
            sent.addHeader(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).subject(subject.toString()).bearer());
            return sent;
        });
        return mvc.perform(request);
    }

    private static JsonNode body(ResultActions actions) throws Exception {
        return JSON.readTree(actions.andReturn().getResponse().getContentAsString());
    }
}
