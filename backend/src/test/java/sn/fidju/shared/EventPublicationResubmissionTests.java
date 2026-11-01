package sn.fidju.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.modulith.events.EventPublication;
import org.springframework.modulith.events.IncompleteEventPublications;

/**
 * Sort des livraisons incomplètes (décision du product owner du 1er novembre 2026, option A), sans base : registre
 * simulé, horloge réglée par le test. Reprise périodique et au démarrage limitée à {@code retry-for}, alerte unique à
 * {@code alert-after}, suppression à {@code delete-after}, bornes des paramètres.
 */
@ExtendWith(OutputCaptureExtension.class)
class EventPublicationResubmissionTests {

    private static final Instant NOW = Instant.parse("2026-11-01T08:00:00Z");

    private static final EventPublicationRetentionProperties DECIDED =
            new EventPublicationRetentionProperties(Duration.ofMinutes(5), Duration.ofHours(1), Duration.ofDays(30));

    // ---------------------------------------------------------------- reprise périodique

    @Test
    void onlyPublicationsOlderThanTheThresholdAreResubmitted() {
        Publication old = new Publication(NOW.minusSeconds(120));
        Publication justAtThreshold = new Publication(NOW.minusSeconds(60));
        Publication recent = new Publication(NOW.minusSeconds(5));
        FakeRegistry registry = new FakeRegistry(List.of(old, justAtThreshold, recent));

        int count = resubmission(registry, Duration.ofMinutes(1)).resubmit();

        assertThat(count).isEqualTo(1);
        assertThat(registry.resubmitted).containsExactly(old);
    }

    @Test
    void aZeroAgeResubmitsEveryIncompletePublicationPublishedBeforeNow() {
        Publication old = new Publication(NOW.minusSeconds(120));
        Publication recent = new Publication(NOW.minusMillis(1));
        FakeRegistry registry = new FakeRegistry(List.of(old, recent));

        int count = resubmission(registry, Duration.ZERO).resubmit();

        assertThat(count).isEqualTo(2);
        assertThat(registry.resubmitted).containsExactly(old, recent);
    }

    @Test
    void nothingToResubmit() {
        FakeRegistry registry = new FakeRegistry(List.of());

        int count = resubmission(registry, Duration.ofMinutes(1)).resubmit();

        assertThat(count).isZero();
        assertThat(registry.resubmitted).isEmpty();
    }

    /** Réessais pendant une heure : une livraison d'une heure ou plus n'est plus reprise. */
    @Test
    void publicationsOfAnHourOrMoreAreNoLongerResubmitted() {
        Publication lastRetry = new Publication(NOW.minus(Duration.ofHours(1)).plusSeconds(1));
        Publication anHour = new Publication(NOW.minus(Duration.ofHours(1)));
        Publication twoHours = new Publication(NOW.minus(Duration.ofHours(2)));
        Publication aMonth = new Publication(NOW.minus(Duration.ofDays(31)));
        FakeRegistry registry = new FakeRegistry(List.of(aMonth, twoHours, anHour, lastRetry));

        int count = resubmission(registry, Duration.ofMinutes(1)).resubmit();

        assertThat(count).isEqualTo(1);
        assertThat(registry.resubmitted).containsExactly(lastRetry);
    }

    // ---------------------------------------------------------------- reprise au démarrage

    /**
     * Au démarrage, toute livraison de moins d'une heure est reprise, même plus récente que {@code older-than} ; une
     * livraison d'une heure ou plus ne l'est pas.
     */
    @Test
    void atStartupOnlyPublicationsYoungerThanAnHourAreResubmitted() {
        Publication recent = new Publication(NOW.minusSeconds(5));
        Publication lastRetry = new Publication(NOW.minus(Duration.ofHours(1)).plusSeconds(1));
        Publication anHour = new Publication(NOW.minus(Duration.ofHours(1)));
        Publication aMonth = new Publication(NOW.minus(Duration.ofDays(31)));
        FakeRegistry registry = new FakeRegistry(List.of(aMonth, anHour, lastRetry, recent));

        int count = resubmission(registry, Duration.ofMinutes(1)).resubmitOnStartup();

        assertThat(count).isEqualTo(2);
        assertThat(registry.resubmitted).containsExactly(lastRetry, recent);
    }

