package sn.fidju.ride;

import java.time.Instant;
import sn.fidju.shared.GeoPoint;

/**
 * Corps {@code RideTransition} contrôlé par {@link RideRules#transition} ; un corps absent donne une transition sans
 * position ni heure du geste.
 *
 * @param position position de l'appareil, ou {@code null} : contrôlée, sans colonne ni journal (minimisation : aucun
 *     consommateur, et ni le contrat ni une décision ne demandent de la conserver), elle entre seulement dans
 *     l'empreinte SHA-256 de la requête (même corps, même réponse), comme pour {@code cancelRide} ; c'est une
 *     pseudonymisation, pas une anonymisation, supprimée avec la clé (#115)
 * @param occurredAt heure de l'action sur l'appareil, tronquée à la milliseconde, ou {@code null} ; information
 *     seulement (ADR 0015, point 6)
 */
record RideTransitionOrder(GeoPoint position, Instant occurredAt) {

    /** Transition sans corps. */
    static final RideTransitionOrder EMPTY = new RideTransitionOrder(null, null);

    @Override
    public String toString() {
        return "RideTransitionOrder[position masquée, occurredAt=" + occurredAt + "]";
    }
}
