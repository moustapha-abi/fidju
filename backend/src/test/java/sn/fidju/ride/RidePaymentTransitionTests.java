package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import sn.fidju.account.Role;
import sn.fidju.driver.OpenShift;
import sn.fidju.pricing.CurrentFare;
import sn.fidju.ride.RideViews.RideView;
import sn.fidju.shared.GeoPoint;

/**
 * Passage d'une course de {@code TERMINEE} à {@code PAYEE} sur un paiement réussi (L1-PAY-01, partie 1) sans base ni
 * contexte Spring : transition, prix final, vue de la course payée.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires, identifiants tirés au hasard.
 */
class RidePaymentTransitionTests {

    private static final Instant NOW = Instant.parse("2026-11-05T09:00:00Z");
    private static final UUID DRIVER = UUID.randomUUID();
    private static final UUID VEHICLE = UUID.randomUUID();
    private static final UUID SHIFT = UUID.randomUUID();

    @Test
    void aFinishedRideIsPaidWithTheAmountPaidAsFinalPriceAndItsCountersAdvance() {
        StoredRide finished = ride(RideStatus.TERMINEE);
        UUID payment = UUID.randomUUID();

        StoredRide paid = finished.paid(payment, 450L, NOW);

        assertThat(paid.status()).isEqualTo(RideStatus.PAYEE);
        assertThat(paid.version()).isEqualTo(finished.version() + 1);
        assertThat(paid.revision()).isEqualTo(finished.revision() + 1);
        assertThat(paid.paid()).isEqualTo(new StoredRide.Paid(payment, 450L, NOW));
        assertThat(paid.amountDueXof()).isEqualTo(finished.amountDueXof());
        assertThat(paid.driverId()).isEqualTo(DRIVER);
        assertThat(paid.shiftId()).isEqualTo(SHIFT);
        assertThat(paid.cancellation()).isNull();
    }

    @ParameterizedTest
    @EnumSource(value = RideStatus.class, names = "TERMINEE", mode = EnumSource.Mode.EXCLUDE)
    void onlyAFinishedRideIsPaid(RideStatus status) {
        StoredRide ride = ride(status);
        assertThatThrownBy(() -> ride.paid(UUID.randomUUID(), 500L, NOW)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aPaymentGoesThroughPaidNeverThroughMovedTo() {
        assertThatThrownBy(() -> ride(RideStatus.TERMINEE).movedTo(RideStatus.PAYEE))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void onlyAPaidRideCarriesAPayment() {
        StoredRide finished = ride(RideStatus.TERMINEE);
        StoredRide.Paid paid = new StoredRide.Paid(UUID.randomUUID(), 500L, NOW);
        assertThatThrownBy(() -> new StoredRide(
                        finished.id(), finished.origin(), RideStatus.TERMINEE, 2L, 2L, DRIVER, VEHICLE, SHIFT,
                        finished.pickup(), null, finished.fareId(), 500L, 0L, 500L, finished.paymentMethod(), null,
                        null, null, finished.createdAt(), null, null, finished.startedAt(), null, null, paid))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new StoredRide.Paid(UUID.randomUUID(), -1L, NOW))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void thePaidRideShowsItsFinalPricePaymentStatusAndPaymentTime() {
        StoredRide paid = ride(RideStatus.TERMINEE).paid(UUID.randomUUID(), 600L, NOW);

        RideView view = RideView.of(paid, null, new RideReader(DRIVER, Set.of(Role.DRIVER), VEHICLE));

        assertThat(view.status()).isEqualTo(RideStatus.PAYEE);
        assertThat(view.finalPriceXof()).isEqualTo(600L);
        assertThat(view.paymentStatus()).isEqualTo("SUCCEEDED");
        assertThat(view.paidAt()).isEqualTo(NOW);
        assertThat(view.amountDueXof()).isEqualTo(500L);
    }

    @Test
    void anUnpaidRideShowsNoPayment() {
        RideView view = RideView.of(
                ride(RideStatus.TERMINEE), null, new RideReader(DRIVER, Set.of(Role.DRIVER), VEHICLE));

        assertThat(view.finalPriceXof()).isNull();
        assertThat(view.paymentStatus()).isNull();
        assertThat(view.paidAt()).isNull();
    }

    @Test
    void aRefundAdvancesTheRevisionOnly() {
        StoredRide paid = ride(RideStatus.TERMINEE).paid(UUID.randomUUID(), 500L, NOW);

        StoredRide refunded = paid.refunded(500L);

        assertThat(refunded.paid().refundedAmountXof()).isEqualTo(500L);
        assertThat(refunded.revision()).isEqualTo(paid.revision() + 1);
        assertThat(refunded.version()).isEqualTo(paid.version());
        assertThat(refunded.status()).isEqualTo(RideStatus.PAYEE);
    }

    @Test
    void theRefundedTotalNeverExceedsThePriceAndNeedsAPayment() {
        StoredRide paid = ride(RideStatus.TERMINEE).paid(UUID.randomUUID(), 500L, NOW);

        assertThatThrownBy(() -> paid.refunded(501L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> paid.refunded(-1L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ride(RideStatus.TERMINEE).refunded(500L)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void onlyThePassengerViewCarriesTheRefundedTotal() {
        StoredRide refunded =
                ride(RideStatus.TERMINEE).paid(UUID.randomUUID(), 500L, NOW).refunded(500L);
        ObjectMapper mapper = RideRealtimeMessagesTests.mapper();
        RideReader passenger = RideReader.passengerOf(UUID.randomUUID());

        assertThat(mapper.valueToTree(RideView.of(refunded, null, passenger)).toString())
                .contains("\"refundedAmountXof\":500");
        assertThat(mapper.valueToTree(RideView.of(ride(RideStatus.TERMINEE), null, passenger)).toString())
                .contains("\"refundedAmountXof\":0");
        for (RideReader reader : List.of(
                RideReader.driverOf(DRIVER, VEHICLE),
                new RideReader(UUID.randomUUID(), Set.of(Role.OPERATOR)),
                new RideReader(UUID.randomUUID(), Set.of(Role.FLEET_MANAGER)),
                new RideReader(UUID.randomUUID(), Set.of(Role.SUPPORT)),
                RideReader.FLEET_RIDES_AUDIENCE)) {
            assertThat(mapper.valueToTree(RideView.of(refunded, null, reader)).toString())
                    .as(reader.roles().toString())
                    .doesNotContain("refundedAmountXof");
        }
    }

    /** Course hélée du chauffeur {@link #DRIVER}, recopiée au statut voulu, sans paiement ni annulation. */
    private static StoredRide ride(RideStatus status) {
        StoredRide hailed = StoredRide.hailed(
                UUID.randomUUID(),
                new OpenShift(SHIFT, DRIVER, VEHICLE, NOW, null),
                new GeoPoint(0.1, 0.2),
                null,
                new CurrentFare(UUID.randomUUID(), 500L),
                NOW);
        StoredRide.Cancellation cancellation = status == RideStatus.ANNULEE
                ? new StoredRide.Cancellation(DRIVER, Role.DRIVER, "Motif fictif", RideStatus.ACCEPTEE, NOW)
                : null;
        return new StoredRide(
                hailed.id(), hailed.origin(), status, 3L, 4L, DRIVER, VEHICLE, SHIFT, hailed.pickup(), null,
                hailed.fareId(), 500L, 0L, 500L, hailed.paymentMethod(), null, null, null, hailed.createdAt(), null,
                null, hailed.startedAt(), null, cancellation);
    }
}
