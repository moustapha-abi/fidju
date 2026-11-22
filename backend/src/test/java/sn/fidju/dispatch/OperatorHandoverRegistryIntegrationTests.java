package sn.fidju.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.ride.RideStatusChanged;

/**
 * Registre de publications de Spring Modulith pour la bascule en dispatch opérateur (L1-DSP-02, remarque de revue de
 * la pull request #158 ; {@code docs/conception/evenements-modules.md}, règles 5, 7 et 11), sur la vraie base
 * (table {@code fidju.event_publication}, migration V16).
 *
 * <p>La bascule passe par {@link ControllableRideAssignment}, qui délègue au vrai module Courses après un crochet : il
 * permet de retenir l'écouteur pendant qu'on lit le registre, ou de le faire échouer. Le passage en {@code RECHERCHE}
 * est publié comme le fait le module Courses, dans une transaction validée. La reprise périodique est repoussée à une
 * heure : seule la reprise du démarrage agit ici (la reprise périodique est éprouvée par
 * {@link OperatorHandoverResubmissionIntegrationTests}, ses limites d'âge par
 * {@code sn.fidju.shared.EventPublicationRetentionIntegrationTests}).
 */
@SpringBootTest(properties = "fidju.events.resubmission.interval=1h")
@Import({TestDatabaseConfiguration.class, ControllableRideAssignment.Beans.class})
@ExtendWith(OutputCaptureExtension.class)
class OperatorHandoverRegistryIntegrationTests {

    private static final Duration WAIT = Duration.ofSeconds(20);

    @Autowired
    private ControllableRideAssignment assignment;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationEventPublisher publisher;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private ConfigurableApplicationContext context;

    @Autowired
    private Environment environment;

    private RegistryTestRides rides;
    private final List<UUID> created = new ArrayList<>();

    @BeforeEach
    void anEmptyRegistry() {
        rides = new RegistryTestRides(jdbc, publisher, transactionManager);
        rides.emptyRegistry();
        // Paramètres d'attribution jamais saisis : la course bascule aussitôt chez l'opérateur (ADR 0063, décision 5).
        TestDatabase.owner().update("DELETE FROM fidju.dispatch_settings");
        assignment.reset();
    }

    @AfterEach
    void leaveNoRide() {
        assignment.reset();
        created.forEach(rides::delete);
    }

    /** Table créée par Flyway (V16) sous fidju_migration, au schéma PostgreSQL de Spring Modulith 1.4. */
    @Test
    void theRegistryTableHasTheSpringModulithSchema() {
        assertThat(jdbc.queryForObject(
                        "SELECT tableowner FROM pg_tables WHERE schemaname = 'fidju' AND tablename = 'event_publication'",
                        String.class))
                .isEqualTo("fidju_migration");
        List<String> columns = jdbc.queryForList(
                "SELECT column_name || ' ' || data_type || ' ' || is_nullable FROM information_schema.columns"
                        + " WHERE table_schema = 'fidju' AND table_name = 'event_publication' ORDER BY ordinal_position",
                String.class);
        assertThat(columns).containsExactly(
                "id uuid NO",
                "listener_id text NO",
                "event_type text NO",
                "serialized_event text NO",
                "publication_date timestamp with time zone NO",
                "completion_date timestamp with time zone YES");
    }

    /**
     * La livraison est écrite au registre avec la course, dans la transaction de l'émetteur ; elle y reste pendant que
     * l'écouteur travaille, puis elle est supprimée une fois la bascule faite (mode de complétion par suppression).
     */
    @Test
    void aDeliveryIsRecordedThenDeletedOnceHandled() throws Exception {
        CountDownLatch listening = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        assignment.beforeHandOver(rideId -> {
            listening.countDown();
            if (!release.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Le test n'a pas relâché l'écouteur.");
            }
        });
        UUID ride = searchingRide();

        rides.publishSearchStarted(ride);

        assertThat(listening.await(20, TimeUnit.SECONDS)).as("écouteur appelé").isTrue();
        List<Map<String, Object>> pending = rides.publications(ride);
        assertThat(pending).hasSize(1);
        Map<String, Object> delivery = pending.get(0);
        assertThat((String) delivery.get("listener_id")).contains("sn.fidju.dispatch.OperatorHandover.on");
        assertThat((String) delivery.get("event_type")).isEqualTo(RideStatusChanged.class.getName());
        assertThat(delivery.get("publication_date")).isNotNull();
        assertThat(delivery.get("completion_date")).isNull();
        // Événement sérialisé en JSON : identifiants et statuts, aucune donnée personnelle (règles 5 et 6).
        assertThat((String) delivery.get("serialized_event"))
                .contains("\"toStatus\":\"RECHERCHE\"")
                .doesNotContain(RegistryTestRides.PHONE_DIGITS)
                .doesNotContain(RegistryTestRides.CUSTOMER_NAME);
        assertThat(rides.status(ride)).isEqualTo("RECHERCHE");

        release.countDown();

        // Bascule faite ; sa propre publication (DISPATCH_OPERATEUR) est livrée elle aussi, puis supprimée.
        await().atMost(WAIT).untilAsserted(() -> {
            assertThat(rides.status(ride)).isEqualTo("DISPATCH_OPERATEUR");
            assertThat(rides.publications(ride)).isEmpty();
        });
        assertThat(rides.journalSize(ride)).isEqualTo(1);
    }

