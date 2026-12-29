package sn.fidju.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.account.LoginCode;
import sn.fidju.ride.RideOrigin;
import sn.fidju.ride.RideStatus;
import sn.fidju.ride.RideStatusChanged;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/**
 * SMS de secours des étapes (L1-NOT-01, partie 3) de bout en bout : événement publié dans une transaction validée,
 * écouteur dans son propre fil, base PostgreSQL (Testcontainers), faux fournisseur push en mémoire. Un fournisseur SMS
 * « réel » de test (passerelle qui garde les envois) est actif : la politique de recette (liste fermée de numéros,
 * plafond quotidien) s'applique donc à ce chemin comme au code de connexion.
 *
 * <p><strong>Données de test fictives</strong> : numéros, jetons et identifiants inventés.
 */
@SpringBootTest(
        properties = {
            "fidju.notification.sms.provider=reel-de-test",
            "fidju.notification.sms.allowed-numbers=+221770000601,+221770000602,+221770000603,+221770000604,+221770000605,+221770000606",
            "fidju.notification.sms.daily-cap=100"
        })
@Import({TestDatabaseConfiguration.class, RideStepSmsIntegrationTests.Doubles.class})
@ExtendWith(OutputCaptureExtension.class)
class RideStepSmsIntegrationTests {

    private static final Duration WAIT = Duration.ofSeconds(20);
    private static final String UNLISTED = "+221770000699";

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationEventPublisher publisher;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private FakePushSender push;

    @Autowired
    private RecordingGateway sms;

    @Autowired
    private SmsFallbackLedger smsLedger;

    private final List<UUID> passengers = new ArrayList<>();
    private final List<UUID> rides = new ArrayList<>();

    @BeforeEach
    void clean() {
        push.clear();
        sms.clear();
    }

    @AfterEach
    void cleanUp() {
        passengers.forEach(user -> {
            jdbc.update("DELETE FROM fidju.push_devices WHERE user_id = ?", user);
            jdbc.update("DELETE FROM fidju.users WHERE id = ?", user);
        });
        rides.forEach(ride -> {
            jdbc.update("DELETE FROM fidju.ride_push_notifications WHERE ride_id = ?", ride);
            jdbc.update("DELETE FROM fidju.ride_sms_notifications WHERE ride_id = ?", ride);
        });
    }

    private UUID passenger(String phone, String... tokens) {
        UUID id = UUID.randomUUID();
        passengers.add(id);
        Timestamp at = Timestamp.from(Instant.parse("2026-10-01T08:00:00Z"));
        jdbc.update(
                "INSERT INTO fidju.users (id, phone_number, first_name, last_name, roles, enabled, created_at,"
                        + " created_by_id, updated_at, updated_by_id)"
                        + " VALUES (?, ?, 'Prénom', 'Nom', ARRAY['PASSENGER']::varchar(20)[], true, ?, ?, ?, ?)",
                id, phone, at, id, at, id);
        for (String token : tokens) {
            jdbc.update(
                    "INSERT INTO fidju.push_devices (installation_id, user_id, platform, app, push_token, created_at,"
                            + " updated_at) VALUES (?, ?, 'ANDROID', 'PASSENGER', ?, now(), now())",
                    UUID.randomUUID(),
                    id,
                    token + "-" + id);
        }
        return id;
    }

