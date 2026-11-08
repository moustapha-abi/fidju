package sn.fidju.tracking;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import sn.fidju.account.UserDirectory;
import sn.fidju.fleet.FleetErrorCode;
import sn.fidju.fleet.FleetException;
import sn.fidju.fleet.FleetService;
import sn.fidju.fleet.MaintenancePlanService;
import sn.fidju.fleet.Vehicle;
import sn.fidju.tracking.AlertRepository.StoredAlert;
import sn.fidju.tracking.VehicleLiveStatus.DriverView;
import sn.fidju.tracking.VehicleLiveStatus.VehicleView;

/**
 * Vue {@code Alert} du contrat construite à partir des alertes lues en base : la <strong>seule</strong> projection des
 * alertes, servie par {@code listAlerts}, {@code getAlert} et {@code acknowledgeAlert} ({@link AlertService}) et
 * publiée sur {@code /topic/alerts} ({@link AlertMessages}). Une route et un message de la même alerte, au même
 * instant, portent donc exactement les mêmes champs.
 *
 * <p>Le véhicule ({@code VehicleSummary}) est lu par l'API publique du module Flotte ({@link FleetService}), le prénom et
 * le nom du chauffeur par l'annuaire des comptes ({@link UserDirectory}), au moment de la lecture. Un chauffeur inconnu
 * de l'annuaire donne {@code driver} nul ({@code DriverSummary.firstName} est requis).
 *
 * <p>La nature de l'entretien d'une alerte {@code MAINTENANCE_DUE} ({@code maintenancePlanLabel}, contrat 3.6.0) est le
 * libellé actuel du plan, lu par l'API publique du module Flotte ({@link MaintenancePlanService#planLabels}) en une
 * seule lecture groupée pour toute la page, et non une copie faite à l'ouverture ({@code
 * docs/conception/evenements-modules.md}, section 3.2).
 *
 * <p>Rien n'est journalisé ici.
 */
@Component
class AlertViews {

    private final FleetService fleet;
    private final MaintenancePlanService plans;
    private final UserDirectory users;

    AlertViews(FleetService fleet, MaintenancePlanService plans, UserDirectory users) {
        this.fleet = fleet;
        this.plans = plans;
        this.users = users;
    }

    /** Vue d'une alerte lue en base. */
    Alert view(StoredAlert stored) {
        return views(List.of(stored)).get(0);
    }

    /** Vues d'alertes lues en base, dans le même ordre ; libellés des plans lus en une seule fois. */
    List<Alert> views(List<StoredAlert> stored) {
        Map<UUID, Optional<VehicleView>> vehicles = new HashMap<>();
        Map<UUID, Optional<DriverView>> drivers = new HashMap<>();
        // Libellés des plans de la page en une seule lecture (pas une lecture par alerte).
        List<UUID> planIds = stored.stream()
                .map(StoredAlert::maintenanceDue)
                .filter(Objects::nonNull)
                .map(AlertRepository.MaintenanceDue::planId)
                .distinct()
                .toList();
        Map<UUID, String> labels = planIds.isEmpty() ? Map.of() : plans.planLabels(planIds);
        List<Alert> views = new ArrayList<>(stored.size());
        for (StoredAlert alert : stored) {
            VehicleView vehicle = alert.vehicleId() == null
                    ? null
                    : vehicles.computeIfAbsent(alert.vehicleId(), this::vehicle).orElse(null);
            DriverView driver = alert.driverId() == null
                    ? null
                    : drivers.computeIfAbsent(alert.driverId(), this::driver).orElse(null);
            String label = alert.maintenanceDue() == null ? null : labels.get(alert.maintenanceDue().planId());
            views.add(view(alert, vehicle, driver, label));
        }
        return views;
    }

    /**
     * Vue {@code Alert} d'une alerte lue en base, sans accès à la base.
     *
     * @param maintenancePlanLabel libellé actuel du plan, retenu seulement pour une alerte qui porte un plan
     *     ({@code MAINTENANCE_DUE}) ; ignoré sinon
     */
    static Alert view(StoredAlert alert, VehicleView vehicle, DriverView driver, String maintenancePlanLabel) {
        return new Alert(
                alert.id(),
                alert.type(),
                alert.status(),
                vehicle,
                driver,
                alert.rideId(),
                alert.shiftId(),
                alert.position(),
                alert.positionRecordedAt(),
                alert.createdAt(),
                alert.acknowledgedAt(),
                alert.acknowledgedById() == null
                        ? null
                        : new Alert.ActorView(alert.acknowledgedById(), alert.acknowledgedByRole(), null),
                alert.acknowledgementComment(),
                alert.resolvedAt(),
                alert.maintenanceDue() == null ? null : alert.maintenanceDue().planId(),
                alert.maintenanceDue() == null ? null : maintenancePlanLabel,
                alert.maintenanceDue() == null ? null : alert.maintenanceDue().dueOdometerKm(),
                alert.maintenanceDue() == null ? null : alert.maintenanceDue().dueDate());
    }

    private Optional<VehicleView> vehicle(UUID vehicleId) {
        try {
            Vehicle vehicle = fleet.getVehicle(vehicleId);
            return Optional.of(new VehicleView(vehicle.id(), vehicle.plateNumber(), vehicle.fleetNumber()));
        } catch (FleetException e) {
            if (e.code() == FleetErrorCode.RESOURCE_NOT_FOUND) {
                return Optional.empty();
            }
            throw e;
        }
    }

    private Optional<DriverView> driver(UUID driverId) {
        return users.findById(driverId).map(user -> new DriverView(user.id(), user.firstName(), user.lastName()));
    }
}
