package sn.fidju.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.account.PassengerAccountDeactivated;
import sn.fidju.account.PassengerDataEraser;
import sn.fidju.ride.RideOrigin;
import sn.fidju.ride.RideStatus;
import sn.fidju.ride.RideStatusChanged;

/**
 * Effets de la suppression du compte passager dans le module Notifications (L1-ACC-03), sur la vraie base PostgreSQL
 * (Testcontainers) : jetons supprimés à la demande, plus aucun push ni SMS de course, effacement à l'échéance.
 *
 * <p><strong>Données de test fictives</strong> : numéros, noms, jetons et identifiants inventés.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class PassengerDeletionNotificationIntegrationTests {

    private static final Duration WAIT = Duration.ofSeconds(20);
    private static final String PHONE = "+221770000871";
    private static final String FIRST_NAME = "Prenomfictif";
    private static final String LAST_NAME = "Nomfictif";

    /** Toutes les tables du module. Une nouvelle table s'ajoute ici et à l'effacement. */
    private static final List<String> MODULE_TABLES = List.of(
            "push_devices",
            "notification_idempotent_requests",
            "ride_push_notifications",
            "ride_sms_notifications",
            "receipt_sms_notifications");

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationEventPublisher publisher;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private FakePushSender push;

    @Autowired
    private List<PassengerDataEraser> erasers;

    private final List<UUID> users = new ArrayList<>();
    private final List<UUID> rides = new ArrayList<>();

    @BeforeEach
    void clean() {
        push.clear();
    }

    @AfterEach
    void cleanUp() {
        users.forEach(user -> {
            jdbc.update("DELETE FROM fidju.push_devices WHERE user_id = ?", user);
            jdbc.update("DELETE FROM fidju.notification_idempotent_requests WHERE caller_id = ?", user);
            jdbc.update("DELETE FROM fidju.users WHERE id = ?", user);
        });
        rides.forEach(ride -> {
            jdbc.update("DELETE FROM fidju.ride_push_notifications WHERE ride_id = ?", ride);
            jdbc.update("DELETE FROM fidju.ride_sms_notifications WHERE ride_id = ?", ride);
        });
    }

    private UUID passenger(String phone, boolean enabled) {
        UUID id = UUID.randomUUID();
        users.add(id);
        Timestamp at = Timestamp.from(Instant.parse("2026-10-01T08:00:00Z"));
        jdbc.update(
                "INSERT INTO fidju.users (id, phone_number, first_name, last_name, roles, enabled, created_at,"
                        + " created_by_id, updated_at, updated_by_id)"
                        + " VALUES (?, ?, ?, ?, ARRAY['PASSENGER']::varchar(20)[], ?, ?, ?, ?, ?)",
                id, phone, FIRST_NAME, LAST_NAME, enabled, at, id, at, id);
        installation(id);
        jdbc.update(
                "INSERT INTO fidju.notification_idempotent_requests (id, caller_id, idempotency_key, operation,"
                        + " request_hash, response_status, response_body, created_at)"
                        + " VALUES (?, ?, ?, 'unregisterPushDevice', ?, 204, 'null', now())",
                UUID.randomUUID(), id, UUID.randomUUID(), new byte[32]);
        return id;
    }

    private void installation(UUID user) {
        jdbc.update(
                "INSERT INTO fidju.push_devices (installation_id, user_id, platform, app, push_token, created_at,"
                        + " updated_at) VALUES (?, ?, 'ANDROID', 'PASSENGER', ?, now(), now())",
                UUID.randomUUID(), user, "jeton-suppression-" + user + "-" + UUID.randomUUID());
    }

    private int count(String table, String column, UUID user) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM fidju." + table + " WHERE " + column + " = ?", Integer.class, user);
    }

    private void publish(Object event) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> publisher.publishEvent(event));
    }

    private void awaitListenersDone() {
        await().atMost(WAIT).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.event_publication WHERE completion_date IS NULL"
                                + " AND listener_id LIKE 'sn.fidju.notification.%'",
                        Integer.class))
                .isZero());
    }

    private PassengerDataEraser eraser() {
        return erasers.stream()
                .filter(eraser -> eraser.module() == PassengerDataEraser.OwningModule.NOTIFICATION)
                .findFirst()
                .orElseThrow();
    }

    @Test
    void theDeletionRequestRemovesTheTokensOfThatAccountOnlyEvenDeliveredTwice(CapturedOutput output) {
        UUID passenger = passenger(PHONE, false);
        installation(passenger);
        UUID other = passenger("+221770000872", true);
        PassengerAccountDeactivated event =
                new PassengerAccountDeactivated(passenger, UUID.randomUUID(), Instant.now());

        publish(event);
        publish(event);
        awaitListenersDone();

        assertThat(count("push_devices", "user_id", passenger)).isZero();
        assertThat(count("push_devices", "user_id", other)).isEqualTo(1);
        assertThat(output.getAll()).doesNotContain(PHONE).doesNotContain("jeton-suppression-");
    }

    @Test
    void noRidePushNorSmsLeavesForADeactivatedAccount() {
        // Installation encore en base : l'écouteur de la demande n'est pas encore passé.
        UUID passenger = passenger(PHONE, false);
        UUID ride = UUID.randomUUID();
        rides.add(ride);

        publish(new RideStatusChanged(ride, 3, 3, RideOrigin.APP, null, RideStatus.ACCEPTEE, null, passenger, null,
                null, null, Instant.now()));
        awaitListenersDone();

        assertThat(push.sent()).isEmpty();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.ride_sms_notifications WHERE ride_id = ?", Integer.class, ride))
                .isZero();
    }

    @Test
    void erasureLeavesNoNumberNameNorAccountInTheModuleAndIsIdempotent() {
        UUID passenger = passenger(PHONE, false);
        UUID other = passenger("+221770000872", true);
        UUID ride = UUID.randomUUID();
        rides.add(ride);
        jdbc.update("INSERT INTO fidju.ride_push_notifications (ride_id, version, created_at) VALUES (?, 3, now())",
                ride);
        jdbc.update("INSERT INTO fidju.ride_sms_notifications (ride_id, status, created_at)"
                + " VALUES (?, 'ACCEPTEE', now())", ride);

        eraser().erase(passenger);
        eraser().erase(passenger);

        for (String table : MODULE_TABLES) {
            List<String> rows =
                    jdbc.queryForList("SELECT row_to_json(t)::text FROM fidju." + table + " t", String.class);
            assertThat(rows).as(table).noneMatch(row -> row.contains("770000871")
                    || row.contains(FIRST_NAME)
                    || row.contains(LAST_NAME)
                    || row.contains(passenger.toString()));
        }
        assertThat(count("push_devices", "user_id", other)).isEqualTo(1);
        assertThat(count("notification_idempotent_requests", "caller_id", other)).isEqualTo(1);
    }

    @Test
    void anErasureCancelledByItsCallerLeavesTheDataForTheRetry() {
        UUID passenger = passenger(PHONE, false);

        assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    eraser().erase(passenger);
                    throw new IllegalStateException("échec simulé d'un autre module");
                }))
                .isInstanceOf(IllegalStateException.class);

        assertThat(count("push_devices", "user_id", passenger)).isEqualTo(1);
        eraser().erase(passenger);
        assertThat(count("push_devices", "user_id", passenger)).isZero();
    }
}