    private UUID publish(RideOrigin origin, RideStatus to, UUID passenger, long version, UUID ride) {
        rides.add(ride);
        RideStatusChanged event = new RideStatusChanged(
                ride, version, version, origin, null, to, null, passenger, null, null, null, Instant.now());
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> publisher.publishEvent(event));
        return ride;
    }

    /** Attend que toutes les livraisons du module Notifications soient terminées. */
    private void awaitListenersDone() {
        await().atMost(WAIT).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.event_publication WHERE completion_date IS NULL"
                                + " AND listener_id LIKE 'sn.fidju.notification.%'",
                        Integer.class))
                .isZero());
    }

    private int smsRows(UUID ride) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM fidju.ride_sms_notifications WHERE ride_id = ?", Integer.class, ride);
    }

    @Test
    void anAcceptedRideWithoutInstallationSendsTheTemplateAndNothingPersonalIsLogged(CapturedOutput output) {
        UUID passenger = passenger("+221770000601");
        UUID ride = publish(RideOrigin.APP, RideStatus.ACCEPTEE, passenger, 3, UUID.randomUUID());

        await().atMost(WAIT).untilAsserted(() -> assertThat(sms.sent()).hasSize(1));
        assertThat(sms.sent().get(0).recipient()).isEqualTo("+221770000601");
        assertThat(sms.sent().get(0).text()).isEqualTo("Course acceptee. Votre chauffeur est en route.");
        assertThat(smsRows(ride)).isEqualTo(1);
        awaitListenersDone();
        assertThat(output.getAll())
                .doesNotContain("+221770000601")
                .doesNotContain("770000601")
                .doesNotContain("Course acceptee")
                .doesNotContain(passenger.toString());
    }

    @Test
    void anOnPlaceRideWithoutInstallationSendsTheOnPlaceTemplate() {
        UUID passenger = passenger("+221770000602");
        UUID ride = publish(RideOrigin.APP, RideStatus.SUR_PLACE, passenger, 4, UUID.randomUUID());

        await().atMost(WAIT).untilAsserted(() -> assertThat(sms.sent()).hasSize(1));
        assertThat(sms.sent().get(0).text())
                .isEqualTo("Votre tricycle est sur place. Rejoignez-le au point de prise en charge.");
        assertThat(smsRows(ride)).isEqualTo(1);
    }

    @Test
    void aDefinitivePushFailureSendsTheSms() {
        UUID passenger = passenger("+221770000603", "jeton-sms-AAA");
        push.rejectAsInvalid("jeton-sms-AAA-" + passenger);
        publish(RideOrigin.APP, RideStatus.ACCEPTEE, passenger, 3, UUID.randomUUID());

        await().atMost(WAIT).untilAsserted(() -> assertThat(sms.sent()).hasSize(1));
        assertThat(sms.sent().get(0).recipient()).isEqualTo("+221770000603");
        assertThat(push.sent()).isEmpty();
    }

    @Test
    void aReachedDeviceGetsNoSms() {
        UUID passenger = passenger("+221770000604", "jeton-sms-BBB");
        publish(RideOrigin.APP, RideStatus.SUR_PLACE, passenger, 4, UUID.randomUUID());

        await().atMost(WAIT).untilAsserted(() -> assertThat(push.sent()).hasSize(1));
        awaitListenersDone();
        assertThat(sms.sent()).isEmpty();
    }

    @Test
    void aFinishedRideNeverSendsAnSms() {
        UUID passenger = passenger("+221770000605");
        UUID ride = publish(RideOrigin.APP, RideStatus.TERMINEE, passenger, 6, UUID.randomUUID());

        awaitListenersDone();
        assertThat(sms.sent()).isEmpty();
        assertThat(smsRows(ride)).isZero();
    }

    @Test
    void theSameEventDeliveredTwiceAndTheSameStepAgainSendOneSms() {
        UUID passenger = passenger("+221770000606");
        UUID ride = UUID.randomUUID();
        publish(RideOrigin.APP, RideStatus.ACCEPTEE, passenger, 3, ride);
        await().atMost(WAIT).untilAsserted(() -> assertThat(sms.sent()).hasSize(1));

        // Rejeu du même événement, puis la même étape à une autre version (réattribution) : toujours un seul SMS.
        publish(RideOrigin.APP, RideStatus.ACCEPTEE, passenger, 3, ride);
        publish(RideOrigin.APP, RideStatus.ACCEPTEE, passenger, 5, ride);

        awaitListenersDone();
        assertThat(sms.sent()).hasSize(1);
        assertThat(smsRows(ride)).isEqualTo(1);
    }

    @Test
    void aNumberOutsideTheClosedListIsRefusedAndLoggedWithoutTheNumber(CapturedOutput output) {
        UUID passenger = passenger(UNLISTED);
        UUID ride = publish(RideOrigin.APP, RideStatus.ACCEPTEE, passenger, 3, UUID.randomUUID());

        await().atMost(WAIT).untilAsserted(() -> assertThat(output.getAll()).contains("numéro hors liste"));
        awaitListenersDone();
        assertThat(sms.sent()).isEmpty();
        assertThat(smsRows(ride)).isEqualTo(1);
        assertThat(output.getAll()).doesNotContain(UNLISTED).doesNotContain("770000699");
    }

    @Test
    void theReservationSurvivesARollbackOfTheListenerTransactionAfterTheSend() {
        UUID ride = UUID.randomUUID();
        rides.add(ride);

        try {
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                assertThat(smsLedger.reserve(ride, RideStatus.ACCEPTEE)).isTrue();
                throw new IllegalStateException("annulation simulée après l'envoi");
            });
        } catch (IllegalStateException expected) {
            // La transaction englobante est annulée.
        }

        assertThat(smsRows(ride)).isEqualTo(1);
        assertThat(smsLedger.reserve(ride, RideStatus.ACCEPTEE)).isFalse();
    }

    @Test
    void aDisabledAccountReceivesNoSms() {
        UUID passenger = passenger("+221770000601");
        jdbc.update("UPDATE fidju.users SET enabled = false WHERE id = ?", passenger);
        publish(RideOrigin.APP, RideStatus.ACCEPTEE, passenger, 3, UUID.randomUUID());

        awaitListenersDone();
        assertThat(sms.sent()).isEmpty();
    }

    /** Passerelle « réelle » de test : garde en mémoire les SMS de course reçus. */
    static final class RecordingGateway implements SmsGateway {

        record Sent(String recipient, String text) {

            @Override
            public String toString() {
                return "Sent[masqué]";
            }
        }

        private final List<Sent> sent = new CopyOnWriteArrayList<>();

        @Override
        public void sendLoginCode(PhoneNumber recipient, LoginCode code, Language language) {
            // Pas de code de connexion dans ces tests.
        }

        @Override
        public void sendRideStep(PhoneNumber recipient, String text) {
            sent.add(new Sent(recipient.value(), text));
        }

        @Override
        public void sendReceipt(PhoneNumber recipient, String text) {
            // Pas de SMS de reçu dans ces tests.
        }

        @Override
        public void sendSafetyEscalation(PhoneNumber recipient, String text) {
            // Pas de SMS d'escalade dans ces tests.
        }

        @Override
        public void sendRideShareLink(PhoneNumber recipient, String text) {
            // Pas de SMS de partage dans ces tests.
        }

        List<Sent> sent() {
            return List.copyOf(sent);
        }

        void clear() {
            sent.clear();
        }
    }

    @TestConfiguration
    static class Doubles {

        @Bean
        @Primary
        RecordingGateway recordingGateway() {
            return new RecordingGateway();
        }
    }
}
