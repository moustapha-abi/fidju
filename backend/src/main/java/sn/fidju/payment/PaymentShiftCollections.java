package sn.fidju.payment;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.driver.ShiftCollections;

/**
 * Implémentation de la SPI {@link ShiftCollections} du module Chauffeurs : encaissements en espèces réussis des courses
 * d'un service, lus dans la table {@code payments} (V21) par le service de chaque paiement, et comptés par
 * {@link PaymentRules#cashCollection}, et leur détail pour {@code listCashHandoverPayments} (même filtre : méthode
 * {@code CASH}, statut {@code SUCCEEDED}), et total des paiements mobiles réussis du service, compté par
 * {@link PaymentRules#mobileMoneyCollected}. Lu dans la transaction de l'appelant.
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

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public long mobileMoneyOf(UUID shiftId) {
        Objects.requireNonNull(shiftId, "shiftId");
        return PaymentRules.mobileMoneyCollected(payments.findOfShift(shiftId));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<CashPaymentLine> cashPaymentsOf(UUID shiftId, CashPaymentPosition after, int limit) {
        Objects.requireNonNull(shiftId, "shiftId");
        if (limit < 1) {
            throw new IllegalArgumentException("limit doit valoir au moins 1.");
        }
        return payments.findCashOfShift(shiftId, after, limit);
    }
}
