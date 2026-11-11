package sn.fidju.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import sn.fidju.ride.RideQueries.UnpaidRidePosition;

/**
 * Règles de {@code listUnpaidRides} sans contexte Spring : délai d'attente dépassé ({@code UnpaidRide.overdue}),
 * filtre {@code overdue}, taille de page et curseur.
 */
class UnpaidRideRulesTests {

    private static final Instant NOW = Instant.parse("2026-11-05T12:00:00Z");

    // ---------------------------------------------------------------- overdue

    @Test
    void aReachedMobilePaymentDeadlineIsOverdue() {
        assertThat(PaymentRules.isOverdue(PaymentMethod.WAVE, NOW.minusSeconds(1), false, NOW)).isTrue();
        assertThat(PaymentRules.isOverdue(PaymentMethod.WAVE, NOW, false, NOW)).isTrue();
        assertThat(PaymentRules.isOverdue(PaymentMethod.WAVE, NOW.plusSeconds(1), false, NOW)).isFalse();
        // L'échéance compte aussi pour une course passée en espèces après coup.
        assertThat(PaymentRules.isOverdue(PaymentMethod.CASH, NOW.minusSeconds(1), false, NOW)).isTrue();
    }

    @Test
    void aCashRideIsOverdueOnceItsShiftIsClosed() {
        assertThat(PaymentRules.isOverdue(PaymentMethod.CASH, null, true, NOW)).isTrue();
        assertThat(PaymentRules.isOverdue(PaymentMethod.CASH, null, false, NOW)).isFalse();
    }

    /** Aucun délai inventé : sans échéance, une course mobile n'est pas en retard, même service fermé. */
    @Test
    void aMobileRideWithoutDeadlineIsNeverOverdue() {
        assertThat(PaymentRules.isOverdue(PaymentMethod.WAVE, null, true, NOW)).isFalse();
        assertThat(PaymentRules.isOverdue(PaymentMethod.ORANGE_MONEY, null, true, NOW)).isFalse();
        assertThat(PaymentRules.isOverdue(PaymentMethod.WAVE, null, false, NOW)).isFalse();
    }

    @Test
    void theOverdueFilterAcceptsOnlyTrueAndFalse() {
        assertThat(PaymentRules.overdueFilter(null)).isNull();
        assertThat(PaymentRules.overdueFilter("")).isNull();
        assertThat(PaymentRules.overdueFilter("true")).isTrue();
        assertThat(PaymentRules.overdueFilter("false")).isFalse();
    }

    @ParameterizedTest(name = "overdue={0} refusé")
    @ValueSource(strings = {"yes", "1", "on", "TRUE", "False", " true"})
    void otherBooleanSpellingsAreRefused(String value) {
        assertThatThrownBy(() -> PaymentRules.overdueFilter(value))
                .isInstanceOf(PaymentException.class)
                .extracting(e -> ((PaymentException) e).field())
                .isEqualTo("overdue");
    }

    // ---------------------------------------------------------------- taille de page

    @Test
    void thePageLimitDefaultsToTwentyAndStaysWithinOneAndAHundred() {
        assertThat(PaymentRules.pageLimit(null)).isEqualTo(20);
        assertThat(PaymentRules.pageLimit(1)).isEqualTo(1);
        assertThat(PaymentRules.pageLimit(100)).isEqualTo(100);
        assertThatThrownBy(() -> PaymentRules.pageLimit(0)).isInstanceOf(PaymentException.class);
        assertThatThrownBy(() -> PaymentRules.pageLimit(101)).isInstanceOf(PaymentException.class);
        assertThatThrownBy(() -> PaymentRules.pageLimit(-1)).isInstanceOf(PaymentException.class);
    }

    // ---------------------------------------------------------------- curseur

    @Test
    void theCursorRoundTripsItsPosition() {
        UnpaidRidePosition position =
                new UnpaidRidePosition(Instant.parse("2026-11-05T09:00:00.123Z"), UUID.randomUUID());

        String cursor = UnpaidRideCursor.of(position);

        assertThat(cursor).doesNotContain("=").hasSizeLessThanOrEqualTo(UnpaidRideCursor.MAX_LENGTH);
        assertThat(UnpaidRideCursor.read(cursor)).isEqualTo(position);
    }

    @Test
    void anAbsentOrEmptyCursorStartsAtTheBeginning() {
        assertThat(UnpaidRideCursor.read(null)).isNull();
        assertThat(UnpaidRideCursor.read("")).isNull();
    }

    @ParameterizedTest(name = "curseur refusé : {0}")
    @ValueSource(strings = {
        "!!!",
        "pas-un-curseur",
        // Curseur de listRides (r1).
        "r1:0190d0a0-0000-7000-8000-000000000001:2026-11-05T09:00:00Z",
        "n1:0190d0a0-0000-7000-8000-000000000001:hier",
        "n1:pas-un-uuid-du-tout-0000000000000000:2026-11-05T09:00:00Z",
        "n1:0190D0A0-0000-7000-8000-000000000001:2026-11-05T09:00:00Z",
        "n1:0190d0a0-0000-7000-8000-000000000001"
    })
    void anUnreadableCursorIsRefused(String raw) {
        String cursor = raw.startsWith("n1:") || raw.startsWith("r1:")
                ? Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8))
                : raw;

        assertThatThrownBy(() -> UnpaidRideCursor.read(cursor))
                .isInstanceOf(PaymentException.class)
                .extracting(e -> ((PaymentException) e).field())
                .isEqualTo("cursor");
    }

    @Test
    void aTooLongCursorIsRefused() {
        assertThatThrownBy(() -> UnpaidRideCursor.read("a".repeat(UnpaidRideCursor.MAX_LENGTH + 1)))
                .isInstanceOf(PaymentException.class);
    }
}
