package sn.fidju.driver;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Service ouvert d'un chauffeur, tel que l'API publique du module le donne à lire ({@link ShiftQueries}) : chauffeur,
 * véhicule et début.
 *
 * @param startedAt heure de réception de l'ouverture par le serveur ({@code Shift.startedAt}, ADR 0015, point 6)
 * @param startOccurredAt heure de l'ouverture sur l'appareil si elle a été mise en file, sinon {@code null}
 */
public record OpenShift(UUID shiftId, UUID driverId, UUID vehicleId, Instant startedAt, Instant startOccurredAt) {

    public OpenShift {
        Objects.requireNonNull(shiftId, "shiftId");
        Objects.requireNonNull(driverId, "driverId");
        Objects.requireNonNull(vehicleId, "vehicleId");
        Objects.requireNonNull(startedAt, "startedAt");
    }
}
