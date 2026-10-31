package sn.fidju.fleet;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Plan d'entretien tel que le module le donne à lire (schéma {@code MaintenancePlan} du contrat).
 *
 * @param dueOdometerKm prochaine échéance par kilométrage, {@code null} si le plan n'en a pas
 * @param dueDate prochaine échéance par date (jour du fuseau {@code Africa/Dakar}), {@code null} si le plan n'en a pas
 * @param intervalKm périodicité en kilomètres, {@code null} pour un entretien ponctuel
 * @param intervalDays périodicité en jours, {@code null} pour un entretien ponctuel
 * @param noticeKm préavis en kilomètres, {@code null} sans préavis
 * @param noticeDays préavis en jours, {@code null} sans préavis
 * @param remainingKm kilomètres restants d'après le dernier kilométrage connu du véhicule (négatif si l'échéance est
 *     dépassée), {@code null} sans échéance par kilométrage ou pour un plan terminé ({@code COMPLETED})
 * @param dueStatus état de l'échéance, calculé à la lecture ({@link MaintenanceDueRules})
 * @param lastMaintenanceRecordId dernier entretien réalisé rattaché au plan, {@code null} s'il n'y en a pas
 */
public record MaintenancePlan(
        UUID id,
        UUID vehicleId,
        String label,
        Long dueOdometerKm,
        LocalDate dueDate,
        Long intervalKm,
        Integer intervalDays,
        Long noticeKm,
        Integer noticeDays,
        Long remainingKm,
        MaintenanceDueStatus dueStatus,
        boolean active,
        UUID lastMaintenanceRecordId,
        Instant createdAt) {}
