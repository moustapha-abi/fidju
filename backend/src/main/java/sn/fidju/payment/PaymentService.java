package sn.fidju.payment;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.driver.CashHandovers;
import sn.fidju.driver.CashHandovers.CashPaymentAdmission;
import sn.fidju.ride.RidePaymentUpdates;
import sn.fidju.ride.RidePaymentUpdates.PayableRide;
import sn.fidju.ride.RidePaymentUpdates.SucceededPayment;
import sn.fidju.ride.RideStatus;
import sn.fidju.shared.CallingTablet;
import sn.fidju.shared.IdGenerator;

/**
 * Paiements : encaissement en espèces d'une course terminée ({@code recordCashPayment}, L1-PAY-01, partie 1).
 *
 * <p>L'encaissement exige une transaction en cours, celle de {@link PaymentIdempotency}, qui mémorise la réponse avec la
 * clé {@code Idempotency-Key}. Il fait tous ses contrôles avant d'écrire, et un refus ({@link PaymentException}) ne
 * marque pas la transaction comme à annuler : le refus est mémorisé dans la même transaction.
 *
 * <p>Journaux : identifiants de la course, du paiement, du chauffeur et du service, montants et présence d'un écart ;
 * jamais le motif d'écart.
 */
@Service
class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    private final RidePaymentUpdates rides;
    private final CashHandovers cashHandovers;
    private final PaymentRepository payments;
    private final IdGenerator ids;
    private final Clock clock;

    PaymentService(
            RidePaymentUpdates rides,
            CashHandovers cashHandovers,
            PaymentRepository payments,
            IdGenerator ids,
            Clock clock) {
        this.rides = rides;
        this.cashHandovers = cashHandovers;
        this.payments = payments;
        this.ids = ids;
        this.clock = clock;
    }

    /**
     * Encaissement en espèces par le chauffeur attribué ({@code recordCashPayment}), dans cet ordre :
     *
     * <ol>
     *   <li>course lue et verrouillée par le module Courses jusqu'à la fin de la transaction
     *       ({@link RidePaymentUpdates#lockForPayment}) : deux encaissements simultanés de la même course, même avec des
     *       clés différentes, passent l'un après l'autre, et le second voit la course {@code PAYEE} ;
     *   <li>course inconnue, attribuée à un autre chauffeur, ou rattachée à un autre véhicule que celui de la tablette
     *       appelante (règle « Tablette appelante » du contrat) : {@code 404 RESOURCE_NOT_FOUND}, pour ne pas révéler
     *       son existence ;
     *   <li>course déjà {@code PAYEE} : {@code 409 PAYMENT_ALREADY_COMPLETED} ;
     *   <li>course qui n'est pas {@code TERMINEE} (pas encore terminée, ou annulée) :
     *       {@code 409 PAYMENT_NOT_ALLOWED_IN_STATUS} (ADR 0009 et {@code evenements-modules.md}, section 3.6 : aucun
     *       paiement avant {@code TERMINEE} ; le contrat ne nomme pas de code pour {@code recordCashPayment}) ;
     *   <li>montant encaissé différent du montant dû sans motif : {@code 422 CASH_DISCREPANCY_REASON_REQUIRED} ;
     *   <li>remise de caisse du service ({@link CashHandovers#admitCashPayment}, API publique du module Chauffeurs) :
     *       verrou du service, puis de sa remise s'il est fermé ; remise déjà validée,
     *       {@code 409 CASH_HANDOVER_ALREADY_VALIDATED}, rien n'est écrit et la course reste {@code TERMINEE}, dans la
     *       liste des courses non payées (ADR 0012) ;
     *   <li>paiement écrit au statut {@code SUCCEEDED}, révision 1, avec le montant encaissé, le prix annoncé, le montant
     *       dû, le motif, le chauffeur auteur, le service de la course et l'heure du geste ; puis la course passe à
     *       {@code PAYEE} dans la même transaction ({@link RidePaymentUpdates#applySucceededPayment}) : prix final égal
     *       au montant encaissé, transition journalisée avec le chauffeur pour auteur, événement publié ;
     *   <li>service déjà fermé, remise à valider : recalculée avec cet encaissement
     *       ({@link CashHandovers#recalculateAfterCashPayment}), dans la même transaction.
     * </ol>
     *
     * <p>Pas encore : annulation du paiement mobile {@code PENDING} de la course (L1-PAY-02 : aucun paiement mobile
     * n'existe encore ; elle se placera avant l'écriture du paiement).
     *
     * <p>Réponse : le paiement vu par l'appelant ({@link PaymentView#of(StoredPayment, PaymentReader)}). Le chauffeur
     * appelant est l'auteur de l'encaissement : le motif qu'il a saisi lui est rendu (question 40, contrat 3.5.0).
     *
     * @param reader chauffeur appelant ({@code sub} du jeton et autorités), auteur de l'encaissement
     * @param tablet tablette appelante
     * @param order corps déjà contrôlé
     */
    @Transactional(propagation = Propagation.MANDATORY, noRollbackFor = PaymentException.class)
    public PaymentView recordCash(PaymentReader reader, CallingTablet tablet, CashPaymentOrder order) {
        UUID driverId = reader.userId();
        PayableRide ride = rides.lockForPayment(order.rideId())
                .filter(found -> driverId.equals(found.driverId()) && tablet.isOn(found.vehicleId()))
                .orElseThrow(PaymentException::rideNotFound);
        if (ride.status() == RideStatus.PAYEE) {
            throw new PaymentException(PaymentErrorCode.PAYMENT_ALREADY_COMPLETED, "La course est déjà payée.");
        }
        if (!PaymentRules.isPayable(ride.status())) {
            throw new PaymentException(
                    PaymentErrorCode.PAYMENT_NOT_ALLOWED_IN_STATUS,
                    "La course n'est pas terminée : elle ne peut pas être encaissée.");
        }
        if (PaymentRules.discrepancyReasonMissing(order.amountXof(), ride.amountDueXof(), order.discrepancyReason())) {
            throw new PaymentException(
                    PaymentErrorCode.CASH_DISCREPANCY_REASON_REQUIRED,
                    "Le montant encaissé diffère du montant dû : indiquez le motif de l'écart.");
        }

        if (ride.shiftId() == null) {
            // Impossible : une course TERMINEE a toujours le service de son chauffeur (payments_cash_ck l'exige aussi).
            throw new IllegalStateException("Course " + ride.rideId() + " terminée sans service.");
        }
        if (cashHandovers.admitCashPayment(ride.shiftId()) == CashPaymentAdmission.HANDOVER_VALIDATED) {
            throw new PaymentException(
                    PaymentErrorCode.CASH_HANDOVER_ALREADY_VALIDATED,
                    "La remise de caisse du service est déjà validée : l'encaissement est refusé et la course reste"
                            + " non payée.");
        }

        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        StoredPayment payment = StoredPayment.cash(ids.newId(), ride, driverId, order, now);
        payments.insert(payment);
        boolean paid = rides.applySucceededPayment(
                ride.rideId(),
                new SucceededPayment(
                        payment.id(),
                        payment.amountXof(),
                        driverId,
                        order.occurredAt(),
                        PaymentView.forRideTopic(payment).toMessage()));
        if (!paid) {
            // Impossible tant que la course reste verrouillée par cette transaction : tout est annulé.
            throw new IllegalStateException("Course " + ride.rideId() + " non passée à PAYEE après l'encaissement.");
        }
        cashHandovers.recalculateAfterCashPayment(ride.shiftId());
        log.info(
                "Encaissement en espèces {} de la course {} par le chauffeur {} (service {}) : {} XOF pour {} XOF dus,"
                        + " écart : {}.",
                payment.id(),
                ride.rideId(),
                driverId,
                ride.shiftId(),
                payment.amountXof(),
                payment.amountDueXof(),
                payment.amountXof() != payment.amountDueXof() ? "oui" : "non");
        return PaymentView.of(payment, reader);
    }
}
