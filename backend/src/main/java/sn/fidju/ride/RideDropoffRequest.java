package sn.fidju.ride;

import java.time.Instant;
import sn.fidju.ride.HailedRideRequest.PlaceBody;

/**
 * Corps {@code RideDropoffUpdate} du contrat ({@code setRideDropoff}), tel que reçu, avant contrôle par
 * {@link RideRules#dropoffUpdate}.
 *
 * <p>Porte un lieu : aucun {@code toString()} ne montre de coordonnée ni de libellé.
 *
 * @param dropoff destination (schéma {@code Place}), obligatoire
 * @param occurredAt heure de l'action sur l'appareil, si elle a été mise en file
 */
record RideDropoffRequest(PlaceBody dropoff, Instant occurredAt) {

    @Override
    public String toString() {
        return "RideDropoffRequest[destination masquée, occurredAt=" + occurredAt + "]";
    }
}
