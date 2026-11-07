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
     * {@code account} ({@link PlannedShiftRules#authorName}) ; {@code null} sur la route de la tablette
     * ({@code listMyPlannedShifts}), pour un compte absent de l'annuaire et pour un compte qui n'est pas du personnel
     * (passager seul).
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
     * Schéma {@code PlannedShift}. {@code driverName} : prénom et nom du chauffeur ({@link PlannedShiftRules#driverName}),
     * {@code null} sur la route de la tablette, pour un compte absent de l'annuaire et pour un compte sans rôle
     * {@code DRIVER} ; {@code status} est le statut exposé ({@link PlannedShiftRules#status}).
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
         * @param names noms affichés des chauffeurs et des auteurs ; un compte absent donne {@code null}
         */
        static PlannedShift of(PlannedShiftEntity plannedShift, VehicleSummary vehicle, Names names, Instant now) {
            return new PlannedShift(
                    plannedShift.getId(),
                    plannedShift.driverId(),
                    names.drivers().get(plannedShift.driverId()),
                    vehicle,
                    plannedShift.startsAt(),
                    plannedShift.endsAt(),
                    PlannedShiftRules.status(plannedShift.storedStatus(), plannedShift.endsAt(), now),
                    plannedShift.shiftId(),
                    plannedShift.note(),
                    new Actor(
                            plannedShift.createdById(),
                            plannedShift.createdByRole().name(),
                            names.authors().get(plannedShift.createdById())),
                    plannedShift.createdAt());
        }

        @Override
        public String toString() {
            return "PlannedShift[id=" + id + ", driverId=" + driverId + ", status=" + status + ", shiftId=" + shiftId
                    + ", createdBy=" + createdBy + "]";
        }
    }

    /**
     * Noms affichés d'une réponse, séparés par usage (défense en profondeur, revue de conformité C6) :
     * {@code drivers} ne contient que des comptes au rôle {@code DRIVER} ({@link PlannedShiftRules#driverName}),
     * {@code authors} que des comptes du personnel ({@link PlannedShiftRules#authorName}). Données personnelles :
     * {@code toString()} ne montre que le nombre de noms.
     */
    record Names(Map<UUID, String> drivers, Map<UUID, String> authors) {

        /** Aucun nom : vue de la tablette. */
        static final Names NONE = new Names(Map.of(), Map.of());

        Names {
            drivers = Map.copyOf(drivers);
            authors = Map.copyOf(authors);
        }

        @Override
        public String toString() {
            return "Names[drivers=" + drivers.size() + ", authors=" + authors.size() + "]";
        }
    }

    /** Schéma {@code PlannedShiftPage}. */
    record PlannedShiftPage(List<PlannedShift> items, String nextCursor) {

        PlannedShiftPage {
            items = List.copyOf(items);
        }
    }
}
