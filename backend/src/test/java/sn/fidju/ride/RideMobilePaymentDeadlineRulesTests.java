package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import sn.fidju.account.Role;
import sn.fidju.ride.RideViews.RideView;
import sn.fidju.shared.GeoPoint;

/**
 * Échéance du paiement mobile posée à la fin de course (L1-PAY-02, partie 4) sans base ni contexte Spring : règle de
 * calcul {@link RideRules#mobilePaymentDeadline}, transitions de {@link StoredRide} qui la portent, vue {@code Ride}.
 *
 * <p>Les délais ci-dessous sont des valeurs de test arbitraires : le produit n'en fixe aucune (ADR 0009 et 0061).
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires, identifiants tirés au hasard.
 */
class RideMobilePaymentDeadlineRulesTests {

    private static final Instant CREATED = Instant.parse("2026-11-26T08:00:00Z");
    private static final Instant STARTED = Instant.parse("2026-11-26T08:10:00Z");
    private static final Instant COMPLETED = Instant.parse("2026-11-26T08:25:00Z");
    private static final UUID DRIVER = UUID.randomUUID();
    private static final UUID VEHICLE = UUID.randomUUID();
    private static final UUID SHIFT = UUID.randomUUID();
    private static final Place DROPOFF = new Place(new GeoPoint(0.3, 0.4), "Lieu fictif", null);

    // ---------------------------------------------------------------- règle de calcul

    @ParameterizedTest
    @EnumSource(value = PaymentMethod.class, names = {"WAVE", "ORANGE_MONEY"})
    void aMobileRideWithATimeoutGetsTheCompletionTimePlusTheTimeout(PaymentMethod method) {
        StoredRide ride = ride(method, 500L);

        assertThat(RideRules.mobilePaymentDeadline(ride, OptionalInt.of(300), COMPLETED))
                .isEqualTo(Instant.parse("2026-11-26T08:30:00Z"));
        assertThat(RideRules.mobilePaymentDeadline(ride, OptionalInt.of(1), COMPLETED))
                .isEqualTo(COMPLETED.plusSeconds(1));
    }

    @Test
    void aLargeTimeoutDoesNotOverflow() {
        assertThat(RideRules.mobilePaymentDeadline(
                        ride(PaymentMethod.WAVE, 500L), OptionalInt.of(Integer.MAX_VALUE), COMPLETED))
                .isEqualTo(COMPLETED.plusSeconds(Integer.MAX_VALUE));
    }

    @ParameterizedTest
    @EnumSource(value = PaymentMethod.class, names = {"WAVE", "ORANGE_MONEY"})
    void aMobileRideWithoutATimeoutHasNoDeadline(PaymentMethod method) {
        assertThat(RideRules.mobilePaymentDeadline(ride(method, 500L), OptionalInt.empty(), COMPLETED)).isNull();
    }

    @Test
    void aCashRideNeverHasADeadline() {
        assertThat(RideRules.mobilePaymentDeadline(ride(PaymentMethod.CASH, 500L), OptionalInt.of(300), COMPLETED))
                .isNull();
        assertThat(RideRules.mobilePaymentDeadline(ride(PaymentMethod.CASH, 500L), OptionalInt.empty(), COMPLETED))
                .isNull();
    }

    @ParameterizedTest
    @EnumSource(value = PaymentMethod.class, names = {"WAVE", "ORANGE_MONEY"})
    void aRideWithNothingDueHasNoDeadline(PaymentMethod method) {
        assertThat(RideRules.mobilePaymentDeadline(ride(method, 0L), OptionalInt.of(300), COMPLETED)).isNull();
    }

    @Test
    void theMobileModesAreWaveAndOrangeMoneyOnly() {
        assertThat(RideRules.isMobilePayment(PaymentMethod.WAVE)).isTrue();
        assertThat(RideRules.isMobilePayment(PaymentMethod.ORANGE_MONEY)).isTrue();
        assertThat(RideRules.isMobilePayment(PaymentMethod.CASH)).isFalse();
    }

