package sn.fidju.ride;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import sn.fidju.shared.PhoneNumber;

/**
 * Filtres de {@code listRides} ; chacun est facultatif. {@code from} inclus, {@code to} exclu, sur l'heure de création
 * (UTC). Le numéro du client n'est accepté qu'au back-office (contrôle de {@link RideService#list}).
 *
 * @param statuses statuts acceptés ; vide pour tous
 * @param customerPhone numéro du client ; {@link PhoneNumber#toString()} est masqué
 */
record RideFilter(
        Set<RideStatus> statuses,
        RideOrigin origin,
        UUID driverId,
        UUID vehicleId,
        UUID shiftId,
        PhoneNumber customerPhone,
        Instant from,
        Instant to) {

    RideFilter {
        statuses = statuses == null ? Set.of() : Set.copyOf(statuses);
    }

    /** Mêmes filtres, limités au véhicule {@code vehicle}. */
    RideFilter withVehicle(UUID vehicle) {
        return new RideFilter(statuses, origin, driverId, vehicle, shiftId, customerPhone, from, to);
    }

    static RideFilter none() {
        return new RideFilter(Set.of(), null, null, null, null, null, null, null);
    }
}