    // ---------------------------------------------------------------- alerte

    /**
     * Une livraison incomplète depuis plus de cinq minutes produit une seule alerte : journal ERROR au marqueur stable,
     * avec l'identifiant, le type d'événement et l'écouteur ; pas avant cinq minutes, pas à chaque passage.
     */
    @Test
    void aFailedDeliveryIsReportedOnceAfterFiveMinutes(CapturedOutput output) {
        MutableClock clock = new MutableClock(NOW);
        UUID id = UUID.fromString("0190d0a0-0000-7000-8000-0000000009a1");
        FakeDeliveries deliveries = new FakeDeliveries();
        deliveries.add(new IncompleteDeliveries.IncompleteDelivery(
                id, "sn.fidju.ride.RideStatusChanged", "sn.fidju.dispatch.OperatorHandover.on(x)", NOW));
        EventPublicationResubmission resubmission = resubmission(new FakeRegistry(List.of()), deliveries, clock);
        // Les journaux d'autres contextes du même processus de test peuvent passer : seule cette livraison compte.
        String alert = EventPublicationResubmission.ALERT_MARKER + " livraison " + id;

        clock.advance(Duration.ofMinutes(5));
        assertThat(resubmission.alertOnFailedDeliveries()).isZero();
        assertThat(output.getAll()).doesNotContain(alert);

        clock.advance(Duration.ofSeconds(1));
        assertThat(resubmission.alertOnFailedDeliveries()).isEqualTo(1);
        clock.advance(Duration.ofMinutes(1));
        assertThat(resubmission.alertOnFailedDeliveries()).isZero();
        clock.advance(Duration.ofHours(2));
        assertThat(resubmission.alertOnFailedDeliveries()).isZero();

        String logs = output.getAll();
        assertThat(occurrences(logs, alert)).isEqualTo(1);
        assertThat(logs)
                .contains("ERROR")
                .contains(alert + " incomplète depuis plus de PT5M")
                .contains("sn.fidju.ride.RideStatusChanged")
                .contains("sn.fidju.dispatch.OperatorHandover.on(x)");
    }

    /** Chaque livraison a sa propre alerte ; une livraison sortie du registre est oubliée. */
    @Test
    void eachFailedDeliveryIsReportedOnce() {
        MutableClock clock = new MutableClock(NOW);
        FakeDeliveries deliveries = new FakeDeliveries();
        IncompleteDeliveries.IncompleteDelivery first = delivery(NOW.minus(Duration.ofMinutes(10)));
        IncompleteDeliveries.IncompleteDelivery second = delivery(NOW.minus(Duration.ofMinutes(1)));
        deliveries.add(first);
        deliveries.add(second);
        EventPublicationResubmission resubmission = resubmission(new FakeRegistry(List.of()), deliveries, clock);

        assertThat(resubmission.alertOnFailedDeliveries()).isEqualTo(1);
        clock.advance(Duration.ofMinutes(5));
        assertThat(resubmission.alertOnFailedDeliveries()).isEqualTo(1);
        assertThat(resubmission.alertOnFailedDeliveries()).isZero();

        deliveries.remove(first);
        assertThat(resubmission.alertOnFailedDeliveries()).isZero();
    }

    // ---------------------------------------------------------------- suppression

