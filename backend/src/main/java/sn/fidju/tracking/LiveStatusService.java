package sn.fidju.tracking;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.account.UserDirectory;
import sn.fidju.driver.DriverAvailability;
import sn.fidju.driver.VehicleDuty;
import sn.fidju.fleet.FleetErrorCode;
import sn.fidju.fleet.FleetException;
import sn.fidju.fleet.FleetPage;
import sn.fidju.fleet.FleetService;
import sn.fidju.fleet.Vehicle;
import sn.fidju.fleet.VehicleStatus;
import sn.fidju.tracking.PositionRepository.LatestPosition;
import sn.fidju.tracking.VehicleLiveStatus.DriverView;
import sn.fidju.tracking.VehicleLiveStatus.LiveAvailability;
import sn.fidju.tracking.VehicleLiveStatus.PositionView;
import sn.fidju.tracking.VehicleLiveStatus.VehicleView;

/**
 * Vue « Flotte en direct » (L1-TRK-01, partie 2a) : dernière position en service et état de chaque véhicule, pour
 * {@code listLatestVehiclePositions} et {@code getLatestVehiclePosition}. Assemble, dans une seule transaction en lecture
 * seule :
 *
 * <ul>
 *   <li>les véhicules, par l'API publique du module Flotte ({@link FleetService}) : tri par immatriculation, puis par
 *       identifiant, curseur et taille de page de la flotte ;
 *   <li>le service ouvert de chaque véhicule et la course active de son chauffeur, par l'API publique du module
 *       Chauffeurs ({@link DriverAvailability#dutyOfVehicles}, qui lit la course par la SPI que le module Courses
 *       implémente : {@code tracking} ne dépend pas de {@code ride}, qui dépend de lui) ;
 *   <li>le prénom et le nom du chauffeur, par l'annuaire des comptes ({@link UserDirectory}) ;
 *   <li>la dernière position <strong>en service</strong> de chaque véhicule ({@link PositionRepository}) : une position
 *       hors service n'en sort jamais (ADR 0011).
 * </ul>
 *
 * <p><strong>Véhicules listés</strong> : {@code ACTIVE} et {@code MAINTENANCE}. Un véhicule {@code RETIRED} est sorti de
 * la flotte (schéma {@code VehicleStatus}) et n'apparaît pas dans la liste ; {@code VehicleSummary} ne portant pas le
 * statut, le back-office ne pourrait pas le distinguer d'un véhicule hors service. Il reste lisible par
 * {@code getLatestVehiclePosition}, qui ne renvoie {@code 404} que pour un véhicule inconnu (question ouverte dans la
 * pull request).
 *
 * <p><strong>Tablette silencieuse</strong> : {@code silent} vaut toujours {@code false}. L'alerte « tablette
 * silencieuse » (L1-TRK-02) et son délai ({@code TrackingSettings.silentTabletThresholdSeconds}) ne sont pas réalisés ;
 * aucun délai n'est fixé ici.
 *
 * <p>Rien n'est journalisé : ni coordonnée, ni nom, ni numéro.
 */
@Service
@Transactional(readOnly = true)
class LiveStatusService {

    /** Statuts des véhicules de la liste : la flotte en exploitation, sans les véhicules retirés. */
    static final Set<VehicleStatus> LISTED_STATUSES = EnumSet.of(VehicleStatus.ACTIVE, VehicleStatus.MAINTENANCE);

    private final FleetService fleet;
    private final DriverAvailability duties;
    private final UserDirectory users;
    private final PositionRepository positions;

    LiveStatusService(
            FleetService fleet, DriverAvailability duties, UserDirectory users, PositionRepository positions) {
        this.fleet = fleet;
        this.duties = duties;
        this.users = users;
        this.positions = positions;
    }

    /** {@code listLatestVehiclePositions}. */
    VehicleLiveStatus.Page list(String cursor, Integer limit) {
        FleetPage<Vehicle> page;
        try {
            page = fleet.listVehiclesWithStatusIn(LISTED_STATUSES, cursor, limit);
        } catch (FleetException e) {
            if (e.code() == FleetErrorCode.VALIDATION_ERROR && e.field() != null) {
                throw LiveStatusException.invalid(e.field(), e.getMessage());
            }
            throw e;
        }
        return new VehicleLiveStatus.Page(statuses(page.items()), page.nextCursor());
    }

    /** {@code getLatestVehiclePosition} : véhicule inconnu, {@code 404 RESOURCE_NOT_FOUND}. */
    VehicleLiveStatus get(UUID vehicleId) {
        Vehicle vehicle;
        try {
            vehicle = fleet.getVehicle(vehicleId);
        } catch (FleetException e) {
            if (e.code() == FleetErrorCode.RESOURCE_NOT_FOUND) {
                throw LiveStatusException.vehicleNotFound();
            }
            throw e;
        }
        return statuses(List.of(vehicle)).get(0);
    }

    private List<VehicleLiveStatus> statuses(List<Vehicle> vehicles) {
        if (vehicles.isEmpty()) {
            return List.of();
        }
        List<UUID> ids = vehicles.stream().map(Vehicle::id).toList();
        Map<UUID, VehicleDuty> dutyByVehicle = duties.dutyOfVehicles(ids);
        Map<UUID, LatestPosition> positionByVehicle = positions.findLatestOnDuty(ids);
        Map<UUID, Optional<DriverView>> driverById = new HashMap<>();
        return vehicles.stream()
                .map(vehicle -> {
                    VehicleDuty duty = dutyByVehicle.get(vehicle.id());
                    DriverView driver = duty == null
                            ? null
                            : driverById.computeIfAbsent(duty.driverId(), this::driver).orElse(null);
                    return status(vehicle, duty, driver, positionByVehicle.get(vehicle.id()));
                })
                .toList();
    }

    /** Chauffeur lu dans l'annuaire des comptes ; vide s'il y est inconnu ({@code DriverSummary.firstName} requis). */
    private Optional<DriverView> driver(UUID driverId) {
        return users.findById(driverId).map(user -> new DriverView(user.id(), user.firstName(), user.lastName()));
    }

    /** État d'un véhicule ; règle de la disponibilité et de la position en service, sans accès à la base. */
    static VehicleLiveStatus status(Vehicle vehicle, VehicleDuty duty, DriverView driver, LatestPosition position) {
        LiveAvailability availability = duty == null
                ? LiveAvailability.OFF_DUTY
                : duty.onRide() ? LiveAvailability.ON_RIDE : LiveAvailability.AVAILABLE;
        PositionView lastPosition = position == null
                ? null
                : new PositionView(
                        position.recordedAt(),
                        position.point(),
                        position.source(),
                        position.speedMetersPerSecond(),
                        position.headingDegrees(),
                        position.accuracyMeters());
        return new VehicleLiveStatus(
                new VehicleView(vehicle.id(), vehicle.plateNumber(), vehicle.fleetNumber()),
                duty == null ? null : driver,
                duty == null ? null : duty.shiftId(),
                availability,
                duty == null ? null : duty.currentRideId(),
                lastPosition,
                position == null ? null : position.receivedAt(),
                // L1-TRK-02 (alerte « tablette silencieuse ») pas encore réalisée : aucune alerte ne peut être ouverte.
                false);
    }
}
