package sn.fidju.payment;

import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.ride.RideQueries;
import sn.fidju.ride.RideQueries.ReceiptRide;
import sn.fidju.ride.RideQueries.Settlement;
import sn.fidju.ride.RideStatus;
import sn.fidju.shared.IdGenerator;

/**
 * Reçu d'une course payée ({@code getRideReceipt}, L1-PAY-04, partie 1). Ordre des contrôles : course connue et dans le
 * périmètre de l'appelant ({@link PaymentReader#canSeeReceiptOf}), sinon {@code 404} ; puis course {@code PAYEE}, sinon
 * {@code 409 RIDE_NOT_PAID}. Ainsi un tiers n'apprend ni l'existence ni le statut d'une course.
 *
 * <p>Le reçu est enregistré une fois par course ({@code payment_receipts}), au passage à {@code PAYEE}
 * ({@link PaymentReceiptCreation}) ou, s'il manque encore, à la première lecture autorisée.
 *
 * <p>Journaux : pour le support seulement, son compte et l'identifiant de la course, comme à la consultation des
 * paiements.
 */
@Service
class PaymentReceiptService {

    private static final Logger log = LoggerFactory.getLogger(PaymentReceiptService.class);

    private final RideQueries rides;
    private final PaymentRepository payments;

    private final PaymentReceiptStore receipts;
    private final RefundStore refunds;
    private final IdGenerator ids;
    private final Clock clock;

    PaymentReceiptService(
            RideQueries rides,
            PaymentRepository payments,
            PaymentReceiptStore receipts,
            RefundStore refunds,
            IdGenerator ids,
            Clock clock) {
        this.rides = rides;
        this.payments = payments;
        this.receipts = receipts;
        this.refunds = refunds;
        this.ids = ids;
        this.clock = clock;
    }

    /**
     * @throws PaymentException {@code 404 RESOURCE_NOT_FOUND} : course inconnue ou hors du périmètre de l'appelant ;
     *     {@code 409 RIDE_NOT_PAID} : course pas encore payée
     */
    @Transactional
    public PaymentReceiptView get(PaymentReader reader, UUID rideId) {
        ReceiptRide ride = rides.findReceiptRide(rideId).orElseThrow(PaymentException::rideNotFound);
        if (!reader.canSeeReceiptOf(ride.passengerId())) {
            throw PaymentException.rideNotFound();
        }
        if (ride.status() != RideStatus.PAYEE) {
            throw new PaymentException(
                    PaymentErrorCode.RIDE_NOT_PAID, "La course n'est pas encore payée : reçu indisponible.");
        }
        StoredReceipt stored = recorded(ride);
        // Ceux du paiement qui a payé la course seulement : un paiement mis en rapprochement puis remboursé n'est pas
        // sur le reçu (contrat, Receipt.refunds, et Ride.refundedAmountXof, même valeur).
        List<StoredRefund> succeeded = refunds.findSucceededOfRide(rideId).stream()
                .filter(refund -> refund.paymentId().equals(stored.paymentId()))
                .toList();
        PaymentReceiptView receipt = PaymentReceiptView.of(ride, stored, succeeded);
        if (reader.isSupport()) {
            log.info("Accès du support {} au reçu de la course {}.", reader.userId(), rideId);
        }
        return receipt;
    }

    /** Enregistre le reçu d'une course {@code PAYEE} qui n'en a pas ; course inconnue ou pas payée : rien. */
    @Transactional
    public void createIfPaid(UUID rideId) {
        rides.findReceiptRide(rideId)
                .filter(ride -> ride.status() == RideStatus.PAYEE)
                .ifPresent(this::recorded);
    }

    /** Reçu enregistré de la course {@code PAYEE}, créé s'il manque. */
    public StoredReceipt recorded(ReceiptRide ride) {
        return receipts.findByRide(ride.rideId()).orElseGet(() -> {
            receipts.insertIfAbsent(newReceipt(ride));
            return receipts.findByRide(ride.rideId())
                    .orElseThrow(() -> new IllegalStateException("Reçu de la course " + ride.rideId() + " absent."));
        });
    }

    private StoredReceipt newReceipt(ReceiptRide ride) {
        Settlement settlement = Objects.requireNonNull(ride.settlement(), "Course PAYEE sans heure de paiement.");
        // Sans paiement (montant dû nul) : mode prévu à la commande.
        PaymentMethod method = settlement.paymentId() == null
                ? PaymentMethod.valueOf(ride.paymentMethod())
                : settlingPayment(ride.rideId(), settlement.paymentId()).method();
        return new StoredReceipt(
                ids.newId(),
                ride.rideId(),
                settlement.paymentId(),
                method,
                ride.announcedPriceXof(),
                ride.discountXof(),
                settlement.amountPaidXof(),
                settlement.paidAt(),
                clock.instant());
    }

    private StoredPayment settlingPayment(UUID rideId, UUID paymentId) {
        return payments.findById(paymentId)
                .orElseThrow(() -> new IllegalStateException("Paiement de la course " + rideId + " absent."));
    }
}
