package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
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
 * Encaissements en espèces d'une remise de caisse ({@code listCashHandoverPayments}) et véhicule de la remise
 * ({@code CashHandover.vehicle}, contrat 3.4.0) : L1-DRV-02, partie 4a, critère 3 (écran de validation du
 * gestionnaire). De bout en bout dans le cœur, avec les encaissements faits par la vraie route {@code recordCashPayment},
 * la vraie fermeture et la vraie validation, les contrôles réels de la sécurité et la vraie base PostgreSQL
 * (Testcontainers).
 *
 * <p>Chaque test part de tables de courses, de paiements et de remises vides, avec trois véhicules actifs et leurs
 * tablettes, et un service ouvert par chauffeur (A sur V1, B sur V2) ; il laisse ces tables vides.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0, immatriculations et motifs
 * inventés qui ne désignent personne.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class CashHandoverPaymentsApiIntegrationTests {

    private static final String HANDOVERS = "/api/v1/cash-handovers";
    private static final String SHIFTS = "/api/v1/driver/shifts";
    private static final String CASH = "/api/v1/payments/cash";
    private static final String KEY = "Idempotency-Key";
    private static final String UTC_INSTANT = "\\d{4}-\\d{2}-\\d{2}T[0-9:.]+Z";

    /** Attente maximale de la fin d'une livraison asynchrone des événements de course. */
    private static final Duration DELIVERY_WAIT = Duration.ofSeconds(20);

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000008e1");
    private static final UUID V2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000008e2");
    private static final UUID V3 = UUID.fromString("0190d0a0-0000-7000-8000-0000000008e3");

    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000008f1");
    private static final UUID T2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000008f2");
    private static final UUID T3 = UUID.fromString("0190d0a0-0000-7000-8000-0000000008f3");

    private static final String REASON = "Motif fictif d'ecart 5R";

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");

    /** {@code x-roles} de {@code listCashHandoverPayments}. */
    private static final Set<String> PAYMENTS_ROLES = Set.of("FLEET_MANAGER", "ADMIN");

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
        jdbc.update("DELETE FROM fidju.planned_shift_changes");
        jdbc.update("DELETE FROM fidju.planned_shifts");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
        insertVehicle(V1, "ZG-901", "T01");
        insertVehicle(V2, "ZG-902", null);
        insertVehicle(V3, "ZG-903", "T03");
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
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
    }

    // ---------------------------------------------------------------- contenu et cohérence avec la remise

    /**
     * Un élément par course du service payée en espèces, avec montant dû, montant déclaré, écart et motif ; ni la course
     * non payée, ni le paiement mobile, ni l'encaissement d'un autre service. Nombre et sommes égaux à ceux de la remise ;
     * aucune donnée du passager ; motif jamais journalisé (trace d'accès :
     * {@link CashHandoverAccessTraceIntegrationTests}).
     */
    @Test
    void theListGivesEachCashPaymentOfTheShiftConsistentWithTheHandover(CapturedOutput output) throws Exception {
        // Prix annoncé 500, réduction 100 : 400 dus, 400 encaissés, sans motif.
        UUID discounted = insertRide("TERMINEE", driverA, V1, shiftA, 100);
        String first = payAndGetId(driverA, T1, cashBody(discounted, 400, null));
        // 500 dus, 450 encaissés avec un motif d'écart.
        UUID shortPaid = insertRide("TERMINEE", driverA, V1, shiftA, 0);
        String second = payAndGetId(driverA, T1, cashBody(shortPaid, 450, REASON));
        // 500 dus, 600 encaissés (trop-perçu) avec un motif.
        UUID overPaid = insertRide("TERMINEE", driverA, V1, shiftA, 0);
        String third = payAndGetId(driverA, T1, cashBody(overPaid, 600, REASON + " bis"));
        // Exclus : course non payée, paiement mobile réussi, encaissement sur le service de l'autre chauffeur.
        insertRide("TERMINEE", driverA, V1, shiftA, 0);
        UUID mobile = insertRide("TERMINEE", driverA, V1, shiftA, 0);
        insertSucceededWavePayment(mobile, shiftA);
        UUID other = insertRide("TERMINEE", driverB, V2, shiftB, 0);
        pay(driverB, T2, cashBody(other, 500, null)).andExpect(status().isCreated());
        String handoverId = closeAndGetHandover(driverA, T1, shiftA);

        String body = asRole("FLEET_MANAGER", get(paymentsOf(handoverId)))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.items", hasSize(3)))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()))
                .andExpect(jsonPath(item(first, "rideId")).value(contains(discounted.toString())))
                .andExpect(jsonPath(item(first, "collectedAt")).value(contains(matchesPattern(UTC_INSTANT))))
                .andExpect(jsonPath(item(first, "amountDueXof")).value(contains(400)))
                .andExpect(jsonPath(item(first, "amountXof")).value(contains(400)))
                .andExpect(jsonPath(item(first, "discrepancyXof")).value(contains(0)))
                .andExpect(jsonPath(item(first, "discrepancyReason")).value(contains(nullValue())))
                .andExpect(jsonPath(item(second, "rideId")).value(contains(shortPaid.toString())))
                .andExpect(jsonPath(item(second, "amountDueXof")).value(contains(500)))
                .andExpect(jsonPath(item(second, "amountXof")).value(contains(450)))
                .andExpect(jsonPath(item(second, "discrepancyXof")).value(contains(-50)))
                .andExpect(jsonPath(item(second, "discrepancyReason")).value(contains(REASON)))
                .andExpect(jsonPath(item(third, "rideId")).value(contains(overPaid.toString())))
                .andExpect(jsonPath(item(third, "amountDueXof")).value(contains(500)))
                .andExpect(jsonPath(item(third, "amountXof")).value(contains(600)))
                .andExpect(jsonPath(item(third, "discrepancyXof")).value(contains(100)))
                .andExpect(jsonPath(item(third, "discrepancyReason")).value(contains(REASON + " bis")))
                .andReturn().getResponse().getContentAsString();

        // Heure d'encaissement croissante, puis identifiant : l'ordre de la base (deux encaissements peuvent tomber à la
        // même milliseconde).
        List<String> expectedOrder = jdbc.queryForList(
                "SELECT id::text FROM fidju.payments WHERE shift_id = ? AND method = 'CASH' AND status = 'SUCCEEDED'"
                        + " ORDER BY completed_at, id",
                String.class,
                shiftA);
        assertThat(expectedOrder).containsExactlyInAnyOrder(first, second, third);
        assertThat(JsonPath.<List<String>>read(body, "$.items[*].paymentId")).containsExactlyElementsOf(expectedOrder);

        // Champs du schéma CashHandoverPayment seulement : aucune donnée du passager.
        List<String> keys = List.copyOf(JsonPath.<java.util.Map<String, Object>>read(body, "$.items[0]").keySet());
        assertThat(keys).containsExactlyInAnyOrder("paymentId", "rideId", "collectedAt", "amountDueXof", "amountXof",
                "discrepancyXof", "discrepancyReason");
        // collectedAt = Payment.completedAt.
        Instant completedAt = jdbc.queryForObject(
                "SELECT completed_at FROM fidju.payments WHERE id = ?::uuid", java.sql.Timestamp.class, second)
                .toInstant();
        List<String> collectedAt = JsonPath.read(body, item(second, "collectedAt"));
        assertThat(Instant.parse(collectedAt.get(0))).isEqualTo(completedAt);

        // Cohérence avec la remise : nombre, somme des montants dus et somme des montants déclarés.
        asRole("ADMIN", get(HANDOVERS + "/" + handoverId))
                .andExpect(jsonPath("$.cashRideCount").value(3))
                .andExpect(jsonPath("$.expectedAmountXof").value(400 + 500 + 500))
                .andExpect(jsonPath("$.declaredAmountXof").value(400 + 450 + 600));
        // L'administrateur voit la même liste.
        asRole("ADMIN", get(paymentsOf(handoverId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].paymentId").value(contains(expectedOrder.toArray(String[]::new))));

        // Motif jamais dans les journaux applicatifs.
        assertThat(output.getAll()).doesNotContain(REASON);
    }

    /** Remise sans course payée en espèces : liste vide. */
    @Test
    void aHandoverWithoutCashHasAnEmptyList() throws Exception {
        String handoverId = closeAndGetHandover(driverA, T1, shiftA);

        asRole("FLEET_MANAGER", get(paymentsOf(handoverId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(0)))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
    }

    /**
     * Encaissement après la fermeture : il entre dans la liste comme dans le montant attendu recalculé. Une fois la remise
     * validée, la liste ne change plus (encaissement tardif refusé).
     */
    @Test
    void aLatePaymentJoinsTheListUntilTheHandoverIsValidated() throws Exception {
        UUID early = insertRide("TERMINEE", driverA, V1, shiftA, 0);
        String earlyPayment = payAndGetId(driverA, T1, cashBody(early, 500, null));
        UUID late = insertRide("TERMINEE", driverA, V1, shiftA, 0);
        UUID tooLate = insertRide("TERMINEE", driverA, V1, shiftA, 0);
        String handoverId = closeAndGetHandover(driverA, T1, shiftA);

        String latePayment = payAndGetId(driverA, T1, cashBody(late, 450, REASON));
        asRole("FLEET_MANAGER", get(paymentsOf(handoverId)))
                .andExpect(jsonPath("$.items[*].paymentId").value(contains(earlyPayment, latePayment)));
        asRole("FLEET_MANAGER", get(HANDOVERS + "/" + handoverId))
                .andExpect(jsonPath("$.cashRideCount").value(2))
                .andExpect(jsonPath("$.expectedAmountXof").value(1000))
                .andExpect(jsonPath("$.declaredAmountXof").value(950));

        asRole("FLEET_MANAGER", post(HANDOVERS + "/" + handoverId + "/validate")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"receivedAmountXof\":1000}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.vehicle.id").value(V1.toString()))
                .andExpect(jsonPath("$.vehicle.plateNumber").value("ZG-901"))
                .andExpect(jsonPath("$.vehicle.fleetNumber").value("T01"));
        pay(driverA, T1, cashBody(tooLate, 500, null)).andExpect(status().isConflict());

        asRole("ADMIN", get(paymentsOf(handoverId)))
                .andExpect(jsonPath("$.items[*].paymentId").value(contains(earlyPayment, latePayment)));
    }

    // ---------------------------------------------------------------- pagination

    /**
     * Tri par heure d'encaissement croissante, puis par identifiant de paiement ; pagination par clé, deux encaissements à
     * la même heure compris.
     */
    @Test
    void theListIsSortedByCollectionTimeThenIdentifierAndPaginated() throws Exception {
        String handoverId = closeAndGetHandover(driverA, T1, shiftA);
        // Encaissements écrits directement pour fixer leur heure : deux à la même heure, départagés par l'identifiant.
        UUID p3 = insertCashPayment(insertRide("TERMINEE", driverA, V1, shiftA, 0), shiftA,
                UUID.fromString("0190d0a0-0000-7000-8000-00000000c003"), "2026-11-05T09:00:00Z", 500, null);
        UUID p1 = insertCashPayment(insertRide("TERMINEE", driverA, V1, shiftA, 0), shiftA,
                UUID.fromString("0190d0a0-0000-7000-8000-00000000c001"), "2026-11-05T08:00:00Z", 500, null);
        UUID p2b = insertCashPayment(insertRide("TERMINEE", driverA, V1, shiftA, 0), shiftA,
                UUID.fromString("0190d0a0-0000-7000-8000-00000000c00b"), "2026-11-05T08:30:00Z", 450, REASON);
        UUID p2a = insertCashPayment(insertRide("TERMINEE", driverA, V1, shiftA, 0), shiftA,
                UUID.fromString("0190d0a0-0000-7000-8000-00000000c00a"), "2026-11-05T08:30:00Z", 500, null);

        String page1 = asRole("FLEET_MANAGER", get(paymentsOf(handoverId)).param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].paymentId").value(contains(p1.toString(), p2a.toString())))
                .andExpect(jsonPath("$.nextCursor").value(notNullValue()))
                .andReturn().getResponse().getContentAsString();
        asRole("ADMIN", get(paymentsOf(handoverId)).param("limit", "2")
                        .param("cursor", (String) JsonPath.read(page1, "$.nextCursor")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].paymentId").value(contains(p2b.toString(), p3.toString())))
                .andExpect(jsonPath("$.items[0].discrepancyXof").value(-50))
                .andExpect(jsonPath("$.items[0].collectedAt").value("2026-11-05T08:30:00Z"))
                // Dernière page : pas de suite.
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
        asRole("FLEET_MANAGER", get(paymentsOf(handoverId)))
                .andExpect(jsonPath("$.items[*].paymentId").value(
                        contains(p1.toString(), p2a.toString(), p2b.toString(), p3.toString())));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"limit|0", "limit|101", "limit|dix", "cursor|pas un curseur !"})
    void invalidListParametersAreRefused(String parameter, String value) throws Exception {
        String handoverId = closeAndGetHandover(driverA, T1, shiftA);
        expectProblem(asRole("FLEET_MANAGER", get(paymentsOf(handoverId)).param(parameter, value)), 400,
                        "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value(parameter));
    }

    /** Un curseur de la liste des remises n'est pas un curseur de la liste des encaissements. */
    @Test
    void aCursorOfAnotherListIsRefused() throws Exception {
        String handoverId = closeAndGetHandover(driverA, T1, shiftA);
        String handoverCursor = CashHandoverCursor.of(Instant.parse("2026-10-30T07:00:00Z"), UUID.randomUUID());
        expectProblem(asRole("FLEET_MANAGER", get(paymentsOf(handoverId)).param("cursor", handoverCursor)), 400,
                        "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("cursor"));
    }

    // ---------------------------------------------------------------- remise inconnue

    @Test
    void anUnknownOrMalformedHandoverIsNotFound() throws Exception {
        expectProblem(asRole("FLEET_MANAGER", get(paymentsOf(UUID.randomUUID().toString()))), 404,
                "RESOURCE_NOT_FOUND");
        expectProblem(asRole("ADMIN", get(paymentsOf(UUID.randomUUID().toString()))), 404, "RESOURCE_NOT_FOUND");
        expectProblem(asRole("FLEET_MANAGER", get(paymentsOf("pas-un-uuid"))), 404, "RESOURCE_NOT_FOUND");
    }

    // ---------------------------------------------------------------- rôles (x-roles du contrat)

    @Test
    void theRouteRequiresAToken() throws Exception {
        mvc.perform(get(paymentsOf(UUID.randomUUID().toString())))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    static Stream<String> allRoles() {
        return ALL_ROLES.stream().sorted();
    }

    /** FLEET_MANAGER et ADMIN seulement ; DRIVER, OPERATOR, SUPPORT, PASSENGER et TABLET : 403. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("allRoles")
    void theRouteAcceptsExactlyTheRolesOfTheContract(String role) throws Exception {
        UUID payment = UUID.randomUUID();
        String handoverId = closeWithOnePayment(payment);

        var response = mvc.perform(get(paymentsOf(handoverId))
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).bearer()))
                .andReturn()
                .getResponse();

        if (PAYMENTS_ROLES.contains(role)) {
            assertThat(response.getStatus()).as(role).isEqualTo(200);
            assertThat(response.getContentAsString()).contains(REASON);
        } else {
            assertThat(response.getStatus()).as(role).isEqualTo(403);
            assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("FORBIDDEN");
            assertThat(response.getContentAsString()).doesNotContain(REASON).doesNotContain(payment.toString());
        }
    }

    /** Le chauffeur de la remise, depuis la tablette du véhicule de son service, n'y a pas accès non plus. */
    @Test
    void theDriverOfTheHandoverIsRefusedFromHisOwnTablet() throws Exception {
        String handoverId = closeWithOnePayment(UUID.randomUUID());

        expectProblem(asDriver(driverA, T1, get(paymentsOf(handoverId))), 403, "FORBIDDEN")
                .andExpect(content().string(not(containsString(REASON))));
        // Il lit toujours sa remise (getCashHandover), sans le motif.
        asDriver(driverA, T1, get(HANDOVERS + "/" + handoverId))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString(REASON))));
    }

    static Stream<Arguments> refusedRolesAndInvalidRequests() {
        return Stream.of("PASSENGER", "DRIVER", "OPERATOR", "SUPPORT", "TABLET").flatMap(role -> Stream.of(
                Arguments.of(role, UUID.randomUUID().toString(), "limit", "dix"),
                Arguments.of(role, UUID.randomUUID().toString(), "cursor", "pas un curseur !"),
                Arguments.of(role, "pas-un-uuid", null, null)));
    }

    /**
     * Refus au filtre, avant toute lecture des paramètres : un rôle hors des {@code x-roles} reçoit {@code 403}, jamais le
     * {@code 400} d'un paramètre invalide ni le {@code 404} d'une remise inconnue ou illisible.
     */
    @ParameterizedTest(name = "{0} : {1} {2}={3}")
    @MethodSource("refusedRolesAndInvalidRequests")
    void refusedRolesAreStoppedBeforeTheParametersAreRead(String role, String handover, String parameter, String value)
            throws Exception {
        MockHttpServletRequestBuilder request = get(paymentsOf(handover));
        if (parameter != null) {
            request.param(parameter, value);
        }
        expectProblem(
                mvc.perform(request.header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).bearer())),
                403,
                "FORBIDDEN");
    }

    // ---------------------------------------------------------------- véhicule de la remise (CashHandover.vehicle)

    /**
     * {@code CashHandover.vehicle} : véhicule du service de la remise, dans {@code getCashHandover} et
     * {@code listCashHandovers}, pour le back-office comme pour le chauffeur ; numéro de parc {@code null} s'il n'en a
     * pas.
     */
    @Test
    void everyHandoverCarriesTheVehicleOfItsShift() throws Exception {
        String handoverA = closeAndGetHandover(driverA, T1, shiftA);
        String handoverB = closeAndGetHandover(driverB, T2, shiftB);

        asRole("FLEET_MANAGER", get(HANDOVERS + "/" + handoverA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.vehicle.id").value(V1.toString()))
                .andExpect(jsonPath("$.vehicle.plateNumber").value("ZG-901"))
                .andExpect(jsonPath("$.vehicle.fleetNumber").value("T01"));
        asRole("ADMIN", get(HANDOVERS + "/" + handoverB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.vehicle.id").value(V2.toString()))
                .andExpect(jsonPath("$.vehicle.plateNumber").value("ZG-902"))
                .andExpect(jsonPath("$.vehicle.fleetNumber").value(nullValue()))
                .andExpect(jsonPath("$.vehicle", org.hamcrest.Matchers.hasKey("fleetNumber")));
        asDriver(driverA, T1, get(HANDOVERS + "/" + handoverA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.vehicle.plateNumber").value("ZG-901"));

        asRole("FLEET_MANAGER", get(HANDOVERS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.items[?(@.id == '" + handoverA + "')].vehicle.plateNumber").value(
                        contains("ZG-901")))
                .andExpect(jsonPath("$.items[?(@.id == '" + handoverB + "')].vehicle.id").value(
                        contains(V2.toString())));
        asDriver(driverB, T2, get(HANDOVERS))
                .andExpect(jsonPath("$.items[*].vehicle.plateNumber").value(contains("ZG-902")));
    }

    // ---------------------------------------------------------------- outils

    /** Chemin JSON d'un champ de l'encaissement donné dans la page (liste d'une valeur). */
    private static String item(String paymentId, String field) {
        return "$.items[?(@.paymentId == '" + paymentId + "')]." + field;
    }

    private static String paymentsOf(String handoverId) {
        return HANDOVERS + "/" + handoverId + "/cash-payments";
    }

    /** Service A fermé avec un encaissement écrit directement (écart avec motif), et l'identifiant de sa remise. */
    private String closeWithOnePayment(UUID payment) throws Exception {
        String handoverId = closeAndGetHandover(driverA, T1, shiftA);
        insertCashPayment(insertRide("TERMINEE", driverA, V1, shiftA, 0), shiftA, payment, "2026-11-05T08:00:00Z", 450,
                REASON);
        return handoverId;
    }

    private ResultActions asDriver(UUID driver, UUID tablet, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(
                HttpHeaders.AUTHORIZATION, TestTokens.driverOn(tablet).subject(driver.toString()).bearer()));
    }

    private ResultActions asRole(String role, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(
                HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).subject(UUID.randomUUID().toString()).bearer()));
    }

    private String closeAndGetHandover(UUID driver, UUID tablet, UUID shift) throws Exception {
        String summary = asDriver(driver, tablet, post(SHIFTS + "/" + shift + "/close")
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"endOdometerKm\":1010}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(summary, "$.cashHandoverId");
    }

    /** Encaissement en espèces par le chauffeur, connecté sur la tablette donnée (route réelle du module Paiement). */
    private ResultActions pay(UUID driver, UUID tablet, String body) throws Exception {
        return asDriver(driver, tablet, post(CASH).header(KEY, UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private String payAndGetId(UUID driver, UUID tablet, String body) throws Exception {
        String payment = pay(driver, tablet, body)
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(payment, "$.id");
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

    private void insertVehicle(UUID id, String plate, String fleetNumber) {
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, fleet_number, model, seat_capacity, odometer_km, status,"
                        + " created_at) VALUES (?, ?, ?, 'Modèle fictif', 3, 1000, 'ACTIVE', now())",
                id,
                plate,
                fleetNumber);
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

    /** Encaissement en espèces réussi écrit directement (500 dus), à l'heure donnée. */
    private UUID insertCashPayment(
            UUID ride, UUID shift, UUID id, String completedAt, long amount, String reason) {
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
                driverA,
                completedAt,
                completedAt);
        return id;
    }

    /**
     * Course écrite directement, prix annoncé 500 XOF, réduction donnée, payable en espèces. Une course hélée n'a pas de
     * réduction (rides_hailed_ck) : avec une réduction, la course est saisie par l'opérateur, avec un client fictif et une
     * estimation.
     */
    private UUID insertRide(String status, UUID driver, UUID vehicle, UUID shift, long discount) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        boolean operator = discount > 0;
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, customer_phone, customer_name, customer_language, price_estimate_id,"
                        + " created_at, started_at) VALUES (?, ?, ?, 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, ?, ?, 'CASH', ?, ?, ?, ?,"
                        + " now(), now())",
                id,
                operator ? "OPERATEUR" : "HELEE",
                status,
                driver,
                vehicle,
                shift,
                fare,
                discount,
                500 - discount,
                operator ? "+221700000019" : null,
                operator ? "Client Fictif Encaissements" : null,
                operator ? "fr" : null,
                operator ? UUID.randomUUID() : null);
        return id;
    }
}
