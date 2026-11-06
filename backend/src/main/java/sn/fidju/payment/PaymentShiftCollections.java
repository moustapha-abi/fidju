package sn.fidju.payment;

import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.driver.ShiftCollections;

/**
 * Implémentation de la SPI {@link ShiftCollections} du module Chauffeurs : encaissements en espèces réussis des courses
 * d'un service, lus dans la table {@code payments} (V21) par le service de chaque paiement, et comptés par
 * {@link PaymentRules#cashCollection}. Lu dans la transaction de l'appelant ({@code closeShift}).
 */
@Component
class PaymentShiftCollections implements ShiftCollections {

    private final PaymentRepository payments;

    PaymentShiftCollections(PaymentRepository payments) {
        this.payments = payments;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public CashCollection cashOf(UUID shiftId) {
        Objects.requireNonNull(shiftId, "shiftId");
        return PaymentRules.cashCollection(payments.findOfShift(shiftId));
    }
}
