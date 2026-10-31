package sn.fidju.driver;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Période d'un service, telle que l'API publique du module la donne à lire ({@link ShiftQueries}) : chauffeur, véhicule,
 * début et fin. Les heures sont les heures de réception du serveur ({@code Shift.startedAt} et {@code Shift.endedAt},
 * ADR 0015, point 6).
 *
 * @param endedAt fin du service, {@code null} tant qu'il est ouvert
 */
public record ShiftPeriod(UUID shiftId, UUID driverId, UUID vehicleId, Instant startedAt, Instant endedAt) {

    public ShiftPeriod {
        Objects.requireNonNull(shiftId, "shiftId");
        Objects.requireNonNull(driverId, "driverId");
        Objects.requireNonNull(vehicleId, "vehicleId");
        Objects.requireNonNull(startedAt, "startedAt");
    }

    /** Vrai tant que le service n'est pas fermé. */
    public boolean isOpen() {
        return endedAt == null;
    }

    /**
     * Vrai si l'instant tombe dans la période du service, bornes comprises : pas avant le début et, pour un service
     * fermé, pas après la fin.
     */
    public boolean covers(Instant instant) {
        Objects.requireNonNull(instant, "instant");
        return !instant.isBefore(startedAt) && (endedAt == null || !instant.isAfter(endedAt));
    }
}
