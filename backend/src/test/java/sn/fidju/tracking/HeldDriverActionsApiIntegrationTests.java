package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * {@code reportHeldDriverActions} de bout en bout (contrat 3.28.0) : sécurité réelle, registre des alertes et routes des
 * alertes, sur une vraie base PostgreSQL (Testcontainers).
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
class HeldDriverActionsApiIntegrationTests {

    private static final String PATH = "/api/v1/tracking/held-driver-actions";
    private static final String ALERTS = "/api/v1/alerts";

    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-000000007701");
    private static final UUID TABLET = UUID.fromString("0190d0a0-0000-7000-8000-000000007711");
    private static final UUID FREE_TABLET = UUID.fromString("0190d0a0-0000-7000-8000-000000007712");
    private static final UUID AWA = UUID.fromString("0190d0a0-0000-7000-8000-000000007721");
    private static final UUID BINTA = UUID.fromString("0190d0a0-0000-7000-8000-000000007722");
    private static final UUID SHIFT = UUID.fromString("0190d0a0-0000-7000-8000-000000007731");
    private static final String SERVICE_ACCOUNT = "0190d0a0-0000-7000-8000-000000007741";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    private Instant now;
    private Instant counters;

    @BeforeEach
    void fleetAndDrivers() {
        cleanup();
        now = Instant.now().truncatedTo(ChronoUnit.MILLIS).minusSeconds(3600);
        counters = now.minus(30, ChronoUnit.DAYS);
        jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status,"
                + " created_at) VALUES (?, 'ZG-HLD-1', 'Bajaj RE', 3, 0, 'ACTIVE', now())", VEHICLE);
        TestTablets.insert(jdbc, TABLET, VEHICLE);
        TestTablets.insert(jdbc, FREE_TABLET, null);
        driver(AWA, "+221770007721");
        driver(BINTA, "+221770007722");
        jdbc.update("INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                + " VALUES (?, ?, ?, 'OPEN', now(), 0)", SHIFT, AWA, VEHICLE);
    }

    private void driver(UUID id, String phone) {
        Timestamp at = Timestamp.from(Instant.now());
        jdbc.update("INSERT INTO fidju.users (id, phone_number, first_name, last_name, roles, enabled, created_at,"
                        + " created_by_id, updated_at, updated_by_id)"
                        + " VALUES (?, ?, 'Prénom', 'Nom', ARRAY['DRIVER']::varchar(20)[], true, ?, ?, ?, ?)",
                id, phone, at, id, at, id);
    }

    @AfterEach
    void cleanup() {
        jdbc.update("DELETE FROM fidju.alerts WHERE tablet_id IN (?, ?)", TABLET, FREE_TABLET);
        jdbc.update("DELETE FROM fidju.tracking_idempotent_requests WHERE operation IN"
                + " ('reportHeldDriverActions', 'acknowledgeAlert')");
        jdbc.update("DELETE FROM fidju.shifts WHERE id = ?", SHIFT);
        // Les états des signalements suivent la fiche du téléphone (ON DELETE CASCADE).
        jdbc.update("DELETE FROM fidju.tablets WHERE id IN (?, ?)", TABLET, FREE_TABLET);
        jdbc.update("DELETE FROM fidju.vehicles WHERE id = ?", VEHICLE);
        jdbc.update("DELETE FROM fidju.users WHERE id IN (?, ?)", AWA, BINTA);
    }

