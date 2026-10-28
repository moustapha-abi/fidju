package sn.fidju.fleet;

import java.util.UUID;

/**
 * Interface fournisseur (SPI) : service ouvert sur un véhicule, pour refuser par {@code 409 VEHICLE_IN_SHIFT} le passage
 * à {@code MAINTENANCE} ou {@code RETIRED}, l'association et la dissociation d'une tablette
 * ({@code docs/conception/evenements-modules.md}, section 3.2).
 *
 * <p>Implémentée par le module {@code driver}, qui tient les services. Tant qu'aucune implémentation n'existe (les
 * services n'existent pas encore), aucun véhicule n'est en service.
 */
public interface VehicleShiftGuard {

    /** Vrai si un service est ouvert sur ce véhicule. */
    boolean hasOpenShift(UUID vehicleId);
}
