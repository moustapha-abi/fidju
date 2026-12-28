package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static sn.fidju.ride.DriverPositionRulesTests.cancelled;
import static sn.fidju.ride.DriverPositionRulesTests.ride;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Règle de statut de l'abonnement à {@code /topic/rides/{rideId}/driver-position} ({@code docs/api/websocket.md},
 * sections 3.5 et 4), lue par le contrôle d'accès STOMP à travers la SPI {@code RideRealtimeAccess} : le passager de la
 * course, et lui seul, de {@code ACCEPTEE} à {@code EN_COURSE} ; le personnel : toute course existante. Données fictives.
 */
class RideRealtimeAccessPolicyTests {

    private static final Instant ACCEPTED_AT = Instant.parse("2026-11-20T09:00:00Z");
    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-0000000007a1");
    private static final UUID SHIFT = UUID.fromString("0190d0a0-0000-7000-8000-0000000007b1");

    private final RideRepository rides = mock(RideRepository.class);
    private final RideRealtimeAccessPolicy policy = new RideRealtimeAccessPolicy(rides);

    @ParameterizedTest
    @EnumSource(value = RideStatus.class, names = {"ACCEPTEE", "SUR_PLACE", "EN_COURSE"})
    void thePassengerOfTheRideFollowsTheDriverWhileTheRideIsActive(RideStatus status) {
        StoredRide ride = ride(status, VEHICLE, SHIFT, ACCEPTED_AT);
        when(rides.findById(ride.id())).thenReturn(Optional.of(ride));

        assertThat(policy.passengerMayFollowDriver(ride.passengerId(), ride.id())).isTrue();
    }

    @ParameterizedTest
    @EnumSource(value = RideStatus.class, names = {"ACCEPTEE", "SUR_PLACE", "EN_COURSE"}, mode = EnumSource.Mode.EXCLUDE)
    void thePassengerCannotFollowTheDriverBeforeAcceptanceNorAfterTheEnd(RideStatus status) {
        StoredRide ride = status == RideStatus.ANNULEE
                ? cancelled(VEHICLE, SHIFT, ACCEPTED_AT)
                : ride(status, VEHICLE, SHIFT, ACCEPTED_AT);
        when(rides.findById(ride.id())).thenReturn(Optional.of(ride));

        assertThat(policy.passengerMayFollowDriver(ride.passengerId(), ride.id())).isFalse();
    }

    /** Statut de la course (section 3.4 et 4 : « sa course ») : aucun statut n'est exigé, l'annulation et le paiement comptent. */
    @ParameterizedTest
    @EnumSource(value = RideStatus.class, names = "ANNULEE", mode = EnumSource.Mode.EXCLUDE)
    void thePassengerOfTheRideFollowsItsStatusWhateverTheStatus(RideStatus status) {
        StoredRide ride = ride(status, VEHICLE, SHIFT, ACCEPTED_AT);
        when(rides.findById(ride.id())).thenReturn(Optional.of(ride));

        assertThat(policy.passengerMayFollowStatus(ride.passengerId(), ride.id())).isTrue();
    }

    @Test
    void thePassengerOfACancelledRideStillFollowsItsStatus() {
        StoredRide ride = cancelled(VEHICLE, SHIFT, ACCEPTED_AT);
        when(rides.findById(ride.id())).thenReturn(Optional.of(ride));

        assertThat(policy.passengerMayFollowStatus(ride.passengerId(), ride.id())).isTrue();
    }

    @Test
    void anotherPassengerAnUnknownRideAndARideWithoutAccountCannotBeFollowedOnTheStatus() {
        StoredRide ride = ride(RideStatus.EN_COURSE, VEHICLE, SHIFT, ACCEPTED_AT);
        when(rides.findById(ride.id())).thenReturn(Optional.of(ride));
        UUID unknown = UUID.randomUUID();
        when(rides.findById(unknown)).thenReturn(Optional.empty());

        assertThat(policy.passengerMayFollowStatus(UUID.randomUUID(), ride.id())).isFalse();
        assertThat(policy.passengerMayFollowStatus(ride.passengerId(), unknown)).isFalse();
    }

    /** Chauffeur : la course qui lui est attribuée sur le véhicule de sa tablette, à tout statut (comme getRide). */
    @ParameterizedTest
    @EnumSource(value = RideStatus.class, names = "ANNULEE", mode = EnumSource.Mode.EXCLUDE)
    void theAssignedDriverFollowsTheStatusOfHisRideOnHisTabletWhateverTheStatus(RideStatus status) {
        StoredRide ride = ride(status, VEHICLE, SHIFT, ACCEPTED_AT);
        when(rides.findById(ride.id())).thenReturn(Optional.of(ride));

        assertThat(policy.driverMayFollowStatus(ride.driverId(), VEHICLE, ride.id())).isTrue();
    }

