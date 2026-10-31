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

    /**
     * Appelée dans la transaction de l'appelant (enregistrement d'un entretien), véhicule déjà verrouillé. Le dernier
     * service du véhicule est lu verrouillé ({@code FOR UPDATE}), soit le verrou que prend la fermeture
     * ({@link ShiftService#close}) : une fermeture en cours est attendue et son kilométrage de fin relu une fois validé ;
     * une fermeture qui arrive ensuite attend la fin de l'entretien.
     *
     * <p>Ordre des verrous : véhicule, puis service. Aucun chemin ne prend un service puis un véhicule (la fermeture et
     * la course hélée ne verrouillent que le service ; l'ouverture verrouille le véhicule, puis insère le service) : pas
     * d'interblocage. Aucun service ne s'ouvre pendant l'entretien : l'ouverture attend le verrou du véhicule.
     */
    @Override
    public OptionalLong lastShiftOdometerKm(UUID vehicleId) {
        return shifts.findLatestOfVehicleForUpdate(vehicleId, PageRequest.of(0, 1)).stream()
                .findFirst()
                .map(shift -> OptionalLong.of(
                        shift.endOdometerKm() != null ? shift.endOdometerKm() : shift.startOdometerKm()))
                .orElse(OptionalLong.empty());
    }
}
