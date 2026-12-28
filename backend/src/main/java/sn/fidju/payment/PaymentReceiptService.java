package sn.fidju.payment;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.ride.RideQueries;
import sn.fidju.ride.RideQueries.ReceiptRide;
import sn.fidju.ride.RideQueries.Settlement;
import sn.fidju.ride.RideStatus;

/**
 * Reçu d'une course payée ({@code getRideReceipt}, L1-PAY-04, partie 1). Ordre des contrôles : course connue et dans le
 * périmètre de l'appelant ({@link PaymentReader#canSeeReceiptOf}), sinon {@code 404} ; puis course {@code PAYEE}, sinon
 * {@code 409 RIDE_NOT_PAID}. Ainsi un tiers n'apprend ni l'existence ni le statut d'une course.
 *
 * <p>Journaux : pour le support seulement, son compte et l'identifiant de la course, comme à la consultation des
 * paiements.
 */
@Service
class PaymentReceiptService {

    private static final Logger log = LoggerFactory.getLogger(PaymentReceiptService.class);

    private final RideQueries rides;
    private final PaymentRepository payments;

    PaymentReceiptService(RideQueries rides, PaymentRepository payments) {
        this.rides = rides;
        this.payments = payments;
    }

    /**
     * @throws PaymentException {@code 404 RESOURCE_NOT_FOUND} : course inconnue ou hors du périmètre de l'appelant ;
     *     {@code 409 RIDE_NOT_PAID} : course pas encore payée
     */
    @Transactional(readOnly = true)
    public PaymentReceiptView get(PaymentReader reader, UUID rideId) {
        ReceiptRide ride = rides.findReceiptRide(rideId).orElseThrow(PaymentException::rideNotFound);
        if (!reader.canSeeReceiptOf(ride.passengerId())) {
            throw PaymentException.rideNotFound();
        }
        if (ride.status() != RideStatus.PAYEE) {
            throw new PaymentException(
                    PaymentErrorCode.RIDE_NOT_PAID, "La course n'est pas encore payée : reçu indisponible.");
        }
        PaymentReceiptView receipt = PaymentReceiptView.of(ride, settlingPayment(ride));
        if (reader.isSupport()) {
            log.info("Accès du support {} au reçu de la course {}.", reader.userId(), rideId);
        }
        return receipt;
    }

    /** Paiement qui a fait passer la course à {@code PAYEE}, {@code null} pour un montant dû nul. */
    private StoredPayment settlingPayment(ReceiptRide ride) {
        Settlement settlement = ride.settlement();
        if (settlement == null || settlement.paymentId() == null) {
            return null;
        }
        return payments.findById(settlement.paymentId())
                .orElseThrow(() -> new IllegalStateException("Paiement de la course " + ride.rideId() + " absent."));
    }
}
