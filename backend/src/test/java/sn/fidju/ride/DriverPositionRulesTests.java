package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import sn.fidju.account.Role;
import sn.fidju.driver.OpenShift;
import sn.fidju.pricing.CurrentFare;
import sn.fidju.shared.GeoPoint;
import sn.fidju.tracking.VehiclePositionUpdate;

/**
 * Règles de {@code DRIVER_POSITION} ({@code docs/api/websocket.md}, section 3.5) : statuts qui publient, temps d'arrivée
 * de {@code ACCEPTEE} à {@code SUR_PLACE} seulement, position du véhicule et du service de la course, mesurée à partir
 * de l'acceptation. Sans base ni réseau. Données fictives.
 */
class DriverPositionRulesTests {

    private static final Instant ACCEPTED_AT = Instant.parse("2026-11-20T09:00:00Z");
    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-0000000007a1");
    private static final UUID SHIFT = UUID.fromString("0190d0a0-0000-7000-8000-0000000007b1");
    private static final UUID DRIVER = UUID.fromString("0190d0a0-0000-7000-8000-0000000007c1");

    @ParameterizedTest
    @EnumSource(RideStatus.class)
    void onlyTheStatusesFromAcceptanceToTheEndOfTheTripPublish(RideStatus status) {
        Set<RideStatus> publishing = EnumSet.of(RideStatus.ACCEPTEE, RideStatus.SUR_PLACE, RideStatus.EN_COURSE);

        assertThat(DriverPositionRules.publishes(status)).isEqualTo(publishing.contains(status));
    }

    @ParameterizedTest
    @EnumSource(RideStatus.class)
    void thePickupEtaIsOnlyForAcceptedAndOnTheSpot(RideStatus status) {
        Set<RideStatus> withEta = EnumSet.of(RideStatus.ACCEPTEE, RideStatus.SUR_PLACE);

        assertThat(DriverPositionRules.carriesPickupEta(status)).isEqualTo(withEta.contains(status));
    }

    @ParameterizedTest
    @EnumSource(value = RideStatus.class, names = {"ACCEPTEE", "SUR_PLACE", "EN_COURSE"})
    void aPositionOfTheVehicleAndShiftOfAnActiveRideIsPublished(RideStatus status) {
        assertThat(DriverPositionRules.concerns(ride(status, VEHICLE, SHIFT, ACCEPTED_AT), update(VEHICLE, SHIFT, 5)))
                .isTrue();
    }

    @ParameterizedTest
    @EnumSource(value = RideStatus.class, names = {"ACCEPTEE", "SUR_PLACE", "EN_COURSE"}, mode = EnumSource.Mode.EXCLUDE)
    void noPositionIsPublishedOutsideTheActiveStatuses(RideStatus status) {
        StoredRide ride = status == RideStatus.ANNULEE
                ? cancelled(VEHICLE, SHIFT, ACCEPTED_AT)
                : ride(status, VEHICLE, SHIFT, ACCEPTED_AT);

        assertThat(DriverPositionRules.concerns(ride, update(VEHICLE, SHIFT, 5))).isFalse();
    }

    @Test
    void aPositionOfAnotherVehicleOrAnotherShiftIsNotPublished() {
        StoredRide ride = ride(RideStatus.ACCEPTEE, VEHICLE, SHIFT, ACCEPTED_AT);

        assertThat(DriverPositionRules.concerns(ride, update(UUID.randomUUID(), SHIFT, 5))).isFalse();
        assertThat(DriverPositionRules.concerns(ride, update(VEHICLE, UUID.randomUUID(), 5))).isFalse();
    }

    /** Rien avant l'acceptation : un point mesuré avant l'attribution, renvoyé tard par la tablette, n'est pas publié. */
    @Test
    void aPointMeasuredBeforeTheAcceptanceIsNotPublished() {
        StoredRide ride = ride(RideStatus.ACCEPTEE, VEHICLE, SHIFT, ACCEPTED_AT);

        assertThat(DriverPositionRules.concerns(ride, update(VEHICLE, SHIFT, -1))).isFalse();
        assertThat(DriverPositionRules.concerns(ride, update(VEHICLE, SHIFT, 0))).isTrue();
    }

