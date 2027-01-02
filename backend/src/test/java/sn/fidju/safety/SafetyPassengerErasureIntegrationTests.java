package sn.fidju.safety;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.account.PassengerDataEraser;
import sn.fidju.account.Role;
import sn.fidju.driver.DriverRatingProvider;
import sn.fidju.driver.DriverRatingProvider.RatingTotals;
import sn.fidju.tracking.AlertRegistry;
import sn.fidju.tracking.AlertRegistry.SafetyAlertOpening;

/**
 * Effacement à l'échéance des données d'un compte passager dans le module Sécurité (L1-ACC-03), sur la vraie base
 * PostgreSQL et sous le rôle d'exécution {@code fidju_app}.
 *
 * <p><strong>Données de test fictives</strong> : numéros, noms, textes et identifiants inventés.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class SafetyPassengerErasureIntegrationTests {

    private static final String PHONE = "+221770000881";
    private static final String OTHER_PHONE = "+221770000882";
    private static final String FIRST_NAME = "Prenomeffacefictif";
    /** Prénom de l'autre passager, distinct : ses réponses mémorisées le gardent, elles ne doivent pas faire échouer le contrôle. */
    private static final String OTHER_FIRST_NAME = "Prenomgardefictif";
    private static final String COMMENT = "Commentaire-confidentiel-effacement";
    private static final String DESCRIPTION = "Signalement fictif sur la course";
    private static final Instant AT = Instant.parse("2026-12-01T10:00:00Z");

    /** Tables du module qui peuvent porter un compte, et le registre des alertes. */
    private static final List<String> TABLES = List.of(
            "ratings", "ride_reports", "safety_idempotent_requests", "alerts", "tracking_idempotent_requests");

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private List<PassengerDataEraser> erasers;

    @Autowired
    private DriverRatingProvider driverRatings;

    @Autowired
    private AlertRegistry alerts;

    @Autowired
    private SafetyIdempotency idempotency;

    private final List<UUID> users = new ArrayList<>();
    private final List<UUID> rides = new ArrayList<>();
    private UUID driver;

    @BeforeEach
    void aDriver() {
        driver = UUID.randomUUID();
    }

    @AfterEach
    void leaveNothing() {
        rides.forEach(ride -> {
            jdbc.update("DELETE FROM fidju.ratings WHERE ride_id = ?", ride);
            jdbc.update("DELETE FROM fidju.ride_reports WHERE ride_id = ?", ride);
            jdbc.update("DELETE FROM fidju.alerts WHERE ride_id = ?", ride);
            jdbc.update("DELETE FROM fidju.rides WHERE id = ?", ride);
        });
        jdbc.update("DELETE FROM fidju.safety_idempotent_requests");
        jdbc.update("DELETE FROM fidju.tracking_idempotent_requests");
        users.forEach(user -> jdbc.update("DELETE FROM fidju.users WHERE id = ?", user));
    }

    @Test
    void theGivenRatingLeavesTheAccountAndItsCommentButStillCountsForTheDriver() {
        UUID passenger = passenger(PHONE);
        UUID other = passenger(OTHER_PHONE);
        UUID ride = ride();
        UUID otherRide = ride();
        UUID given = rating(ride, passenger, "PASSENGER", driver, 2);
        UUID kept = rating(otherRide, other, "PASSENGER", driver, 5);
        RatingTotals before = totals();

        erase(passenger);

        assertThat(totals()).isEqualTo(before).isEqualTo(new RatingTotals(2, 7));
        assertThat(column("ratings", "rater_user_id", given)).isNotNull().isNotEqualTo(passenger);
        assertThat(column("ratings", "comment", given)).isNull();
        assertThat(column("ratings", "target_user_id", given)).isEqualTo(driver);
        assertThat(column("ratings", "rater_user_id", kept)).isEqualTo(other);
        assertThat(column("ratings", "comment", kept)).isEqualTo(COMMENT);
    }

    @Test
    void theReceivedRatingAndTheReportsLeaveTheAccountOfThatPassengerOnly() {
        UUID passenger = passenger(PHONE);
        UUID other = passenger(OTHER_PHONE);
        UUID ride = ride();
        UUID otherRide = ride();
        UUID received = rating(ride, driver, "DRIVER", passenger, 1);
        UUID otherReceived = rating(otherRide, driver, "DRIVER", other, 4);
        UUID report = report(ride, passenger, "PASSENGER");
        UUID secondReport = report(otherRide, passenger, "PASSENGER");
        UUID otherReport = report(otherRide, other, "PASSENGER");

        erase(passenger);

        assertThat(column("ratings", "target_user_id", received)).isNull();
        assertThat(column("ratings", "comment", received)).isNull();
        assertThat(column("ratings", "rater_user_id", received)).isEqualTo(driver);
        assertThat(column("ratings", "target_user_id", otherReceived)).isEqualTo(other);
        assertThat(column("ratings", "comment", otherReceived)).isEqualTo(COMMENT);
        // Le signalement reste, sans auteur identifiable, et deux signalements ne sont pas reliés entre eux.
        Object author = column("ride_reports", "reporter_user_id", report);
        assertThat(author).isNotEqualTo(passenger).isNotEqualTo(column("ride_reports", "reporter_user_id", secondReport));
        assertThat(column("ride_reports", "description", report)).isEqualTo(DESCRIPTION);
        assertThat(column("ride_reports", "reporter_user_id", otherReport)).isEqualTo(other);
    }

    @Test
    void theAlertsAndEveryMemorisedResponseForgetThePassenger(CapturedOutput output) throws Exception {
        UUID passenger = passenger(PHONE);
        UUID other = passenger(OTHER_PHONE);
        UUID ride = ride();
        UUID otherRide = ride();
        var raisedByPassenger = open(ride, passenger, passenger, Role.PASSENGER);
        var raisedByDriver = open(ride, passenger, driver, Role.DRIVER);
        var otherAlert = open(otherRide, other, other, Role.PASSENGER);
        memorise("safety", passenger, "triggerSafetyAlert", raisedByPassenger.alert());
        memorise("safety", driver, "triggerSafetyAlert", raisedByDriver.alert());
        memorise("safety", other, "triggerSafetyAlert", otherAlert.alert());
        memorise("tracking", UUID.randomUUID(), "acknowledgeAlert", raisedByPassenger.alert());
        memorise("tracking", UUID.randomUUID(), "acknowledgeAlert", otherAlert.alert());
        UUID received = rating(ride, driver, "DRIVER", passenger, 3);
        memorise("safety", driver, "rateRide", mapper.valueToTree(new RatingView(
                received, ride, RatingView.Rater.of(driver, Role.DRIVER), null, 3, COMMENT, AT)));
        rating(ride, passenger, "PASSENGER", driver, 5);
        report(ride, passenger, "PASSENGER");
        assertThat(dump()).contains(passenger.toString(), FIRST_NAME);

        erase(passenger);
        String afterFirst = dump();
        erase(passenger);

        assertThat(dump()).isEqualTo(afterFirst);
        for (String table : TABLES) {
            assertThat(rows(table)).as(table).noneMatch(row ->
                    row.contains(passenger.toString()) || row.contains(FIRST_NAME) || row.contains("770000881"));
        }
        // Les alertes restent, avec leur rôle d'auteur ; celle d'un chauffeur garde son auteur.
        assertThat(column("alerts", "raised_by_role", raisedByPassenger.id())).isEqualTo("PASSENGER");
        assertThat(column("alerts", "passenger_id", raisedByPassenger.id())).isNull();
        assertThat(column("alerts", "raised_by_id", raisedByDriver.id())).isEqualTo(driver);
        assertThat(column("alerts", "passenger_id", raisedByDriver.id())).isNull();
        assertThat(column("alerts", "passenger_id", otherAlert.id())).isEqualTo(other);
        assertThat(column("alerts", "raised_by_id", otherAlert.id())).isEqualTo(other);
        // Les réponses des autres appelants restent (idempotence), expurgées ; celles de l'autre passager, intactes.
        assertThat(rows("safety_idempotent_requests")).hasSize(3);
        assertThat(rows("tracking_idempotent_requests")).hasSize(2);
        assertThat(rows("safety_idempotent_requests")).anyMatch(row -> row.contains(other.toString()));
        assertThat(rows("tracking_idempotent_requests")).anyMatch(row -> row.contains(other.toString()));
        assertThat(output.getAll()).doesNotContain(PHONE).doesNotContain(FIRST_NAME)
                .doesNotContain(COMMENT).doesNotContain(DESCRIPTION);
    }

    /** Schéma {@code Rating} : {@code targetUserId} est obligatoire, {@code null} admis. */
    @Test
    void theRatingReplayedToTheDriverAfterTheErasureStillMatchesTheContract() {
        UUID passenger = passenger(PHONE);
        UUID ride = ride();
        UUID received = rating(ride, driver, "DRIVER", passenger, 3);
        SafetyCaller caller = new SafetyCaller(driver, Set.of(Role.DRIVER), null);
        SafetyIdempotency.Call call = new SafetyIdempotency.Call(
                driver,
                UUID.randomUUID(),
                "rateRide",
                "requete-fictive",
                201,
                "/api/v1/safety/ratings",
                stored -> SafetyRules.replayedFor(caller, stored));
        idempotency.execute(call, () -> new RatingView(
                received, ride, RatingView.Rater.of(driver, Role.DRIVER), null, 3, COMMENT, AT));

        erase(passenger);
        var replayed = idempotency.execute(call, () -> {
            throw new AssertionError("Un rejeu ne retraite pas la requête.");
        });

        assertThat(replayed.getStatusCode().value()).isEqualTo(201);
        assertThat(replayed.getHeaders().getFirst(SafetyIdempotency.REPLAYED_HEADER)).isEqualTo("true");
        JsonNode body = replayed.getBody();
        for (String required : List.of("id", "rideId", "rater", "targetUserId", "score", "createdAt")) {
            assertThat(body.has(required)).as(required).isTrue();
        }
        assertThat(body.get("targetUserId").isNull()).isTrue();
        assertThat(body.get("comment").isNull()).isTrue();
        assertThat(body.get("score").asInt()).isEqualTo(3);
    }

    @Test
    void anErasureCancelledByItsCallerLeavesTheDataForTheRetry() {
        UUID passenger = passenger(PHONE);
        UUID ride = ride();
        rating(ride, passenger, "PASSENGER", driver, 4);
        report(ride, passenger, "PASSENGER");
        open(ride, passenger, passenger, Role.PASSENGER);
        String before = dump();

        assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    eraser().erase(passenger);
                    throw new IllegalStateException("échec simulé d'un autre module");
                }))
                .isInstanceOf(IllegalStateException.class);

        assertThat(dump()).isEqualTo(before);
        erase(passenger);
        assertThat(dump()).doesNotContain(passenger.toString());
    }

    private PassengerDataEraser eraser() {
        return erasers.stream()
                .filter(eraser -> eraser.module() == PassengerDataEraser.OwningModule.SAFETY)
                .findFirst()
                .orElseThrow();
    }

    private void erase(UUID passenger) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> eraser().erase(passenger));
    }

    private RatingTotals totals() {
        return driverRatings.totals(driver, AT.minusSeconds(60), AT.plusSeconds(60));
    }

    private UUID passenger(String phone) {
        UUID id = UUID.randomUUID();
        users.add(id);
        jdbc.update(
                "INSERT INTO fidju.users (id, phone_number, first_name, last_name, roles, enabled, created_at,"
                        + " created_by_id, updated_at, updated_by_id)"
                        + " VALUES (?, ?, ?, 'Nomfictif', ARRAY['PASSENGER']::varchar(20)[], false, now(), ?, now(), ?)",
                id, phone, PHONE.equals(phone) ? FIRST_NAME : OTHER_FIRST_NAME, id, id);
        return id;
    }

    private UUID ride() {
        UUID id = UUID.randomUUID();
        rides.add(id);
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, pickup_point, dropoff_point, fare_id,"
                        + " announced_price_xof, discount_xof, amount_due_xof, payment_method, customer_phone,"
                        + " customer_name, customer_language, price_estimate_id, created_at)"
                        + " VALUES (?, 'OPERATEUR', 'TERMINEE', 1, 1,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH',"
                        + " '+221700000011', 'Client Fictif', 'fr', ?, now())",
                id, fare, UUID.randomUUID());
        return id;
    }

    private UUID rating(UUID ride, UUID rater, String role, UUID target, int score) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.ratings (id, ride_id, rater_user_id, rater_role, target_user_id, score, comment,"
                        + " created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                id, ride, rater, role, target, score, COMMENT, Timestamp.from(AT));
        return id;
    }

    private UUID report(UUID ride, UUID reporter, String role) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.ride_reports (id, ride_id, reporter_user_id, reporter_role, description, created_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?)",
                id, ride, reporter, role, DESCRIPTION, Timestamp.from(AT));
        return id;
    }

    /** Alerte ouverte par le registre réel : sa vue est celle que les réponses mémorisées recopient. */
    private AlertRegistry.OpenedSafetyAlert open(UUID ride, UUID passenger, UUID raisedBy, Role role) {
        return new TransactionTemplate(transactionManager).execute(status -> alerts.openSafetyAlert(
                new SafetyAlertOpening(ride, null, null, null, passenger, raisedBy, role, null)));
    }

    private void memorise(String module, UUID caller, String operation, JsonNode body) {
        jdbc.update(
                "INSERT INTO fidju." + module + "_idempotent_requests (id, caller_id, idempotency_key, operation,"
                        + " request_hash, response_status, response_body, created_at)"
                        + " VALUES (?, ?, ?, ?, ?, 201, ?, now())",
                UUID.randomUUID(), caller, UUID.randomUUID(), operation, new byte[32], body.toString());
    }

    private Object column(String table, String column, UUID id) {
        return jdbc.queryForMap("SELECT " + column + " FROM fidju." + table + " WHERE id = ?", id).get(column);
    }

    private List<String> rows(String table) {
        return jdbc.queryForList(
                "SELECT row_to_json(t)::text FROM fidju." + table + " t ORDER BY t.id", String.class);
    }

    private String dump() {
        return TABLES.stream().map(table -> String.join("\n", rows(table))).reduce("", String::concat);
    }
}
