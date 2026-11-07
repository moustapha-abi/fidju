package sn.fidju.driver;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import sn.fidju.driver.ShiftViews.VehicleSummary;

/** Corps de réponse des routes du planning, à la forme des schémas du contrat. */
final class PlannedShiftViews {

    private PlannedShiftViews() {}

    /**
     * Schéma {@code Actor}. {@code displayName} : prénom et nom de l'auteur, lus dans l'annuaire du module
     * {@code account} ({@link PlannedShiftRules#displayName}) ; {@code null} sur la route de la tablette
     * ({@code listMyPlannedShifts}) et pour un compte absent de l'annuaire.
     *
     * <p>Données personnelles : {@code toString()} ne montre pas le nom.
     */
    record Actor(UUID userId, String role, String displayName) {

        @Override
        public String toString() {
            return "Actor[userId=" + userId + ", role=" + role + "]";
        }
    }

    /**
     * Schéma {@code PlannedShift}. {@code driverName} : prénom et nom du chauffeur, comme {@link Actor#displayName()},
     * et {@code null} dans les mêmes cas ; {@code status} est le statut exposé ({@link PlannedShiftRules#status}).
     *
     * <p>Données personnelles : {@code toString()} ne montre ni les noms ni la note.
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

        /**
         * Vue d'un créneau.
         *
         * @param names noms affichés par identifiant de compte ; un compte absent donne {@code null}
         */
        static PlannedShift of(
                PlannedShiftEntity plannedShift, VehicleSummary vehicle, Map<UUID, String> names, Instant now) {
            return new PlannedShift(
                    plannedShift.getId(),
                    plannedShift.driverId(),
                    names.get(plannedShift.driverId()),
                    vehicle,
                    plannedShift.startsAt(),
                    plannedShift.endsAt(),
                    PlannedShiftRules.status(plannedShift.storedStatus(), plannedShift.endsAt(), now),
                    plannedShift.shiftId(),
                    plannedShift.note(),
                    new Actor(
                            plannedShift.createdById(),
                            plannedShift.createdByRole().name(),
                            names.get(plannedShift.createdById())),
                    plannedShift.createdAt());
        }

        @Override
        public String toString() {
            return "PlannedShift[id=" + id + ", driverId=" + driverId + ", status=" + status + ", shiftId=" + shiftId
                    + ", createdBy=" + createdBy + "]";
        }
    }

    /** Schéma {@code PlannedShiftPage}. */
    record PlannedShiftPage(List<PlannedShift> items, String nextCursor) {

        PlannedShiftPage {
            items = List.copyOf(items);
        }
    }
}
