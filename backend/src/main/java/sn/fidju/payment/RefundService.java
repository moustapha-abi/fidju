package sn.fidju.payment;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.ride.RidePaymentUpdates;
import sn.fidju.shared.IdGenerator;

/**
 * Remboursement d'un paiement ({@code createRefund}, {@code listRefunds}, L1-PAY-03, contrat 3.37.0 ;
 * {@code recordRefundOutcome}, contrat 3.38.0).
 *
 * <p>Trois temps pour un remboursement par le fournisseur : {@link #reserve} valide en base le remboursement
 * {@code PENDING} et sa réservation ; {@link #callProvider} appelle la passerelle hors de toute transaction, puis écrit
 * l'issue sous le verrou de la course. Un remboursement manuel est réussi dès {@link #reserve}. Ni le statut de la
 * course ni la remise de caisse ne changent (choix R4 A), et aucun message temps réel n'est émis ({@code websocket.md}).
 * Au passage à {@code SUCCEEDED}, la course porte le total remboursé et sa {@code revision} avance (L1-PAY-04).
 *
 * <p>Un remboursement {@code UNCONFIRMED} reste réservé. {@link #recordOutcome} le fait sortir de cet état quand le
 * support note l'issue. Le renvoi de la demande par le cœur n'est pas réalisé : rien ne renseigne encore
 * {@code supportCheckRequiredAt}, et l'alerte {@code REFUND_UNCONFIRMED} n'est pas levée.
 *
 * <p>Journaux applicatifs : identifiants, montant, mode et statut ; jamais le motif, le détail, le commentaire ni une
 * référence du fournisseur. Au journal d'audit, le motif est recopié à la création, le commentaire et la référence à la
 * saisie de l'issue.
 */
@Service
class RefundService {

    private static final Logger log = LoggerFactory.getLogger(RefundService.class);

    /** Causes d'échec, textes fixes en français (ADR 0057) ; leurs codes viennent avec le contrat 3.45.0. */
    static final String REFUSED_CAUSE = "Remboursement refusé par Wave.";

    static final String NOT_SENT_CAUSE = "La demande n'est pas partie chez Wave.";

    /** Code du contrat, traduit par le back-office (choix 149 A du product owner titulaire, 2 janvier 2027). */
    static final String SUPPORT_REPORTED_CAUSE = "SUPPORT_REPORTED";

    private final RidePaymentUpdates rides;
    private final PaymentRepository payments;
    private final RefundStore refunds;
    private final WaveRefundGateway wave;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate transaction;
    private final IdGenerator ids;
    private final Clock clock;

    RefundService(
            RidePaymentUpdates rides,
            PaymentRepository payments,
            RefundStore refunds,
            WaveRefundGateway wave,
            ApplicationEventPublisher events,
            PlatformTransactionManager transactionManager,
            IdGenerator ids,
            Clock clock) {
        this.rides = rides;
        this.payments = payments;
        this.refunds = refunds;
        this.wave = wave;
        this.events = events;
        this.transaction = new TransactionTemplate(transactionManager);
        this.ids = ids;
        this.clock = clock;
    }

    /**
     * Contrôle la demande et l'écrit, course verrouillée : deux demandes simultanées ne réussissent pas toutes les deux.
     *
     * @throws PaymentException {@code 404} paiement inconnu, puis les refus de {@link RefundRules#check}
     */
    @Transactional(propagation = Propagation.REQUIRED, noRollbackFor = PaymentException.class)
    public StoredRefund reserve(UUID actorUserId, String actorRole, RefundOrder order) {
        StoredPayment payment = lockedPayment(order.paymentId());
        RefundRules.check(payment, order, wave.isAvailable());

        boolean manual = order.mode() == RefundMode.MANUAL;
        Instant now = now();
        StoredRefund refund = new StoredRefund(
                ids.newId(),
                payment.id(),
                payment.rideId(),
                payment.method(),
                order.mode(),
                manual ? RefundStatus.SUCCEEDED : RefundStatus.PENDING,
                order.amountXof(),
                order.reason(),
                order.manualDetails(),
                null,
                null,
                null,
                manual,
                actorUserId,
                actorRole,
                now,
                manual ? now : null,
                null,
                null,
                null,
                null);
        refunds.insert(refund);
        refunds.moveAmounts(payment.id(), manual ? refund.amountXof() : 0, manual ? 0 : refund.amountXof());
        refunds.journal(ids.newId(), refund, refund.reason(), actorUserId, actorRole, now);
        if (manual) {
            publishSucceeded(refund, now);
        }
        log.info(
                "Remboursement {} du paiement {} (course {}) demandé par le compte {} : {} XOF, {}, {}.",
                refund.id(),
                refund.paymentId(),
                refund.rideId(),
                actorUserId,
                refund.amountXof(),
                refund.mode(),
                refund.status());
        return refund;
    }

