package sn.fidju.tracking;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import sn.fidju.fleet.FleetService;
import sn.fidju.fleet.OdometerReadingService;
import sn.fidju.fleet.Vehicle;
import sn.fidju.shared.CallingTablet;

/**
 * Corps de {@code getTabletReportingConfig} (schéma {@code TabletReportingConfig}). Interne au module.
 *
 * <ul>
 *   <li>{@code reportingIntervals}, {@code operatingHours} et {@code maxBatchSize} : les paramètres de suivi saisis
 *       ({@link TrackingSettingsStore}), relus à chaque appel pour qu'une modification s'applique sans réinstallation.
 *       Tant que rien n'est saisi, les trois clés sont <strong>absentes</strong> (contrat 3.18.0) : aucune valeur par
 *       défaut n'est inventée.
 *   <li>{@code vehicleId} et {@code vehicle} : véhicule de la tablette appelante, lu par l'API publique du module
 *       Flotte ; {@code null} si la tablette n'est associée à aucun véhicule.
 *   <li>{@code lastOdometerKm} : rendu au seul rôle {@code DRIVER}, absent avec le rôle {@code TABLET}. C'est le
 *       kilométrage du dernier relevé {@code VALID} du véhicule ({@link OdometerReadingService#lastValidReadingKm},
 *       la valeur qu'{@code openShift} compare au relevé saisi, {@code ODOMETER_INVALID}) ; {@code null} sans véhicule
 *       ou sans aucun relevé valide (depuis le relevé initial écrit à la création du véhicule, tout véhicule en a un). Ni date, ni
 *       auteur, ni origine du relevé.
 * </ul>
 */
@Service
class TabletReportingConfigService {

    private final TrackingSettingsStore settings;
    private final FleetService fleet;
    private final OdometerReadingService odometerReadings;

    TabletReportingConfigService(
            TrackingSettingsStore settings, FleetService fleet, OdometerReadingService odometerReadings) {
        this.settings = settings;
        this.fleet = fleet;
        this.odometerReadings = odometerReadings;
    }

    /**
     * @param tablet tablette appelante, déduite du jeton
     * @param driver vrai pour le rôle {@code DRIVER} (rend {@code lastOdometerKm}), faux pour {@code TABLET}
     */
    Map<String, Object> read(CallingTablet tablet, boolean driver) {
        Map<String, Object> body = new LinkedHashMap<>();
        Optional<Vehicle> vehicle = Optional.ofNullable(tablet.vehicleId()).map(fleet::getVehicle);
        body.put("vehicleId", vehicle.map(Vehicle::id).orElse(null));
        body.put("vehicle", vehicle.map(TabletReportingConfigService::summary).orElse(null));
        if (driver) {
            body.put("lastOdometerKm", vehicle.flatMap(v -> odometerReadings.lastValidReadingKm(v.id())).orElse(null));
        }
        settings.find().ifPresent(current -> {
            body.put("reportingIntervals", current.reportingIntervals());
            body.put("operatingHours", current.operatingHours());
            body.put("maxBatchSize", current.maxBatchSize());
        });
        return body;
    }

    private static VehicleSummary summary(Vehicle vehicle) {
        return new VehicleSummary(vehicle.id(), vehicle.plateNumber(), vehicle.fleetNumber());
    }

    /** Schéma {@code VehicleSummary} : identifiant, immatriculation, numéro de parc ({@code null} s'il n'est pas fixé). */
    record VehicleSummary(UUID id, String plateNumber, String fleetNumber) {}
}
