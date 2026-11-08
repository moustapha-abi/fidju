package sn.fidju.tracking;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.account.Role;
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
 * Lecture des alertes, {@code listAlerts} et {@code getAlert} (L1-TRK-02, partie 1), et accusé de réception,
 * {@code acknowledgeAlert} ({@link #acknowledge}). Les types d'alerte qu'un appelant voit ou accuse dépendent de ses
 * rôles ({@link AlertVisibility}).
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
 * <p>Les lectures ne journalisent rien. L'accusé de réception journalise l'alerte, son type, l'auteur (identifiant du
 * compte) et son rôle ; jamais le commentaire, ni un nom, ni une coordonnée.
 */
@Service
@Transactional(readOnly = true)
class AlertService {

    private static final Logger log = LoggerFactory.getLogger(AlertService.class);

    /** Taille de page par défaut et maximale ({@code Limit} du contrat). */
    static final int DEFAULT_LIMIT = 20;

    static final int MAX_LIMIT = 100;

    private final AlertRepository alerts;
    private final FleetService fleet;
    private final MaintenancePlanService plans;
    private final UserDirectory users;
    private final Clock clock;

    AlertService(
            AlertRepository alerts,
            FleetService fleet,
            MaintenancePlanService plans,
            UserDirectory users,
            Clock clock) {
        this.alerts = alerts;
        this.fleet = fleet;
        this.plans = plans;
        this.users = users;
        this.clock = clock;
    }

    /**
     * {@code acknowledgeAlert} : passe l'alerte {@code OPEN} à {@code ACKNOWLEDGED}, avec l'auteur (le {@code sub} de
     * l'appelant et le rôle qui l'y autorise, {@link AlertVisibility#acknowledgerRole}), l'heure du serveur en UTC
     * (tronquée à la milliseconde) et le commentaire facultatif.
     *
     * <ul>
     *   <li>Alerte inconnue, ou que l'appelant ne peut pas accuser selon son type : {@code 404 RESOURCE_NOT_FOUND}, comme
     *       {@code getAlert}.
     *   <li>Alerte déjà {@code ACKNOWLEDGED} : {@code 409 ALERT_ALREADY_ACKNOWLEDGED}.
     *   <li>Alerte {@code RESOLVED} : le contrat ne dit rien ; elle ne peut plus être accusée (le cycle de vie de V22 ne
     *       permet pas de revenir de {@code RESOLVED}), et le seul code du contrat pour ce refus est
     *       {@code 409 ALERT_ALREADY_ACKNOWLEDGED}, avec un {@code detail} propre. Question ouverte de la pull request.
     *   <li>Deux accusés simultanés : la mise à jour est conditionnelle au statut {@code OPEN}
     *       ({@link AlertRepository#acknowledge}) ; un seul réussit, l'autre reçoit {@code 409}.
     * </ul>
     *
     * <p>Escalade par SMS des alertes de sécurité (arrêtée par l'accusé de réception, selon le contrat) : aucune alerte
     * {@code SAFETY} n'est produite aujourd'hui ; l'arrêt de l'escalade viendra avec la story qui les produit.
     *
     * <p>Ne fait rien en cas de refus : aucune écriture n'a lieu avant le dernier contrôle, d'où {@code noRollbackFor},
     * pour que le refus, mémorisé avec une clé d'idempotence dans la même transaction, ne l'annule pas.
     *
     * @throws AlertException {@code 404 RESOURCE_NOT_FOUND} ou {@code 409 ALERT_ALREADY_ACKNOWLEDGED}
     */
    @Transactional(noRollbackFor = AlertException.class)
    Alert acknowledge(AlertReader reader, UUID alertId, AlertAcknowledgement acknowledgement) {
        StoredAlert alert = alerts.find(alertId).orElseThrow(AlertException::notFound);
        Role role = AlertVisibility.acknowledgerRole(alert.type(), reader.roles())
                .orElseThrow(AlertException::notFound);
        if (alert.status() != AlertStatus.OPEN) {
            throw AlertException.alreadyAcknowledged(alert.status());
        }
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        if (!alerts.acknowledge(alertId, now, reader.userId(), role.name(), acknowledgement.comment())) {
            // Accusée ou close entre la lecture et la mise à jour : statut relu pour le détail du refus.
            throw AlertException.alreadyAcknowledged(
                    alerts.find(alertId).map(StoredAlert::status).orElse(AlertStatus.ACKNOWLEDGED));
        }
        log.info("Alerte {} ({}) accusée par le compte {} ({}).", alertId, alert.type(), reader.userId(), role.name());
        StoredAlert acknowledged = alerts.find(alertId).orElseThrow(AlertException::notFound);
        return views(List.of(acknowledged)).get(0);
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