    /**
     * L'écouteur échoue : sa transaction est annulée, la course reste en {@code RECHERCHE} et la livraison reste au
     * registre. Au démarrage suivant du cœur, la livraison, de moins d'une heure, est rejouée par
     * {@code sn.fidju.shared.EventPublicationResubmission} (la reprise au démarrage de Spring Modulith,
     * {@code spring.modulith.events.republish-outstanding-events-on-restart}, est désactivée) et la course bascule. Le
     * démarrage est simulé par l'événement que Spring Boot publie à la fin du démarrage ({@link ApplicationReadyEvent}).
     */
    @Test
    void aFailedDeliveryStaysInTheRegistryAndIsReplayedOnRestart(CapturedOutput output) throws Exception {
        AtomicBoolean failing = new AtomicBoolean(true);
        AtomicInteger failures = new AtomicInteger();
        assignment.beforeHandOver(rideId -> {
            if (failing.get()) {
                failures.incrementAndGet();
                throw new IllegalStateException("Panne simulée de la bascule.");
            }
        });
        UUID ride = searchingRide();

        rides.publishSearchStarted(ride);

        await().atMost(WAIT).until(() -> failures.get() >= 1);
        assertThat(rides.status(ride)).isEqualTo("RECHERCHE");
        assertThat(rides.journalSize(ride)).isZero();
        List<Map<String, Object>> pending = rides.publications(ride);
        assertThat(pending).hasSize(1);
        assertThat(pending.get(0).get("completion_date")).isNull();

        failing.set(false);
        assertThat(environment.getProperty(
                        "spring.modulith.events.republish-outstanding-events-on-restart", Boolean.class))
                .isFalse();
        context.publishEvent(new ApplicationReadyEvent(new SpringApplication(), new String[0], context, Duration.ZERO));

        await().atMost(WAIT).untilAsserted(() -> {
            assertThat(rides.status(ride)).isEqualTo("DISPATCH_OPERATEUR");
            assertThat(rides.publications(ride)).isEmpty();
        });
        assertThat(rides.journalSize(ride)).isEqualTo(1);
        // Les journaux de l'échec et de la reprise ne contiennent ni numéro ni nom.
        assertThat(output.getAll())
                .doesNotContain(RegistryTestRides.PHONE_DIGITS)
                .doesNotContain(RegistryTestRides.CUSTOMER_NAME);
    }

    /** Rejouée une seconde fois après la bascule, la même livraison ne fait aucune transition de plus (règle 7). */
    @Test
    void aDeliveryReplayedAfterTheHandOverChangesNothing() {
        UUID ride = searchingRide();

        rides.publishSearchStarted(ride);
        await().atMost(WAIT).untilAsserted(() -> {
            assertThat(rides.status(ride)).isEqualTo("DISPATCH_OPERATEUR");
            assertThat(rides.publications(ride)).isEmpty();
        });
        rides.publishSearchStarted(ride);

        await().atMost(WAIT).untilAsserted(() -> assertThat(rides.publications(ride)).isEmpty());
        assertThat(rides.status(ride)).isEqualTo("DISPATCH_OPERATEUR");
        assertThat(rides.journalSize(ride)).isEqualTo(1);
    }

    private UUID searchingRide() {
        UUID ride = rides.insertSearchingRide();
        created.add(ride);
        return ride;
    }
}
