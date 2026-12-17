package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Chauffeur de la course vu par son passager pendant le suivi (L1-RID-04, ADR 0033) de bout en bout dans le cœur :
 * jetons signés localement, sécurité, contrôleur, service, module Chauffeurs (note moyenne), module Sécurité (notes) et
 * vraie base PostgreSQL avec PostGIS (Testcontainers). Comptes, courses et notes sont écrits directement en base, pour
 * fixer les statuts et l'ancienneté des notes.
 *
 * <p><strong>Données de test fictives</strong> : prénom {@code Prenomfictif}, nom {@code Nomfictif}, numéro de test
 * {@code +221700000051}, identifiants tirés au hasard.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class PassengerRideDriverViewApiIntegrationTests {

    private static final String RIDES = "/api/v1/rides";

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000004e2");
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000004f2");

    private static final String FIRST_NAME = "Prenomfictif";
    private static final String LAST_NAME = "Nomfictif";
    private static final String DRIVER_PHONE = "+221700000051";

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    private UUID passenger;
    private UUID driver;
    private UUID shift;
    private UUID ratedRide;

    @BeforeEach
    void oneKnownDriverOnShiftAndOnePassenger() {
        emptyTables();
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
        jdbc.update("DELETE FROM fidju.planned_shift_changes");
        jdbc.update("DELETE FROM fidju.planned_shifts");
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status, created_at)"
                        + " VALUES (?, 'ZG-602', 'Modèle fictif', 3, 1000, 'ACTIVE', now())",
                V1);
        TestTablets.insert(jdbc, T1, V1);
        TestTablets.ensureRoleTablet(jdbc);
        passenger = UUID.randomUUID();
        driver = UUID.randomUUID();
        shift = UUID.randomUUID();
        insertDriverAccount(driver);
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                        + " VALUES (?, ?, ?, 'OPEN', '2026-10-30T06:00:00Z', 1000)",
                shift,
                driver,
                V1);
        // Les notes s'accrochent à une course, quel que soit son statut : celle-ci n'est lue par personne.
        ratedRide = insertRide(UUID.randomUUID(), "TERMINEE", true);
    }

    @AfterEach
    void leaveNoRow() {
        emptyTables();
        jdbc.update("DELETE FROM fidju.users WHERE id = ?", driver);
    }

    private void emptyTables() {
        jdbc.update("DELETE FROM fidju.ratings");
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        jdbc.update("DELETE FROM fidju.ride_idempotent_requests");
    }

    // ---------------------------------------------------------------- les trois statuts de suivi

    /** 20 notes de total 87 (4,35) : 4.4 selon l'arrondi entier de l'ADR 0033. */
    @ParameterizedTest(name = "course {0}")
    @ValueSource(strings = {"ACCEPTEE", "SUR_PLACE", "EN_COURSE"})
    void thePassengerReadsTheIdTheFirstNameAndTheRoundedRatingOfItsDriverNothingElse(String status) throws Exception {
        insertRatings(driver, 20, 87, "1 day");
        UUID ride = insertRide(passenger, status, true);

        String body = readAsPassenger(RIDES + "/" + ride);

        JsonNode node = JSON.readTree(body).path("driver");
        assertThat(node.path("id").asText()).isEqualTo(driver.toString());
        assertThat(node.path("firstName").asText()).isEqualTo(FIRST_NAME);
        assertThat(node.path("averageRating").decimalValue()).isEqualByComparingTo("4.4");
        // Ni nom de famille, ni numéro à appeler (#56), ni nombre de notes : clés absentes.
        assertThat(node.size()).isEqualTo(3);
        assertThat(body).doesNotContain(LAST_NAME).doesNotContain(DRIVER_PHONE).doesNotContain("700000051");
    }

    @Test
    void theRatingIsNullBelowFiveRatingsAndTheDriverIsStillServed() throws Exception {
        insertRatings(driver, 4, 20, "1 day");
        UUID ride = insertRide(passenger, "ACCEPTEE", true);

        JsonNode node = JSON.readTree(readAsPassenger(RIDES + "/" + ride)).path("driver");

        assertThat(node.path("firstName").asText()).isEqualTo(FIRST_NAME);
        assertThat(node.has("averageRating")).isTrue();
        assertThat(node.path("averageRating").isNull()).isTrue();
    }

    @Test
    void fiveRatingsGiveTheAverage() throws Exception {
        insertRatings(driver, 5, 25, "1 day");
        UUID ride = insertRide(passenger, "EN_COURSE", true);

        JsonNode node = JSON.readTree(readAsPassenger(RIDES + "/" + ride)).path("driver");

        assertThat(node.path("averageRating").decimalValue()).isEqualByComparingTo("5.0");
    }

    @Test
    void aRatingOlderThanTwelveMonthsIsNotCounted() throws Exception {
        // 4 notes récentes et 1 de 13 mois : 4 dans la fenêtre, donc rien.
        insertRatings(driver, 4, 20, "1 day");
        insertRating(driver, "PASSENGER", 5, "13 months");
        UUID ride = insertRide(passenger, "SUR_PLACE", true);
        assertThat(JSON.readTree(readAsPassenger(RIDES + "/" + ride)).path("driver").path("averageRating").isNull())
                .isTrue();

        // 4 notes récentes et 1 de 11 mois : 5 dans la fenêtre, 4 notes à 5 et 1 note à 4 donnent 4.8.
        jdbc.update("DELETE FROM fidju.ratings");
        insertRatings(driver, 4, 20, "1 day");
        insertRating(driver, "PASSENGER", 4, "11 months");
        assertThat(JSON.readTree(readAsPassenger(RIDES + "/" + ride))
                        .path("driver")
                        .path("averageRating")
                        .decimalValue())
                .isEqualByComparingTo("4.8");
    }

    @Test
    void theRatingsTheDriverGaveToPassengersDoNotCount() throws Exception {
        insertRatings(driver, 4, 20, "1 day");
        insertRating(driver, "DRIVER", 5, "1 day");
        UUID ride = insertRide(passenger, "ACCEPTEE", true);

        JsonNode node = JSON.readTree(readAsPassenger(RIDES + "/" + ride)).path("driver");

        assertThat(node.path("averageRating").isNull()).isTrue();
    }

    @Test
    void aDriverUnknownToTheDirectoryGivesANullDriverWithoutError() throws Exception {
        insertRatings(driver, 5, 25, "1 day");
        jdbc.update("DELETE FROM fidju.users WHERE id = ?", driver);
        UUID ride = insertRide(passenger, "EN_COURSE", true);

        JsonNode body = JSON.readTree(readAsPassenger(RIDES + "/" + ride));

        assertThat(body.path("status").asText()).isEqualTo("EN_COURSE");
        assertThat(body.path("driver").isNull()).isTrue();
    }

    // ---------------------------------------------------------------- les autres statuts

    @ParameterizedTest(name = "course {0}")
    @ValueSource(strings = {"RECHERCHE", "TERMINEE", "ANNULEE"})
    void inEveryOtherStatusTheDriverStaysNullForThePassenger(String status) throws Exception {
        insertRatings(driver, 5, 25, "1 day");
        UUID ride = insertRide(passenger, status, true);

        String body = readAsPassenger(RIDES + "/" + ride);

        assertThat(JSON.readTree(body).path("driver").isNull()).isTrue();
        assertThat(body).doesNotContain(FIRST_NAME).doesNotContain(LAST_NAME);
    }

    // ---------------------------------------------------------------- liste du passager

    @Test
    void theListOfThePassengerServesTheDriverOnlyWhileTheRideIsBeingFollowed() throws Exception {
        insertRatings(driver, 20, 93, "1 day");
        // Une seule course ouverte par passager (rides_open_passenger_uk) : la seconde est annulée.
        UUID finished = insertRide(passenger, "ANNULEE", true);
        UUID following = insertRide(passenger, "EN_COURSE", true);

        JsonNode page = JSON.readTree(readAsPassenger(RIDES));

        int seen = 0;
        for (JsonNode item : page.path("items")) {
            if (item.path("id").asText().equals(following.toString())) {
                assertThat(item.path("driver").path("firstName").asText()).isEqualTo(FIRST_NAME);
                assertThat(item.path("driver").path("averageRating").decimalValue()).isEqualByComparingTo("4.7");
                assertThat(item.path("driver").has("lastName")).isFalse();
                seen++;
            } else if (item.path("id").asText().equals(finished.toString())) {
                assertThat(item.path("driver").isNull()).isTrue();
                seen++;
            }
        }
        assertThat(seen).isEqualTo(2);
    }

    // ---------------------------------------------------------------- les autres vues ne changent pas

    @ParameterizedTest(name = "rôle {0}")
    @ValueSource(strings = {"OPERATOR", "FLEET_MANAGER", "SUPPORT"})
    void theBackOfficeStillSeesTheFamilyNameAndNeverTheRating(String role) throws Exception {
        insertRatings(driver, 20, 87, "1 day");
        UUID ride = insertRide(passenger, "EN_COURSE", true);
        String token = TestTokens.tokenFor(role).subject(UUID.randomUUID().toString()).bearer();

        for (String path : List.of(RIDES + "/" + ride, RIDES)) {
            String body = mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, token))
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsString();
            JsonNode node = JSON.readTree(body);
            JsonNode driverNode = path.equals(RIDES)
                    ? findById(node.path("items"), ride).path("driver")
                    : node.path("driver");
            assertThat(driverNode.path("firstName").asText()).as(role + " " + path).isEqualTo(FIRST_NAME);
            assertThat(driverNode.path("lastName").asText()).as(role + " " + path).isEqualTo(LAST_NAME);
            assertThat(driverNode.has("averageRating")).as(role + " " + path).isFalse();
            assertThat(driverNode.has("contactPhoneNumber")).as(role + " " + path).isFalse();
        }
    }

    @Test
    void theDriverOfTheRideStillHasANullDriver() throws Exception {
        insertRatings(driver, 20, 87, "1 day");
        UUID ride = insertRide(passenger, "EN_COURSE", true);
        String token = TestTokens.driverOn(T1).subject(driver.toString()).bearer();

        for (String path : List.of(RIDES + "/" + ride, RIDES)) {
            String body = mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, token))
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsString();
            JsonNode node = JSON.readTree(body);
            JsonNode target = path.equals(RIDES) ? findById(node.path("items"), ride) : node;
            assertThat(target.path("id").asText()).isEqualTo(ride.toString());
            assertThat(target.path("driver").isNull()).as(path).isTrue();
            assertThat(body).doesNotContain(LAST_NAME);
        }
    }

    // ---------------------------------------------------------------- journaux

    @Test
    void neitherTheNamesNorTheNumberReachTheLogs(CapturedOutput output) throws Exception {
        insertRatings(driver, 5, 25, "1 day");
        UUID ride = insertRide(passenger, "ACCEPTEE", true);

        readAsPassenger(RIDES + "/" + ride);
        readAsPassenger(RIDES);

        for (String secret : List.of(FIRST_NAME, LAST_NAME, DRIVER_PHONE, "700000051")) {
            assertThat(output.getAll()).as("journaux").doesNotContain(secret);
        }
    }

    // ---------------------------------------------------------------- outils

    private String readAsPassenger(String path) throws Exception {
        return mvc.perform(get(path)
                        .header(
                                HttpHeaders.AUTHORIZATION,
                                TestTokens.tokenFor("PASSENGER")
                                        .subject(passenger.toString())
                                        .bearer()))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
    }

    private static JsonNode findById(JsonNode items, UUID id) {
        for (JsonNode item : items) {
            if (item.path("id").asText().equals(id.toString())) {
                return item;
            }
        }
        throw new AssertionError("Course " + id + " absente de la page.");
    }

    private void insertDriverAccount(UUID id) {
        Timestamp at = Timestamp.from(Instant.parse("2026-10-01T08:00:00Z"));
        jdbc.update(
                "INSERT INTO fidju.users (id, phone_number, first_name, last_name, roles, enabled, created_at,"
                        + " created_by_id, updated_at, updated_by_id)"
                        + " VALUES (?, ?, ?, ?, ARRAY['DRIVER']::varchar(20)[], true, ?, ?, ?, ?)",
                id,
                DRIVER_PHONE,
                FIRST_NAME,
                LAST_NAME,
                at,
                id,
                at,
                id);
    }

    /** {@code count} notes de passagers au chauffeur, de total {@code sum} (notes de 1 à 5), enregistrées il y a {@code age}. */
    private void insertRatings(UUID target, int count, int sum, String age) {
        int remaining = sum;
        for (int i = 0; i < count; i++) {
            int left = count - i - 1;
            int score = Math.min(5, remaining - left);
            insertRating(target, "PASSENGER", score, age);
            remaining -= score;
        }
        assertThat(remaining).isZero();
    }

    private void insertRating(UUID target, String raterRole, int score, String age) {
        jdbc.update(
                "INSERT INTO fidju.ratings (id, ride_id, rater_user_id, rater_role, target_user_id, score, created_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, now() - ?::interval)",
                UUID.randomUUID(),
                ratedRide,
                UUID.randomUUID(),
                raterRole,
                target,
                score,
                age);
    }

    /**
     * Course commandée depuis l'app par {@code owner}, écrite directement. Une course annulée porte son annulation
     * complète ({@code rides_cancellation_ck}) ; une course {@code EN_COURSE} son heure de départ
     * ({@code rides_started_ck}). Un passager n'a qu'une course ouverte à la fois ({@code rides_open_passenger_uk}).
     */
    private UUID insertRide(UUID owner, String status, boolean assigned) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        boolean cancelled = status.equals("ANNULEE");
        boolean started = status.equals("EN_COURSE");
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, passenger_id, driver_id, vehicle_id,"
                        + " shift_id, pickup_point, pickup_label, dropoff_point, dropoff_label, fare_id,"
                        + " announced_price_xof, discount_xof, amount_due_xof, payment_method, created_at, started_at)"
                        + " VALUES (?, 'APP', ?, 1, 1, ?, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography, 'Départ fictif',"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, 'Arrivée fictive', ?, 500, 0, 500,"
                        + " 'CASH', '2026-10-30T08:00:00Z'::timestamptz, ?::timestamptz)",
                id,
                cancelled ? "RECHERCHE" : status,
                owner,
                assigned ? driver : null,
                assigned ? V1 : null,
                assigned ? shift : null,
                fare,
                started ? "2026-10-30T08:10:00Z" : null);
        if (cancelled) {
            jdbc.update(
                    "UPDATE fidju.rides SET status = 'ANNULEE', cancelled_at = created_at + interval '5 minutes',"
                            + " cancelled_by_user_id = ?, cancelled_by_role = 'PASSENGER',"
                            + " cancellation_reason = 'Motif fictif', cancelled_from_status = 'RECHERCHE'"
                            + " WHERE id = ?",
                    owner,
                    id);
        }
        return id;
    }
}