    /**
     * Appelle la passerelle pour un remboursement {@code PENDING} validé en base, hors de toute transaction, puis écrit
     * l'issue.
     *
     * @return le remboursement dans l'état connu à la fin de l'appel
     */
    @Transactional(propagation = Propagation.NEVER)
    public StoredRefund callProvider(StoredRefund refund) {
        String session = payments.findById(refund.paymentId()).orElseThrow().providerReference();
        WaveRefundGateway.Outcome outcome;
        try {
            outcome = wave.refund(refund.id(), session);
        } catch (RuntimeException e) {
            // Ni le message ni la pile : ils peuvent reprendre la réponse du fournisseur.
            log.warn("Remboursement {} : appel interrompu ({}).", refund.id(), e.getClass().getSimpleName());
            outcome = new WaveRefundGateway.Outcome.Unknown(RefundUnconfirmedReason.CALL_INTERRUPTED);
        }
        WaveRefundGateway.Outcome result = outcome;
        return transaction.execute(status -> conclude(refund.id(), refund.paymentId(), result));
    }

    /** Écrit l'issue sous le verrou de la course ; un remboursement déjà conclu ne change plus. */
    private StoredRefund conclude(UUID refundId, UUID paymentId, WaveRefundGateway.Outcome outcome) {
        lockedPayment(paymentId);
        StoredRefund current = refunds.findById(refundId).orElseThrow();
        if (current.status() != RefundStatus.PENDING && current.status() != RefundStatus.UNCONFIRMED) {
            // Réponse arrivée après une autre issue (saisie du support comprise) : elle ne change rien.
            log.info("Remboursement {} déjà {} : réponse du fournisseur sans effet.", refundId, current.status());
            return current;
        }
        Instant now = now();
        StoredRefund next = switch (outcome) {
            case WaveRefundGateway.Outcome.Succeeded succeeded -> current.resolved(
                    RefundStatus.SUCCEEDED, succeeded.providerReference(), null, null, now);
            case WaveRefundGateway.Outcome.Refused refused -> current.resolved(
                    RefundStatus.FAILED, null, REFUSED_CAUSE, null, now);
            case WaveRefundGateway.Outcome.NotSent notSent -> current.resolved(
                    RefundStatus.FAILED, null, NOT_SENT_CAUSE, null, now);
            case WaveRefundGateway.Outcome.Deferred deferred -> current.resolved(
                    current.status(), null, null, current.unconfirmedReason(), null);
            case WaveRefundGateway.Outcome.Unknown unknown -> current.resolved(
                    RefundStatus.UNCONFIRMED, null, null, unknown.reason(), null);
        };
        refunds.saveOutcome(next);
        if (next.status() == current.status()) {
            return next;
        }
        applyConclusion(next, now);
        refunds.journal(ids.newId(), next, null, null, null, now);
        log.info("Remboursement {} du paiement {} : {}.", next.id(), paymentId, next.status());
        return next;
    }

    /**
     * Sortie de la réservation d'un remboursement qui vient de changer de statut : montant remboursé et
     * {@link RefundSucceeded}, ou réservation libérée. Sans effet tant qu'il n'est pas conclu.
     */
    private void applyConclusion(StoredRefund refund, Instant now) {
        if (refund.status() == RefundStatus.SUCCEEDED) {
            refunds.moveAmounts(refund.paymentId(), refund.amountXof(), -refund.amountXof());
            publishSucceeded(refund, now);
        } else if (refund.status() == RefundStatus.FAILED) {
            refunds.moveAmounts(refund.paymentId(), 0, -refund.amountXof());
        }
    }

