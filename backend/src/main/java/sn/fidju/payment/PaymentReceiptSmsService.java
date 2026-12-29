package sn.fidju.payment;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.ride.RideQueries;
import sn.fidju.ride.RideQueries.ReceiptRide;
import sn.fidju.ride.RideStatus;
import sn.fidju.shared.IdGenerator;
import sn.fidju.shared.PhoneNumber;

/**
 * Envoi du reçu par SMS (L1-PAY-04, partie 2) : la demande est enregistrée et publiée
 * ({@link RideReceiptSmsRequested}) ; le module {@code notification} envoie. La fonction est fermée tant que le texte du
 * SMS ({@link ReceiptSmsChannel}) n'est pas saisi, et la route tant que la limite ({@link PaymentReceiptSmsProperties})
 * ne l'est pas.
 *
 * <p>Ordre des contrôles de la route : course connue et dans le périmètre de l'appelant ({@code 404}) ; course
 * {@code PAYEE} ({@code 409 RIDE_NOT_PAID}) ; numéro de la course connu ({@code 422 RECEIPT_RECIPIENT_UNKNOWN}) ; envoi
 * ouvert et limite non atteinte ({@code 429 RATE_LIMITED}). Aucun destinataire ne vient de la requête.
 *
 * <p>Journaux : identifiants seulement, jamais le numéro ni le texte.
 */
@Service
@EnableConfigurationProperties(PaymentReceiptSmsProperties.class)
class PaymentReceiptSmsService {

    private static final Logger log = LoggerFactory.getLogger(PaymentReceiptSmsService.class);

    private final RideQueries rides;
    private final PaymentReceiptService receipts;
    private final PaymentReceiptSmsStore dispatches;
    private final ReceiptSmsChannel channel;
    private final PaymentReceiptSmsProperties properties;
    private final ApplicationEventPublisher events;
    private final IdGenerator ids;
    private final Clock clock;

    PaymentReceiptSmsService(
            RideQueries rides,
            PaymentReceiptService receipts,
            PaymentReceiptSmsStore dispatches,
            ReceiptSmsChannel channel,
            PaymentReceiptSmsProperties properties,
            ApplicationEventPublisher events,
            IdGenerator ids,
            Clock clock) {
        this.rides = rides;
        this.receipts = receipts;
        this.dispatches = dispatches;
        this.channel = channel;
        this.properties = properties;
        this.events = events;
        this.ids = ids;
        this.clock = clock;
    }

    /** Demande de la route, dans la transaction d'idempotence : un refus métier y est mémorisé. */
    @Transactional(propagation = Propagation.MANDATORY, noRollbackFor = PaymentException.class)
    public ReceiptSmsDispatchView request(PaymentReader reader, UUID rideId) {
        ReceiptRide ride = rides.findReceiptRide(rideId).orElseThrow(PaymentException::rideNotFound);
        if (!reader.canSeeReceiptOf(ride.passengerId())) {
            throw PaymentException.rideNotFound();
        }
        if (ride.status() != RideStatus.PAYEE) {
            throw new PaymentException(
                    PaymentErrorCode.RIDE_NOT_PAID, "La course n'est pas encore payée : reçu indisponible.");
        }
        PhoneNumber recipient = rides.findReceiptRecipient(rideId)
                .orElseThrow(() -> new PaymentException(
                        PaymentErrorCode.RECEIPT_RECIPIENT_UNKNOWN,
                        "Aucun numéro de téléphone n'est connu pour cette course."));
        StoredReceipt receipt = receipts.recorded(ride);
        Integer limit = properties.maxRequestsPerRide();
        if (limit == null || !channel.isOpen(receipt.method().name())) {
            throw new PaymentException(
                    PaymentErrorCode.RATE_LIMITED, "L'envoi du reçu par SMS n'est pas encore ouvert.");
        }
        dispatches.lockRide(rideId);
        if (dispatches.countRequests(rideId) >= limit) {
            throw new PaymentException(
                    PaymentErrorCode.RATE_LIMITED, "Nombre d'envois du reçu atteint pour cette course.");
        }
        UUID dispatchId = ids.newId();
        Instant now = now();
        dispatches.insertRequest(dispatchId, rideId, receipt.receiptId(), now);
        events.publishEvent(new RideReceiptSmsRequested(receipt.receiptId(), rideId, dispatchId, now));
        log.info("Envoi du reçu de la course {} demandé par le compte {}.", rideId, reader.userId());
        return ReceiptSmsDispatchView.to(recipient);
    }

    /**
     * Envoi automatique d'une course saisie par l'opérateur, au passage à {@code PAYEE} : une fois par course. Sans texte
     * saisi ou sans numéro, rien n'est enregistré ni rattrapé plus tard. La limite de la route ne s'y applique pas.
     */
    @Transactional
    public void requestAutomatic(UUID rideId) {
        ReceiptRide ride = rides.findReceiptRide(rideId)
                .filter(found -> found.status() == RideStatus.PAYEE)
                .orElse(null);
        if (ride == null || rides.findReceiptRecipient(rideId).isEmpty()) {
            return;
        }
        StoredReceipt receipt = receipts.recorded(ride);
        if (!channel.isOpen(receipt.method().name())) {
            log.info("Reçu de la course {} non envoyé : envoi par SMS non ouvert.", rideId);
            return;
        }
        UUID dispatchId = ids.newId();
        Instant now = now();
        if (dispatches.insertAutomatic(dispatchId, rideId, receipt.receiptId(), now)) {
            events.publishEvent(new RideReceiptSmsRequested(receipt.receiptId(), rideId, dispatchId, now));
        }
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
