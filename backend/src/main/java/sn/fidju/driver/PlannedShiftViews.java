package sn.fidju.driver;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import sn.fidju.driver.ShiftViews.VehicleSummary;

/** Corps de réponse des routes du planning, à la forme des schémas du contrat. */
final class PlannedShiftViews {

    private PlannedShiftViews() {}

    /**
     * Schéma {@code Actor}. {@code displayName} vaut {@code null} : le module {@code account} n'expose pas encore le nom
     * d'un compte par son API publique.
     */
    record Actor(UUID userId, String role, String displayName) {}

    /**
     * Schéma {@code PlannedShift}. {@code driverName} vaut {@code null} pour la même raison que
     * {@link Actor#displayName()} ; {@code status} est le statut exposé ({@link PlannedShiftRules#status}).
     */
    record PlannedShift(
            UUID id,
            UUID driverId,
            String driverName,
            VehicleSummary vehicle,
            Instant startsAt,
            Instant endsAt,
            PlannedShiftStatus status,
            UUID shiftId,
            String note,
            Actor createdBy,
            Instant createdAt) {

        static PlannedShift of(PlannedShiftEntity plannedShift, VehicleSummary vehicle, Instant now) {
            return new PlannedShift(
                    plannedShift.getId(),
                    plannedShift.driverId(),
                    null,
                    vehicle,
                    plannedShift.startsAt(),
                    plannedShift.endsAt(),
                    PlannedShiftRules.status(plannedShift.storedStatus(), plannedShift.endsAt(), now),
                    plannedShift.shiftId(),
                    plannedShift.note(),
                    new Actor(plannedShift.createdById(), plannedShift.createdByRole().name(), null),
                    plannedShift.createdAt());
        }
    }

    /** Schéma {@code PlannedShiftPage}. */
    record PlannedShiftPage(List<PlannedShift> items, String nextCursor) {

        PlannedShiftPage {
            items = List.copyOf(items);
        }
    }
}
