package sn.fidju.fleet;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/**
 * Calcul de l'échéance d'un plan d'entretien : kilomètres restants ({@code remainingKm}) et état ({@code dueStatus}),
 * d'après le dernier kilométrage connu du véhicule ({@code Vehicle.odometerKm}) et la date du jour dans le fuseau métier
 * ({@code Africa/Dakar}, ADR 0015). Aucune valeur par défaut : seuils et préavis sont ceux saisis par le gestionnaire.
 *
 * <p>Règles, pour un plan actif :
 *
 * <ul>
 *   <li><b>par kilométrage</b> ({@code dueOdometerKm}) : restant = échéance − kilométrage du véhicule. Restant ≤ 0
 *       (échéance atteinte ou dépassée) : {@code OVERDUE} ; sinon, restant ≤ {@code noticeKm} : {@code DUE_SOON} ;
 *       sinon {@code UPCOMING} ;
 *   <li><b>par date</b> ({@code dueDate}) : jours restants = du jour (fuseau métier) à l'échéance, en jours calendaires.
 *       Jour de l'échéance ou après : {@code OVERDUE} ; sinon, jours restants ≤ {@code noticeDays} : {@code DUE_SOON} ;
 *       sinon {@code UPCOMING} ;
 *   <li><b>les deux</b> : la première échéance atteinte compte, donc l'état le plus avancé des deux ;
 *   <li><b>sans préavis</b> ({@code null}) ou préavis nul : l'état passe directement de {@code UPCOMING} à
 *       {@code OVERDUE} à l'échéance (le contrat crée l'alerte « à l'échéance » quand il n'y a pas de préavis).
 * </ul>
 *
 * <p>Plan désactivé : {@code INACTIVE}, quelles que soient les échéances. Plan non périodique dont l'entretien est
 * enregistré : {@code COMPLETED} ({@link #nextDue}).
 *
 * <p>Entretien réalisé ({@code recordMaintenance}) sur un plan périodique : voir {@link #nextDue}.
 */
final class MaintenanceDueRules {

    private MaintenanceDueRules() {}

    /**
     * Kilomètres restants avant l'échéance (négatif si elle est dépassée), ou {@code null} sans échéance par
     * kilométrage.
     */
    static Long remainingKm(Long dueOdometerKm, long vehicleOdometerKm) {
        return dueOdometerKm == null ? null : dueOdometerKm - vehicleOdometerKm;
    }

    /**
     * État de l'échéance.
     *
     * @param remainingKm résultat de {@link #remainingKm}, {@code null} sans échéance par kilométrage
     * @param today date du jour dans le fuseau métier
     */
    static MaintenanceDueStatus status(
            boolean active, Long remainingKm, Long noticeKm, LocalDate dueDate, Integer noticeDays, LocalDate today) {
        return status(active, false, remainingKm, noticeKm, dueDate, noticeDays, today);
    }

    /**
     * État de l'échéance, pour un plan qui peut être terminé. Un plan désactivé reste {@code INACTIVE}, même terminé :
     * la désactivation est le geste le plus récent possible du gestionnaire sur un plan terminé.
     *
     * @param completed vrai si le plan, non périodique, a été réalisé
     */
    static MaintenanceDueStatus status(
            boolean active,
            boolean completed,
            Long remainingKm,
            Long noticeKm,
            LocalDate dueDate,
            Integer noticeDays,
            LocalDate today) {
        if (!active) {
            return MaintenanceDueStatus.INACTIVE;
        }
        if (completed) {
            return MaintenanceDueStatus.COMPLETED;
        }
        return mostAdvanced(byKm(remainingKm, noticeKm), byDate(dueDate, noticeDays, today));
    }

