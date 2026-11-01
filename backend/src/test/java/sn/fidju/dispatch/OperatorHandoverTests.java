package sn.fidju.dispatch;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import sn.fidju.driver.AvailableDriver;
import sn.fidju.driver.DriverAvailability;
import sn.fidju.ride.RideOrigin;
import sn.fidju.ride.RideStatus;
import sn.fidju.ride.RideStatusChanged;

/** Règle de la bascule en dispatch opérateur (L1-DSP-02), sans base : disponibilité et courses simulées. */
class OperatorHandoverTests {

    private static final Instant NOW = Instant.parse("2026-11-01T08:00:00Z");
    private static final UUID RIDE = UUID.fromString("0190d0a0-0000-7000-8000-0000000007a1");

    private final List<UUID> handedOver = new ArrayList<>();

    @Test
    void withoutAvailableDriverASearchingRideIsHandedOverToTheOperator() {
        OperatorHandover handover = handover(List.of());

        handover.on(changed(RideStatus.DEMANDEE, RideStatus.RECHERCHE));

        assertThat(handedOver).containsExactly(RIDE);
    }

    @Test
    void withAnAvailableDriverTheRideStaysSearching() {
        AvailableDriver driver = new AvailableDriver(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        OperatorHandover handover = handover(List.of(driver));

        handover.on(changed(RideStatus.DEMANDEE, RideStatus.RECHERCHE));

        assertThat(handedOver).isEmpty();
    }

    /** Seule l'entrée en RECHERCHE déclenche la décision ; les autres transitions sont ignorées. */
    @ParameterizedTest(name = "vers {0}")
    @EnumSource(value = RideStatus.class, names = "RECHERCHE", mode = EnumSource.Mode.EXCLUDE)
    void otherTransitionsAreIgnored(RideStatus to) {
        OperatorHandover handover = handover(List.of());

        handover.on(changed(RideStatus.RECHERCHE, to));

        assertThat(handedOver).isEmpty();
    }

    @Test
    void theRules() {
        assertThat(OperatorHandover.startsSearch(changed(RideStatus.DEMANDEE, RideStatus.RECHERCHE))).isTrue();
        assertThat(OperatorHandover.startsSearch(changed(RideStatus.RECHERCHE, RideStatus.DISPATCH_OPERATEUR)))
                .isFalse();
        assertThat(OperatorHandover.noDriverAvailable(List.of())).isTrue();
        assertThat(OperatorHandover.noDriverAvailable(
                        List.of(new AvailableDriver(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()))))
                .isFalse();
    }

    private OperatorHandover handover(List<AvailableDriver> available) {
        DriverAvailability availability = new DriverAvailability() {
            @Override
            public List<AvailableDriver> availableDrivers() {
                return available;
            }

            @Override
            public Optional<AvailableDriver> lockIfAvailable(UUID driverId) {
                throw new UnsupportedOperationException("Non utilisé par la bascule.");
            }
        };
        return new OperatorHandover(availability, rideId -> handedOver.add(rideId));
    }

    private static RideStatusChanged changed(RideStatus from, RideStatus to) {
        return new RideStatusChanged(RIDE, 2L, 2L, RideOrigin.OPERATEUR, from, to, null, null, null, null, null, NOW);
    }
}