    @Test
    void theAssignedDriverOfACancelledRideStillFollowsItsStatus() {
        StoredRide ride = cancelled(VEHICLE, SHIFT, ACCEPTED_AT);
        when(rides.findById(ride.id())).thenReturn(Optional.of(ride));

        assertThat(policy.driverMayFollowStatus(ride.driverId(), VEHICLE, ride.id())).isTrue();
    }

    @Test
    void aDriverCannotFollowTheRideOfAnotherDriverOfAnotherVehicleOrWithoutTablet() {
        StoredRide ride = ride(RideStatus.ACCEPTEE, VEHICLE, SHIFT, ACCEPTED_AT);
        when(rides.findById(ride.id())).thenReturn(Optional.of(ride));

        assertThat(policy.driverMayFollowStatus(UUID.randomUUID(), VEHICLE, ride.id())).isFalse();
        assertThat(policy.driverMayFollowStatus(ride.driverId(), UUID.randomUUID(), ride.id())).isFalse();
        assertThat(policy.driverMayFollowStatus(ride.driverId(), null, ride.id())).isFalse();
        // Le passager de la course n'est pas pour autant son chauffeur.
        assertThat(policy.driverMayFollowStatus(ride.passengerId(), VEHICLE, ride.id())).isFalse();
    }

    @Test
    void aDriverCannotFollowAnUnassignedOrUnknownRide() {
        StoredRide base = ride(RideStatus.RECHERCHE, VEHICLE, SHIFT, ACCEPTED_AT);
        StoredRide unassigned = new StoredRide(
                base.id(), base.origin(), base.status(), base.version(), base.revision(), null, null, null,
                base.pickup(), base.dropoff(), base.fareId(), base.announcedPriceXof(), base.discountXof(),
                base.amountDueXof(), base.paymentMethod(), base.customer(), base.priceEstimateId(), base.driverNote(),
                base.createdAt(), null, null, null, null, null, null, base.passengerId());
        when(rides.findById(unassigned.id())).thenReturn(Optional.of(unassigned));
        UUID unknown = UUID.randomUUID();
        when(rides.findById(unknown)).thenReturn(Optional.empty());

        assertThat(policy.driverMayFollowStatus(base.driverId(), VEHICLE, unassigned.id())).isFalse();
        assertThat(policy.driverMayFollowStatus(base.driverId(), null, unassigned.id())).isFalse();
        assertThat(policy.driverMayFollowStatus(base.driverId(), VEHICLE, unknown)).isFalse();
    }

    @Test
    void anotherPassengerCannotFollowTheDriver() {
        StoredRide ride = ride(RideStatus.EN_COURSE, VEHICLE, SHIFT, ACCEPTED_AT);
        when(rides.findById(ride.id())).thenReturn(Optional.of(ride));

        assertThat(policy.passengerMayFollowDriver(UUID.randomUUID(), ride.id())).isFalse();
    }

    /** Course hélée ou saisie par l'opérateur : pas de compte passager, aucun compte n'y est admis. */
    @Test
    void aRideWithoutPassengerAccountAdmitsNoPassenger() {
        StoredRide base = ride(RideStatus.EN_COURSE, VEHICLE, SHIFT, ACCEPTED_AT);
        StoredRide hailed = new StoredRide(
                base.id(), RideOrigin.HELEE, base.status(), base.version(), base.revision(), base.driverId(),
                base.vehicleId(), base.shiftId(), base.pickup(), base.dropoff(), base.fareId(),
                base.announcedPriceXof(), base.discountXof(), base.amountDueXof(), base.paymentMethod(),
                base.customer(), base.priceEstimateId(), base.driverNote(), base.createdAt(), base.acceptedAt(),
                base.arrivedAt(), base.startedAt(), base.completedAt(), null, null);
        when(rides.findById(hailed.id())).thenReturn(Optional.of(hailed));

        assertThat(policy.passengerMayFollowDriver(UUID.randomUUID(), hailed.id())).isFalse();
    }

    @Test
    void anUnknownRideIsRefusedToEveryone() {
        UUID unknown = UUID.randomUUID();
        when(rides.findById(unknown)).thenReturn(Optional.empty());

        assertThat(policy.rideExists(unknown)).isFalse();
        assertThat(policy.passengerMayFollowDriver(UUID.randomUUID(), unknown)).isFalse();
    }

    /** Le personnel suit toute course existante, quel que soit son statut. */
    @ParameterizedTest
    @EnumSource(value = RideStatus.class, names = "ANNULEE", mode = EnumSource.Mode.EXCLUDE)
    void aRideExistsWhateverItsStatus(RideStatus status) {
        StoredRide ride = ride(status, VEHICLE, SHIFT, ACCEPTED_AT);
        when(rides.findById(ride.id())).thenReturn(Optional.of(ride));

        assertThat(policy.rideExists(ride.id())).isTrue();
    }
}