    /**
     * Prochaine échéance d'un plan après un entretien réalisé, ou {@code null} si le plan n'est pas périodique (il passe
     * alors {@code COMPLETED}).
     *
     * <p>Le contrat dit seulement que « l'échéance suivante est recalculée » ; il ne dit pas à partir de quoi. Choix
     * retenu, à confirmer par le product owner : à partir de l'entretien réalisé (son kilométrage plus
     * {@code intervalKm}, son jour dans le fuseau métier plus {@code intervalDays}), comme on compte d'ordinaire
     * « tous les N kilomètres » depuis la dernière vidange. Une échéance sans périodicité correspondante a été
     * satisfaite par l'entretien : elle est retirée (sinon elle resterait dépassée pour toujours). Un plan périodique a
     * au moins une périodicité, donc garde au moins une échéance.
     *
     * @param odometerKm kilométrage de l'entretien réalisé
     * @param performedOn jour de l'entretien dans le fuseau métier ({@code Africa/Dakar})
     * @throws FleetException {@code VALIDATION_ERROR} si l'échéance calculée sort des valeurs représentables (kilométrage
     *     au-delà d'un entier 64 bits, date après l'an 9999)
     */
    static NextDue nextDue(Long intervalKm, Integer intervalDays, long odometerKm, LocalDate performedOn) {
        if (intervalKm == null && intervalDays == null) {
            return null;
        }
        Long dueOdometerKm = null;
        if (intervalKm != null) {
            try {
                dueOdometerKm = Math.addExact(odometerKm, intervalKm);
            } catch (ArithmeticException e) {
                throw FleetException.invalid("odometerKm", "Le kilométrage ne permet pas de calculer l'échéance suivante.");
            }
        }
        LocalDate dueDate = null;
        if (intervalDays != null) {
            dueDate = performedOn.plusDays(intervalDays);
            if (dueDate.isAfter(FleetRules.MAX_DUE_DATE)) {
                throw FleetException.invalid(
                        "performedAt", "La date de réalisation ne permet pas de calculer l'échéance suivante.");
            }
        }
        return new NextDue(dueOdometerKm, dueDate);
    }

    /** Échéance suivante d'un plan périodique ; au moins l'une des deux est renseignée. */
    record NextDue(Long dueOdometerKm, LocalDate dueDate) {}

    private static MaintenanceDueStatus byKm(Long remainingKm, Long noticeKm) {
        if (remainingKm == null) {
            return MaintenanceDueStatus.UPCOMING;
        }
        if (remainingKm <= 0) {
            return MaintenanceDueStatus.OVERDUE;
        }
        if (noticeKm != null && remainingKm <= noticeKm) {
            return MaintenanceDueStatus.DUE_SOON;
        }
        return MaintenanceDueStatus.UPCOMING;
    }

    private static MaintenanceDueStatus byDate(LocalDate dueDate, Integer noticeDays, LocalDate today) {
        if (dueDate == null) {
            return MaintenanceDueStatus.UPCOMING;
        }
        // Jours calendaires, sans conversion en instant (ADR 0015, points 9 et 10).
        long daysLeft = ChronoUnit.DAYS.between(today, dueDate);
        if (daysLeft <= 0) {
            return MaintenanceDueStatus.OVERDUE;
        }
        if (noticeDays != null && daysLeft <= noticeDays) {
            return MaintenanceDueStatus.DUE_SOON;
        }
        return MaintenanceDueStatus.UPCOMING;
    }

    private static MaintenanceDueStatus mostAdvanced(MaintenanceDueStatus a, MaintenanceDueStatus b) {
        return urgency(a) <= urgency(b) ? a : b;
    }

    /**
     * Rang d'urgence, du plus urgent au moins urgent : premier critère du tri de {@code listMaintenancePlans}.
     */
    static int urgency(MaintenanceDueStatus status) {
        return switch (status) {
            case OVERDUE -> 0;
            case DUE_SOON -> 1;
            case UPCOMING -> 2;
            case COMPLETED -> 3;
            case INACTIVE -> 4;
        };
    }
}
