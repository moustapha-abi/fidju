package sn.fidju.ride;

import java.util.UUID;
import sn.fidju.ride.HailedRideRequest.PlaceBody;

/**
 * Corps {@code OperatorRideCreate} du contrat, tel que reçu, avant contrôle par {@link RideRules#operatorOrder}. Le
 * numéro, la langue et le mode de paiement sont lus comme textes pour que leur contrôle rende un
 * {@code 400 VALIDATION_ERROR} sur le bon champ.
 *
 * <p>Porte des positions et des données personnelles : aucun {@code toString()} ne montre de coordonnée, de libellé, de
 * numéro, de nom ni d'indication.
 */
record OperatorRideRequest(
        UUID priceEstimateId,
        String customerPhone,
        String customerName,
        String customerLanguage,
        PlaceBody pickup,
        PlaceBody dropoff,
        String paymentMethod,
        String note) {

    @Override
    public String toString() {
        return "OperatorRideRequest[priceEstimateId=" + priceEstimateId + ", positions et client masqués]";
    }
}
