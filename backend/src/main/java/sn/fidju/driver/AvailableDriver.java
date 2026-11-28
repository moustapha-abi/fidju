package sn.fidju.driver;

import java.util.Objects;
import java.util.UUID;

/**
 * Chauffeur disponible ({@code AVAILABLE} du schéma {@code DriverAvailability} du contrat) avec le véhicule et le service
 * sur lesquels il est en service, tel que {@link DriverAvailability} le donne à lire. Identifiants seulement : ni nom, ni
 * matricule, ni note (ADR 0033 : la note n'entre pas dans l'attribution).
 */
public record AvailableDriver(UUID driverId, UUID vehicleId, UUID shiftId) {

    public AvailableDriver {
        Objects.requireNonNull(driverId, "driverId");
        Objects.requireNonNull(vehicleId, "vehicleId");
        Objects.requireNonNull(shiftId, "shiftId");
    }
}
