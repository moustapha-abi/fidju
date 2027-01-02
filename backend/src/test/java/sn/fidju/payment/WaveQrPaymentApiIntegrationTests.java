package sn.fidju.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.Role;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;
import sn.fidju.driver.ShiftCollections;
import sn.fidju.ride.RideStatus;
import sn.fidju.ride.RideStatusChanged;

/**
 * Déclaration « payé par Wave » par le QR fixe du marchand ({@code declareWaveQrPayment}, L1-RID-03, ADR 0081 et
 * ADR 0082) de bout en bout dans le cœur : jetons signés localement et contrôles réels de la sécurité (tablette
 * appelante comprise), contrôleur, idempotence, service du module Paiement, passage à {@code PAYEE} par l'API publique
 * du module Courses, et vraie base PostgreSQL avec PostGIS (Testcontainers). Les courses sont écrites directement en
 * base au statut voulu.
 *
 * <p>Les messages WebSocket de la déclaration sont vérifiés dans {@code FleetRidesWebSocketIntegrationTests}.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0, numéro de test
 * ({@code +22170000000x}), nom inventé qui ne désigne personne.
 */
// Réglage « paiement Wave par QR fixe actif » : inactif par défaut (ADR 0089), activé ici pour la déclaration.
@SpringBootTest(
        properties = {
            "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
            "fidju.payment.wave-qr.enabled=true"
        })
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@RecordApplicationEvents
class WaveQrPaymentApiIntegrationTests {

    private static final String KEY = "Idempotency-Key";
    private static final String UTC_INSTANT = "\\d{4}-\\d{2}-\\d{2}T[0-9:.]+Z";
    private static final String DECLARED_AT = "2026-12-06T08:59:59.123Z";
    private static final Duration DELIVERY_WAIT = Duration.ofSeconds(20);

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000006e1");
    private static final UUID V2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000006e2");
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000006f1");
    private static final UUID T2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000006f2");
    private static final String PHONE = "+221700000009";

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationEvents events;

    @Autowired
    private ShiftCollections collections;

