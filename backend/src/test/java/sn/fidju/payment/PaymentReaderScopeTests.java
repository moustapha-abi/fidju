package sn.fidju.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import sn.fidju.ride.RideQueries.RideParties;
import sn.fidju.ride.RideStatus;

/**
 * Périmètre de lecture des paiements d'une course ({@link PaymentReader#canSeePaymentsOf}) : le back-office voit tout ;
 * le chauffeur, les paiements des courses qui lui sont attribuées depuis la tablette du véhicule de la course ; le
 * passager, ceux de sa course. Tout autre appelant ne voit rien.
 */
class PaymentReaderScopeTests {

    private static final UUID VEHICLE = UUID.randomUUID();

    private final UUID driver = UUID.randomUUID();
    private final UUID passenger = UUID.randomUUID();

    private RideParties ride(UUID passengerId, UUID driverId) {
        return new RideParties(
                UUID.randomUUID(), RideStatus.TERMINEE, passengerId, driverId, VEHICLE, UUID.randomUUID());
    }

    private PaymentReader reader(UUID userId, String... roles) {
        return new PaymentReader(userId, Set.of(roles));
    }

    @ParameterizedTest(name = "{0} voit les paiements de toute course")
    @ValueSource(strings = {"ROLE_OPERATOR", "ROLE_FLEET_MANAGER", "ROLE_SUPPORT", "ROLE_ADMIN"})
    void theBackOfficeSeesEveryRide(String authority) {
        PaymentReader reader = reader(UUID.randomUUID(), authority);

        assertThat(reader.canSeePaymentsOf(ride(null, null), null)).isTrue();
        assertThat(reader.canSeePaymentsOf(ride(passenger, driver), null)).isTrue();
    }

    @Test
    void theAssignedDriverSeesItsRideFromTheTabletOfTheRideVehicle() {
        PaymentReader reader = reader(driver, "ROLE_DRIVER");

        assertThat(reader.canSeePaymentsOf(ride(null, driver), VEHICLE)).isTrue();
    }

    @Test
    void aDriverDoesNotSeeAnotherDriversRideNorFromAnotherVehicleNorWithoutTablet() {
        PaymentReader reader = reader(driver, "ROLE_DRIVER");

        assertThat(reader.canSeePaymentsOf(ride(null, UUID.randomUUID()), VEHICLE)).isFalse();
        assertThat(reader.canSeePaymentsOf(ride(null, null), VEHICLE)).isFalse();
        assertThat(reader.canSeePaymentsOf(ride(null, driver), UUID.randomUUID())).isFalse();
        assertThat(reader.canSeePaymentsOf(ride(null, driver), null)).isFalse();
    }

    @Test
    void thePassengerSeesOnlyItsOwnRide() {
        PaymentReader reader = reader(passenger, "ROLE_PASSENGER");

        assertThat(reader.canSeePaymentsOf(ride(passenger, driver), null)).isTrue();
        assertThat(reader.canSeePaymentsOf(ride(UUID.randomUUID(), driver), null)).isFalse();
        // Course sans compte passager (course hélée, saisie par l'opérateur) : jamais visible d'un passager.
        assertThat(reader.canSeePaymentsOf(ride(null, driver), null)).isFalse();
    }

    @Test
    void aPassengerIsNotGrantedTheDriversScopeNorTheOtherWayAround() {
        assertThat(reader(passenger, "ROLE_PASSENGER").canSeePaymentsOf(ride(null, passenger), VEHICLE))
                .isFalse();
        assertThat(reader(driver, "ROLE_DRIVER").canSeePaymentsOf(ride(driver, null), VEHICLE))
                .isFalse();
    }

    @Test
    void theTabletAccountSeesNothing() {
        PaymentReader reader = reader(UUID.randomUUID(), "ROLE_TABLET");

        assertThat(reader.canSeePaymentsOf(ride(null, null), VEHICLE)).isFalse();
    }
}
