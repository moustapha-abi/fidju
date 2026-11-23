package sn.fidju.ride;

import java.util.Objects;
import java.util.UUID;

/**
 * Corps {@code PassengerRideCreate} contrôlé par {@link RideRules#passengerOrder}.
 *
 * <p>Porte des positions : {@link #toString()} ne montre que l'estimation et le mode de paiement.
 *
 * @param paymentMethod intention de paiement, obligatoire dans le contrat ; rien n'est débité à la commande
 *     (ADR 0009)
 */
record PassengerRideOrder(UUID priceEstimateId, Place pickup, Place dropoff, PaymentMethod paymentMethod) {

    PassengerRideOrder {
        Objects.requireNonNull(priceEstimateId, "priceEstimateId");
        Objects.requireNonNull(pickup, "pickup");
        Objects.requireNonNull(dropoff, "dropoff");
        Objects.requireNonNull(paymentMethod, "paymentMethod");
    }

    @Override
    public String toString() {
        return "PassengerRideOrder[priceEstimateId=" + priceEstimateId + ", paymentMethod=" + paymentMethod
                + ", positions masquées]";
    }
}
