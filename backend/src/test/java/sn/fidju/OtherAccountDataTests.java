package sn.fidju;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import com.jayway.jsonpath.JsonPath;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.yaml.snakeyaml.Yaml;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Données d'autrui (story L1-SEC-01, partie 2, première livraison) : pour chaque route du contrat qui prend un
 * identifiant et qui est ouverte au passager, au chauffeur ou à la tablette, un autre compte vise l'objet de la
 * victime. La réponse est celle du contrat, sans donnée de la victime dans le corps ni dans les journaux, et rien n'est
 * écrit. La même requête faite ensuite par le propriétaire n'est pas refusée : le refus vient bien de la propriété.
 *
 * <p>{@link #everyIdentifierRouteOfTheContractHasACase} fait échouer la CI quand le contrat gagne une route à
 * identifiant ouverte à l'un de ces rôles sans cas ici.
 *
 * <p><strong>Hors de cette classe</strong> : les abonnements WebSocket (STOMP sous {@code /ws}) au sujet de la course
 * d'autrui (partie suivante de la story) et les routes du personnel.
 *
 * <p>Comptes, coordonnées et libellés fictifs, base jetable.
 */
@SpringBootTest(properties = {
    "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
    "fidju.pricing.estimate-validity=10m",
    "fidju.payment.wave-qr.enabled=true",
    "fidju.dispatch.offer-expiry.interval=1h"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class OtherAccountDataTests {

    private static final String API = "/api/v1";
    // Les tests tournent depuis backend/ (répertoire de travail de Maven Surefire).
    private static final Path CONTRACT = Path.of("..", "docs", "api", "openapi.yaml");
    private static final Set<String> HTTP_METHODS = Set.of("get", "put", "post", "delete", "patch");
    private static final Set<String> INTRUDER_ROLES = Set.of("PASSENGER", "DRIVER", "TABLET");

    /** Identifiants de référentiels communs à tous les comptes : ils ne désignent l'objet de personne. */
    private static final Set<String> SHARED_IDENTIFIERS = Set.of("landmarkId");

    /** Routes à identifiant sans cas, avec leur motif. */
    private static final Map<String, String> EXCLUDED =
            Map.of("GET /api/v1/zones/{zoneId}", "référentiel commun : une zone n'appartient à aucun compte");

    /** Routes du contrat pas encore servies par le cœur : leur mise en service impose un cas. */
    private static final Set<String> NOT_SERVED = Set.of("PUT /api/v1/rides/{rideId}/payment-method");

    private static final String HELD_ACTIONS = "PUT /api/v1/tracking/held-driver-actions";

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-000000000be1");
    private static final UUID V2 = UUID.fromString("0190d0a0-0000-7000-8000-000000000be2");
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-000000000bf1");
    private static final UUID T2 = UUID.fromString("0190d0a0-0000-7000-8000-000000000bf2");

    /** Données de la victime, reconnaissables, cherchées dans les réponses et les journaux. */
    private static final String PHONE = "+221700000097";
    private static final String CUSTOMER_NAME = "Cliente Fictive Autrui";
    private static final String PICKUP_LABEL = "Depart fictif autrui";
    private static final String DROPOFF_LABEL = "Arrivee fictive autrui";
    private static final String PUSH_TOKEN = "jeton-fcm-fictif-autrui";
    private static final String PICKUP_LAT = "0.2171717171";
    private static final String PICKUP_LNG = "0.1313131313";
    private static final String DROPOFF_LAT = "0.4171717171";
    private static final String DROPOFF_LNG = "0.3131313131";

    /** Tables métier dont le contenu ne doit pas changer sous un appel refusé. */
    private static final List<String> WATCHED_TABLES = List.of(
            "rides", "ride_events", "payments", "shifts", "cash_handovers", "dispatch_offers", "alerts", "ratings",
            "ride_reports", "ride_share_links", "price_estimates", "push_devices", "vehicle_positions",
            "payment_receipts", "payment_receipt_sms_dispatches");

    /** Tables vidées avant et après chaque test, dans l'ordre des clés étrangères. */
    private static final List<String> EMPTIED_TABLES = List.of(
            "alerts", "ratings", "ride_reports", "safety_idempotent_requests", "payment_idempotent_requests",
            "payment_receipt_sms_dispatches", "payment_receipts", "payments", "dispatch_offers",
            "dispatch_idempotent_requests", "ride_share_links", "ride_events", "rides", "ride_idempotent_requests",
            "price_estimates", "pricing_idempotent_requests", "vehicle_positions", "tracking_idempotent_requests",
            "held_action_expired_totals", "held_action_tablet_reports", "cash_handover_access_traces",
            "cash_handover_validations", "cash_handovers", "driver_idempotent_requests", "planned_shift_changes",
            "planned_shifts", "shifts", "maintenance_records", "maintenance_plans", "tablets", "odometer_readings",
            "vehicles", "push_devices", "notification_idempotent_requests");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private RequestMappingHandlerMapping requestMappingHandlerMapping;

    private UUID driver;
    private UUID otherDriver;
    private UUID passenger;
    private UUID otherPassenger;
    private UUID shift;

    /** Identifiants des objets de la victime créés par le cas en cours. */
    private final List<String> victimObjects = new ArrayList<>();

    @BeforeEach
    void aVictimAndAnotherAccount() {
        emptyTables();
        insertVehicle(V1, "ZG-971");
        insertVehicle(V2, "ZG-972");
        TestTablets.insert(jdbc, T1, V1);
        TestTablets.insert(jdbc, T2, V2);
        TestTablets.ensureRoleTablet(jdbc);
        driver = UUID.randomUUID();
        otherDriver = UUID.randomUUID();
        passenger = UUID.randomUUID();
        otherPassenger = UUID.randomUUID();
        shift = insertOpenShift(driver, V1);
        insertOpenShift(otherDriver, V2);
        jdbc.update("DELETE FROM fidju.zones");
        jdbc.update("INSERT INTO fidju.zones (id, name, type, geometry, created_at, updated_at) VALUES (?,"
                + " 'Zone de test fictive', 'SERVICE', ST_SetSRID(ST_GeomFromGeoJSON('{\"type\":\"Polygon\","
                + "\"coordinates\":[[[0,0],[1,0],[1,1],[0,1],[0,0]]]}'), 4326)::geography, now(), now())",
                UUID.randomUUID());
        victimObjects.clear();
    }

    @AfterEach
    void leaveNothing() {
        // Les écouteurs des transitions faites par le témoin tournent dans un autre fil : ils finissent avant qu'on vide.
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.event_publication p WHERE EXISTS (SELECT 1 FROM fidju.rides r"
                                + " WHERE p.serialized_event LIKE '%' || r.id::text || '%')",
                        Integer.class))
                .isZero());
        emptyTables();
        jdbc.update("DELETE FROM fidju.zones");
    }

    // ---------------------------------------------------------------- les cas

    /** Requête visant l'objet de la victime ; {@code body} à {@code null} : aucun corps. */
    private record Target(String uri, String body) {}

    private enum Expected {
        /** 404 {@code RESOURCE_NOT_FOUND}. */
        NOT_FOUND,
        /** 200 et une page vide : filtre d'une liste, l'objet n'est pas désigné par le chemin. */
        EMPTY_PAGE,
        /** 409 {@code PUSH_DEVICE_OWNED_BY_ANOTHER_ACCOUNT} (contrat, registerPushDevice). */
        OWNED_BY_OTHER,
        /** 204 sans effet (contrat, unregisterPushDevice). */
        NO_EFFECT,
        /** 403 {@code FORBIDDEN} : la tablette n'envoie pas de positions pendant le pilote (ADR 0065). */
        FORBIDDEN
    }

    private record Case(
            String route, String role, Expected expected, Function<OtherAccountDataTests, Target> victim) {

        @Override
        public String toString() {
            return role + " " + route;
        }
    }

    private static List<Case> cases() {
        List<Case> cases = new ArrayList<>();

        // Courses : lecture.
        for (String role : List.of("PASSENGER", "DRIVER")) {
            cases.add(notFound("GET /api/v1/rides/{rideId}", role,
                    t -> t.get("/rides/" + t.ride(role, "EN_COURSE"))));
            cases.add(notFound("GET /api/v1/rides/{rideId}/events", role,
                    t -> t.get("/rides/" + t.ride(role, "EN_COURSE") + "/events")));
            cases.add(notFound("GET /api/v1/rides/{rideId}/payments", role,
                    t -> t.get("/rides/" + t.paidRide(role) + "/payments")));
            cases.add(notFound("GET /api/v1/payments/{paymentId}", role,
                    t -> t.get("/payments/" + t.payment(t.paidRide(role)))));
            cases.add(notFound("POST /api/v1/rides/{rideId}/cancel", role,
                    t -> t.on("/rides/" + t.ride(role, "ACCEPTEE") + "/cancel", "{\"reason\":\"Motif fictif\"}")));
            cases.add(new Case("GET /api/v1/rides", role, Expected.EMPTY_PAGE, t -> {
                t.ride(role, "EN_COURSE");
                return t.get("/rides?driverId=" + t.driver + "&vehicleId=" + V1 + "&shiftId=" + t.shift);
            }));

            // Sécurité.
            cases.add(notFound("POST /api/v1/safety/alerts", role,
                    t -> t.on("/safety/alerts", "{\"rideId\":\"" + t.ride(role, "EN_COURSE") + "\"}")));
            cases.add(notFound("POST /api/v1/safety/ratings", role,
                    t -> t.on("/safety/ratings", "{\"rideId\":\"" + t.ride(role, "TERMINEE") + "\",\"score\":5}")));
            cases.add(notFound("POST /api/v1/safety/reports", role, t -> t.on("/safety/reports",
                    "{\"rideId\":\"" + t.ride(role, "TERMINEE") + "\",\"description\":\"Signalement fictif\"}")));

            // Installations push : les réponses du contrat ne sont ni 403 ni 404.
            cases.add(new Case("PUT /api/v1/notifications/devices/{installationId}", role, Expected.OWNED_BY_OTHER,
                    t -> t.on("/notifications/devices/" + t.installation(role), "{\"platform\":\"ANDROID\",\"app\":\""
                            + role + "\",\"pushToken\":\"jeton-fcm-fictif-intrus\"}")));
            cases.add(new Case("DELETE /api/v1/notifications/devices/{installationId}", role, Expected.NO_EFFECT,
                    t -> t.get("/notifications/devices/" + t.installation(role))));
        }

        // Passager seul.
        cases.add(notFound("GET /api/v1/rides/{rideId}/receipt", "PASSENGER",
                t -> t.get("/rides/" + t.paidRide("PASSENGER") + "/receipt")));
        cases.add(notFound("POST /api/v1/rides/{rideId}/receipt/sms", "PASSENGER",
                t -> t.get("/rides/" + t.paidRide("PASSENGER") + "/receipt/sms")));
        cases.add(notFound("POST /api/v1/rides/{rideId}/share-links", "PASSENGER",
                t -> t.get("/rides/" + t.ride("PASSENGER", "ACCEPTEE") + "/share-links")));
        cases.add(notFound("POST /api/v1/payments/mobile-money", "PASSENGER", t -> t.on("/payments/mobile-money",
                "{\"rideId\":\"" + t.ride("PASSENGER", "TERMINEE") + "\",\"provider\":\"WAVE\"}")));
        cases.add(notFound("POST /api/v1/rides", "PASSENGER", t -> t.on("/rides", "{\"priceEstimateId\":\""
                + t.estimate() + "\",\"pickup\":" + place(PICKUP_LAT, PICKUP_LNG) + ",\"dropoff\":"
                + place(DROPOFF_LAT, DROPOFF_LNG) + ",\"paymentMethod\":\"CASH\"}")));

        // Chauffeur seul : service et caisse.
        cases.add(notFound("POST /api/v1/driver/shifts/{shiftId}/close", "DRIVER",
                t -> t.on("/driver/shifts/" + t.shift + "/close", "{\"endOdometerKm\":1010}")));
        cases.add(notFound("GET /api/v1/shifts/{shiftId}/summary", "DRIVER",
                t -> t.get("/shifts/" + t.shift + "/summary")));
        cases.add(notFound("GET /api/v1/cash-handovers/{cashHandoverId}", "DRIVER",
                t -> t.get("/cash-handovers/" + t.cashHandover())));
        cases.add(new Case("GET /api/v1/cash-handovers", "DRIVER", Expected.EMPTY_PAGE, t -> {
            t.cashHandover();
            return t.get("/cash-handovers?driverId=" + t.driver);
        }));
        cases.add(notFound("POST /api/v1/tracking/positions", "DRIVER", t -> t.positions()));
        cases.add(new Case("POST /api/v1/tracking/positions", "TABLET", Expected.FORBIDDEN, t -> t.positions()));

        // Chauffeur seul : déroulé de la course, propositions et encaissement.
        cases.add(notFound("POST /api/v1/rides/{rideId}/arrive", "DRIVER",
                t -> t.on("/rides/" + t.ride("DRIVER", "ACCEPTEE") + "/arrive", "{}")));
        cases.add(notFound("POST /api/v1/rides/{rideId}/start", "DRIVER",
                t -> t.on("/rides/" + t.ride("DRIVER", "SUR_PLACE") + "/start", "{}")));
        cases.add(notFound("PUT /api/v1/rides/{rideId}/dropoff", "DRIVER", t -> t.on(
                "/rides/" + t.ride("DRIVER", "EN_COURSE") + "/dropoff",
                "{\"dropoff\":" + place(DROPOFF_LAT, DROPOFF_LNG) + "}")));
        cases.add(notFound("POST /api/v1/rides/{rideId}/complete", "DRIVER",
                t -> t.on("/rides/" + t.ride("DRIVER", "EN_COURSE") + "/complete", "{}")));
        cases.add(notFound("POST /api/v1/dispatch/offers/{offerId}/accept", "DRIVER",
                t -> t.get("/dispatch/offers/" + t.offer() + "/accept")));
        cases.add(notFound("POST /api/v1/dispatch/offers/{offerId}/decline", "DRIVER",
                t -> t.get("/dispatch/offers/" + t.offer() + "/decline")));
        cases.add(notFound("POST /api/v1/payments/cash", "DRIVER", t -> t.on("/payments/cash",
                "{\"rideId\":\"" + t.ride("DRIVER", "TERMINEE") + "\",\"amountXof\":500}")));
        cases.add(notFound("POST /api/v1/rides/{rideId}/payments/wave-qr", "DRIVER", t -> t.on(
                "/rides/" + t.ride("DRIVER", "TERMINEE") + "/payments/wave-qr",
                "{\"amountXof\":500,\"occurredAt\":\"" + Instant.now() + "\"}")));
        return cases;
    }

    private static Case notFound(String route, String role, Function<OtherAccountDataTests, Target> victim) {
        return new Case(route, role, Expected.NOT_FOUND, victim);
    }

    static Stream<Case> allCases() {
        return cases().stream();
    }

    static Stream<Case> driverCases() {
        return cases().stream().filter(c -> c.role().equals("DRIVER"));
    }

    // ---------------------------------------------------------------- les appels

    /** L'autre compte, depuis son propre appareil (le chauffeur : la tablette de son véhicule). */
    @ParameterizedTest(name = "{0}")
    @MethodSource("allCases")
    void anotherAccountGetsNothing(Case c, CapturedOutput output) throws Exception {
        assertRefusedThenAllowedToTheOwner(c, T2, output);
    }

    /** Un autre chauffeur connecté sur la tablette de la victime : le véhicule concorde, seul le compte diffère. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("driverCases")
    void anotherDriverOnTheVictimsTabletGetsNothing(Case c, CapturedOutput output) throws Exception {
        assertRefusedThenAllowedToTheOwner(c, T1, output);
    }

    /**
     * {@code reportHeldDriverActions} : le contrat ignore sans refus un service qui n'est pas celui du chauffeur
     * nommé. La tablette nomme un autre chauffeur avec le service de la victime : rien de la victime n'est rendu,
     * et aucune alerte ne rattache ce service.
     */
    @Test
    void aHeldActionsReportDoesNotReachTheShiftOfAnotherDriver(CapturedOutput output) throws Exception {
        insertDriverAccount(otherDriver);
        String now = Instant.now().toString();
        String body = "{\"reportedAt\":\"" + now + "\",\"countersStartedAt\":\"" + now + "\",\"drivers\":[{"
                + "\"driverId\":\"" + otherDriver + "\",\"shiftId\":\"" + shift + "\",\"heldActions\":[{\"type\":"
                + "\"OTHER\",\"count\":1}],\"oldestHeldAt\":\"" + now + "\",\"expiredActionTotals\":[]}]}";
        String[] parts = HELD_ACTIONS.split(" ");
        int start = output.getAll().length();

        MockHttpServletResponse response = send(
                HttpMethod.valueOf(parts[0]),
                new Target(parts[1], body),
                TestTokens.tabletAccount(T2).subject(UUID.randomUUID().toString()).bearer());

        try {
            assertThat(response.getStatus()).isEqualTo(204);
            assertThat(response.getContentAsString()).isEmpty();
            assertThat(output.getAll().substring(start)).doesNotContain(driver.toString());
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM fidju.alerts WHERE shift_id = ?", Integer.class, shift))
                    .isZero();
        } finally {
            jdbc.update("DELETE FROM fidju.alerts");
            jdbc.update("DELETE FROM fidju.user_driver_profiles WHERE user_id = ?", otherDriver);
            jdbc.update("DELETE FROM fidju.users WHERE id = ?", otherDriver);
        }
    }

    private void assertRefusedThenAllowedToTheOwner(Case c, UUID intruderTablet, CapturedOutput output)
            throws Exception {
        HttpMethod method = HttpMethod.valueOf(c.route().split(" ")[0]);
        Target target = c.victim().apply(this);
        String before = snapshot();
        int start = output.getAll().length();

        MockHttpServletResponse response = send(method, target, intruder(c.role(), intruderTablet));

        String body = response.getContentAsString(StandardCharsets.UTF_8);
        String logs = output.getAll().substring(start);
        switch (c.expected()) {
            case NOT_FOUND -> assertProblem(response, body, 404, "RESOURCE_NOT_FOUND");
            case OWNED_BY_OTHER -> assertProblem(response, body, 409, "PUSH_DEVICE_OWNED_BY_ANOTHER_ACCOUNT");
            case FORBIDDEN -> assertProblem(response, body, 403, "FORBIDDEN");
            case NO_EFFECT -> {
                assertThat(response.getStatus()).isEqualTo(204);
                assertThat(body).isEmpty();
            }
            case EMPTY_PAGE -> {
                assertThat(response.getStatus()).as(body).isEqualTo(200);
                assertThat(JsonPath.<List<Object>>read(body, "$.items")).isEmpty();
            }
        }
        for (String secret : victimData(target)) {
            assertThat(body).as("corps de la réponse").doesNotContain(secret);
            assertThat(logs).as("journaux").doesNotContain(secret);
        }
        assertThat(snapshot()).as("aucune écriture").isEqualTo(before);

        if (c.expected() != Expected.FORBIDDEN) {
            // Témoin : la même cible existe et son propriétaire n'est pas refusé.
            MockHttpServletResponse owner = send(method, target, owner(c.role()));
            assertThat(owner.getStatus())
                    .as("propriétaire : " + owner.getContentAsString(StandardCharsets.UTF_8))
                    .isNotIn(401, 403, 404)
                    .isLessThan(500);
            if (c.expected() == Expected.EMPTY_PAGE) {
                assertThat(JsonPath.<List<Object>>read(owner.getContentAsString(), "$.items")).isNotEmpty();
            }
        }
    }

    private static void assertProblem(MockHttpServletResponse response, String body, int status, String code) {
        assertThat(response.getStatus()).as(body).isEqualTo(status);
        assertThat(JsonPath.<String>read(body, "$.code")).isEqualTo(code);
    }

    /** Données de la victime, moins celles que la requête envoie elle-même (reprises dans {@code instance}). */
    private Set<String> victimData(Target target) {
        Set<String> data = new LinkedHashSet<>(List.of(
                driver.toString(), passenger.toString(), shift.toString(), PHONE, CUSTOMER_NAME, PICKUP_LABEL,
                DROPOFF_LABEL, PUSH_TOKEN, "ZG-971", PICKUP_LAT, PICKUP_LNG, DROPOFF_LAT, DROPOFF_LNG));
        data.addAll(victimObjects);
        String sent = target.uri() + (target.body() == null ? "" : target.body());
        data.removeIf(sent::contains);
        return data;
    }

    private MockHttpServletResponse send(HttpMethod method, Target target, String authorization) throws Exception {
        MockHttpServletRequestBuilder builder = request(method, java.net.URI.create(target.uri()))
                .header(HttpHeaders.AUTHORIZATION, authorization)
                .header("Idempotency-Key", UUID.randomUUID().toString());
        if (target.body() != null) {
            builder.contentType(MediaType.APPLICATION_JSON).content(target.body());
        }
        return mvc.perform(builder).andReturn().getResponse();
    }

    private String intruder(String role, UUID tablet) {
        return switch (role) {
            case "PASSENGER" -> TestTokens.tokenFor(role).subject(otherPassenger.toString()).bearer();
            case "DRIVER" -> TestTokens.driverOn(tablet).subject(otherDriver.toString()).bearer();
            default -> TestTokens.tabletAccount(T2).subject(UUID.randomUUID().toString()).bearer();
        };
    }

    private String owner(String role) {
        return role.equals("PASSENGER")
                ? TestTokens.tokenFor(role).subject(passenger.toString()).bearer()
                : TestTokens.driverOn(T1).subject(driver.toString()).bearer();
    }

    // ---------------------------------------------------------------- le contrat face aux cas

    @Test
    void everyIdentifierRouteOfTheContractHasACase() throws IOException {
        Set<String> required = identifierRoutes();
        Set<String> covered = new LinkedHashSet<>();
        cases().forEach(c -> covered.add(c.role() + " " + c.route()));
        covered.add("TABLET " + HELD_ACTIONS);
        Set<String> skipped = new LinkedHashSet<>(EXCLUDED.keySet());
        skipped.addAll(NOT_SERVED);

        assertThat(required.stream()
                        .filter(key -> !covered.contains(key) && !skipped.contains(route(key)))
                        .toList())
                .as("Route à identifiant sans cas « autrui » : l'ajouter à cases(), ou à EXCLUDED avec son motif")
                .isEmpty();
        assertThat(required).as("Cas sans route au contrat").containsAll(covered);
        assertThat(required.stream().map(OtherAccountDataTests::route).toList()).containsAll(skipped);
        assertThat(servedRoutes()).as("Route désormais servie : écrire son cas").doesNotContainAnyElementsOf(NOT_SERVED);
    }

    /** « MÉTHODE /chemin » d'une clé « RÔLE MÉTHODE /chemin ». */
    private static String route(String key) {
        return key.substring(key.indexOf(' ') + 1);
    }

    private Set<String> servedRoutes() {
        Set<String> served = new LinkedHashSet<>();
        requestMappingHandlerMapping.getHandlerMethods().keySet().forEach(info -> info.getPatternValues()
                .forEach(path -> info.getMethodsCondition()
                        .getMethods()
                        .forEach(method -> served.add(method.name() + " " + path))));
        return served;
    }

    /**
     * Clés « RÔLE MÉTHODE /chemin » des opérations ouvertes au passager, au chauffeur ou à la tablette qui prennent un
     * identifiant : dans le chemin, en paramètre {@code ...Id} ou {@code ...Token}, ou dans un champ {@code ...Id} du
     * corps.
     */
    @SuppressWarnings("unchecked")
    private static Set<String> identifierRoutes() throws IOException {
        Map<String, Object> document;
        try (InputStream in = Files.newInputStream(CONTRACT)) {
            document = new Yaml().load(in);
        }
        Set<String> routes = new LinkedHashSet<>();
        Map<String, Map<String, Object>> paths = (Map<String, Map<String, Object>>) document.get("paths");
        paths.forEach((path, item) -> item.forEach((method, value) -> {
            if (!HTTP_METHODS.contains(method)) {
                return;
            }
            Map<String, Object> operation = (Map<String, Object>) value;
            List<Object> parameters = new ArrayList<>((List<Object>) item.getOrDefault("parameters", List.of()));
            parameters.addAll((List<Object>) operation.getOrDefault("parameters", List.of()));
            boolean identifier = path.contains("{")
                    || parameters.stream()
                            .map(parameter -> resolve(document, parameter))
                            .anyMatch(p -> "query".equals(p.get("in"))
                                    && Pattern.matches(".*(Id|Ids|Token)", (String) p.get("name")))
                    || hasIdentifierField(document, operation.get("requestBody"), new LinkedHashSet<>());
            if (identifier) {
                ((List<String>) operation.getOrDefault("x-roles", List.of())).stream()
                        .filter(INTRUDER_ROLES::contains)
                        .forEach(role -> routes.add(role + " " + method.toUpperCase(Locale.ROOT) + " " + path));
            }
        }));
        assertThat(routes).isNotEmpty();
        return routes;
    }

    /** Vrai si le schéma (références, compositions, tableaux compris) porte un champ {@code ...Id} propre à un compte. */
    @SuppressWarnings("unchecked")
    private static boolean hasIdentifierField(Map<String, Object> document, Object node, Set<Object> seen) {
        if (node instanceof List<?> list) {
            return list.stream().anyMatch(child -> hasIdentifierField(document, child, seen));
        }
        if (!(node instanceof Map<?, ?>)) {
            return false;
        }
        Map<String, Object> map = resolve(document, node);
        if (!seen.add(map)) {
            return false;
        }
        if (map.get("properties") instanceof Map<?, ?> properties
                && properties.keySet().stream()
                        .map(String::valueOf)
                        .anyMatch(name -> Pattern.matches(".*(Id|Ids)", name) && !SHARED_IDENTIFIERS.contains(name))) {
            return true;
        }
        return map.values().stream().anyMatch(child -> hasIdentifierField(document, child, seen));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> resolve(Map<String, Object> document, Object node) {
        Map<String, Object> map = (Map<String, Object>) node;
        while (map.get("$ref") instanceof String ref) {
            Map<String, Object> target = document;
            Matcher segments = Pattern.compile("[^#/]+").matcher(ref);
            while (segments.find()) {
                target = (Map<String, Object>) target.get(segments.group());
            }
            map = target;
        }
        return map;
    }

    // ---------------------------------------------------------------- objets de la victime

    private Target get(String path) {
        return new Target(API + path, null);
    }

    private Target on(String path, String body) {
        return new Target(API + path, body);
    }

    private static String place(String lat, String lng) {
        return "{\"point\":{\"lat\":" + lat + ",\"lng\":" + lng + "}}";
    }

    private Target positions() {
        return on("/tracking/positions", "{\"shiftId\":\"" + shift + "\",\"points\":[{\"recordedAt\":\""
                + Instant.now() + "\",\"point\":{\"lat\":0.5,\"lng\":0.5},\"source\":\"TABLET\"}]}");
    }

    private UUID remember(UUID id) {
        victimObjects.add(id.toString());
        return id;
    }

    /**
     * Course de la victime : pour le passager, commandée depuis l'app par lui ; pour le chauffeur, saisie par
     * l'opérateur. Attribuée à la victime sur V1, sauf en recherche.
     */
    private UUID ride(String role, String status) {
        UUID id = UUID.randomUUID();
        boolean app = role.equals("PASSENGER");
        boolean assigned = !status.equals("RECHERCHE");
        boolean started = status.equals("EN_COURSE") || status.equals("TERMINEE");
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, passenger_id, driver_id, vehicle_id,"
                        + " shift_id, pickup_point, pickup_label, dropoff_point, dropoff_label, fare_id,"
                        + " announced_price_xof, discount_xof, amount_due_xof, payment_method, customer_phone,"
                        + " customer_name, customer_language, price_estimate_id, created_at, started_at)"
                        + " VALUES (?, ?, ?, 1, 1, ?, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(" + PICKUP_LNG + ", " + PICKUP_LAT + "), 4326)::geography, ?,"
                        + " ST_SetSRID(ST_MakePoint(" + DROPOFF_LNG + ", " + DROPOFF_LAT + "), 4326)::geography, ?,"
                        + " ?, 500, 0, 500, 'CASH', ?, ?, ?, ?, now(), CASE WHEN ? THEN now() END)",
                id,
                app ? "APP" : "OPERATEUR",
                status,
                app ? passenger : null,
                assigned ? driver : null,
                assigned ? V1 : null,
                assigned ? shift : null,
                PICKUP_LABEL,
                DROPOFF_LABEL,
                fare,
                app ? null : PHONE,
                app ? null : CUSTOMER_NAME,
                app ? null : "fr",
                UUID.randomUUID(),
                started);
        return remember(id);
    }

    private UUID paidRide(String role) {
        UUID id = ride(role, "TERMINEE");
        jdbc.update(
                "UPDATE fidju.rides SET status = 'PAYEE', final_price_xof = amount_due_xof, paid_at = now()"
                        + " WHERE id = ?",
                id);
        return id;
    }

    private UUID payment(UUID ride) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.payments (id, ride_id, shift_id, method, status, revision, amount_xof,"
                        + " announced_price_xof, amount_due_xof, recorded_by_user_id, recorded_by_role, created_at,"
                        + " completed_at) VALUES (?, ?, ?, 'CASH', 'SUCCEEDED', 1, 500, 500, 500, ?, 'DRIVER', now(),"
                        + " now())",
                id,
                ride,
                shift,
                driver);
        return remember(id);
    }

    /** Remise de caisse créée par la fermeture réelle du service de la victime. */
    private UUID cashHandover() {
        try {
            MockHttpServletResponse closed = send(
                    HttpMethod.POST,
                    on("/driver/shifts/" + shift + "/close", "{\"endOdometerKm\":1010}"),
                    owner("DRIVER"));
            assertThat(closed.getStatus()).as(closed.getContentAsString()).isEqualTo(200);
        } catch (Exception e) {
            throw new AssertionError("Fermeture du service de la victime impossible", e);
        }
        return remember(jdbc.queryForObject(
                "SELECT id FROM fidju.cash_handovers WHERE shift_id = ?", UUID.class, shift));
    }

    private UUID offer() {
        UUID ride = ride("DRIVER", "RECHERCHE");
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.dispatch_offers (id, ride_id, driver_id, vehicle_id, shift_id, attempt, status,"
                        + " pickup_eta_seconds, pickup_distance_meters, offered_at, expires_at)"
                        + " VALUES (?, ?, ?, ?, ?, 1, 'PENDING', 240, 900, now(), now() + interval '1 hour')",
                id,
                ride,
                driver,
                V1,
                shift);
        return remember(id);
    }

    /** Estimation de prix enregistrée au nom du passager victime. */
    private UUID estimate() {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.price_estimates (id, fare_id, price_xof, discount_xof, amount_due_xof, pickup,"
                        + " dropoff, created_by_user_id, created_by_role, created_at, expires_at)"
                        + " SELECT ?, id, price_xof, 0, price_xof,"
                        + " ST_SetSRID(ST_MakePoint(0.5, 0.5), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.5, 0.5), 4326)::geography, ?, 'PASSENGER', now(),"
                        + " now() + interval '10 minutes' FROM fidju.fares WHERE effective_until IS NULL",
                id,
                passenger);
        return remember(id);
    }

    /** Installation push rattachée au compte de la victime. */
    private UUID installation(String app) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.push_devices (installation_id, user_id, platform, app, push_token, created_at,"
                        + " updated_at) VALUES (?, ?, 'ANDROID', ?, ?, now(), now())",
                id,
                app.equals("PASSENGER") ? passenger : driver,
                app,
                PUSH_TOKEN);
        return remember(id);
    }

    // ---------------------------------------------------------------- base

    private String snapshot() {
        StringBuilder rows = new StringBuilder();
        for (String table : WATCHED_TABLES) {
            rows.append(table).append(':').append(TestDatabase.owner().queryForObject(
                    "SELECT coalesce(string_agg(t::text, '|' ORDER BY t::text), '') FROM fidju." + table + " t",
                    String.class));
        }
        return rows.toString();
    }

    private void emptyTables() {
        EMPTIED_TABLES.forEach(table -> TestDatabase.owner().update("DELETE FROM fidju." + table));
    }

    private void insertVehicle(UUID id, String plate) {
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status, created_at)"
                        + " VALUES (?, ?, 'Modele fictif', 3, 1000, 'ACTIVE', now())",
                id,
                plate);
    }

    private UUID insertOpenShift(UUID who, UUID vehicle) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                        + " VALUES (?, ?, ?, 'OPEN', now() - interval '1 hour', 1000)",
                id,
                who,
                vehicle);
        return id;
    }

    /** Compte chauffeur fictif, nécessaire pour qu'un signalement d'actions gardées soit retenu. */
    private void insertDriverAccount(UUID id) {
        String phone = "+22170" + ThreadLocalRandom.current().nextInt(1_000_000, 10_000_000);
        jdbc.update(
                "INSERT INTO fidju.users (id, phone_number, first_name, last_name, roles, enabled, created_at,"
                        + " created_by_id, updated_at, updated_by_id)"
                        + " VALUES (?, ?, 'Prenom', 'Fictif', ARRAY['DRIVER']::varchar(20)[], true, now(), ?, now(), ?)",
                id,
                phone,
                id,
                id);
        jdbc.update(
                "INSERT INTO fidju.user_driver_profiles (user_id, employee_number, license_number) VALUES (?, ?, ?)",
                id,
                "MAT-A" + id.toString().substring(0, 8),
                "PERMIS-FICTIF-" + id.toString().substring(0, 8));
    }
}
