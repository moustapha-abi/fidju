package sn.fidju.fleet;

import java.time.Instant;
import java.util.UUID;

/**
 * Véhicule tel que le module le donne à lire (schéma {@code Vehicle} du contrat).
 *
 * @param fleetNumber numéro de flotte, {@code null} s'il n'est pas fixé
 * @param tabletId tablette associée, {@code null} si aucune
 */
public record Vehicle(
        UUID id,
        String plateNumber,
        String fleetNumber,
        String model,
        int seatCapacity,
        long odometerKm,
        VehicleStatus status,
        UUID tabletId,
        Instant createdAt) {}
