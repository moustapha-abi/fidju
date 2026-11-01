package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import java.time.Duration;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.account.Role;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Course saisie par l'opérateur ({@code createOperatorRide}, L1-RID-02, partie 2) de bout en bout dans le cœur : jetons
 * signés localement et contrôles réels de la sécurité, contrôleur, idempotence, service, modules Tarification
 * (estimation demandée par la vraie route {@code createPriceEstimate}) et Suivi (zone de service), et vraie base
 * PostgreSQL avec PostGIS (Testcontainers).
 *
 * <p>Chaque test part de tables de courses vides, avec une zone de service de test, et les laisse vides. Après la
 * validation de la création, le module {@code dispatch} fait basculer la course en {@code DISPATCH_OPERATEUR}, dans un
 * autre fil (L1-DSP-02 : aussitôt, tant que l'attribution automatique n'existe pas) : un test qui lit la course en base
 * attend la fin de cette livraison ({@link #awaitDelivered}), et chaque test attend la fin des livraisons avant de vider
 * les tables. La bascule elle-même est éprouvée par {@code OperatorDispatchApiIntegrationTests}.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0 (golfe de Guinée), zone de
 * service carrée arbitraire, numéros de test ({@code +22170000000x}) et nom inventé qui ne désignent personne.
 */
@SpringBootTest(properties = {
    "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
    // Valeur d'essai des tests (aucune valeur décidée, issue #117), comme EstimateApiIntegrationTests.
    "fidju.pricing.estimate-validity=10m"
})
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@RecordApplicationEvents
@ExtendWith(OutputCaptureExtension.class)
class OperatorRideApiIntegrationTests {

    private static final String OPERATOR_RIDES = "/api/v1/operator/rides";
    private static final String ESTIMATES = "/api/v1/pricing/estimates";
    private static final String KEY = "Idempotency-Key";
    private static final String UUID_V7 = "[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[0-9a-f]{4}-[0-9a-f]{12}";
    private static final String UTC_INSTANT = "\\d{4}-\\d{2}-\\d{2}T[0-9:.]+Z";

    /** Données de test fictives : carré arbitraire de 1 degré de côté autour de (0,5 ; 0,5). */
    private static final String TEST_SERVICE_SQUARE =
            "{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1,0],[1,1],[0,1],[0,0]]]}";

    /** Attente maximale de la fin d'une livraison asynchrone (écouteur de la bascule). */
    private static final Duration DELIVERY_WAIT = Duration.ofSeconds(20);

    /** Coordonnées, libellés, numéros, nom et indication fictifs et reconnaissables, cherchés dans les journaux. */
    private static final double PICKUP_LAT = 0.4242424242;
    private static final double PICKUP_LNG = 0.7373737373;
    private static final double DROPOFF_LAT = 0.5151515151;
    private static final double DROPOFF_LNG = 0.6262626262;
    private static final String PICKUP_LABEL = "Départ fictif de test";
    private static final String DROPOFF_LABEL = "Arrivée fictive de test";
    private static final String PHONE = "+221700000001";
    private static final String OTHER_PHONE = "+221700000002";
    private static final String CUSTOMER_NAME = "Client Fictif Testeur";
    private static final String NOTE = "Indication fictive pour le chauffeur";

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationEvents events;

    private UUID operator;

    @BeforeEach
    void emptyRidesAndATestServiceZone() {
        emptyRideTables();
        jdbc.update("DELETE FROM fidju.zones");
        jdbc.update(
                "INSERT INTO fidju.zones (id, name, type, geometry, created_at, updated_at) VALUES (?,"
                        + " 'Zone de test fictive', 'SERVICE', ST_SetSRID(ST_GeomFromGeoJSON(?), 4326)::geography,"
                        + " now(), now())",
                UUID.randomUUID(),
                TEST_SERVICE_SQUARE);
        operator = UUID.randomUUID();
    }

    @AfterEach
    void leaveNoRide() {
        // L'écouteur de la bascule tourne dans un autre fil : ses livraisons sont terminées avant de vider les tables.
        await().atMost(DELIVERY_WAIT).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.event_publication p WHERE EXISTS (SELECT 1 FROM fidju.rides r"
                                + " WHERE p.serialized_event LIKE '%' || r.id::text || '%')",
                        Integer.class))
                .isZero());
        emptyRideTables();
    }

    private void emptyRideTables() {
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        jdbc.update("DELETE FROM fidju.ride_idempotent_requests");
        jdbc.update("DELETE FROM fidju.pricing_idempotent_requests");
        jdbc.update("DELETE FROM fidju.price_estimates");
    }

    // ---------------------------------------------------------------- rôles (x-roles du contrat)

    static Stream<String> allRoles() {
        return ALL_ROLES.stream().sorted();
    }

    @Test
    void theRouteRequiresAToken() throws Exception {
        mvc.perform(post(OPERATOR_RIDES).contentType(MediaType.APPLICATION_JSON).content(body(UUID.randomUUID())))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        assertRideCount(0);
    }

    /** Seul OPERATOR crée une course pour un client qui appelle ; tout autre rôle est refusé par le filtre. */
    @ParameterizedTest(name = "createOperatorRide en {0}")
    @MethodSource("allRoles")
    void onlyOperatorsCreateRidesForCallers(String role) throws Exception {
        var response = mvc.perform(post(OPERATOR_RIDES)
                        .header(HttpHeaders.AUTHORIZATION, bearer(UUID.randomUUID(), role))
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(UUID.randomUUID())))
                .andReturn()
                .getResponse();

        String code = JsonPath.read(response.getContentAsString(), "$.code");
        if (role.equals("OPERATOR")) {
            // Estimation inconnue : la route est atteinte.
            assertThat(response.getStatus()).isEqualTo(404);
            assertThat(code).isEqualTo("RESOURCE_NOT_FOUND");
        } else {
            assertThat(response.getStatus()).as(role).isEqualTo(403);
            assertThat(code).isEqualTo("FORBIDDEN");
        }
        assertRideCount(0);
        assertStoredResponseCount(role.equals("OPERATOR") ? 1 : 0);
    }

    // ---------------------------------------------------------------- création nominale

    @Test
    void aRideIsRequestedThenSearchingWithTheEstimatePriceThenHandedOverToTheOperator() throws Exception {
        String estimate = estimateFor(operator, PHONE);
        String estimateId = JsonPath.read(estimate, "$.id");
        long price = ((Number) JsonPath.read(estimate, "$.priceXof")).longValue();
        String fareId = JsonPath.read(estimate, "$.fareId");

        String created = create(operator, UUID.randomUUID(), body(UUID.fromString(estimateId)))
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(header().doesNotExist(RideIdempotency.REPLAYED_HEADER))
                .andExpect(jsonPath("$.id").value(matchesPattern(UUID_V7)))
                .andExpect(jsonPath("$.origin").value("OPERATEUR"))
                .andExpect(jsonPath("$.status").value("RECHERCHE"))
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.revision").value(2))
                .andExpect(jsonPath("$.passenger.id").value(nullValue()))
                .andExpect(jsonPath("$.passenger.displayName").value(CUSTOMER_NAME))
                .andExpect(jsonPath("$.passenger.phoneNumber").value(PHONE))
                .andExpect(jsonPath("$.customerLanguage").value("wo"))
                .andExpect(jsonPath("$.driver").value(nullValue()))
                .andExpect(jsonPath("$.vehicle").value(nullValue()))
                .andExpect(jsonPath("$.shiftId").value(nullValue()))
                .andExpect(jsonPath("$.pickup.point.lat").value(PICKUP_LAT))
                .andExpect(jsonPath("$.pickup.point.lng").value(PICKUP_LNG))
                .andExpect(jsonPath("$.pickup.label").value(PICKUP_LABEL))
                .andExpect(jsonPath("$.dropoff.point.lat").value(DROPOFF_LAT))
                .andExpect(jsonPath("$.dropoff.label").value(DROPOFF_LABEL))
                .andExpect(jsonPath("$.priceEstimateId").value(estimateId))
                .andExpect(jsonPath("$.announcedPriceXof").value(price))
                .andExpect(jsonPath("$.promoCode").value(nullValue()))
                .andExpect(jsonPath("$.discountXof").value(0))
                .andExpect(jsonPath("$.amountDueXof").value(price))
                .andExpect(jsonPath("$.finalPriceXof").value(nullValue()))
                .andExpect(jsonPath("$.paymentMethod").value("CASH"))
                .andExpect(jsonPath("$.paymentStatus").value(nullValue()))
                .andExpect(jsonPath("$.createdAt").value(matchesPattern(UTC_INSTANT)))
                .andExpect(jsonPath("$.startedAt").value(nullValue()))
                .andReturn().getResponse().getContentAsString();
        // Montants en entiers JSON, jamais 500.0 ; la note du chauffeur n'apparaît nulle part (ADR 0033).
        assertThat(created).contains("\"announcedPriceXof\":" + price + ",", "\"amountDueXof\":" + price + ",");
        assertThat(created).doesNotContain("averageRating").doesNotContain(NOTE);
        String rideId = JsonPath.read(created, "$.id");
        // La bascule en dispatch opérateur suit la validation de la création (L1-DSP-02).
        awaitDelivered(rideId);

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT origin, status, version, revision, driver_id, vehicle_id, shift_id, fare_id::text AS fare,"
                        + " price_estimate_id::text AS estimate, customer_phone, customer_name, customer_language,"
                        + " driver_note, pickup_label, dropoff_label, payment_method, ST_SRID(pickup_point::geometry)"
                        + " AS srid FROM fidju.rides WHERE id = ?::uuid",
                rideId);
        assertThat(row.get("origin")).isEqualTo("OPERATEUR");
        assertThat(row.get("status")).isEqualTo("DISPATCH_OPERATEUR");
        assertThat(row.get("version")).isEqualTo(3L);
        assertThat(row.get("revision")).isEqualTo(3L);
        assertThat(row.get("driver_id")).isNull();
        assertThat(row.get("vehicle_id")).isNull();
        assertThat(row.get("shift_id")).isNull();
        assertThat(row.get("fare")).isEqualTo(fareId);
        assertThat(row.get("estimate")).isEqualTo(estimateId);
        assertThat(row.get("customer_phone")).isEqualTo(PHONE);
        assertThat(row.get("customer_name")).isEqualTo(CUSTOMER_NAME);
        assertThat(row.get("customer_language")).isEqualTo("wo");
        assertThat(row.get("driver_note")).isEqualTo(NOTE);
        assertThat(row.get("pickup_label")).isEqualTo(PICKUP_LABEL);
        assertThat(row.get("dropoff_label")).isEqualTo(DROPOFF_LABEL);
        assertThat(row.get("payment_method")).isEqualTo("CASH");
        assertThat(row.get("srid")).isEqualTo(4326);

        // Journal : création par l'opérateur, passage à RECHERCHE par le système, puis bascule en DISPATCH_OPERATEUR par
        // le système.
        List<Map<String, Object>> journal = jdbc.queryForList(
                "SELECT sequence, from_status, to_status, actor_user_id::text AS actor, actor_role, occurred_at,"
                        + " recorded_at FROM fidju.ride_events WHERE ride_id = ?::uuid ORDER BY sequence",
                rideId);
        assertThat(journal).hasSize(3);
        assertThat(journal.get(0)).containsEntry("sequence", 1L)
                .containsEntry("from_status", null)
                .containsEntry("to_status", "DEMANDEE")
                .containsEntry("actor", operator.toString())
                .containsEntry("actor_role", "OPERATOR")
                .containsEntry("occurred_at", null);
        assertThat(journal.get(1)).containsEntry("sequence", 2L)
                .containsEntry("from_status", "DEMANDEE")
                .containsEntry("to_status", "RECHERCHE")
                .containsEntry("actor", null)
                .containsEntry("actor_role", "SYSTEM");
        assertThat(journal.get(2)).containsEntry("sequence", 3L)
                .containsEntry("from_status", "RECHERCHE")
                .containsEntry("to_status", "DISPATCH_OPERATEUR")
                .containsEntry("actor", null)
                .containsEntry("actor_role", "SYSTEM");
        assertThat(journal.get(0).get("recorded_at")).isNotNull();

        // Un événement publié par transition de la création, sans donnée personnelle. ApplicationEvents ne relève que les
        // événements du fil du test : pas celui de la bascule, publié dans le fil de l'écouteur.
        List<RideStatusChanged> published = events.stream(RideStatusChanged.class).toList();
        assertThat(published).hasSize(2);
        RideStatusChanged requested = published.get(0);
        assertThat(requested.rideId()).hasToString(rideId);
        assertThat(requested.version()).isEqualTo(1L);
        assertThat(requested.revision()).isEqualTo(1L);
        assertThat(requested.origin()).isEqualTo(RideOrigin.OPERATEUR);
        assertThat(requested.fromStatus()).isNull();
        assertThat(requested.toStatus()).isEqualTo(RideStatus.DEMANDEE);
        assertThat(requested.actor()).isEqualTo(new RideStatusChanged.Actor(operator, Role.OPERATOR));
        assertThat(requested.passengerId()).isNull();
        assertThat(requested.driverId()).isNull();
        RideStatusChanged searching = published.get(1);
        assertThat(searching.version()).isEqualTo(2L);
        assertThat(searching.revision()).isEqualTo(2L);
        assertThat(searching.fromStatus()).isEqualTo(RideStatus.DEMANDEE);
        assertThat(searching.toStatus()).isEqualTo(RideStatus.RECHERCHE);
        assertThat(searching.actor()).isNull();
        assertThat(searching.occurredAt()).isEqualTo(requested.occurredAt());
    }

    @Test
    void withoutIdempotencyKeyTheRideIsCreatedAndNothingIsStored() throws Exception {
        String estimateId = JsonPath.read(estimateFor(operator, PHONE), "$.id");

        as(operator, post(OPERATOR_RIDES)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(UUID.fromString(estimateId))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("RECHERCHE"));

        assertRideCount(1);
        assertStoredResponseCount(0);
    }

    /** Le mode de paiement est une intention (ADR 0009) : CASH par défaut, WAVE accepté, Orange Money au lot 2. */
    @ParameterizedTest(name = "{0} → {1}")
    @CsvSource({"CASH,201,", "WAVE,201,", "ORANGE_MONEY,422,PAYMENT_PROVIDER_NOT_AVAILABLE"})
    void thePaymentMethodIsAnIntention(String method, int expected, String code) throws Exception {
        String estimateId = JsonPath.read(estimateFor(operator, PHONE), "$.id");
        String body = body(UUID.fromString(estimateId), ",\"paymentMethod\":\"" + method + "\"");

        ResultActions result = create(operator, UUID.randomUUID(), body);
        if (expected == 201) {
            result.andExpect(status().isCreated()).andExpect(jsonPath("$.paymentMethod").value(method));
            assertRideCount(1);
        } else {
            expectProblem(result, expected, code);
            assertRideCount(0);
        }
    }

    // ---------------------------------------------------------------- estimation refusée

    @Test
    void anExpiredEstimateIsRefused() throws Exception {
        UUID estimate = insertEstimate(operator, PHONE, "now() - interval '20 minutes'", "now() - interval '1 second'");

        expectProblem(create(operator, UUID.randomUUID(), body(estimate)), 422, "ESTIMATE_EXPIRED");

        assertRideCount(0);
        assertThat(events.stream(RideStatusChanged.class)).isEmpty();
    }

    @Test
    void anEstimateForAnotherCustomerPhoneIsRefused() throws Exception {
        String estimateId = JsonPath.read(estimateFor(operator, OTHER_PHONE), "$.id");

        expectProblem(create(operator, UUID.randomUUID(), body(UUID.fromString(estimateId))), 404, "RESOURCE_NOT_FOUND");

        assertRideCount(0);
    }

    @Test
    void anEstimateOfAnotherOperatorOrAnUnknownEstimateIsRefused() throws Exception {
        String othersEstimate = JsonPath.read(estimateFor(UUID.randomUUID(), PHONE), "$.id");

        expectProblem(
                create(operator, UUID.randomUUID(), body(UUID.fromString(othersEstimate))), 404, "RESOURCE_NOT_FOUND");
        expectProblem(create(operator, UUID.randomUUID(), body(UUID.randomUUID())), 404, "RESOURCE_NOT_FOUND");

        assertRideCount(0);
    }

    @Test
    void aPlaceOutsideTheServiceAreaIsRefused() throws Exception {
        String estimateId = JsonPath.read(estimateFor(operator, PHONE), "$.id");
        String outside = body(UUID.fromString(estimateId)).replace(String.valueOf(DROPOFF_LAT), "1.4646464646");

        expectProblem(create(operator, UUID.randomUUID(), outside), 422, "OUTSIDE_SERVICE_AREA");

        assertRideCount(0);
    }

    // ---------------------------------------------------------------- corps invalide

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
        "sans numéro|\"customerPhone\":\"+221700000001\",|''|customerPhone",
        "numéro mal formé|+221700000001|+33612345678|customerPhone",
        "langue inconnue|\"customerLanguage\":\"wo\"|\"customerLanguage\":\"en\"|customerLanguage",
        "mode inconnu|\"customerLanguage\":\"wo\"|\"customerLanguage\":\"wo\",\"paymentMethod\":\"CARTE\"|paymentMethod",
        "départ sans point|\"pickup\":{\"point\"|\"pickup\":{\"pas-un-point\"|pickup.point",
        "latitude invalide|0.4242424242|91.4242424242|pickup.point.lat",
    })
    void anInvalidBodyIsRefusedOnItsField(String name, String from, String to, String field) throws Exception {
        String estimateId = JsonPath.read(estimateFor(operator, PHONE), "$.id");
        String body = body(UUID.fromString(estimateId)).replace(from, to);

        expectProblem(create(operator, UUID.randomUUID(), body), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value(field));

        assertRideCount(0);
        assertStoredResponseCount(0);
    }

    @Test
    void tooLongTextsAreRefused() throws Exception {
        String estimateId = JsonPath.read(estimateFor(operator, PHONE), "$.id");
        String base = body(UUID.fromString(estimateId));

        expectProblem(create(operator, UUID.randomUUID(), base.replace(CUSTOMER_NAME, "n".repeat(101))), 400,
                        "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("customerName"));
        expectProblem(create(operator, UUID.randomUUID(), base.replace(NOTE, "n".repeat(501))), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("note"));
        expectProblem(create(operator, UUID.randomUUID(), base.replace(PICKUP_LABEL, "l".repeat(201))), 400,
                        "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("pickup.label"));
        // Aux limites : accepté.
        create(operator, UUID.randomUUID(), base.replace(CUSTOMER_NAME, "é".repeat(100)).replace(NOTE, "n".repeat(500)))
                .andExpect(status().isCreated());
    }

    @Test
    void aMissingDropoffIsRefused() throws Exception {
        String estimateId = JsonPath.read(estimateFor(operator, PHONE), "$.id");
        String body = "{\"priceEstimateId\":\"" + estimateId + "\",\"customerPhone\":\"" + PHONE + "\","
                + "\"pickup\":{\"point\":" + point(PICKUP_LAT, PICKUP_LNG) + "}}";

        expectProblem(create(operator, UUID.randomUUID(), body), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("dropoff"));
    }

    @Test
    void anIdempotencyKeyThatIsNotAUuidIsRefused() throws Exception {
        expectProblem(
                as(operator, post(OPERATOR_RIDES)
                        .header(KEY, "pas-un-uuid")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(UUID.randomUUID()))),
                400,
                "VALIDATION_ERROR");
        assertStoredResponseCount(0);
    }

    // ---------------------------------------------------------------- idempotence

    @Test
    void replayingTheSameRequestReturnsTheSameRideWithoutADuplicate() throws Exception {
        String estimateId = JsonPath.read(estimateFor(operator, PHONE), "$.id");
        UUID key = UUID.randomUUID();
        String body = body(UUID.fromString(estimateId));

        String first = create(operator, key, body).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String replay = create(operator, key, body)
                .andExpect(status().isCreated())
                .andExpect(header().string(RideIdempotency.REPLAYED_HEADER, "true"))
                .andReturn().getResponse().getContentAsString();

        assertThat(JSON.readTree(replay)).isEqualTo(JSON.readTree(first));
        assertRideCount(1);
        // Création, RECHERCHE, puis une seule bascule en DISPATCH_OPERATEUR : le rejeu ne crée ni course ni transition.
        awaitDelivered(JsonPath.read(first, "$.id"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.ride_events", Integer.class)).isEqualTo(3);
        assertThat(events.stream(RideStatusChanged.class)).hasSize(2);

        // Même clé, autre corps : refusé, rien n'est traité.
        expectProblem(create(operator, key, body.replace(CUSTOMER_NAME, "Autre nom fictif")), 422,
                "IDEMPOTENCY_KEY_REUSED");
        assertRideCount(1);
    }

    @Test
    void aRefusalIsStoredAndReplayedWithTheSameKey() throws Exception {
        UUID estimate = insertEstimate(operator, PHONE, "now() - interval '20 minutes'", "now() - interval '1 second'");
        UUID key = UUID.randomUUID();

        expectProblem(create(operator, key, body(estimate)), 422, "ESTIMATE_EXPIRED");
        expectProblem(create(operator, key, body(estimate)), 422, "ESTIMATE_EXPIRED")
                .andExpect(header().string(RideIdempotency.REPLAYED_HEADER, "true"));

        assertStoredResponseCount(1);
        assertRideCount(0);
    }

    @Test
    void twoOperatorsMayUseTheSameKey() throws Exception {
        UUID other = UUID.randomUUID();
        String mine = JsonPath.read(estimateFor(operator, PHONE), "$.id");
        String theirs = JsonPath.read(estimateFor(other, PHONE), "$.id");
        UUID key = UUID.randomUUID();

        create(operator, key, body(UUID.fromString(mine))).andExpect(status().isCreated());
        create(other, key, body(UUID.fromString(theirs)))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist(RideIdempotency.REPLAYED_HEADER));

        assertRideCount(2);
    }

    // ---------------------------------------------------------------- journaux

    @Test
    void noPersonalDataNorPlaceReachesTheLogs(CapturedOutput output) throws Exception {
        String estimateId = JsonPath.read(estimateFor(operator, PHONE), "$.id");
        String body = body(UUID.fromString(estimateId));

        String created = create(operator, UUID.randomUUID(), body).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        expectProblem(create(operator, UUID.randomUUID(), body.replace(PHONE, OTHER_PHONE)), 404,
                "RESOURCE_NOT_FOUND");
        expectProblem(create(operator, UUID.randomUUID(), body.replace("0.4242424242", "1.4242424242")), 422,
                "OUTSIDE_SERVICE_AREA");

        String rideId = JsonPath.read(created, "$.id");
        assertThat(output.getAll()).contains("Course " + rideId + " saisie par l'opérateur " + operator);
        for (String secret : List.of("0.4242424242", "0.7373737373", "0.5151515151", "0.6262626262", "1.4242424242",
                PICKUP_LABEL, DROPOFF_LABEL, PHONE, OTHER_PHONE, "700000001", "700000002", CUSTOMER_NAME, NOTE)) {
            assertThat(output.getAll()).as("journaux").doesNotContain(secret);
        }
    }

    // ---------------------------------------------------------------- outils

    private static String point(double lat, double lng) {
        return "{\"lat\":" + lat + ",\"lng\":" + lng + "}";
    }

    /** Corps {@code OperatorRideCreate} complet, sauf le mode de paiement. */
    private static String body(UUID estimateId) {
        return body(estimateId, "");
    }

    /** Corps {@code OperatorRideCreate} complet, suivi des champs {@code extra} (« ,"champ":valeur »). */
    private static String body(UUID estimateId, String extra) {
        return "{\"priceEstimateId\":\"" + estimateId + "\","
                + "\"customerPhone\":\"" + PHONE + "\","
                + "\"customerName\":\"" + CUSTOMER_NAME + "\","
                + "\"customerLanguage\":\"wo\","
                + "\"note\":\"" + NOTE + "\","
                + "\"pickup\":{\"point\":" + point(PICKUP_LAT, PICKUP_LNG) + ",\"label\":\"" + PICKUP_LABEL + "\"},"
                + "\"dropoff\":{\"point\":" + point(DROPOFF_LAT, DROPOFF_LNG) + ",\"label\":\"" + DROPOFF_LABEL
                + "\"}" + extra + "}";
    }

    /** Estimation demandée par la vraie route, par l'opérateur {@code author}, pour le numéro {@code phone}. */
    private String estimateFor(UUID author, String phone) throws Exception {
        String body = "{\"pickup\":" + point(PICKUP_LAT, PICKUP_LNG) + ",\"dropoff\":" + point(DROPOFF_LAT, DROPOFF_LNG)
                + ",\"customerPhone\":\"" + phone + "\"}";
        return as(author, post(ESTIMATES)
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
    }

    /** Estimation écrite directement, pour fixer ses heures (expressions SQL fixes de ce fichier). */
    private UUID insertEstimate(UUID author, String phone, String createdAt, String expiresAt) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.price_estimates (id, fare_id, price_xof, discount_xof, amount_due_xof, pickup,"
                        + " dropoff, created_by_user_id, created_by_role, customer_phone, created_at, expires_at)"
                        + " SELECT ?, id, price_xof, 0, price_xof, ST_SetSRID(ST_MakePoint(0.5, 0.5), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.5, 0.5), 4326)::geography, ?, 'OPERATOR', ?, " + createdAt + ", "
                        + expiresAt + " FROM fidju.fares WHERE effective_until IS NULL",
                id,
                author,
                phone);
        return id;
    }

    private static String bearer(UUID subject, String role) {
        String client = switch (role) {
            case "PASSENGER" -> "fidju-passenger-app";
            case "DRIVER" -> "fidju-driver-app";
            case "TABLET" -> "fidju-tablette-zg-001";
            default -> "fidju-backoffice";
        };
        return TestTokens.token(client, role).subject(subject.toString()).bearer();
    }

    private ResultActions as(UUID operatorId, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer(operatorId, "OPERATOR")));
    }

    private ResultActions create(UUID operatorId, UUID key, String body) throws Exception {
        return as(operatorId, post(OPERATOR_RIDES)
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
                .andExpect(jsonPath("$.title").value(org.hamcrest.Matchers.notNullValue()))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.notNullValue()));
    }

    /**
     * Attend que toutes les livraisons des événements de la course soient terminées : plus aucune ligne du registre de
     * publications ne la porte (mode de complétion par suppression), comme {@code OperatorDispatchApiIntegrationTests}.
     */
    private void awaitDelivered(String rideId) {
        await().atMost(DELIVERY_WAIT).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.event_publication WHERE serialized_event LIKE ?",
                        Integer.class,
                        "%" + rideId + "%"))
                .isZero());
    }

    private void assertRideCount(int expected) {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.rides", Integer.class)).isEqualTo(expected);
    }

    private void assertStoredResponseCount(int expected) {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.ride_idempotent_requests", Integer.class))
                .isEqualTo(expected);
    }
}
