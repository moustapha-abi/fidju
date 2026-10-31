package sn.fidju.ride;

import java.util.Objects;
import java.util.UUID;

/**
 * Corps {@code OperatorRideCreate} contrôlé par {@link RideRules#operatorOrder}.
 *
 * <p>Porte des positions et des données personnelles : {@link #toString()} ne montre que l'estimation et le mode de
 * paiement.
 *
 * @param paymentMethod mode de paiement prévu, {@link RideRules#OPERATOR_DEFAULT_PAYMENT_METHOD} s'il est absent
 * @param note indication pour le chauffeur, ou {@code null}
 */
record OperatorRideOrder(
        UUID priceEstimateId,
        Customer customer,
        Place pickup,
        Place dropoff,
        PaymentMethod paymentMethod,
        String note) {

    OperatorRideOrder {
        Objects.requireNonNull(priceEstimateId, "priceEstimateId");
        Objects.requireNonNull(customer, "customer");
        Objects.requireNonNull(pickup, "pickup");
        Objects.requireNonNull(dropoff, "dropoff");
        Objects.requireNonNull(paymentMethod, "paymentMethod");
    }

    @Override
    public String toString() {
        return "OperatorRideOrder[priceEstimateId=" + priceEstimateId + ", paymentMethod=" + paymentMethod
                + ", positions et client masqués]";
    }
}
