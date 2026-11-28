package sn.fidju.tracking;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import sn.fidju.fleet.MaintenanceDueChanged;
import sn.fidju.fleet.MaintenanceDueStatus;
import sn.fidju.fleet.MaintenancePlan;
import sn.fidju.fleet.MaintenancePlanService;
import sn.fidju.shared.IdGenerator;
import sn.fidju.tracking.AlertRepository.MaintenanceDue;
import sn.fidju.tracking.AlertRepository.StoredAlert;

/**
 * Alerte « entretien dû » ({@link AlertType#MAINTENANCE_DUE}, L1-FLT-02, partie 6a) : ouverte quand l'échéance d'un plan
 * d'entretien entre dans son préavis ou est atteinte, fermée ({@link AlertStatus#RESOLVED}) quand elle n'y est plus.
 *
 * <p><b>Déclenchement</b> : écoute {@link MaintenanceDueChanged} du module Flotte en {@code @ApplicationModuleListener}
 * ({@code docs/conception/evenements-modules.md}, section 1, règle 5, et section 3.2) : après validation de la
 * transaction qui l'a publié, de façon asynchrone, dans une nouvelle transaction, avec livraison enregistrée au registre
 * de publications et rejouée en cas d'échec ({@code sn.fidju.shared.EventPublicationResubmission}).
 *
 * <p><b>Règle</b> : le plan est relu par l'API publique du module Flotte ({@link MaintenancePlanService#getPlan}), qui
 * calcule son état d'après le kilométrage du véhicule et la date du jour ; l'état porté par l'événement n'est pas
 * utilisé, car deux livraisons peuvent arriver dans le désordre. Alerte voulue si l'état est {@code DUE_SOON} ou
 * {@code OVERDUE} ({@link MaintenanceDueStatus#isDue()} ; contrat, {@code AlertType} : « échéance atteinte ou dans son
 * préavis », et {@code createMaintenancePlan} : sans préavis, à l'échéance). Une alerte vise une échéance d'un cycle
 * ({@code dueOdometerKm}, {@code dueDate} et {@code lastMaintenanceRecordId} recopiés du plan ; ce dernier, le cycle,
 * est {@code null} avant le premier entretien et n'est pas exposé par l'API) :
 *
 * <ul>
 *   <li>aucune alerte non résolue et échéance due : une alerte {@code OPEN} est créée, avec le véhicule, le plan et
 *       l'échéance ;
 *   <li>alerte non résolue (ouverte ou accusée) et échéance plus due (relevé corrigé à la baisse, plan modifié,
 *       désactivé ou terminé) : elle est fermée ;
 *   <li>alerte non résolue pour une autre échéance ou un autre cycle que ceux du plan (entretien réalisé sur un plan
 *       périodique, plan modifié, relevé de l'entretien corrigé) : elle est fermée (contrat, {@code recordMaintenance} :
 *       « l'alerte {@code MAINTENANCE_DUE} du plan passe {@code RESOLVED} »), et une nouvelle est ouverte si la nouvelle
 *       échéance est déjà due. Le cycle compte même à échéance identique : un plan à 5 000 km, préavis 500 km,
 *       périodicité 500 km, entretenu à 4 500 km, garde l'échéance 5 000 km ; l'alerte du cycle précédent, même
 *       accusée, est fermée et une nouvelle est ouverte ;
 *   <li>sinon (même échéance du même cycle, toujours due ; ou rien d'ouvert et rien de dû) : rien.
 * </ul>
 *
 * <p><b>Idempotence et concurrence</b> (règle 7) : la décision ne dépend que de l'état relu, pas de l'événement ; un
 * événement livré deux fois ne change rien la seconde fois. Les réévaluations d'un même plan passent l'une après l'autre
 * sous un verrou consultatif du plan ({@link AlertRepository#lockMaintenanceDue}), pris avant la relecture : en lecture
 * validée, la dernière livraison relit le dernier état validé. Une seule alerte non résolue par plan (index unique
 * partiel, insertion {@code ON CONFLICT DO NOTHING}). Le nom de la classe et de la méthode forment l'identifiant de
 * l'écouteur au registre : les renommer laisserait sans écouteur les livraisons en attente.
 *
 * <p><b>Temps réel</b> ({@link AlertMessages}, {@code websocket.md}, section 3.3) : {@code ALERT_UPDATED} pour l'alerte
 * fermée, puis {@code ALERT_RAISED} pour l'alerte ouverte, sur {@code /topic/alerts}, envoyés après la validation de la
 * transaction de l'écouteur ; rien si elle est annulée (la livraison est alors rejouée et refait la décision). Un
 * événement livré deux fois ne change rien la seconde fois et ne publie donc rien.
 *
 * <p>Journal : identifiants de l'alerte, du plan et du véhicule ; ni la nature de l'entretien ni une valeur saisie.
 */
