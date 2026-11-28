package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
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
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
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
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Destination d'une course hélée par le chauffeur ({@code setRideDropoff}, L1-RID-03), de bout en bout dans le cœur :
 * jetons signés localement et contrôles réels de la sécurité (rôle et tablette appelante), contrôleur, idempotence,
 * service, et vraie base PostgreSQL avec PostGIS (Testcontainers). Les courses sont écrites directement en base, pour
 * fixer leur origine, leur statut, leur destination et leur prix.
 *
 * <p>Chaque test part de tables de courses vides, d'une zone de service, de deux véhicules actifs, de leurs tablettes
 * et d'un service ouvert par chauffeur, et laisse les tables de courses vides.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires dans un carré de 1 degré autour de (0,5 ; 0,5),
 * libellés inventés qui ne désignent personne.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@RecordApplicationEvents
@ExtendWith(OutputCaptureExtension.class)
class RideDropoffApiIntegrationTests {

    private static final String RIDES = "/api/v1/rides";
    private static final String KEY = "Idempotency-Key";

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000007e1");
    private static final UUID V2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000007e2");

    /** Tablettes des véhicules V1 et V2 (ADR 0040). */
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000007f1");
    private static final UUID T2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000007f2");

    /** Données de test fictives : carré arbitraire de 1 degré de côté autour de (0,5 ; 0,5). */
    private static final String TEST_SERVICE_SQUARE =
            "{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1,0],[1,1],[0,1],[0,0]]]}";

    /** Coordonnées et libellés fictifs et reconnaissables, cherchés dans les journaux. */
    private static final double DROPOFF_LAT = 0.3131313131;
    private static final double DROPOFF_LNG = 0.6262626262;
    private static final String DROPOFF_LABEL = "Lieu Fictif Destination Helee";
    private static final double OTHER_LAT = 0.7272727272;
    private static final double OTHER_LNG = 0.1616161616;
    private static final String OTHER_LABEL = "Autre Lieu Fictif Destination";

    /** Prix annoncé des courses écrites par le test, différent du tarif en vigueur : il ne doit jamais changer. */
    private static final long ANNOUNCED_PRICE = 700L;

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationEvents events;

    private UUID driverA;
    private UUID driverB;
    private UUID shiftA;
    private UUID shiftB;

    @BeforeEach
    void twoDriversOnShift() {
        emptyRideTables();
        jdbc.update("DELETE FROM fidju.zones");
        jdbc.update(
                "INSERT INTO fidju.zones (id, name, type, geometry, created_at, updated_at) VALUES (?,"
                        + " 'Zone de test fictive', 'SERVICE', ST_SetSRID(ST_GeomFromGeoJSON(?), 4326)::geography,"
                        + " now(), now())",
                UUID.randomUUID(),
                TEST_SERVICE_SQUARE);
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
        insertVehicle(V1, "ZG-811");
        insertVehicle(V2, "ZG-812");
        TestTablets.insert(jdbc, T1, V1);
        TestTablets.insert(jdbc, T2, V2);
        driverA = UUID.randomUUID();
        driverB = UUID.randomUUID();
        shiftA = insertOpenShift(driverA, V1);
        shiftB = insertOpenShift(driverB, V2);
        TestTablets.ensureRoleTablet(jdbc);
    }

    @AfterEach
    void leaveNoRide() {
        emptyRideTables();
        jdbc.update("DELETE FROM fidju.zones");
    }

    private void emptyRideTables() {
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        jdbc.update("DELETE FROM fidju.ride_idempotent_requests");
    }

    // ---------------------------------------------------------------- rôles (x-roles du contrat : DRIVER)

    static Stream<String> allRoles() {
        return ALL_ROLES.stream().sorted();
    }

    @Test
    void theRouteRequiresAToken() throws Exception {
        UUID ride = insertHailedRide(driverA, V1, shiftA, "EN_COURSE", false);

        mvc.perform(put(path(ride)).header(KEY, UUID.randomUUID().toString()))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        assertNoDropoff(ride);
        assertStoredResponseCount(0);
    }