    @Test
    void deliveriesOlderThanThirtyDaysAreDeleted(CapturedOutput output) {
        FakeDeliveries deliveries = new FakeDeliveries();
        IncompleteDeliveries.IncompleteDelivery expired = delivery(NOW.minus(Duration.ofDays(30)).minusSeconds(1));
        IncompleteDeliveries.IncompleteDelivery thirtyDays = delivery(NOW.minus(Duration.ofDays(30)));
        IncompleteDeliveries.IncompleteDelivery recent = delivery(NOW.minus(Duration.ofDays(29)));
        deliveries.add(expired);
        deliveries.add(thirtyDays);
        deliveries.add(recent);
        EventPublicationResubmission resubmission =
                resubmission(new FakeRegistry(List.of()), deliveries, new MutableClock(NOW));

        assertThat(resubmission.deleteExpiredDeliveries()).isEqualTo(1);

        assertThat(deliveries.all).containsExactly(thirtyDays, recent);
        assertThat(output.getAll()).contains("1 livraison(s) d'événement incomplète(s) depuis plus de PT720H");
        assertThat(resubmission.deleteExpiredDeliveries()).isZero();
    }

    // ---------------------------------------------------------------- bornes

    @Test
    void theParametersAreBounded() {
        EventPublicationResubmissionProperties defaults =
                new EventPublicationResubmissionProperties(Duration.ofMinutes(1), Duration.ofMinutes(1));
        assertThat(defaults.interval()).isEqualTo(Duration.ofMinutes(1));
        assertThat(new EventPublicationResubmissionProperties(Duration.ofSeconds(1), Duration.ZERO).olderThan())
                .isEqualTo(Duration.ZERO);

        assertThatThrownBy(() -> new EventPublicationResubmissionProperties(Duration.ZERO, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("fidju.events.resubmission.interval");
        assertThatThrownBy(() -> new EventPublicationResubmissionProperties(Duration.ofSeconds(-1), Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("fidju.events.resubmission.interval");
        assertThatThrownBy(() -> new EventPublicationResubmissionProperties(null, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("fidju.events.resubmission.interval");
        assertThatThrownBy(
                        () -> new EventPublicationResubmissionProperties(Duration.ofMinutes(1), Duration.ofSeconds(-1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("fidju.events.resubmission.older-than");
        assertThatThrownBy(() -> new EventPublicationResubmissionProperties(Duration.ofMinutes(1), null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("fidju.events.resubmission.older-than");
    }

    /** Valeurs de la décision du 1er novembre 2026 ; alerte < arrêt des réessais < suppression, toutes positives. */
    @Test
    void theRetentionParametersAreBounded() {
        assertThat(DECIDED.alertAfter()).isEqualTo(Duration.ofMinutes(5));
        assertThat(DECIDED.retryFor()).isEqualTo(Duration.ofHours(1));
        assertThat(DECIDED.deleteAfter()).isEqualTo(Duration.ofDays(30));
        Duration minute = Duration.ofMinutes(1);
        Duration hour = Duration.ofHours(1);
        Duration day = Duration.ofDays(1);

        expectRefused(null, hour, day, "fidju.events.alert-after");
        expectRefused(Duration.ZERO, hour, day, "fidju.events.alert-after");
        expectRefused(minute.negated(), hour, day, "fidju.events.alert-after");
        expectRefused(minute, null, day, "fidju.events.retry-for");
        expectRefused(minute, Duration.ZERO, day, "fidju.events.retry-for");
        expectRefused(minute, hour, null, "fidju.events.delete-after");
        expectRefused(minute, hour, Duration.ZERO, "fidju.events.delete-after");
        // Alerte au plus tard à l'arrêt des réessais : refusée.
        expectRefused(hour, hour, day, "fidju.events.alert-after");
        expectRefused(day, hour, Duration.ofDays(2), "fidju.events.alert-after");
        // Arrêt des réessais au plus tard à la suppression : refusé.
        expectRefused(minute, day, day, "fidju.events.retry-for");
        expectRefused(minute, Duration.ofDays(2), day, "fidju.events.retry-for");

        assertThat(new EventPublicationRetentionProperties(Duration.ofSeconds(1), Duration.ofSeconds(2),
                                Duration.ofSeconds(3))
                        .deleteAfter())
                .isEqualTo(Duration.ofSeconds(3));
    }

    /** L'âge minimal de la reprise périodique doit rester sous la durée des réessais, sinon rien ne serait repris. */
    @Test
    void theResubmissionAgeMustStayBelowTheRetryWindow() {
        EventPublicationResubmissionProperties sameAsRetry =
                new EventPublicationResubmissionProperties(Duration.ofMinutes(1), Duration.ofHours(1));

        assertThatThrownBy(() -> new EventPublicationResubmission(new FakeRegistry(List.of()), new FakeDeliveries(),
                        sameAsRetry, DECIDED, Clock.fixed(NOW, ZoneOffset.UTC)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("fidju.events.resubmission.older-than")
                .hasMessageContaining("fidju.events.retry-for");
    }

    // ---------------------------------------------------------------- outils

    private static void expectRefused(Duration alert, Duration retry, Duration delete, String property) {
        assertThatThrownBy(() -> new EventPublicationRetentionProperties(alert, retry, delete))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith(property);
    }

    private static int occurrences(String text, String part) {
        int count = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + part.length())) {
            count++;
        }
        return count;
    }

    private static IncompleteDeliveries.IncompleteDelivery delivery(Instant publishedAt) {
        return new IncompleteDeliveries.IncompleteDelivery(
                UUID.randomUUID(), "sn.fidju.ride.RideStatusChanged", "écouteur fictif", publishedAt);
    }

    private static EventPublicationResubmission resubmission(FakeRegistry registry, Duration olderThan) {
        return new EventPublicationResubmission(
                registry,
                new FakeDeliveries(),
                new EventPublicationResubmissionProperties(Duration.ofMinutes(1), olderThan),
                DECIDED,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static EventPublicationResubmission resubmission(
            FakeRegistry registry, FakeDeliveries deliveries, Clock clock) {
        return new EventPublicationResubmission(
                registry,
                deliveries,
                new EventPublicationResubmissionProperties(Duration.ofMinutes(1), Duration.ofMinutes(1)),
                DECIDED,
                clock);
    }

    /** Horloge que le test fait avancer. */
    private static final class MutableClock extends Clock {

        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            throw new UnsupportedOperationException("Non utilisé.");
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    /** Registre simulé : applique le filtre reçu aux livraisons incomplètes, comme Spring Modulith. */
    private static final class FakeRegistry implements IncompleteEventPublications {

        private final List<EventPublication> incomplete;
        private final List<EventPublication> resubmitted = new ArrayList<>();

        FakeRegistry(List<EventPublication> incomplete) {
            this.incomplete = incomplete;
        }

        @Override
        public void resubmitIncompletePublications(Predicate<EventPublication> filter) {
            for (EventPublication publication : incomplete) {
                if (filter.test(publication)) {
                    resubmitted.add(publication);
                }
            }
        }

        @Override
        public void resubmitIncompletePublicationsOlderThan(Duration duration) {
            throw new UnsupportedOperationException("Non utilisé.");
        }
    }

    /** Livraisons incomplètes simulées, comme la table : sans contenu d'événement. */
    private static final class FakeDeliveries implements IncompleteDeliveries {

        private final List<IncompleteDelivery> all = new ArrayList<>();

        void add(IncompleteDelivery delivery) {
            all.add(delivery);
        }

        void remove(IncompleteDelivery delivery) {
            all.remove(delivery);
        }

        @Override
        public List<IncompleteDelivery> publishedBefore(Instant instant) {
            return all.stream().filter(it -> it.publishedAt().isBefore(instant)).toList();
        }

        @Override
        public int deletePublishedBefore(Instant instant) {
            List<IncompleteDelivery> expired = publishedBefore(instant);
            all.removeAll(expired);
            return expired.size();
        }
    }

    /** Livraison incomplète publiée à l'heure donnée. */
    private record Publication(Instant publicationDate) implements EventPublication {

        @Override
        public UUID getIdentifier() {
            return UUID.nameUUIDFromBytes(publicationDate.toString().getBytes(StandardCharsets.UTF_8));
        }

        @Override
        public Object getEvent() {
            return "événement fictif";
        }

        @Override
        public Instant getPublicationDate() {
            return publicationDate;
        }

        @Override
        public Optional<Instant> getCompletionDate() {
            return Optional.empty();
        }
    }
}
