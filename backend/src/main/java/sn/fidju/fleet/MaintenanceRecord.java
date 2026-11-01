package sn.fidju.fleet;

import java.time.Instant;
import java.util.UUID;

/**
 * Entretien réalisé tel que le module le donne à lire (schéma {@code MaintenanceRecord} du contrat).
 *
 * <p>{@link #toString()} masque la description : texte libre du gestionnaire, il n'entre jamais dans les journaux, même
 * quand Spring MVC écrit la valeur de retour d'une route en {@code DEBUG}.
 *
 * @param maintenancePlanId plan d'entretien concerné, {@code null} pour un entretien non planifié (réparation)
 * @param performedAt date de réalisation (UTC, à la milliseconde)
 * @param odometerKm kilométrage du véhicule à l'entretien
 * @param description description libre de l'entretien
 * @param recordedBy auteur de l'enregistrement
 * @param createdAt heure d'enregistrement par le cœur (UTC)
 */
public record MaintenanceRecord(
        UUID id,
        UUID vehicleId,
        UUID maintenancePlanId,
        Instant performedAt,
        long odometerKm,
        String description,
        Actor recordedBy,
        Instant createdAt) {

    /**
     * Auteur d'une action (schéma {@code Actor} du contrat). Le module ne connaît pas les noms des comptes :
     * {@code displayName} vaut toujours {@code null}.
     *
     * @param userId {@code sub} du jeton de l'auteur
     * @param role rôle de l'auteur, {@code FLEET_MANAGER} ou {@code ADMIN}
     */
    public record Actor(UUID userId, String role, String displayName) {}

    @Override
    public String toString() {
        return "MaintenanceRecord[id=" + id + ", vehicleId=" + vehicleId + ", maintenancePlanId=" + maintenancePlanId
                + ", performedAt=" + performedAt + ", odometerKm=" + odometerKm + ", description=***, recordedBy="
                + recordedBy + ", createdAt=" + createdAt + "]";
    }
}
