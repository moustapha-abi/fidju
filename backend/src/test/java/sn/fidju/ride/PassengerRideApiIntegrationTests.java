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
import sn.fidju.TestTablets;
import sn.fidju.account.Role;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Course commandée depuis l'app passager ({@code createPassengerRide}, L1-RID-01, partie « cœur ») de bout en bout dans
 * le cœur : jetons signés localement et contrôles réels de la sécurité, contrôleur, idempotence, service, modules
 * Tarification (estimation demandée par la vraie route {@code createPriceEstimate}, avec et sans jeton) et Suivi (zone
 * de service), et vraie base PostgreSQL avec PostGIS (Testcontainers).
 *
 * <p>Chaque test part de tables de courses vides, avec une zone de service de test, et les laisse vides. Après la
 * validation de la création, le module {@code dispatch} prend le relais dans un autre fil (aucun paramètre de dispatch
 * saisi : bascule aussitôt en {@code DISPATCH_OPERATEUR}, ADR 0063, décision 5) : un test qui lit la course en base
 * attend la fin de cette livraison ({@link #awaitDelivered}), et chaque test attend la fin des livraisons avant de vider
 * les tables.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0 (golfe de Guinée), zone de
 * service carrée arbitraire, libellés inventés, identifiants de comptes tirés au hasard.
 */
@SpringBootTest(properties = {
    "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
    // Valeur d'essai des tests (aucune valeur décidée, issue #117), comme EstimateApiIntegrationTests.
    "fidju.pricing.estimate-validity=10m",
    // Estimation sans compte (anAnonymousEstimateIsRefused) : sans seuils, la route répond 401 (ADR 0063, question 51
    // du contrat). Limites d'essai propres aux tests, comme EstimateAnonymousApiIntegrationTests, pas des valeurs décidées.
    "fidju.anonymous-access.price-estimate.per-ip-limit=100000",
    "fidju.anonymous-access.price-estimate.per-ip-window=1h",
    "fidju.anonymous-access.price-estimate.global-limit=100000",
    "fidju.anonymous-access.price-estimate.global-window=1h"
})
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@RecordApplicationEvents
@ExtendWith(OutputCaptureExtension.class)
class PassengerRideApiIntegrationTests {

    private static final String RIDES = "/api/v1/rides";
    private static final String ESTIMATES = "/api/v1/pricing/estimates";
    private static final String KEY = "Idempotency-Key";
    private static final String UUID_V7 = "[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[0-9a-f]{4}-[0-9a-f]{12}";
    private static final String UTC_INSTANT = "\\d{4}-\\d{2}-\\d{2}T[0-9:.]+Z";

    /** Données de test fictives : carré arbitraire de 1 degré de côté autour de (0,5 ; 0,5). */
    private static final String TEST_SERVICE_SQUARE =
            "{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1,0],[1,1],[0,1],[0,0]]]}";

    /** Attente maximale de la fin d'une livraison asynchrone (écouteur de la bascule). */
    private static final Duration DELIVERY_WAIT = Duration.ofSeconds(20);

    /** Coordonnées et libellés fictifs et reconnaissables, cherchés dans les journaux. */
    private static final double PICKUP_LAT = 0.4242424242;
    private static final double PICKUP_LNG = 0.7373737373;
    private static final double DROPOFF_LAT = 0.5151515151;
    private static final double DROPOFF_LNG = 0.6262626262;
    private static final String PICKUP_LABEL = "Départ fictif de test";
    private static final String DROPOFF_LABEL = "Arrivée fictive de test";

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationEvents events;

    @Autowired
    private RideQueries rideQueries;

    private UUID passenger;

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
        passenger = UUID.randomUUID();
        TestTablets.ensureRoleTablet(jdbc);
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
        mvc.perform(post(RIDES)
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(UUID.randomUUID())))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        assertRideCount(0);
    }

    /** Seul PASSENGER commande une course ; tout autre rôle est refusé par le filtre, sans rien mémoriser. */
    @ParameterizedTest(name = "createPassengerRide en {0}")
    @MethodSource("allRoles")
    void onlyPassengersOrderRides(String role) throws Exception {
        var response = mvc.perform(post(RIDES)
                        .header(HttpHeaders.AUTHORIZATION, bearer(UUID.randomUUID(), role))
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(UUID.randomUUID())))
                .andReturn()
                .getResponse();

        String code = JsonPath.read(response.getContentAsString(), "$.code");
        if (role.equals("PASSENGER")) {
            // Estimation inconnue : la route est atteinte.
            assertThat(response.getStatus()).isEqualTo(404);
            assertThat(code).isEqualTo("RESOURCE_NOT_FOUND");
        } else {
            assertThat(response.getStatus()).as(role).isEqualTo(403);
            assertThat(code).isEqualTo("FORBIDDEN");
        }
        assertRideCount(0);
        assertStoredResponseCount(role.equals("PASSENGER") ? 1 : 0);
    }

    // ---------------------------------------------------------------- création nominale

    @Test
    void aRideIsRequestedThenSearchingWithTheEstimatePriceThenTakenOverByDispatch() throws Exception {
        String estimate = estimateFor(passenger);
        String estimateId = JsonPath.read(estimate, "$.id");
        long price = ((Number) JsonPath.read(estimate, "$.priceXof")).longValue();
        String fareId = JsonPath.read(estimate, "$.fareId");

        String created = create(passenger, UUID.randomUUID(), body(UUID.fromString(estimateId)))
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(header().doesNotExist(RideIdempotency.REPLAYED_HEADER))
                .andExpect(jsonPath("$.id").value(matchesPattern(UUID_V7)))
                .andExpect(jsonPath("$.origin").value("APP"))
                .andExpect(jsonPath("$.status").value("RECHERCHE"))
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.revision").value(2))
                .andExpect(jsonPath("$.passenger.id").value(passenger.toString()))
                .andExpect(jsonPath("$.passenger.displayName").value(nullValue()))
                .andExpect(jsonPath("$.passenger.phoneNumber").value(nullValue()))
                .andExpect(jsonPath("$.customerLanguage").value(nullValue()))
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
                .andExpect(jsonPath("$.paymentMethod").value("WAVE"))
                .andExpect(jsonPath("$.paymentStatus").value(nullValue()))
                .andExpect(jsonPath("$.createdAt").value(matchesPattern(UTC_INSTANT)))
                .andExpect(jsonPath("$.startedAt").value(nullValue()))
                .andReturn().getResponse().getContentAsString();
        // Montants en entiers JSON, jamais 500.0.
        assertThat(created).contains("\"announcedPriceXof\":" + price + ",", "\"amountDueXof\":" + price + ",");
        String rideId = JsonPath.read(created, "$.id");
        // Le dispatch existant prend le relais après la validation de la création, sans changement de ce module.
        awaitDelivered(rideId);

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT origin, status, version, revision, driver_id, vehicle_id, shift_id, fare_id::text AS fare,"
                        + " price_estimate_id::text AS estimate, passenger_id, customer_phone, customer_name,"
                        + " customer_language, driver_note, pickup_label, dropoff_label, payment_method,"
                        + " announced_price_xof, discount_xof, amount_due_xof, final_price_xof, paid_at,"
                        + " ST_SRID(pickup_point::geometry) AS srid FROM fidju.rides WHERE id = ?::uuid",
                rideId);
        assertThat(row.get("origin")).isEqualTo("APP");
        assertThat(row.get("status")).isEqualTo("DISPATCH_OPERATEUR");
        assertThat(row.get("version")).isEqualTo(3L);
        assertThat(row.get("revision")).isEqualTo(3L);
        assertThat(row.get("passenger_id")).isEqualTo(passenger);
        assertThat(row.get("driver_id")).isNull();
        assertThat(row.get("vehicle_id")).isNull();
        assertThat(row.get("shift_id")).isNull();
        assertThat(row.get("fare")).isEqualTo(fareId);
        assertThat(row.get("estimate")).isEqualTo(estimateId);
        assertThat(row.get("customer_phone")).isNull();
        assertThat(row.get("customer_name")).isNull();
        assertThat(row.get("customer_language")).isNull();
        assertThat(row.get("driver_note")).isNull();
        assertThat(row.get("pickup_label")).isEqualTo(PICKUP_LABEL);
        assertThat(row.get("dropoff_label")).isEqualTo(DROPOFF_LABEL);
        assertThat(row.get("payment_method")).isEqualTo("WAVE");
        assertThat(row.get("announced_price_xof")).isEqualTo(price);
        assertThat(row.get("amount_due_xof")).isEqualTo(price);
        // Le mode de paiement est une intention : rien n'est débité, aucun paiement n'existe (ADR 0009).
        assertThat(row.get("final_price_xof")).isNull();
        assertThat(row.get("paid_at")).isNull();
        assertThat(row.get("srid")).isEqualTo(4326);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.payments WHERE ride_id = ?::uuid", Integer.class, rideId))
                .isZero();

        // Journal : création par le passager, passage à RECHERCHE par le système, puis prise en relais du dispatch.
        List<Map<String, Object>> journal = jdbc.queryForList(
                "SELECT sequence, from_status, to_status, actor_user_id::text AS actor, actor_role, occurred_at,"
                        + " recorded_at FROM fidju.ride_events WHERE ride_id = ?::uuid ORDER BY sequence",
                rideId);
        assertThat(journal).hasSize(3);
        assertThat(journal.get(0)).containsEntry("sequence", 1L)
                .containsEntry("from_status", null)
                .containsEntry("to_status", "DEMANDEE")
                .containsEntry("actor", passenger.toString())
                .containsEntry("actor_role", "PASSENGER")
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

        // Un événement publié par transition de la création, avec le compte du passager et sans donnée personnelle.
        // ApplicationEvents ne relève que les événements du fil du test : pas celui de la bascule du dispatch.
        List<RideStatusChanged> published = events.stream(RideStatusChanged.class).toList();
        assertThat(published).hasSize(2);
        RideStatusChanged requested = published.get(0);
        assertThat(requested.rideId()).hasToString(rideId);
        assertThat(requested.version()).isEqualTo(1L);
        assertThat(requested.revision()).isEqualTo(1L);
        assertThat(requested.origin()).isEqualTo(RideOrigin.APP);
        assertThat(requested.fromStatus()).isNull();
        assertThat(requested.toStatus()).isEqualTo(RideStatus.DEMANDEE);
        assertThat(requested.actor()).isEqualTo(new RideStatusChanged.Actor(passenger, Role.PASSENGER));
        assertThat(requested.passengerId()).isEqualTo(passenger);
        assertThat(requested.driverId()).isNull();
        RideStatusChanged searching = published.get(1);
        assertThat(searching.version()).isEqualTo(2L);
        assertThat(searching.revision()).isEqualTo(2L);
        assertThat(searching.fromStatus()).isEqualTo(RideStatus.DEMANDEE);
        assertThat(searching.toStatus()).isEqualTo(RideStatus.RECHERCHE);
        assertThat(searching.actor()).isNull();
        assertThat(searching.passengerId()).isEqualTo(passenger);
        assertThat(searching.occurredAt()).isEqualTo(requested.occurredAt());
    }

    /** Le prix annoncé, la réduction et le montant dû sont ceux de l'estimation, pas le tarif relu. */
    @Test
    void thePriceTheDiscountAndTheAmountDueComeFromTheEstimate() throws Exception {
        UUID estimate = insertEstimate(passenger, "now()", "now() + interval '10 minutes'", 100);
        Map<String, Object> stored = jdbc.queryForMap(
                "SELECT price_xof, discount_xof, amount_due_xof FROM fidju.price_estimates WHERE id = ?", estimate);

        create(passenger, UUID.randomUUID(), body(estimate))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.announcedPriceXof").value(stored.get("price_xof")))
                .andExpect(jsonPath("$.discountXof").value(100))
                .andExpect(jsonPath("$.amountDueXof").value(stored.get("amount_due_xof")));

        assertThat(jdbc.queryForMap("SELECT announced_price_xof, discount_xof, amount_due_xof FROM fidju.rides"))
                .containsEntry("announced_price_xof", stored.get("price_xof"))
                .containsEntry("discount_xof", 100L)
                .containsEntry("amount_due_xof", stored.get("amount_due_xof"));
    }

    /** Le mode de paiement est une intention (ADR 0009) : CASH et WAVE acceptés, Orange Money au lot 2. */
    @ParameterizedTest(name = "{0} → {1}")
    @CsvSource({"CASH,201,", "WAVE,201,", "ORANGE_MONEY,422,PAYMENT_PROVIDER_NOT_AVAILABLE"})
    void thePaymentMethodIsAnIntention(String method, int expected, String code) throws Exception {
        String estimateId = JsonPath.read(estimateFor(passenger), "$.id");
        String body = body(UUID.fromString(estimateId), method);

        ResultActions result = create(passenger, UUID.randomUUID(), body);
        if (expected == 201) {
            result.andExpect(status().isCreated()).andExpect(jsonPath("$.paymentMethod").value(method));
            assertRideCount(1);
        } else {
            expectProblem(result, expected, code);
            assertRideCount(0);
            assertStoredResponseCount(1);
        }
        // Rien n'est débité à la commande.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.payments", Integer.class)).isZero();
    }

    /** Le contrat ne lie pas le départ à la zone de service : seule la destination est contrôlée (ADR 0061, déc. 4). */
    @Test
    void aPickupOutsideTheServiceAreaIsNotRefused() throws Exception {
        String estimateId = JsonPath.read(estimateFor(passenger), "$.id");
        String outsidePickup = body(UUID.fromString(estimateId)).replace(String.valueOf(PICKUP_LAT), "1.4242424242");

        create(passenger, UUID.randomUUID(), outsidePickup).andExpect(status().isCreated());

        assertRideCount(1);
    }

    // ---------------------------------------------------------------- estimation refusée

    @Test
    void anExpiredEstimateIsRefused() throws Exception {
        UUID estimate = insertEstimate(passenger, "now() - interval '20 minutes'", "now() - interval '1 second'", 0);

        expectProblem(create(passenger, UUID.randomUUID(), body(estimate)), 422, "ESTIMATE_EXPIRED");

        assertRideCount(0);
        assertThat(events.stream(RideStatusChanged.class)).isEmpty();
    }

    @Test
    void anUnknownEstimateIsRefused() throws Exception {
        expectProblem(create(passenger, UUID.randomUUID(), body(UUID.randomUUID())), 404, "RESOURCE_NOT_FOUND");

        assertRideCount(0);
    }

    @Test
    void anEstimateOfAnotherAccountIsRefusedWhateverItsRole() throws Exception {
        String otherPassenger = JsonPath.read(estimateFor(UUID.randomUUID()), "$.id");
        String operator = JsonPath.read(
                estimateAs(UUID.randomUUID(), "OPERATOR", ",\"customerPhone\":\"+221700000001\""), "$.id");

        expectProblem(create(passenger, UUID.randomUUID(), body(UUID.fromString(otherPassenger))), 404,
                "RESOURCE_NOT_FOUND");
        expectProblem(create(passenger, UUID.randomUUID(), body(UUID.fromString(operator))), 404,
                "RESOURCE_NOT_FOUND");

        assertRideCount(0);
    }

    /** Une estimation anonyme (createPriceEstimate sans jeton) n'est pas enregistrée : jamais reprise (ADR 0061, déc. 3). */
    @Test
    void anAnonymousEstimateIsRefused() throws Exception {
        String anonymous = mvc.perform(post(ESTIMATES)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(estimateBody("")))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String anonymousId = JsonPath.read(anonymous, "$.id");

        expectProblem(create(passenger, UUID.randomUUID(), body(UUID.fromString(anonymousId))), 404,
                "RESOURCE_NOT_FOUND");

        assertRideCount(0);
    }

    // ---------------------------------------------------------------- destination hors zone

    /** ADR 0061, décision 4 : aucune course, aucune transition ; le refus est mémorisé avec la clé et rejoué. */
    @Test
    void aDropoffOutsideTheServiceAreaIsRefusedAndTheRefusalIsStored() throws Exception {
        String estimateId = JsonPath.read(estimateFor(passenger), "$.id");
        String outside = body(UUID.fromString(estimateId)).replace(String.valueOf(DROPOFF_LAT), "1.4646464646");
        UUID key = UUID.randomUUID();

        expectProblem(create(passenger, key, outside), 422, "OUTSIDE_SERVICE_AREA");

        assertRideCount(0);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.ride_events", Integer.class)).isZero();
        assertThat(events.stream(RideStatusChanged.class)).isEmpty();
        assertStoredResponseCount(1);
        assertThat(jdbc.queryForObject(
                        "SELECT response_status FROM fidju.ride_idempotent_requests WHERE idempotency_key = ?",
                        Integer.class,
                        key))
                .isEqualTo(422);

        // Même clé, même corps : le refus d'origine, rejoué.
        expectProblem(create(passenger, key, outside), 422, "OUTSIDE_SERVICE_AREA")
                .andExpect(header().string(RideIdempotency.REPLAYED_HEADER, "true"));
        assertStoredResponseCount(1);
        assertRideCount(0);
    }

    // ---------------------------------------------------------------- corps invalide

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
        "sans mode de paiement|,\"paymentMethod\":\"WAVE\"|''|paymentMethod",
        "mode inconnu|\"WAVE\"|\"CARTE\"|paymentMethod",
        "départ sans point|\"pickup\":{\"point\"|\"pickup\":{\"pas-un-point\"|pickup.point",
        "latitude invalide|0.4242424242|91.4242424242|pickup.point.lat",
    })
    void anInvalidBodyIsRefusedOnItsField(String name, String from, String to, String field) throws Exception {
        String estimateId = JsonPath.read(estimateFor(passenger), "$.id");
        String body = body(UUID.fromString(estimateId)).replace(from, to);

        expectProblem(create(passenger, UUID.randomUUID(), body), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value(field));

        assertRideCount(0);
        assertStoredResponseCount(0);
    }

    @Test
    void aMissingDropoffOrEstimateIsRefused() throws Exception {
        String estimateId = JsonPath.read(estimateFor(passenger), "$.id");
        String noDropoff = "{\"priceEstimateId\":\"" + estimateId + "\",\"paymentMethod\":\"CASH\","
                + "\"pickup\":{\"point\":" + point(PICKUP_LAT, PICKUP_LNG) + "}}";
        String noEstimate = "{\"paymentMethod\":\"CASH\",\"pickup\":{\"point\":" + point(PICKUP_LAT, PICKUP_LNG)
                + "},\"dropoff\":{\"point\":" + point(DROPOFF_LAT, DROPOFF_LNG) + "}}";

        expectProblem(create(passenger, UUID.randomUUID(), noDropoff), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("dropoff"));
        expectProblem(create(passenger, UUID.randomUUID(), noEstimate), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("priceEstimateId"));
        assertRideCount(0);
    }

    @Test
    void aTooLongLabelIsRefusedAndOneAtTheLimitIsAccepted() throws Exception {
        String estimateId = JsonPath.read(estimateFor(passenger), "$.id");
        String base = body(UUID.fromString(estimateId));

        expectProblem(create(passenger, UUID.randomUUID(), base.replace(PICKUP_LABEL, "l".repeat(201))), 400,
                        "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("pickup.label"));
        create(passenger, UUID.randomUUID(), base.replace(PICKUP_LABEL, "é".repeat(200)))
                .andExpect(status().isCreated());
    }

    @Test
    void theIdempotencyKeyIsRequiredAndMustBeAUuid() throws Exception {
        String body = body(UUID.randomUUID());

        expectProblem(
                as(passenger, post(RIDES).contentType(MediaType.APPLICATION_JSON).content(body)),
                400,
                "IDEMPOTENCY_KEY_MISSING");
        expectProblem(
                as(passenger, post(RIDES)
                        .header(KEY, "pas-un-uuid")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)),
                400,
                "VALIDATION_ERROR");
        assertRideCount(0);
        assertStoredResponseCount(0);
    }

    // ---------------------------------------------------------------- idempotence

    @Test
    void replayingTheSameRequestReturnsTheSameRideWithoutADuplicate() throws Exception {
        String estimateId = JsonPath.read(estimateFor(passenger), "$.id");
        UUID key = UUID.randomUUID();
        String body = body(UUID.fromString(estimateId));

        String first = create(passenger, key, body).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String replay = create(passenger, key, body)
                .andExpect(status().isCreated())
                .andExpect(header().string(RideIdempotency.REPLAYED_HEADER, "true"))
                .andReturn().getResponse().getContentAsString();

        assertThat(JSON.readTree(replay)).isEqualTo(JSON.readTree(first));
        assertRideCount(1);
        // Création, RECHERCHE, puis une seule prise en relais du dispatch : le rejeu ne crée ni course ni transition.
        awaitDelivered(JsonPath.read(first, "$.id"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.ride_events", Integer.class)).isEqualTo(3);
        assertThat(events.stream(RideStatusChanged.class)).hasSize(2);

        // Même clé, autre corps : règle d'idempotence du module, rien n'est traité.
        expectProblem(create(passenger, key, body.replace("\"WAVE\"", "\"CASH\"")), 422, "IDEMPOTENCY_KEY_REUSED");
        assertRideCount(1);
    }

    @Test
    void twoPassengersMayUseTheSameKey() throws Exception {
        UUID other = UUID.randomUUID();
        String mine = JsonPath.read(estimateFor(passenger), "$.id");
        String theirs = JsonPath.read(estimateFor(other), "$.id");
        UUID key = UUID.randomUUID();

        create(passenger, key, body(UUID.fromString(mine))).andExpect(status().isCreated());
        create(other, key, body(UUID.fromString(theirs)))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist(RideIdempotency.REPLAYED_HEADER));

        assertRideCount(2);
    }

    // ---------------------------------------------------------------- lecture par les autres modules

    /** {@code RideQueries.findParties} et la liste des courses non payées rendent le compte, plus {@code null}. */
    @Test
    void thePublicQueriesReturnThePassengerAccount() throws Exception {
        String estimateId = JsonPath.read(estimateFor(passenger), "$.id");
        String created = create(passenger, UUID.randomUUID(), body(UUID.fromString(estimateId)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        UUID rideId = UUID.fromString(JsonPath.read(created, "$.id"));
        awaitDelivered(rideId.toString());

        assertThat(rideQueries.findParties(rideId).orElseThrow().passengerId()).isEqualTo(passenger);

        jdbc.update(
                "UPDATE fidju.rides SET status = 'TERMINEE', version = version + 1, revision = revision + 1"
                        + " WHERE id = ?",
                rideId);
        List<RideQueries.UnpaidRide> unpaid = rideQueries.findUnpaidRides(RideQueries.UnpaidRideCriteria.none(), null, 10);
        assertThat(unpaid).hasSize(1);
        assertThat(unpaid.get(0).rideId()).isEqualTo(rideId);
        assertThat(unpaid.get(0).ride().path("passenger").path("id").asText()).isEqualTo(passenger.toString());
        assertThat(unpaid.get(0).ride().path("passenger").path("displayName").isNull()).isTrue();
        assertThat(unpaid.get(0).ride().path("passenger").path("phoneNumber").isNull()).isTrue();
    }

    // ---------------------------------------------------------------- journaux

    @Test
    void noPlaceNorPersonalDataReachesTheLogs(CapturedOutput output) throws Exception {
        String estimateId = JsonPath.read(estimateFor(passenger), "$.id");
        String body = body(UUID.fromString(estimateId));

        String created = create(passenger, UUID.randomUUID(), body).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        expectProblem(create(passenger, UUID.randomUUID(), body.replace("0.5151515151", "1.5151515151")), 422,
                "OUTSIDE_SERVICE_AREA");
        expectProblem(create(passenger, UUID.randomUUID(), body.replace(estimateId, UUID.randomUUID().toString())),
                404, "RESOURCE_NOT_FOUND");

        String rideId = JsonPath.read(created, "$.id");
        assertThat(output.getAll()).contains("Course " + rideId + " commandée par le passager " + passenger);
        for (String secret : List.of("0.4242424242", "0.7373737373", "0.5151515151", "0.6262626262", "1.5151515151",
                PICKUP_LABEL, DROPOFF_LABEL)) {
            assertThat(output.getAll()).as("journaux").doesNotContain(secret);
        }
    }

    // ---------------------------------------------------------------- outils

    private static String point(double lat, double lng) {
        return "{\"lat\":" + lat + ",\"lng\":" + lng + "}";
    }

    /** Corps {@code PassengerRideCreate} complet, payé par Wave. */
    private static String body(UUID estimateId) {
        return body(estimateId, "WAVE");
    }

    private static String body(UUID estimateId, String paymentMethod) {
        return "{\"priceEstimateId\":\"" + estimateId + "\","
                + "\"pickup\":{\"point\":" + point(PICKUP_LAT, PICKUP_LNG) + ",\"label\":\"" + PICKUP_LABEL + "\"},"
                + "\"dropoff\":{\"point\":" + point(DROPOFF_LAT, DROPOFF_LNG) + ",\"label\":\"" + DROPOFF_LABEL
                + "\"},\"paymentMethod\":\"" + paymentMethod + "\"}";
    }

    private static String estimateBody(String extra) {
        return "{\"pickup\":" + point(PICKUP_LAT, PICKUP_LNG) + ",\"dropoff\":" + point(DROPOFF_LAT, DROPOFF_LNG)
                + extra + "}";
    }

    /** Estimation demandée par la vraie route, avec le jeton du passager {@code author}. */
    private String estimateFor(UUID author) throws Exception {
        return estimateAs(author, "PASSENGER", "");
    }

    private String estimateAs(UUID author, String role, String extra) throws Exception {
        return mvc.perform(post(ESTIMATES)
                        .header(HttpHeaders.AUTHORIZATION, bearer(author, role))
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(estimateBody(extra)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
    }

    /** Estimation écrite directement, pour fixer ses heures et sa réduction (expressions SQL fixes de ce fichier). */
    private UUID insertEstimate(UUID author, String createdAt, String expiresAt, long discount) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.price_estimates (id, fare_id, price_xof, discount_xof, amount_due_xof, pickup,"
                        + " dropoff, created_by_user_id, created_by_role, customer_phone, created_at, expires_at)"
                        + " SELECT ?, id, price_xof, ?, price_xof - ?, ST_SetSRID(ST_MakePoint(0.5, 0.5), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.5, 0.5), 4326)::geography, ?, 'PASSENGER', NULL, " + createdAt
                        + ", " + expiresAt + " FROM fidju.fares WHERE effective_until IS NULL",
                id,
                discount,
                discount,
                author);
        return id;
    }

    private static String bearer(UUID subject, String role) {
        return TestTokens.tokenFor(role).subject(subject.toString()).bearer();
    }

    private ResultActions as(UUID passengerId, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer(passengerId, "PASSENGER")));
    }

    private ResultActions create(UUID passengerId, UUID key, String body) throws Exception {
        return as(passengerId, post(RIDES)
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
     * publications ne la porte (mode de complétion par suppression), comme {@code OperatorRideApiIntegrationTests}.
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
