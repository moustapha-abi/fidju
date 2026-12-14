package sn.fidju.driver;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Course en cours du chauffeur d'un service ({@code Shift.currentRideId}, contrat 3.23.0, L1-RID-04) : course
 * {@code ACCEPTEE}, {@code SUR_PLACE} ou {@code EN_COURSE}, la même définition que
 * {@code VehicleLiveStatus.currentRideId}, lue par la SPI {@link DriverRideActivity} (module {@code ride}). Une course
 * {@code TERMINEE} en attente d'encaissement n'est jamais désignée, et un service fermé n'a jamais de course en cours.
 *
 * <p>Lu dans la transaction de l'appelant, à la réception de la demande.
 */
@Component
class ShiftCurrentRides {

    private final ObjectProvider<DriverRideActivity> rideActivities;

    ShiftCurrentRides(ObjectProvider<DriverRideActivity> rideActivities) {
        this.rideActivities = rideActivities;
    }

    /** Course en cours du chauffeur du service, {@code null} si le service est fermé ou sans course dans ces statuts. */
    UUID of(ShiftEntity shift) {
        return ofShifts(Set.of(shift)).get(shift.getId());
    }

    /**
     * Course en cours des chauffeurs des services ouverts de la liste, par identifiant de service ; un service fermé ou
     * sans course est absent de la table. Une seule lecture de la SPI pour toute la liste.
     */
    Map<UUID, UUID> ofShifts(Collection<ShiftEntity> shifts) {
        Set<UUID> drivers = shifts.stream()
                .filter(ShiftEntity::isOpen)
                .map(ShiftEntity::driverId)
                .collect(Collectors.toUnmodifiableSet());
        if (drivers.isEmpty()) {
            return Map.of();
        }
        Map<UUID, UUID> rideByDriver = new HashMap<>();
        rideActivities
                .orderedStream()
                .forEach(activity -> activity.activeRides(drivers).forEach(rideByDriver::putIfAbsent));
        Map<UUID, UUID> rideByShift = new HashMap<>();
        for (ShiftEntity shift : shifts) {
            UUID ride = shift.isOpen() ? rideByDriver.get(shift.driverId()) : null;
            if (ride != null) {
                rideByShift.put(shift.getId(), ride);
            }
        }
        return Map.copyOf(rideByShift);
    }
}