    /**
     * Note l'issue constatée par le support auprès de Wave ({@code recordRefundOutcome}), course verrouillée comme pour
     * une réponse du fournisseur : la première des deux qui arrive l'emporte. Aucun appel à Wave.
     *
     * @throws PaymentException {@code 404} remboursement inconnu, puis les refus de {@link RefundRules#checkOutcome}
     */
    @Transactional(propagation = Propagation.REQUIRED, noRollbackFor = PaymentException.class)
    public StoredRefund recordOutcome(UUID actorUserId, String actorRole, RefundOutcomeOrder order) {
        UUID paymentId = refunds.findById(order.refundId())
                .orElseThrow(PaymentException::refundNotFound)
                .paymentId();
        lockedPayment(paymentId);
        StoredRefund current = refunds.findById(order.refundId()).orElseThrow(PaymentException::refundNotFound);
        RefundRules.checkOutcome(current, order);

        Instant now = now();
        boolean done = order.outcome() == RefundRecordedOutcome.SUCCEEDED;
        StoredRefund next = current.recorded(
                done ? RefundStatus.SUCCEEDED : RefundStatus.FAILED,
                order.providerReference(),
                done ? null : SUPPORT_REPORTED_CAUSE,
                actorUserId,
                actorRole,
                order.comment(),
                now);
        refunds.saveOutcome(next);
        applyConclusion(next, now);
        refunds.journalOutcome(ids.newId(), next, current.unconfirmedReason());
        log.info(
                "Remboursement {} du paiement {} (course {}) : issue {} notée par le compte {}.",
                next.id(),
                paymentId,
                next.rideId(),
                next.status(),
                actorUserId);
        return next;
    }

    /**
     * Reprise du cœur : une demande dont l'appel au fournisseur n'a pas abouti passe {@code UNCONFIRMED}, réservation
     * gardée.
     */
    @Transactional
    public void interruptUnanswered() {
        Instant now = now();
        for (StoredRefund refund : refunds.interruptUnanswered()) {
            refunds.journal(ids.newId(), refund, null, null, null, now);
            log.warn("Remboursement {} : appel sans réponse avant la reprise, à vérifier.", refund.id());
        }
    }

    /** Page des remboursements, du plus récent au plus ancien ({@code listRefunds}). */
    @Transactional(readOnly = true)
    public RefundPage list(
            PaymentReader reader,
            UUID rideId,
            RefundStatus status,
            Instant from,
            Instant to,
            String cursor,
            Integer limit) {
        int size = PaymentRules.pageLimit(limit);
        RefundCursor.Position after = RefundCursor.read(cursor);
        List<StoredRefund> read = refunds.find(
                rideId, status, PaymentRules.truncated(from), PaymentRules.truncated(to), after, size + 1);
        boolean more = read.size() > size;
        List<StoredRefund> served = more ? read.subList(0, size) : read;
        String next = null;
        if (more) {
            StoredRefund last = served.get(served.size() - 1);
            next = RefundCursor.of(new RefundCursor.Position(last.createdAt(), last.id()));
        }
        if (reader.isSupport()) {
            log.info(
                    "Accès du support {} aux remboursements : {} servi(s) {}.",
                    reader.userId(),
                    served.size(),
                    served.stream().map(StoredRefund::id).toList());
        }
        return new RefundPage(served.stream().map(RefundView::of).toList(), next);
    }

    /** Schéma {@code RefundPage}. */
    record RefundPage(List<RefundView> items, @JsonInclude(JsonInclude.Include.ALWAYS) String nextCursor) {}

    /** Paiement relu sous le verrou de sa course, comme toute écriture d'un paiement. */
    private StoredPayment lockedPayment(UUID paymentId) {
        StoredPayment found = payments.findById(paymentId).orElseThrow(PaymentException::paymentNotFound);
        rides.lockForPayment(found.rideId()).orElseThrow(PaymentException::paymentNotFound);
        return payments.findById(paymentId).orElseThrow(PaymentException::paymentNotFound);
    }

    /**
     * Remboursement réussi, cumuls du paiement déjà à jour : porte le total sur la course (même transaction, course
     * verrouillée) puis publie {@link RefundSucceeded}.
     */
    private void publishSucceeded(StoredRefund refund, Instant now) {
        StoredPayment payment = payments.findById(refund.paymentId()).orElseThrow();
        rides.applyRefundedAmount(refund.rideId(), payment.id(), payment.refundedAmountXof());
        events.publishEvent(new RefundSucceeded(
                refund.id(), refund.paymentId(), refund.rideId(), refund.amountXof(), refund.completedAt(), now));
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
