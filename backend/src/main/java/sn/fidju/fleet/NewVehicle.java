package sn.fidju.fleet;

/**
 * Enregistrement d'un véhicule (schéma {@code VehicleCreate} du contrat).
 *
 * @param fleetNumber facultatif ({@code null})
 * @param status facultatif ({@code null}) : {@link VehicleStatus#ACTIVE} par défaut
 */
public record NewVehicle(
        String plateNumber, String fleetNumber, String model, int seatCapacity, long odometerKm, VehicleStatus status) {}
