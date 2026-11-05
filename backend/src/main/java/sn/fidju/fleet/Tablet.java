package sn.fidju.fleet;

import java.time.Instant;
import java.util.UUID;

/**
 * Tablette telle que le module la donne à lire (schéma {@code Tablet} du contrat).
 *
 * @param appVersion version de l'app chauffeur installée, {@code null} si inconnue
 * @param vehicleId véhicule associé, {@code null} si la tablette est libre
 * @param associatedAt date de l'association en cours, {@code null} si la tablette est libre
 * @param revokedAt heure de la révocation (ADR 0040, point 9), {@code null} si la tablette n'est pas révoquée ; en
 *     lecture seule, jamais modifiée par {@code TabletUpdate}
 */
public record Tablet(
        UUID id,
        String imei,
        String model,
        String simNumber,
        String appVersion,
        UUID vehicleId,
        Instant associatedAt,
        Instant revokedAt,
        Instant createdAt) {

    /** IMEI et numéro de SIM masqués : ils identifient indirectement le chauffeur (registre, T3 ; constat C47). */
    @Override
    public String toString() {
        return "Tablet[id=" + id + ", imei=***, model=" + model + ", simNumber=***, appVersion=" + appVersion
                + ", vehicleId=" + vehicleId + ", associatedAt=" + associatedAt + ", revokedAt=" + revokedAt
                + ", createdAt=" + createdAt + "]";
    }
}
