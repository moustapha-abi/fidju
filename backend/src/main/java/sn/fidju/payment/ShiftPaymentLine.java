package sn.fidju.payment;

import java.util.Objects;

/**
 * Paiement d'une course d'un service, réduit à ce qu'il faut pour les encaissements du service
 * ({@link PaymentShiftCollections}) : ni course, ni auteur, ni motif d'écart.
 *
 * @param amountXof montant encaissé (espèces) ou demandé (paiement mobile)
 * @param amountDueXof montant dû de la course au moment du paiement (prix annoncé moins la réduction)
 */
record ShiftPaymentLine(PaymentMethod method, PaymentStatus status, long amountXof, long amountDueXof) {

    ShiftPaymentLine {
        Objects.requireNonNull(method, "method");
        Objects.requireNonNull(status, "status");
    }
}
