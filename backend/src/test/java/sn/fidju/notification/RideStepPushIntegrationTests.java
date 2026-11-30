package sn.fidju.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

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
import sn.fidju.ride.RideOrigin;
import sn.fidju.ride.RideStatus;
import sn.fidju.ride.RideStatusChanged;

/**
 * Notifications push des étapes (L1-NOT-01, partie 2) de bout en bout : événement publié dans une transaction validée
 * comme le fait le module Courses, écouteur {@code @ApplicationModuleListener} dans son propre fil, registre de
 * déduplication et installations sur la vraie base PostgreSQL (Testcontainers), faux fournisseur en mémoire.
 *
 * <p><strong>Données de test fictives</strong> : jetons et identifiants inventés, aucune course en base (l'écouteur ne
 * relit pas la course).
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class RideStepPushIntegrationTests {

    private static final Duration WAIT = Duration.ofSeconds(20);
    private static final String TOKEN_A = "jeton-integration-AAA";
    private static final String TOKEN_B = "jeton-integration-BBB";

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationEventPublisher publisher;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private FakePushSender sender;

    private final List<UUID> passengers = new ArrayList<>();
    private final List<UUID> rides = new ArrayList<>();

    @BeforeEach
    void clean() {
        sender.clear();
    }

    @AfterEach
    void cleanUp() {
        passengers.forEach(user -> jdbc.update("DELETE FROM fidju.push_devices WHERE user_id = ?", user));
        rides.forEach(ride -> jdbc.update("DELETE FROM fidju.ride_push_notifications WHERE ride_id = ?", ride));
    }

    private UUID passengerWithInstallation(String app, String... tokens) {
        UUID user = UUID.randomUUID();
        passengers.add(user);
        for (String token : tokens) {
            jdbc.update(
                    "INSERT INTO fidju.push_devices (installation_id, user_id, platform, app, push_token, created_at,"
                            + " updated_at) VALUES (?, ?, 'ANDROID', ?, ?, now(), now())",
                    UUID.randomUUID(),
                    user,
                    app,
                    token + "-" + user);
        }
        return user;
    }

    private UUID publish(RideOrigin origin, RideStatus to, UUID passenger, long version, UUID ride) {
        rides.add(ride);
        RideStatusChanged event = new RideStatusChanged(
                ride, version, version, origin, null, to, null, passenger, null, null, null, Instant.now());
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> publisher.publishEvent(event));
        return ride;
    }

    private int notificationRows(UUID ride) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM fidju.ride_push_notifications WHERE ride_id = ?", Integer.class, ride);
    }

    private int installations(UUID user) {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.push_devices WHERE user_id = ?", Integer.class, user);
    }

    @Test
    void anAcceptedAppRideSendsToEveryPassengerInstallation(CapturedOutput output) {
        UUID passenger = passengerWithInstallation("PASSENGER", TOKEN_A, TOKEN_B);
        // Un autre passager, avec ses propres installations : aucun de ses jetons ne reçoit le message de cette course.
        UUID other = passengerWithInstallation("PASSENGER", "jeton-autre-passager-1", "jeton-autre-passager-2");
        // L'app chauffeur du même compte n'est pas notifiée.
        jdbc.update(
                "INSERT INTO fidju.push_devices (installation_id, user_id, platform, app, push_token, created_at,"
                        + " updated_at) VALUES (?, ?, 'ANDROID', 'DRIVER', 'jeton-chauffeur-fictif', now(), now())",
                UUID.randomUUID(),
                passenger);
        UUID ride = publish(RideOrigin.APP, RideStatus.ACCEPTEE, passenger, 3, UUID.randomUUID());

        await().atMost(WAIT).untilAsserted(() -> assertThat(sender.sent()).hasSize(2));
        assertThat(sender.sent()).extracting(PushMessage::token).allMatch(token -> token.startsWith("jeton-integration-"));
        assertThat(sender.sent()).allSatisfy(message -> {
            assertThat(message.title()).isEqualTo("Course acceptée");
            assertThat(message.data()).containsEntry("rideId", ride.toString()).containsEntry("status", "ACCEPTEE");
        });
        assertThat(sender.sent()).extracting(PushMessage::token)
                .containsExactlyInAnyOrder(TOKEN_A + "-" + passenger, TOKEN_B + "-" + passenger)
                .noneMatch(token -> token.contains("jeton-autre-passager") || token.endsWith(other.toString()));
        assertThat(notificationRows(ride)).isEqualTo(1);
        assertThat(output.getAll()).doesNotContain(TOKEN_A).doesNotContain(TOKEN_B).doesNotContain(passenger.toString());
    }

    @Test
    void theSameEventDeliveredTwiceSendsOnce() {
        UUID passenger = passengerWithInstallation("PASSENGER", TOKEN_A);
        UUID ride = UUID.randomUUID();
        publish(RideOrigin.APP, RideStatus.SUR_PLACE, passenger, 4, ride);
        await().atMost(WAIT).untilAsserted(() -> assertThat(sender.sent()).hasSize(1));

        publish(RideOrigin.APP, RideStatus.SUR_PLACE, passenger, 4, ride);

        // Le registre note la seconde livraison puis la termine : attendre qu'aucune livraison n'attende.
        await().atMost(WAIT).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.event_publication WHERE serialized_event LIKE ?"
                                + " AND completion_date IS NULL AND listener_id LIKE 'sn.fidju.notification.%'",
                        Integer.class,
                        "%" + ride + "%"))
                .isZero());
        assertThat(sender.sent()).hasSize(1);
        assertThat(notificationRows(ride)).isEqualTo(1);
    }

    @Test
    void anotherVersionOfTheSameRideSendsAgain() {
        UUID passenger = passengerWithInstallation("PASSENGER", TOKEN_A);
        UUID ride = UUID.randomUUID();
        publish(RideOrigin.APP, RideStatus.ACCEPTEE, passenger, 3, ride);
        publish(RideOrigin.APP, RideStatus.SUR_PLACE, passenger, 4, ride);

        await().atMost(WAIT).untilAsserted(() -> assertThat(sender.sent()).hasSize(2));
        assertThat(notificationRows(ride)).isEqualTo(2);
    }

    @Test
    void otherStatusesOperatorRidesAndRidesWithoutPassengerSendNothing() {
        UUID passenger = passengerWithInstallation("PASSENGER", TOKEN_A);
        UUID quiet1 = publish(RideOrigin.APP, RideStatus.EN_COURSE, passenger, 5, UUID.randomUUID());
        UUID quiet2 = publish(RideOrigin.OPERATEUR, RideStatus.ACCEPTEE, passenger, 3, UUID.randomUUID());
        UUID quiet3 = publish(RideOrigin.HELEE, RideStatus.TERMINEE, passenger, 6, UUID.randomUUID());
        UUID quiet4 = publish(RideOrigin.APP, RideStatus.ACCEPTEE, null, 3, UUID.randomUUID());
        // Événement sentinelle : quand il est traité, les précédents l'ont été aussi (ordre non garanti : on attend le registre).
        UUID sentinel = publish(RideOrigin.APP, RideStatus.TERMINEE, passenger, 6, UUID.randomUUID());

        await().atMost(WAIT).untilAsserted(() -> assertThat(sender.sent()).hasSize(1));
        await().atMost(WAIT).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.event_publication WHERE completion_date IS NULL"
                                + " AND listener_id LIKE 'sn.fidju.notification.%'",
                        Integer.class))
                .isZero());
        assertThat(sender.sent()).hasSize(1);
        for (UUID quiet : List.of(quiet1, quiet2, quiet3, quiet4)) {
            assertThat(notificationRows(quiet)).isZero();
        }
        assertThat(notificationRows(sentinel)).isEqualTo(1);
    }

    @Test
    void aTokenRefusedAsInvalidRemovesItsInstallation() {
        UUID passenger = passengerWithInstallation("PASSENGER", TOKEN_A, TOKEN_B);
        sender.rejectAsInvalid(TOKEN_A + "-" + passenger);
        publish(RideOrigin.APP, RideStatus.TERMINEE, passenger, 6, UUID.randomUUID());

        await().atMost(WAIT).untilAsserted(() -> assertThat(installations(passenger)).isEqualTo(1));
        assertThat(jdbc.queryForObject(
                        "SELECT push_token FROM fidju.push_devices WHERE user_id = ?", String.class, passenger))
                .isEqualTo(TOKEN_B + "-" + passenger);
        assertThat(sender.sent()).hasSize(1);
    }
}
