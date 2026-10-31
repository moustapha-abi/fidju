package sn.fidju.driver;

import java.util.OptionalLong;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import sn.fidju.fleet.VehicleShiftOdometer;

/**
 * Implémentation de la SPI {@link VehicleShiftOdometer} du module Flotte : dernier relevé de service du véhicule, selon
 * la même règle que l'ouverture d'un service ({@link ShiftRules#lastKnownOdometerKm}) : fin du dernier service, ou son
 * début s'il n'est pas fermé. Les relevés d'un véhicule ne décroissent pas (début jamais sous le dernier
 * kilométrage connu, fin jamais sous le début) : le dernier service porte donc le plus grand relevé.
 */
@Component
class ShiftVehicleOdometer implements VehicleShiftOdometer {

    private final ShiftRepository shifts;

    ShiftVehicleOdometer(ShiftRepository shifts) {
        this.shifts = shifts;
    }

    /** Appelée dans la transaction de l'appelant (enregistrement d'un entretien, véhicule verrouillé). */
    @Override
    public OptionalLong lastShiftOdometerKm(UUID vehicleId) {
        return shifts.findLatestOfVehicle(vehicleId, PageRequest.of(0, 1)).stream()
                .findFirst()
                .map(shift -> OptionalLong.of(
                        shift.endOdometerKm() != null ? shift.endOdometerKm() : shift.startOdometerKm()))
                .orElse(OptionalLong.empty());
    }
}
