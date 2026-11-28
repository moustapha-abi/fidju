package sn.fidju.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.Role;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;
import sn.fidju.ride.RideStatus;
import sn.fidju.ride.RideStatusChanged;

/**
 * Encaissement en espèces d'une course terminée ({@code recordCashPayment}, L1-PAY-01, partie 1) de bout en bout dans
 * le cœur : jetons signés localement et contrôles réels de la sécurité (tablette appelante comprise), contrôleur,
 * idempotence, service du module Paiement, passage à {@code PAYEE} par l'API publique du module Courses, et vraie base
 * PostgreSQL avec PostGIS (Testcontainers). Les courses sont écrites directement en base au statut voulu (la fin de
 * course, {@code completeRide}, a ses propres tests dans le module Courses).
 *
 * <p>Chaque test part de tables de courses et de paiements vides, avec deux véhicules actifs, leurs tablettes et un
 * service ouvert par chauffeur, et laisse ces tables vides.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0, numéro de test
 * ({@code +22170000000x}), nom et motifs inventés qui ne désignent personne.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@RecordApplicationEvents
@ExtendWith(OutputCaptureExtension.class)
class CashPaymentApiIntegrationTests {

    private static final String CASH = "/api/v1/payments/cash";
    private static final String KEY = "Idempotency-Key";
    private static final String UTC_INSTANT = "\\d{4}-\\d{2}-\\d{2}T[0-9:.]+Z";

    /** Attente maximale de la fin d'une livraison asynchrone des événements de course. */
    private static final Duration DELIVERY_WAIT = Duration.ofSeconds(20);

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000005e1");
    private static final UUID V2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000005e2");

    /** Tablettes des véhicules V1 et V2 (ADR 0040). */
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000005f1");
    private static final UUID T2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000005f2");

    /** Motif fictif et reconnaissable, cherché dans les journaux. */
    private static final String REASON = "Motif fictif d'ecart de test 7Q";
    private static final String PHONE = "+221700000008";

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationEvents events;

    @Autowired
    private ObjectMapper mapper;

    private UUID driverA;
    private UUID driverB;
    private UUID shiftA;
    private UUID shiftB;

    @BeforeEach
    void twoDriversOnShift() {
        emptyTables();
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
        insertVehicle(V1, "ZG-701");
        insertVehicle(V2, "ZG-702");
        TestTablets.insert(jdbc, T1, V1);
        TestTablets.insert(jdbc, T2, V2);
        TestTablets.ensureRoleTablet(jdbc);
        driverA = UUID.randomUUID();
        driverB = UUID.randomUUID();
        shiftA = insertOpenShift(driverA, V1);
        shiftB = insertOpenShift(driverB, V2);
    }

    @AfterEach
    void leaveNoRideNorPayment() {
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
    }

    // ---------------------------------------------------------------- rôles (x-roles du contrat)

    static Stream<String> allRoles() {
        return ALL_ROLES.stream().sorted();
    }

    @Test
    void theRouteRequiresAToken() throws Exception {
        UUID ride = insertHailed(driverA, V1, shiftA, "TERMINEE");

        mvc.perform(post(CASH)
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(ride, 500)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        assertUnpaid(ride);
    }

    /**
     * recordCashPayment : DRIVER seul ; les autres rôles, TABLET compris, sont refusés par le filtre (403) avant toute
     * lecture de la requête : rien n'est mémorisé.
     */
    @ParameterizedTest(name = "recordCashPayment en {0}")
    @MethodSource("allRoles")
    void recordCashPaymentAcceptsOnlyTheDriver(String role) throws Exception {
        UUID ride = insertHailed(driverA, V1, shiftA, "TERMINEE");
        String token = role.equals("DRIVER")
                ? TestTokens.driverOn(T1).subject(driverA.toString()).bearer()
                : TestTokens.tokenFor(role).subject(UUID.randomUUID().toString()).bearer();

        var response = mvc.perform(post(CASH)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(ride, 500)))
                .andReturn()
                .getResponse();

        if (role.equals("DRIVER")) {
            assertThat(response.getStatus()).isEqualTo(201);
            assertThat(rideStatus(ride)).isEqualTo("PAYEE");
            assertThat(storedResponseCount()).isEqualTo(1);
        } else {
            assertThat(response.getStatus()).as(role).isEqualTo(403);
            assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("FORBIDDEN");
            assertUnpaid(ride);
            assertThat(storedResponseCount()).isZero();
        }
    }

    // ---------------------------------------------------------------- encaissement nominal

    @Test
    void theDriverRecordsTheAmountDueAndTheRideIsPaidWithAJournalLineAndAnEvent() throws Exception {
        UUID ride = insertHailed(driverA, V1, shiftA, "TERMINEE");
        String occurredAt = "2026-11-05T08:59:59.123Z";

        String response = pay(driverA, T1, UUID.randomUUID(),
                        "{\"rideId\":\"" + ride + "\",\"amountXof\":500,\"occurredAt\":\"" + occurredAt + "\"}")
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(header().doesNotExist(PaymentIdempotency.REPLAYED_HEADER))
                .andExpect(jsonPath("$.id").value(notNullValue()))
                .andExpect(jsonPath("$.rideId").value(ride.toString()))
                .andExpect(jsonPath("$.method").value("CASH"))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.revision").value(1))
                .andExpect(jsonPath("$.amountXof").value(500))
                .andExpect(jsonPath("$.announcedPriceXof").value(500))
                .andExpect(jsonPath("$.amountDueXof").value(500))
                .andExpect(jsonPath("$.refundedAmountXof").value(0))
                .andExpect(jsonPath("$.discrepancyReason").value(nullValue()))
                .andExpect(jsonPath("$.providerReference").value(nullValue()))
                .andExpect(jsonPath("$.checkoutUrl").value(nullValue()))
                .andExpect(jsonPath("$.recordedBy.userId").value(driverA.toString()))
                .andExpect(jsonPath("$.recordedBy.role").value("DRIVER"))
                .andExpect(jsonPath("$.createdAt").value(matchesPattern(UTC_INSTANT)))
                .andExpect(jsonPath("$.completedAt").value(matchesPattern(UTC_INSTANT)))
                .andReturn().getResponse().getContentAsString();
        String paymentId = JsonPath.read(response, "$.id");

        // Paiement écrit, réussi, sur le service de la course.
        Map<String, Object> payment = jdbc.queryForMap("SELECT * FROM fidju.payments WHERE ride_id = ?", ride);
        assertThat(payment.get("id").toString()).isEqualTo(paymentId);
        assertThat(payment.get("method")).isEqualTo("CASH");
        assertThat(payment.get("status")).isEqualTo("SUCCEEDED");
        assertThat(payment.get("shift_id")).isEqualTo(shiftA);
        assertThat(payment.get("recorded_by_user_id")).isEqualTo(driverA);
        assertThat(payment.get("recorded_by_role")).isEqualTo("DRIVER");
        assertThat(payment.get("amount_xof")).isEqualTo(500L);
        assertThat(payment.get("amount_due_xof")).isEqualTo(500L);

        // Course PAYEE, prix final = montant encaissé, dernier paiement, statut du paiement.
        Map<String, Object> paid = jdbc.queryForMap(
                "SELECT status, version, revision, final_price_xof, paid_at, payment_status, last_payment_id"
                        + " FROM fidju.rides WHERE id = ?",
                ride);
        assertThat(paid.get("status")).isEqualTo("PAYEE");
        assertThat(paid.get("version")).isEqualTo(2L);
        assertThat(paid.get("revision")).isEqualTo(2L);
        assertThat(paid.get("final_price_xof")).isEqualTo(500L);
        assertThat(paid.get("paid_at")).isNotNull();
        assertThat(paid.get("payment_status")).isEqualTo("SUCCEEDED");
        assertThat(paid.get("last_payment_id").toString()).isEqualTo(paymentId);

        // Transition journalisée avec le chauffeur pour auteur et l'heure du geste.
        Map<String, Object> event = jdbc.queryForMap(
                "SELECT sequence, from_status, to_status, actor_user_id, actor_role, occurred_at, recorded_at"
                        + " FROM fidju.ride_events WHERE ride_id = ?",
                ride);
        assertThat(event.get("sequence")).isEqualTo(2L);
        assertThat(event.get("from_status")).isEqualTo("TERMINEE");
        assertThat(event.get("to_status")).isEqualTo("PAYEE");
        assertThat(event.get("actor_user_id")).isEqualTo(driverA);
        assertThat(event.get("actor_role")).isEqualTo("DRIVER");
        assertThat(jdbc.queryForObject(
                        "SELECT occurred_at = CAST(? AS timestamptz) FROM fidju.ride_events WHERE ride_id = ?",
                        Boolean.class,
                        occurredAt,
                        ride))
                .isTrue();
        assertThat(event.get("recorded_at")).isNotNull();

        // Événement publié pour les autres modules.
        List<RideStatusChanged> published = events.stream(RideStatusChanged.class)
                .filter(changed -> changed.rideId().equals(ride))
                .toList();
        assertThat(published).hasSize(1);
        RideStatusChanged changed = published.get(0);
        assertThat(changed.fromStatus()).isEqualTo(RideStatus.TERMINEE);
        assertThat(changed.toStatus()).isEqualTo(RideStatus.PAYEE);
        assertThat(changed.actor()).isEqualTo(new RideStatusChanged.Actor(driverA, Role.DRIVER));
        assertThat(changed.driverId()).isEqualTo(driverA);
        assertThat(changed.shiftId()).isEqualTo(shiftA);
        assertThat(changed.version()).isEqualTo(2L);
        assertThat(changed.revision()).isEqualTo(2L);
        assertThat(changed.occurredAt()).isEqualTo(Instant.parse(occurredAt));

        // La course lue par le chauffeur porte le paiement.
        mvc.perform(get("/api/v1/rides/" + ride)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.driverOn(T1).subject(driverA.toString()).bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PAYEE"))
                .andExpect(jsonPath("$.finalPriceXof").value(500))
                .andExpect(jsonPath("$.paymentStatus").value("SUCCEEDED"))
                .andExpect(jsonPath("$.paidAt").value(matchesPattern(UTC_INSTANT)));
    }

    /** Le montant dû est le prix annoncé moins la réduction : l'encaisser n'est pas un écart. */
    @Test
    void theAmountDueIsTheAnnouncedPriceMinusTheDiscount() throws Exception {
        UUID ride = insertRide("OPERATEUR", "TERMINEE", driverA, V1, shiftA, 100);

        pay(driverA, T1, UUID.randomUUID(), body(ride, 400))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.announcedPriceXof").value(500))
                .andExpect(jsonPath("$.amountDueXof").value(400))
                .andExpect(jsonPath("$.amountXof").value(400));
        assertThat(rideStatus(ride)).isEqualTo("PAYEE");
    }

    // ---------------------------------------------------------------- écart avec le montant dû

    @ParameterizedTest(name = "écart sans motif : {0} XOF")
    @ValueSource(longs = {0, 400, 499, 501, 1000})
    void aDiscrepancyWithoutReasonIsRefusedAndNothingIsWritten(long amount) throws Exception {
        UUID ride = insertHailed(driverA, V1, shiftA, "TERMINEE");

        expectProblem(pay(driverA, T1, UUID.randomUUID(), body(ride, amount)), 422, "CASH_DISCREPANCY_REASON_REQUIRED");

        assertUnpaid(ride);
        // Le refus métier est mémorisé avec la clé (section « Idempotence », point 2).
        assertThat(storedResponseCount()).isEqualTo(1);
    }

    /** Écart en dessous ou au-dessus du montant dû, avec motif : accepté, comme le dit le contrat. */
    @ParameterizedTest(name = "écart avec motif : {0} XOF")
    @CsvSource({"400", "600"})
    void aDiscrepancyWithAReasonIsAcceptedBelowAsAboveTheAmountDue(long amount) throws Exception {
        UUID ride = insertHailed(driverA, V1, shiftA, "TERMINEE");

        pay(driverA, T1, UUID.randomUUID(), body(ride, amount, REASON))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.amountXof").value(amount))
                .andExpect(jsonPath("$.amountDueXof").value(500))
                .andExpect(jsonPath("$.discrepancyReason").value(REASON));

        assertThat(rideStatus(ride)).isEqualTo("PAYEE");
        assertThat(jdbc.queryForObject("SELECT final_price_xof FROM fidju.rides WHERE id = ?", Long.class, ride))
                .isEqualTo(amount);
        assertThat(jdbc.queryForObject(
                        "SELECT discrepancy_reason FROM fidju.payments WHERE ride_id = ?", String.class, ride))
                .isEqualTo(REASON);
    }

    // ---------------------------------------------------------------- statut de la course

    @ParameterizedTest(name = "course {0}")
    @ValueSource(strings = {"ACCEPTEE", "SUR_PLACE", "EN_COURSE", "ANNULEE"})
    void aRideThatIsNotFinishedIsRefused(String status) throws Exception {
        UUID ride = insertHailed(driverA, V1, shiftA, status);

        expectProblem(pay(driverA, T1, UUID.randomUUID(), body(ride, 500)), 409, "PAYMENT_NOT_ALLOWED_IN_STATUS");

        assertThat(rideStatus(ride)).isEqualTo(status);
        assertThat(paymentCount()).isZero();
        assertThat(eventCount(ride)).isZero();
    }

    @Test
    void aPaidRideIsNotPaidTwiceEvenWithAnotherKey() throws Exception {
        UUID ride = insertHailed(driverA, V1, shiftA, "TERMINEE");
        pay(driverA, T1, UUID.randomUUID(), body(ride, 500)).andExpect(status().isCreated());

        expectProblem(pay(driverA, T1, UUID.randomUUID(), body(ride, 500)), 409, "PAYMENT_ALREADY_COMPLETED");
        expectProblem(pay(driverA, T1, UUID.randomUUID(), body(ride, 450, REASON)), 409, "PAYMENT_ALREADY_COMPLETED");

        assertThat(paymentCount()).isEqualTo(1);
        assertThat(eventCount(ride)).isEqualTo(1);
    }

    @Test
    void aRideAlreadyPayeeIsRefused() throws Exception {
        UUID ride = insertHailed(driverA, V1, shiftA, "PAYEE");

        expectProblem(pay(driverA, T1, UUID.randomUUID(), body(ride, 500)), 409, "PAYMENT_ALREADY_COMPLETED");
        assertThat(paymentCount()).isZero();
    }

    /**
     * Garde en base (index unique partiel {@code payments_cash_succeeded_uq}, V21) : un second encaissement en espèces
     * réussi de la même course, écrit directement sous le rôle d'exécution, est refusé ; un paiement Wave réussi de la
     * même course reste possible (confirmation tardive d'un paiement annulé, ADR 0009).
     */
    @Test
    void theDatabaseRefusesASecondSucceededCashPaymentOfTheSameRide() throws Exception {
        UUID ride = insertHailed(driverA, V1, shiftA, "TERMINEE");
        pay(driverA, T1, UUID.randomUUID(), body(ride, 500)).andExpect(status().isCreated());

        assertThatThrownBy(() -> insertSucceededPayment(ride, "CASH", driverA, "DRIVER"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("payments_cash_succeeded_uq");
        insertSucceededPayment(ride, "WAVE", null, null);

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.payments WHERE ride_id = ? AND method = 'CASH'", Integer.class, ride))
                .isEqualTo(1);
    }

    // ---------------------------------------------------------------- chauffeur attribué et tablette appelante

    @Test
    void onlyTheAssignedDriverFromTheTabletOfItsVehicleRecordsThePayment() throws Exception {
        UUID ride = insertHailed(driverA, V1, shiftA, "TERMINEE");

        // Un autre chauffeur, depuis sa tablette.
        expectProblem(pay(driverB, T2, UUID.randomUUID(), body(ride, 500)), 404, "RESOURCE_NOT_FOUND");
        // Le chauffeur attribué, depuis la tablette d'un autre véhicule.
        expectProblem(pay(driverA, T2, UUID.randomUUID(), body(ride, 500)), 404, "RESOURCE_NOT_FOUND");
        // Une course inconnue.
        expectProblem(pay(driverA, T1, UUID.randomUUID(), body(UUID.randomUUID(), 500)), 404, "RESOURCE_NOT_FOUND");

        assertUnpaid(ride);
    }

    // ---------------------------------------------------------------- idempotence

    // ---------------------------------------------------------------- motif d'écart (question 40, contrat 3.5.0)

    /**
     * La réponse de recordCashPayment rend au chauffeur, auteur de l'encaissement, le motif qu'il a saisi ; sans motif,
     * la clé est écrite à null (Payment.discrepancyReason). Le motif ne passe pas dans l'événement de la course, base
     * des futurs messages du sujet de la course, qui ne le portent jamais.
     */
    @Test
    void theAuthoringDriverGetsItsReasonBackAndTheRideEventNeverCarriesIt() throws Exception {
        UUID withReason = insertHailed(driverA, V1, shiftA, "TERMINEE");
        UUID withoutReason = insertHailed(driverA, V1, shiftA, "TERMINEE");

        JsonNode reasoned = mapper.readTree(pay(driverA, T1, UUID.randomUUID(), body(withReason, 450, REASON))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());
        JsonNode plain = mapper.readTree(pay(driverA, T1, UUID.randomUUID(), body(withoutReason, 500))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());

        assertThat(reasoned.get("discrepancyReason").asText()).isEqualTo(REASON);
        assertThat(plain.has("discrepancyReason")).isTrue();
        assertThat(plain.get("discrepancyReason").isNull()).isTrue();
        assertThat(events.stream(RideStatusChanged.class))
                .isNotEmpty()
                .allSatisfy(event -> assertThat(mapper.writeValueAsString(event) + event).doesNotContain(REASON));
    }

    @Test
    void replayingTheSameCashPaymentReturnsTheSameResponseWithoutADuplicate() throws Exception {
        UUID ride = insertHailed(driverA, V1, shiftA, "TERMINEE");
        UUID key = UUID.randomUUID();
        String body = body(ride, 450, REASON);

        String first = pay(driverA, T1, key, body)
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long published = events.stream(RideStatusChanged.class).count();

        String replayed = pay(driverA, T1, key, body)
                .andExpect(status().isCreated())
                .andExpect(header().string(PaymentIdempotency.REPLAYED_HEADER, "true"))
                .andReturn().getResponse().getContentAsString();

        assertThat(JsonPath.<Map<String, Object>>read(replayed, "$"))
                .isEqualTo(JsonPath.<Map<String, Object>>read(first, "$"));
        // La réponse rejouée, au même chauffeur auteur, garde son motif (question 40).
        assertThat(JsonPath.<String>read(replayed, "$.discrepancyReason")).isEqualTo(REASON);
        assertThat(paymentCount()).isEqualTo(1);
        assertThat(eventCount(ride)).isEqualTo(1);
        assertThat(events.stream(RideStatusChanged.class).count()).isEqualTo(published);
    }

    @Test
    void aRefusalIsStoredAndReplayedWithTheSameKey() throws Exception {
        UUID ride = insertHailed(driverA, V1, shiftA, "TERMINEE");
        UUID key = UUID.randomUUID();

        expectProblem(pay(driverA, T1, key, body(ride, 400)), 422, "CASH_DISCREPANCY_REASON_REQUIRED");
        expectProblem(pay(driverA, T1, key, body(ride, 400)), 422, "CASH_DISCREPANCY_REASON_REQUIRED")
                .andExpect(header().string(PaymentIdempotency.REPLAYED_HEADER, "true"));
        assertUnpaid(ride);
    }

    @Test
    void theSameKeyWithAnotherBodyIsRefusedAndNothingIsProcessed() throws Exception {
        UUID ride = insertHailed(driverA, V1, shiftA, "TERMINEE");
        UUID other = insertHailed(driverA, V1, shiftA, "TERMINEE");
        UUID key = UUID.randomUUID();
        pay(driverA, T1, key, body(ride, 500)).andExpect(status().isCreated());

        expectProblem(pay(driverA, T1, key, body(ride, 450, REASON)), 422, "IDEMPOTENCY_KEY_REUSED");
        expectProblem(pay(driverA, T1, key, body(other, 500)), 422, "IDEMPOTENCY_KEY_REUSED");

        assertUnpaid(other);
        assertThat(paymentCount()).isEqualTo(1);
    }

    @Test
    void theIdempotencyKeyIsRequiredAndIsAUuid() throws Exception {
        UUID ride = insertHailed(driverA, V1, shiftA, "TERMINEE");
        String bearer = TestTokens.driverOn(T1).subject(driverA.toString()).bearer();

        expectProblem(mvc.perform(post(CASH)
                        .header(HttpHeaders.AUTHORIZATION, bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(ride, 500))),
                400,
                "IDEMPOTENCY_KEY_MISSING");
        expectProblem(mvc.perform(post(CASH)
                        .header(HttpHeaders.AUTHORIZATION, bearer)
                        .header(KEY, "pas-un-uuid")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(ride, 500))),
                400,
                "VALIDATION_ERROR");
        assertUnpaid(ride);
        assertThat(storedResponseCount()).isZero();
    }

    // ---------------------------------------------------------------- corps

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
        "course absente | {\"amountXof\":500} | rideId",
        "course pas un UUID | {\"rideId\":\"abc\",\"amountXof\":500} | rideId",
        "montant absent | {\"rideId\":\"%s\"} | amountXof",
        "montant nul | {\"rideId\":\"%s\",\"amountXof\":null} | amountXof",
        "montant texte | {\"rideId\":\"%s\",\"amountXof\":\"500\"} | amountXof",
        "montant décimal | {\"rideId\":\"%s\",\"amountXof\":500.5} | amountXof",
        "montant décimal rond | {\"rideId\":\"%s\",\"amountXof\":500.0} | amountXof",
        "montant négatif | {\"rideId\":\"%s\",\"amountXof\":-1} | amountXof",
        "motif vide | {\"rideId\":\"%s\",\"amountXof\":400,\"discrepancyReason\":\"\"} | discrepancyReason",
        "heure sans fuseau | {\"rideId\":\"%s\",\"amountXof\":500,\"occurredAt\":\"2026-11-05T08:00:00\"} | occurredAt"
    })
    void anInvalidBodyIsRefusedOnItsFieldWithoutStoringAnything(String name, String template, String field)
            throws Exception {
        UUID ride = insertHailed(driverA, V1, shiftA, "TERMINEE");

        expectProblem(pay(driverA, T1, UUID.randomUUID(), template.formatted(ride)), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value(field));

        assertUnpaid(ride);
        assertThat(storedResponseCount()).isZero();
    }

    @Test
    void theReasonHasAtMost500Characters() throws Exception {
        UUID ride = insertHailed(driverA, V1, shiftA, "TERMINEE");

        expectProblem(pay(driverA, T1, UUID.randomUUID(), body(ride, 400, "m".repeat(501))), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("discrepancyReason"));
        pay(driverA, T1, UUID.randomUUID(), body(ride, 400, "m".repeat(500))).andExpect(status().isCreated());
    }

    // ---------------------------------------------------------------- journaux

    @Test
    void theReasonNeverReachesTheLogs(CapturedOutput output) throws Exception {
        UUID ride = insertHailed(driverA, V1, shiftA, "TERMINEE");

        pay(driverA, T1, UUID.randomUUID(), body(ride, 300, REASON)).andExpect(status().isCreated());

        assertThat(output.getAll()).contains(ride.toString()).doesNotContain(REASON);
    }

    // ---------------------------------------------------------------- outils

    private static String body(UUID ride, long amount) {
        return "{\"rideId\":\"" + ride + "\",\"amountXof\":" + amount + "}";
    }

    private static String body(UUID ride, long amount, String reason) {
        return "{\"rideId\":\"" + ride + "\",\"amountXof\":" + amount + ",\"discrepancyReason\":\"" + reason + "\"}";
    }

    /** Encaissement par le chauffeur, connecté sur la tablette donnée. */
    private ResultActions pay(UUID driver, UUID tablet, UUID key, String body) throws Exception {
        return mvc.perform(post(CASH)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.driverOn(tablet).subject(driver.toString()).bearer())
                .header(KEY, key.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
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

    /** Course restée au statut {@code TERMINEE}, sans paiement ni transition. */
    private void assertUnpaid(UUID ride) {
        assertThat(rideStatus(ride)).isEqualTo("TERMINEE");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.payments WHERE ride_id = ?", Integer.class, ride))
                .isZero();
        assertThat(eventCount(ride)).isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT final_price_xof IS NULL AND paid_at IS NULL AND last_payment_id IS NULL"
                                + " FROM fidju.rides WHERE id = ?",
                        Boolean.class,
                        ride))
                .isTrue();
    }

    private String rideStatus(UUID ride) {
        return jdbc.queryForObject("SELECT status FROM fidju.rides WHERE id = ?", String.class, ride);
    }

    private int eventCount(UUID ride) {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.ride_events WHERE ride_id = ?", Integer.class, ride);
    }

    private int paymentCount() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.payments", Integer.class);
    }

    private int storedResponseCount() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.payment_idempotent_requests", Integer.class);
    }

    /** Paiement réussi de 500 XOF écrit directement, sur le service {@link #shiftA}. */
    private void insertSucceededPayment(UUID ride, String method, UUID author, String role) {
        jdbc.update(
                "INSERT INTO fidju.payments (id, ride_id, shift_id, method, status, revision, amount_xof,"
                        + " announced_price_xof, amount_due_xof, recorded_by_user_id, recorded_by_role, created_at,"
                        + " completed_at) VALUES (?, ?, ?, ?, 'SUCCEEDED', 1, 500, 500, 500, ?, ?, now(), now())",
                UUID.randomUUID(),
                ride,
                shiftA,
                method,
                author,
                role);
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

    private UUID insertHailed(UUID driver, UUID vehicle, UUID shift, String status) {
        return insertRide("HELEE", status, driver, vehicle, shift, 0);
    }

    /**
     * Course écrite directement, version et révision à 1 (aucun événement de création : le test ne lit que les
     * événements qu'il provoque) ; prix annoncé 500 XOF, réduction donnée, montant dû en conséquence. Une course
     * saisie par l'opérateur a un client fictif et une estimation ; une course annulée, son annulation complète.
     */
    private UUID insertRide(String origin, String status, UUID driver, UUID vehicle, UUID shift, long discount) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        boolean operator = origin.equals("OPERATEUR");
        boolean cancelled = status.equals("ANNULEE");
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, customer_phone, customer_name, customer_language, price_estimate_id,"
                        + " created_at, started_at, cancelled_at, cancelled_by_user_id, cancelled_by_role,"
                        + " cancellation_reason, cancelled_from_status) VALUES (?, ?, ?, 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, ?, ?, 'CASH', ?, ?, ?, ?,"
                        + " now(), now(), CASE WHEN ? THEN now() END, ?, ?, ?, ?)",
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
                operator ? "Client Fictif Encaissement" : null,
                operator ? "fr" : null,
                operator ? UUID.randomUUID() : null,
                cancelled,
                cancelled ? driver : null,
                cancelled ? "DRIVER" : null,
                cancelled ? "Motif fictif d'annulation" : null,
                cancelled ? "SUR_PLACE" : null);
        return id;
    }
}
