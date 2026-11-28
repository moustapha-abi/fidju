package sn.fidju.driver;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;
import sn.fidju.account.DirectoryUser;
import sn.fidju.account.Role;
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
     * Chauffeur d'un créneau à créer, ou nouveau chauffeur d'un créneau modifié (description de
     * {@code createPlannedShift}) : {@code driver} vaut {@code null} si l'identifiant n'est pas celui d'un compte
     * chauffeur ({@code UserDirectory.isDriverAccount} : inconnu, passager, compte back-office sans rôle {@code DRIVER},
     * chauffeur sans profil), refusé par {@code 404 RESOURCE_NOT_FOUND} sans distinguer ces cas ; compte chauffeur
     * désactivé : {@code 409 DRIVER_NOT_AVAILABLE}.
     */
    static void requirePlannableDriver(DirectoryUser driver) {
        if (driver == null) {
            throw new DriverException(DriverErrorCode.RESOURCE_NOT_FOUND, "Chauffeur inconnu.");
        }
        if (!driver.enabled()) {
            throw new DriverException(
                    DriverErrorCode.DRIVER_NOT_AVAILABLE,
                    "Le compte du chauffeur est désactivé : il ne peut pas recevoir de créneau.");
        }
    }

    /**
     * Nom affiché d'un compte ({@code PlannedShift.driverName}, {@code Actor.displayName}) : prénom et nom, séparés
     * par une espace.
     */
    static String displayName(DirectoryUser user) {
        return user.firstName() + " " + user.lastName();
    }

    /** Rôles du personnel (schéma {@code StaffRole}) : tous sauf {@code PASSENGER} et l'identité {@code TABLET}. */
    static final Set<Role> STAFF_ROLES =
            EnumSet.of(Role.DRIVER, Role.OPERATOR, Role.FLEET_MANAGER, Role.SUPPORT, Role.ADMIN);

    /**
     * {@code PlannedShift.driverName} : nom affiché d'un compte au rôle {@code DRIVER}, sinon {@code null}. Défense en
     * profondeur (revue de conformité C6) : un créneau enregistré avec l'identifiant d'un autre compte (passager, par
     * exemple, avant le contrôle de l'issue #149) n'affiche pas son nom.
     */
    static String driverName(DirectoryUser user) {
        return user.roles().contains(Role.DRIVER) ? displayName(user) : null;
    }

    /**
     * {@code createdBy.displayName} : nom affiché d'un compte du personnel ({@link #STAFF_ROLES}), sinon {@code null}
     * (passager seul ; revue de conformité C6).
     */
    static String authorName(DirectoryUser user) {
        return user.roles().stream().anyMatch(STAFF_ROLES::contains) ? displayName(user) : null;
    }

    /**
     * Créneau modifiable ou annulable (ADR 0038, points 1 et 2) : seul un créneau à venir l'est, c'est-à-dire
     * {@code PLANNED} et dont le début est encore postérieur à l'heure du cœur. Annulé (y compris pour une deuxième
     * annulation), rattaché à un service, ou dont le début est atteint (commencé, ou passé et exposé {@code MISSED}) :
     * {@code 409 PLANNED_SHIFT_NOT_EDITABLE}.
     */
    static void requireUpcoming(PlannedShiftStatus storedStatus, Instant startsAt, Instant now) {
        if (storedStatus == PlannedShiftStatus.CANCELLED) {
            throw new DriverException(
                    DriverErrorCode.PLANNED_SHIFT_NOT_EDITABLE, "Ce créneau est annulé : il ne peut plus être modifié.");
        }
        if (storedStatus != PlannedShiftStatus.PLANNED) {
            throw new DriverException(
                    DriverErrorCode.PLANNED_SHIFT_NOT_EDITABLE,
                    "Un service est rattaché à ce créneau : il ne peut plus être modifié.");
        }
        if (!startsAt.isAfter(now)) {
            throw new DriverException(
                    DriverErrorCode.PLANNED_SHIFT_NOT_EDITABLE,
                    "Le début de ce créneau est atteint : seul un créneau à venir peut être modifié ou annulé.");
        }
    }

    /**
     * Début de créneau postérieur à l'heure du cœur, à la création comme à la modification (ADR 0038, point 1) ; sinon
     * {@code 422 PLANNED_SHIFT_START_IN_PAST}. Un début égal à l'heure du cœur est refusé.
     */
    static void requireStartInFuture(Instant startsAt, Instant now) {
        if (!startsAt.isAfter(now)) {
            throw new DriverException(
                    DriverErrorCode.PLANNED_SHIFT_START_IN_PAST,
                    "Le début du créneau doit être postérieur à l'heure actuelle : un créneau ne se planifie que dans le"
                            + " futur.");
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
