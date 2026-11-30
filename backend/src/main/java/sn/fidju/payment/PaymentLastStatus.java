package sn.fidju.payment;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.ride.LastPaymentStatuses;

/**
 * Implémentation de la SPI {@link LastPaymentStatuses} du module Courses (L1-PAY-02, partie 5) : le statut de la
 * dernière tentative de paiement d'une course, lu dans la table {@code payments} ({@link
 * PaymentRepository#findLastOfRides}, même définition de « dernière » que la liste « Courses non payées »). Rien
 * d'autre que le statut n'est rendu.
 */
@Component
class PaymentLastStatus implements LastPaymentStatuses {

    private final PaymentRepository payments;

    PaymentLastStatus(PaymentRepository payments) {
        this.payments = payments;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public Optional<String> lastStatus(UUID rideId) {
        return Optional.ofNullable(payments.findLastOfRides(List.of(rideId)).get(rideId))
                .map(payment -> payment.status().name());
    }
}