    /**
     * {@code x-roles: [DRIVER]} : les six autres rôles sont refusés par le filtre (403), avant toute lecture de
     * l'en-tête {@code Idempotency-Key} et du corps ; rien n'est mémorisé ni écrit.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("allRoles")
    void onlyTheDriverRoleIsAccepted(String role) throws Exception {
        UUID ride = insertHailedRide(driverA, V1, shiftA, "EN_COURSE", false);
        UUID subject = role.equals("DRIVER") ? driverA : UUID.randomUUID();

        var response = setDropoff(subject, role, ride, UUID.randomUUID(), body(DROPOFF_LAT, DROPOFF_LNG, DROPOFF_LABEL))
                .andReturn().getResponse();

        if (role.equals("DRIVER")) {
            assertThat(response.getStatus()).isEqualTo(200);
        } else {
            assertThat(response.getStatus()).as(role).isEqualTo(403);
            assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("FORBIDDEN");
            assertNoDropoff(ride);
            assertStoredResponseCount(0);
        }
    }

    // ---------------------------------------------------------------- chemin nominal

    @Test
    void theDriverSetsTheDropoffAndTheAnnouncedPriceStaysTheSame() throws Exception {
        UUID ride = insertHailedRide(driverA, V1, shiftA, "EN_COURSE", false);

        setDropoff(driverA, "DRIVER", ride, UUID.randomUUID(), body(DROPOFF_LAT, DROPOFF_LNG, DROPOFF_LABEL))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(header().doesNotExist(RideIdempotency.REPLAYED_HEADER))
                .andExpect(jsonPath("$.id").value(ride.toString()))
                .andExpect(jsonPath("$.status").value("EN_COURSE"))
                .andExpect(jsonPath("$.origin").value("HELEE"))
                // Aucune transition : version inchangée ; la révision avance (websocket.md, section 3.2).
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.revision").value(2))
                .andExpect(jsonPath("$.dropoff.point.lat").value(DROPOFF_LAT))
                .andExpect(jsonPath("$.dropoff.point.lng").value(DROPOFF_LNG))
                .andExpect(jsonPath("$.dropoff.label").value(DROPOFF_LABEL))
                .andExpect(jsonPath("$.announcedPriceXof").value(ANNOUNCED_PRICE))
                .andExpect(jsonPath("$.discountXof").value(0))
                .andExpect(jsonPath("$.amountDueXof").value(ANNOUNCED_PRICE));

        assertThat(jdbc.queryForMap("SELECT status, version, revision, announced_price_xof, discount_xof,"
                        + " amount_due_xof, dropoff_label, ST_Y(dropoff_point::geometry) AS lat,"
                        + " ST_X(dropoff_point::geometry) AS lng FROM fidju.rides WHERE id = ?", ride))
                .containsEntry("status", "EN_COURSE")
                .containsEntry("version", 1L)
                .containsEntry("revision", 2L)
                .containsEntry("announced_price_xof", ANNOUNCED_PRICE)
                .containsEntry("discount_xof", 0L)
                .containsEntry("amount_due_xof", ANNOUNCED_PRICE)
                .containsEntry("dropoff_label", DROPOFF_LABEL);
        // Pas une transition de statut : ni ligne au journal, ni événement RideStatusChanged.
        assertEventCount(ride, 0);
        assertThat(events.stream(RideStatusChanged.class)).isEmpty();

        // getRide sert ensuite la destination.
        as(driverA, "DRIVER", get(RIDES + "/" + ride))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dropoff.label").value(DROPOFF_LABEL))
                .andExpect(jsonPath("$.revision").value(2));
    }

    @Test
    void theDropoffCanBeSetAgainWhileTheRideIsInProgress() throws Exception {
        UUID ride = insertHailedRide(driverA, V1, shiftA, "EN_COURSE", false);
        setDropoff(driverA, "DRIVER", ride, UUID.randomUUID(), body(DROPOFF_LAT, DROPOFF_LNG, DROPOFF_LABEL))
                .andExpect(status().isOk());

        // Autre clé : un nouveau geste, qui remplace la destination (point, libellé et repère ensemble).
        setDropoff(driverA, "DRIVER", ride, UUID.randomUUID(), body(OTHER_LAT, OTHER_LNG, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revision").value(3))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.dropoff.point.lat").value(OTHER_LAT))
                .andExpect(jsonPath("$.dropoff.point.lng").value(OTHER_LNG))
                .andExpect(jsonPath("$.announcedPriceXof").value(ANNOUNCED_PRICE));

        assertThat(jdbc.queryForObject("SELECT dropoff_label FROM fidju.rides WHERE id = ?", String.class, ride))
                .isNull();
        assertThat(jdbc.queryForObject("SELECT revision FROM fidju.rides WHERE id = ?", Long.class, ride))
                .isEqualTo(3L);
    }

    @Test
    void theDeviceTimeIsAcceptedAndNeverARefusal() throws Exception {
        UUID ride = insertHailedRide(driverA, V1, shiftA, "EN_COURSE", false);
        String body = "{\"dropoff\":{\"point\":{\"lat\":0.3,\"lng\":0.6}},\"occurredAt\":\"2020-01-01T00:00:00Z\"}";

        setDropoff(driverA, "DRIVER", ride, UUID.randomUUID(), body).andExpect(status().isOk());
    }

    // ---------------------------------------------------------------- refus

    @Test
    void aDropoffOutsideTheServiceAreaIsRefused() throws Exception {
        UUID ride = insertHailedRide(driverA, V1, shiftA, "EN_COURSE", false);

        expectProblem(setDropoff(driverA, "DRIVER", ride, UUID.randomUUID(), body(1.5, 1.5, null)), 422,
                "OUTSIDE_SERVICE_AREA");

        assertNoDropoff(ride);
        assertThat(jdbc.queryForObject("SELECT revision FROM fidju.rides WHERE id = ?", Long.class, ride))
                .isEqualTo(1L);
    }

    /** Course déjà pourvue d'une destination : une destination hors zone ne la remplace pas. */
    @Test
    void anOutsideDropoffKeepsThePreviousOne() throws Exception {
        UUID ride = insertHailedRide(driverA, V1, shiftA, "EN_COURSE", true);

        expectProblem(setDropoff(driverA, "DRIVER", ride, UUID.randomUUID(), body(1.5, 1.5, null)), 422,
                "OUTSIDE_SERVICE_AREA");

        assertThat(jdbc.queryForObject(
                        "SELECT ST_Y(dropoff_point::geometry) FROM fidju.rides WHERE id = ?", Double.class, ride))
                .isEqualTo(0.3);
    }

