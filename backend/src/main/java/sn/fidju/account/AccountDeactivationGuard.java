package sn.fidju.account;

import java.util.UUID;

/**
 * Interface fournisseur (SPI) : refus de désactiver un chauffeur en course ({@code deactivateUser},
 * {@code 409 RIDE_IN_PROGRESS} ; {@code docs/conception/evenements-modules.md}, section 3.1).
 *
 * <p>Implémentée par le module {@code driver}, qui lit les courses actives par sa propre SPI implémentée par
 * {@code ride} : le module Comptes ne peut appeler ni l'un ni l'autre sans cycle. Appelée dans la transaction de la
 * désactivation ; tant qu'aucune implémentation n'existe, aucun chauffeur n'est en course.
 */
public interface AccountDeactivationGuard {

    /**
     * Vrai si le chauffeur a une course {@code ACCEPTEE}, {@code SUR_PLACE} ou {@code EN_COURSE}. Lu dans la transaction
     * de l'appelant, qui doit en avoir une.
     */
    boolean hasRideInProgress(UUID driverId);
}
