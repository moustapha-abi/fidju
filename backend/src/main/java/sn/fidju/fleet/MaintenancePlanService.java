package sn.fidju.fleet;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.shared.BusinessZone;
import sn.fidju.shared.IdGenerator;

/**
 * Plans d'entretien des véhicules (L1-FLT-02, partie 1) : planifier un entretien par seuil de kilométrage ou par date,
 * le lire, le lister, le modifier ou le désactiver.
 *
 * <p>L'échéance ({@code remainingKm}, {@code dueStatus}) est calculée à chaque lecture par {@link MaintenanceDueRules},
 * d'après le dernier kilométrage connu du véhicule ({@code vehicles.odometer_km}) et la date du jour dans le fuseau
 * métier ({@link BusinessZone}) ; elle n'est pas stockée.
 *
 * <p>Un entretien réalisé ({@link MaintenanceRecordService}) renseigne {@code lastMaintenanceRecordId}, recalcule
 * l'échéance d'un plan périodique ou termine un plan ponctuel ({@code COMPLETED}). Une modification d'un plan terminé
 * ne le rouvre pas (aucune règle écrite à ce sujet).
 *
 * <p>Alerte {@code MAINTENANCE_DUE} : un plan créé ou modifié (désactivation comprise) est réévalué à la validation de
 * la transaction ({@link MaintenanceDueReevaluation}, événement {@link MaintenanceDueChanged}) ; le module
 * {@code tracking} ouvre ou ferme son alerte.
 *
 * <p>Journaux : chaque création et modification est journalisée avec les identifiants du plan et du véhicule, le
 * {@code sub} du compte ({@link FleetActor}) et, pour une modification, les noms des champs modifiés ; jamais une valeur
 * saisie, comme pour les véhicules et les tablettes.
 */
@Service
@Transactional
public class MaintenancePlanService {

    private static final Logger log = LoggerFactory.getLogger(MaintenancePlanService.class);

    /**
     * Ordre de {@code listMaintenancePlans} (« échéance la plus proche ») : état le plus urgent d'abord ({@code OVERDUE},
     * {@code DUE_SOON}, {@code UPCOMING}, puis {@code INACTIVE}) ; à état égal, le moins de kilomètres restants, puis la
     * date d'échéance la plus proche, un plan sans l'échéance correspondante venant après ; enfin l'identifiant.
     */
    static final Comparator<FleetCursor.PlanKey> ORDER = Comparator.comparingInt(FleetCursor.PlanKey::urgency)
            .thenComparing(FleetCursor.PlanKey::remainingKm, Comparator.nullsLast(Comparator.<Long>naturalOrder()))
            .thenComparing(FleetCursor.PlanKey::dueDate, Comparator.nullsLast(Comparator.<LocalDate>naturalOrder()))
            .thenComparing(FleetCursor.PlanKey::id);

    private final MaintenancePlanRepository plans;
    private final VehicleRepository vehicles;
    private final IdGenerator ids;
    private final Clock clock;
    private final BusinessZone businessZone;
    private final MaintenanceDueReevaluation maintenanceDue;

    MaintenancePlanService(
            MaintenancePlanRepository plans,
            VehicleRepository vehicles,
            IdGenerator ids,
            Clock clock,
            BusinessZone businessZone,
            MaintenanceDueReevaluation maintenanceDue) {
        this.plans = plans;
        this.vehicles = vehicles;
        this.ids = ids;
        this.clock = clock;
        this.businessZone = businessZone;
        this.maintenanceDue = maintenanceDue;
    }

    /**
     * Planifie un entretien, actif. Véhicule inconnu : {@code RESOURCE_NOT_FOUND} ; véhicule {@code RETIRED} :
     * {@code VEHICLE_NOT_AVAILABLE} ; sans aucune échéance ou champ hors bornes : {@code VALIDATION_ERROR}.
     */
    public MaintenancePlan createPlan(NewMaintenancePlan request) {
        MaintenancePlanEntity plan = MaintenancePlanEntity.create(ids.newId(), request, now());
        VehicleEntity vehicle =
                vehicles.findById(plan.vehicleId()).orElseThrow(() -> notFound("Véhicule inconnu."));
        if (vehicle.status() == VehicleStatus.RETIRED) {
            throw new FleetException(
                    FleetErrorCode.VEHICLE_NOT_AVAILABLE,
                    "Le véhicule est sorti de la flotte : aucun entretien à planifier.");
        }
        plans.saveAndFlush(plan);
        maintenanceDue.planChanged(plan.getId());
        log.info("Plan d'entretien {} créé pour le véhicule {} par le compte {}.", plan.getId(), plan.vehicleId(),
                FleetActor.current());
        return plan.toView(vehicle.odometerKm(), today());
    }

    @Transactional(readOnly = true)
    public MaintenancePlan getPlan(UUID planId) {
        MaintenancePlanEntity plan = plans.findById(planId).orElseThrow(MaintenancePlanService::planNotFound);
        return plan.toView(odometerOf(plan.vehicleId()), today());
    }

