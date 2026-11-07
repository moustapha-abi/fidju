package sn.fidju.ride;

import java.time.Instant;
import sn.fidju.ride.HailedRideRequest.PlaceBody;
import sn.fidju.ride.HailedRideRequest.PointBody;

/**
 * Corps {@code RideCompletion} du contrat ({@code completeRide}), tel que reçu, avant contrôle par
 * {@link RideRules#completion}. Le corps est facultatif.
 *
 * <p>Porte des positions : aucun {@code toString()} ne montre de coordonnée ni de libellé.
 *
 * @param dropoff destination (schéma {@code Place}), obligatoire pour une course hélée encore sans destination
 * @param position position de l'appareil, facultative (schéma {@code Point})
 * @param occurredAt heure de l'action sur l'appareil, si elle a été mise en file
 */
record RideCompletionRequest(PlaceBody dropoff, PointBody position, Instant occurredAt) {

    @Override
    public String toString() {
        return "RideCompletionRequest[positions masquées, occurredAt=" + occurredAt + "]";
    }
}
