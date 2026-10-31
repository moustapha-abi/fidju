package sn.fidju.driver;

import java.time.Instant;
import sn.fidju.fleet.Vehicle;
import sn.fidju.fleet.VehicleStatus;

/**
 * Règles du planning des services reprises du contrat (opérations {@code createPlannedShift},
 * {@code updatePlannedShift}, {@code cancelPlannedShift}, schémas {@code PlannedShiftCreate},
 * {@code PlannedShiftUpdate}, {@code PlannedShiftStatus}). Aucune tolérance, aucun horizon ni aucune heure d'ouverture
 * n'est fixé ici : ce sont des questions ouvertes de L1-DRV-04.
 */
final class PlannedShiftRules {

    /** {@code maxLength} de {@code PlannedShiftCreate.note} et {@code PlannedShiftUpdate.note}. */
    static final int NOTE_MAX_LENGTH = 500;

    private PlannedShiftRules() {}

    /** Champ obligatoire du corps : absent ou {@code null}, {@code 400 VALIDATION_ERROR} sur ce champ. */
    static <T> T required(String field, T value) {
        if (value == null) {
            throw DriverException.invalid(field, "Le champ " + field + " est obligatoire.");
        }
        return value;
    }

    /**
     * Fin postérieure au début ({@code PlannedShiftCreate.endsAt}) ; sinon {@code 400 VALIDATION_ERROR} sur
     * {@code field}, le champ envoyé qui rend la période invalide.
     */
    static void requirePeriod(Instant startsAt, Instant endsAt, String field) {
        if (!endsAt.isAfter(startsAt)) {
            throw DriverException.invalid(field, "La fin du créneau doit être postérieure à son début.");
        }
    }

    /** Note d'au plus 500 caractères (comptés en points de code, comme {@code maxLength}) ; {@code null} admis. */
    static String note(String value) {
        if (value != null && value.codePointCount(0, value.length()) > NOTE_MAX_LENGTH) {
            throw DriverException.invalid(
                    "note", "La note ne doit pas dépasser " + NOTE_MAX_LENGTH + " caractères.");
        }
        return value;
    }

    /**
     * Véhicule sorti de la flotte ({@code RETIRED}) : {@code 409 VEHICLE_NOT_AVAILABLE} (description de
     * {@code createPlannedShift}). Un véhicule en {@code MAINTENANCE} n'est pas refusé : le contrat ne le prévoit pas
     * (question ouverte de L1-DRV-04).
     */
    static void requireNotRetired(Vehicle vehicle) {
        if (vehicle.status() == VehicleStatus.RETIRED) {
            throw new DriverException(
                    DriverErrorCode.VEHICLE_NOT_AVAILABLE,
                    "Le véhicule est sorti de la flotte : il ne peut pas recevoir de créneau.");
        }
    }

    /**
     * Créneau modifiable ou annulable : seul un créneau {@code PLANNED} (à venir, en cours ou passé sans service) l'est ;
     * annulé ou rattaché à un service, {@code 409 PLANNED_SHIFT_NOT_EDITABLE}.
     */
    static void requireEditable(PlannedShiftStatus storedStatus) {
        if (storedStatus == PlannedShiftStatus.CANCELLED) {
            throw new DriverException(
                    DriverErrorCode.PLANNED_SHIFT_NOT_EDITABLE, "Ce créneau est annulé : il ne peut plus être modifié.");
        }
        if (storedStatus != PlannedShiftStatus.PLANNED) {
            throw new DriverException(
                    DriverErrorCode.PLANNED_SHIFT_NOT_EDITABLE,
                    "Un service est rattaché à ce créneau : il ne peut plus être modifié.");
        }
    }

    /**
     * Statut exposé d'un créneau : le statut enregistré, sauf un créneau {@code PLANNED} dont la fin est atteinte, qui
     * est {@code MISSED} (« créneau passé sans service rattaché »).
     */
    static PlannedShiftStatus status(PlannedShiftStatus storedStatus, Instant endsAt, Instant now) {
        if (storedStatus == PlannedShiftStatus.PLANNED && !endsAt.isAfter(now)) {
            return PlannedShiftStatus.MISSED;
        }
        return storedStatus;
    }

    /** Refus d'un chevauchement avec un créneau du chauffeur. */
    static DriverException driverConflict() {
        return new DriverException(
                DriverErrorCode.PLANNED_SHIFT_CONFLICT,
                "Ce créneau chevauche un autre créneau du même chauffeur : modifiez ou annulez d'abord l'autre"
                        + " créneau.");
    }

    /** Refus d'un chevauchement avec un créneau du véhicule. */
    static DriverException vehicleConflict() {
        return new DriverException(
                DriverErrorCode.PLANNED_SHIFT_CONFLICT,
                "Ce créneau chevauche un autre créneau du même véhicule : modifiez ou annulez d'abord l'autre"
                        + " créneau.");
    }
}
