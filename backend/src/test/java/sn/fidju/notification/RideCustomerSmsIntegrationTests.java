package sn.fidju.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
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
import sn.fidju.notification.RideStepSmsIntegrationTests.RecordingGateway;
import sn.fidju.ride.RideOrigin;
import sn.fidju.ride.RideQueries;
import sn.fidju.ride.RideStatus;
import sn.fidju.ride.RideStatusChanged;
import sn.fidju.shared.PhoneNumber;

/**
 * SMS au client d'une course saisie par l'opérateur (L1-RID-02, L1-NOT-01 partie 4) de bout en bout : événement publié
 * dans une transaction validée, écouteur dans son propre fil, registre en base PostgreSQL (Testcontainers), politique de
 * recette (liste fermée, plafond) et passerelle « réelle » de test. La lecture du numéro dans le module Courses est
 * simulée : elle a son propre test.
 *
 * <p><strong>Données de test fictives</strong> : numéros et identifiants inventés.
 */
@SpringBootTest(
        properties = {
            "fidju.notification.sms.provider=reel-de-test",
            "fidju.notification.sms.allowed-numbers=+221770000801,+221770000802,+221770000803",
            "fidju.notification.sms.daily-cap=100"
        })
@Import({
    TestDatabaseConfiguration.class,
    RideStepSmsIntegrationTests.Doubles.class,
    RideCustomerSmsIntegrationTests.Rides.class
})
@ExtendWith(OutputCaptureExtension.class)
class RideCustomerSmsIntegrationTests {

    private static final Duration WAIT = Duration.ofSeconds(20);
    private static final String UNLISTED = "+221770000899";

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationEventPublisher publisher;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private RecordingGateway sms;

    @Autowired
    private RideQueries rideQueries;

    private final List<UUID> rides = new ArrayList<>();

    @BeforeEach
    void clean() {
        sms.clear();
    }

    @AfterEach
    void cleanUp() {
        rides.forEach(ride -> {
            jdbc.update("DELETE FROM fidju.ride_sms_notifications WHERE ride_id = ?", ride);
            jdbc.update("DELETE FROM fidju.ride_customer_sms_acceptances WHERE ride_id = ?", ride);
        });
    }

    private UUID operatorRide(String phone) {
        UUID ride = UUID.randomUUID();
        rides.add(ride);
        when(rideQueries.findOperatorCustomerPhone(ride)).thenReturn(Optional.of(PhoneNumber.of(phone)));
        return ride;
    }

