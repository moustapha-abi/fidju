package sn.fidju.fleet;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import sn.fidju.shared.BusinessZone;

/**
 * Réévaluation des échéances d'entretien (L1-FLT-02, partie 6a) : publie {@link MaintenanceDueChanged}
 * ({@code docs/conception/evenements-modules.md}, section 3.2), d'où le module {@code tracking} ouvre l'alerte
 * {@code MAINTENANCE_DUE} à l'entrée dans le préavis et la ferme ({@code RESOLVED}) à sa sortie.
 *
 * <p><b>Déclencheurs</b>, tous dans la transaction de l'écriture :
 *
 * <ul>
 *   <li>{@link #vehicleOdometerChanged} : kilométrage du véhicule recalculé après un relevé (prise ou fin de service,
 *       saisie du gestionnaire, entretien réalisé, correction ; {@link OdometerLedger}). Tous les plans actifs et non
 *       terminés du véhicule sont réévalués : une correction peut faire sortir une échéance du préavis ;
 *   <li>{@link #planChanged} : plan créé, modifié ou désactivé ({@link MaintenancePlanService}), entretien réalisé
 *       rattaché au plan ({@link MaintenanceRecordService}, pour un plan qui passe {@code COMPLETED}) ; échéance par
 *       date dans son préavis ou atteinte au changement de jour ({@link MaintenanceDueByDateReevaluation}, partie 6b,
 *       dans la transaction de la tâche quotidienne).
 * </ul>
 *
 * <p><b>Publication</b> : les plans à réévaluer sont rassemblés pendant la transaction, puis un événement par plan est
 * publié juste avant sa validation ({@link TransactionSynchronization#beforeCommit}), d'après l'état final de la
 * transaction : un plan touché plusieurs fois (entretien réalisé : relevé puis plan) ne donne qu'un événement, et son
 * état tient compte de toutes les écritures (échéance suivante recalculée, kilométrage du véhicule). Le registre de
 * publications de Spring Modulith inscrit la livraison dans cette même transaction ; une transaction annulée ne publie
 * rien. Un plan sans changement d'état est quand même publié : le module ne garde pas l'état précédent (il est calculé
 * à la lecture), et le consommateur est idempotent.
 *
 * <p>L'échéance par date qui entre dans son préavis sans aucune écriture (passage d'un jour) est publiée par la tâche
 * quotidienne {@link MaintenanceDueByDateReevaluation} (partie 6b), par {@link #planChanged}.
 *
 * <p>Journaux : identifiants du plan et du véhicule, état ; aucune valeur saisie.
 */
@Component
class MaintenanceDueReevaluation {

    private static final Logger log = LoggerFactory.getLogger(MaintenanceDueReevaluation.class);

    private final MaintenancePlanRepository plans;
    private final VehicleRepository vehicles;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final BusinessZone businessZone;

    MaintenanceDueReevaluation(
            MaintenancePlanRepository plans,
            VehicleRepository vehicles,
            ApplicationEventPublisher events,
            Clock clock,
            BusinessZone businessZone) {
        this.plans = plans;
        this.vehicles = vehicles;
        this.events = events;
        this.clock = clock;
        this.businessZone = businessZone;
    }

    /** Kilométrage du véhicule recalculé après l'écriture d'un relevé : ses plans actifs seront réévalués. */
    void vehicleOdometerChanged(UUID vehicleId) {
        pending().vehicles.add(vehicleId);
    }

    /** Plan créé, modifié, désactivé ou réalisé : il sera réévalué, quel que soit son état. */
    void planChanged(UUID planId) {
        pending().plans.add(planId);
    }

    /**
     * Plans et véhicules à réévaluer dans la transaction en cours ; la synchronisation est posée au premier appel. Elle
     * est retrouvée parmi les synchronisations de la transaction, que Spring suspend et reprend avec elle : une
     * transaction imbriquée ({@code REQUIRES_NEW}) a donc la sienne.
     */
    private Pending pending() {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException("Réévaluation des échéances hors transaction.");
        }
        for (TransactionSynchronization synchronization : TransactionSynchronizationManager.getSynchronizations()) {
            if (synchronization instanceof Pending pending && pending.owner == this) {
                return pending;
            }
        }
        Pending created = new Pending(this);
        TransactionSynchronizationManager.registerSynchronization(created);
        return created;
    }

    /** Un événement par plan à réévaluer, d'après l'état final de la transaction. */
    private void publish(Pending pending) {
        // Ordre stable d'une exécution à l'autre : identifiants triés.
        Set<UUID> planIds = new TreeSet<>(pending.plans);
        for (UUID vehicleId : pending.vehicles) {
            for (MaintenancePlanEntity plan : plans.findByVehicleIdAndActive(vehicleId, true)) {
                if (!plan.completed()) {
                    planIds.add(plan.getId());
                }
            }
        }
        if (planIds.isEmpty()) {
            return;
        }
        LocalDate today = businessZone.today(clock);
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        for (UUID planId : planIds) {
            Optional<MaintenancePlanEntity> plan = plans.findById(planId);
            if (plan.isEmpty()) {
                continue;
            }
            UUID vehicleId = plan.get().vehicleId();
            // La clé étrangère maintenance_plans_vehicle_fk garantit que le véhicule existe.
            long odometerKm = vehicles.findById(vehicleId).map(VehicleEntity::odometerKm).orElseThrow();
            MaintenanceDueStatus status = plan.get().toView(odometerKm, today).dueStatus();
            events.publishEvent(new MaintenanceDueChanged(planId, vehicleId, status, now));
            log.debug("Échéance du plan d'entretien {} du véhicule {} réévaluée : {}.", planId, vehicleId, status);
        }
    }

    /** Ce qui reste à réévaluer à la validation de la transaction, publié juste avant celle-ci. */
    private static final class Pending implements TransactionSynchronization {
        private final MaintenanceDueReevaluation owner;
        private final Set<UUID> vehicles = new LinkedHashSet<>();
        private final Set<UUID> plans = new LinkedHashSet<>();

        private Pending(MaintenanceDueReevaluation owner) {
            this.owner = owner;
        }

        @Override
        public void beforeCommit(boolean readOnly) {
            owner.publish(this);
        }
    }
}
