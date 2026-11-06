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
     * Kilométrage saisi à la prise ou à la fin de service inférieur au dernier relevé valide du véhicule, c'est-à-dire
     * le plus récent relevé non invalidé par une correction (module Flotte) : {@code 422 ODOMETER_INVALID}. Un relevé
     * erroné se corrige au back-office par le gestionnaire, pas depuis la tablette.
     */
    static void requireNotBelowLastReading(long odometerKm, long lastValidKm) {
        if (odometerKm < lastValidKm) {
            throw new DriverException(
                    DriverErrorCode.ODOMETER_INVALID,
                    "Le kilométrage saisi est inférieur au dernier relevé du véhicule.");
        }
    }

    /**
     * Kilométrage de fin inférieur au kilométrage de début du service : {@code 422 ODOMETER_INVALID}. Contrôle distinct
     * du dernier relevé valide, qui peut être plus bas que le début (relevé daté dans le futur).
     */
    static void requireNotBelowShiftStart(long endOdometerKm, long startOdometerKm) {
        if (endOdometerKm < startOdometerKm) {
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
