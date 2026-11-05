package sn.fidju.driver;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * Interface fournisseur (SPI) : course active d'un chauffeur, pour sa disponibilité ({@link DriverAvailability}). Un
 * chauffeur en service qui a une course {@code ACCEPTEE}, {@code SUR_PLACE} ou {@code EN_COURSE} est {@code ON_RIDE}
 * (schéma {@code DriverAvailability} du contrat) et n'est proposé ni à l'attribution automatique ni à l'attribution
 * manuelle.
 *
 * <p>Implémentée par le module {@code ride}, qui tient les courses : le module Chauffeurs ne peut pas l'appeler
 * directement sans cycle ({@code docs/conception/evenements-modules.md}, section 1, règle 3). Tant qu'aucune
 * implémentation n'existe, aucun chauffeur n'a de course active.
 */
public interface DriverRideActivity {

    /**
     * Vrai si le chauffeur a une course {@code ACCEPTEE}, {@code SUR_PLACE} ou {@code EN_COURSE}. Lu dans la transaction
     * de l'appelant.
     */
    boolean hasActiveRide(UUID driverId);

    /**
     * Course {@code ACCEPTEE}, {@code SUR_PLACE} ou {@code EN_COURSE} de chacun des chauffeurs donnés (au plus une par
     * chauffeur), pour la course en cours de la vue « Flotte en direct » ({@link DriverAvailability#dutyOfVehicles}). Lu
     * dans la transaction de l'appelant.
     *
     * @return identifiant de la course active, par chauffeur ; un chauffeur absent de la table n'a pas de course active
     */
    Map<UUID, UUID> activeRides(Collection<UUID> driverIds);
}
