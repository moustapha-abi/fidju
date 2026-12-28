package sn.fidju.payment;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import sn.fidju.ride.RideStatus;
import sn.fidju.ride.RideStatusChanged;

/**
 * Crée le reçu d'une course à son passage à {@code PAYEE} (L1-PAY-04, {@code evenements-modules.md}, section 3.8).
 *
 * <p>{@code @ApplicationModuleListener} comme les autres écouteurs du dépôt : après validation de la transaction de
 * l'émetteur, de façon asynchrone, avec livraison enregistrée au registre de publications. Idempotent par
 * {@code rideId} : une livraison rejouée, ou un reçu déjà créé à la lecture, ne change rien.
 */
@Component
class PaymentReceiptCreation {

    private final PaymentReceiptService receipts;

    PaymentReceiptCreation(PaymentReceiptService receipts) {
        this.receipts = receipts;
    }

    @ApplicationModuleListener
    public void on(RideStatusChanged event) {
        if (event.toStatus() == RideStatus.PAYEE) {
            receipts.createIfPaid(event.rideId());
        }
    }
}