    @Test
    void aReportOpensOneAlertAndFollowsIt() throws Exception {
        send(now, entry(AWA, SHIFT, count("CASH_PAYMENT", 2), now.minusSeconds(60), ""));
        String id = only("status=OPEN");
        asManager(get(ALERTS + "/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("HELD_DRIVER_ACTIONS"))
                .andExpect(jsonPath("$.tabletId").value(TABLET.toString()))
                .andExpect(jsonPath("$.driver.id").value(AWA.toString()))
                .andExpect(jsonPath("$.shiftId").value(SHIFT.toString()))
                .andExpect(jsonPath("$.vehicle.id").value(VEHICLE.toString()))
                .andExpect(jsonPath("$.heldActions[0].type").value("CASH_PAYMENT"))
                .andExpect(jsonPath("$.heldActions[0].count").value(2))
                .andExpect(jsonPath("$.heldSince").value(now.minusSeconds(60).toString()))
                .andExpect(jsonPath("$.heldExpiresAt").value(now.minusSeconds(60).plus(72, ChronoUnit.HOURS).toString()))
                .andExpect(jsonPath("$.expiredActions", hasSize(0)))
                .andExpect(jsonPath("$.position").value(nullValue()))
                .andExpect(jsonPath("$.rideId").value(nullValue()))
                .andExpect(jsonPath("$.raisedBy").value(nullValue()))
                .andExpect(jsonPath("$.passenger").value(nullValue()));

        send(now.plusSeconds(1), entry(AWA, SHIFT, count("CASH_PAYMENT", 3), now.minusSeconds(60), ""));
        assertThat(only("status=OPEN")).isEqualTo(id);
        asManager(get(ALERTS + "/" + id)).andExpect(jsonPath("$.heldActions[0].count").value(3));

        // Plus rien n'est gardé, sans suppression : fermée.
        send(now.plusSeconds(2));
        asManager(get(ALERTS + "/" + id))
                .andExpect(jsonPath("$.status").value("RESOLVED"))
                .andExpect(jsonPath("$.heldActions", hasSize(0)))
                .andExpect(jsonPath("$.heldSince").value(nullValue()));
    }

    @Test
    void deletionsAreCountedOnceAndNeedTheAcknowledgement() throws Exception {
        String expired = count("CASH_PAYMENT", 2);
        send(now, entry(AWA, null, "", null, expired));
        String id = only("status=OPEN");

        // Même totaux sous une nouvelle clé : rien de plus ; la suppression tient l'alerte ouverte.
        send(now.plusSeconds(1), entry(AWA, null, "", null, expired));
        send(now.plusSeconds(2));
        asManager(get(ALERTS + "/" + id))
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.expiredActions[0].count").value(2));

        asManager(post(ALERTS + "/" + id + "/acknowledge"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RESOLVED"))
                .andExpect(jsonPath("$.acknowledgedBy.role").value("FLEET_MANAGER"));

        // Total inchangé après la fermeture : aucune nouvelle alerte ; total en hausse : le seul excédent.
        send(now.plusSeconds(3), entry(AWA, null, "", null, expired));
        assertThat(all("")).containsExactly(id);
        send(now.plusSeconds(4), entry(AWA, null, "", null, count("CASH_PAYMENT", 3)));
        asManager(get(ALERTS + "/" + only("status=OPEN"))).andExpect(jsonPath("$.expiredActions[0].count").value(1));
    }

    @Test
    void aNewDeletionOnAnAcknowledgedAlertOpensAnother() throws Exception {
        String held = count("RIDE_STATUS", 1);
        send(now, entry(AWA, null, held, now, count("CASH_PAYMENT", 1)));
        String first = only("status=OPEN");
        asManager(post(ALERTS + "/" + first + "/acknowledge"))
                .andExpect(jsonPath("$.status").value("ACKNOWLEDGED"));

        send(now.plusSeconds(1), entry(AWA, null, held, now, count("CASH_PAYMENT", 4)));

        String second = only("status=OPEN");
        assertThat(second).isNotEqualTo(first);
        asManager(get(ALERTS + "/" + first)).andExpect(jsonPath("$.status").value("RESOLVED"));
        asManager(get(ALERTS + "/" + second))
                .andExpect(jsonPath("$.expiredActions[0].count").value(3))
                .andExpect(jsonPath("$.heldActions[0].type").value("RIDE_STATUS"));
    }

    @Test
    void anOlderReportOnlyBringsItsDeletions() throws Exception {
        send(now, entry(AWA, null, count("CASH_PAYMENT", 1), now, ""));
        String id = only("status=OPEN");

        send(now.minusSeconds(10), entry(AWA, null, count("CASH_PAYMENT", 5), now, count("OTHER", 1)));

        asManager(get(ALERTS + "/" + id))
                .andExpect(jsonPath("$.heldActions[0].count").value(1))
                .andExpect(jsonPath("$.expiredActions[0].type").value("OTHER"));
    }

    @Test
    void anotherCountersStartCountsFromZeroAgain() throws Exception {
        send(now, entry(AWA, null, "", null, count("CASH_PAYMENT", 2)));
        counters = counters.plusSeconds(5);
        send(now.plusSeconds(1), entry(AWA, null, "", null, count("CASH_PAYMENT", 2)));

        asManager(get(ALERTS + "/" + only("status=OPEN"))).andExpect(jsonPath("$.expiredActions[0].count").value(4));
    }

    @Test
    void anUnknownDriverOrShiftIsIgnoredWithoutRefusal() throws Exception {
        UUID unknown = UUID.randomUUID();
        send(now,
                entry(unknown, null, count("OTHER", 1), now, count("OTHER", 1)),
                entry(BINTA, SHIFT, count("OTHER", 1), now, ""));

        asManager(get(ALERTS + "/" + only("status=OPEN")))
                .andExpect(jsonPath("$.driver.id").value(BINTA.toString()))
                .andExpect(jsonPath("$.shiftId").value(nullValue()));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.held_action_expired_totals WHERE driver_id = ?",
                        Integer.class, unknown))
                .isZero();
    }

    @Test
    void theSameKeyAppliesOnceAndIsBoundToTheTablet() throws Exception {
        UUID key = UUID.randomUUID();
        String body = body(now, entry(AWA, null, count("OTHER", 1), now, ""));
        report(TABLET, key, body).andExpect(status().isNoContent()).andExpect(content().string(""));
        report(TABLET, key, body)
                .andExpect(status().isNoContent())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(content().string(""));
        assertThat(all("")).hasSize(1);

        report(FREE_TABLET, key, body)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
    }

    @Test
    void aTabletWithoutVehicleIsAccepted() throws Exception {
        report(FREE_TABLET, UUID.randomUUID(), body(now, entry(AWA, null, count("OTHER", 1), now, "")))
                .andExpect(status().isNoContent());
        asManager(get(ALERTS + "/" + only("status=OPEN"))).andExpect(jsonPath("$.vehicle").value(nullValue()));
    }

    @Test
    void theKeyIsRequiredAndAFutureCountersStartIsRefused() throws Exception {
        mvc.perform(put(PATH).header(HttpHeaders.AUTHORIZATION, tablet(TABLET))
                        .contentType(MediaType.APPLICATION_JSON).content(body(now)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_MISSING"));
        counters = now.plusSeconds(1);
        report(TABLET, UUID.randomUUID(), body(now, entry(AWA, null, count("OTHER", 1), now, "")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertThat(all("")).isEmpty();
    }

    @Test
    void anOutOfRangeTimeIsRefusedAndNothingIsWritten() throws Exception {
        Instant outOfRange = Instant.parse("+10000-01-01T00:00:00Z");
        report(TABLET, UUID.randomUUID(), body(now, entry(AWA, null, count("OTHER", 1), outOfRange, "")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors[0].field").value("drivers[0].oldestHeldAt"));

        for (String table : List.of("alerts", "held_action_tablet_reports", "held_action_expired_totals")) {
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM fidju." + table + " WHERE tablet_id = ?", Integer.class, TABLET))
                    .as(table)
                    .isZero();
        }
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.tracking_idempotent_requests WHERE caller_id = ?",
                        Integer.class, UUID.fromString(SERVICE_ACCOUNT)))
                .isZero();
    }

    @Test
    void theTabletRoleOnlyPuts() throws Exception {
        mvc.perform(get(PATH).header(HttpHeaders.AUTHORIZATION, tablet(TABLET)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void aRevokedTabletIsRefused() throws Exception {
        TestTablets.revoke(jdbc, TABLET);
        report(TABLET, UUID.randomUUID(), body(now))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TABLET_REVOKED"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"DRIVER", "PASSENGER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN"})
    void onlyTheTabletRoleReports(String role) throws Exception {
        TestTablets.ensureRoleTablet(jdbc);
        mvc.perform(put(PATH).header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).bearer())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(body(now)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"OPERATOR", "SUPPORT", "ADMIN"})
    void onlyTheFleetManagerSeesTheAlert(String role) throws Exception {
        send(now, entry(AWA, null, count("OTHER", 1), now, ""));
        String id = only("status=OPEN");
        String bearer = TestTokens.tokenFor(role).bearer();

        mvc.perform(get(ALERTS + "?type=HELD_DRIVER_ACTIONS").header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(0)));
        mvc.perform(get(ALERTS + "/" + id).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isNotFound());
        mvc.perform(post(ALERTS + "/" + id + "/acknowledge").header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(result -> assertThat(result.getResponse().getStatus())
                        .isEqualTo("SUPPORT".equals(role) ? 403 : 404));
    }

    // ---------------------------------------------------------------- outils

    private static String count(String type, int count) {
        return "{\"type\":\"" + type + "\",\"count\":" + count + "}";
    }

    private static String entry(UUID driver, UUID shift, String held, Instant oldest, String expired) {
        return "{\"driverId\":\"" + driver + "\",\"shiftId\":" + (shift == null ? "null" : "\"" + shift + "\"")
                + ",\"heldActions\":[" + held + "],\"oldestHeldAt\":"
                + (oldest == null ? "null" : "\"" + oldest + "\"")
                + ",\"expiredActionTotals\":[" + expired + "]}";
    }

    private String body(Instant reportedAt, String... entries) {
        return "{\"reportedAt\":\"" + reportedAt + "\",\"countersStartedAt\":\"" + counters + "\",\"drivers\":["
                + Arrays.stream(entries).collect(Collectors.joining(",")) + "]}";
    }

    private static String tablet(UUID tablet) {
        return TestTokens.tabletAccount(tablet).subject(SERVICE_ACCOUNT).bearer();
    }

    private void send(Instant reportedAt, String... entries) throws Exception {
        report(TABLET, UUID.randomUUID(), body(reportedAt, entries)).andExpect(status().isNoContent());
    }

    private ResultActions report(UUID tablet, UUID key, String body) throws Exception {
        return mvc.perform(put(PATH).header(HttpHeaders.AUTHORIZATION, tablet(tablet))
                .header("Idempotency-Key", key.toString())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions asManager(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor("FLEET_MANAGER").bearer()));
    }

    private List<String> all(String query) throws Exception {
        String page = asManager(get(ALERTS + "?type=HELD_DRIVER_ACTIONS&" + query))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(page, "$.items[*].id");
    }

    private String only(String query) throws Exception {
        List<String> ids = all(query);
        assertThat(ids).hasSize(1);
        return ids.get(0);
    }
}
