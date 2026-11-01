package sn.fidju.ride;

import java.util.UUID;

/**
 * Transitions d'attribution d'une course demandées par le module {@code dispatch}
 * ({@code docs/conception/evenements-modules.md}, section 3.6). Pour l'instant, la bascule en dispatch opérateur faute
 * de chauffeur disponible (L1-DSP-02) ; l'attribution après acceptation d'une proposition ({@code assign}, L1-DSP-01)
 * viendra avec l'attribution automatique.
 */
public interface RideAssignment {

    /**
     * Bascule la course de {@code RECHERCHE} à {@code DISPATCH_OPERATEUR}, action du système : course verrouillée
     * jusqu'à la fin de la transaction, transition écrite dans le journal des événements de course et publiée
     * ({@link RideStatusChanged}). Sans effet sur une course inconnue ou qui n'est plus en {@code RECHERCHE} (attribuée,
     * annulée, déjà chez l'opérateur) : un événement livré deux fois ne fait qu'une transition. Exige une transaction en
     * cours.
     *
     * @return vrai si la course a basculé
     */
    boolean handOverToOperator(UUID rideId);
}
