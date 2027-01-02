package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * {@code getSharedRide} (L1-RID-04) de bout en bout : sécurité réelle et base PostgreSQL. Données, noms, numéros et
 * positions fictifs ; le seuil de la limite de débit est propre au test.
 */
@SpringBootTest(properties = {
    "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
    "fidju.anonymous-access.shared-ride.per-ip-limit=10000",
    "fidju.anonymous-access.shared-ride.per-ip-window=1h"
})
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class SharedRideApiIntegrationTests {

    private static final UUID VEHICLE = UUID.fromString("00000000-0000-7000-8000-000000000822");
    private static final String FIRST_NAME = "Prenomfictif";
    private static final String LAST_NAME = "Nomfictif";
    private static final String DRIVER_PHONE = "+221700000822";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper mapper;

    private final List<UUID> deletionRequesters = new ArrayList<>();
    private UUID driver;
    private UUID shift;
    private Instant now;

    @BeforeEach
    void oneDriverOnShift() {
        emptyTables();
        now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        driver = UUID.randomUUID();
        shift = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, fleet_number, model, seat_capacity, odometer_km,"
                        + " status, created_at) VALUES (?, 'ZG-822', 'T-08', 'Modèle fictif', 3, 1000, 'ACTIVE', now())",
                VEHICLE);
        jdbc.update(
                "INSERT INTO fidju.users (id, phone_number, first_name, last_name, roles, enabled, created_at,"
                        + " created_by_id, updated_at, updated_by_id)"
                        + " VALUES (?, ?, ?, ?, ARRAY['DRIVER']::varchar(20)[], true, now(), ?, now(), ?)",
                driver,
                DRIVER_PHONE,
                FIRST_NAME,
                LAST_NAME,
                driver,
                driver);
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                        + " VALUES (?, ?, ?, 'OPEN', ?, 1000)",
                shift,
                driver,
                VEHICLE,
                at(now.minus(Duration.ofHours(3))));
    }

    @AfterEach
    void emptyTables() {
        for (UUID requester : deletionRequesters) {
            TestDatabase.owner().update("DELETE FROM fidju.account_deletion_requests WHERE user_id = ?", requester);
        }
        deletionRequesters.clear();
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        jdbc.update("DELETE FROM fidju.vehicle_positions");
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
        if (driver != null) {
            jdbc.update("DELETE FROM fidju.users WHERE id = ?", driver);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"DEMANDEE", "RECHERCHE", "DISPATCH_OPERATEUR"})
    void withoutADriverOnlyTheStatusIsShown(String rideStatus) throws Exception {
        String token = link(insertRide(rideStatus, false, UUID.randomUUID()), now.plus(Duration.ofHours(1)));

        JsonNode view = view(token);

        assertStatusOnly(view, rideStatus);
    }

    @Test
    void withADriverButNoPositionThePositionIsNull() throws Exception {
        String token = link(insertRide("ACCEPTEE", true, UUID.randomUUID()), now.plus(Duration.ofHours(1)));

        JsonNode view = view(token);

        assertThat(view.path("driverFirstName").asText()).isEqualTo(FIRST_NAME);
        assertThat(view.path("vehicle").path("id").asText()).isEqualTo(VEHICLE.toString());
        assertThat(view.path("vehicle").path("plateNumber").asText()).isEqualTo("ZG-822");
        assertThat(view.path("vehicle").path("fleetNumber").asText()).isEqualTo("T-08");
        assertThat(view.path("lastPosition").isNull()).isTrue();
        assertThat(view.path("lastPositionAt").isNull()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ACCEPTEE", "SUR_PLACE", "EN_COURSE"})
    void theLatestPositionOfTheShiftOfTheRideIsShownAndNothingElse(String rideStatus) throws Exception {
        String token = link(insertRide(rideStatus, true, UUID.randomUUID()), now.plus(Duration.ofHours(1)));
        Instant measured = now.minusSeconds(60);
        position(measured.minusSeconds(30), 12.1, true, shift);
        position(measured, 12.5, true, shift);
        // Plus récentes mais hors service, ou d'un autre service : jamais montrées.
        position(measured.plusSeconds(10), 13.0, false, null);
        UUID previous = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, ended_at, start_odometer_km,"
                        + " end_odometer_km, closed_by_role) VALUES (?, ?, ?, 'CLOSED', ?, ?, 900, 1000, 'DRIVER')",
                previous,
                driver,
                VEHICLE,
                at(now.minus(Duration.ofHours(8))),
                at(now.minus(Duration.ofHours(4))));
        position(measured.plusSeconds(20), 14.0, true, previous);

        String body = read(token).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andReturn().getResponse().getContentAsString();

        JsonNode view = mapper.readTree(body);
        assertThat(view.fieldNames()).toIterable().containsExactlyInAnyOrder(
                "status", "driverFirstName", "vehicle", "lastPosition", "lastPositionAt", "updatedAt");
        assertThat(view.path("status").asText()).isEqualTo(rideStatus);
        assertThat(view.path("vehicle").fieldNames()).toIterable()
                .containsExactlyInAnyOrder("id", "plateNumber", "fleetNumber");
        assertThat(view.path("lastPosition").fieldNames()).toIterable().containsExactlyInAnyOrder("lat", "lng");
        assertThat(view.path("lastPosition").path("lat").asDouble()).isEqualTo(12.5);
        assertThat(view.path("lastPosition").path("lng").asDouble()).isEqualTo(-16.25);
        assertThat(Instant.parse(view.path("lastPositionAt").asText())).isEqualTo(measured);
        assertThat(body)
                .doesNotContain(LAST_NAME)
                .doesNotContain("700000822")
                .doesNotContain("Départ fictif")
                .doesNotContain("Arrivée fictive");
    }

    @ParameterizedTest
    @ValueSource(strings = {"TERMINEE", "PAYEE", "ANNULEE"})
    void forFifteenMinutesAfterTheEndOnlyTheStatusIsShown(String rideStatus) throws Exception {
        UUID ride = insertEndedRide(rideStatus, now.minus(Duration.ofMinutes(14)));
        position(now.minusSeconds(60), 12.5, true, shift);
        String token = link(ride, now.plus(Duration.ofHours(1)));

        JsonNode view = view(token);

        assertStatusOnly(view, rideStatus);
    }

    @ParameterizedTest
    @ValueSource(strings = {"TERMINEE", "PAYEE", "ANNULEE"})
    void fifteenMinutesAfterTheEndTheLinkStops(String rideStatus) throws Exception {
        String token = link(
                insertEndedRide(rideStatus, now.minus(Duration.ofMinutes(15))), now.plus(Duration.ofHours(1)));

        assertStopped(token);
    }

    @Test
    void unknownExpiredAndDeletedAccountLinksGetTheSameAnswer() throws Exception {
        String unknown = newToken();
        String expired = link(insertRide("ACCEPTEE", true, UUID.randomUUID()), now.minusSeconds(1));
        // L'échéance du lien l'emporte sur les 15 minutes qui suivent la fin.
        String endedAndExpired = link(insertEndedRide("TERMINEE", now.minusSeconds(60)), now.minusSeconds(1));
        UUID passenger = UUID.randomUUID();
        String deleted = link(insertRide("RECHERCHE", false, passenger), now.plus(Duration.ofHours(1)));
        read(deleted).andExpect(status().isOk());
        requestDeletion(passenger);

        String reference = assertStopped(unknown);
        assertThat(assertStopped(expired)).isEqualTo(reference);
        assertThat(assertStopped(endedAndExpired)).isEqualTo(reference);
        assertThat(assertStopped(deleted)).isEqualTo(reference);
        assertThat(assertStopped("court")).isEqualTo(reference);
        assertThat(assertStopped("x".repeat(129))).isEqualTo(reference);
        assertThat(assertStopped(newToken() + "/suite")).isEqualTo(reference);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PASSENGER", "DRIVER", "OPERATOR", "ADMIN"})
    void aValidAccessTokenIsRefused(String role) throws Exception {
        String token = link(insertRide("RECHERCHE", false, UUID.randomUUID()), now.plus(Duration.ofHours(1)));

        mvc.perform(get(path(token)).header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).bearer()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.instance").value("/api/v1/shared-rides/masque"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"POST", "PUT", "PATCH", "DELETE"})
    void onlyGetIsOpen(String method) throws Exception {
        String token = newToken();

        mvc.perform(request(HttpMethod.valueOf(method), path(token)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.instance").value("/api/v1/shared-rides/masque"));
        mvc.perform(request(HttpMethod.valueOf(method), path(token))
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor("ADMIN").bearer()))
                .andExpect(status().isForbidden());
    }

    /** Journaux du web et de la sécurité au niveau le plus bavard : le jeton n'y est jamais. */
    @Test
    void theTokenNeverReachesTheLogs(CapturedOutput output) throws Exception {
        String token = link(insertRide("EN_COURSE", true, UUID.randomUUID()), now.plus(Duration.ofHours(1)));
        String unknown = newToken();

        traced(() -> {
            read(token).andExpect(status().isOk());
            read(unknown).andExpect(status().isNotFound());
            mvc.perform(request(HttpMethod.POST, path(token))).andExpect(status().isUnauthorized());
        });

        assertThat(output.getAll())
                .contains("/api/v1/shared-rides/masque")
                .doesNotContain(token)
                .doesNotContain(unknown);
    }

    /** Un préfixe encodé désigne la même route pour la sécurité : le jeton y est masqué de la même façon. */
    @Test
    void anEncodedPrefixIsMaskedToo(CapturedOutput output) throws Exception {
        String token = link(insertRide("RECHERCHE", false, UUID.randomUUID()), now.plus(Duration.ofHours(1)));
        String unknown = newToken();
        String encoded = "/api/v1/shared-r%69des/";

        traced(() -> {
            mvc.perform(get(URI.create(encoded + token))).andExpect(status().isOk());
            mvc.perform(get(URI.create(encoded + unknown)))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.instance").value(encoded + "masque"));
            mvc.perform(request(HttpMethod.POST, URI.create(encoded + token)))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.instance").value(encoded + "masque"));
        });

        assertThat(output.getAll())
                .contains(encoded + "masque")
                .doesNotContain(token)
                .doesNotContain(unknown);
    }

    // ---------------------------------------------------------------- outils

    /**
     * Appels faits avec les journaux du web et de la sécurité au niveau {@code TRACE}, rétabli ensuite. Avec MockMvc, la
     * servlet de Spring journalise sous sa propre classe ({@code TestDispatcherServlet}), qui écrit le chemin demandé.
     */
    private static void traced(Calls calls) throws Exception {
        Logger web = (Logger) LoggerFactory.getLogger("org.springframework.web");
        Logger security = (Logger) LoggerFactory.getLogger("org.springframework.security");
        Logger servlet = (Logger) LoggerFactory.getLogger("org.springframework.test.web.servlet");
        Level servletLevel = servlet.getLevel();
        Level webLevel = web.getLevel();
        Level securityLevel = security.getLevel();
        try {
            web.setLevel(Level.TRACE);
            security.setLevel(Level.TRACE);
            servlet.setLevel(Level.TRACE);
            calls.run();
        } finally {
            web.setLevel(webLevel);
            security.setLevel(securityLevel);
            servlet.setLevel(servletLevel);
        }
    }

    private interface Calls {
        void run() throws Exception;
    }

    private ResultActions read(String token) throws Exception {
        return mvc.perform(get(path(token)));
    }

    private JsonNode view(String token) throws Exception {
        return mapper.readTree(read(token)
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andReturn().getResponse().getContentAsString());
    }

    private String assertStopped(String token) throws Exception {
        return read(token)
                .andExpect(status().isNotFound())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.code").value("SHARE_LINK_NOT_FOUND"))
                .andExpect(jsonPath("$.instance").value("/api/v1/shared-rides/masque"))
                .andReturn().getResponse().getContentAsString();
    }

    private static void assertStatusOnly(JsonNode view, String rideStatus) {
        assertThat(view.fieldNames()).toIterable().containsExactlyInAnyOrder(
                "status", "driverFirstName", "vehicle", "lastPosition", "lastPositionAt", "updatedAt");
        assertThat(view.path("status").asText()).isEqualTo(rideStatus);
        assertThat(view.path("driverFirstName").isNull()).isTrue();
        assertThat(view.path("vehicle").isNull()).isTrue();
        assertThat(view.path("lastPosition").isNull()).isTrue();
        assertThat(view.path("lastPositionAt").isNull()).isTrue();
        assertThat(view.path("updatedAt").asText()).isNotBlank();
    }

    /** Course écrite directement ; une course {@code EN_COURSE} porte son heure de départ. */
    private UUID insertRide(String rideStatus, boolean assigned, UUID passenger) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        Instant created = now.minus(Duration.ofHours(1));
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, passenger_id, driver_id, vehicle_id,"
                        + " shift_id, pickup_point, pickup_label, dropoff_point, dropoff_label, fare_id,"
                        + " announced_price_xof, discount_xof, amount_due_xof, payment_method, created_at, started_at)"
                        + " VALUES (?, 'APP', ?, 1, 1, ?, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography, 'Départ fictif',"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, 'Arrivée fictive', ?, 500, 0, 500,"
                        + " 'CASH', ?, ?)",
                id,
                rideStatus,
                passenger,
                assigned ? driver : null,
                assigned ? VEHICLE : null,
                assigned ? shift : null,
                fare,
                at(created),
                rideStatus.equals("EN_COURSE") ? at(created) : null);
        return id;
    }

    /** Course finie à {@code endedAt} : annulation portée par la course, fin de course par son journal. */
    private UUID insertEndedRide(String rideStatus, Instant endedAt) {
        if (rideStatus.equals("ANNULEE")) {
            UUID passenger = UUID.randomUUID();
            UUID id = insertRide("RECHERCHE", false, passenger);
            jdbc.update(
                    "UPDATE fidju.rides SET status = 'ANNULEE', cancelled_at = ?, cancelled_by_user_id = ?,"
                            + " cancelled_by_role = 'PASSENGER', cancellation_reason = 'Motif fictif',"
                            + " cancelled_from_status = 'RECHERCHE' WHERE id = ?",
                    at(endedAt),
                    passenger,
                    id);
            event(id, 2, "RECHERCHE", "ANNULEE", endedAt);
            return id;
        }
        UUID id = insertRide(rideStatus, true, UUID.randomUUID());
        event(id, 2, "EN_COURSE", "TERMINEE", endedAt);
        if (rideStatus.equals("PAYEE")) {
            // Le paiement, plus récent, ne relance pas les 15 minutes.
            event(id, 3, "TERMINEE", "PAYEE", now);
        }
        return id;
    }

    private void event(UUID ride, int sequence, String from, String to, Instant recordedAt) {
        jdbc.update(
                "INSERT INTO fidju.ride_events (id, ride_id, sequence, from_status, to_status, actor_user_id,"
                        + " actor_role, recorded_at) VALUES (?, ?, ?, ?, ?, ?, 'DRIVER', ?)",
                UUID.randomUUID(),
                ride,
                sequence,
                from,
                to,
                driver,
                at(recordedAt));
    }

    private String link(UUID ride, Instant expiresAt) {
        String token = newToken();
        jdbc.update(
                "INSERT INTO fidju.ride_share_links (id, ride_id, token_hash, created_at, expires_at)"
                        + " VALUES (?, ?, ?, ?, ?)",
                UUID.randomUUID(),
                ride,
                RideIdempotency.sha256(token),
                at(expiresAt.minus(Duration.ofHours(2))),
                at(expiresAt));
        return token;
    }

    private void position(Instant recordedAt, double lat, boolean onDuty, UUID ofShift) {
        jdbc.update(
                "INSERT INTO fidju.vehicle_positions (vehicle_id, source, recorded_at, received_at, point, on_duty,"
                        + " shift_id) VALUES (?, 'TABLET', ?, now(),"
                        + " ST_SetSRID(ST_MakePoint(-16.25, ?), 4326)::geography, ?, ?)",
                VEHICLE,
                at(recordedAt),
                lat,
                onDuty,
                ofShift);
    }

    private void requestDeletion(UUID passenger) {
        deletionRequesters.add(passenger);
        jdbc.update(
                "INSERT INTO fidju.account_deletion_requests (id, user_id, channel, status, requested_at,"
                        + " disabled_at, requested_by_id, requested_by_role) VALUES (?, ?, 'APP', 'ACCOUNT_DISABLED',"
                        + " now(), now(), ?, 'PASSENGER')",
                UUID.randomUUID(),
                passenger,
                passenger);
    }

    private static String newToken() {
        return "jeton-fictif-" + UUID.randomUUID();
    }

    private static String path(String token) {
        return "/api/v1/shared-rides/" + token;
    }

    private static Timestamp at(Instant instant) {
        return Timestamp.from(instant);
    }
}
