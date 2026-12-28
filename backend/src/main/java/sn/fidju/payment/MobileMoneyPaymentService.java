package sn.fidju.payment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.ride.RidePaymentUpdates;
import sn.fidju.ride.RidePaymentUpdates.PayableRide;
import sn.fidju.ride.RideQueries;
import sn.fidju.ride.RideStatus;
import sn.fidju.shared.IdGenerator;

/**
 * Paiement Wave en ligne lancé par le passager après la course ({@code initiateMobileMoneyPayment}, L1-PAY-02,
 * ADR 0009). Le paiement reste {@code PENDING} : sa confirmation par la notification serveur de Wave
 * ({@code receiveWaveWebhook}) n'est pas encore réalisée.
 *
 * <p>Comme pour l'encaissement, une transaction en cours est exigée (celle de {@link PaymentIdempotency}). Un refus
 * ({@link PaymentException}) est mémorisé ; une erreur du fournisseur ({@link PaymentProviderException}) annule tout,
 * rien n'est écrit ni mémorisé. Aucune règle n'est posée sur l'échéance du délai d'attente : la demande est acceptée sur
 * toute course {@code TERMINEE} (le cas d'une course sans échéance est la question 59 du contrat).
 */
@Service
class MobileMoneyPaymentService {

    private static final Logger log = LoggerFactory.getLogger(MobileMoneyPaymentService.class);

    private static final String CHECKOUT_URL = "checkoutUrl";

    private final RidePaymentUpdates rides;
    private final RideQueries rideQueries;
    private final PaymentRepository payments;
    private final WaveCheckoutGateway wave;
    private final IdGenerator ids;
    private final Clock clock;
    private final Duration defaultSessionTtl;

    MobileMoneyPaymentService(
            RidePaymentUpdates rides,
            RideQueries rideQueries,
            PaymentRepository payments,
            WaveCheckoutGateway wave,
            IdGenerator ids,
            Clock clock,
            WaveCheckoutProperties waveProperties) {
        this.rides = rides;
        this.rideQueries = rideQueries;
        this.payments = payments;
        this.wave = wave;
        this.ids = ids;
        this.clock = clock;
        this.defaultSessionTtl = waveProperties.defaultSessionTtl();
    }

    /**
     * Dans cet ordre : course verrouillée ; course inconnue ou d'un autre passager, {@code 404 RESOURCE_NOT_FOUND} ;
     * déjà {@code PAYEE}, {@code 409 PAYMENT_ALREADY_COMPLETED} ; autre statut que {@code TERMINEE},
     * {@code 409 PAYMENT_NOT_ALLOWED_IN_STATUS}, comme pour un montant dû nul ou négatif ; Orange Money (lot 2) ou Wave non configuré,
     * {@code 422 PAYMENT_PROVIDER_NOT_AVAILABLE} ; paiement en ligne en attente dont la session n'est pas expirée,
     * {@code 409 PAYMENT_IN_PROGRESS} (une session expirée passe {@code EXPIRED}) ; session créée chez Wave pour le
     * montant dû de la course ; paiement {@code PENDING} écrit et course mise à jour.
     */
    @Transactional(propagation = Propagation.MANDATORY, noRollbackFor = PaymentException.class)
    public PaymentView initiate(PaymentReader passenger, MobileMoneyPaymentOrder order) {
        PayableRide ride = rides.lockForPayment(order.rideId())
                .filter(found -> rideQueries
                        .findParties(found.rideId())
                        .filter(parties -> passenger.userId().equals(parties.passengerId()))
                        .isPresent())
                .orElseThrow(PaymentException::rideNotFound);
        if (ride.status() == RideStatus.PAYEE) {
            throw new PaymentException(PaymentErrorCode.PAYMENT_ALREADY_COMPLETED, "La course est déjà payée.");
        }
        if (!PaymentRules.isPayable(ride.status())) {
            throw new PaymentException(
                    PaymentErrorCode.PAYMENT_NOT_ALLOWED_IN_STATUS,
                    "La course n'est pas terminée : elle ne peut pas encore être payée.");
        }
        if (ride.amountDueXof() <= 0) {
            throw new PaymentException(
                    PaymentErrorCode.PAYMENT_NOT_ALLOWED_IN_STATUS, "Cette course n'a rien à payer.");
        }
        if (order.provider() != PaymentMethod.WAVE || !wave.isAvailable()) {
            throw new PaymentException(
                    PaymentErrorCode.PAYMENT_PROVIDER_NOT_AVAILABLE, "Ce moyen de paiement n'est pas ouvert.");
        }

        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        Optional<StoredPayment> pending = payments.findPendingOnlineOfRide(ride.rideId());
        if (pending.isPresent() && !PaymentRules.isSessionExpired(pending.get().expiresAt(), now)) {
            throw new PaymentException(
                    PaymentErrorCode.PAYMENT_IN_PROGRESS, "Un paiement de cette course est déjà en attente.");
        }

        UUID paymentId = ids.newId();
        WaveCheckoutGateway.Session session = createSession(paymentId, ride);
        List<StoredPayment> expired = pending.map(previous -> List.of(payments.expire(previous)))
                .orElse(List.of());
        StoredPayment payment = StoredPayment.waveCheckout(
                paymentId,
                ride,
                session,
                PaymentRules.sessionExpiry(session.expiresAt(), now, defaultSessionTtl),
                now);
        payments.insert(payment);
        rides.applyPendingPayment(
                ride.rideId(),
                PaymentView.forRideTopic(payment).toMessage(),
                expired.stream()
                        .map(previous -> PaymentView.forRideTopic(previous).toMessage())
                        .toList());
        log.info(
                "Paiement Wave {} de la course {} demandé : {} XOF.", payment.id(), ride.rideId(), payment.amountXof());
        return PaymentView.of(payment, passenger);
    }

    /** Réponse à mémoriser : le lien de paiement n'est pas conservé avec la clé d'idempotence. */
    public JsonNode withoutCheckoutUrl(JsonNode response) {
        if (response instanceof ObjectNode payment && payment.has(CHECKOUT_URL)) {
            payment.putNull(CHECKOUT_URL);
        }
        return response;
    }

    /**
     * Réponse rejouée : le lien est celui du paiement tel qu'il est enregistré au moment du rejeu, {@code null} s'il
     * n'est plus {@code PENDING} (espèces, déclaration par le QR fixe, expiration).
     */
    public JsonNode withCurrentCheckoutUrl(JsonNode response) {
        if (response instanceof ObjectNode payment && payment.has(CHECKOUT_URL)) {
            payment.put(
                    CHECKOUT_URL,
                    payments.findById(UUID.fromString(payment.path("id").asText()))
                            .map(StoredPayment::checkoutUrl)
                            .orElse(null));
        }
        return response;
    }

    private WaveCheckoutGateway.Session createSession(UUID paymentId, PayableRide ride) {
        try {
            return wave.createSession(paymentId, ride.amountDueXof());
        } catch (PaymentProviderException e) {
            log.warn("Session Wave non créée (paiement {}, course {}) : {}.", paymentId, ride.rideId(), e.getMessage());
            throw e;
        }
    }
}
