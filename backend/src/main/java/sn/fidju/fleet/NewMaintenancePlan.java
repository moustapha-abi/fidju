package sn.fidju.fleet;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Planification d'un entretien (schéma {@code MaintenancePlanCreate} du contrat). Au moins une échéance :
 * {@code dueOdometerKm} ou {@code dueDate}. Les champs facultatifs sont {@code null} quand ils sont absents ; aucune
 * valeur par défaut n'est appliquée.
 */
public record NewMaintenancePlan(
        UUID vehicleId,
        String label,
        Long dueOdometerKm,
        LocalDate dueDate,
        Long intervalKm,
        Integer intervalDays,
        Long noticeKm,
        Integer noticeDays) {}
