package sn.fidju.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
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
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.modulith.events.IncompleteEventPublications;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.TestDatabaseConfiguration;

/**
 * Sort des livraisons incomplètes sur la vraie base (table {@code fidju.event_publication}, migration V16), selon la
 * décision du product owner du 1er novembre 2026 (option A) : reprise au démarrage et périodique limitée à une heure,
 * requêtes de l'alerte et de la suppression.
 *
 * <p>Un écouteur de sonde ({@link ProbeListener}), propre à ce test, échoue tant que le test le veut ({@link ProbeState},
 * hors du mandataire de l'écouteur). Les lignes écrites directement pour l'alerte et la suppression sont datées de
 * 2100 : aucune reprise, alerte ni suppression d'un autre contexte de test (dont les seuils suivent l'heure réelle) ne
 * les touche ; le test règle sa propre horloge sur 2100.
 * La reprise périodique du contexte est repoussée à une heure : le test appelle lui-même les méthodes.
 */
@SpringBootTest(properties = "fidju.events.resubmission.interval=1h")
@Import(TestDatabaseConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class EventPublicationRetentionIntegrationTests {

    private static final Duration WAIT = Duration.ofSeconds(20);
    private static final Instant YEAR_2100 = Instant.parse("2100-03-01T00:00:00Z");

    /** Contenu sérialisé reconnaissable : il ne doit jamais apparaître dans les journaux. */
    private static final String SECRET_CONTENT = "contenu-secret-de-sonde";

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationEventPublisher publisher;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private EventPublicationResubmission resubmission;

    @Autowired
    private IncompleteEventPublications publications;

    @Autowired
    private IncompleteDeliveries deliveries;

    @Autowired
    private ProbeState probe;

    @Autowired
    private Environment environment;

    private final List<UUID> inserted = new ArrayList<>();

    @BeforeEach
    void anEmptyRegistry() {
        // La base est partagée par toutes les classes de test : une livraison laissée par une autre classe serait reprise
        // ici.
        jdbc.update("DELETE FROM fidju.event_publication");
        probe.reset();
    }

    @AfterEach
    void leaveNoProbe() {
        jdbc.update("DELETE FROM fidju.event_publication WHERE event_type = ?", ProbeEvent.class.getName());
        inserted.forEach(id -> jdbc.update("DELETE FROM fidju.event_publication WHERE id = ?", id));
    }

    /**
     * Après un échec, la livraison de moins d'une heure est reprise au démarrage ; celle de plus d'une heure n'est
     * reprise ni au démarrage ni par la reprise périodique, et reste au registre.
     */
    @Test
    void deliveriesOlderThanAnHourAreNoLongerReplayedAtStartupNorPeriodically() {
        assertThat(environment.getProperty(
                        "spring.modulith.events.republish-outstanding-events-on-restart", Boolean.class))
                .isFalse();
        UUID young = UUID.randomUUID();
        UUID old = UUID.randomUUID();
        probe.failing.set(true);

        publish(new ProbeEvent(young));
        publish(new ProbeEvent(old));
        await().atMost(WAIT).until(() -> probe.failures.get() >= 2);
        await().atMost(WAIT).untilAsserted(() -> assertThat(probeRows()).hasSize(2));
        // La livraison « ancienne » est datée de plus d'une heure.
        assertThat(jdbc.update(
                        "UPDATE fidju.event_publication SET publication_date = publication_date - interval '2 hours'"
                                + " WHERE serialized_event LIKE ?",
                        "%" + old + "%"))
                .isEqualTo(1);
        probe.failing.set(false);

        assertThat(resubmission.resubmitOnStartup()).isEqualTo(1);

        await().atMost(WAIT).untilAsserted(() -> {
            assertThat(probe.handled).containsExactly(young);
            assertThat(probeRows()).hasSize(1);
        });
        assertThat((String) probeRows().get(0).get("serialized_event")).contains(old.toString());

        // Reprise périodique : la livraison ancienne n'est pas reprise non plus ; même la reprise sans filtre d'âge
        // minimal (« older-than ») ne la rejoue pas.
        assertThat(resubmission.resubmit()).isZero();
        assertThat(resubmission.resubmitOnStartup()).isZero();
        assertThat(probe.handled).containsExactly(young);
        assertThat(probeRows()).hasSize(1);
    }

    /** Requête de l'alerte : livraisons incomplètes publiées avant l'instant donné, sans leur contenu. */
    @Test
    void theAlertListsIncompleteDeliveriesWithoutTheirContent(CapturedOutput output) {
        UUID stale = insert(YEAR_2100.minus(Duration.ofMinutes(6)), null);
        UUID fresh = insert(YEAR_2100.minus(Duration.ofMinutes(4)), null);
        UUID completed = insert(YEAR_2100.minus(Duration.ofMinutes(10)), YEAR_2100.minus(Duration.ofMinutes(9)));

        List<IncompleteDeliveries.IncompleteDelivery> found =
                deliveries.publishedBefore(YEAR_2100.minus(Duration.ofMinutes(5)));

        assertThat(found).extracting(IncompleteDeliveries.IncompleteDelivery::id).containsExactly(stale);
        IncompleteDeliveries.IncompleteDelivery delivery = found.get(0);
        assertThat(delivery.eventType()).isEqualTo("java.lang.String");
        assertThat(delivery.listenerId()).isEqualTo("sn.fidju.shared.Sonde.on(java.lang.String)");
        assertThat(delivery.publishedAt()).isEqualTo(YEAR_2100.minus(Duration.ofMinutes(6)));
        assertThat(deliveries.publishedBefore(YEAR_2100))
                .extracting(IncompleteDeliveries.IncompleteDelivery::id)
                .containsExactly(stale, fresh)
                .doesNotContain(completed);

        // Alerte de bout en bout, horloge réglée en 2100 : une fois, au marqueur, sans le contenu sérialisé.
        EventPublicationResubmission at2100 = at(YEAR_2100);
        assertThat(at2100.alertOnFailedDeliveries()).isEqualTo(1);
        assertThat(at2100.alertOnFailedDeliveries()).isZero();
        assertThat(output.getAll())
                .contains(EventPublicationResubmission.ALERT_MARKER + " livraison " + stale)
                .doesNotContain(EventPublicationResubmission.ALERT_MARKER + " livraison " + fresh)
                .doesNotContain(SECRET_CONTENT);
    }

    /** Suppression : livraisons incomplètes de plus de 30 jours supprimées ; plus récentes et terminées conservées. */
    @Test
    void incompleteDeliveriesOlderThanThirtyDaysAreDeletedAndTheOthersKept(CapturedOutput output) {
        UUID expired = insert(YEAR_2100.minus(Duration.ofDays(31)), null);
        UUID alsoExpired = insert(YEAR_2100.minus(Duration.ofDays(40)), null);
        UUID kept = insert(YEAR_2100.minus(Duration.ofDays(29)), null);
        UUID completed = insert(YEAR_2100.minus(Duration.ofDays(60)), YEAR_2100.minus(Duration.ofDays(59)));

        assertThat(at(YEAR_2100).deleteExpiredDeliveries()).isEqualTo(2);

        assertThat(exists(expired)).isFalse();
        assertThat(exists(alsoExpired)).isFalse();
        assertThat(exists(kept)).isTrue();
        assertThat(exists(completed)).isTrue();
        assertThat(at(YEAR_2100).deleteExpiredDeliveries()).isZero();
        assertThat(output.getAll())
                .contains("2 livraison(s) d'événement incomplète(s) depuis plus de PT720H")
                .doesNotContain(SECRET_CONTENT);
    }

    /** Suppression par lots : plus de lignes qu'un lot, toutes supprimées. */
    @Test
    void aLargePurgeIsDoneInSeveralBatches() {
        int count = JdbcIncompleteDeliveries.DELETE_BATCH_SIZE + 3;
        for (int i = 0; i < count; i++) {
            insert(YEAR_2100.minus(Duration.ofDays(31)).minusSeconds(i), null);
        }
        UUID kept = insert(YEAR_2100.minus(Duration.ofDays(1)), null);

        assertThat(deliveries.deletePublishedBefore(YEAR_2100.minus(Duration.ofDays(30)))).isEqualTo(count);

        assertThat(exists(kept)).isTrue();
    }

    // ---------------------------------------------------------------- outils

    /** Composant au réglage par défaut (5 minutes, 1 heure, 30 jours) sur le vrai registre, horloge fixée. */
    private EventPublicationResubmission at(Instant now) {
        return new EventPublicationResubmission(
                publications,
                deliveries,
                new EventPublicationResubmissionProperties(Duration.ofMinutes(1), Duration.ofMinutes(1)),
                new EventPublicationRetentionProperties(Duration.ofMinutes(5), Duration.ofHours(1), Duration.ofDays(30)),
                Clock.fixed(now, ZoneOffset.UTC));
    }

    private void publish(ProbeEvent event) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> publisher.publishEvent(event));
    }

    private List<Map<String, Object>> probeRows() {
        return jdbc.queryForList(
                "SELECT id, serialized_event, publication_date, completion_date FROM fidju.event_publication"
                        + " WHERE event_type = ?",
                ProbeEvent.class.getName());
    }

    /** Ligne écrite directement, au type {@code java.lang.String} et à un écouteur qui n'existe pas. */
    private UUID insert(Instant publishedAt, Instant completedAt) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.event_publication (id, listener_id, event_type, serialized_event, publication_date,"
                        + " completion_date) VALUES (?, 'sn.fidju.shared.Sonde.on(java.lang.String)', 'java.lang.String',"
                        + " ?, ?, ?)",
                id,
                "\"" + SECRET_CONTENT + "\"",
                OffsetDateTime.ofInstant(publishedAt, ZoneOffset.UTC),
                completedAt == null ? null : OffsetDateTime.ofInstant(completedAt, ZoneOffset.UTC));
        inserted.add(id);
        return id;
    }

    private boolean exists(UUID id) {
        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM fidju.event_publication WHERE id = ?", Integer.class, id);
        return count != null && count == 1;
    }

    /** Événement de sonde, propre à ce test. */
    public record ProbeEvent(UUID id) {}

    /** État de la sonde, lu et réglé par le test : bean simple, sans mandataire. */
    static final class ProbeState {

        final AtomicBoolean failing = new AtomicBoolean();
        final AtomicInteger failures = new AtomicInteger();
        final Set<UUID> handled = ConcurrentHashMap.newKeySet();

        void reset() {
            failing.set(false);
            failures.set(0);
            handled.clear();
        }
    }

    /** Écouteur de sonde, livré par le registre de publications comme ceux du cœur (mandataire asynchrone). */
    static class ProbeListener {

        private final ProbeState state;

        ProbeListener(ProbeState state) {
            this.state = state;
        }

        @ApplicationModuleListener
        public void on(ProbeEvent event) {
            if (state.failing.get()) {
                state.failures.incrementAndGet();
                throw new IllegalStateException("Panne simulée de l'écouteur de sonde.");
            }
            state.handled.add(event.id());
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Probes {

        @Bean
        ProbeState probeState() {
            return new ProbeState();
        }

        @Bean
        ProbeListener probeListener(ProbeState probeState) {
            return new ProbeListener(probeState);
        }
    }
}
