package sn.fidju.driver;

import java.util.Objects;
import java.util.UUID;

/**
 * Service ouvert sur un véhicule, avec la course active de son chauffeur, tel que {@link DriverAvailability} le donne à
 * lire (vue « Flotte en direct » du module {@code tracking}, L1-TRK-01). Identifiants seulement : ni nom, ni matricule,
 * ni note du chauffeur (ADR 0033).
 *
 * @param currentRideId course {@code ACCEPTEE}, {@code SUR_PLACE} ou {@code EN_COURSE} du chauffeur, {@code null} s'il
 *     n'en a pas
 */
public record VehicleDuty(UUID vehicleId, UUID shiftId, UUID driverId, UUID currentRideId) {

    public VehicleDuty {
        Objects.requireNonNull(vehicleId, "vehicleId");
        Objects.requireNonNull(shiftId, "shiftId");
        Objects.requireNonNull(driverId, "driverId");
    }

    /**
     * Vrai si le chauffeur a une course attribuée ou en cours ({@code ON_RIDE} du schéma {@code DriverAvailability} du
     * contrat) ; sinon il est en service sans course ({@code AVAILABLE}).
     */
    public boolean onRide() {
        return currentRideId != null;
    }
}
