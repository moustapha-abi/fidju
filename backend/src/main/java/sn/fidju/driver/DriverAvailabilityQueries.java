package sn.fidju.driver;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.fleet.FleetService;
import sn.fidju.fleet.Vehicle;
import sn.fidju.fleet.VehicleStatus;

/**
 * Implémentation de l'API publique {@link DriverAvailability}, sur le dépôt interne des services, le statut des
 * véhicules lu dans le module Flotte et la SPI {@link DriverRideActivity} (courses actives, module {@code ride}).
 */
@Component
class DriverAvailabilityQueries implements DriverAvailability {

    private final ShiftRepository shifts;
    private final FleetService fleet;
    private final ObjectProvider<DriverRideActivity> rideActivities;

    DriverAvailabilityQueries(
            ShiftRepository shifts, FleetService fleet, ObjectProvider<DriverRideActivity> rideActivities) {
        this.shifts = shifts;
        this.fleet = fleet;
        this.rideActivities = rideActivities;
    }

    /**
     * Règle de disponibilité d'un chauffeur en service : véhicule du service {@code ACTIVE} et aucune course active. Un
     * véhicule en entretien ou retiré sort de l'attribution (L1-FLT-02, dossier de conception, section 6).
     */
    static boolean isAvailable(VehicleStatus vehicleStatus, boolean hasActiveRide) {
        return vehicleStatus == VehicleStatus.ACTIVE && !hasActiveRide;
    }

    @Override
    @Transactional(readOnly = true)
    public List<AvailableDriver> availableDrivers() {
        List<ShiftEntity> open = shifts.findByStatus(ShiftStatus.OPEN);
        if (open.isEmpty()) {
            return List.of();
        }
        Set<UUID> activeVehicles = fleet.listVehicles(VehicleStatus.ACTIVE).stream()
                .map(Vehicle::id)
                .collect(Collectors.toUnmodifiableSet());
        return open.stream()
                .filter(shift -> isAvailable(
                        activeVehicles.contains(shift.vehicleId()) ? VehicleStatus.ACTIVE : null,
                        hasActiveRide(shift.driverId())))
                .map(DriverAvailabilityQueries::available)
                .toList();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<AvailableDriver> lockIfAvailable(UUID driverId) {
        Optional<ShiftEntity> open = shifts.findByDriverIdAndStatusForUpdate(driverId, ShiftStatus.OPEN);
        if (open.isEmpty()) {
            return Optional.empty();
        }
        ShiftEntity shift = open.get();
        // Le véhicule d'un service existe toujours (clé étrangère shifts_vehicle_fk ; la flotte ne supprime aucun
        // véhicule).
        VehicleStatus vehicleStatus = fleet.getVehicle(shift.vehicleId()).status();
        if (!isAvailable(vehicleStatus, hasActiveRide(driverId))) {
            return Optional.empty();
        }
        return Optional.of(available(shift));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, VehicleDuty> dutyOfVehicles(Collection<UUID> vehicleIds) {
        if (vehicleIds.isEmpty()) {
            return Map.of();
        }
        List<ShiftEntity> open = shifts.findByVehicleIdInAndStatus(Set.copyOf(vehicleIds), ShiftStatus.OPEN);
        if (open.isEmpty()) {
            return Map.of();
        }
        Set<UUID> drivers = open.stream().map(ShiftEntity::driverId).collect(Collectors.toUnmodifiableSet());
        Map<UUID, UUID> rideByDriver = new HashMap<>();
        rideActivities
                .orderedStream()
                .forEach(activity -> activity.activeRides(drivers).forEach(rideByDriver::putIfAbsent));
        Map<UUID, VehicleDuty> duties = new HashMap<>();
        for (ShiftEntity shift : open) {
            UUID ride = rideByDriver.get(shift.driverId());
            duties.put(shift.vehicleId(), new VehicleDuty(shift.vehicleId(), shift.getId(), shift.driverId(), ride));
        }
        return Map.copyOf(duties);
    }

    private boolean hasActiveRide(UUID driverId) {
        return rideActivities.orderedStream().anyMatch(activity -> activity.hasActiveRide(driverId));
    }

    private static AvailableDriver available(ShiftEntity shift) {
        return new AvailableDriver(shift.driverId(), shift.vehicleId(), shift.getId());
    }
}
