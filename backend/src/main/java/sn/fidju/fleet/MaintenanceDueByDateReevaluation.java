package sn.fidju.fleet;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.shared.BusinessZone;

/**
 * Échéance d'entretien <b>par date</b> atteinte par le seul passage du temps (L1-FLT-02, partie 6b) : une échéance par
 * date entre dans son préavis, ou est atteinte, au changement de jour du fuseau métier ({@code Africa/Dakar}, ADR 0015),
 * sans aucune écriture sur le plan ni sur le véhicule. Cette tâche publie alors {@link MaintenanceDueChanged} pour ces
 * plans, par le mécanisme de la partie 6a ({@link MaintenanceDueReevaluation#planChanged}) : le module {@code tracking}
 * ouvre l'alerte {@code MAINTENANCE_DUE} comme pour une échéance au kilométrage. Aucun second chemin de création
 * d'alerte.
 *
 * <p><b>Plans retenus</b> ({@link #selectDueByDate}) : actifs, non terminés, avec une échéance par date
 * ({@code dueDate}) qui, à la date du jour du fuseau métier, est dans son préavis ({@code noticeDays}) ou atteinte. Ce
 * sont exactement les plans dont l'état a pu changer du seul fait du temps : le temps ne fait qu'avancer, une échéance
 * par date encore hors de son préavis aujourd'hui l'était aussi tous les jours précédents. Un plan sans échéance par date
 * (un préavis en jours seul ne compte pas : sans {@code dueDate}, l'état par date reste {@code UPCOMING},
 * {@link MaintenanceDueRules}), désactivé ou terminé n'est pas retenu. Seuils et préavis sont ceux du plan, saisis par
 * le gestionnaire : aucune valeur métier ici.
 *
 * <p>Un plan retenu est publié chaque jour tant qu'il reste dû : l'écouteur est idempotent (même échéance du même cycle,
 * toujours due : rien ; {@code DUE_SOON} devenu {@code OVERDUE} : la même alerte reste ouverte). La tâche ne ferme
 * jamais une alerte par elle-même : le passage du temps ne fait pas sortir une échéance de l'état dû ; la fermeture
 * suit les écritures (entretien réalisé, plan modifié ou désactivé), comme en partie 6a.
 *
 * <p><b>Quand</b> : chaque jour à 00:05 dans le fuseau métier ({@value #CRON}, zone {@code fidju.business-zone}) ;
 * l'heure est un réglage technique, juste après le changement de jour, pas une valeur métier. Aussi au démarrage du cœur
 * ({@link ApplicationReadyEvent}), pour rattraper un changement de jour manqué pendant un arrêt : le choix des plans ne
 * dépend que de la date du jour, pas de la dernière exécution. Désactivable par
 * {@code fidju.fleet.maintenance-due-by-date.enabled} ({@code true} par défaut), fixé à {@code false} pour les tests,
 * qui appellent {@link #reevaluate()} avec une horloge simulée.
 *
 * <p><b>Idempotence et concurrence</b> : deux exécutions qui se chevauchent (deux instances du cœur, démarrage et
 * minuit) publient chacune leurs événements ; l'écouteur relit le plan sous le verrou consultatif du plan, et l'index
 * unique partiel {@code alerts_maintenance_due_unresolved_plan_uk} (V26) garantit une seule alerte non résolue par
 * plan. Pas de verrou de tâche : le dépôt n'en a pas de modèle, et le mécanisme existant suffit.
 *
 * <p><b>Transaction</b> : une seule, courte, en écriture (le registre de publications de Spring Modulith y inscrit les
 * livraisons) ; les plans sont publiés juste avant sa validation par {@link MaintenanceDueReevaluation}, d'après leur
 * état à ce moment. Le volume du pilote (trois tricycles) le permet.
 *
 * <p>Journal : nombre de plans réévalués et date du jour ; identifiants seulement au niveau {@code DEBUG} (par
 * {@link MaintenanceDueReevaluation}), jamais la nature de l'entretien.
 */
@Component
@EnableScheduling
class MaintenanceDueByDateReevaluation {

    /** Chaque jour à 00:05:00, dans le fuseau métier (zone de {@link #reevaluateOnSchedule}). */
    static final String CRON = "0 5 0 * * *";

    static final String ENABLED = "${fidju.fleet.maintenance-due-by-date.enabled:true}";

    private static final Logger log = LoggerFactory.getLogger(MaintenanceDueByDateReevaluation.class);

    private final MaintenancePlanRepository plans;
    private final MaintenanceDueReevaluation reevaluation;
    private final Clock clock;
    private final BusinessZone businessZone;
    private final TransactionTemplate transaction;
    private final boolean enabled;

    MaintenanceDueByDateReevaluation(
            MaintenancePlanRepository plans,
            MaintenanceDueReevaluation reevaluation,
            Clock clock,
            BusinessZone businessZone,
            PlatformTransactionManager transactionManager,
            @Value(ENABLED) boolean enabled) {
        this.plans = plans;
        this.reevaluation = reevaluation;
        this.clock = clock;
        this.businessZone = businessZone;
        this.transaction = new TransactionTemplate(transactionManager);
        this.enabled = enabled;
    }

    /** Juste après le changement de jour du fuseau métier. */
    @Scheduled(cron = CRON, zone = "${fidju.business-zone}")
    public void reevaluateOnSchedule() {
        if (enabled) {
            reevaluate();
        }
    }

    /**
     * Rattrapage au démarrage d'un changement de jour manqué. Un échec est journalisé sans empêcher le démarrage : la
     * passe suivante, à 00:05, reprend tous les plans dus.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void reevaluateOnStartup() {
        if (!enabled) {
            return;
        }
        try {
            reevaluate();
        } catch (RuntimeException e) {
            log.error("Démarrage : réévaluation des échéances d'entretien par date en échec ; reprise à la prochaine"
                    + " passe quotidienne.", e);
        }
    }

    /**
     * Une passe : publie {@link MaintenanceDueChanged} pour chaque plan dû par date à la date du jour du fuseau métier.
     *
     * @return nombre de plans réévalués
     */
    int reevaluate() {
        Integer count = transaction.execute(status -> {
            LocalDate today = businessZone.today(clock);
            List<UUID> due = selectDueByDate(plans.findActiveNotCompletedWithDueDate(), today);
            due.forEach(reevaluation::planChanged);
            log.info("Échéances d'entretien par date au {} : {} plan(s) réévalué(s).", today, due.size());
            return due.size();
        });
        return count == null ? 0 : count;
    }

    /**
     * Plans dont l'échéance par date est dans son préavis ou atteinte à {@code today}, plans désactivés, terminés ou
     * sans échéance par date exclus ; dans l'ordre des identifiants.
     *
     * @param today date du jour dans le fuseau métier
     */
    static List<UUID> selectDueByDate(List<MaintenancePlanEntity> candidates, LocalDate today) {
        Objects.requireNonNull(today, "today");
        return candidates.stream()
                .filter(plan -> plan.dueByDate(today))
                .map(MaintenancePlanEntity::getId)
                .sorted()
                .toList();
    }
}