    @Autowired
    private PlatformTransactionManager transactions;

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
        insertVehicle(V1, "ZG-801", "7");
        insertVehicle(V2, "ZG-802", "8");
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
        UUID ride = insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0, "CASH");

        mvc.perform(post(path(ride))
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(500)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        assertUnpaid(ride);
    }

    /** declareWaveQrPayment : DRIVER seul ; les autres rôles, TABLET compris, sont refusés (403), rien n'est mémorisé. */
    @ParameterizedTest(name = "declareWaveQrPayment en {0}")
    @MethodSource("allRoles")
    void onlyTheDriverMayDeclare(String role) throws Exception {
        UUID ride = insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0, "CASH");
        String token = role.equals("DRIVER")
                ? TestTokens.driverOn(T1).subject(driverA.toString()).bearer()
                : TestTokens.tokenFor(role).subject(UUID.randomUUID().toString()).bearer();

        var response = mvc.perform(post(path(ride))
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(500)))
                .andReturn()
                .getResponse();

        if (role.equals("DRIVER")) {
            assertThat(response.getStatus()).isEqualTo(201);
            assertThat(rideStatus(ride)).isEqualTo("PAYEE");
        } else {
            assertThat(response.getStatus()).as(role).isEqualTo(403);
            assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("FORBIDDEN");
            assertUnpaid(ride);
            assertThat(storedResponseCount()).isZero();
        }
    }

    // ---------------------------------------------------------------- déclaration nominale

    @Test
    void theDriverDeclaresTheAmountDueAndTheRideIsPaidWithAJournalLineAndAnEvent() throws Exception {
        UUID ride = insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0, "CASH");
        UUID idempotencyKey = UUID.randomUUID();

        String response = declare(driverA, T1, ride, idempotencyKey, body(500))
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(header().doesNotExist(PaymentIdempotency.REPLAYED_HEADER))
                .andExpect(jsonPath("$.id").value(notNullValue()))
                .andExpect(jsonPath("$.rideId").value(ride.toString()))
                .andExpect(jsonPath("$.method").value("WAVE"))
                .andExpect(jsonPath("$.channel").value("MERCHANT_QR_DECLARATION"))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.revision").value(1))
                .andExpect(jsonPath("$.amountXof").value(500))
                .andExpect(jsonPath("$.announcedPriceXof").value(500))
                .andExpect(jsonPath("$.amountDueXof").value(500))
                .andExpect(jsonPath("$.refundedAmountXof").value(0))
                .andExpect(jsonPath("$.providerReference").value(nullValue()))
                .andExpect(jsonPath("$.checkoutUrl").value(nullValue()))
                .andExpect(jsonPath("$.recordedBy.userId").value(driverA.toString()))
                .andExpect(jsonPath("$.recordedBy.role").value("DRIVER"))
                .andExpect(jsonPath("$.vehicle.id").value(V1.toString()))
                .andExpect(jsonPath("$.vehicle.plateNumber").value("ZG-801"))
                .andExpect(jsonPath("$.vehicle.fleetNumber").value("7"))
                .andExpect(jsonPath("$.declaredAt").value(DECLARED_AT))
                .andExpect(jsonPath("$.createdAt").value(matchesPattern(UTC_INSTANT)))
                .andExpect(jsonPath("$.completedAt").value(matchesPattern(UTC_INSTANT)))
                .andReturn().getResponse().getContentAsString();
        String paymentId = JsonPath.read(response, "$.id");
        String createdAt = JsonPath.read(response, "$.createdAt");

        // La heure de réception du serveur fait foi : elle n'est pas l'heure de la déclaration.
        assertThat(createdAt).isNotEqualTo(DECLARED_AT);
        assertThat(Instant.parse(createdAt)).isAfter(Instant.parse(DECLARED_AT));

        // Paiement écrit : Wave, canal du QR fixe, sans référence de fournisseur, sur le service et le véhicule.
        Map<String, Object> payment = jdbc.queryForMap("SELECT * FROM fidju.payments WHERE ride_id = ?", ride);
        assertThat(payment.get("id").toString()).isEqualTo(paymentId);
        assertThat(payment.get("method")).isEqualTo("WAVE");
        assertThat(payment.get("channel")).isEqualTo("MERCHANT_QR_DECLARATION");
        assertThat(payment.get("status")).isEqualTo("SUCCEEDED");
        assertThat(payment.get("shift_id")).isEqualTo(shiftA);
        assertThat(payment.get("vehicle_id")).isEqualTo(V1);
        assertThat(payment.get("recorded_by_user_id")).isEqualTo(driverA);
        assertThat(payment.get("recorded_by_role")).isEqualTo("DRIVER");
        assertThat(payment.get("amount_xof")).isEqualTo(500L);
        assertThat(payment.get("amount_due_xof")).isEqualTo(500L);
        assertThat(payment.get("discrepancy_reason")).isNull();
        assertThat(payment.get("idempotency_key")).isEqualTo(idempotencyKey);
        assertThat(jdbc.queryForObject(
                        "SELECT occurred_at = CAST(? AS timestamptz) FROM fidju.payments WHERE ride_id = ?",
                        Boolean.class,
                        DECLARED_AT,
                        ride))
                .isTrue();
        assertThat(jdbc.queryForObject(
                        "SELECT created_at = completed_at FROM fidju.payments WHERE ride_id = ?", Boolean.class, ride))
                .isTrue();

        // Course PAYEE dans la même écriture : prix final, heure de réception, statut du paiement, dernier paiement.
        Map<String, Object> paid = jdbc.queryForMap(
                "SELECT status, version, revision, final_price_xof, paid_at, payment_status, last_payment_id,"
                        + " payment_method FROM fidju.rides WHERE id = ?",
                ride);
        assertThat(paid.get("status")).isEqualTo("PAYEE");
        assertThat(paid.get("version")).isEqualTo(2L);
        assertThat(paid.get("revision")).isEqualTo(2L);
        assertThat(paid.get("final_price_xof")).isEqualTo(500L);
        assertThat(paid.get("paid_at")).isNotNull();
        assertThat(paid.get("payment_status")).isEqualTo("SUCCEEDED");
        assertThat(paid.get("last_payment_id").toString()).isEqualTo(paymentId);
        // Le mode prévu n'est pas modifié (question 86).
        assertThat(paid.get("payment_method")).isEqualTo("CASH");

        // Transition journalisée avec le chauffeur pour auteur et l'heure de la déclaration.
        Map<String, Object> event = jdbc.queryForMap(
                "SELECT sequence, from_status, to_status, actor_user_id, actor_role FROM fidju.ride_events"
                        + " WHERE ride_id = ?",
                ride);
        assertThat(event.get("sequence")).isEqualTo(2L);
        assertThat(event.get("from_status")).isEqualTo("TERMINEE");
        assertThat(event.get("to_status")).isEqualTo("PAYEE");
        assertThat(event.get("actor_user_id")).isEqualTo(driverA);
        assertThat(event.get("actor_role")).isEqualTo("DRIVER");

        // Événement publié pour les autres modules.
        List<RideStatusChanged> published = events.stream(RideStatusChanged.class)
                .filter(changed -> changed.rideId().equals(ride))
                .toList();
        assertThat(published).hasSize(1);
        assertThat(published.get(0).fromStatus()).isEqualTo(RideStatus.TERMINEE);
        assertThat(published.get(0).toStatus()).isEqualTo(RideStatus.PAYEE);
        assertThat(published.get(0).actor()).isEqualTo(new RideStatusChanged.Actor(driverA, Role.DRIVER));
        assertThat(published.get(0).occurredAt()).isEqualTo(Instant.parse(DECLARED_AT));
    }

    /** Toute origine est admise : course de l'app, saisie par l'opérateur ou hélée (ADR 0082, décision 1). */
    @ParameterizedTest(name = "course d''origine {0}")
    @ValueSource(strings = {"APP", "OPERATEUR", "HELEE"})
    void everyOriginIsAdmittedAndThePlannedMethodIsKept(String origin) throws Exception {
        UUID ride = insertRide(origin, "TERMINEE", driverA, V1, shiftA, 0, "WAVE");

        declare(driverA, T1, ride, UUID.randomUUID(), body(500))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.channel").value("MERCHANT_QR_DECLARATION"));

        assertThat(rideStatus(ride)).isEqualTo("PAYEE");
        assertThat(jdbc.queryForObject("SELECT payment_method FROM fidju.rides WHERE id = ?", String.class, ride))
                .isEqualTo("WAVE");
    }

    /** Le montant dû est le prix annoncé moins la réduction. */
    @Test
    void theAmountDueIsTheAnnouncedPriceMinusTheDiscount() throws Exception {
        UUID ride = insertRide("OPERATEUR", "TERMINEE", driverA, V1, shiftA, 100, "CASH");

        declare(driverA, T1, ride, UUID.randomUUID(), body(400))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.announcedPriceXof").value(500))
                .andExpect(jsonPath("$.amountDueXof").value(400))
                .andExpect(jsonPath("$.amountXof").value(400));
        assertThat(jdbc.queryForObject("SELECT final_price_xof FROM fidju.rides WHERE id = ?", Long.class, ride))
                .isEqualTo(400L);
    }

    // ---------------------------------------------------------------- remise de caisse

    /** Seules les espèces entrent dans la remise de caisse ; le montant est un paiement mobile du service. */
    @Test
    void theAmountDoesNotEnterTheCashCollectionOfTheShift() throws Exception {
        UUID ride = insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0, "CASH");
        declare(driverA, T1, ride, UUID.randomUUID(), body(500)).andExpect(status().isCreated());

        TransactionTemplate tx = new TransactionTemplate(transactions);
        ShiftCollections.CashCollection cash = tx.execute(status -> collections.cashOf(shiftA));
        Long mobile = tx.execute(status -> collections.mobileMoneyOf(shiftA));

        assertThat(cash).isEqualTo(ShiftCollections.CashCollection.NONE);
        assertThat(mobile).isEqualTo(500L);
    }

    // ---------------------------------------------------------------- contrôles, dans l'ordre

    @Test
    void anAlreadyPaidRideIsRefusedWhateverTheModeOfThePaymentAndEvenWithAWrongAmount() throws Exception {
        UUID cashRide = insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0, "CASH");
        cashPay(driverA, T1, cashRide).andExpect(status().isCreated());

        // Montant faux ET course payée en espèces : 409 prime sur 422.
        expectProblem(declare(driverA, T1, cashRide, UUID.randomUUID(), body(1)), 409, "PAYMENT_ALREADY_COMPLETED");

        UUID waveRide = insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0, "CASH");
        declare(driverA, T1, waveRide, UUID.randomUUID(), body(500)).andExpect(status().isCreated());
        // Deuxième déclaration, autre clé : course déjà payée par une déclaration.
        expectProblem(declare(driverA, T1, waveRide, UUID.randomUUID(), body(500)), 409, "PAYMENT_ALREADY_COMPLETED");

        assertThat(paymentCountOf(cashRide)).isEqualTo(1);
        assertThat(paymentCountOf(waveRide)).isEqualTo(1);
    }

    @ParameterizedTest(name = "course {0}")
    @ValueSource(strings = {"ACCEPTEE", "SUR_PLACE", "EN_COURSE", "ANNULEE"})
    void aRideThatIsNotFinishedIsRefusedBeforeTheAmountIsChecked(String rideStatus) throws Exception {
        UUID ride = insertRide("HELEE", rideStatus, driverA, V1, shiftA, 0, "CASH");

        expectProblem(declare(driverA, T1, ride, UUID.randomUUID(), body(1)), 409, "PAYMENT_NOT_ALLOWED_IN_STATUS");

        assertThat(paymentCountOf(ride)).isZero();
        assertThat(rideStatus(ride)).isEqualTo(rideStatus);
    }

    @ParameterizedTest(name = "montant déclaré {0}")
    @ValueSource(longs = {0, 1, 499, 501, 1000})
    void anAmountDifferentFromTheAmountDueIsRefusedAndNothingIsWritten(long amount) throws Exception {
        UUID ride = insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0, "CASH");

        expectProblem(declare(driverA, T1, ride, UUID.randomUUID(), body(amount)), 422, "PAYMENT_AMOUNT_MISMATCH");

        assertUnpaid(ride);
        // Le refus métier est mémorisé avec la clé, comme les autres refus du module.
        assertThat(storedResponseCount()).isEqualTo(1);
    }

    @Test
    void aMismatchDoesNotCancelThePendingWavePayment() throws Exception {
        UUID ride = insertRide("APP", "TERMINEE", driverA, V1, shiftA, 0, "WAVE");
        UUID pending = insertWavePayment(ride, "PENDING");

        expectProblem(declare(driverA, T1, ride, UUID.randomUUID(), body(300)), 422, "PAYMENT_AMOUNT_MISMATCH");

        assertThat(paymentStatus(pending)).isEqualTo("PENDING");
        assertThat(paymentRevision(pending)).isEqualTo(1L);
    }

    // ---------------------------------------------------------------- accès à la course

    @Test
    void anUnknownRideIsNotFound() throws Exception {
        expectProblem(declare(driverA, T1, UUID.randomUUID(), UUID.randomUUID(), body(500)), 404, "RESOURCE_NOT_FOUND");
    }

    @Test
    void aRideThatIsNotAUuidIsNotFound() throws Exception {
        mvc.perform(post("/api/v1/rides/pas-un-uuid/payments/wave-qr")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.driverOn(T1).subject(driverA.toString()).bearer())
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(500)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    void aRideOfAnotherDriverIsNotFound() throws Exception {
        UUID ride = insertRide("HELEE", "TERMINEE", driverB, V2, shiftB, 0, "CASH");

        expectProblem(declare(driverA, T1, ride, UUID.randomUUID(), body(500)), 404, "RESOURCE_NOT_FOUND");

        assertUnpaid(ride);
    }

    @Test
    void aRideOfAnotherVehicleThanTheCallingTabletIsNotFound() throws Exception {
        UUID ride = insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0, "CASH");

        // Le chauffeur A appelle depuis la tablette du véhicule V2 : la course est rattachée à V1.
        expectProblem(declare(driverA, T2, ride, UUID.randomUUID(), body(500)), 404, "RESOURCE_NOT_FOUND");

        assertUnpaid(ride);
    }

    // ---------------------------------------------------------------- contrôle du corps et de la clé

    @Test
    void theIdempotencyKeyIsRequired() throws Exception {
        UUID ride = insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0, "CASH");

        expectProblem(
                mvc.perform(post(path(ride))
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.driverOn(T1).subject(driverA.toString()).bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(500))),
                400,
                "IDEMPOTENCY_KEY_MISSING");
        assertUnpaid(ride);
    }

    @ParameterizedTest(name = "corps {0}")
    @ValueSource(
            strings = {
                "{}",
                "{\"occurredAt\":\"2026-12-06T08:59:59Z\"}",
                "{\"amountXof\":500}",
                "{\"amountXof\":\"500\",\"occurredAt\":\"2026-12-06T08:59:59Z\"}",
                "{\"amountXof\":500.5,\"occurredAt\":\"2026-12-06T08:59:59Z\"}",
                "{\"amountXof\":-1,\"occurredAt\":\"2026-12-06T08:59:59Z\"}",
                "{\"amountXof\":500,\"occurredAt\":\"2026-12-06T08:59:59\"}",
                "{\"amountXof\":500,\"occurredAt\":\"hier\"}"
            })
    void anInvalidBodyIsRefusedBeforeTheIdempotencyKeyIsUsedAndNothingIsStored(String body) throws Exception {
        UUID ride = insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0, "CASH");

        expectProblem(declare(driverA, T1, ride, UUID.randomUUID(), body), 400, "VALIDATION_ERROR");

        assertUnpaid(ride);
        assertThat(storedResponseCount()).isZero();
    }

    /** Aucune donnée du compte Wave du passager ni référence de transaction : un tel champ n'est jamais gardé. */
    @Test
    void noPassengerAccountDataNorTransactionReferenceIsKept() throws Exception {
        UUID ride = insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0, "CASH");

        declare(driverA, T1, ride, UUID.randomUUID(),
                        "{\"amountXof\":500,\"occurredAt\":\"" + DECLARED_AT + "\","
                                + "\"providerReference\":\"REF-FICTIVE-QR\",\"payerPhoneNumber\":\"" + PHONE + "\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.providerReference").value(nullValue()));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.payment_idempotent_requests WHERE response_body"
                                + " LIKE '%REF-FICTIVE-QR%' OR response_body LIKE '%" + PHONE + "%'",
                        Integer.class))
                .isZero();
    }

    // ---------------------------------------------------------------- idempotence et file locale

    @Test
    void replayingTheSameRequestCreatesNoSecondPaymentAndReturnsTheStoredResponse() throws Exception {
        UUID ride = insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0, "CASH");
        UUID idempotencyKey = UUID.randomUUID();

        String first = declare(driverA, T1, ride, idempotencyKey, body(500))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long published = events.stream(RideStatusChanged.class).count();

        String replay = declare(driverA, T1, ride, idempotencyKey, body(500))
                .andExpect(status().isCreated())
                .andExpect(header().string(PaymentIdempotency.REPLAYED_HEADER, "true"))
                .andReturn().getResponse().getContentAsString();

        assertThat(replay).isEqualTo(first);
        assertThat(paymentCountOf(ride)).isEqualTo(1);
        assertThat(eventCount(ride)).isEqualTo(1);
        assertThat(events.stream(RideStatusChanged.class).count()).isEqualTo(published);
    }

    @Test
    void theSameKeyWithAnotherBodyIsRefusedAndWritesNothingMore() throws Exception {
        UUID ride = insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0, "CASH");
        UUID idempotencyKey = UUID.randomUUID();
        declare(driverA, T1, ride, idempotencyKey, body(500)).andExpect(status().isCreated());

        expectProblem(
                declare(driverA, T1, ride, idempotencyKey,
                        "{\"amountXof\":500,\"occurredAt\":\"2026-12-06T09:30:00Z\"}"),
                422,
                "IDEMPOTENCY_KEY_REUSED");

        assertThat(paymentCountOf(ride)).isEqualTo(1);
    }

    @Test
    void aRefusalIsStoredAndReplayedWithTheSameKey() throws Exception {
        UUID ride = insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0, "CASH");
        UUID idempotencyKey = UUID.randomUUID();
        expectProblem(declare(driverA, T1, ride, idempotencyKey, body(300)), 422, "PAYMENT_AMOUNT_MISMATCH");

        // La course ne change pas entre-temps : le rejeu rend le refus mémorisé, sans retraiter la requête.
        declare(driverA, T1, ride, idempotencyKey, body(300))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(header().string(PaymentIdempotency.REPLAYED_HEADER, "true"))
                .andExpect(jsonPath("$.code").value("PAYMENT_AMOUNT_MISMATCH"));
        assertUnpaid(ride);
    }

    // ---------------------------------------------------------------- paiement Wave en ligne en attente

    /** ADR 0082, décision 2 : la déclaration annule le paiement Wave en ligne PENDING, dans la même transaction. */
    @Test
    void thePendingOnlineWavePaymentIsCancelledInTheSameTransaction() throws Exception {
        UUID ride = insertRide("APP", "TERMINEE", driverA, V1, shiftA, 0, "WAVE");
        UUID pending = insertWavePayment(ride, "PENDING");

        String response = declare(driverA, T1, ride, UUID.randomUUID(), body(500))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String declared = JsonPath.read(response, "$.id");

        assertThat(paymentStatus(pending)).isEqualTo("CANCELLED");
        assertThat(paymentRevision(pending)).isEqualTo(2L);
        assertThat(rideStatus(ride)).isEqualTo("PAYEE");
        // Le dernier paiement de la course est la déclaration, qui seule est SUCCEEDED.
        assertThat(jdbc.queryForObject("SELECT last_payment_id FROM fidju.rides WHERE id = ?", UUID.class, ride))
                .isEqualTo(UUID.fromString(declared));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.payments WHERE ride_id = ? AND status = 'SUCCEEDED'",
                        Integer.class,
                        ride))
                .isEqualTo(1);
        // Une seule transition de course.
        assertThat(eventCount(ride)).isEqualTo(1);
    }

    @ParameterizedTest(name = "paiement Wave {0}")
    @ValueSource(strings = {"FAILED", "CANCELLED", "EXPIRED"})
    void aWavePaymentThatIsNotPendingIsLeftAsItIs(String paymentStatus) throws Exception {
        UUID ride = insertRide("APP", "TERMINEE", driverA, V1, shiftA, 0, "WAVE");
        UUID earlier = insertWavePayment(ride, paymentStatus);

        declare(driverA, T1, ride, UUID.randomUUID(), body(500)).andExpect(status().isCreated());

        assertThat(paymentStatus(earlier)).isEqualTo(paymentStatus);
        assertThat(paymentRevision(earlier)).isEqualTo(1L);
        assertThat(rideStatus(ride)).isEqualTo("PAYEE");
    }

    @Test
    void aPendingPaymentOfAnotherRideIsNotTouched() throws Exception {
        UUID ride = insertRide("APP", "TERMINEE", driverA, V1, shiftA, 0, "WAVE");
        UUID otherRide = insertRide("APP", "TERMINEE", driverA, V1, shiftA, 0, "WAVE");
        UUID otherPending = insertWavePayment(otherRide, "PENDING");

        declare(driverA, T1, ride, UUID.randomUUID(), body(500)).andExpect(status().isCreated());

        assertThat(paymentStatus(otherPending)).isEqualTo("PENDING");
    }

    /** Un encaissement en espèces reçu après une déclaration réussie est refusé : un seul paiement réussi par course. */
    @Test
    void aCashPaymentAfterADeclarationIsRefused() throws Exception {
        UUID ride = insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0, "CASH");
        declare(driverA, T1, ride, UUID.randomUUID(), body(500)).andExpect(status().isCreated());

        expectProblem(cashPay(driverA, T1, ride), 409, "PAYMENT_ALREADY_COMPLETED");

        assertThat(paymentCountOf(ride)).isEqualTo(1);
    }

    // ---------------------------------------------------------------- base de données

    @Test
    void theDatabaseKeepsAtMostOneSucceededDeclarationPerRide() {
        UUID ride = insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0, "CASH");
        insertDeclaration(ride);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> insertDeclaration(ride))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    @Test
    void aDeclarationRowMustCarryItsDriverVehicleShiftAndTime() {
        UUID ride = insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0, "CASH");

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO fidju.payments (id, ride_id, shift_id, method, channel, status, revision,"
                                + " amount_xof, announced_price_xof, amount_due_xof, created_at, completed_at)"
                                + " VALUES (?, ?, ?, 'WAVE', 'MERCHANT_QR_DECLARATION', 'SUCCEEDED', 1, 500, 500, 500,"
                                + " now(), now())",
                        UUID.randomUUID(),
                        ride,
                        shiftA))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    @Test
    void aDeclarationRowMustCarryThePlateNumberOfItsVehicle() {
        UUID ride = insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0, "CASH");

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> insertDeclarationRow(ride, "NULL", 500))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    @Test
    void aDeclarationRowMustCarryTheAmountDue() {
        UUID ride = insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0, "CASH");

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> insertDeclarationRow(ride, "'ZG-801'", 400))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    @Test
    void theDatabaseRefusesADeclarationOnARideAlreadyPaidInCash() {
        UUID ride = insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0, "CASH");
        jdbc.update(
                "INSERT INTO fidju.payments (id, ride_id, shift_id, method, channel, status, revision, amount_xof,"
                        + " announced_price_xof, amount_due_xof, recorded_by_user_id, recorded_by_role, created_at,"
                        + " completed_at)"
                        + " VALUES (?, ?, ?, 'CASH', 'CASH_COLLECTION', 'SUCCEEDED', 1, 500, 500, 500, ?, 'DRIVER',"
                        + " now(), now())",
                UUID.randomUUID(),
                ride,
                shiftA,
                driverA);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> insertDeclaration(ride))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    @Test
    void theDatabaseAcceptsAnOnlineCheckoutNextToADeclaration() {
        UUID ride = insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0, "CASH");
        insertDeclaration(ride);

        jdbc.update(
                "INSERT INTO fidju.payments (id, ride_id, method, channel, status, revision, amount_xof,"
                        + " announced_price_xof, amount_due_xof, created_at, completed_at)"
                        + " VALUES (?, ?, 'WAVE', 'ONLINE_CHECKOUT', 'SUCCEEDED', 1, 500, 500, 500, now(), now())",
                UUID.randomUUID(),
                ride);

        assertThat(paymentCountOf(ride)).isEqualTo(2);
    }

    @Test
    void aCashPaymentCannotCarryTheDeclarationChannel() {
        UUID ride = insertRide("HELEE", "TERMINEE", driverA, V1, shiftA, 0, "CASH");

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO fidju.payments (id, ride_id, shift_id, method, channel, status, revision,"
                                + " amount_xof, announced_price_xof, amount_due_xof, recorded_by_user_id,"
                                + " recorded_by_role, created_at, completed_at)"
                                + " VALUES (?, ?, ?, 'CASH', 'MERCHANT_QR_DECLARATION', 'SUCCEEDED', 1, 500, 500, 500,"
                                + " ?, 'DRIVER', now(), now())",
                        UUID.randomUUID(),
                        ride,
                        shiftA,
                        driverA))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    // ---------------------------------------------------------------- outils

    private static String path(UUID ride) {
        return "/api/v1/rides/" + ride + "/payments/wave-qr";
    }

    private static String body(long amount) {
        return "{\"amountXof\":" + amount + ",\"occurredAt\":\"" + DECLARED_AT + "\"}";
    }

    /** Déclaration par le chauffeur, connecté sur la tablette donnée. */
    private ResultActions declare(UUID driver, UUID tablet, UUID ride, UUID key, String body) throws Exception {
        return mvc.perform(post(path(ride))
                .header(HttpHeaders.AUTHORIZATION, TestTokens.driverOn(tablet).subject(driver.toString()).bearer())
                .header(KEY, key.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private ResultActions cashPay(UUID driver, UUID tablet, UUID ride) throws Exception {
        return mvc.perform(post("/api/v1/payments/cash")
                .header(HttpHeaders.AUTHORIZATION, TestTokens.driverOn(tablet).subject(driver.toString()).bearer())
                .header(KEY, UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"rideId\":\"" + ride + "\",\"amountXof\":500}"));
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
        assertThat(paymentCountOf(ride)).isZero();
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

    private int paymentCountOf(UUID ride) {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.payments WHERE ride_id = ?", Integer.class, ride);
    }

    private int storedResponseCount() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.payment_idempotent_requests", Integer.class);
    }

    private String paymentStatus(UUID payment) {
        return jdbc.queryForObject("SELECT status FROM fidju.payments WHERE id = ?", String.class, payment);
    }

    private long paymentRevision(UUID payment) {
        return jdbc.queryForObject("SELECT revision FROM fidju.payments WHERE id = ?", Long.class, payment);
    }

    /** Paiement Wave en ligne de 500 XOF au statut donné, écrit directement (le paiement en ligne n'est pas encore réalisé). */
    private UUID insertWavePayment(UUID ride, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.payments (id, ride_id, shift_id, method, channel, status, revision, amount_xof,"
                        + " announced_price_xof, amount_due_xof, created_at, expires_at, failure_reason)"
                        + " VALUES (?, ?, ?, 'WAVE', 'ONLINE_CHECKOUT', ?, 1, 500, 500, 500, now(),"
                        + " now() + interval '30 minutes', ?)",
                id,
                ride,
                shiftA,
                status,
                "FAILED".equals(status) ? "PROVIDER_ERROR" : null);
        return id;
    }

    /** Déclaration réussie écrite directement, sur le service A et le véhicule V1. */
    private void insertDeclaration(UUID ride) {
        jdbc.update(
                "INSERT INTO fidju.payments (id, ride_id, shift_id, method, channel, status, revision, amount_xof,"
                        + " announced_price_xof, amount_due_xof, recorded_by_user_id, recorded_by_role, occurred_at,"
                        + " vehicle_id, vehicle_plate_number, idempotency_key, created_at, completed_at)"
                        + " VALUES (?, ?, ?, 'WAVE', 'MERCHANT_QR_DECLARATION', 'SUCCEEDED', 1, 500, 500, 500, ?,"
                        + " 'DRIVER', now(), ?, 'ZG-801', ?, now(), now())",
                UUID.randomUUID(),
                ride,
                shiftA,
                driverA,
                V1,
                UUID.randomUUID());
    }

    /** Ligne de déclaration dont l'immatriculation (SQL) et le montant sont au choix du test. */
    private void insertDeclarationRow(UUID ride, String plateSql, long amount) {
        jdbc.update(
                "INSERT INTO fidju.payments (id, ride_id, shift_id, method, channel, status, revision, amount_xof,"
                        + " announced_price_xof, amount_due_xof, recorded_by_user_id, recorded_by_role, occurred_at,"
                        + " vehicle_id, vehicle_plate_number, idempotency_key, created_at, completed_at)"
                        + " VALUES (?, ?, ?, 'WAVE', 'MERCHANT_QR_DECLARATION', 'SUCCEEDED', 1, ?, 500, 500, ?,"
                        + " 'DRIVER', now(), ?, " + plateSql + ", ?, now(), now())",
                UUID.randomUUID(),
                ride,
                shiftA,
                amount,
                driverA,
                V1,
                UUID.randomUUID());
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
                        + " VALUES (?, ?, ?, 'OPEN', '2026-12-06T06:00:00Z', 1000)",
                id,
                driver,
                vehicle);
        return id;
    }

    /**
     * Course écrite directement, version et révision à 1 ; prix annoncé 500 XOF, réduction donnée, mode de paiement prévu
     * donné. Une course de l'app a un compte passager ; une course saisie par l'opérateur, un client fictif ; une course
     * annulée, son annulation complète.
     */
    private UUID insertRide(
            String origin, String status, UUID driver, UUID vehicle, UUID shift, long discount, String paymentMethod) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        boolean operator = origin.equals("OPERATEUR");
        boolean app = origin.equals("APP");
        boolean cancelled = status.equals("ANNULEE");
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, customer_phone, customer_name, customer_language, price_estimate_id,"
                        + " passenger_id, created_at, started_at, cancelled_at, cancelled_by_user_id,"
                        + " cancelled_by_role, cancellation_reason, cancelled_from_status) VALUES (?, ?, ?, 1, 1, ?, ?,"
                        + " ?, ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, ?, ?, ?, ?, ?, ?, ?, ?,"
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
                paymentMethod,
                operator ? PHONE : null,
                operator ? "Client Fictif Declaration" : null,
                operator ? "fr" : null,
                operator || app ? UUID.randomUUID() : null,
                app ? UUID.randomUUID() : null,
                cancelled,
                cancelled ? driver : null,
                cancelled ? "DRIVER" : null,
                cancelled ? "Motif fictif d'annulation" : null,
                cancelled ? "SUR_PLACE" : null);
        return id;
    }
}
