package sn.fidju.fleet;

import java.util.Optional;

/**
 * Modification partielle d'un véhicule (schéma {@code VehicleUpdate} du contrat) : seuls les champs présents sont
 * modifiés.
 *
 * <p>Un champ {@code null} est absent, donc inchangé. {@code fleetNumber} distingue en plus l'effacement : {@code null}
 * le laisse inchangé, {@code Optional.empty()} l'efface, {@code Optional.of(n)} le remplace (le contrat l'admet à
 * {@code null}).
 */
public record VehicleChanges(
        String plateNumber,
        Optional<String> fleetNumber,
        String model,
        Integer seatCapacity,
        VehicleStatus status) {

    /** Aucune modification. */
    public static VehicleChanges none() {
        return new VehicleChanges(null, null, null, null, null);
    }

    public VehicleChanges withPlateNumber(String value) {
        return new VehicleChanges(value, fleetNumber, model, seatCapacity, status);
    }

    public VehicleChanges withFleetNumber(String valueOrNull) {
        return new VehicleChanges(plateNumber, Optional.ofNullable(valueOrNull), model, seatCapacity, status);
    }

    public VehicleChanges withModel(String value) {
        return new VehicleChanges(plateNumber, fleetNumber, value, seatCapacity, status);
    }

    public VehicleChanges withSeatCapacity(int value) {
        return new VehicleChanges(plateNumber, fleetNumber, model, value, status);
    }

    public VehicleChanges withStatus(VehicleStatus value) {
        return new VehicleChanges(plateNumber, fleetNumber, model, seatCapacity, value);
    }
}
