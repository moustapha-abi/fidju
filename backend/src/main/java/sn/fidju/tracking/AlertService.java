package sn.fidju.tracking;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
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
 * Lecture des alertes : {@code listAlerts} et {@code getAlert} (L1-TRK-02, partie 1). Les types d'alerte qu'un appelant
 * voit dépendent de ses rôles ({@link AlertVisibility}). L'accusé de réception ({@code acknowledgeAlert}) viendra avec la
 * partie suivante.
 *
 * <p>Le véhicule ({@code VehicleSummary}) est lu par l'API publique du module Flotte ({@link FleetService}), le prénom et
 * le nom du chauffeur par l'annuaire des comptes ({@link UserDirectory}), au moment de la lecture. Un chauffeur inconnu
 * de l'annuaire donne {@code driver} nul ({@code DriverSummary.firstName} est requis).
 *
 * <p>La nature de l'entretien d'une alerte {@code MAINTENANCE_DUE} ({@code maintenancePlanLabel}, contrat 3.6.0) est le
 * libellé actuel du plan, lu par l'API publique du module Flotte ({@link MaintenancePlanService#planLabels}) en une
 * seule lecture groupée pour toute la page, et non une copie faite à l'ouverture ({@code
 * docs/conception/evenements-modules.md}, section 3.2). Un libellé modifié apparaît à la lecture suivante.
 *
 * <p>Rien n'est journalisé.
 */
@Service
@Transactional(readOnly = true)
class AlertService {

    /** Taille de page par défaut et maximale ({@code Limit} du contrat). */
    static final int DEFAULT_LIMIT = 20;

    static final int MAX_LIMIT = 100;

    private final AlertRepository alerts;
    private final FleetService fleet;
    private final MaintenancePlanService plans;
    private final UserDirectory users;

    AlertService(AlertRepository alerts, FleetService fleet, MaintenancePlanService plans, UserDirectory users) {
        this.alerts = alerts;
        this.fleet = fleet;
        this.plans = plans;
        this.users = users;
    }

    /**
     * {@code listAlerts} : tri par création décroissante, puis par identifiant. Les types que l'appelant ne voit pas sont
     * retirés du filtre, même demandés explicitement : la page ne les contient pas, sans erreur.
     */
    Alert.Page list(
            AlertReader reader,
            Set<AlertStatus> statuses,
            Set<AlertType> types,
            UUID vehicleId,
            String cursor,
            Integer limit) {
        int size = pageSize(limit);
        AlertCursor.Key after = AlertCursor.read(cursor);
        Set<AlertType> retained = EnumSet.noneOf(AlertType.class);
        retained.addAll(AlertVisibility.visibleTypes(reader.roles()));
        if (types != null && !types.isEmpty()) {
            retained.retainAll(types);
        }
        if (retained.isEmpty()) {
            return new Alert.Page(List.of(), null);
        }
        List<StoredAlert> found = alerts.page(
                new AlertRepository.Filter(retained, statuses == null ? Set.of() : statuses, vehicleId, after),
                size + 1);
        boolean more = found.size() > size;
        List<StoredAlert> items = more ? found.subList(0, size) : found;
        String next = null;
        if (more) {
            StoredAlert last = items.get(items.size() - 1);
            next = AlertCursor.of(last.createdAt(), last.id());
        }
        return new Alert.Page(views(items), next);
    }

    /** {@code getAlert} : alerte inconnue ou d'un type que l'appelant ne voit pas, {@code 404 RESOURCE_NOT_FOUND}. */
    Alert get(AlertReader reader, UUID alertId) {
        StoredAlert alert = alerts.find(alertId)
                .filter(found -> AlertVisibility.isVisible(found.type(), reader.roles()))
                .orElseThrow(AlertException::notFound);
        return views(List.of(alert)).get(0);
    }

    /** Taille de page : {@value #DEFAULT_LIMIT} par défaut, de 1 à {@value #MAX_LIMIT}. */
    static int pageSize(Integer limit) {
        if (limit == null) {
            return DEFAULT_LIMIT;
        }
        if (limit < 1 || limit > MAX_LIMIT) {
            throw AlertException.invalid("limit", "Le paramètre limit doit être compris entre 1 et " + MAX_LIMIT + ".");
        }
        return limit;
    }

    private List<Alert> views(List<StoredAlert> stored) {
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
