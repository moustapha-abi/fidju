package sn.fidju.ride;

import java.time.Instant;
import sn.fidju.ride.HailedRideRequest.PointBody;

/**
 * Corps {@code RideTransition} du contrat ({@code markRideArrived}, {@code startRide}), tel que reçu, avant contrôle
 * par {@link RideRules#transition}. Le corps est facultatif.
 *
 * <p>Porte une position : aucun {@code toString()} ne montre de coordonnée.
 *
 * @param position position de l'appareil, facultative (schéma {@code Point})
 * @param occurredAt heure de l'action sur l'appareil, si elle a été mise en file
 */
record RideTransitionRequest(PointBody position, Instant occurredAt) {

    @Override
    public String toString() {
        return "RideTransitionRequest[position masquée, occurredAt=" + occurredAt + "]";
    }
}
