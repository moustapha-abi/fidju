package sn.fidju.safety;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.sql.Timestamp;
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
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Notation d'une course ({@code rateRide}, L1-SAF-02, partie 1) de bout en bout dans le cœur : jetons signés localement
 * et contrôles réels de la sécurité, contrôleur, idempotence, service, module Courses (vraies courses écrites en base,
 * d'origine {@code APP} et {@code OPERATEUR}) et vraie base PostgreSQL (Testcontainers).
 *
 * <p><strong>Données de test fictives</strong> : identifiants aléatoires, commentaires inventés, numéro de test.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class SafetyRatingApiIntegrationTests {

    private static final String RATINGS = "/api/v1/safety/ratings";
    private static final String KEY = "Idempotency-Key";

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000006e1");
    private static final UUID V2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000006e2");
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000006f1");
    private static final UUID T2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000006f2");

    private static final String PHONE = "+221700000008";
    private static final String SECRET_COMMENT = "commentaire-fictif-a-ne-jamais-journaliser";

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    private UUID driver;
    private UUID shift;

    @BeforeEach
    void aVehicleAndADriverOnShift() {
        clean();
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
        insertVehicle(V1, "ZG-711");
        insertVehicle(V2, "ZG-712");
        TestTablets.insert(jdbc, T1, V1);
        TestTablets.insert(jdbc, T2, V2);
        TestTablets.ensureRoleTablet(jdbc);
        driver = UUID.randomUUID();
        shift = insertOpenShift(driver, V1);
    }

    @AfterEach
    void leaveNothing() {
        clean();
        jdbc.update("DELETE FROM fidju.shifts");
    }

    private void clean() {
        jdbc.update("DELETE FROM fidju.ratings");
        jdbc.update("DELETE FROM fidju.alerts");
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        jdbc.update("DELETE FROM fidju.safety_idempotent_requests");
    }

    // ---------------------------------------------------------------- rôles (x-roles du contrat)

    static Stream<String> allRoles() {
        return ALL_ROLES.stream().sorted();
    }

    @Test
    void theRouteRequiresAToken() throws Exception {
        UUID ride = insertAppRide("TERMINEE", UUID.randomUUID());

        mvc.perform(post(RATINGS)
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(ride, 5)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        assertThat(ratingCount()).isZero();
    }

    /** rateRide : PASSENGER, DRIVER ; les rôles du back-office et la tablette sont refusés (403). */
    @ParameterizedTest(name = "rateRide en {0}")
    @MethodSource("allRoles")
    void rateRideAcceptsExactlyTheRolesOfTheContract(String role) throws Exception {
        UUID passenger = UUID.randomUUID();
        UUID ride = insertAppRide("TERMINEE", passenger);
        UUID subject = switch (role) {
            case "DRIVER" -> driver;
            case "PASSENGER" -> passenger;
            default -> UUID.randomUUID();
        };

        var response = rate(subject, role, UUID.randomUUID(), body(ride, 5)).andReturn().getResponse();

        switch (role) {
            case "DRIVER", "PASSENGER" -> assertThat(response.getStatus()).as(role).isEqualTo(201);
            default -> {
                assertThat(response.getStatus()).as(role).isEqualTo(403);
                assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("FORBIDDEN");
                assertThat(ratingCount()).isZero();
            }
        }
    }

    // ---------------------------------------------------------------- notation

    @ParameterizedTest
    @ValueSource(strings = {"TERMINEE", "PAYEE"})
    void thePassengerRatesTheAssignedDriverWithAServerTimestamp(String status) throws Exception {
        UUID passenger = UUID.randomUUID();
        UUID ride = insertAppRide(status, passenger);
        Instant before = Instant.now().minusSeconds(1);

        // L'appareil envoie une heure de 2001 : elle est ignorée, l'heure est celle du serveur.
        String response = rate(
                        passenger,
                        "PASSENGER",
                        UUID.randomUUID(),
                        "{\"rideId\":\"" + ride + "\",\"score\":4,\"comment\":\"Course agréable\","
                                + "\"createdAt\":\"2001-01-01T00:00:00Z\"}")
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.id").value(notNullValue()))
                .andExpect(jsonPath("$.rideId").value(ride.toString()))
                .andExpect(jsonPath("$.rater.userId").value(passenger.toString()))
                .andExpect(jsonPath("$.rater.role").value("PASSENGER"))
                .andExpect(jsonPath("$.targetUserId").value(driver.toString()))
                .andExpect(jsonPath("$.score").value(4))
                .andExpect(jsonPath("$.comment").value("Course agréable"))
                .andReturn().getResponse().getContentAsString();

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT rater_user_id, rater_role, target_user_id, score, comment, created_at FROM fidju.ratings"
                        + " WHERE id = ?::uuid",
                (String) JsonPath.read(response, "$.id"));
        assertThat(row.get("rater_user_id")).isEqualTo(passenger);
        assertThat(row.get("rater_role")).isEqualTo("PASSENGER");
        assertThat(row.get("target_user_id")).isEqualTo(driver);
        assertThat(((Number) row.get("score")).intValue()).isEqualTo(4);
        assertThat(row.get("comment")).isEqualTo("Course agréable");
        Instant stored = ((Timestamp) row.get("created_at")).toInstant();
        assertThat(stored).isBetween(before, Instant.now().plusSeconds(1));
        assertThat(Instant.parse(JsonPath.read(response, "$.createdAt"))).isBetween(before, Instant.now().plusSeconds(1));
    }

    @ParameterizedTest
    @ValueSource(strings = {"TERMINEE", "PAYEE"})
    void theAssignedDriverRatesThePassengerAndNeverReceivesTheirAccountIdentifier(String status) throws Exception {
        UUID passenger = UUID.randomUUID();
        UUID ride = insertAppRide(status, passenger);

        String response = rate(driver, "DRIVER", UUID.randomUUID(), body(ride, 2))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.rater.userId").value(driver.toString()))
                .andExpect(jsonPath("$.rater.role").value("DRIVER"))
                .andExpect(jsonPath("$.score").value(2))
                .andExpect(jsonPath("$.targetUserId").value(org.hamcrest.Matchers.nullValue()))
                .andReturn().getResponse().getContentAsString();

        // ADR 0069, décision 3 : l'identifiant du compte du passager ne sort pas vers le chauffeur.
        assertThat(response).doesNotContain(passenger.toString());
        assertThat(jdbc.queryForObject(
                        "SELECT target_user_id FROM fidju.ratings WHERE ride_id = ? AND rater_role = 'DRIVER'",
                        UUID.class,
                        ride))
                .isEqualTo(passenger);
    }

    @Test
    void theDriverRatesAClientWithoutAccount() throws Exception {
        UUID ride = insertOperatorRide("TERMINEE");

        rate(driver, "DRIVER", UUID.randomUUID(), body(ride, 3))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.targetUserId").value(org.hamcrest.Matchers.nullValue()));
        assertThat(jdbc.queryForObject("SELECT target_user_id FROM fidju.ratings", UUID.class)).isNull();
    }

    @Test
    void bothPeopleCanRateTheSameRideOnce() throws Exception {
        UUID passenger = UUID.randomUUID();
        UUID ride = insertAppRide("TERMINEE", passenger);

        rate(passenger, "PASSENGER", UUID.randomUUID(), body(ride, 5)).andExpect(status().isCreated());
        rate(driver, "DRIVER", UUID.randomUUID(), body(ride, 4)).andExpect(status().isCreated());

        assertThat(ratingCount()).isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 5})
    void theBoundsOfTheScoreAreAccepted(int score) throws Exception {
        UUID ride = insertAppRide("TERMINEE", UUID.randomUUID());

        rate(driver, "DRIVER", UUID.randomUUID(), body(ride, score)).andExpect(status().isCreated());
    }

    @Test
    void aCommentOfOneThousandCharactersIsAccepted() throws Exception {
        UUID ride = insertAppRide("TERMINEE", UUID.randomUUID());

        rate(driver, "DRIVER", UUID.randomUUID(), body(ride, 3, "é".repeat(1000))).andExpect(status().isCreated());
        assertThat(jdbc.queryForObject("SELECT char_length(comment) FROM fidju.ratings", Integer.class)).isEqualTo(1000);
    }

    // ---------------------------------------------------------------- refus

    @ParameterizedTest
    @ValueSource(strings = {"ACCEPTEE", "SUR_PLACE", "EN_COURSE"})
    void aRideThatIsNotFinishedIsRefusedWithRideNotFinished(String status) throws Exception {
        UUID passenger = UUID.randomUUID();
        UUID ride = insertAppRide(status, passenger);

        expectProblem(rate(passenger, "PASSENGER", UUID.randomUUID(), body(ride, 5)), 409, "RIDE_NOT_FINISHED");
        expectProblem(rate(driver, "DRIVER", UUID.randomUUID(), body(ride, 5)), 409, "RIDE_NOT_FINISHED");
        assertThat(ratingCount()).isZero();
    }

    @Test
    void aSecondRatingByTheSameAuthorIsRefusedWithRatingAlreadySubmitted() throws Exception {
        UUID passenger = UUID.randomUUID();
        UUID ride = insertAppRide("TERMINEE", passenger);

        rate(passenger, "PASSENGER", UUID.randomUUID(), body(ride, 5)).andExpect(status().isCreated());
        // Autre clé d'idempotence, autre note : c'est une seconde note, refusée.
        expectProblem(rate(passenger, "PASSENGER", UUID.randomUUID(), body(ride, 1)), 409, "RATING_ALREADY_SUBMITTED");
        rate(driver, "DRIVER", UUID.randomUUID(), body(ride, 4)).andExpect(status().isCreated());
        expectProblem(rate(driver, "DRIVER", UUID.randomUUID(), body(ride, 4)), 409, "RATING_ALREADY_SUBMITTED");

        assertThat(ratingCount()).isEqualTo(2);
        assertThat(jdbc.queryForObject(
                        "SELECT score FROM fidju.ratings WHERE rater_role = 'PASSENGER'", Integer.class))
                .isEqualTo(5);
    }

    @Test
    void anUnknownRideIsNotFound() throws Exception {
        expectProblem(rate(driver, "DRIVER", UUID.randomUUID(), body(UUID.randomUUID(), 5)), 404, "RESOURCE_NOT_FOUND");
        expectProblem(
                rate(UUID.randomUUID(), "PASSENGER", UUID.randomUUID(), body(UUID.randomUUID(), 5)),
                404,
                "RESOURCE_NOT_FOUND");
        assertThat(ratingCount()).isZero();
    }

    /** Une personne étrangère à la course reçoit 404, comme pour {@code triggerSafetyAlert} : l'existence n'est pas révélée. */
    @Test
    void aForeignCallerIsRefusedWithNotFound() throws Exception {
        UUID ride = insertAppRide("TERMINEE", UUID.randomUUID());
        UUID otherDriver = UUID.randomUUID();
        insertOpenShift(otherDriver, V2);

        expectProblem(rate(UUID.randomUUID(), "PASSENGER", UUID.randomUUID(), body(ride, 5)), 404, "RESOURCE_NOT_FOUND");
        expectProblem(rate(otherDriver, "DRIVER", UUID.randomUUID(), body(ride, 5)), 404, "RESOURCE_NOT_FOUND");
        // Le chauffeur attribué, depuis la tablette d'un autre véhicule.
        expectProblem(
                mvc.perform(post(RATINGS)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.driverOn(T2).subject(driver.toString()).bearer())
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(ride, 5))),
                404,
                "RESOURCE_NOT_FOUND");
        assertThat(ratingCount()).isZero();
    }

    @Test
    void theIdempotencyKeyIsRequired() throws Exception {
        UUID ride = insertAppRide("TERMINEE", UUID.randomUUID());

        expectProblem(
                mvc.perform(post(RATINGS)
                        .header(HttpHeaders.AUTHORIZATION, bearer(driver, "DRIVER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(ride, 5))),
                400,
                "IDEMPOTENCY_KEY_MISSING");
        assertThat(ratingCount()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "6", "-1", "4.5", "\"5\"x", "null", "true"})
    void aScoreOutsideOneToFiveOrNotAnIntegerIsRefused(String score) throws Exception {
        UUID ride = insertAppRide("TERMINEE", UUID.randomUUID());

        expectProblem(
                rate(driver, "DRIVER", UUID.randomUUID(), "{\"rideId\":\"" + ride + "\",\"score\":" + score + "}"),
                400,
                "VALIDATION_ERROR");
        assertThat(ratingCount()).isZero();
        assertThat(storedResponses()).isZero();
    }

    @Test
    void anInvalidBodyIsRefusedBeforeAnythingIsStored() throws Exception {
        UUID ride = insertAppRide("TERMINEE", UUID.randomUUID());

        expectProblem(rate(driver, "DRIVER", UUID.randomUUID(), "{}"), 400, "VALIDATION_ERROR");
        expectProblem(rate(driver, "DRIVER", UUID.randomUUID(), "{\"score\":5}"), 400, "VALIDATION_ERROR");
        expectProblem(rate(driver, "DRIVER", UUID.randomUUID(), "{\"rideId\":\"" + ride + "\"}"), 400, "VALIDATION_ERROR");
        expectProblem(
                rate(driver, "DRIVER", UUID.randomUUID(), "{\"rideId\":\"pas-un-uuid\",\"score\":5}"),
                400,
                "VALIDATION_ERROR");
        expectProblem(rate(driver, "DRIVER", UUID.randomUUID(), body(ride, 3, "a".repeat(1001))), 400, "VALIDATION_ERROR");
        expectProblem(rate(driver, "DRIVER", UUID.randomUUID(), "pas du json"), 400, "VALIDATION_ERROR");
        assertThat(ratingCount()).isZero();
        assertThat(storedResponses()).isZero();
    }

    // ---------------------------------------------------------------- idempotence

    @Test
    void replayingTheSameRequestCountsTheRatingOnce() throws Exception {
        UUID ride = insertAppRide("TERMINEE", UUID.randomUUID());
        UUID key = UUID.randomUUID();

        String first = rate(driver, "DRIVER", key, body(ride, 4, "ok"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String second = rate(driver, "DRIVER", key, body(ride, 4, "ok"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andReturn().getResponse().getContentAsString();

        assertThat(second).isEqualTo(first);
        assertThat((String) JsonPath.read(second, "$.id")).isEqualTo(JsonPath.read(first, "$.id"));
        assertThat(ratingCount()).isEqualTo(1);
        assertThat(storedResponses()).isEqualTo(1);
    }

    @Test
    void replayingARefusalReturnsTheSameRefusal() throws Exception {
        UUID passenger = UUID.randomUUID();
        UUID ride = insertAppRide("EN_COURSE", passenger);
        UUID key = UUID.randomUUID();

        expectProblem(rate(passenger, "PASSENGER", key, body(ride, 5)), 409, "RIDE_NOT_FINISHED");
        expectProblem(rate(passenger, "PASSENGER", key, body(ride, 5)), 409, "RIDE_NOT_FINISHED")
                .andExpect(header().string("Idempotent-Replayed", "true"));
        assertThat(ratingCount()).isZero();
    }

    /**
     * ADR 0069, décision 3 : la réponse mémorisée est celle que le chauffeur a reçue, déjà masquée. Ni la réponse
     * d'origine, ni le rejeu, ni la colonne {@code response_body} ne portent l'identifiant du compte du passager.
     */
    @Test
    void theReplayedRatingOfTheDriverNeverCarriesThePassengerAccountIdentifier() throws Exception {
        UUID passenger = UUID.randomUUID();
        UUID ride = insertAppRide("TERMINEE", passenger);
        UUID key = UUID.randomUUID();

        String first = rate(driver, "DRIVER", key, body(ride, 4))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.targetUserId").value(org.hamcrest.Matchers.nullValue()))
                .andReturn().getResponse().getContentAsString();
        String replayed = rate(driver, "DRIVER", key, body(ride, 4))
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.targetUserId").value(org.hamcrest.Matchers.nullValue()))
                .andReturn().getResponse().getContentAsString();

        assertThat(first).doesNotContain(passenger.toString());
        assertThat(replayed).doesNotContain(passenger.toString());
        String stored = jdbc.queryForObject(
                "SELECT response_body FROM fidju.safety_idempotent_requests WHERE caller_id = ? AND idempotency_key = ?",
                String.class,
                driver,
                key);
        assertThat(stored).isNotNull().doesNotContain(passenger.toString());
        assertThat(ratingCount()).isEqualTo(1);
    }

    /**
     * Réponse mémorisée avant le contrat 3.15.0 : elle portait {@code targetUserId}. Le masquage est fait à la
     * restitution, pas au corps stocké ; le rejeu au chauffeur rend {@code null}.
     */
    @Test
    void aRatingResponseStoredBeforeThe3150ContractIsMaskedOnReplay() throws Exception {
        UUID passenger = UUID.randomUUID();
        UUID ride = insertAppRide("TERMINEE", passenger);
        UUID key = UUID.randomUUID();

        rate(driver, "DRIVER", key, body(ride, 4)).andExpect(status().isCreated());
        int updated = jdbc.update(
                "UPDATE fidju.safety_idempotent_requests SET response_body = jsonb_set(response_body::jsonb,"
                        + " '{targetUserId}', to_jsonb(?::text))::text WHERE caller_id = ? AND idempotency_key = ?",
                passenger.toString(),
                driver,
                key);
        assertThat(updated).isEqualTo(1);

        String replayed = rate(driver, "DRIVER", key, body(ride, 4))
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.targetUserId").value(org.hamcrest.Matchers.nullValue()))
                .andReturn().getResponse().getContentAsString();

        assertThat(replayed).doesNotContain(passenger.toString());
        assertThat(ratingCount()).isEqualTo(1);
    }

    @Test
    void theSameKeyWithAnotherBodyIsRefused() throws Exception {
        UUID ride = insertAppRide("TERMINEE", UUID.randomUUID());
        UUID key = UUID.randomUUID();

        rate(driver, "DRIVER", key, body(ride, 4)).andExpect(status().isCreated());
        expectProblem(rate(driver, "DRIVER", key, body(ride, 1)), 422, "IDEMPOTENCY_KEY_REUSED");

        assertThat(ratingCount()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT score FROM fidju.ratings", Integer.class)).isEqualTo(4);
    }

    // ---------------------------------------------------------------- base de données

    @Test
    void theSchemaRefusesADuplicateAnOutOfRangeScoreAndAnUpdateByTheApplicationRole() throws Exception {
        UUID passenger = UUID.randomUUID();
        UUID ride = insertAppRide("TERMINEE", passenger);
        rate(passenger, "PASSENGER", UUID.randomUUID(), body(ride, 5)).andExpect(status().isCreated());

        assertThatThrownBy(() -> insertRating(ride, passenger, "PASSENGER", driver, 3))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> insertRating(ride, UUID.randomUUID(), "DRIVER", passenger, 0))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> insertRating(ride, UUID.randomUUID(), "DRIVER", passenger, 6))
                .isInstanceOf(DataAccessException.class);
        // Un passager vise toujours un chauffeur.
        assertThatThrownBy(() -> insertRating(ride, UUID.randomUUID(), "PASSENGER", null, 4))
                .isInstanceOf(DataAccessException.class);
        // Une note n'est jamais modifiée : fidju_app n'a pas le droit UPDATE (afterMigrate.sql).
        assertThatThrownBy(() -> jdbc.update("UPDATE fidju.ratings SET score = 1")).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE fidju.ratings SET created_at = now()"))
                .isInstanceOf(DataAccessException.class);
        assertThat(ratingCount()).isEqualTo(1);
    }

    // ---------------------------------------------------------------- journaux

    @Test
    void theLogsCarryNeitherTheCommentNorTheNumber(CapturedOutput output) throws Exception {
        UUID ride = insertAppRide("TERMINEE", UUID.randomUUID());

        rate(driver, "DRIVER", UUID.randomUUID(), body(ride, 2, SECRET_COMMENT)).andExpect(status().isCreated());

        assertThat(output.getAll()).doesNotContain(SECRET_COMMENT, PHONE);
    }

    // ---------------------------------------------------------------- outils

    private static String body(UUID ride, int score) {
        return "{\"rideId\":\"" + ride + "\",\"score\":" + score + "}";
    }

    private static String body(UUID ride, int score, String comment) {
        return "{\"rideId\":\"" + ride + "\",\"score\":" + score + ",\"comment\":\"" + comment + "\"}";
    }

    private ResultActions rate(UUID subject, String role, UUID key, String body) throws Exception {
        return mvc.perform(post(RATINGS)
                .header(HttpHeaders.AUTHORIZATION, bearer(subject, role))
                .header(KEY, key.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    /** Jeton du rôle ; un chauffeur appelle depuis la tablette du véhicule de son service. */
    private String bearer(UUID subject, String role) {
        TestTokens.Builder token = role.equals("DRIVER")
                ? TestTokens.driverOn(tabletOfDriver(subject))
                : TestTokens.tokenFor(role);
        return token.subject(subject.toString()).bearer();
    }

    private UUID tabletOfDriver(UUID who) {
        List<UUID> vehicles = jdbc.query(
                "SELECT vehicle_id FROM fidju.shifts WHERE driver_id = ? ORDER BY started_at DESC",
                (row, index) -> row.getObject(1, UUID.class),
                who);
        return !vehicles.isEmpty() && V2.equals(vehicles.get(0)) ? T2 : T1;
    }

    private static ResultActions expectProblem(ResultActions actions, int status, String code) throws Exception {
        return actions.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.type").value(
                        "https://fidju.sn/problems/" + code.toLowerCase(Locale.ROOT).replace('_', '-')))
                .andExpect(jsonPath("$.detail").value(notNullValue()));
    }

    private int ratingCount() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.ratings", Integer.class);
    }

    private int storedResponses() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.safety_idempotent_requests", Integer.class);
    }

    private void insertRating(UUID ride, UUID rater, String role, UUID target, int score) {
        jdbc.update(
                "INSERT INTO fidju.ratings (id, ride_id, rater_user_id, rater_role, target_user_id, score, created_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, now())",
                UUID.randomUUID(),
                ride,
                rater,
                role,
                target,
                score);
    }

    private void insertVehicle(UUID id, String plate) {
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status, created_at)"
                        + " VALUES (?, ?, 'Modèle fictif', 3, 1000, 'ACTIVE', now())",
                id,
                plate);
    }

    private UUID insertOpenShift(UUID who, UUID vehicle) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                        + " VALUES (?, ?, ?, 'OPEN', '2026-10-31T06:00:00Z', 1000)",
                id,
                who,
                vehicle);
        return id;
    }

    /** Course d'origine {@code APP} du passager, attribuée au chauffeur du test, sans client saisi. */
    private UUID insertAppRide(String status, UUID passenger) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        boolean paid = status.equals("PAYEE");
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, price_estimate_id, passenger_id, created_at, started_at,"
                        + " final_price_xof, paid_at)"
                        + " VALUES (?, 'APP', ?, 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH', ?, ?,"
                        + " now(), now(), CASE WHEN ? THEN 500 END, CASE WHEN ? THEN now() END)",
                id,
                status,
                driver,
                V1,
                shift,
                fare,
                UUID.randomUUID(),
                passenger,
                paid,
                paid);
        return id;
    }

    /** Course saisie par l'opérateur : client sans compte (aucun passager à noter par son identifiant). */
    private UUID insertOperatorRide(String status) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, customer_phone, customer_name, customer_language, price_estimate_id,"
                        + " created_at, started_at) VALUES (?, 'OPERATEUR', ?, 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH', ?,"
                        + " 'Client Fictif', 'fr', ?, now(), now())",
                id,
                status,
                driver,
                V1,
                shift,
                fare,
                PHONE,
                UUID.randomUUID());
        return id;
    }
}
