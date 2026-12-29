package sn.fidju.payment;

import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** {@link ReceiptQueries} sur les reçus enregistrés. */
@Component
class PaymentReceiptQueries implements ReceiptQueries {

    private final PaymentReceiptStore receipts;

    PaymentReceiptQueries(PaymentReceiptStore receipts) {
        this.receipts = receipts;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<SmsReceipt> findForSms(UUID rideId) {
        // Même numéro de reçu que getRideReceipt : l'identifiant de la course (PaymentReceiptView).
        return receipts.findByRide(rideId)
                .map(receipt -> new SmsReceipt(
                        receipt.rideId().toString(),
                        receipt.paidAt(),
                        receipt.amountPaidXof(),
                        receipt.method().name()));
    }
}
