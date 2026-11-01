package sn.fidju.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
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
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.driver.AvailableDriver;
import sn.fidju.driver.DriverAvailability;

/**
 * Reprise périodique des livraisons en échec ({@code sn.fidju.shared.EventPublicationResubmission}), sans redémarrage :
 * l'écouteur de la bascule échoue tant que le faux module Chauffeurs est en panne, sa livraison reste au registre et
 * elle est soumise de nouveau à chaque passage ; la panne levée, la course bascule et la livraison est supprimée.
 *
 * <p>Délais réduits pour le test : passage chaque seconde, livraisons incomplètes depuis plus d'une seconde. Le
 * contexte est fermé après la classe ({@code @DirtiesContext}) : sa reprise de chaque seconde, avec le faux module
 * Chauffeurs, ne doit pas continuer à rejouer les livraisons des autres classes de test, qui partagent la base.
 */
@SpringBootTest(properties = {
    "fidju.events.resubmission.interval=1s",
    "fidju.events.resubmission.older-than=1s"
})
@Import(TestDatabaseConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
@DirtiesContext
class OperatorHandoverResubmissionIntegrationTests {

    private static final Duration WAIT = Duration.ofSeconds(30);

    @MockitoBean
    private DriverAvailability availability;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationEventPublisher publisher;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private RegistryTestRides rides;
    private final List<UUID> created = new ArrayList<>();

    @BeforeEach
    void anEmptyRegistry() {
        rides = new RegistryTestRides(jdbc, publisher, transactionManager);
        rides.emptyRegistry();
    }

    @AfterEach
    void leaveNoRide() {
        created.forEach(rides::delete);
    }

    @Test
    void aFailedDeliveryIsResubmittedPeriodicallyUntilTheHandOverSucceeds(CapturedOutput output) {
        AtomicBoolean failing = new AtomicBoolean(true);
        AtomicInteger failures = new AtomicInteger();
        when(availability.availableDrivers()).thenAnswer(invocation -> {
            if (failing.get()) {
                failures.incrementAndGet();
                throw new IllegalStateException("Panne simulée du module Chauffeurs.");
            }
            return List.<AvailableDriver>of();
        });
        UUID ride = rides.insertSearchingRide();
        created.add(ride);

        rides.publishSearchStarted(ride);

        // Premier échec à la livraison, puis au moins une reprise périodique, qui échoue encore.
        await().atMost(WAIT).untilAsserted(() -> {
            assertThat(failures.get()).isGreaterThanOrEqualTo(2);
            assertThat(output.getAll()).contains("soumise(s) de nouveau à leur écouteur");
        });
        assertThat(rides.status(ride)).isEqualTo("RECHERCHE");
        assertThat(rides.journalSize(ride)).isZero();
        List<Map<String, Object>> pending = rides.publications(ride);
        assertThat(pending).hasSize(1);
        assertThat(pending.get(0).get("completion_date")).isNull();

        failing.set(false);

        await().atMost(WAIT).untilAsserted(() -> {
            assertThat(rides.status(ride)).isEqualTo("DISPATCH_OPERATEUR");
            assertThat(rides.publications(ride)).isEmpty();
        });
        assertThat(rides.journalSize(ride)).isEqualTo(1);
        assertThat(output.getAll())
                .doesNotContain(RegistryTestRides.PHONE_DIGITS)
                .doesNotContain(RegistryTestRides.CUSTOMER_NAME);
    }
}
