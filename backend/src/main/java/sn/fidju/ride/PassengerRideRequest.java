package sn.fidju.ride;

import java.util.UUID;
import sn.fidju.ride.HailedRideRequest.PlaceBody;

/**
 * Corps {@code PassengerRideCreate} du contrat, tel que reçu, avant contrôle par {@link RideRules#passengerOrder}. Le
 * mode de paiement est lu comme texte pour que son contrôle rende un {@code 400 VALIDATION_ERROR} sur le bon champ.
 *
 * <p>Porte des positions : aucun {@code toString()} ne montre de coordonnée ni de libellé.
 */
record PassengerRideRequest(UUID priceEstimateId, PlaceBody pickup, PlaceBody dropoff, String paymentMethod) {

    @Override
    public String toString() {
        return "PassengerRideRequest[priceEstimateId=" + priceEstimateId + ", positions masquées]";
    }
}
