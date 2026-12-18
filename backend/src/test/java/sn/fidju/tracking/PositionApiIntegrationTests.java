package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.offset;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.PayloadApplicationEvent;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.TestTrackingSettings;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * {@code submitPositions} en service (L1-TRK-01, partie 1) de bout en bout dans le cœur : jetons signés localement et
 * contrôles réels de la sécurité, contrôleur, idempotence, service, API publique du module {@code driver} et vraie base
 * PostgreSQL avec TimescaleDB et PostGIS (Testcontainers). Chaque test part de tables vides, avec deux véhicules actifs ;
 * les services sont insérés directement pour fixer leurs heures.
 *
 * <p>Taille maximale d'un lot fixée à {@value #MAX_BATCH} pour ces tests (valeur de test, pas une valeur décidée).
 * Journaux du cœur, de Spring MVC et de Spring JDBC en {@code DEBUG} pendant chaque test : aucune coordonnée ne doit
 * y apparaître. Ces niveaux sont posés par {@link LoggingSystem} avant chaque test et remis à leur valeur héritée après,
 * et non par les propriétés du contexte : le système de journalisation est global, et un niveau posé par propriété
 * survivrait au contexte et fuirait vers les tests d'autres modules qui réutilisent un contexte en cache. Coordonnées
 * de test fictives, aux décimales reconnaissables.
 */
@SpringBootTest(properties = {
    "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER
})
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
@RecordApplicationEvents
class PositionApiIntegrationTests {

    static final int MAX_BATCH = 4;

    private static final String POSITIONS = "/api/v1/tracking/positions";
    private static final String KEY = "Idempotency-Key";

    /** Journaux passés en {@code DEBUG} le temps de chaque test, puis remis à leur valeur héritée. */
    private static final List<String> DEBUG_LOGGERS =
            List.of("sn.fidju", "org.springframework.web", "org.springframework.jdbc");

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-000000000ae1");
    private static final UUID V2 = UUID.fromString("0190d0a0-0000-7000-8000-000000000ae2");

    /** Tablettes des véhicules V1 et V2 (ADR 0040 : le véhicule des points est celui de la tablette appelante). */
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-000000000af1");
    private static final UUID T2 = UUID.fromString("0190d0a0-0000-7000-8000-000000000af2");

    /** Coordonnées fictives ; leurs décimales ne doivent apparaître ni dans un journal ni dans une réponse. */
    private static final String LAT = "1.2345678";
    private static final String LNG = "2.3456789";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationEvents events;

    @Autowired
    private LoggingSystem loggingSystem;

    private UUID driverA;
    private UUID driverB;
    private Instant now;

    @BeforeEach
    void twoVehicles() {
        emptyTables();
        TestTrackingSettings.set(MAX_BATCH);
        insertVehicle(V1, "ZG-TRK-1");
        insertVehicle(V2, "ZG-TRK-2");
        TestTablets.insert(jdbc, T1, V1);
        TestTablets.insert(jdbc, T2, V2);
        driverA = UUID.randomUUID();
        driverB = UUID.randomUUID();
        now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        TestTablets.ensureRoleTablet(jdbc);
    }

    @BeforeEach
    void debugLogs() {
        DEBUG_LOGGERS.forEach(logger -> loggingSystem.setLogLevel(logger, LogLevel.DEBUG));
    }

    @AfterEach
    void restoreLogLevels() {
        DEBUG_LOGGERS.forEach(logger -> loggingSystem.setLogLevel(logger, null));
    }

    @AfterEach
    void emptyTables() {
        TestTrackingSettings.clear();
        // Les alertes référencent véhicules et services (alerts_shift_fk) : supprimées avant les services.
        jdbc.update("DELETE FROM fidju.alerts");
        // Une zone de service laissée par une autre classe ferait naître des alertes OUT_OF_ZONE (L1-TRK-03) :
        // ce test n'en suppose aucune.
        jdbc.update("DELETE FROM fidju.zones");
        // Les positions référencent véhicules et services : supprimées d'abord, pour les tests des autres modules.
        jdbc.update("DELETE FROM fidju.vehicle_positions");
        jdbc.update("DELETE FROM fidju.tracking_idempotent_requests");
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
    }

    // ---------------------------------------------------------------- rôles

    @Test
    void aTokenIsRequired() throws Exception {
        expectProblem(mvc.perform(post(POSITIONS).header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(batch(UUID.randomUUID(), point(now)))),
                401, "UNAUTHENTICATED");
        assertPositionCount(0);
    }