@Component
class MaintenanceDueAlerts {

    private static final Logger log = LoggerFactory.getLogger(MaintenanceDueAlerts.class);

    private final MaintenancePlanService plans;
    private final AlertRepository alerts;
    private final IdGenerator ids;
    private final Clock clock;
    private final AlertMessages messages;

    MaintenanceDueAlerts(
            MaintenancePlanService plans,
            AlertRepository alerts,
            IdGenerator ids,
            Clock clock,
            AlertMessages messages) {
        this.plans = plans;
        this.alerts = alerts;
        this.ids = ids;
        this.clock = clock;
        this.messages = messages;
    }

    /** Ce qu'une réévaluation fait de l'alerte du plan. */
    enum Action {
        /** Rien à changer. */
        NONE,
        /** Ouvrir une alerte. */
        OPEN,
        /** Fermer l'alerte non résolue. */
        RESOLVE,
        /**
         * Fermer l'alerte non résolue, qui vise une autre échéance ou un autre cycle, et en ouvrir une pour l'échéance du
         * plan.
         */
        REPLACE
    }

    /**
     * Décision pour un plan relu.
     *
     * @param status état de l'échéance du plan relu
     * @param planDue échéance et cycle du plan relu
     * @param unresolved échéance et cycle de l'alerte non résolue du plan, {@code null} s'il n'y en a pas
     */
    static Action decide(MaintenanceDueStatus status, MaintenanceDue planDue, MaintenanceDue unresolved) {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(planDue, "planDue");
        if (unresolved == null) {
            return status.isDue() ? Action.OPEN : Action.NONE;
        }
        if (!status.isDue()) {
            return Action.RESOLVE;
        }
        return unresolved.equals(planDue) ? Action.NONE : Action.REPLACE;
    }

    @ApplicationModuleListener
    public void on(MaintenanceDueChanged event) {
        UUID planId = event.maintenancePlanId();
        // Verrou avant la relecture : une réévaluation en cours du même plan se termine d'abord.
        alerts.lockMaintenanceDue(planId);
        MaintenancePlan plan = plans.getPlan(planId);
        MaintenanceDue planDue =
                new MaintenanceDue(planId, plan.dueOdometerKm(), plan.dueDate(), plan.lastMaintenanceRecordId());
        Optional<StoredAlert> unresolved = alerts.findUnresolvedMaintenanceDue(planId);
        Action action = decide(
                plan.dueStatus(), planDue, unresolved.map(StoredAlert::maintenanceDue).orElse(null));
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        if (action == Action.RESOLVE || action == Action.REPLACE) {
            UUID alertId = unresolved.orElseThrow().id();
            if (alerts.resolve(alertId, now)) {
                log.info("Alerte {} « entretien dû » close : plan {} du véhicule {} ({}).", alertId, planId,
                        plan.vehicleId(), plan.dueStatus());
                messages.updated(alertId);
            }
        }
        if (action == Action.OPEN || action == Action.REPLACE) {
            UUID alertId = ids.newId();
            if (alerts.insertMaintenanceDue(
                    new AlertRepository.NewMaintenanceDueAlert(alertId, plan.vehicleId(), planDue, now))) {
                log.info("Alerte {} « entretien dû » ouverte : plan {} du véhicule {} ({}).", alertId, planId,
                        plan.vehicleId(), plan.dueStatus());
                messages.raised(alertId);
            }
        }
    }
}
