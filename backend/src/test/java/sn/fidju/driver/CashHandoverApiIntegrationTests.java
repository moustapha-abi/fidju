package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Remise de caisse (L1-DRV-02, partie 1, ADR 0012) de bout en bout dans le cœur : création à la fermeture du service
 * ({@code closeShift}), avec les encaissements en espèces enregistrés par la vraie route {@code recordCashPayment} et lus
 * par la SPI {@link ShiftCollections} du module Paiement ; lecture ({@code getCashHandover}) et liste
 * ({@code listCashHandovers}) par rôle, avec les contrôles réels de la sécurité (tablette appelante comprise) et la vraie
 * base PostgreSQL (Testcontainers).
 *
 * <p>Chaque test part de tables de courses, de paiements et de remises vides, avec trois véhicules actifs et leurs
 * tablettes, et un service ouvert par chauffeur (A sur V1, B sur V2) ; il laisse ces tables vides, pour que les autres
 * classes de tests puissent vider la table des services.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0, numéro de test
 * ({@code +22170000000x}), nom et motifs inventés qui ne désignent personne.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class CashHandoverApiIntegrationTests {

    private static final String HANDOVERS = "/api/v1/cash-handovers";
    private static final String SHIFTS = "/api/v1/driver/shifts";
    private static final String CASH = "/api/v1/payments/cash";
    private static final String KEY = "Idempotency-Key";
    private static final String UUID_V7 = "[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[0-9a-f]{4}-[0-9a-f]{12}";
    private static final String UTC_INSTANT = "\\d{4}-\\d{2}-\\d{2}T[0-9:.]+Z";

    /** Attente maximale de la fin d'une livraison asynchrone des événements de course. */
    private static final Duration DELIVERY_WAIT = Duration.ofSeconds(20);

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000007e1");
    private static final UUID V2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000007e2");
    private static final UUID V3 = UUID.fromString("0190d0a0-0000-7000-8000-0000000007e3");

    /** Tablettes des véhicules V1, V2 et V3 (ADR 0040). */
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000007f1");
    private static final UUID T2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000007f2");
    private static final UUID T3 = UUID.fromString("0190d0a0-0000-7000-8000-0000000007f3");

    private static final String REASON = "Motif fictif d'ecart de remise 4K";
    private static final String PHONE = "+221700000009";

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");
    private static final Set<String> READ_ROLES = Set.of("DRIVER", "FLEET_MANAGER", "ADMIN");

    /** Rôles absents des {@code x-roles} de toutes les routes sous {@code /api/v1/cash-handovers}. */
    private static final List<String> REFUSED_ROLES = List.of("PASSENGER", "OPERATOR", "SUPPORT", "TABLET");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    private UUID driverA;
    private UUID driverB;
    private UUID shiftA;
    private UUID shiftB;

    @BeforeEach
    void twoDriversOnShift() {
        emptyTables();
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
        insertVehicle(V1, "ZG-801");
        insertVehicle(V2, "ZG-802");
        insertVehicle(V3, "ZG-803");
        TestTablets.insert(jdbc, T1, V1);
        TestTablets.insert(jdbc, T2, V2);
        TestTablets.insert(jdbc, T3, V3);
        TestTablets.ensureRoleTablet(jdbc);
        driverA = UUID.randomUUID();
        driverB = UUID.randomUUID();
        shiftA = insertOpenShift(driverA, V1);
        shiftB = insertOpenShift(driverB, V2);
    }

    @AfterEach
    void leaveNoRidePaymentNorHandover() {
        // Les écouteurs des événements de course tournent dans un autre fil : leurs livraisons sont terminées avant de
        // vider les tables.
        await().atMost(DELIVERY_WAIT).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.event_publication p WHERE EXISTS (SELECT 1 FROM fidju.rides r"
                                + " WHERE p.serialized_event LIKE '%' || r.id::text || '%')",
                        Integer.class))
                .isZero());
        emptyTables();
    }

    private void emptyTables() {
        jdbc.update("DELETE FROM fidju.payment_idempotent_requests");
        jdbc.update("DELETE FROM fidju.payments");
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        jdbc.update("DELETE FROM fidju.ride_idempotent_requests");
        // Les remises référencent les services (cash_handovers_shift_fk) : supprimées avant eux.
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
    }

    // ---------------------------------------------------------------- création à la fermeture du service

    /**
     * Montant attendu = somme des montants dus des courses du service payées en espèces ; montant déclaré = somme des
     * montants encaissés. N'y entrent ni la course terminée non payée, ni la course payée par paiement mobile, ni la
     * course payée en espèces sur le service d'un autre chauffeur. Le journal de création donne l'identifiant de la
     * remise et le nombre de courses, jamais un montant.
     */
    @Test
    void closingTheShiftCreatesThePendingHandoverWithTheCashOfTheShift(CapturedOutput output) throws Exception {
        // Prix annoncé 500, réduction 100 : 400 dus, 400 encaissés.
        UUID discounted = insertRide("OPERATEUR", "TERMINEE", driverA, V1, shiftA, 100);
        pay(driverA, T1, cashBody(discounted, 400, null)).andExpect(status().isCreated());
        // 500 dus, 450 encaissés avec un motif d'écart.
        UUID shortPaid = insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0);
        pay(driverA, T1, cashBody(shortPaid, 450, REASON)).andExpect(status().isCreated());
        // Course terminée et non payée : elle reste dans « Courses non payées ».
        UUID unpaid = insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0);
        // Course payée par paiement mobile (paiement Wave réussi écrit directement : L1-PAY-02 n'existe pas encore).
        UUID mobile = insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0);
        insertSucceededWavePayment(mobile, shiftA);
        // Course payée en espèces sur le service de l'autre chauffeur.
        UUID other = insertRide("HELEE", "TERMINEE", driverB, V2, shiftB, 0);
        pay(driverB, T2, cashBody(other, 500, null)).andExpect(status().isCreated());

        String summary = close(driverA, T1, shiftA, UUID.randomUUID())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shift.id").value(shiftA.toString()))
                .andExpect(jsonPath("$.shift.status").value("CLOSED"))
                .andExpect(jsonPath("$.cashHandoverId").value(matchesPattern(UUID_V7)))
                // Espèces à remettre : comme le montant attendu de la remise.
                .andExpect(jsonPath("$.cashCollectedXof").value(900))
                .andReturn().getResponse().getContentAsString();
        String handoverId = JsonPath.read(summary, "$.cashHandoverId");

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT * FROM fidju.cash_handovers WHERE shift_id = ?", shiftA);
        assertThat(row.get("id").toString()).isEqualTo(handoverId);
        assertThat(row.get("driver_id")).isEqualTo(driverA);
        assertThat(row.get("status")).isEqualTo("PENDING_VALIDATION");
        assertThat(row.get("cash_ride_count")).isEqualTo(2);
        assertThat(row.get("expected_amount_xof")).isEqualTo(900L);
        assertThat(row.get("declared_amount_xof")).isEqualTo(850L);
        assertThat(row.get("received_amount_xof")).isNull();
        assertThat(row.get("discrepancy_xof")).isNull();
        assertThat(row.get("comment")).isNull();
        assertThat(row.get("validated_by_user_id")).isNull();
        assertThat(row.get("validated_at")).isNull();
        // Créée à l'heure de réception de la fermeture.
        assertThat(jdbc.queryForObject(
                        "SELECT h.created_at = s.ended_at FROM fidju.cash_handovers h"
                                + " JOIN fidju.shifts s ON s.id = h.shift_id WHERE h.shift_id = ?",
                        Boolean.class,
                        shiftA))
                .isTrue();
        // Aucune remise pour le service encore ouvert de l'autre chauffeur ; la course non payée n'a pas bougé.
        assertThat(handoverCount(shiftB)).isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM fidju.rides WHERE id = ?", String.class, unpaid))
                .isEqualTo("TERMINEE");

        // Lue par le gestionnaire : schéma CashHandover.
        asRole("FLEET_MANAGER", get(HANDOVERS + "/" + handoverId))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.id").value(handoverId))
                .andExpect(jsonPath("$.shiftId").value(shiftA.toString()))
                .andExpect(jsonPath("$.driverId").value(driverA.toString()))
                .andExpect(jsonPath("$.status").value("PENDING_VALIDATION"))
                .andExpect(jsonPath("$.cashRideCount").value(2))
                .andExpect(jsonPath("$.expectedAmountXof").value(900))
                .andExpect(jsonPath("$.declaredAmountXof").value(850))
                .andExpect(jsonPath("$.receivedAmountXof").value(nullValue()))
                .andExpect(jsonPath("$.discrepancyXof").value(nullValue()))
                .andExpect(jsonPath("$.comment").value(nullValue()))
                .andExpect(jsonPath("$.validatedBy").value(nullValue()))
                .andExpect(jsonPath("$.validatedAt").value(nullValue()))
                .andExpect(jsonPath("$.createdAt").value(matchesPattern(UTC_INSTANT)))
                // Ni le motif d'écart du chauffeur, ni aucun texte libre de l'encaissement.
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString(REASON))));

        // Journal de création : identifiant de la remise et nombre de courses payées en espèces, sans aucun montant.
        List<String> creationLines = output.getAll().lines()
                .filter(line -> line.contains("Remise de caisse " + handoverId + " créée"))
                .toList();
        assertThat(creationLines).hasSize(1);
        // Message seul, sans l'en-tête du journal (heure à la milliseconde, processus, fil), qui pourrait contenir 900.
        String creationLine = creationLines.get(0).substring(creationLines.get(0).indexOf("Remise de caisse "));
        assertThat(creationLine).contains(handoverId).contains(": 2 course(s) payée(s) en espèces");
        // Les identifiants (aléatoires) sont retirés avant de chercher les montants, qu'ils pourraient contenir.
        assertThat(creationLine.replace(handoverId, "").replace(shiftA.toString(), "").replace(driverA.toString(), ""))
                .doesNotContain("900")
                .doesNotContain("850")
                .doesNotContain("XOF");
    }

    /** Même sans course payée en espèces, le service fermé a sa remise, à montant attendu nul (ADR 0012). */
    @Test
    void aShiftWithoutCashRideGetsAHandoverWithAZeroExpectedAmount() throws Exception {
        insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0);

        String summary = close(driverA, T1, shiftA, UUID.randomUUID())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cashHandoverId").value(matchesPattern(UUID_V7)))
                .andExpect(jsonPath("$.cashCollectedXof").value(0))
                .andReturn().getResponse().getContentAsString();
        String handoverId = JsonPath.read(summary, "$.cashHandoverId");

        assertThat(handoverCount(shiftA)).isEqualTo(1);
        asDriver(driverA, T1, get(HANDOVERS + "/" + handoverId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING_VALIDATION"))
                .andExpect(jsonPath("$.cashRideCount").value(0))
                .andExpect(jsonPath("$.expectedAmountXof").value(0))
                .andExpect(jsonPath("$.declaredAmountXof").value(0));
    }

    /**
     * Rejeu de la fermeture avec la même clé : même récapitulatif, même remise. Nouvelle fermeture avec une autre clé :
     * refusée ({@code NO_OPEN_SHIFT}). Une seule remise pour le service.
     */
    @Test
    void replayingTheClosingKeepsASingleHandover() throws Exception {
        UUID key = UUID.randomUUID();
        String first = close(driverA, T1, shiftA, key)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String replayed = close(driverA, T1, shiftA, key)
                .andExpect(status().isOk())
                .andExpect(header().string(ShiftIdempotency.REPLAYED_HEADER, "true"))
                .andReturn().getResponse().getContentAsString();
        assertThat(replayed).isEqualTo(first);
        assertThat((String) JsonPath.read(replayed, "$.cashHandoverId"))
                .isEqualTo(JsonPath.read(first, "$.cashHandoverId"));

        expectProblem(close(driverA, T1, shiftA, UUID.randomUUID()), 409, "NO_OPEN_SHIFT");

        assertThat(handoverCount(shiftA)).isEqualTo(1);
    }

    /** Un refus de fermeture (kilométrage invalide) ne crée aucune remise. */
    @Test
    void aRefusedClosingCreatesNoHandover() throws Exception {
        expectProblem(
                asDriver(driverA, T1, post(SHIFTS + "/" + shiftA + "/close").header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"endOdometerKm\":999}")),
                422,
                "ODOMETER_INVALID");

        assertThat(handoverCount(shiftA)).isZero();
    }

    // ---------------------------------------------------------------- rôles (x-roles du contrat)

    static Stream<String> readPaths() {
        return Stream.of(HANDOVERS, HANDOVERS + "/" + UUID.randomUUID());
    }

    static Stream<Arguments> readPathsAndRoles() {
        return readPaths().flatMap(path -> ALL_ROLES.stream().sorted().map(role -> Arguments.of(path, role)));
    }

    @ParameterizedTest(name = "{0} sans jeton")
    @MethodSource("readPaths")
    void everyRouteRequiresAToken(String path) throws Exception {
        mvc.perform(get(path))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    /** listCashHandovers et getCashHandover : DRIVER, FLEET_MANAGER et ADMIN ; les autres rôles, TABLET compris : 403. */
    @ParameterizedTest(name = "{0} en {1}")
    @MethodSource("readPathsAndRoles")
    void everyRouteAcceptsExactlyTheRolesOfTheContract(String path, String role) throws Exception {
        var response = mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).bearer()))
                .andReturn()
                .getResponse();

        if (READ_ROLES.contains(role)) {
            // Liste : 200 ; remise inconnue : 404.
            assertThat(response.getStatus()).as("%s en %s", path, role).isIn(200, 404);
        } else {
            assertThat(response.getStatus()).as("%s en %s", path, role).isEqualTo(403);
            assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("FORBIDDEN");
        }
    }

    /**
     * Rôle refusé et requête invalide : paramètre de liste ({@code parameter} et {@code value}) ou identifiant de chemin
     * qui n'est pas un UUID ({@code parameter} nul).
     */
    static Stream<Arguments> refusedRolesAndInvalidRequests() {
        List<Arguments> requests = List.of(
                Arguments.of(HANDOVERS, "status", "REFUSED"),
                Arguments.of(HANDOVERS, "driverId", "pas-un-uuid"),
                Arguments.of(HANDOVERS, "limit", "dix"),
                Arguments.of(HANDOVERS, "cursor", "pas un curseur !"),
                Arguments.of(HANDOVERS + "/pas-un-uuid", null, null));
        return REFUSED_ROLES.stream().flatMap(role -> requests.stream().map(request -> Arguments.of(
                role, request.get()[0], request.get()[1], request.get()[2])));
    }

    /**
     * Refus au filtre, avant toute lecture des paramètres (même principe que C57) : un rôle hors des {@code x-roles}
     * reçoit {@code 403 FORBIDDEN}, jamais le {@code 400} d'un paramètre invalide ni le {@code 404} d'un identifiant
     * illisible.
     */
    @ParameterizedTest(name = "{0} : {1} {2}={3}")
    @MethodSource("refusedRolesAndInvalidRequests")
    void refusedRolesAreStoppedBeforeTheParametersAreRead(String role, String path, String parameter, String value)
            throws Exception {
        MockHttpServletRequestBuilder request = get(path);
        if (parameter != null) {
            request.param(parameter, value);
        }
        expectProblem(
                mvc.perform(request.header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).bearer())),
                403,
                "FORBIDDEN");
    }

    // ---------------------------------------------------------------- périmètre du chauffeur

    /**
     * Le chauffeur ne lit que ses propres remises (ADR 0012), et seulement depuis la tablette du véhicule de leur service
     * (règle « Tablette appelante ») : sinon {@code 404}, comme une remise inconnue, et une page sans elles.
     */
    @Test
    void aDriverReadsOnlyHisOwnHandoversFromTheTabletOfTheirVehicle() throws Exception {
        String own = closeAndGetHandover(driverA, T1, shiftA);
        String others = closeAndGetHandover(driverB, T2, shiftB);

        asDriver(driverA, T1, get(HANDOVERS + "/" + own))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.driverId").value(driverA.toString()));
        expectProblem(asDriver(driverA, T1, get(HANDOVERS + "/" + others)), 404, "RESOURCE_NOT_FOUND");
        asDriver(driverA, T1, get(HANDOVERS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id").value(contains(own)))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
        // Filtre sur un autre chauffeur : page vide, sans erreur.
        asDriver(driverA, T1, get(HANDOVERS).param("driverId", driverB.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(0)));
        asDriver(driverA, T1, get(HANDOVERS).param("driverId", driverA.toString()))
                .andExpect(jsonPath("$.items[*].id").value(contains(own)));

        // Le même chauffeur depuis la tablette d'un autre véhicule (V3) : sa remise de V1 n'est pas visible.
        expectProblem(asDriver(driverA, T3, get(HANDOVERS + "/" + own)), 404, "RESOURCE_NOT_FOUND");
        asDriver(driverA, T3, get(HANDOVERS)).andExpect(jsonPath("$.items", hasSize(0)));

        // Depuis une tablette libre : aucune remise.
        UUID free = TestTablets.insertFree(jdbc);
        expectProblem(asDriver(driverA, free, get(HANDOVERS + "/" + own)), 404, "RESOURCE_NOT_FOUND");
        asDriver(driverA, free, get(HANDOVERS)).andExpect(jsonPath("$.items", hasSize(0)));

        // Le gestionnaire et l'administrateur lisent toutes les remises.
        asRole("FLEET_MANAGER", get(HANDOVERS + "/" + others)).andExpect(status().isOk());
        asRole("ADMIN", get(HANDOVERS + "/" + own)).andExpect(status().isOk());
        asRole("ADMIN", get(HANDOVERS)).andExpect(jsonPath("$.items", hasSize(2)));
    }

    @Test
    void anUnknownOrMalformedIdentifierIsNotFound() throws Exception {
        expectProblem(asRole("FLEET_MANAGER", get(HANDOVERS + "/" + UUID.randomUUID())), 404, "RESOURCE_NOT_FOUND");
        expectProblem(asRole("FLEET_MANAGER", get(HANDOVERS + "/pas-un-uuid")), 404, "RESOURCE_NOT_FOUND");
    }

    // ---------------------------------------------------------------- liste : tri, filtres, pagination

    @Test
    void theListIsNewestFirstFilteredByStatusAndDriverAndPaginated() throws Exception {
        String h1 = insertClosedShiftWithHandover(driverA, V1, "2026-10-28T18:00:00Z", false);
        String h2 = insertClosedShiftWithHandover(driverB, V2, "2026-10-29T18:00:00Z", true);
        String h3 = insertClosedShiftWithHandover(driverA, V1, "2026-10-30T18:00:00Z", false);
        String h4 = insertClosedShiftWithHandover(driverB, V2, "2026-10-31T18:00:00Z", false);

        String firstPage = asRole("FLEET_MANAGER", get(HANDOVERS).param("limit", "3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id").value(contains(h4, h3, h2)))
                .andExpect(jsonPath("$.nextCursor").value(notNullValue()))
                .andReturn().getResponse().getContentAsString();
        asRole("ADMIN", get(HANDOVERS).param("limit", "3")
                        .param("cursor", (String) JsonPath.read(firstPage, "$.nextCursor")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id").value(contains(h1)))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));

        asRole("FLEET_MANAGER", get(HANDOVERS).param("status", "PENDING_VALIDATION"))
                .andExpect(jsonPath("$.items[*].id").value(contains(h4, h3, h1)));
        asRole("FLEET_MANAGER", get(HANDOVERS).param("status", "VALIDATED"))
                .andExpect(jsonPath("$.items[*].id").value(contains(h2)))
                .andExpect(jsonPath("$.items[0].receivedAmountXof").value(450))
                .andExpect(jsonPath("$.items[0].discrepancyXof").value(-50))
                .andExpect(jsonPath("$.items[0].validatedBy.role").value("FLEET_MANAGER"))
                .andExpect(jsonPath("$.items[0].validatedAt").value(matchesPattern(UTC_INSTANT)));
        asRole("FLEET_MANAGER", get(HANDOVERS).param("driverId", driverA.toString()))
                .andExpect(jsonPath("$.items[*].id").value(contains(h3, h1)));
        asRole("FLEET_MANAGER", get(HANDOVERS).param("driverId", driverB.toString()).param("status", "VALIDATED"))
                .andExpect(jsonPath("$.items[*].id").value(contains(h2)));
        asRole("FLEET_MANAGER", get(HANDOVERS).param("driverId", UUID.randomUUID().toString()))
                .andExpect(jsonPath("$.items", hasSize(0)))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));

        // Le chauffeur, depuis la tablette de V1 : ses remises de V1 seulement, paginées de même.
        String driverPage = asDriver(driverA, T1, get(HANDOVERS).param("limit", "1"))
                .andExpect(jsonPath("$.items[*].id").value(contains(h3)))
                .andExpect(jsonPath("$.nextCursor").value(notNullValue()))
                .andReturn().getResponse().getContentAsString();
        asDriver(driverA, T1, get(HANDOVERS).param("limit", "1")
                        .param("cursor", (String) JsonPath.read(driverPage, "$.nextCursor")))
                .andExpect(jsonPath("$.items[*].id").value(contains(h1)))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "limit|0", "limit|101", "limit|dix", "cursor|pas un curseur !", "status|REFUSED", "driverId|pas-un-uuid"
    })
    void invalidListParametersAreRefused(String parameter, String value) throws Exception {
        expectProblem(asRole("FLEET_MANAGER", get(HANDOVERS).param(parameter, value)), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value(parameter));
    }

    /** Un curseur de la liste des services n'est pas un curseur de la liste des remises. */
    @Test
    void aCursorOfAnotherListIsRefused() throws Exception {
        String shiftCursor = ShiftCursor.of(Instant.parse("2026-10-30T07:00:00Z"), UUID.randomUUID());
        expectProblem(asRole("FLEET_MANAGER", get(HANDOVERS).param("cursor", shiftCursor)), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("cursor"));
    }

    // ---------------------------------------------------------------- outils

    private ResultActions asDriver(UUID driver, UUID tablet, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(
                HttpHeaders.AUTHORIZATION, TestTokens.driverOn(tablet).subject(driver.toString()).bearer()));
    }

    private ResultActions asRole(String role, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(
                HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).subject(UUID.randomUUID().toString()).bearer()));
    }

    /** Fermeture par le chauffeur depuis la tablette donnée, à 1010 km (service ouvert à 1000 km). */
    private ResultActions close(UUID driver, UUID tablet, UUID shift, UUID key) throws Exception {
        return asDriver(driver, tablet, post(SHIFTS + "/" + shift + "/close").header(KEY, key.toString())
                .contentType(MediaType.APPLICATION_JSON).content("{\"endOdometerKm\":1010}"));
    }

    private String closeAndGetHandover(UUID driver, UUID tablet, UUID shift) throws Exception {
        String summary = close(driver, tablet, shift, UUID.randomUUID())
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(summary, "$.cashHandoverId");
    }

    /** Encaissement en espèces par le chauffeur, connecté sur la tablette donnée (route réelle du module Paiement). */
    private ResultActions pay(UUID driver, UUID tablet, String body) throws Exception {
        return asDriver(driver, tablet, post(CASH).header(KEY, UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static String cashBody(UUID ride, long amount, String reason) {
        return "{\"rideId\":\"" + ride + "\",\"amountXof\":" + amount
                + (reason == null ? "" : ",\"discrepancyReason\":\"" + reason + "\"") + "}";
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

    private int handoverCount(UUID shift) {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.cash_handovers WHERE shift_id = ?", Integer.class, shift);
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
                        + " VALUES (?, ?, ?, 'OPEN', '2026-11-05T06:00:00Z', 1000)",
                id,
                driver,
                vehicle);
        return id;
    }

    /**
     * Service fermé à {@code endedAt} et sa remise, créée à la même heure, écrits directement pour fixer l'ordre de la
     * liste. Remise validée : 500 attendus, 450 remis, écart de -50 avec un commentaire fictif ; sinon à valider, 500
     * attendus.
     */
    private String insertClosedShiftWithHandover(UUID driver, UUID vehicle, String endedAt, boolean validated) {
        UUID shift = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km, ended_at,"
                        + " end_odometer_km, closed_by_role) VALUES (?, ?, ?, 'CLOSED', ?::timestamptz - interval '10 hours', 900,"
                        + " ?::timestamptz, 1000, 'DRIVER')",
                shift,
                driver,
                vehicle,
                endedAt,
                endedAt);
        UUID handover = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.cash_handovers (id, shift_id, driver_id, status, cash_ride_count,"
                        + " expected_amount_xof, declared_amount_xof, received_amount_xof, discrepancy_xof, comment,"
                        + " validated_by_user_id, validated_by_role, validated_at, created_at)"
                        + " VALUES (?, ?, ?, ?, 1, 500, 500, ?, ?, ?, ?, ?, ?::timestamptz + interval '1 hour',"
                        + " ?::timestamptz)",
                handover,
                shift,
                driver,
                validated ? "VALIDATED" : "PENDING_VALIDATION",
                validated ? 450L : null,
                validated ? -50L : null,
                validated ? "Commentaire fictif de test" : null,
                validated ? UUID.randomUUID() : null,
                validated ? "FLEET_MANAGER" : null,
                validated ? endedAt : null,
                endedAt);
        return handover.toString();
    }

    /** Paiement Wave réussi de 500 XOF écrit directement sur le service donné. */
    private void insertSucceededWavePayment(UUID ride, UUID shift) {
        jdbc.update(
                "INSERT INTO fidju.payments (id, ride_id, shift_id, method, status, revision, amount_xof,"
                        + " announced_price_xof, amount_due_xof, created_at, completed_at)"
                        + " VALUES (?, ?, ?, 'WAVE', 'SUCCEEDED', 1, 500, 500, 500, now(), now())",
                UUID.randomUUID(),
                ride,
                shift);
    }

    /**
     * Course écrite directement, version et révision à 1 ; prix annoncé 500 XOF, réduction donnée, montant dû en
     * conséquence. Une course saisie par l'opérateur a un client fictif et une estimation.
     */
    private UUID insertRide(String origin, String status, UUID driver, UUID vehicle, UUID shift, long discount) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        boolean operator = origin.equals("OPERATEUR");
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, customer_phone, customer_name, customer_language, price_estimate_id,"
                        + " created_at, started_at) VALUES (?, ?, ?, 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, ?, ?, 'CASH', ?, ?, ?, ?,"
                        + " now(), now())",
                id,
                origin,
                status,
                driver,
                vehicle,
                shift,
                fare,
                discount,
                500 - discount,
                operator ? PHONE : null,
                operator ? "Client Fictif Remise" : null,
                operator ? "fr" : null,
                operator ? UUID.randomUUID() : null);
        return id;
    }
}
