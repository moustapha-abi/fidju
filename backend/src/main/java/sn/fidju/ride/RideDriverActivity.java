package sn.fidju.ride;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import sn.fidju.driver.DriverRideActivity;

/**
 * Implémentation de la SPI {@link DriverRideActivity} du module Chauffeurs : un chauffeur a une course active tant qu'il
 * a une course {@code ACCEPTEE}, {@code SUR_PLACE} ou {@code EN_COURSE} (même règle que {@code 409 RIDE_IN_PROGRESS} et
 * que l'index unique {@code rides_active_driver_uk}). Lu dans la transaction de l'appelant.
 */
@Component
class RideDriverActivity implements DriverRideActivity {

    private final RideRepository rides;

    RideDriverActivity(RideRepository rides) {
        this.rides = rides;
    }

    @Override
    public boolean hasActiveRide(UUID driverId) {
        return rides.hasActiveRide(driverId);
    }

    @Override
    public Map<UUID, UUID> activeRides(Collection<UUID> driverIds) {
        return driverIds.isEmpty() ? Map.of() : rides.activeRidesOfDrivers(driverIds);
    }
}
