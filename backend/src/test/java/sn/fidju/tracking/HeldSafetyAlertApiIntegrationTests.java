package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Alerte {@code HELD_SAFETY_ALERT} de bout en bout (ADR 0093, contrat 3.29.0) : signalement du téléphone, registre,
 * lectures et accusé de réception, sur une vraie base PostgreSQL (Testcontainers).
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class HeldSafetyAlertApiIntegrationTests {

    private static final String PATH = "/api/v1/tracking/held-driver-actions";
    private static final String ALERTS = "/api/v1/alerts";

    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-000000007801");
    private static final UUID TABLET = UUID.fromString("0190d0a0-0000-7000-8000-000000007811");
    private static final UUID FREE_TABLET = UUID.fromString("0190d0a0-0000-7000-8000-000000007812");
    private static final UUID AWA = UUID.fromString("0190d0a0-0000-7000-8000-000000007821");
    private static final UUID BINTA = UUID.fromString("0190d0a0-0000-7000-8000-000000007822");
    private static final UUID SHIFT = UUID.fromString("0190d0a0-0000-7000-8000-000000007831");
    private static final String SERVICE_ACCOUNT = "0190d0a0-0000-7000-8000-000000007841";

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
                + " created_at) VALUES (?, 'ZG-HSA-1', 'Bajaj RE', 3, 0, 'ACTIVE', now())", VEHICLE);
        TestTablets.insert(jdbc, TABLET, VEHICLE);
        TestTablets.insert(jdbc, FREE_TABLET, null);
        driver(AWA, "+221770007821");
        driver(BINTA, "+221770007822");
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
    void aHeldSafetyAlertOpensItsOwnAlertWithLimitedData() throws Exception {
        Instant safetySince = now.minusSeconds(60);
        send(now, safety(AWA, 2, safetySince));
        String id = only();

        asRole("OPERATOR", get(ALERTS + "/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("HELD_SAFETY_ALERT"))
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.driver.id").value(AWA.toString()))
                .andExpect(jsonPath("$.vehicle.id").value(VEHICLE.toString()))
                .andExpect(jsonPath("$.heldActions", hasSize(1)))
                .andExpect(jsonPath("$.heldActions[0].type").value("SAFETY_ALERT"))
                .andExpect(jsonPath("$.heldActions[0].count").value(2))
                .andExpect(jsonPath("$.heldSince").value(safetySince.toString()))
                .andExpect(jsonPath("$.heldExpiresAt").value(safetySince.plus(72, ChronoUnit.HOURS).toString()))
                .andExpect(jsonPath("$.tabletId").value(nullValue()))
                .andExpect(jsonPath("$.shiftId").value(nullValue()))
                .andExpect(jsonPath("$.rideId").value(nullValue()))
                .andExpect(jsonPath("$.position").value(nullValue()))
                .andExpect(jsonPath("$.positionRecordedAt").value(nullValue()))
                .andExpect(jsonPath("$.passenger").value(nullValue()))
                .andExpect(jsonPath("$.raisedBy").value(nullValue()))
                .andExpect(jsonPath("$.expiredActions").value(nullValue()))
                .andExpect(jsonPath("$.escalatedBySmsAt").value(nullValue()))
                .andExpect(jsonPath("$.heldSafetyOutcome").value(nullValue()))
                .andExpect(jsonPath("$.safetyAlertId").value(nullValue()));
        // L'alerte du gestionnaire compte toujours tout.
        String actions = ids("FLEET_MANAGER", "HELD_DRIVER_ACTIONS").get(0);
        asRole("FLEET_MANAGER", get(ALERTS + "/" + actions)).andExpect(jsonPath("$.heldActions", hasSize(2)));

        send(now.plusSeconds(1), safety(AWA, 3, safetySince.plusSeconds(5)));
        assertThat(only()).isEqualTo(id);
        asRole("OPERATOR", get(ALERTS + "/" + id))
                .andExpect(jsonPath("$.heldActions[0].count").value(3))
                .andExpect(jsonPath("$.heldSince").value(safetySince.plusSeconds(5).toString()));
    }

    @Test
    void aPhoneThatDoesNotSendTheSafetyTimeGivesUnknownTimes() throws Exception {
        send(now, safety(AWA, 1, null));

        asRole("OPERATOR", get(ALERTS + "/" + only()))
                .andExpect(jsonPath("$.heldActions[0].count").value(1))
                .andExpect(jsonPath("$.heldSince").value(nullValue()))
                .andExpect(jsonPath("$.heldExpiresAt").value(nullValue()));
    }

    @Test
    void anOlderReportNeitherOpensNorChanges() throws Exception {
        send(now, nothing(AWA, ""));
        send(now.minusSeconds(10), safety(AWA, 1, now));
        assertThat(ids("OPERATOR", "HELD_SAFETY_ALERT")).isEmpty();

        send(now.plusSeconds(1), safety(AWA, 1, now));
        String id = only();
        send(now.minusSeconds(5), nothing(AWA, ""));
        send(now.minusSeconds(4), safety(AWA, 4, now));

        asRole("OPERATOR", get(ALERTS + "/" + id))
                .andExpect(jsonPath("$.heldActions[0].count").value(1))
                .andExpect(jsonPath("$.heldSafetyOutcome").value(nullValue()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"NO_LONGER_HELD", "EXPIRED_ON_PHONE"})
    void aLostSafetyAlertWaitsForTheAcknowledgement(String outcome, CapturedOutput output) throws Exception {
        Instant safetySince = now.minusSeconds(60);
        send(now, safety(AWA, 1, safetySince));
        String id = only();

        send(now.plusSeconds(1),
                nothing(AWA, "EXPIRED_ON_PHONE".equals(outcome) ? count("SAFETY_ALERT", 1) : ""));
        asRole("OPERATOR", get(ALERTS + "/" + id))
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.heldSafetyOutcome").value(outcome))
                .andExpect(jsonPath("$.heldActions[0].count").value(1))
                .andExpect(jsonPath("$.heldSince").value(safetySince.toString()))
                .andExpect(jsonPath("$.safetyAlertId").value(nullValue()));

        asRole("OPERATOR", post(ALERTS + "/" + id + "/acknowledge"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RESOLVED"))
                .andExpect(jsonPath("$.heldSafetyOutcome").value(outcome))
                .andExpect(jsonPath("$.acknowledgedBy.role").value("OPERATOR"));
        asRole("OPERATOR", post(ALERTS + "/" + id + "/acknowledge"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALERT_ALREADY_ACKNOWLEDGED"));
        assertThat(output.getAll())
                .contains("Alerte " + id + " (alerte de sécurité gardée) : issue " + outcome + ", auteur : téléphone "
                        + TABLET)
                .contains("Alerte " + id + " (HELD_SAFETY_ALERT) fermée par l'accusé de réception, auteur : compte ");
    }

    @Test
    void anAcknowledgedAlertThatIsLostIsReplacedByOneToAcknowledge() throws Exception {
        send(now, safety(AWA, 1, now));
        String first = only();
        asRole("ADMIN", post(ALERTS + "/" + first + "/acknowledge"))
                .andExpect(jsonPath("$.status").value("ACKNOWLEDGED"));
        asRole("ADMIN", post(ALERTS + "/" + first + "/acknowledge")).andExpect(status().isConflict());

        // Accusée, elle suit toujours le signalement.
        send(now.plusSeconds(1), safety(AWA, 2, now));
        asRole("OPERATOR", get(ALERTS + "/" + first))
                .andExpect(jsonPath("$.status").value("ACKNOWLEDGED"))
                .andExpect(jsonPath("$.heldActions[0].count").value(2));

        // Chauffeur absent du signalement.
        send(now.plusSeconds(2));
        asRole("OPERATOR", get(ALERTS + "/" + first))
                .andExpect(jsonPath("$.status").value("RESOLVED"))
                .andExpect(jsonPath("$.heldSafetyOutcome").value("NO_LONGER_HELD"));
        List<String> all = ids("OPERATOR", "HELD_SAFETY_ALERT");
        assertThat(all).hasSize(2).contains(first);
        String second = all.stream().filter(id -> !id.equals(first)).findFirst().orElseThrow();
        asRole("OPERATOR", get(ALERTS + "/" + second))
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.heldSafetyOutcome").value("NO_LONGER_HELD"))
                .andExpect(jsonPath("$.heldActions[0].count").value(2))
                .andExpect(jsonPath("$.heldSince").value(now.toString()))
                .andExpect(jsonPath("$.vehicle.id").value(VEHICLE.toString()))
                .andExpect(jsonPath("$.acknowledgedAt").value(nullValue()));
        asRole("FLEET_MANAGER", post(ALERTS + "/" + second + "/acknowledge"))
                .andExpect(jsonPath("$.status").value("RESOLVED"));
    }

    @Test
    void aNewHeldSafetyAlertLeavesTheWaitingOnesUntouched() throws Exception {
        send(now, safety(AWA, 1, now));
        String first = only();
        send(now.plusSeconds(1), nothing(AWA, ""));

        send(now.plusSeconds(2), safety(AWA, 1, now.plusSeconds(2)));
        send(now.plusSeconds(3), nothing(AWA, ""));
        send(now.plusSeconds(4), safety(AWA, 1, now.plusSeconds(4)));

        // Deux en attente d'accusé et une en cours pour le même couple.
        assertThat(ids("OPERATOR", "HELD_SAFETY_ALERT")).hasSize(3);
        asRole("OPERATOR", get(ALERTS + "/" + first))
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.heldSafetyOutcome").value("NO_LONGER_HELD"))
                .andExpect(jsonPath("$.heldSince").value(now.toString()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN"})
    void theFourBackOfficeRolesReadItAndSupportCannotAcknowledge(String role) throws Exception {
        send(now, safety(AWA, 1, now));
        String id = only();

        assertThat(ids(role, "HELD_SAFETY_ALERT")).containsExactly(id);
        asRole(role, get(ALERTS + "/" + id)).andExpect(status().isOk());
        asRole(role, post(ALERTS + "/" + id + "/acknowledge"))
                .andExpect(result -> assertThat(result.getResponse().getStatus())
                        .isEqualTo("SUPPORT".equals(role) ? 403 : 200));
    }

    @ParameterizedTest
    @ValueSource(strings = {"DRIVER", "PASSENGER"})
    void otherRolesReadNothing(String role) throws Exception {
        send(now, safety(AWA, 1, now));
        String id = only();

        asRole(role, get(ALERTS + "/" + id)).andExpect(status().isForbidden());
    }

    // ---------------------------------------------------------------- outils

    private static String count(String type, int count) {
        return "{\"type\":\"" + type + "\",\"count\":" + count + "}";
    }

    /** {@code safety} alertes de sécurité et un encaissement gardés ; {@code since} nul : champ non envoyé. */
    private String safety(UUID driver, int safety, Instant since) {
        return "{\"driverId\":\"" + driver + "\",\"shiftId\":\"" + SHIFT + "\",\"heldActions\":["
                + count("CASH_PAYMENT", 1) + "," + count("SAFETY_ALERT", safety) + "],\"oldestHeldAt\":\""
                + now.minusSeconds(3600) + "\""
                + (since == null ? "" : ",\"oldestHeldSafetyAlertAt\":\"" + since + "\"")
                + ",\"expiredActionTotals\":[]}";
    }

    /** Plus rien de gardé pour ce chauffeur, avec ces totaux de suppressions. */
    private static String nothing(UUID driver, String expired) {
        return "{\"driverId\":\"" + driver + "\",\"heldActions\":[],\"expiredActionTotals\":[" + expired + "]}";
    }

    private static String tablet(UUID tablet) {
        return TestTokens.tabletAccount(tablet).subject(SERVICE_ACCOUNT).bearer();
    }

    private void send(Instant reportedAt, String... entries) throws Exception {
        String body = "{\"reportedAt\":\"" + reportedAt + "\",\"countersStartedAt\":\"" + counters + "\",\"drivers\":["
                + Arrays.stream(entries).collect(Collectors.joining(",")) + "]}";
        mvc.perform(put(PATH).header(HttpHeaders.AUTHORIZATION, tablet(TABLET))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isNoContent());
    }

    private ResultActions asRole(String role, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).bearer()));
    }

    private List<String> ids(String role, String type) throws Exception {
        String page = asRole(role, get(ALERTS + "?type=" + type))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(page, "$.items[*].id");
    }

    private String only() throws Exception {
        List<String> ids = ids("OPERATOR", "HELD_SAFETY_ALERT");
        assertThat(ids).hasSize(1);
        return ids.get(0);
    }
}
