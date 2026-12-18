package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.Period;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Trace d'accès aux encaissements d'une remise de caisse ({@code listCashHandoverPayments}, contrat 3.5.1 ; L1-DRV-02,
 * partie 6 ; ADR 0046, points 5 et 6), sur la vraie base PostgreSQL (Testcontainers), sous le rôle d'exécution
 * {@code fidju_app}, avec les contrôles réels de la sécurité : une ligne par réponse {@code 200}, page suivante comprise ;
 * aucune ligne pour une requête refusée ; contenu limité aux identifiants ; échec d'écriture rendu en erreur serveur, sans
 * encaissement ; purge après 3 mois ({@link CashHandoverAccessTracePurge}) ; droits de {@code fidju_app}.
 *
 * <p>Sur un vrai port HTTP, pour que l'échec d'écriture soit rendu par le conteneur de servlets comme en recette ; les
 * autres requêtes passent par MockMvc.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0, immatriculation et motif
 * inventés qui ne désignent personne.
 */
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class CashHandoverAccessTraceIntegrationTests {

    private static final String HANDOVERS = "/api/v1/cash-handovers";
    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-0000000009a1");
    private static final String REASON = "Motif fictif d'ecart T6";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private CashHandoverAccessTracePurge purge;

    @Autowired
    private CashHandoverAccessTraceProperties properties;

    private UUID driver;
    private UUID handover;
    private List<UUID> payments;
    private List<UUID> rides;

    @BeforeEach
    void aClosedShiftWithItsHandoverAndThreeCashPayments() {
        emptyTables();
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, fleet_number, model, seat_capacity, odometer_km, status,"
                        + " created_at) VALUES (?, 'ZG-961', 'T61', 'Modèle fictif', 3, 1000, 'ACTIVE', now())",
                VEHICLE);
        driver = UUID.randomUUID();
        UUID shift = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km, ended_at,"
                        + " end_odometer_km, closed_by_role) VALUES (?, ?, ?, 'CLOSED', '2026-11-05T06:00:00Z', 1000,"
                        + " '2026-11-05T16:00:00Z', 1010, 'DRIVER')",
                shift,
                driver,
                VEHICLE);
        handover = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.cash_handovers (id, shift_id, driver_id, status, cash_ride_count,"
                        + " expected_amount_xof, declared_amount_xof, created_at)"
                        + " VALUES (?, ?, ?, 'PENDING_VALIDATION', 3, 1500, 1450, '2026-11-05T16:00:00Z')",
                handover,
                shift,
                driver);
        rides = List.of(insertRide(shift), insertRide(shift), insertRide(shift));
        payments = List.of(
                insertCashPayment(rides.get(0), shift, "2026-11-05T08:00:00Z", 500, null),
                insertCashPayment(rides.get(1), shift, "2026-11-05T09:00:00Z", 450, REASON),
                insertCashPayment(rides.get(2), shift, "2026-11-05T10:00:00Z", 500, null));
    }

    @AfterEach
    void leaveNoTraceNorHandover() {
        emptyTables();
    }

    private void emptyTables() {
        jdbc.update("DELETE FROM fidju.cash_handover_access_traces");
        jdbc.update("DELETE FROM fidju.payment_idempotent_requests");
        jdbc.update("DELETE FROM fidju.payments");
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        jdbc.update("DELETE FROM fidju.ride_idempotent_requests");
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
        jdbc.update("DELETE FROM fidju.planned_shift_changes");
        jdbc.update("DELETE FROM fidju.planned_shifts");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
    }

    // ---------------------------------------------------------------- une ligne par réponse 200

    /**
     * Chaque page rendue écrit sa ligne, page suivante demandée par {@code cursor} comprise : appelant ({@code sub}),
     * remise, heure du cœur. Aucun regroupement : la même page relue en écrit une autre.
     */
    @Test
    void eachServedPageWritesOneLine(CapturedOutput output) throws Exception {
        UUID manager = UUID.randomUUID();
        UUID admin = UUID.randomUUID();
        Instant before = Instant.now().minusSeconds(1);

        String page1 = as("FLEET_MANAGER", manager, get(paymentsOf(handover)).param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andReturn().getResponse().getContentAsString();
        assertThat(traces()).hasSize(1);
        String cursor = JsonPath.read(page1, "$.nextCursor");
        as("FLEET_MANAGER", manager, get(paymentsOf(handover)).param("limit", "2").param("cursor", cursor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1));
        as("ADMIN", admin, get(paymentsOf(handover)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(3));
        Instant after = Instant.now().plusSeconds(1);

        List<Map<String, Object>> rows = traces();
        assertThat(rows).hasSize(3);
        assertThat(rows).allSatisfy(row -> {
            assertThat(row.get("cash_handover_id")).isEqualTo(handover);
            assertThat(((Timestamp) row.get("accessed_at")).toInstant()).isBetween(before, after);
        });
        assertThat(rows)
                .extracting(row -> row.get("accessed_by_user_id"))
                .containsExactlyInAnyOrder(manager, manager, admin);
        // Motif d'écart jamais dans les journaux applicatifs.
        assertThat(output.getAll()).doesNotContain(REASON);
    }

    // ---------------------------------------------------------------- aucune ligne pour une requête refusée

    /** Rôles hors des {@code x-roles} : {@code 403}, aucune ligne. */
    @ParameterizedTest
    @ValueSource(strings = {"DRIVER", "OPERATOR", "SUPPORT", "PASSENGER", "TABLET"})
    void aForbiddenRequestWritesNoLine(String role) throws Exception {
        as(role, UUID.randomUUID(), get(paymentsOf(handover))).andExpect(status().isForbidden());

        assertThat(traces()).isEmpty();
    }

    /** {@code 401}, {@code 404} (inconnue ou identifiant illisible) et {@code 400} : aucune ligne. */
    @Test
    void unauthenticatedUnknownOrInvalidRequestsWriteNoLine() throws Exception {
        mvc.perform(get(paymentsOf(handover))).andExpect(status().isUnauthorized());
        as("FLEET_MANAGER", UUID.randomUUID(), get(paymentsOf(UUID.randomUUID()))).andExpect(status().isNotFound());
        as("ADMIN", UUID.randomUUID(), get(HANDOVERS + "/pas-un-uuid/cash-payments")).andExpect(status().isNotFound());
        as("FLEET_MANAGER", UUID.randomUUID(), get(paymentsOf(handover)).param("limit", "0"))
                .andExpect(status().isBadRequest());
        as("FLEET_MANAGER", UUID.randomUUID(), get(paymentsOf(handover)).param("cursor", "pas un curseur !"))
                .andExpect(status().isBadRequest());

        assertThat(traces()).isEmpty();
    }

    // ---------------------------------------------------------------- contenu limité aux identifiants

    /**
     * La table n'a que l'identifiant de la ligne, la remise, l'appelant et l'heure ; la ligne écrite ne contient ni le
     * motif, ni un montant, ni un identifiant de paiement ou de course, ni le curseur.
     */
    @Test
    void aLineHoldsTheIdentifiersOnly() throws Exception {
        UUID manager = UUID.randomUUID();
        String page1 = as("FLEET_MANAGER", manager, get(paymentsOf(handover)).param("limit", "1"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String cursor = JsonPath.read(page1, "$.nextCursor");
        as("FLEET_MANAGER", manager, get(paymentsOf(handover)).param("limit", "1").param("cursor", cursor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].discrepancyReason").value(REASON));

        assertThat(jdbc.queryForList(
                        "SELECT column_name FROM information_schema.columns WHERE table_schema = 'fidju'"
                                + " AND table_name = 'cash_handover_access_traces'",
                        String.class))
                .containsExactlyInAnyOrder("id", "cash_handover_id", "accessed_by_user_id", "accessed_at");
        List<String> lines = jdbc.queryForList(
                "SELECT row_to_json(t)::text FROM fidju.cash_handover_access_traces t", String.class);
        assertThat(lines).hasSize(2).allSatisfy(line -> {
            assertThat(line).contains(handover.toString()).contains(manager.toString()).doesNotContain(REASON)
                    .doesNotContain(cursor).doesNotContain(driver.toString());
            payments.forEach(payment -> assertThat(line).doesNotContain(payment.toString()));
            rides.forEach(ride -> assertThat(line).doesNotContain(ride.toString()));
        });
    }

    // ---------------------------------------------------------------- échec d'écriture

    /**
     * Écriture de la trace refusée par la base (droit {@code INSERT} retiré à {@code fidju_app} le temps du test) : la
     * lecture échoue en erreur serveur, sans aucun encaissement ni motif dans la réponse, et aucune ligne n'est écrite.
     */
    @Test
    void aTraceWriteFailureFailsTheReadWithoutAnyPayment(CapturedOutput output) {
        JdbcTemplate owner = new JdbcTemplate(new DriverManagerDataSource(
                TestDatabase.container().getJdbcUrl(), TestDatabase.MIGRATION_USER, TestDatabase.MIGRATION_PASSWORD));
        owner.execute("REVOKE INSERT ON TABLE fidju.cash_handover_access_traces FROM fidju_app");
        ResponseEntity<String> response;
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.set(
                    HttpHeaders.AUTHORIZATION,
                    TestTokens.tokenFor("FLEET_MANAGER").subject(UUID.randomUUID().toString()).bearer());
            response = http.exchange(paymentsOf(handover), HttpMethod.GET, new HttpEntity<>(headers), String.class);
        } finally {
            owner.execute("GRANT INSERT ON TABLE fidju.cash_handover_access_traces TO fidju_app");
        }

        assertThat(response.getStatusCode().is5xxServerError()).as("statut %s", response.getStatusCode()).isTrue();
        String body = String.valueOf(response.getBody());
        assertThat(body).doesNotContain(REASON).doesNotContain("discrepancyReason").doesNotContain("items");
        payments.forEach(payment -> assertThat(body).doesNotContain(payment.toString()));
        rides.forEach(ride -> assertThat(body).doesNotContain(ride.toString()));
        assertThat(traces()).isEmpty();
        assertThat(output.getAll()).doesNotContain(REASON);

        // Droit rendu : la lecture suivante est servie et tracée.
        assertThat(http.exchange(paymentsOf(handover), HttpMethod.GET, new HttpEntity<>(bearer("ADMIN")), String.class)
                        .getStatusCode()
                        .value())
                .isEqualTo(200);
        assertThat(traces()).hasSize(1);
    }

    // ---------------------------------------------------------------- conservation de 3 mois

    /**
     * Sans propriété {@code fidju.driver.cash-handover-access-trace.retention} (ni dans {@code application.yml}, ni dans
     * ce test), le cœur démarré retient 3 mois (ADR 0046, point 6).
     */
    @Test
    void theRetentionDefaultsToThreeMonthsInTheRunningCore() {
        assertThat(properties.retention()).isEqualTo(Period.parse("P3M"));
        Instant now = Instant.parse("2026-11-07T10:00:00Z");
        assertThat(purge.cutoff(now)).isEqualTo(Instant.parse("2026-08-07T10:00:00Z"));
    }

    @Test
    void linesOlderThanThreeMonthsArePurgedByTheAppRole() {
        assertThat(jdbc.queryForObject("SELECT current_user", String.class)).isEqualTo("fidju_app");
        UUID old = insertTrace("now() - interval '3 months 1 day'");
        UUID recent = insertTrace("now() - interval '3 months' + interval '1 day'");
        UUID today = insertTrace("now()");

        assertThat(purge.purge()).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT id FROM fidju.cash_handover_access_traces", UUID.class))
                .containsExactlyInAnyOrder(recent, today)
                .doesNotContain(old);
        // Rien de plus à supprimer : la purge rejouée ne change rien.
        assertThat(purge.purge()).isZero();
        // La remise consultée n'est pas touchée.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.cash_handovers", Integer.class)).isEqualTo(1);
    }

    /** {@code fidju_app} : SELECT, INSERT et DELETE (purge) ; ni UPDATE (même de colonne) ni TRUNCATE. */
    @Test
    void theAppRoleCannotRewriteALine() {
        for (String kept : new String[] {"SELECT", "INSERT", "DELETE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.cash_handover_access_traces', ?)", Boolean.class, kept))
                    .as(kept)
                    .isTrue();
        }
        for (String revoked : new String[] {"UPDATE", "TRUNCATE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.cash_handover_access_traces', ?)", Boolean.class, revoked))
                    .as(revoked)
                    .isFalse();
        }
        assertThat(jdbc.queryForObject(
                        "SELECT has_any_column_privilege('fidju.cash_handover_access_traces', 'UPDATE')", Boolean.class))
                .isFalse();
    }

    // ---------------------------------------------------------------- outils

    private static String paymentsOf(UUID handoverId) {
        return HANDOVERS + "/" + handoverId + "/cash-payments";
    }

    private ResultActions as(String role, UUID subject, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(
                HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).subject(subject.toString()).bearer()));
    }

    private static HttpHeaders bearer(String role) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).subject(UUID.randomUUID().toString()).bearer());
        return headers;
    }

    private List<Map<String, Object>> traces() {
        return jdbc.queryForList("SELECT cash_handover_id, accessed_by_user_id, accessed_at"
                + " FROM fidju.cash_handover_access_traces ORDER BY accessed_at, id");
    }

    private UUID insertTrace(String accessedAt) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.cash_handover_access_traces (id, cash_handover_id, accessed_by_user_id, accessed_at)"
                        + " VALUES (?, ?, ?, " + accessedAt + ")",
                id,
                handover,
                UUID.randomUUID());
        return id;
    }

    /** Course hélée écrite directement, terminée, prix annoncé 500 XOF, payable en espèces. */
    private UUID insertRide(UUID shift) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, created_at, started_at) VALUES (?, 'HELEE', 'TERMINEE', 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH', now(), now())",
                id,
                driver,
                VEHICLE,
                shift,
                fare);
        return id;
    }

    /** Encaissement en espèces réussi écrit directement (500 dus), à l'heure donnée. */
    private UUID insertCashPayment(UUID ride, UUID shift, String completedAt, long amount, String reason) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.payments (id, ride_id, shift_id, method, status, revision, amount_xof,"
                        + " announced_price_xof, amount_due_xof, discrepancy_reason, recorded_by_user_id,"
                        + " recorded_by_role, created_at, completed_at)"
                        + " VALUES (?, ?, ?, 'CASH', 'SUCCEEDED', 1, ?, 500, 500, ?, ?, 'DRIVER', ?::timestamptz,"
                        + " ?::timestamptz)",
                id,
                ride,
                shift,
                amount,
                reason,
                driver,
                completedAt,
                completedAt);
        return id;
    }
}
