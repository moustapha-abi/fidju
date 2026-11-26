package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.Period;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Calcul de la note du chauffeur par le module Chauffeurs (ADR 0033, L1-SAF-02) : fenêtre de 12 mois glissants à
 * l'instant de lecture, seuil, arrondi. Le fournisseur de notes ({@link DriverRatingProvider}) est un faux en mémoire qui
 * applique la même convention de fenêtre {@code [début, fin[} que le module {@code safety} ; l'horloge est simulée par
 * l'instant de lecture passé au calcul.
 */
class DriverRatingsTests {

    private static final UUID DRIVER = UUID.fromString("0190d0a0-0000-7000-8000-000000000a01");
    private static final UUID OTHER_DRIVER = UUID.fromString("0190d0a0-0000-7000-8000-000000000a02");
    private static final Instant NOW = Instant.parse("2026-11-26T10:00:00Z");

    /** Faux fournisseur : notes en mémoire, fenêtre {@code [from, to[}, et trace des appels. */
    private static final class InMemoryRatings implements DriverRatingProvider {

        private record Note(UUID driver, Instant at, int score) {}

        private final List<Note> notes = new ArrayList<>();
        final List<Instant[]> windows = new ArrayList<>();

        void add(UUID driver, Instant at, int score) {
            notes.add(new Note(driver, at, score));
        }

        @Override
        public RatingTotals totals(UUID driverId, Instant from, Instant to) {
            windows.add(new Instant[] {from, to});
            long count = 0;
            long sum = 0;
            for (Note note : notes) {
                if (note.driver().equals(driverId) && !note.at().isBefore(from) && note.at().isBefore(to)) {
                    count++;
                    sum += note.score();
                }
            }
            return new RatingTotals(count, sum);
        }
    }

    private static DriverRatings ratings(InMemoryRatings provider) {
        return new DriverRatings(provider, new DriverRatingProperties(5, Period.ofMonths(12)));
    }

    @Test
    void fourRatingsInTheWindowGiveNoValueAndFiveGiveTheAverage() {
        InMemoryRatings provider = new InMemoryRatings();
        for (int i = 0; i < 4; i++) {
            provider.add(DRIVER, NOW.minusSeconds(3600L * (i + 1)), 5);
        }
        assertThat(ratings(provider).averageAt(DRIVER, NOW)).isEmpty();

        provider.add(DRIVER, NOW.minusSeconds(60), 4);

        assertThat(ratings(provider).averageAt(DRIVER, NOW)).hasValue(new BigDecimal("4.8"));
    }

    @Test
    void aRatingRecordedMoreThanTwelveMonthsAgoIsNotCounted() {
        InMemoryRatings provider = new InMemoryRatings();
        // Quatre notes récentes et une de plus de 12 mois : seulement quatre comptent, donc pas de valeur.
        for (int i = 0; i < 4; i++) {
            provider.add(DRIVER, Instant.parse("2026-09-01T08:00:00Z").plusSeconds(i), 5);
        }
        provider.add(DRIVER, Instant.parse("2025-11-26T09:59:59Z"), 5);

        assertThat(ratings(provider).averageAt(DRIVER, NOW)).isEmpty();

        // La même note, enregistrée à la limite exacte des 12 mois (inclus), compte : la valeur apparaît.
        provider.add(DRIVER, Instant.parse("2025-11-26T10:00:00Z"), 5);
        assertThat(ratings(provider).averageAt(DRIVER, NOW)).hasValue(new BigDecimal("5.0"));
    }

    @Test
    void anOldRatingLeavesTheAverageOnceItIsOlderThanTwelveMonths() {
        InMemoryRatings provider = new InMemoryRatings();
        Instant old = Instant.parse("2026-01-15T10:00:00Z");
        provider.add(DRIVER, old, 1);
        for (int i = 0; i < 4; i++) {
            provider.add(DRIVER, Instant.parse("2026-06-01T10:00:00Z").plusSeconds(i), 5);
        }
        DriverRatings ratings = ratings(provider);

        // 5 notes dans la fenêtre : (1 + 4 × 5) / 5 = 4,2.
        assertThat(ratings.averageAt(DRIVER, Instant.parse("2026-11-26T10:00:00Z"))).hasValue(new BigDecimal("4.2"));
        // 13 mois plus tard : la note de janvier 2026 est sortie de la fenêtre, il n'en reste que 4.
        assertThat(ratings.averageAt(DRIVER, Instant.parse("2027-02-15T10:00:00Z"))).isEmpty();
    }

    @Test
    void theWindowIsTheTwelveMonthsBeforeTheReadingInstantHalfOpen() {
        InMemoryRatings provider = new InMemoryRatings();

        ratings(provider).averageAt(DRIVER, NOW);

        assertThat(provider.windows).hasSize(1);
        assertThat(provider.windows.get(0)[0]).isEqualTo(Instant.parse("2025-11-26T10:00:00Z"));
        assertThat(provider.windows.get(0)[1]).isEqualTo(NOW);
    }

    @Test
    void aRatingRecordedAtTheReadingInstantIsNotYetCounted() {
        InMemoryRatings provider = new InMemoryRatings();
        for (int i = 0; i < 4; i++) {
            provider.add(DRIVER, NOW.minusSeconds(10 + i), 5);
        }
        provider.add(DRIVER, NOW, 5);

        assertThat(ratings(provider).averageAt(DRIVER, NOW)).isEmpty();
        assertThat(ratings(provider).averageAt(DRIVER, NOW.plusMillis(1))).hasValue(new BigDecimal("5.0"));
    }

    @Test
    void onlyTheRatingsOfThatDriverCount() {
        InMemoryRatings provider = new InMemoryRatings();
        for (int i = 0; i < 5; i++) {
            provider.add(OTHER_DRIVER, NOW.minusSeconds(60L + i), 1);
        }
        for (int i = 0; i < 5; i++) {
            provider.add(DRIVER, NOW.minusSeconds(60L + i), 5);
        }

        assertThat(ratings(provider).averageAt(DRIVER, NOW)).hasValue(new BigDecimal("5.0"));
        assertThat(ratings(provider).averageAt(OTHER_DRIVER, NOW)).hasValue(new BigDecimal("1.0"));
    }

    @Test
    void roundsHalfUpWithTheExamplesOfTheDecision() {
        // 20 notes de total 87 (4,35), puis de total 93 (4,65), 8 notes de total 38 (4,75), 5 notes de total 25.
        assertThat(average(20, 87)).isEqualTo(new BigDecimal("4.4"));
        assertThat(average(20, 93)).isEqualTo(new BigDecimal("4.7"));
        assertThat(average(8, 38)).isEqualTo(new BigDecimal("4.8"));
        assertThat(average(5, 25)).isEqualTo(new BigDecimal("5.0"));
    }

    private static BigDecimal average(int count, int sum) {
        InMemoryRatings provider = new InMemoryRatings();
        int remaining = sum;
        for (int i = 0; i < count; i++) {
            // Répartition de la somme en notes de 1 à 5 : chaque note prend le maximum possible.
            int left = count - i - 1;
            int score = Math.min(5, remaining - left);
            provider.add(DRIVER, NOW.minusSeconds(100L + i), score);
            remaining -= score;
        }
        assertThat(remaining).isZero();
        return ratings(provider).averageAt(DRIVER, NOW).orElseThrow();
    }
}