    /** Course saisie par l'opérateur ou commandée par le passager : destination non modifiable par le chauffeur. */
    @ParameterizedTest(name = "{0}")
    @CsvSource({"OPERATEUR", "APP"})
    void aRideOfAnotherOriginIsNotEditable(String origin) throws Exception {
        UUID ride = insertRide(origin, driverA, V1, shiftA, "EN_COURSE", true);

        expectProblem(setDropoff(driverA, "DRIVER", ride, UUID.randomUUID(), body(DROPOFF_LAT, DROPOFF_LNG, null)),
                409, "DROPOFF_NOT_EDITABLE");

        assertThat(jdbc.queryForObject(
                        "SELECT ST_Y(dropoff_point::geometry) FROM fidju.rides WHERE id = ?", Double.class, ride))
                .isEqualTo(0.3);
        assertThat(jdbc.queryForObject("SELECT revision FROM fidju.rides WHERE id = ?", Long.class, ride))
                .isEqualTo(1L);
    }

    /** Course hélée au statut {@code TERMINEE}, {@code PAYEE} ou {@code ANNULEE} : plus modifiable. */
    @ParameterizedTest(name = "{0}")
    @EnumSource(value = RideStatus.class, names = {"TERMINEE", "PAYEE", "ANNULEE"})
    void aHailedRideOutsideInProgressIsNotEditable(RideStatus status) throws Exception {
        UUID ride = insertHailedRide(driverA, V1, shiftA, status.name(), true);

        expectProblem(setDropoff(driverA, "DRIVER", ride, UUID.randomUUID(), body(OTHER_LAT, OTHER_LNG, null)), 409,
                "DROPOFF_NOT_EDITABLE");

        assertThat(jdbc.queryForObject("SELECT revision FROM fidju.rides WHERE id = ?", Long.class, ride))
                .isEqualTo(1L);
    }