    private void publish(UUID ride, RideOrigin origin, RideStatus to, long version) {
        RideStatusChanged event =
                new RideStatusChanged(ride, version, version, origin, null, to, null, null, null, null, null, Instant.now());
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> publisher.publishEvent(event));
    }

    private void awaitListenersDone() {
        await().atMost(WAIT).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.event_publication WHERE completion_date IS NULL"
                                + " AND listener_id LIKE 'sn.fidju.notification.%'",
                        Integer.class))
                .isZero());
    }

    /** Réservations de la course : étapes du registre V44 et transitions vers ACCEPTEE (V49). */
    private int smsRows(UUID ride) {
        return jdbc.queryForObject(
                "SELECT (SELECT count(*) FROM fidju.ride_sms_notifications WHERE ride_id = ?)"
                        + " + (SELECT count(*) FROM fidju.ride_customer_sms_acceptances WHERE ride_id = ?)",
                Integer.class,
                ride,
                ride);
    }

    @Test
    void anAcceptedOperatorRideSendsTheTemplateToTheTypedNumberAndLogsNothingPersonal(CapturedOutput output) {
        UUID ride = operatorRide("+221770000801");
        publish(ride, RideOrigin.OPERATEUR, RideStatus.ACCEPTEE, 3);

        await().atMost(WAIT).untilAsserted(() -> assertThat(sms.sent()).hasSize(1));
        assertThat(sms.sent().get(0).recipient()).isEqualTo("+221770000801");
        assertThat(sms.sent().get(0).text()).isEqualTo("Course acceptee. Votre chauffeur est en route.");
        assertThat(smsRows(ride)).isEqualTo(1);
        awaitListenersDone();
        assertThat(output.getAll())
                .doesNotContain("+221770000801")
                .doesNotContain("770000801")
                .doesNotContain("Course acceptee");
    }

    @Test
    void anOnPlaceOperatorRideSendsTheOnPlaceTemplate() {
        UUID ride = operatorRide("+221770000802");
        publish(ride, RideOrigin.OPERATEUR, RideStatus.SUR_PLACE, 4);

        await().atMost(WAIT).untilAsserted(() -> assertThat(sms.sent()).hasSize(1));
        assertThat(sms.sent().get(0).text())
                .isEqualTo("Votre tricycle est sur place. Rejoignez-le au point de prise en charge.");
    }

    @Test
    void inProgressAndFinishedOperatorRidesSendNothing() {
        UUID ride = operatorRide("+221770000803");
        publish(ride, RideOrigin.OPERATEUR, RideStatus.EN_COURSE, 5);
        publish(ride, RideOrigin.OPERATEUR, RideStatus.TERMINEE, 6);

        awaitListenersDone();
        assertThat(sms.sent()).isEmpty();
        assertThat(smsRows(ride)).isZero();
    }

    @Test
    void hailedRidesSendNothing() {
        UUID ride = operatorRide("+221770000803");
        publish(ride, RideOrigin.HELEE, RideStatus.ACCEPTEE, 3);

        awaitListenersDone();
        assertThat(sms.sent()).isEmpty();
        assertThat(smsRows(ride)).isZero();
    }

    @Test
    void theSameEventDeliveredTwiceSendsOneSms() {
        UUID ride = operatorRide("+221770000801");
        publish(ride, RideOrigin.OPERATEUR, RideStatus.ACCEPTEE, 3);
        await().atMost(WAIT).untilAsserted(() -> assertThat(sms.sent()).hasSize(1));

        publish(ride, RideOrigin.OPERATEUR, RideStatus.ACCEPTEE, 3);

        awaitListenersDone();
        assertThat(sms.sent()).hasSize(1);
        assertThat(smsRows(ride)).isEqualTo(1);
    }

    @Test
    void aReassignmentBackToAcceptedSendsASecondAcceptedSmsAndItsReplayNoThird() {
        UUID ride = operatorRide("+221770000804");
        publish(ride, RideOrigin.OPERATEUR, RideStatus.ACCEPTEE, 3);
        await().atMost(WAIT).untilAsserted(() -> assertThat(sms.sent()).hasSize(1));
        publish(ride, RideOrigin.OPERATEUR, RideStatus.RECHERCHE, 4);
        publish(ride, RideOrigin.OPERATEUR, RideStatus.ACCEPTEE, 5);
        await().atMost(WAIT).untilAsserted(() -> assertThat(sms.sent()).hasSize(2));

        publish(ride, RideOrigin.OPERATEUR, RideStatus.ACCEPTEE, 5);
        publish(ride, RideOrigin.OPERATEUR, RideStatus.ACCEPTEE, 3);

        awaitListenersDone();
        assertThat(sms.sent()).hasSize(2);
        assertThat(sms.sent().get(1).text()).isEqualTo("Course acceptee. Votre chauffeur est en route.");
        assertThat(smsRows(ride)).isEqualTo(2);
    }

    @Test
    void theOnPlaceStepSendsOneSmsPerRideEvenWithANewVersion() {
        UUID ride = operatorRide("+221770000805");
        publish(ride, RideOrigin.OPERATEUR, RideStatus.SUR_PLACE, 4);
        await().atMost(WAIT).untilAsserted(() -> assertThat(sms.sent()).hasSize(1));

        publish(ride, RideOrigin.OPERATEUR, RideStatus.SUR_PLACE, 4);
        publish(ride, RideOrigin.OPERATEUR, RideStatus.SUR_PLACE, 8);

        awaitListenersDone();
        assertThat(sms.sent()).hasSize(1);
        assertThat(smsRows(ride)).isEqualTo(1);
    }

    @Test
    void aNumberOutsideTheClosedListIsRefusedAndLoggedWithoutTheNumber(CapturedOutput output) {
        UUID ride = operatorRide(UNLISTED);
        publish(ride, RideOrigin.OPERATEUR, RideStatus.ACCEPTEE, 3);

        await().atMost(WAIT).untilAsserted(() -> assertThat(output.getAll()).contains("numéro hors liste"));
        awaitListenersDone();
        assertThat(sms.sent()).isEmpty();
        assertThat(smsRows(ride)).isEqualTo(1);
        assertThat(output.getAll()).doesNotContain(UNLISTED).doesNotContain("770000899");
    }

    @TestConfiguration
    static class Rides {

        @Bean
        @Primary
        RideQueries rideQueries() {
            return mock(RideQueries.class);
        }
    }
}