    /**
     * Nature de l'entretien ({@code label}) des plans demandés, lue en une seule requête, actifs, désactivés ou terminés
     * compris. Sert au module {@code tracking} pour rendre {@code Alert.maintenancePlanLabel} (contrat 3.6.0,
     * L1-FLT-02) : valeur actuelle du plan à chaque lecture, sans copie dans l'alerte. Un identifiant inconnu est absent
     * de la table rendue. Rien n'est journalisé (la nature est une valeur saisie).
     *
     * @param planIds identifiants des plans ; vide : table vide, sans requête
     * @return libellé de chaque plan connu, par identifiant
     */
    @Transactional(readOnly = true)
    public Map<UUID, String> planLabels(Collection<UUID> planIds) {
        if (planIds == null || planIds.isEmpty()) {
            return Map.of();
        }
        return plans.findAllById(Set.copyOf(planIds)).stream()
                .collect(Collectors.toUnmodifiableMap(MaintenancePlanEntity::getId, MaintenancePlanEntity::label));
    }

    /**
     * Page de plans d'entretien (opération {@code listMaintenancePlans}), dans l'ordre {@link #ORDER}.
     *
     * <p>L'état d'échéance dépend du kilométrage courant et de la date du jour : il est calculé ici, puis filtré et trié
     * en mémoire sur l'ensemble des plans qui passent les filtres {@code vehicleId} et {@code active}. Le volume du
     * pilote (trois tricycles) le permet ; le curseur porte la clé de tri du dernier plan rendu.
     *
     * @param vehicleId plans d'un seul véhicule, ou {@code null}
     * @param dueStatuses états retenus ; {@code null} ou vide : tous
     * @param active plans actifs ({@code true}), désactivés ({@code false}) ou tous ({@code null})
     * @param cursor {@code nextCursor} de la page précédente ; {@code null} ou vide pour la première page
     * @param limit taille de la page, de 1 à 100 ; {@code null} : 20
     * @throws FleetException {@code VALIDATION_ERROR} sur {@code cursor} ou {@code limit} invalide
     */
    @Transactional(readOnly = true)
    public FleetPage<MaintenancePlan> listPlans(
            UUID vehicleId, Set<MaintenanceDueStatus> dueStatuses, Boolean active, String cursor, Integer limit) {
        int size = FleetRules.pageLimit(limit);
        FleetCursor.PlanKey after = FleetCursor.readPlan(cursor);

        List<MaintenancePlanEntity> found;
        if (vehicleId == null) {
            found = active == null ? plans.findAll() : plans.findByActive(active);
        } else {
            found = active == null
                    ? plans.findByVehicleId(vehicleId)
                    : plans.findByVehicleIdAndActive(vehicleId, active);
        }
        Map<UUID, Long> odometers = vehicles.findAllById(
                        found.stream().map(MaintenancePlanEntity::vehicleId).distinct().toList())
                .stream()
                .collect(Collectors.toMap(VehicleEntity::getId, VehicleEntity::odometerKm));
        LocalDate today = today();

        List<MaintenancePlan> sorted = found.stream()
                .map(plan -> plan.toView(odometers.get(plan.vehicleId()), today))
                .filter(plan -> dueStatuses == null || dueStatuses.isEmpty() || dueStatuses.contains(plan.dueStatus()))
                .filter(plan -> after == null || ORDER.compare(keyOf(plan), after) > 0)
                .sorted(Comparator.comparing(MaintenancePlanService::keyOf, ORDER))
                .toList();
        if (sorted.size() <= size) {
            return new FleetPage<>(sorted, null);
        }
        List<MaintenancePlan> items = sorted.subList(0, size);
        return new FleetPage<>(items, FleetCursor.plan(keyOf(items.get(size - 1))));
    }

    /**
     * Modifie les champs présents ; {@code active: false} désactive le plan ({@code dueStatus} {@code INACTIVE}). Un plan
     * qui resterait sans aucune échéance : {@code VALIDATION_ERROR}. Le véhicule ne change pas.
     */
    public MaintenancePlan updatePlan(UUID planId, MaintenancePlanChanges changes) {
        MaintenancePlanEntity plan =
                plans.findByIdForUpdate(planId).orElseThrow(MaintenancePlanService::planNotFound);
        boolean wasActive = plan.active();
        List<String> changed = plan.apply(changes);
        plans.saveAndFlush(plan);
        if (!changed.isEmpty()) {
            maintenanceDue.planChanged(planId);
            // Noms des champs seulement, jamais leurs valeurs (C59).
            log.info("Plan d'entretien {} du véhicule {} modifié par le compte {} : {}.", planId, plan.vehicleId(),
                    FleetActor.current(), changed);
        }
        if (wasActive && !plan.active()) {
            log.info("Plan d'entretien {} du véhicule {} désactivé par le compte {}.", planId, plan.vehicleId(),
                    FleetActor.current());
        }
        return plan.toView(odometerOf(plan.vehicleId()), today());
    }

    // ---------------------------------------------------------------- outils

    static FleetCursor.PlanKey keyOf(MaintenancePlan plan) {
        return new FleetCursor.PlanKey(
                MaintenanceDueRules.urgency(plan.dueStatus()), plan.remainingKm(), plan.dueDate(), plan.id());
    }

    private long odometerOf(UUID vehicleId) {
        // La clé étrangère maintenance_plans_vehicle_fk garantit que le véhicule existe.
        return vehicles.findById(vehicleId).map(VehicleEntity::odometerKm).orElseThrow();
    }

    private LocalDate today() {
        return businessZone.today(clock);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }

    private static FleetException notFound(String detail) {
        return new FleetException(FleetErrorCode.RESOURCE_NOT_FOUND, detail);
    }

    private static FleetException planNotFound() {
        return notFound("Plan d'entretien inconnu.");
    }
}
