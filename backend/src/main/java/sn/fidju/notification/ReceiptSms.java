package sn.fidju.notification;

import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import sn.fidju.payment.ReceiptQueries;
import sn.fidju.payment.RideReceiptSmsRequested;
import sn.fidju.ride.RideQueries;
import sn.fidju.shared.PhoneNumber;

/**
 * Envoie le SMS d'un reçu (L1-PAY-04, partie 2) à la réception de {@link RideReceiptSmsRequested}, au seul numéro de la
 * course ({@link RideQueries#findReceiptRecipient}), après la politique d'envoi ({@link SmsSendPolicy}). Un SMS au plus
 * par demande ({@link ReceiptSmsLedger}), jamais retenté. Le journal ne reçoit que l'identifiant de course et l'issue :
 * jamais le numéro, le texte ni le montant.
 */
@Component
class ReceiptSms {

    private static final Logger log = LoggerFactory.getLogger(ReceiptSms.class);

    private final ReceiptSmsTexts texts;
    private final ReceiptSmsLedger ledger;
    private final ReceiptQueries receipts;
    private final RideQueries rides;
    private final SmsSendPolicy policy;
    private final SmsGateway gateway;

    ReceiptSms(
            ReceiptSmsTexts texts,
            ReceiptSmsLedger ledger,
            ReceiptQueries receipts,
            RideQueries rides,
            SmsSendPolicy policy,
            SmsGateway gateway) {
        this.texts = texts;
        this.ledger = ledger;
        this.receipts = receipts;
        this.rides = rides;
        this.policy = policy;
        this.gateway = gateway;
    }

    @ApplicationModuleListener
    public void on(RideReceiptSmsRequested event) {
        if (ledger.reserve(event.dispatchId())) {
            send(event.rideId());
        }
    }

    /** Ne lève jamais d'exception. */
    private void send(UUID rideId) {
        try {
            Optional<String> text = receipts.findForSms(rideId).flatMap(texts::forReceipt);
            Optional<PhoneNumber> phone = rides.findReceiptRecipient(rideId);
            if (text.isEmpty() || phone.isEmpty()) {
                log.warn("SMS de reçu : course {}, texte ou numéro absent, rien envoyé.", rideId);
                return;
            }
            policy.authorize(phone.get());
            gateway.sendReceipt(phone.get(), text.get());
            log.info("SMS de reçu : course {} remis à la passerelle.", rideId);
        } catch (SmsDeliveryException e) {
            // Refus de la politique ou panne du fournisseur : déjà journalisé sans le numéro en clair.
            log.warn("SMS de reçu : course {} non envoyé (refus ou panne), pas de nouvelle tentative.", rideId);
        } catch (RuntimeException e) {
            // Garde-fou, sans message : il pourrait citer le numéro ou le texte.
            log.warn("SMS de reçu : course {} non envoyé, erreur inattendue ({}).", rideId, e.getClass().getSimpleName());
        }
    }
}
