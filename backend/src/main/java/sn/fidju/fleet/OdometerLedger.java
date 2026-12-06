package sn.fidju.fleet;

import java.time.Instant;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

/**
 * Écriture des relevés de kilométrage d'un véhicule, commune aux relevés de service ({@link OdometerReadingService}),
 * aux saisies et corrections du gestionnaire et aux entretiens réalisés ({@link MaintenanceRecordService}).
 *
 * <p><b>Dernier relevé valide.</b> Le plus récent relevé {@code VALID} du véhicule, dans l'ordre de l'historique (heure
 * de relevé, puis identifiant). {@code vehicles.odometer_km} ({@code Vehicle.odometerKm}) en porte toujours la valeur,
 * recalculée après chaque écriture ({@link #refreshVehicleOdometer}). Le kilométrage saisi à la création d'un véhicule
 * en est le premier relevé ({@link FleetService#createVehicle}, source {@code MANUAL}). Le kilométrage d'un nouveau relevé ne peut pas lui être inférieur ({@code 422
 * ODOMETER_INVALID}), ni sa date précéder la création du véhicule ({@code 422
 * ODOMETER_RECORDED_BEFORE_VEHICLE_CREATION}).
 *
 * <p>Chaque appelant tient le verrou du véhicule ({@code SELECT ... FOR UPDATE}) jusqu'à la fin de sa transaction : les
 * relevés d'un même véhicule s'écrivent l'un après l'autre.
 */
@Component
class OdometerLedger {

    private final OdometerReadingRepository readings;
    private final VehicleRepository vehicles;
    private final MaintenanceDueReevaluation maintenanceDue;

    OdometerLedger(
            OdometerReadingRepository readings,
            VehicleRepository vehicles,
            MaintenanceDueReevaluation maintenanceDue) {
        this.readings = readings;
        this.vehicles = vehicles;
        this.maintenanceDue = maintenanceDue;
    }

    /** Kilométrage inférieur au dernier relevé valide du véhicule : {@code 422 ODOMETER_INVALID}. */
    static void requireNotBelowLastValid(VehicleEntity vehicle, long odometerKm) {
        if (isBelowLastValid(vehicle, odometerKm)) {
            throw new FleetException(
                    FleetErrorCode.ODOMETER_INVALID,
                    "Le kilométrage saisi est inférieur au dernier relevé valide du véhicule.");
        }
    }

    /**
     * Relevé ou entretien daté avant la création du véhicule (donc avant son relevé initial) : {@code 422
     * ODOMETER_RECORDED_BEFORE_VEHICLE_CREATION}. Une date égale à celle de la création est acceptée.
     */
    static void requireNotBeforeCreation(VehicleEntity vehicle, Instant date) {
        if (date.isBefore(vehicle.createdAt())) {
            throw new FleetException(
                    FleetErrorCode.ODOMETER_RECORDED_BEFORE_VEHICLE_CREATION,
                    "La date du relevé est antérieure à l'enregistrement du véhicule dans FIDJU.");
        }
    }

    static boolean isBelowLastValid(VehicleEntity vehicle, long odometerKm) {
        return odometerKm < vehicle.odometerKm();
    }

    /**
     * Enregistre un nouveau relevé valide du véhicule verrouillé, puis recalcule son kilométrage. Le contrôle
     * {@link #requireNotBelowLastValid} est fait par l'appelant, avant toute écriture.
     */
    OdometerReadingEntity append(VehicleEntity vehicle, OdometerReadingEntity reading) {
        if (!vehicle.getId().equals(reading.vehicleId()) || isBelowLastValid(vehicle, reading.odometerKm())) {
            throw new IllegalStateException("Relevé non contrôlé avant son enregistrement.");
        }
        readings.saveAndFlush(reading);
        refreshVehicleOdometer(vehicle);
        return reading;
    }

    /**
     * {@code Vehicle.odometerKm} prend la valeur du dernier relevé valide, puis les échéances d'entretien du véhicule
     * sont réévaluées ({@link MaintenanceDueReevaluation}).
     */
    void refreshVehicleOdometer(VehicleEntity vehicle) {
        UUID vehicleId = vehicle.getId();
        readings.findLatestValid(vehicleId, PageRequest.of(0, 1)).stream()
                .findFirst()
                .ifPresent(last -> vehicle.odometerReadingsChanged(last.odometerKm()));
        vehicles.saveAndFlush(vehicle);
        maintenanceDue.vehicleOdometerChanged(vehicleId);
    }
}