    @Test
    void aLaterChangeOfTheTimeoutNeverMovesTheDeadlineAlreadySet() {
        StoredRide ride = ride(PaymentMethod.WAVE, 500L);
        Instant deadline = RideRules.mobilePaymentDeadline(ride, OptionalInt.of(300), COMPLETED);
        StoredRide completed = ride.completed(DROPOFF, COMPLETED, deadline);

        // Le délai passe de 300 à 900 secondes après la fin de course : la règle ne s'applique qu'à la fin de course,
        // et aucune transition ultérieure ne la recalcule.
        OptionalInt changed = OptionalInt.of(900);
        assertThat(RideRules.mobilePaymentDeadline(ride, changed, COMPLETED)).isNotEqualTo(deadline);
        StoredRide paid = completed.paid(UUID.randomUUID(), 500L, COMPLETED.plusSeconds(120));

        assertThat(completed.mobilePaymentDeadlineAt()).isEqualTo(deadline);
        assertThat(completed.withoutErasedPlaces().mobilePaymentDeadlineAt()).isEqualTo(deadline);
        assertThat(paid.mobilePaymentDeadlineAt()).isEqualTo(deadline);
    }

    // ---------------------------------------------------------------- transitions et vue

    @Test
    void theCompletionWritesTheDeadlineAndKeepsTheOtherFields() {
        StoredRide ride = ride(PaymentMethod.WAVE, 500L);
        Instant deadline = COMPLETED.plusSeconds(300);

        StoredRide completed = ride.completed(null, COMPLETED, deadline);

        assertThat(completed.status()).isEqualTo(RideStatus.TERMINEE);
        assertThat(completed.mobilePaymentDeadlineAt()).isEqualTo(deadline);
        assertThat(completed.completedAt()).isEqualTo(COMPLETED);
        assertThat(completed.amountDueXof()).isEqualTo(500L);
        assertThat(completed.version()).isEqualTo(ride.version() + 1);
        assertThat(completed.revision()).isEqualTo(ride.revision() + 1);
    }

    @Test
    void theCompletionWithoutDeadlineLeavesItNull() {
        assertThat(ride(PaymentMethod.WAVE, 500L).completed(null, COMPLETED).mobilePaymentDeadlineAt()).isNull();
        assertThat(ride(PaymentMethod.WAVE, 500L).completed(null, COMPLETED, null).mobilePaymentDeadlineAt())
                .isNull();
    }

    @Test
    void theRideViewServesTheDeadlineToEveryReader() {
        Instant deadline = COMPLETED.plusSeconds(300);
        StoredRide completed = ride(PaymentMethod.WAVE, 500L).completed(null, COMPLETED, deadline);

        for (RideReader reader : new RideReader[] {
            new RideReader(DRIVER, Set.of(Role.DRIVER), VEHICLE), RideReader.FLEET_RIDES_AUDIENCE
        }) {
            assertThat(RideView.of(completed, null, reader).mobilePaymentDeadlineAt()).isEqualTo(deadline);
        }
    }

    @Test
    void theRideViewHasNoDeadlineWithoutOne() {
        StoredRide cash = ride(PaymentMethod.CASH, 500L).completed(null, COMPLETED);

        assertThat(RideView.of(cash, null, RideReader.FLEET_RIDES_AUDIENCE).mobilePaymentDeadlineAt()).isNull();
    }

    @Test
    void aDeadlineOnACashRideOrBeforeTheEndOfTheRideIsRefused() {
        Instant deadline = COMPLETED.plusSeconds(300);

        assertThatThrownBy(() -> ride(PaymentMethod.CASH, 500L).completed(null, COMPLETED, deadline))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new StoredRide(
                        UUID.randomUUID(), RideOrigin.OPERATEUR, RideStatus.EN_COURSE, 4L, 5L, DRIVER, VEHICLE, SHIFT,
                        new Place(new GeoPoint(0.1, 0.2), null, null), DROPOFF, UUID.randomUUID(), 500L, 0L, 500L,
                        PaymentMethod.WAVE, null, null, null, CREATED, null, null, STARTED, null, null, null, null,
                        deadline))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aDeadlineOnARideWithNothingDueIsRefused() {
        StoredRide due = ride(PaymentMethod.WAVE, 0L);

        assertThatThrownBy(() -> due.completed(null, COMPLETED, COMPLETED.plusSeconds(300)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ---------------------------------------------------------------- outils

    /** Course {@code EN_COURSE} attribuée au chauffeur {@link #DRIVER}, prix annoncé 500 et montant dû donné. */
    private static StoredRide ride(PaymentMethod method, long amountDueXof) {
        return new StoredRide(
                UUID.randomUUID(), RideOrigin.OPERATEUR, RideStatus.EN_COURSE, 4L, 5L, DRIVER, VEHICLE, SHIFT,
                new Place(new GeoPoint(0.1, 0.2), null, null), DROPOFF, UUID.randomUUID(), 500L, 500L - amountDueXof,
                amountDueXof, method, null, UUID.randomUUID(), null, CREATED, null, null, STARTED, null, null);
    }
}
