package sn.fidju.driver;

import java.util.UUID;
import org.springframework.stereotype.Component;
import sn.fidju.fleet.VehicleShiftGuard;

/**
 * Implémentation de la SPI {@link VehicleShiftGuard} du module Flotte : un véhicule est en service tant qu'il porte un
 * service ouvert. Le module Flotte s'en sert pour refuser par {@code 409 VEHICLE_IN_SHIFT} le passage à
 * {@code MAINTENANCE} ou {@code RETIRED} et le changement de tablette ({@code evenements-modules.md}, section 3.2).
 */
@Component
class OpenShiftVehicleGuard implements VehicleShiftGuard {

    private final ShiftService shifts;

    OpenShiftVehicleGuard(ShiftService shifts) {
        this.shifts = shifts;
    }

    @Override
    public boolean hasOpenShift(UUID vehicleId) {
        return shifts.hasOpenShift(vehicleId);
    }
}