    @Test
    void aRideWithoutAcceptanceTimeIsNeverConcerned() {
        assertThat(DriverPositionRules.concerns(ride(RideStatus.ACCEPTEE, VEHICLE, SHIFT, null), update(VEHICLE, SHIFT, 5)))
                .isFalse();
    }

    @Test
    void aRideWithoutVehicleOrShiftIsNeverConcerned() {
        assertThat(DriverPositionRules.concerns(ride(RideStatus.ACCEPTEE, null, SHIFT, ACCEPTED_AT), update(VEHICLE, SHIFT, 5)))
                .isFalse();
        assertThat(DriverPositionRules.concerns(ride(RideStatus.ACCEPTEE, VEHICLE, null, ACCEPTED_AT), update(VEHICLE, SHIFT, 5)))
                .isFalse();
    }

    /** Course hélée : créée EN_COURSE sans acceptation, ses positions partent à partir du démarrage. */
    @Test
    void aHailedRideIsFollowedFromItsStart() {
        Instant startedAt = ACCEPTED_AT;
        StoredRide hailed = StoredRide.hailed(
                UUID.randomUUID(),
                new OpenShift(SHIFT, DRIVER, VEHICLE, startedAt.minusSeconds(3600), null),
                new GeoPoint(12.5600, -16.2700),
                null,
                new CurrentFare(UUID.randomUUID(), 500L),
                startedAt);

        assertThat(hailed.acceptedAt()).isNull();
        assertThat(DriverPositionRules.concerns(hailed, update(VEHICLE, SHIFT, 30))).isTrue();
        assertThat(DriverPositionRules.concerns(hailed, update(VEHICLE, SHIFT, -30))).isFalse();
    }

    // ---------------------------------------------------------------- outils (aussi lus par DriverPositionMessagesTests)

    static VehiclePositionUpdate update(UUID vehicle, UUID shift, long secondsAfterAcceptance) {
        return new VehiclePositionUpdate(
                vehicle, shift, ACCEPTED_AT.plusSeconds(secondsAfterAcceptance), new GeoPoint(12.5620, -16.2712), 95.0);
    }

    static StoredRide ride(RideStatus status, UUID vehicle, UUID shift, Instant acceptedAt) {
        return new StoredRide(
                UUID.randomUUID(),
                RideOrigin.APP,
                status,
                3L,
                3L,
                DRIVER,
                vehicle,
                shift,
                new Place(new GeoPoint(12.5600, -16.2700), null, null),
                null,
                UUID.randomUUID(),
                500L,
                0L,
                500L,
                PaymentMethod.CASH,
                null,
                null,
                null,
                ACCEPTED_AT.minusSeconds(60),
                acceptedAt,
                null,
                null,
                null,
                null,
                null,
                UUID.randomUUID());
    }

    static StoredRide cancelled(UUID vehicle, UUID shift, Instant acceptedAt) {
        StoredRide base = ride(RideStatus.ACCEPTEE, vehicle, shift, acceptedAt);
        return new StoredRide(
                base.id(), base.origin(), RideStatus.ANNULEE, 4L, 4L, base.driverId(), base.vehicleId(), base.shiftId(),
                base.pickup(), base.dropoff(), base.fareId(), base.announcedPriceXof(), base.discountXof(),
                base.amountDueXof(), base.paymentMethod(), base.customer(), base.priceEstimateId(), base.driverNote(),
                base.createdAt(), base.acceptedAt(), base.arrivedAt(), base.startedAt(), base.completedAt(),
                new StoredRide.Cancellation(DRIVER, Role.DRIVER, "motif fictif", RideStatus.ACCEPTEE, ACCEPTED_AT),
                null, base.passengerId());
    }
}
