package sn.fidju.fleet;

import java.time.Instant;
import java.util.UUID;

/**
 * Demande d'enregistrement d'un entretien réalisé (schéma {@code MaintenanceRecordCreate} du contrat). Les champs sont
 * contrôlés par {@link MaintenanceRecordService#recordMaintenance} ; un champ obligatoire absent vaut {@code null}.
 *
 * <p>{@link #toString()} masque la description, qui n'entre jamais dans les journaux.
 *
 * @param maintenancePlanId plan d'entretien concerné, {@code null} pour un entretien non planifié
 */
public record NewMaintenanceRecord(
        UUID vehicleId, UUID maintenancePlanId, Instant performedAt, Long odometerKm, String description) {

    @Override
    public String toString() {
        return "NewMaintenanceRecord[vehicleId=" + vehicleId + ", maintenancePlanId=" + maintenancePlanId
                + ", performedAt=" + performedAt + ", odometerKm=" + odometerKm + ", description=***]";
    }
}