    /** Seul {@code DRIVER} est réalisé : {@code TABLET}, prévu par le contrat, est refusé tant que son envoi n'existe pas. */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET"})
    void onlyTheDriverRoleCanSubmitPositions(String role) throws Exception {
        String shift = insertShift(driverA, V1, now.minusSeconds(3600), null);
        // DRIVER : chauffeur connecté sur la tablette de V1 ; TABLET : compte de service d'une tablette de la flotte.
        String bearer = ("DRIVER".equals(role) ? TestTokens.driverOn(T1) : TestTokens.tokenFor(role))
                .subject(driverA.toString())
                .bearer();

        var response = mvc.perform(post(POSITIONS).header(HttpHeaders.AUTHORIZATION, bearer)
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(batch(UUID.fromString(shift), point(now))))
                .andReturn().getResponse();

        if ("DRIVER".equals(role)) {
            assertThat(response.getStatus()).isEqualTo(200);
            assertPositionCount(1);
        } else {
            assertThat(response.getStatus()).as(role).isEqualTo(403);
            assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("FORBIDDEN");
            assertPositionCount(0);
            assertStoredResponseCount(0);
        }
    }

    @Test
    void theTabletIsRefusedByTheFilterBeforeTheBodyIsRead() throws Exception {
        // Compte de service d'une tablette de la flotte : contrôles d'entrée passés, envoi hors service pas réalisé.
        // TABLET d'un jeton d'utilisateur (sans la revendication du compte de service) : rôle non admis selon le flux.
        for (String bearer : List.of(
                TestTokens.tabletAccount(T1).bearer(),
                TestTokens.token(TestTokens.tabletClient(T1), "TABLET").bearer(),
                TestTokens.token("fidju-tablette-zg-001", "TABLET").bearer())) {
            mvc.perform(post(POSITIONS).header(HttpHeaders.AUTHORIZATION, bearer).header(KEY, "pas-un-uuid")
                            .contentType(MediaType.APPLICATION_JSON).content("{illisible"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }
        assertStoredResponseCount(0);
    }

    @Test
    void aDriverWhoseSubjectIsNotAnAccountIdentifierIsRefused(CapturedOutput output) throws Exception {
        String bearer = TestTokens.driverOn(T1).subject("chauffeur-42").bearer();
        mvc.perform(post(POSITIONS).header(HttpHeaders.AUTHORIZATION, bearer).header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(batch(UUID.randomUUID(), point(now))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(content().string(not(containsString("chauffeur-42"))));
        assertStoredResponseCount(0);
        assertThat(output.getAll()).doesNotContain("chauffeur-42");
    }

    // ---------------------------------------------------------------- envoi en service

    @Test
    void aDriverSubmitsPositionsDuringAnOpenShift(CapturedOutput output) throws Exception {
        String shift = insertShift(driverA, V1, now.minusSeconds(3600), null);
        Instant first = now.minusSeconds(120);
        String body = "{\"shiftId\":\"" + shift + "\",\"points\":["
                + "{\"recordedAt\":\"" + first.plusNanos(456_789) + "\",\"point\":{\"lat\":" + LAT + ",\"lng\":" + LNG
                + "},\"source\":\"TABLET\",\"speedMetersPerSecond\":4.5,\"headingDegrees\":271.5,"
                + "\"accuracyMeters\":6},"
                + point(now.minusSeconds(60)) + "]}";

        submit(driverA, UUID.randomUUID(), body)
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(header().doesNotExist(PositionIdempotency.REPLAYED_HEADER))
                .andExpect(jsonPath("$.acceptedCount").value(2))
                .andExpect(jsonPath("$.offDutyCount").value(0))
                .andExpect(jsonPath("$.duplicateCount").value(0))
                .andExpect(jsonPath("$.rejected", hasSize(0)))
                // Paramètres de suivi saisis (TestTrackingSettings), rappelés dans la réponse.
                .andExpect(jsonPath("$.reportingIntervals.idleSeconds").value(11))
                .andExpect(jsonPath("$.reportingIntervals.onRideSeconds").value(12))
                .andExpect(jsonPath("$.reportingIntervals.offDutySeconds").value(13))
                .andExpect(jsonPath("$.operatingHours.timeZone").value("Africa/Dakar"))
                .andExpect(jsonPath("$.operatingHours.slots[0].daysOfWeek[0]").value("MONDAY"))
                .andExpect(jsonPath("$.operatingHours.slots[0].opensAt").value("06:00"))
                .andExpect(jsonPath("$.operatingHours.slots[0].closesAt").value("20:00"))
                .andExpect(content().string(not(containsString(LAT))))
                .andExpect(content().string(not(containsString(LNG))));

        Map<String, Object> stored = jdbc.queryForMap(
                "SELECT vehicle_id, source, on_duty, shift_id, recorded_at, received_at, speed_mps, heading_degrees,"
                        + " accuracy_meters, ST_SRID(point::geometry) AS srid,"
                        + " ST_Y(point::geometry) AS lat, ST_X(point::geometry) AS lng"
                        + " FROM fidju.vehicle_positions WHERE recorded_at = ?::timestamptz",
                first.toString());
        assertThat(stored.get("vehicle_id")).isEqualTo(V1);
        assertThat(stored.get("source")).isEqualTo("TABLET");
        assertThat(stored.get("on_duty")).isEqualTo(true);
        assertThat(stored.get("shift_id")).isEqualTo(UUID.fromString(shift));
        assertThat(stored.get("received_at")).isNotNull();
        assertThat(stored.get("speed_mps")).isEqualTo(4.5);
        assertThat(stored.get("heading_degrees")).isEqualTo(271.5);
        assertThat(stored.get("accuracy_meters")).isEqualTo(6.0);
        assertThat(stored.get("srid")).isEqualTo(4326);
        assertThat((Double) stored.get("lat")).isCloseTo(Double.parseDouble(LAT), offset(1e-9));
        assertThat((Double) stored.get("lng")).isCloseTo(Double.parseDouble(LNG), offset(1e-9));
        assertPositionCount(2);

        // Journal : identifiants et compteurs ; jamais une coordonnée, même en DEBUG (Spring MVC et JDBC compris).
        assertThat(output.getAll())
                .contains("Positions du service " + shift + " (chauffeur " + driverA + ", tablette " + T1 + ", véhicule "
                        + V1 + ") : 2 enregistrées, 0 doublons, 0 rejetées.")
                .doesNotContain(LAT)
                .doesNotContain(LNG)
                .doesNotContain("271.5");
        // Aucune position ne passe par un événement (registre de publications, evenements-modules.md, 3.4).
        assertThat(events.stream()
                        .map(event -> event instanceof PayloadApplicationEvent<?> payload ? payload.getPayload() : event)
                        .filter(event -> event.getClass().getName().startsWith("sn.fidju.")))
                .isEmpty();
    }

    @Test
    void pointsAlreadyReceivedAreCountedAsDuplicatesWithoutError() throws Exception {
        String shift = insertShift(driverA, V1, now.minusSeconds(3600), null);
        String body = batch(UUID.fromString(shift), point(now.minusSeconds(30)), point(now.minusSeconds(20)));
        submit(driverA, UUID.randomUUID(), body).andExpect(status().isOk());

        // Renvoi après une coupure, sous une autre clé : rien de nouveau, pas d'erreur.
        submit(driverA, UUID.randomUUID(), body)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acceptedCount").value(0))
                .andExpect(jsonPath("$.duplicateCount").value(2))
                .andExpect(jsonPath("$.rejected", hasSize(0)));
        // Même point deux fois dans un lot, avec un point nouveau.
        submit(driverA, UUID.randomUUID(), batch(UUID.fromString(shift),
                        point(now.minusSeconds(10)), point(now.minusSeconds(10)), point(now.minusSeconds(20))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acceptedCount").value(1))
                .andExpect(jsonPath("$.duplicateCount").value(2));
        // Même heure de mesure à la microseconde près : même clé après troncature (ADR 0015).
        submit(driverA, UUID.randomUUID(), batch(UUID.fromString(shift), point(now.minusSeconds(10).plusNanos(999))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.duplicateCount").value(1));

        assertPositionCount(3);
    }

    @Test
    void pointsOfAClosedShiftAreAcceptedWithinItsPeriodOnly() throws Exception {
        Instant start = now.minusSeconds(7200);
        Instant end = now.minusSeconds(3600);
        String shift = insertShift(driverA, V1, start, end);

        // Bornes comprises : début et fin acceptés, une milliseconde avant ou après rejetée.
        submit(driverA, UUID.randomUUID(), batch(UUID.fromString(shift),
                        point(start.minusMillis(1)), point(start), point(end), point(end.plusMillis(1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acceptedCount").value(2))
                .andExpect(jsonPath("$.rejected", hasSize(2)))
                .andExpect(jsonPath("$.rejected[0].index").value(0))
                .andExpect(jsonPath("$.rejected[0].reason").value("OUTSIDE_SHIFT_PERIOD"))
                .andExpect(jsonPath("$.rejected[1].index").value(3))
                .andExpect(jsonPath("$.rejected[1].reason").value("OUTSIDE_SHIFT_PERIOD"));
        assertPositionCount(2);
    }

    @Test
    void aPointWithoutSourceIsStoredAsATabletPointAndDeduplicatedWithIt() throws Exception {
        String shift = insertShift(driverA, V1, now.minusSeconds(3600), null);
        Instant at = now.minusSeconds(30);
        String withoutSource = "{\"recordedAt\":\"" + at + "\",\"point\":{\"lat\":" + LAT + ",\"lng\":2}}";
        submit(driverA, UUID.randomUUID(), batch(UUID.fromString(shift), withoutSource))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acceptedCount").value(1))
                .andExpect(jsonPath("$.duplicateCount").value(0))
                .andExpect(jsonPath("$.rejected", hasSize(0)));
        assertThat(jdbc.queryForObject("SELECT source FROM vehicle_positions", String.class)).isEqualTo("TABLET");

        // Le même point avec source TABLET est un doublon.
        submit(driverA, UUID.randomUUID(), batch(UUID.fromString(shift), point(at)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acceptedCount").value(0))
                .andExpect(jsonPath("$.duplicateCount").value(1));
        assertPositionCount(1);

        // Une source présente et autre que TABLET reste rejetée.
        String device = "{\"recordedAt\":\"" + now.minusSeconds(20) + "\",\"point\":{\"lat\":1,\"lng\":2},"
                + "\"source\":\"GPS_DEVICE\"}";
        submit(driverA, UUID.randomUUID(), batch(UUID.fromString(shift), device))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acceptedCount").value(0))
                .andExpect(jsonPath("$.rejected[0].reason").value("SOURCE_NOT_ALLOWED"));
        assertPositionCount(1);
    }

    @Test
    void invalidPointsAreRejectedOneByOne() throws Exception {
        String shift = insertShift(driverA, V1, now.minusSeconds(3600), null);
        String body = "{\"shiftId\":\"" + shift + "\",\"points\":["
                + point(now.minusSeconds(40)) + ","
                + "{\"recordedAt\":\"" + now.plusSeconds(86_400) + "\",\"point\":{\"lat\":1,\"lng\":2},\"source\":\"TABLET\"},"
                + "{\"recordedAt\":\"" + now.minusSeconds(30) + "\",\"point\":{\"lat\":1,\"lng\":2},\"source\":\"GPS_DEVICE\"},"
                + "{\"recordedAt\":\"" + now.minusSeconds(20) + "\",\"point\":{\"lat\":91,\"lng\":2},\"source\":\"TABLET\"}"
                + "]}";
        submit(driverA, UUID.randomUUID(), body)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acceptedCount").value(1))
                .andExpect(jsonPath("$.rejected[0].index").value(1))
                .andExpect(jsonPath("$.rejected[0].reason").value("TIMESTAMP_IN_FUTURE"))
                .andExpect(jsonPath("$.rejected[1].index").value(2))
                .andExpect(jsonPath("$.rejected[1].reason").value("SOURCE_NOT_ALLOWED"))
                .andExpect(jsonPath("$.rejected[2].index").value(3))
                .andExpect(jsonPath("$.rejected[2].reason").value("INVALID_POINT"));

        String incomplete = "{\"shiftId\":\"" + shift + "\",\"points\":[null,"
                + "{\"recordedAt\":\"" + now.minusSeconds(10) + "\",\"source\":\"TABLET\"},"
                + "{\"point\":{\"lat\":1,\"lng\":2},\"source\":\"TABLET\"},"
                + "{\"recordedAt\":\"" + now.minusSeconds(5) + "\",\"point\":{\"lat\":1,\"lng\":2},\"source\":\"TABLET\","
                + "\"headingDegrees\":360}]}";
        submit(driverA, UUID.randomUUID(), incomplete)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acceptedCount").value(0))
                .andExpect(jsonPath("$.rejected[*].reason").value(everyItem(is("INVALID_POINT"))))
                .andExpect(jsonPath("$.rejected", hasSize(4)));
        assertPositionCount(1);
    }

    // ---------------------------------------------------------------- service du chauffeur

    @Test
    void anUnknownShiftOrTheShiftOfAnotherDriverIsNotFound() throws Exception {
        String other = insertShift(driverB, V2, now.minusSeconds(3600), null);

        expectProblem(submit(driverA, UUID.randomUUID(), batch(UUID.randomUUID(), point(now))), 404,
                "RESOURCE_NOT_FOUND");
        expectProblem(submit(driverA, UUID.randomUUID(), batch(UUID.fromString(other), point(now))), 404,
                "RESOURCE_NOT_FOUND");
        assertPositionCount(0);
    }

    // ---------------------------------------------------------------- forme du lot

    @Test
    void aBatchWithoutShiftOrPointsIsInvalidAndNotStored() throws Exception {
        expectProblem(submit(driverA, UUID.randomUUID(), "{\"points\":[" + point(now) + "]}"), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("shiftId"));
        expectProblem(submit(driverA, UUID.randomUUID(), "{\"shiftId\":\"" + UUID.randomUUID() + "\",\"points\":[]}"),
                        400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("points"));
        expectProblem(submit(driverA, UUID.randomUUID(), "{\"shiftId\":\"" + UUID.randomUUID() + "\"}"), 400,
                        "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("points"));
        expectProblem(submit(driverA, UUID.randomUUID(), "{illisible"), 400, "VALIDATION_ERROR");
        assertStoredResponseCount(0);
    }

    @Test
    void wronglyTypedFieldsAreInvalidWithoutEchoingTheValue() throws Exception {
        String shift = UUID.randomUUID().toString();
        // Date sans fuseau (ADR 0015, point 4).
        expectProblem(submit(driverA, UUID.randomUUID(), "{\"shiftId\":\"" + shift + "\",\"points\":["
                        + "{\"recordedAt\":\"2026-10-30T09:00:00\",\"point\":{\"lat\":1,\"lng\":2},\"source\":\"TABLET\"}]}"),
                        400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("points[0].recordedAt"));
        // Source inconnue.
        expectProblem(submit(driverA, UUID.randomUUID(), "{\"shiftId\":\"" + shift + "\",\"points\":["
                        + "{\"recordedAt\":\"" + now + "\",\"point\":{\"lat\":1,\"lng\":2},\"source\":\"PHONE\"}]}"),
                        400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("points[0].source"));
        // Coordonnée qui n'est pas un nombre : le texte reçu n'est pas recopié.
        expectProblem(submit(driverA, UUID.randomUUID(), "{\"shiftId\":\"" + shift + "\",\"points\":["
                        + "{\"recordedAt\":\"" + now + "\",\"point\":{\"lat\":\"douze-virgule-cinq\",\"lng\":2},"
                        + "\"source\":\"TABLET\"}]}"),
                        400, "VALIDATION_ERROR")
                .andExpect(content().string(not(containsString("douze-virgule-cinq"))));
        assertStoredResponseCount(0);
    }

    @Test
    void aBatchBeyondTheConfiguredSizeIsRefusedAndTheRefusalIsReplayed() throws Exception {
        String shift = insertShift(driverA, V1, now.minusSeconds(3600), null);
        List<String> points = new ArrayList<>();
        for (int i = 0; i <= MAX_BATCH; i++) {
            points.add(point(now.minusSeconds(100 - i)));
        }
        UUID key = UUID.randomUUID();
        String body = batch(UUID.fromString(shift), points.toArray(String[]::new));

        expectProblem(submit(driverA, key, body), 422, "POSITION_BATCH_TOO_LARGE");
        expectProblem(submit(driverA, key, body), 422, "POSITION_BATCH_TOO_LARGE")
                .andExpect(header().string(PositionIdempotency.REPLAYED_HEADER, "true"));
        assertPositionCount(0);
        assertStoredResponseCount(1);
    }

    /**
     * La taille maximale d'un lot vient des paramètres saisis, lus à chaque lot : une nouvelle valeur vaut pour le lot
     * suivant (L1-TRK-01, partie 2). Égale à la taille : acceptée ; au-delà : {@code 422}.
     */
    @Test
    void theBatchSizeLimitIsTheEnteredOneAndAChangeAppliesToTheNextBatch() throws Exception {
        String shift = insertShift(driverA, V1, now.minusSeconds(3600), null);
        String[] five = new String[5];
        for (int i = 0; i < five.length; i++) {
            five[i] = point(now.minusSeconds(100 - i));
        }
        String[] four = java.util.Arrays.copyOf(five, 4);

        // Taille saisie à MAX_BATCH (4) : quatre points passent, cinq sont refusés.
        submit(driverA, UUID.randomUUID(), batch(UUID.fromString(shift), four))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acceptedCount").value(4));
        expectProblem(submit(driverA, UUID.randomUUID(), batch(UUID.fromString(shift), five)),
                422, "POSITION_BATCH_TOO_LARGE");

        // Nouvelle valeur 5 : le même lot de cinq points (dont quatre déjà reçus) passe au lot suivant.
        TestTrackingSettings.set(5);
        submit(driverA, UUID.randomUUID(), batch(UUID.fromString(shift), five))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acceptedCount").value(1))
                .andExpect(jsonPath("$.duplicateCount").value(4));

        // Valeur ramenée à 3 : quatre points sont désormais trop nombreux.
        TestTrackingSettings.set(3);
        expectProblem(submit(driverA, UUID.randomUUID(), batch(UUID.fromString(shift), four)),
                422, "POSITION_BATCH_TOO_LARGE");
    }

    // ---------------------------------------------------------------- idempotence

    @Test
    void theIdempotencyKeyIsRequiredAndMustBeAUuid() throws Exception {
        String body = batch(UUID.randomUUID(), point(now));
        expectProblem(mvc.perform(post(POSITIONS).header(HttpHeaders.AUTHORIZATION, driverBearer(driverA))
                        .contentType(MediaType.APPLICATION_JSON).content(body)), 400, "IDEMPOTENCY_KEY_MISSING");
        expectProblem(mvc.perform(post(POSITIONS).header(HttpHeaders.AUTHORIZATION, driverBearer(driverA))
                                .header(KEY, "pas-un-uuid").contentType(MediaType.APPLICATION_JSON).content(body)),
                        400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value(KEY));
        assertStoredResponseCount(0);
    }

    @Test
    void aReplayWithTheSameKeyReturnsTheStoredResponseWithoutReprocessing() throws Exception {
        String shift = insertShift(driverA, V1, now.minusSeconds(3600), null);
        UUID key = UUID.randomUUID();
        String body = batch(UUID.fromString(shift), point(now.minusSeconds(30)), point(now.plusSeconds(3600)));
        String first = submit(driverA, key, body)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        // Les positions ont été effacées entre-temps : un retraitement les réécrirait.
        jdbc.update("DELETE FROM fidju.vehicle_positions");
        String replayed = submit(driverA, key, body)
                .andExpect(status().isOk())
                .andExpect(header().string(PositionIdempotency.REPLAYED_HEADER, "true"))
                .andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<Integer>read(replayed, "$.acceptedCount")).isEqualTo(1);
        assertThat(JsonPath.<String>read(replayed, "$.rejected[0].reason")).isEqualTo("TIMESTAMP_IN_FUTURE");
        assertThat(JsonPath.<Object>read(replayed, "$")).isEqualTo(JsonPath.<Object>read(first, "$"));

        // Même lot, nombres écrits autrement (2 et 2.0) : même requête.
        submit(driverA, key, body.replace("\"lng\":2}", "\"lng\":2.0}"))
                .andExpect(status().isOk())
                .andExpect(header().string(PositionIdempotency.REPLAYED_HEADER, "true"));
        assertPositionCount(0);
        assertStoredResponseCount(1);
    }

    @Test
    void theSameKeyWithAnotherBodyIsRefused() throws Exception {
        String shift = insertShift(driverA, V1, now.minusSeconds(3600), null);
        UUID key = UUID.randomUUID();
        submit(driverA, key, batch(UUID.fromString(shift), point(now.minusSeconds(30)))).andExpect(status().isOk());

        expectProblem(submit(driverA, key, batch(UUID.fromString(shift), point(now.minusSeconds(20)))), 422,
                "IDEMPOTENCY_KEY_REUSED");
        assertPositionCount(1);
    }

    @Test
    void theKeyBelongsToItsCaller() throws Exception {
        String shiftA = insertShift(driverA, V1, now.minusSeconds(3600), null);
        String shiftB = insertShift(driverB, V2, now.minusSeconds(3600), null);
        UUID key = UUID.randomUUID();

        submit(driverA, key, batch(UUID.fromString(shiftA), point(now.minusSeconds(30)))).andExpect(status().isOk());
        submit(driverB, key, batch(UUID.fromString(shiftB), point(now.minusSeconds(30))))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist(PositionIdempotency.REPLAYED_HEADER))
                .andExpect(jsonPath("$.acceptedCount").value(1));
        assertPositionCount(2);
    }

    @Test
    void aReplayDuringTheFirstProcessingIsRefused() throws Exception {
        String shift = insertShift(driverA, V1, now.minusSeconds(3600), null);
        UUID key = UUID.randomUUID();
        // Une autre transaction tient le verrou de (chauffeur, clé), comme une requête en cours de traitement.
        try (Connection held = DriverManager.getConnection(
                TestDatabase.container().getJdbcUrl(), TestDatabase.APP_USER, TestDatabase.APP_PASSWORD)) {
            held.setAutoCommit(false);
            try (PreparedStatement lock = held.prepareStatement("SELECT pg_advisory_xact_lock(?)")) {
                lock.setLong(1, PositionIdempotency.lockKey(driverA, key));
                lock.execute();
            }
            expectProblem(submit(driverA, key, batch(UUID.fromString(shift), point(now.minusSeconds(30)))), 409,
                    "IDEMPOTENCY_REQUEST_IN_PROGRESS");
            held.rollback();
        }
        assertPositionCount(0);
        assertStoredResponseCount(0);

        submit(driverA, key, batch(UUID.fromString(shift), point(now.minusSeconds(30))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acceptedCount").value(1));
    }

    // ---------------------------------------------------------------- tablette appelante (ADR 0040, contrat 3.2.0)

    @Test
    void theShiftMustBeOnTheVehicleOfTheCallingTablet() throws Exception {
        String shift = insertShift(driverA, V1, now.minusSeconds(3600), null);

        // Le service du chauffeur est sur V1 : depuis la tablette de V2, il est inconnu.
        expectProblem(submitFrom(T2, driverA, UUID.randomUUID(), batch(UUID.fromString(shift), point(now))), 404,
                "RESOURCE_NOT_FOUND");
        assertPositionCount(0);

        submitFrom(T1, driverA, UUID.randomUUID(), batch(UUID.fromString(shift), point(now)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acceptedCount").value(1));
        assertThat(jdbc.queryForObject("SELECT vehicle_id FROM fidju.vehicle_positions", UUID.class)).isEqualTo(V1);
    }

    @Test
    void aTabletWithoutVehicleIsRefusedAndTheRefusalIsReplayed() throws Exception {
        String shift = insertShift(driverA, V1, now.minusSeconds(3600), null);
        UUID free = TestTablets.insertFree(jdbc);
        UUID key = UUID.randomUUID();
        String body = batch(UUID.fromString(shift), point(now));

        expectProblem(submitFrom(free, driverA, key, body), 409, "TABLET_NOT_ASSOCIATED");
        expectProblem(submitFrom(free, driverA, key, body), 409, "TABLET_NOT_ASSOCIATED")
                .andExpect(header().string(PositionIdempotency.REPLAYED_HEADER, "true"));
        assertPositionCount(0);
        assertStoredResponseCount(1);
    }

    @Test
    void pointsMeasuredBeforeTheCurrentAssociationAreRejectedOneByOne() throws Exception {
        String shift = insertShift(driverA, V1, now.minusSeconds(3600), null);
        Instant associatedAt = now.minusSeconds(1800);
        jdbc.update("UPDATE fidju.tablets SET associated_at = ? WHERE id = ?", Timestamp.from(associatedAt), T1);

        submit(driverA, UUID.randomUUID(), batch(UUID.fromString(shift),
                        point(associatedAt.minusMillis(1)), point(associatedAt), point(now.minusSeconds(60))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acceptedCount").value(2))
                .andExpect(jsonPath("$.rejected", hasSize(1)))
                .andExpect(jsonPath("$.rejected[0].index").value(0))
                .andExpect(jsonPath("$.rejected[0].reason").value("BEFORE_TABLET_ASSOCIATION"));
        assertPositionCount(2);
    }

    @Test
    void aBatchOfTheFormerVehicleEntirelyBeforeTheAssociationIsAnsweredPointByPoint() throws Exception {
        // Ancien service du chauffeur sur V2 ; la tablette de V1 a été associée ensuite (tablette changée de véhicule).
        String former = insertShift(driverA, V2, now.minusSeconds(7200), now.minusSeconds(3600));
        Instant associatedAt = now.minusSeconds(1800);
        jdbc.update("UPDATE fidju.tablets SET associated_at = ? WHERE id = ?", Timestamp.from(associatedAt), T1);

        submitFrom(T1, driverA, UUID.randomUUID(), batch(UUID.fromString(former),
                        point(now.minusSeconds(5000)), point(now.minusSeconds(4000))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acceptedCount").value(0))
                .andExpect(jsonPath("$.duplicateCount").value(0))
                .andExpect(jsonPath("$.rejected", hasSize(2)))
                .andExpect(jsonPath("$.rejected[0].reason").value("BEFORE_TABLET_ASSOCIATION"))
                .andExpect(jsonPath("$.rejected[1].reason").value("BEFORE_TABLET_ASSOCIATION"));
        // Même réponse pour un service inconnu : elle ne dépend que de l'heure des points.
        submitFrom(T1, driverA, UUID.randomUUID(), batch(UUID.randomUUID(), point(now.minusSeconds(5000))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rejected[0].reason").value("BEFORE_TABLET_ASSOCIATION"));
        // Un point mesuré depuis l'association : le lot reste refusé.
        expectProblem(submitFrom(T1, driverA, UUID.randomUUID(), batch(UUID.fromString(former),
                        point(now.minusSeconds(5000)), point(associatedAt))), 404, "RESOURCE_NOT_FOUND");
        assertPositionCount(0);
    }

    @Test
    void theSameKeyFromAnotherTabletIsAReusedKey() throws Exception {
        String shift = insertShift(driverA, V1, now.minusSeconds(3600), null);
        UUID key = UUID.randomUUID();
        String body = batch(UUID.fromString(shift), point(now.minusSeconds(30)));
        submitFrom(T1, driverA, key, body).andExpect(status().isOk());

        expectProblem(submitFrom(T2, driverA, key, body), 422, "IDEMPOTENCY_KEY_REUSED")
                .andExpect(header().doesNotExist(PositionIdempotency.REPLAYED_HEADER));
        assertPositionCount(1);
    }

    @Test
    void aRevokedTabletIsRefusedEvenWithAStoredKeyAndNothingLeaksToTheLogs(CapturedOutput output) throws Exception {
        String shift = insertShift(driverA, V1, now.minusSeconds(3600), null);
        UUID key = UUID.randomUUID();
        String body = batch(UUID.fromString(shift), point(now.minusSeconds(30)));
        String bearer = TestTokens.driverOn(T1).subject(driverA.toString()).bearer();
        mvc.perform(post(POSITIONS).header(HttpHeaders.AUTHORIZATION, bearer).header(KEY, key.toString())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());

        TestTablets.revoke(jdbc, T1);

        // Même jeton, encore valide, et même clé : refus, sans la réponse mémorisée.
        expectProblem(mvc.perform(post(POSITIONS).header(HttpHeaders.AUTHORIZATION, bearer)
                        .header(KEY, key.toString())
                        .contentType(MediaType.APPLICATION_JSON).content(body)), 403, "TABLET_REVOKED")
                .andExpect(header().doesNotExist(PositionIdempotency.REPLAYED_HEADER));
        // Le jeton du compte de service de la tablette révoquée aussi.
        expectProblem(mvc.perform(post(POSITIONS).header(HttpHeaders.AUTHORIZATION,
                                TestTokens.tabletAccount(T1).bearer())
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(body)), 403, "TABLET_REVOKED");
        assertPositionCount(1);
        assertStoredResponseCount(1);
        // Le jeton n'est écrit dans aucun journal, même en DEBUG.
        assertThat(output.getAll()).doesNotContain(bearer.substring("Bearer ".length()));
    }

    // ---------------------------------------------------------------- outils

    /** Point valide, aux coordonnées fictives reconnaissables. */
    private static String point(Instant recordedAt) {
        return "{\"recordedAt\":\"" + recordedAt + "\",\"point\":{\"lat\":" + LAT + ",\"lng\":2},\"source\":\"TABLET\"}";
    }

    private static String batch(UUID shiftId, String... points) {
        return "{\"shiftId\":\"" + shiftId + "\",\"points\":[" + String.join(",", Stream.of(points).toList()) + "]}";
    }


    /** Chauffeur connecté sur la tablette du véhicule de son service le plus récent (celle de V1 sans service). */
    private String driverBearer(UUID driver) {
        return TestTokens.driverOn(tabletOfDriver(driver)).subject(driver.toString()).bearer();
    }

    private UUID tabletOfDriver(UUID driver) {
        List<UUID> vehicles = jdbc.query(
                "SELECT vehicle_id FROM fidju.shifts WHERE driver_id = ? ORDER BY started_at DESC",
                (row, index) -> row.getObject(1, UUID.class),
                driver);
        return !vehicles.isEmpty() && V2.equals(vehicles.get(0)) ? T2 : T1;
    }

    private ResultActions submit(UUID driver, UUID key, String body) throws Exception {
        return submitFrom(tabletOfDriver(driver), driver, key, body);
    }

    /** Envoi du chauffeur depuis la tablette désignée. */
    private ResultActions submitFrom(UUID tablet, UUID driver, UUID key, String body) throws Exception {
        MockHttpServletRequestBuilder request = post(POSITIONS)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.driverOn(tablet).subject(driver.toString()).bearer())
                .header(KEY, key.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
        return mvc.perform(request);
    }

    private static ResultActions expectProblem(ResultActions actions, int status, String code) throws Exception {
        return actions.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.type").value(
                        "https://fidju.sn/problems/" + code.toLowerCase(Locale.ROOT).replace('_', '-')))
                .andExpect(jsonPath("$.title").value(notNullValue()));
    }

    private void insertVehicle(UUID id, String plate) {
        jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status,"
                + " created_at) VALUES (?, ?, 'Bajaj RE', 3, 0, 'ACTIVE', now())", id, plate);
    }

    /** Service inséré directement, pour fixer ses heures ; fermé si {@code endedAt} est donné. */
    private String insertShift(UUID driver, UUID vehicle, Instant startedAt, Instant endedAt) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km, ended_at,"
                        + " end_odometer_km, closed_by_role)"
                        + " VALUES (?, ?, ?, ?, ?::timestamptz, 0, ?::timestamptz, ?, ?)",
                id,
                driver,
                vehicle,
                endedAt == null ? "OPEN" : "CLOSED",
                startedAt.toString(),
                endedAt == null ? null : endedAt.toString(),
                endedAt == null ? null : 10L,
                endedAt == null ? null : "DRIVER");
        return id.toString();
    }

    private void assertPositionCount(int expected) {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.vehicle_positions", Integer.class))
                .isEqualTo(expected);
    }

    private void assertStoredResponseCount(int expected) {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.tracking_idempotent_requests", Integer.class))
                .isEqualTo(expected);
    }
}
