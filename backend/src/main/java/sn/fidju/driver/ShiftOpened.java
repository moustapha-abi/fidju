package sn.fidju.driver;

import java.time.Instant;
import java.util.UUID;

/**
 * Événement publié à l'ouverture d'un service ({@code openShift}), selon {@code docs/conception/evenements-modules.md},
 * section 3.3. Consommateur prévu : le module {@code tracking} (alerte {@code OFF_SCHEDULE_SHIFT} si {@code offSchedule},
 * fermeture de l'alerte {@code OFF_DUTY_MOVEMENT} du véhicule), qui n'existe pas encore.
 *
 * <p>Aucune donnée personnelle : identifiants seulement (règle 6 du document).
 *
 * @param plannedShiftId créneau planifié rattaché ; toujours {@code null} tant que le planning (L1-DRV-04) n'existe pas
 * @param offSchedule service ouvert hors planning ; toujours {@code false} tant que le planning n'existe pas
 * @param occurredAt heure d'ouverture du service retenue par le serveur (UTC)
 */
public record ShiftOpened(
        UUID shiftId, UUID driverId, UUID vehicleId, UUID plannedShiftId, boolean offSchedule, Instant occurredAt) {}
