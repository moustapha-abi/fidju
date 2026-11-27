package sn.fidju.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.annotation.DirtiesContext.ClassMode;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.ride.RideOrigin;
import sn.fidju.ride.RideStatus;
import sn.fidju.ride.RideStatusChanged;

/**
 * Le plafond quotidien d'envois réels est commun aux codes de connexion et aux SMS de course : une fois atteint, un SMS
 * de course est refusé sans appel à la passerelle (L1-NOT-01, partie 3). Plafond de 1 : le contexte est jeté après la
 * classe, le compteur de la politique est en mémoire.
 *
 * <p><strong>Données de test fictives</strong> : numéros et identifiants inventés.
 */
@DirtiesContext(classMode = ClassMode.AFTER_CLASS)
@SpringBootTest(
        properties = {
            "fidju.notification.sms.provider=reel-de-test",
            "fidju.notification.sms.allowed-numbers=+221770000701,+221770000702",
            "fidju.notification.sms.daily-cap=1"
        })
@Import({TestDatabaseConfiguration.class, RideStepSmsIntegrationTests.Doubles.class})
@ExtendWith(OutputCaptureExtension.class)
class RideStepSmsCapIntegrationTests {

    private static final Duration WAIT = Duration.ofSeconds(20);

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationEventPublisher publisher;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private RideStepSmsIntegrationTests.RecordingGateway sms;

    private final List<UUID> users = new ArrayList<>();
    private final List<UUID> rides = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        users.forEach(user -> jdbc.update("DELETE FROM fidju.users WHERE id = ?", user));
        rides.forEach(ride -> {
            jdbc.update("DELETE FROM fidju.ride_push_notifications WHERE ride_id = ?", ride);
            jdbc.update("DELETE FROM fidju.ride_sms_notifications WHERE ride_id = ?", ride);
        });
    }

    private UUID passenger(String phone) {
        UUID id = UUID.randomUUID();
        users.add(id);
        Timestamp at = Timestamp.from(Instant.parse("2026-10-01T08:00:00Z"));
        jdbc.update(
                "INSERT INTO fidju.users (id, phone_number, first_name, last_name, roles, enabled, created_at,"
                        + " created_by_id, updated_at, updated_by_id)"
                        + " VALUES (?, ?, 'Prénom', 'Nom', ARRAY['PASSENGER']::varchar(20)[], true, ?, ?, ?, ?)",
                id, phone, at, id, at, id);
        return id;
    }

    private void publish(UUID passenger, UUID ride) {
        rides.add(ride);
        RideStatusChanged event = new RideStatusChanged(
                ride, 3, 3, RideOrigin.APP, null, RideStatus.ACCEPTEE, null, passenger, null, null, null, Instant.now());
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> publisher.publishEvent(event));
    }

    private void awaitListenersDone() {
        await().atMost(WAIT).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.event_publication WHERE completion_date IS NULL"
                                + " AND listener_id LIKE 'sn.fidju.notification.%'",
                        Integer.class))
                .isZero());
    }

    @Test
    void onceTheDailyCapIsReachedARideSmsIsRefusedWithoutCallingTheGateway(CapturedOutput output) {
        publish(passenger("+221770000701"), UUID.randomUUID());
        await().atMost(WAIT).untilAsserted(() -> assertThat(sms.sent()).hasSize(1));

        publish(passenger("+221770000702"), UUID.randomUUID());

        await().atMost(WAIT).untilAsserted(() -> assertThat(output.getAll()).contains("plafond quotidien atteint"));
        awaitListenersDone();
        assertThat(sms.sent()).hasSize(1);
        assertThat(output.getAll()).doesNotContain("+221770000702").doesNotContain("770000702");
    }
}