    /** Course inconnue, sans chauffeur, d'un autre chauffeur ou identifiant mal formé : 404. */
    @Test
    void anUnknownOrForeignRideIsNotFound() throws Exception {
        expectProblem(setDropoff(driverA, "DRIVER", UUID.randomUUID(), UUID.randomUUID(),
                body(DROPOFF_LAT, DROPOFF_LNG, null)), 404, "RESOURCE_NOT_FOUND");
        UUID foreign = insertHailedRide(driverB, V2, shiftB, "EN_COURSE", false);
        expectProblem(setDropoff(driverA, "DRIVER", foreign, UUID.randomUUID(), body(DROPOFF_LAT, DROPOFF_LNG, null)),
                404, "RESOURCE_NOT_FOUND");
        expectProblem(as(driverA, "DRIVER", put(RIDES + "/pas-un-uuid/dropoff")
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(DROPOFF_LAT, DROPOFF_LNG, null))), 404, "RESOURCE_NOT_FOUND");
        assertNoDropoff(foreign);
    }

    /** Un chauffeur appelant depuis la tablette d'un autre véhicule que celui de la course ne la voit pas. */
    @Test
    void aDriverOnAnotherVehicleTabletIsNotFound() throws Exception {
        UUID ride = insertHailedRide(driverA, V1, shiftA, "EN_COURSE", false);
        String fromOtherTablet = TestTokens.driverOn(T2).subject(driverA.toString()).bearer();

        expectProblem(mvc.perform(put(path(ride))
                        .header(HttpHeaders.AUTHORIZATION, fromOtherTablet)
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(DROPOFF_LAT, DROPOFF_LNG, null))), 404, "RESOURCE_NOT_FOUND");
        assertNoDropoff(ride);
    }

    // ---------------------------------------------------------------- corps et en-tête

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
        "corps sans destination|{}|dropoff",
        "destination sans point|{\"dropoff\":{\"label\":\"x\"}}|dropoff.point",
        "latitude hors bornes|{\"dropoff\":{\"point\":{\"lat\":91,\"lng\":0.2}}}|dropoff.point.lat",
        "longitude absente|{\"dropoff\":{\"point\":{\"lat\":0.1}}}|dropoff.point.lng",
        "heure sans fuseau|{\"dropoff\":{\"point\":{\"lat\":0.1,\"lng\":0.2}},\"occurredAt\":\"2026-11-07T08:00:00\"}"
                + "|occurredAt",
    })
    void anInvalidBodyIsRefusedOnItsFieldBeforeAnything(String name, String body, String field) throws Exception {
        UUID ride = insertHailedRide(driverA, V1, shiftA, "EN_COURSE", false);

        expectProblem(setDropoff(driverA, "DRIVER", ride, UUID.randomUUID(), body), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value(field));

        assertNoDropoff(ride);
        assertStoredResponseCount(0);
    }

    @Test
    void aTooLongLabelIsRefused() throws Exception {
        UUID ride = insertHailedRide(driverA, V1, shiftA, "EN_COURSE", false);

        expectProblem(setDropoff(driverA, "DRIVER", ride, UUID.randomUUID(), body(0.3, 0.6, "x".repeat(201))), 400,
                "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("dropoff.label"));
        assertNoDropoff(ride);
    }

    @Test
    void theIdempotencyKeyIsRequiredAndIsAUuid() throws Exception {
        UUID ride = insertHailedRide(driverA, V1, shiftA, "EN_COURSE", false);
        MockHttpServletRequestBuilder noKey = put(path(ride))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(DROPOFF_LAT, DROPOFF_LNG, null));
        MockHttpServletRequestBuilder badKey = put(path(ride))
                .header(KEY, "pas-un-uuid")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(DROPOFF_LAT, DROPOFF_LNG, null));

        expectProblem(as(driverA, "DRIVER", noKey), 400, "IDEMPOTENCY_KEY_MISSING");
        expectProblem(as(driverA, "DRIVER", badKey), 400, "VALIDATION_ERROR");

        assertNoDropoff(ride);
        assertStoredResponseCount(0);
    }

    // ---------------------------------------------------------------- idempotence

    @Test
    void replayingTheSameRequestReturnsTheSameResponseWithoutASecondWrite() throws Exception {
        UUID ride = insertHailedRide(driverA, V1, shiftA, "EN_COURSE", false);
        UUID key = UUID.randomUUID();
        String body = body(DROPOFF_LAT, DROPOFF_LNG, DROPOFF_LABEL);

        String first = setDropoff(driverA, "DRIVER", ride, key, body)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String replay = setDropoff(driverA, "DRIVER", ride, key, body)
                .andExpect(status().isOk())
                .andExpect(header().string(RideIdempotency.REPLAYED_HEADER, "true"))
                .andReturn().getResponse().getContentAsString();

        assertThat(JSON.readTree(replay)).isEqualTo(JSON.readTree(first));
        assertThat(jdbc.queryForObject("SELECT revision FROM fidju.rides WHERE id = ?", Long.class, ride))
                .isEqualTo(2L);
        assertStoredResponseCount(1);

        // Même clé, autre corps (autre point, autre libellé, heure du geste) ou autre course : refusé.
        expectProblem(setDropoff(driverA, "DRIVER", ride, key, body(OTHER_LAT, OTHER_LNG, DROPOFF_LABEL)), 422,
                "IDEMPOTENCY_KEY_REUSED");
        expectProblem(setDropoff(driverA, "DRIVER", ride, key, body(DROPOFF_LAT, DROPOFF_LNG, OTHER_LABEL)), 422,
                "IDEMPOTENCY_KEY_REUSED");
        expectProblem(setDropoff(driverA, "DRIVER", ride, key,
                        body.substring(0, body.length() - 1) + ",\"occurredAt\":\"2026-11-07T08:00:00Z\"}"), 422,
                "IDEMPOTENCY_KEY_REUSED");
        UUID other = insertHailedRide(driverA, V1, shiftA, "ANNULEE", false);
        expectProblem(setDropoff(driverA, "DRIVER", other, key, body), 422, "IDEMPOTENCY_KEY_REUSED");
        assertThat(jdbc.queryForObject("SELECT revision FROM fidju.rides WHERE id = ?", Long.class, ride))
                .isEqualTo(2L);
    }

    /** Refus mémorisé avec la clé : le renvoi de la même requête rejoue le refus. */
    @Test
    void aRefusalIsStoredAndReplayedWithTheSameKey() throws Exception {
        UUID ride = insertHailedRide(driverA, V1, shiftA, "EN_COURSE", false);
        UUID key = UUID.randomUUID();
        String outside = body(1.5, 1.5, null);

        expectProblem(setDropoff(driverA, "DRIVER", ride, key, outside), 422, "OUTSIDE_SERVICE_AREA");
        expectProblem(setDropoff(driverA, "DRIVER", ride, key, outside), 422, "OUTSIDE_SERVICE_AREA")
                .andExpect(header().string(RideIdempotency.REPLAYED_HEADER, "true"));

        assertStoredResponseCount(1);
        assertNoDropoff(ride);
    }

    /** Règle « Tablette appelante » (ADR 0040, point 5) : même clé et même corps depuis une autre tablette. */
    @Test
    void replayingFromAnotherTabletIsRefusedAsAReusedKey() throws Exception {
        UUID ride = insertHailedRide(driverA, V1, shiftA, "EN_COURSE", false);
        UUID key = UUID.randomUUID();
        String body = body(DROPOFF_LAT, DROPOFF_LNG, null);
        setDropoff(driverA, "DRIVER", ride, key, body).andExpect(status().isOk());

        String fromOtherTablet = TestTokens.driverOn(T2).subject(driverA.toString()).bearer();
        expectProblem(mvc.perform(put(path(ride))
                                .header(HttpHeaders.AUTHORIZATION, fromOtherTablet)
                                .header(KEY, key.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body)),
                        422, "IDEMPOTENCY_KEY_REUSED")
                .andExpect(header().doesNotExist(RideIdempotency.REPLAYED_HEADER));
    }

    /**
     * Règle « Tablette appelante » (ADR 0040, point 5) : après un succès, la tablette est dissociée de son véhicule ;
     * le rejeu de la même requête (même clé, même tablette) reçoit {@code 404 RESOURCE_NOT_FOUND}, sans rien rejouer.
     */
    @Test
    void replayingAfterTheTabletLeftTheVehicleIsNotFound() throws Exception {
        UUID ride = insertHailedRide(driverA, V1, shiftA, "EN_COURSE", false);
        UUID key = UUID.randomUUID();
        String body = body(DROPOFF_LAT, DROPOFF_LNG, DROPOFF_LABEL);
        String tabletToken = bearer(driverA, "DRIVER");
        mvc.perform(put(path(ride))
                        .header(HttpHeaders.AUTHORIZATION, tabletToken)
                        .header(KEY, key.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        jdbc.update("UPDATE fidju.tablets SET vehicle_id = NULL, associated_at = NULL WHERE id = ?", T1);

        String replay = expectProblem(mvc.perform(put(path(ride))
                                .header(HttpHeaders.AUTHORIZATION, tabletToken)
                                .header(KEY, key.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body)),
                        404, "RESOURCE_NOT_FOUND")
                .andExpect(header().doesNotExist(RideIdempotency.REPLAYED_HEADER))
                .andReturn().getResponse().getContentAsString();
        assertThat(replay).doesNotContain(DROPOFF_LABEL);
        assertStoredResponseCount(1);
    }

    // ---------------------------------------------------------------- journaux

    @Test
    void noCoordinateNorPlaceLabelReachesTheLogs(CapturedOutput output) throws Exception {
        UUID ride = insertHailedRide(driverA, V1, shiftA, "EN_COURSE", false);

        setDropoff(driverA, "DRIVER", ride, UUID.randomUUID(), body(DROPOFF_LAT, DROPOFF_LNG, DROPOFF_LABEL))
                .andExpect(status().isOk());
        expectProblem(setDropoff(driverA, "DRIVER", ride, UUID.randomUUID(), body(1.4646464646, 1.4646464646, null)),
                422, "OUTSIDE_SERVICE_AREA");
        expectProblem(setDropoff(driverA, "DRIVER", ride, UUID.randomUUID(), body(91.8181818181, 0.5, null)), 400,
                "VALIDATION_ERROR");

        assertThat(output.getAll())
                .contains(ride.toString())
                .doesNotContain(String.valueOf(DROPOFF_LAT))
                .doesNotContain(String.valueOf(DROPOFF_LNG))
                .doesNotContain(DROPOFF_LABEL)
                .doesNotContain("1.4646464646")
                .doesNotContain("91.8181818181");
    }

    // ---------------------------------------------------------------- outils

    private static String path(UUID ride) {
        return RIDES + "/" + ride + "/dropoff";
    }

    /** Corps {@code RideDropoffUpdate} ; {@code label} nul : sans libellé. */
    private static String body(double lat, double lng, String label) {
        return "{\"dropoff\":{\"point\":{\"lat\":" + lat + ",\"lng\":" + lng + "}"
                + (label == null ? "" : ",\"label\":\"" + label + "\"") + "}}";
    }

    private ResultActions setDropoff(UUID subject, String role, UUID ride, UUID key, String body) throws Exception {
        return as(subject, role, put(path(ride))
                .header(KEY, key.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    /** Jeton du rôle ; un chauffeur appelle depuis la tablette du véhicule de son service ({@link #tabletOfDriver}). */
    private String bearer(UUID subject, String role) {
        TestTokens.Builder token = role.equals("DRIVER")
                ? TestTokens.driverOn(tabletOfDriver(subject))
                : TestTokens.tokenFor(role);
        return token.subject(subject.toString()).bearer();
    }

    private ResultActions as(UUID subject, String role, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer(subject, role)));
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

    private void assertNoDropoff(UUID ride) {
        assertThat(jdbc.queryForObject("SELECT dropoff_point IS NULL FROM fidju.rides WHERE id = ?", Boolean.class,
                        ride))
                .isTrue();
    }

    private void assertEventCount(UUID ride, int expected) {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.ride_events WHERE ride_id = ?", Integer.class, ride))
                .isEqualTo(expected);
    }

    private void assertStoredResponseCount(int expected) {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.ride_idempotent_requests", Integer.class))
                .isEqualTo(expected);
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
                        + " VALUES (?, ?, ?, 'OPEN', '2026-11-07T06:00:00Z', 1000)",
                id,
                driver,
                vehicle);
        return id;
    }

    /**
     * Course hélée écrite directement, version et révision à 1, prix {@link #ANNOUNCED_PRICE} sans réduction, en
     * espèces ; avec une destination fictive en (0,3 ; 0,4) si {@code withDropoff}.
     */
    private UUID insertHailedRide(UUID driver, UUID vehicle, UUID shift, String status, boolean withDropoff) {
        return insertRide("HELEE", driver, vehicle, shift, status, withDropoff);
    }

    /**
     * Course écrite directement. Course saisie par l'opérateur : client fictif et estimation ; course hélée ou
     * commandée par l'app : sans client ici (jamais lu par ce test).
     */
    private UUID insertRide(String origin, UUID driver, UUID vehicle, UUID shift, String status, boolean withDropoff) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        boolean operator = origin.equals("OPERATEUR");
        boolean started = !operator || Set.of("EN_COURSE", "TERMINEE", "PAYEE").contains(status);
        boolean cancelled = status.equals("ANNULEE");
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, customer_phone, customer_name, customer_language, price_estimate_id,"
                        + " created_at, accepted_at, started_at, cancelled_at, cancelled_by_user_id, cancelled_by_role,"
                        + " cancellation_reason, cancelled_from_status, passenger_id) VALUES (?, ?, ?, 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " CASE WHEN ? THEN ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography END, ?, ?, 0, ?, 'CASH',"
                        + " ?, ?, ?, ?, now(), CASE WHEN ? THEN now() END, CASE WHEN ? THEN now() END,"
                        + " CASE WHEN ? THEN now() END, ?, ?, ?, ?, ?)",
                id,
                origin,
                status,
                driver,
                vehicle,
                shift,
                withDropoff,
                fare,
                ANNOUNCED_PRICE,
                ANNOUNCED_PRICE,
                operator ? "+221700000007" : null,
                operator ? "Client Fictif Destination" : null,
                operator ? "fr" : null,
                operator ? UUID.randomUUID() : null,
                operator,
                started,
                cancelled,
                cancelled ? driver : null,
                cancelled ? "DRIVER" : null,
                cancelled ? "Motif fictif" : null,
                cancelled ? "ACCEPTEE" : null,
                origin.equals("APP") ? UUID.randomUUID() : null);
        return id;
    }

    /** Tablette du véhicule du service le plus récent du chauffeur (ADR 0040), celle de V1 s'il n'en a pas. */
    private UUID tabletOfDriver(UUID driver) {
        List<UUID> vehicles = jdbc.query(
                "SELECT vehicle_id FROM fidju.shifts WHERE driver_id = ? ORDER BY started_at DESC",
                (row, index) -> row.getObject(1, UUID.class),
                driver);
        return !vehicles.isEmpty() && V2.equals(vehicles.get(0)) ? T2 : T1;
    }
}
