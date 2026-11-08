package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import sn.fidju.driver.ShiftRideStatistics.ShiftRideCounts;

/**
 * Compteurs des courses d'un service pour son récapitulatif ({@link RideShiftStatistics#counts}, schéma
 * {@code ShiftSummary}), sans base ni contexte Spring.
 */
class RideShiftStatisticsTests {

    @Test
    void aShiftWithoutRideHasNoCounter() {
        assertThat(RideShiftStatistics.counts(List.of())).isEqualTo(ShiftRideCounts.NONE);
    }

    /** {@code rideCount} et {@code ridesByOrigin} : courses {@code TERMINEE} ou {@code PAYEE}, par origine. */
    @Test
    void completedAndPaidRidesAreCountedByOrigin() {
        ShiftRideCounts counts = RideShiftStatistics.counts(List.of(
                paid(RideOrigin.APP),
                paid(RideOrigin.OPERATEUR),
                unpaid(RideOrigin.OPERATEUR),
                paid(RideOrigin.HELEE),
                paid(RideOrigin.HELEE),
                unpaid(RideOrigin.HELEE)));

        assertThat(counts.appRideCount()).isEqualTo(1);
        assertThat(counts.operatorRideCount()).isEqualTo(2);
        assertThat(counts.hailedRideCount()).isEqualTo(3);
        assertThat(counts.completedRideCount()).isEqualTo(6);
        assertThat(counts.unpaidRideCount()).isEqualTo(2);
        assertThat(counts.cancelledRideCount()).isZero();
    }

    /** Une course annulée n'est ni réalisée ni non payée : elle n'entre que dans {@code cancelledRideCount}. */
    @Test
    void aCancelledRideIsOnlyCountedAsCancelled() {
        ShiftRideCounts counts = RideShiftStatistics.counts(List.of(
                new ShiftRideLine(RideOrigin.OPERATEUR, RideStatus.ANNULEE, null),
                new ShiftRideLine(RideOrigin.HELEE, RideStatus.ANNULEE, null)));

        assertThat(counts).isEqualTo(new ShiftRideCounts(0, 0, 0, 2, 0));
    }

    /** Une course en cours ou pas encore attribuée n'entre dans aucun compteur. */
    @ParameterizedTest
    @EnumSource(
            value = RideStatus.class,
            names = {"DEMANDEE", "RECHERCHE", "DISPATCH_OPERATEUR", "ACCEPTEE", "SUR_PLACE", "EN_COURSE"})
    void aRideNotYetCompletedIsNotCounted(RideStatus status) {
        assertThat(RideShiftStatistics.counts(List.of(new ShiftRideLine(RideOrigin.HELEE, status, null))))
                .isEqualTo(ShiftRideCounts.NONE);
    }

    /**
     * Course non payée : {@code TERMINEE} sans paiement réussi, quel que soit l'état de sa dernière tentative (en
     * attente, échouée, annulée, expirée) ; une course {@code PAYEE} ne l'est jamais, même passée à {@code PAYEE} sans
     * paiement (montant dû nul).
     */
    @Test
    void anUnpaidRideIsACompletedRideWithoutSucceededPayment() {
        ShiftRideCounts counts = RideShiftStatistics.counts(List.of(
                new ShiftRideLine(RideOrigin.APP, RideStatus.TERMINEE, null),
                new ShiftRideLine(RideOrigin.APP, RideStatus.TERMINEE, "PENDING"),
                new ShiftRideLine(RideOrigin.APP, RideStatus.TERMINEE, "FAILED"),
                new ShiftRideLine(RideOrigin.APP, RideStatus.TERMINEE, "CANCELLED"),
                new ShiftRideLine(RideOrigin.APP, RideStatus.TERMINEE, "EXPIRED"),
                new ShiftRideLine(RideOrigin.APP, RideStatus.PAYEE, null),
                new ShiftRideLine(RideOrigin.APP, RideStatus.PAYEE, "SUCCEEDED")));

        assertThat(counts.unpaidRideCount()).isEqualTo(5);
        assertThat(counts.appRideCount()).isEqualTo(7);
    }

    @Test
    void aLineNeedsItsOriginAndStatus() {
        assertThatThrownBy(() -> new ShiftRideLine(null, RideStatus.TERMINEE, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new ShiftRideLine(RideOrigin.APP, null, null))
                .isInstanceOf(NullPointerException.class);
    }

    private static ShiftRideLine paid(RideOrigin origin) {
        return new ShiftRideLine(origin, RideStatus.PAYEE, "SUCCEEDED");
    }

    private static ShiftRideLine unpaid(RideOrigin origin) {
        return new ShiftRideLine(origin, RideStatus.TERMINEE, null);
    }
}
