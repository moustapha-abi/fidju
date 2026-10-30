package sn.fidju.driver;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import sn.fidju.fleet.Vehicle;
import sn.fidju.fleet.VehicleStatus;

/**
 * Règles des services reprises du contrat (opérations {@code openShift}, {@code closeShift}, {@code listShifts} et
 * schémas {@code ShiftOpen}, {@code ShiftClose}). Aucune durée, aucun montant ni seuil n'est fixé ici.
 */
final class ShiftRules {

    static final int PAGE_LIMIT_DEFAULT = 20;
    static final int PAGE_LIMIT_MAX = 100;

    private ShiftRules() {}

    /** Kilométrage saisi ({@code minimum: 0} du contrat), champ obligatoire. */
    static long odometerKm(String field, Long value) {
        if (value == null) {
            throw DriverException.invalid(field, "Le champ " + field + " est obligatoire.");
        }
        if (value < 0) {
            throw DriverException.invalid(field, "Le kilométrage ne peut pas être négatif.");
        }
        return value;
    }

    /** Instant reçu, tronqué à la milliseconde avant stockage et comparaison (ADR 0015, point 2) ; {@code null} reste. */
    static Instant truncated(Instant value) {
        return value == null ? null : value.truncatedTo(ChronoUnit.MILLIS);
    }

    /**
     * Le véhicule peut-il recevoir un service ? Seul un véhicule {@code ACTIVE} le peut ; sinon
     * {@code 409 VEHICLE_NOT_AVAILABLE} (description de {@code updateVehicle} et d'{@code openShift}).
     */
    static void requireAvailable(Vehicle vehicle) {
        if (vehicle.status() != VehicleStatus.ACTIVE) {
            throw new DriverException(
                    DriverErrorCode.VEHICLE_NOT_AVAILABLE, "Le véhicule n'est pas disponible pour un service.");
        }
    }

    /**
     * Dernier kilométrage connu du véhicule : le plus grand du kilométrage tenu par le module Flotte
     * ({@code Vehicle.odometerKm}) et du dernier relevé de service du véhicule (fin du dernier service, ou son début s'il
     * n'a pas de fin). Les relevés de kilométrage du module Flotte (L1-FLT-02) n'existent pas encore.
     *
     * @param lastShift dernier service du véhicule, {@code null} s'il n'en a jamais eu
     */
    static long lastKnownOdometerKm(Vehicle vehicle, ShiftEntity lastShift) {
        long known = vehicle.odometerKm();
        if (lastShift != null) {
            long lastReading =
                    lastShift.endOdometerKm() != null ? lastShift.endOdometerKm() : lastShift.startOdometerKm();
            known = Math.max(known, lastReading);
        }
        return known;
    }

    /** Kilométrage de début inférieur au dernier kilométrage connu : {@code 422 ODOMETER_INVALID}. */
    static void requireStartNotBelow(long startKm, long lastKnownKm) {
        if (startKm < lastKnownKm) {
            throw new DriverException(
                    DriverErrorCode.ODOMETER_INVALID,
                    "Le kilométrage saisi est inférieur au dernier kilométrage connu du véhicule.");
        }
    }

    /** Kilométrage de fin inférieur à celui du début du service : {@code 422 ODOMETER_INVALID}. */
    static void requireEndNotBelowStart(long endKm, long startKm) {
        if (endKm < startKm) {
            throw new DriverException(
                    DriverErrorCode.ODOMETER_INVALID,
                    "Le kilométrage de fin est inférieur au kilométrage de début du service.");
        }
    }

    /** Taille d'une page de liste (paramètre {@code Limit} du contrat) : de 1 à 100, 20 si elle est absente. */
    static int pageLimit(Integer value) {
        if (value == null) {
            return PAGE_LIMIT_DEFAULT;
        }
        if (value < 1 || value > PAGE_LIMIT_MAX) {
            throw DriverException.invalid(
                    "limit", "La taille de page doit être comprise entre 1 et " + PAGE_LIMIT_MAX + ".");
        }
        return value;
    }
}
