package sn.fidju.driver;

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
}
