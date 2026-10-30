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
 * <p>Plan désactivé : {@code INACTIVE}, quelles que soient les échéances.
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
        if (!active) {
            return MaintenanceDueStatus.INACTIVE;
        }
        return mostAdvanced(byKm(remainingKm, noticeKm), byDate(dueDate, noticeDays, today));
    }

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
