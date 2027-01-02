package sn.fidju.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Array;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.Period;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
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
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Trace des lectures du motif d'écart hors de la vue de caisse ({@code getPayment}, {@code listRidePayments} et
 * {@code lastPayment} de {@code listUnpaidRides} ; L1-PAY-01 ; contrat 3.12.0 ; ADR 0063, décision 18), sur la vraie
 * base PostgreSQL (Testcontainers), sous le rôle d'exécution {@code fidju_app}, avec les contrôles réels de la sécurité :
 * une ligne par réponse {@code 200} qui rend au moins un motif non nul au gestionnaire de flotte ou à l'administrateur
 * (page suivante comprise) ; aucune ligne pour le chauffeur auteur, les autres rôles, une réponse sans motif ou une
 * requête refusée ; contenu limité aux identifiants ; échec d'écriture rendu en erreur serveur sans motif ; purge à
 * 3 mois aux bornes, avec une horloge simulée.
 *
 * <p>Sur un vrai port HTTP, pour que l'échec d'écriture soit rendu par le conteneur de servlets comme en recette ; les
 * autres requêtes passent par MockMvc.
 *
 * <p>Jeu de données (courses {@code TERMINEE} non payées du chauffeur A, par heure de fin croissante ; un encaissement
 * en espèces est toujours réussi et unique par course, écrit ici directement) : {@code rideN}, dont le dernier paiement
 * est un paiement Wave échoué sans motif ; {@code rideA}, avec un Wave échoué, un Wave annulé puis l'encaissement en
 * espèces du chauffeur A avec motif ; {@code rideB}, avec l'encaissement du chauffeur B avec motif.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0, motifs inventés.
 */
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class, UnpaidRideTestClockConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class PaymentDiscrepancyReadTraceIntegrationTests {

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000009c1");
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000009d1");
    private static final String UNPAID = "/api/v1/payments/unpaid-rides";

    /** Motifs fictifs et reconnaissables, cherchés dans les lignes de trace, les réponses refusées et les journaux. */
    private static final String REASON_1 = "Motif fictif d'ecart de test 9A";

    private static final String REASON_2 = "Motif fictif d'ecart de test 9B";
    private static final Instant T0 = Instant.parse("2026-11-05T09:00:00Z");
    private static final Instant NOW = T0.plus(Duration.ofDays(1));

    @Autowired
    private MockMvc mvc;

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private UnpaidRideTestClockConfiguration.SettableClock clock;

    @Autowired
    private PaymentDiscrepancyReadTracePurge purge;

    @Autowired
    private PaymentDiscrepancyReadTraceProperties properties;

    private UUID driverA;
    private UUID driverB;
    private UUID shiftA;
    private UUID rideA;
    private UUID rideN;
    private UUID rideB;
    private UUID wave;
    private UUID cashA;
    private UUID cashB;
    private UUID waveOfN;

    @BeforeEach
    void twoUnpaidRidesAndTheirPayments() {
        clock.set(NOW);
        emptyTables();
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status, created_at)"
                        + " VALUES (?, 'ZG-931', 'Modèle fictif', 3, 1000, 'ACTIVE', now())",
                V1);
        TestTablets.insert(jdbc, T1, V1);
        TestTablets.ensureRoleTablet(jdbc);
        driverA = UUID.randomUUID();
        driverB = UUID.randomUUID();
        shiftA = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                        + " VALUES (?, ?, ?, 'OPEN', '2026-11-05T06:00:00Z', 1000)",
                shiftA,
                driverA,
                V1);

        rideN = insertUnpaidRide(T0);
        waveOfN = insertPayment(rideN, "WAVE", "FAILED", T0.plusSeconds(10), 500, null, null);
        rideA = insertUnpaidRide(T0.plusSeconds(600));
        wave = insertPayment(rideA, "WAVE", "FAILED", T0.plusSeconds(660), 500, null, null);
        insertPayment(rideA, "WAVE", "CANCELLED", T0.plusSeconds(690), 500, null, null);
        cashA = insertPayment(rideA, "CASH", "SUCCEEDED", T0.plusSeconds(720), 450, driverA, REASON_1);
        rideB = insertUnpaidRide(T0.plusSeconds(1200));
        cashB = insertPayment(rideB, "CASH", "SUCCEEDED", T0.plusSeconds(1300), 400, driverB, REASON_2);
    }

    @AfterEach
    void leaveNoTraceNorPayment() {
        emptyTables();
    }

    private void emptyTables() {
        jdbc.update("DELETE FROM fidju.payment_discrepancy_read_traces");
        jdbc.update("DELETE FROM fidju.payment_idempotent_requests");
        jdbc.update("DELETE FROM fidju.payments");
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        jdbc.update("DELETE FROM fidju.ride_idempotent_requests");
    }

    static Stream<String> tracedRoles() {
        return Stream.of("FLEET_MANAGER", "ADMIN");
    }

    // ---------------------------------------------------------------- getPayment

    /** Gestionnaire de flotte et administrateur : une ligne avec le lecteur, l'heure du cœur, l'opération et le paiement. */
    @ParameterizedTest(name = "getPayment lu par {0}")
    @MethodSource("tracedRoles")
    void getPaymentWithAReasonWritesOneLine(String role, CapturedOutput output) throws Exception {
        UUID reader = UUID.randomUUID();

        as(role, reader, "/api/v1/payments/" + cashA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.discrepancyReason").value(REASON_1));

        assertThat(lines()).hasSize(1).first().satisfies(line -> {
            assertThat(line.reader()).isEqualTo(reader);
            assertThat(line.at()).isEqualTo(NOW);
            assertThat(line.operation()).isEqualTo("getPayment");
            assertThat(line.paymentIds()).containsExactly(cashA);
        });
        assertThat(output.getAll()).doesNotContain(REASON_1);
        // Chaque lecture réussie laisse sa ligne : la même lecture rejouée en écrit une autre.
        as(role, reader, "/api/v1/payments/" + cashA).andExpect(status().isOk());
        assertThat(lines()).hasSize(2);
    }

    /** Le motif de B est lu par un gestionnaire : l'auteur de l'encaissement ne compte pas, le lecteur si. */
    @Test
    void getPaymentOfAnotherAuthorWritesItsOwnPaymentId() throws Exception {
        as("ADMIN", UUID.randomUUID(), "/api/v1/payments/" + cashB).andExpect(status().isOk());

        assertThat(lines()).extracting(Line::paymentIds).containsExactly(List.of(cashB));
    }

    @ParameterizedTest(name = "getPayment sans motif lu par {0}")
    @MethodSource("tracedRoles")
    void getPaymentWithoutAReasonWritesNoLine(String role) throws Exception {
        as(role, UUID.randomUUID(), "/api/v1/payments/" + wave)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.discrepancyReason").value(org.hamcrest.Matchers.nullValue()));

        assertThat(lines()).isEmpty();
    }

    @ParameterizedTest(name = "getPayment lu par {0}, qui ne reçoit pas le motif")
    @ValueSource(strings = {"OPERATOR", "SUPPORT"})
    void getPaymentByARoleWithoutTheReasonWritesNoLine(String role) throws Exception {
        String body = as(role, UUID.randomUUID(), "/api/v1/payments/" + cashA)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(mapper.readTree(body).has("discrepancyReason")).isFalse();
        assertThat(lines()).isEmpty();
    }

    /** Le chauffeur auteur lit sa propre donnée depuis la tablette de son véhicule : le motif est rendu, sans trace. */
    @Test
    void getPaymentByTheAuthorDriverWritesNoLine() throws Exception {
        mvc.perform(get("/api/v1/payments/" + cashA)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.driverOn(T1).subject(driverA.toString()).bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.discrepancyReason").value(REASON_1));

        assertThat(lines()).isEmpty();
    }

    @Test
    void refusedGetPaymentRequestsWriteNoLine() throws Exception {
        mvc.perform(get("/api/v1/payments/" + cashA)).andExpect(status().isUnauthorized());
        as("FLEET_MANAGER", UUID.randomUUID(), "/api/v1/payments/" + UUID.randomUUID())
                .andExpect(status().isNotFound());
        as("ADMIN", UUID.randomUUID(), "/api/v1/payments/pas-un-uuid").andExpect(status().isNotFound());
        as("TABLET", UUID.randomUUID(), "/api/v1/payments/" + cashA).andExpect(status().isForbidden());
        // Passager : la course n'a pas de compte passager, donc 404 sans révéler le paiement.
        as("PASSENGER", UUID.randomUUID(), "/api/v1/payments/" + cashA).andExpect(status().isNotFound());
        // Autre chauffeur, ou même chauffeur depuis une autre tablette : 404.
        mvc.perform(get("/api/v1/payments/" + cashA)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.driverOn(T1).subject(driverB.toString()).bearer()))
                .andExpect(status().isNotFound());

        assertThat(lines()).isEmpty();
    }

    // ---------------------------------------------------------------- listRidePayments

    /** Une ligne par page qui rend un motif non nul, page suivante demandée par {@code cursor} comprise. */
    @ParameterizedTest(name = "listRidePayments lu par {0}")
    @MethodSource("tracedRoles")
    void eachRidePaymentsPageWithAReasonWritesOneLine(String role, CapturedOutput output) throws Exception {
        UUID reader = UUID.randomUUID();
        String uri = ridePayments(rideA);

        // Page 1 : les deux paiements Wave, sans motif : aucune ligne.
        String page1 = as(role, reader, uri + "?limit=2")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andReturn().getResponse().getContentAsString();
        assertThat(lines()).isEmpty();

        // Page 2 (cursor) : l'encaissement en espèces, avec motif : une ligne.
        String cursor = mapper.readTree(page1).get("nextCursor").asText();
        as(role, reader, uri + "?limit=2&cursor=" + cursor)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].discrepancyReason").value(REASON_1))
                .andExpect(jsonPath("$.nextCursor").value(org.hamcrest.Matchers.nullValue()));
        assertThat(lines()).hasSize(1);

        // Liste complète : une ligne de plus, pour la seule page, avec le seul paiement dont un motif est rendu.
        as(role, reader, uri).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(3));

        assertThat(lines()).hasSize(2).allSatisfy(line -> {
            assertThat(line.reader()).isEqualTo(reader);
            assertThat(line.at()).isEqualTo(NOW);
            assertThat(line.operation()).isEqualTo("listRidePayments");
            assertThat(line.paymentIds()).containsExactly(cashA);
        });
        assertThat(output.getAll()).doesNotContain(REASON_1).doesNotContain(REASON_2);
    }

    @Test
    void aRidePaymentsListWithoutAnyReasonWritesNoLine() throws Exception {
        as("FLEET_MANAGER", UUID.randomUUID(), ridePayments(rideN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1));
        as("ADMIN", UUID.randomUUID(), ridePayments(rideA) + "?limit=2").andExpect(status().isOk());

        assertThat(lines()).isEmpty();
    }

    @ParameterizedTest(name = "listRidePayments lu par {0}, qui ne reçoit pas le motif")
    @ValueSource(strings = {"OPERATOR", "SUPPORT"})
    void aRidePaymentsListReadByARoleWithoutTheReasonWritesNoLine(String role) throws Exception {
        String body = as(role, UUID.randomUUID(), ridePayments(rideA))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain("discrepancyReason").doesNotContain(REASON_1).doesNotContain(REASON_2);
        assertThat(lines()).isEmpty();
    }

    /** Le chauffeur de la course voit son motif, pas celui de l'autre chauffeur, et ne laisse aucune ligne. */
    @Test
    void aRidePaymentsListReadByTheAuthorDriverWritesNoLine() throws Exception {
        String body = mvc.perform(get(ridePayments(rideA))
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.driverOn(T1).subject(driverA.toString()).bearer()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(body).contains(REASON_1);
        assertThat(lines()).isEmpty();
    }

    /** Le chauffeur de la course n'est pas l'auteur de l'encaissement de B : pas de motif, pas de ligne. */
    @Test
    void aDriverWhoIsNotTheAuthorReceivesNoReasonAndWritesNoLine() throws Exception {
        String body = mvc.perform(get("/api/v1/payments/" + cashB)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.driverOn(T1).subject(driverA.toString()).bearer()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain("discrepancyReason").doesNotContain(REASON_2);
        assertThat(lines()).isEmpty();
    }

    @Test
    void refusedRidePaymentsRequestsWriteNoLine() throws Exception {
        mvc.perform(get(ridePayments(rideA))).andExpect(status().isUnauthorized());
        as("FLEET_MANAGER", UUID.randomUUID(), ridePayments(rideA) + "?limit=0").andExpect(status().isBadRequest());
        as("ADMIN", UUID.randomUUID(), ridePayments(rideA) + "?cursor=pas+un+curseur+!")
                .andExpect(status().isBadRequest());
        as("ADMIN", UUID.randomUUID(), ridePayments(UUID.randomUUID())).andExpect(status().isNotFound());
        as("TABLET", UUID.randomUUID(), ridePayments(rideA)).andExpect(status().isForbidden());

        assertThat(lines()).isEmpty();
    }

    // ---------------------------------------------------------------- lastPayment de listUnpaidRides

    /**
     * La première page ne rend que {@code rideN} (dernier paiement sans motif) : aucune ligne. Chaque page suivante
     * (curseur) dont le {@code lastPayment} porte un motif écrit une ligne avec ce paiement ; une page qui en rend deux
     * écrit une seule ligne qui porte les deux.
     */
    @ParameterizedTest(name = "listUnpaidRides lu par {0}")
    @MethodSource("tracedRoles")
    void aUnpaidRidesPageWhoseLastPaymentHasAReasonWritesOneLine(String role, CapturedOutput output) throws Exception {
        UUID reader = UUID.randomUUID();

        String page1 = as(role, reader, UNPAID + "?limit=1")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].lastPayment.id").value(waveOfN.toString()))
                .andReturn().getResponse().getContentAsString();
        assertThat(lines()).isEmpty();

        String cursor = mapper.readTree(page1).get("nextCursor").asText();
        as(role, reader, UNPAID + "?limit=1&cursor=" + cursor)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].lastPayment.id").value(cashA.toString()))
                .andExpect(jsonPath("$.items[0].lastPayment.discrepancyReason").value(REASON_1));
        assertThat(lines()).hasSize(1).first().satisfies(line -> {
            assertThat(line.reader()).isEqualTo(reader);
            assertThat(line.at()).isEqualTo(NOW);
            assertThat(line.operation()).isEqualTo("listUnpaidRides");
            assertThat(line.paymentIds()).containsExactly(cashA);
        });

        // Les trois courses dans une même page : une seule ligne de plus, avec les deux paiements à motif.
        as(role, reader, UNPAID).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(3));
        assertThat(lines()).hasSize(2);
        assertThat(lines().get(1).paymentIds()).containsExactlyInAnyOrder(cashA, cashB);
        assertThat(output.getAll()).doesNotContain(REASON_1).doesNotContain(REASON_2);
    }

    @ParameterizedTest(name = "listUnpaidRides lu par {0}, qui ne reçoit pas le motif")
    @ValueSource(strings = {"OPERATOR", "SUPPORT"})
    void aUnpaidRidesPageReadByARoleWithoutTheReasonWritesNoLine(String role) throws Exception {
        String body = as(role, UUID.randomUUID(), UNPAID)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain("discrepancyReason").doesNotContain(REASON_1).doesNotContain(REASON_2);
        assertThat(lines()).isEmpty();
    }

    @Test
    void refusedUnpaidRidesRequestsWriteNoLine() throws Exception {
        mvc.perform(get(UNPAID)).andExpect(status().isUnauthorized());
        as("FLEET_MANAGER", UUID.randomUUID(), UNPAID + "?limit=0").andExpect(status().isBadRequest());
        as("ADMIN", UUID.randomUUID(), UNPAID + "?overdue=peut-etre").andExpect(status().isBadRequest());
        as("PASSENGER", UUID.randomUUID(), UNPAID).andExpect(status().isForbidden());
        mvc.perform(get(UNPAID)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.driverOn(T1).subject(driverA.toString()).bearer()))
                .andExpect(status().isForbidden());

        assertThat(lines()).isEmpty();
    }

    // ---------------------------------------------------------------- contenu limité aux identifiants

    /** La table n'a que des identifiants et l'opération ; aucune ligne ne contient le motif, un montant ni un curseur. */
    @Test
    void aLineHoldsTheIdentifiersOnly() throws Exception {
        UUID reader = UUID.randomUUID();
        as("FLEET_MANAGER", reader, ridePayments(rideA)).andExpect(status().isOk());
        as("ADMIN", reader, "/api/v1/payments/" + cashA).andExpect(status().isOk());
        as("ADMIN", reader, UNPAID).andExpect(status().isOk());

        assertThat(jdbc.queryForList(
                        "SELECT column_name FROM information_schema.columns WHERE table_schema = 'fidju'"
                                + " AND table_name = 'payment_discrepancy_read_traces'",
                        String.class))
                .containsExactlyInAnyOrder("id", "accessed_by_user_id", "accessed_at", "operation", "payment_ids");
        List<String> rows = jdbc.queryForList(
                "SELECT row_to_json(t)::text FROM fidju.payment_discrepancy_read_traces t", String.class);
        assertThat(rows).hasSize(3).allSatisfy(row -> {
            assertThat(row).contains(reader.toString()).doesNotContain(REASON_1).doesNotContain(REASON_2);
            assertThat(row).doesNotContain("Motif").doesNotContain(driverA.toString()).doesNotContain(driverB.toString());
            assertThat(row).doesNotContain(rideA.toString()).doesNotContain(rideN.toString());
            assertThat(row).doesNotContain(wave.toString()).doesNotContain(waveOfN.toString());
        });
    }

    // ---------------------------------------------------------------- échec d'écriture

    /**
     * Écriture de la trace refusée par la base (droit {@code INSERT} retiré à {@code fidju_app} le temps du test) : chacune
     * des trois routes échoue en erreur serveur, sans paiement ni motif dans la réponse, et aucune ligne n'est écrite. Une
     * réponse sans motif n'écrit rien et reste servie.
     */
    @Test
    void aTraceWriteFailureFailsTheReadWithoutAnyReason(CapturedOutput output) {
        JdbcTemplate owner = new JdbcTemplate(new DriverManagerDataSource(
                TestDatabase.container().getJdbcUrl(), TestDatabase.MIGRATION_USER, TestDatabase.MIGRATION_PASSWORD));
        owner.execute("REVOKE INSERT ON TABLE fidju.payment_discrepancy_read_traces FROM fidju_app");
        List<ResponseEntity<String>> failed;
        ResponseEntity<String> withoutReason;
        try {
            failed = List.of(
                    fetch("/api/v1/payments/" + cashA, "FLEET_MANAGER"),
                    fetch(ridePayments(rideA), "ADMIN"),
                    fetch(UNPAID, "FLEET_MANAGER"));
            withoutReason = fetch("/api/v1/payments/" + wave, "FLEET_MANAGER");
        } finally {
            owner.execute("GRANT INSERT ON TABLE fidju.payment_discrepancy_read_traces TO fidju_app");
        }

        for (ResponseEntity<String> response : failed) {
            assertThat(response.getStatusCode().is5xxServerError())
                    .as("statut %s", response.getStatusCode())
                    .isTrue();
            // Le champ « path » de l'erreur par défaut reprend l'URL demandée (identifiant du paiement de getPayment) :
            // il est retiré avant de vérifier qu'aucune donnée de paiement n'est rendue.
            String body = String.valueOf(response.getBody()).replaceAll("\"path\":\"[^\"]*\"", "");
            assertThat(body)
                    .doesNotContain(REASON_1)
                    .doesNotContain(REASON_2)
                    .doesNotContain("discrepancyReason")
                    .doesNotContain("items")
                    .doesNotContain(cashA.toString())
                    .doesNotContain(cashB.toString());
        }
        assertThat(withoutReason.getStatusCode().value()).isEqualTo(200);
        assertThat(lines()).isEmpty();
        assertThat(output.getAll()).doesNotContain(REASON_1).doesNotContain(REASON_2);

        // Droit rendu : la lecture suivante est servie et tracée.
        assertThat(fetch("/api/v1/payments/" + cashA, "FLEET_MANAGER").getStatusCode().value())
                .isEqualTo(200);
        assertThat(lines()).hasSize(1);
    }

    // ---------------------------------------------------------------- conservation de 3 mois

    /**
     * Sans propriété {@code fidju.payment.discrepancy-read-trace.retention}, le cœur démarré retient 3 mois (ADR 0063,
     * décision 18 ; ADR 0046, point 6).
     */
    @Test
    void theRetentionDefaultsToThreeMonthsInTheRunningCore() {
        assertThat(properties.retention()).isEqualTo(Period.parse("P3M"));
        assertThat(purge.cutoff(Instant.parse("2026-11-07T10:00:00Z"))).isEqualTo(Instant.parse("2026-08-07T10:00:00Z"));
    }

    /**
     * Horloge simulée : limite de conservation à {@code 2026-08-06T09:00:00Z} (3 mois avant {@code NOW}). Une ligne à la
     * milliseconde près avant la limite est supprimée ; à la limite et après, elle est gardée. La purge est jouée par
     * {@code fidju_app}, et rejouée sans effet.
     */
    @Test
    void linesAreKeptThreeMonthsAndPurgedJustAfterByTheAppRole() {
        assertThat(jdbc.queryForObject("SELECT current_user", String.class)).isEqualTo("fidju_app");
        Instant cutoff = Instant.parse("2026-08-06T09:00:00Z");
        assertThat(purge.cutoff(clock.instant())).isEqualTo(cutoff);
        UUID older = insertLine(cutoff.minus(Duration.ofDays(30)));
        UUID justBefore = insertLine(cutoff.minusMillis(1));
        UUID atTheLimit = insertLine(cutoff);
        UUID justAfter = insertLine(cutoff.plusMillis(1));
        UUID today = insertLine(NOW);

        assertThat(purge.purge()).isEqualTo(2);
        assertThat(jdbc.queryForList("SELECT id FROM fidju.payment_discrepancy_read_traces", UUID.class))
                .containsExactlyInAnyOrder(atTheLimit, justAfter, today)
                .doesNotContain(older, justBefore);
        assertThat(purge.purge()).isZero();

        // Une milliseconde plus tard, la ligne de la limite est à son tour échue.
        clock.set(NOW.plusMillis(1));
        assertThat(purge.purge()).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT id FROM fidju.payment_discrepancy_read_traces", UUID.class))
                .containsExactlyInAnyOrder(justAfter, today);
        // Les paiements lus ne sont pas touchés.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.payments", Integer.class)).isEqualTo(5);
    }

    /** {@code fidju_app} : SELECT, INSERT et DELETE (purge) ; ni UPDATE (même de colonne) ni TRUNCATE. */
    @Test
    void theAppRoleCannotRewriteALine() {
        for (String kept : new String[] {"SELECT", "INSERT", "DELETE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.payment_discrepancy_read_traces', ?)",
                            Boolean.class,
                            kept))
                    .as(kept)
                    .isTrue();
        }
        for (String revoked : new String[] {"UPDATE", "TRUNCATE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.payment_discrepancy_read_traces', ?)",
                            Boolean.class,
                            revoked))
                    .as(revoked)
                    .isFalse();
        }
        assertThat(jdbc.queryForObject(
                        "SELECT has_any_column_privilege('fidju.payment_discrepancy_read_traces', 'UPDATE')",
                        Boolean.class))
                .isFalse();
    }

    // ---------------------------------------------------------------- outils

    private record Line(UUID reader, Instant at, String operation, List<UUID> paymentIds) {}

    private List<Line> lines() {
        return jdbc.query(
                "SELECT accessed_by_user_id, accessed_at, operation, payment_ids FROM"
                        + " fidju.payment_discrepancy_read_traces ORDER BY accessed_at, id",
                (rs, row) -> {
                    Array ids = rs.getArray("payment_ids");
                    Object[] values = (Object[]) ids.getArray();
                    List<UUID> paymentIds = Stream.of(values).map(v -> (UUID) v).collect(Collectors.toList());
                    Timestamp at = rs.getTimestamp("accessed_at");
                    return new Line(
                            rs.getObject("accessed_by_user_id", UUID.class),
                            at.toInstant(),
                            rs.getString("operation"),
                            paymentIds);
                });
    }

    private UUID insertLine(Instant accessedAt) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.payment_discrepancy_read_traces (id, accessed_by_user_id, accessed_at, operation,"
                        + " payment_ids) VALUES (?, ?, ?, 'getPayment', ARRAY[?]::uuid[])",
                id,
                UUID.randomUUID(),
                accessedAt.atOffset(ZoneOffset.UTC),
                cashA);
        return id;
    }

    private static String ridePayments(UUID rideId) {
        return "/api/v1/rides/" + rideId + "/payments";
    }

    private ResultActions as(String role, UUID subject, String uri) throws Exception {
        return mvc.perform(get(uri)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).subject(subject.toString()).bearer()));
    }

    private ResponseEntity<String> fetch(String uri, String role) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(
                HttpHeaders.AUTHORIZATION,
                TestTokens.tokenFor(role).subject(UUID.randomUUID().toString()).bearer());
        return http.exchange(uri, HttpMethod.GET, new HttpEntity<>(headers), String.class);
    }

    /** Course hélée {@code TERMINEE} et non payée, écrite avec son journal : fin de course à l'heure donnée. */
    private UUID insertUnpaidRide(Instant endedAt) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, created_at, started_at) VALUES (?, 'HELEE', 'TERMINEE', 2, 2, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH',"
                        + " '2026-11-05T07:00:00Z', '2026-11-05T07:00:00Z')",
                id,
                driverA,
                V1,
                shiftA,
                fare);
        insertEvent(id, 1, null, "EN_COURSE", endedAt.minusSeconds(900));
        insertEvent(id, 2, "EN_COURSE", "TERMINEE", endedAt);
        return id;
    }

    private void insertEvent(UUID ride, long sequence, String from, String to, Instant at) {
        jdbc.update(
                "INSERT INTO fidju.ride_events (id, ride_id, sequence, from_status, to_status, actor_user_id,"
                        + " actor_role, recorded_at) VALUES (?, ?, ?, ?, ?, ?, 'DRIVER', ?)",
                UUID.randomUUID(),
                ride,
                sequence,
                from,
                to,
                driverA,
                at.atOffset(ZoneOffset.UTC));
    }

    /**
     * Paiement écrit directement, reçu à l'heure donnée ; prix annoncé et montant dû 500 XOF. Un encaissement en espèces
     * est réussi, terminé à l'heure de réception, et a un auteur chauffeur (contraintes de {@code payments}) ; un
     * paiement mobile n'a ni auteur ni motif.
     */
    private UUID insertPayment(
            UUID ride, String method, String status, Instant createdAt, long amount, UUID author, String reason) {
        UUID id = UUID.randomUUID();
        boolean succeeded = status.equals("SUCCEEDED");
        jdbc.update(
                "INSERT INTO fidju.payments (id, ride_id, shift_id, method, status, revision, amount_xof,"
                        + " announced_price_xof, amount_due_xof, discrepancy_reason, recorded_by_user_id,"
                        + " recorded_by_role, created_at, completed_at, failure_reason)"
                        + " VALUES (?, ?, ?, ?, ?, 1, ?, 500, 500, ?, ?, ?, ?, ?, ?)",
                id,
                ride,
                shiftA,
                method,
                status,
                amount,
                reason,
                author,
                author == null ? null : "DRIVER",
                createdAt.atOffset(ZoneOffset.UTC),
                succeeded ? createdAt.atOffset(ZoneOffset.UTC) : null,
                "FAILED".equals(status) ? "PROVIDER_ERROR" : null);
        return id;
    }
}
