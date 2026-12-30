package sn.fidju.tracking;

import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import sn.fidju.account.DirectoryUser;
import sn.fidju.account.UserDirectory;
import sn.fidju.fleet.FleetService;
import sn.fidju.fleet.MaintenancePlanService;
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
 * <p>Le nom d'affichage du passager d'une alerte {@code SAFETY} est son prénom, lu dans l'annuaire des comptes au
 * moment de la lecture, jamais recopié dans l'alerte ; sans compte passager, il est absent. Aucun numéro. La personne
 * qui déclenche l'alerte reçoit la vue {@link #raiserView}, sans le nom de famille du chauffeur.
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

    /** Âge maximal d'une action gardée sur le téléphone (ADR 0014, arbitrage 1). */
    static final Duration HELD_ACTIONS_MAX_AGE = Duration.ofHours(72);

    private final FleetService fleet;
    private final MaintenancePlanService plans;
    private final UserDirectory users;

    AlertViews(FleetService fleet, MaintenancePlanService plans, UserDirectory users) {
        this.fleet = fleet;
        this.plans = plans;
        this.users = users;
    }

    /** Vue d'une alerte lue en base, celle du back-office. */
    Alert view(StoredAlert stored) {
        return views(List.of(stored)).get(0);
    }

    /**
     * Vue de l'alerte {@code SAFETY} rendue à la personne qui l'a déclenchée (réponse de {@code triggerSafetyAlert}) :
     * la même que celle du back-office, sauf le nom de famille du chauffeur, « fourni au back-office uniquement »
     * (schéma {@code DriverSummary}). Un passager qui déclenche l'alerte ne reçoit donc que le prénom du chauffeur.
     */
    Alert raiserView(StoredAlert stored) {
        return build(List.of(stored), false).get(0);
    }

    /** Vues d'alertes lues en base, dans le même ordre ; libellés des plans lus en une seule fois. */
    List<Alert> views(List<StoredAlert> stored) {
        return build(stored, true);
    }

    private List<Alert> build(List<StoredAlert> stored, boolean backOffice) {
        Map<UUID, Optional<VehicleView>> vehicles = new HashMap<>();
        Map<UUID, Optional<DriverView>> drivers = new HashMap<>();
        Map<UUID, Optional<String>> passengerNames = new HashMap<>();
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
            if (!backOffice && driver != null) {
                driver = new DriverView(driver.id(), driver.firstName(), null);
            }
            String label = alert.maintenanceDue() == null ? null : labels.get(alert.maintenanceDue().planId());
            String passengerName = alert.safety() == null || alert.safety().passengerId() == null
                    ? null
                    : passengerNames.computeIfAbsent(alert.safety().passengerId(), this::passengerName).orElse(null);
            views.add(view(alert, vehicle, driver, label, passengerName));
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
        return view(alert, vehicle, driver, maintenancePlanLabel, null);
    }

    /**
     * Vue {@code Alert} d'une alerte lue en base, sans accès à la base.
     *
     * @param maintenancePlanLabel libellé actuel du plan, retenu seulement pour une alerte qui porte un plan
     *     ({@code MAINTENANCE_DUE}) ; ignoré sinon
     * @param passengerName nom d'affichage du passager (prénom), retenu seulement pour une alerte {@code SAFETY} ;
     *     {@code null} sans compte passager ou compte inconnu de l'annuaire
     */
    static Alert view(
            StoredAlert alert,
            VehicleView vehicle,
            DriverView driver,
            String maintenancePlanLabel,
            String passengerName) {
        var held = alert.heldDetail();
        // ADR 0093 : le téléphone d'une alerte de sécurité gardée reste au registre, il n'est jamais servi.
        boolean tabletServed = held != null && alert.type() != AlertType.HELD_SAFETY_ALERT;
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
                alert.safety() == null ? null : alert.safety().escalatedBySmsAt(),
                alert.maintenanceDue() == null ? null : alert.maintenanceDue().planId(),
                alert.maintenanceDue() == null ? null : maintenancePlanLabel,
                alert.maintenanceDue() == null ? null : alert.maintenanceDue().dueOdometerKm(),
                dueDate(alert),
                alert.safety() == null
                        ? null
                        : new Alert.ActorView(alert.safety().raisedById(), alert.safety().raisedByRole(), null),
                alert.safety() == null || alert.safety().passengerId() == null
                        ? null
                        : new Alert.PassengerView(alert.safety().passengerId(), passengerName),
                tabletServed ? held.tabletId() : null,
                held == null ? null : held.held().items(),
                held == null ? null : held.heldSince(),
                held == null || held.heldSince() == null ? null : held.heldSince().plus(HELD_ACTIONS_MAX_AGE),
                held == null || held.expired() == null ? null : held.expired().items(),
                held == null ? null : held.safetyOutcome(),
                held == null ? null : held.safetyAlertId(),
                alert.driverLicense() == null ? null : alert.driverLicense().driverDocumentId());
    }

    /** Échéance d'entretien ou date d'expiration du permis (schéma {@code Alert}, {@code dueDate}). */
    private static LocalDate dueDate(StoredAlert alert) {
        if (alert.driverLicense() != null) {
            return alert.driverLicense().expiresOn();
        }
        return alert.maintenanceDue() == null ? null : alert.maintenanceDue().dueDate();
    }

    private Optional<VehicleView> vehicle(UUID vehicleId) {
        return fleet.findVehicle(vehicleId)
                .map(vehicle -> new VehicleView(vehicle.id(), vehicle.plateNumber(), vehicle.fleetNumber()));
    }

    private Optional<DriverView> driver(UUID driverId) {
        return users.findById(driverId).map(user -> new DriverView(user.id(), user.firstName(), user.lastName()));
    }

    /**
     * Nom d'affichage du passager : son prénom seulement, sans nom de famille ni genre (#59, constat C25) ; vide si le
     * compte est inconnu de l'annuaire.
     */
    private Optional<String> passengerName(UUID passengerId) {
        return users.findById(passengerId).map(DirectoryUser::firstName);
    }
}
