package sn.fidju.payment;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.payment.WaveWebhookEventStore.Outcome;
import sn.fidju.ride.RidePaymentUpdates;
import sn.fidju.ride.RidePaymentUpdates.SucceededPayment;

/**
 * Traitement d'un événement Wave dont la signature est vérifiée ({@code receiveWaveWebhook}, L1-PAY-02), dans une seule
 * transaction : réservation de l'identifiant d'événement, puis course verrouillée avant le paiement (même ordre que
 * l'encaissement), puis écritures. Le paiement est retrouvé par la référence de session.
 */
@Service
class WaveWebhookService {

    private static final Logger log = LoggerFactory.getLogger(WaveWebhookService.class);

    private static final String CURRENCY = "XOF";

    private final RidePaymentUpdates rides;
    private final PaymentRepository payments;
    private final WaveWebhookEventStore events;
    private final Clock clock;

    WaveWebhookService(
            RidePaymentUpdates rides, PaymentRepository payments, WaveWebhookEventStore events, Clock clock) {
        this.rides = rides;
        this.payments = payments;
        this.events = events;
        this.clock = clock;
    }

    /** @return faux si l'événement avait déjà été traité : rien n'est refait */
    @Transactional
    public boolean receive(WaveWebhookEvent event) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        if (!events.register(event, now)) {
            log.info("Événement Wave {} déjà traité.", event.id());
            return false;
        }
        if (event.kind() == WaveWebhookEvent.Kind.OTHER) {
            log.info("Événement Wave {} de type {} sans traitement.", event.id(), event.type());
            events.conclude(event.id(), Outcome.IGNORED, null);
            return true;
        }
        Optional<StoredPayment> found = payments.findOnlineWaveByReference(event.sessionId());
        if (found.isEmpty()) {
            log.error("Événement Wave {} : aucun paiement pour la session annoncée, à rapprocher.", event.id());
            events.conclude(event.id(), Outcome.UNKNOWN_SESSION, null);
            return true;
        }
        rides.lockForPayment(found.get().rideId())
                .orElseThrow(() -> new IllegalStateException("Course du paiement " + found.get().id() + " absente."));
        // Relu sous le verrou de la course : toute écriture de ses paiements se fait sous ce verrou.
        StoredPayment payment = payments.findById(found.get().id()).orElseThrow();
        Outcome outcome = event.kind() == WaveWebhookEvent.Kind.SUCCESS
                ? succeed(event, payment, now)
                : fail(event, payment);
        events.conclude(event.id(), outcome, payment.id());
        return true;
    }

    private Outcome succeed(WaveWebhookEvent event, StoredPayment payment, Instant now) {
        if (event.amountXof() != payment.amountXof() || !CURRENCY.equals(event.currency())) {
            log.warn(
                    "Événement Wave {} : montant ou devise différents du paiement {} ({} annoncés, {} XOF attendus) ;"
                            + " rien n'est appliqué, à rapprocher par le support.",
                    event.id(),
                    payment.id(),
                    event.amountXof(),
                    payment.amountXof());
            // Un succès signé signale un débit possible.
            payments.requireReconciliation(payment.id(), now);
            return Outcome.AMOUNT_MISMATCH;
        }
        if (payment.status() == PaymentStatus.SUCCEEDED) {
            return Outcome.IGNORED;
        }
        boolean late = payment.status() != PaymentStatus.PENDING;
        StoredPayment succeeded = payment.succeeded(now);
        payments.saveProviderResult(succeeded);
        // Les autres paiements Wave encore en attente de la course (nouvelle session après expiration).
        List<StoredPayment> cancelled = payments.cancelPendingWaveOfRide(payment.rideId());
        boolean paid = rides.applySucceededPayment(
                payment.rideId(),
                new SucceededPayment(
                        payment.id(),
                        payment.amountXof(),
                        null,
                        null,
                        PaymentView.forRideTopic(succeeded).toMessage(),
                        cancelled.stream()
                                .map(c -> PaymentView.forRideTopic(c).toMessage())
                                .toList(),
                        true));
        if (!paid) {
            rides.applyPaymentStatus(
                    payment.rideId(), PaymentView.forRideTopic(succeeded).toMessage());
        }
        if (late || !paid) {
            payments.requireReconciliation(payment.id(), now);
            log.warn(
                    "Paiement Wave {} de la course {} confirmé après sa sortie de l'attente ({}) : à rapprocher par le"
                            + " support.",
                    payment.id(),
                    payment.rideId(),
                    payment.status());
            return Outcome.LATE_SUCCESS;
        }
        log.info("Paiement Wave {} de la course {} confirmé.", payment.id(), payment.rideId());
        return Outcome.SUCCEEDED;
    }

    private Outcome fail(WaveWebhookEvent event, StoredPayment payment) {
        if (payment.status() != PaymentStatus.PENDING) {
            return Outcome.IGNORED;
        }
        StoredPayment failed = payment.failed(event.failureReason());
        payments.saveProviderResult(failed);
        rides.applyPaymentStatus(payment.rideId(), PaymentView.forRideTopic(failed).toMessage());
        log.info("Paiement Wave {} de la course {} en échec.", payment.id(), payment.rideId());
        return Outcome.FAILED;
    }
}
