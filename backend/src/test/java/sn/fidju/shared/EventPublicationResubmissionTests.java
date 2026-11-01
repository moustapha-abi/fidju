package sn.fidju.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;
import org.springframework.modulith.events.EventPublication;
import org.springframework.modulith.events.IncompleteEventPublications;

/** Choix des livraisons reprises et bornes des paramètres, sans base : registre simulé, horloge fixe. */
class EventPublicationResubmissionTests {

    private static final Instant NOW = Instant.parse("2026-11-01T08:00:00Z");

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

    private static EventPublicationResubmission resubmission(FakeRegistry registry, Duration olderThan) {
        return new EventPublicationResubmission(
                registry,
                new EventPublicationResubmissionProperties(Duration.ofMinutes(1), olderThan),
                Clock.fixed(NOW, ZoneOffset.UTC));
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
