package sn.fidju.payment;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import sn.fidju.ride.RideQueries.ReceiptRide;
import sn.fidju.ride.RideQueries.Settlement;

/**
 * Reçu d'une course payée (schéma {@code Receipt} du contrat, L1-PAY-04), calculé à la lecture : aucune table de reçus.
 *
 * <p>Choix faits faute de règle écrite (questions ouvertes, à confirmer) :
 *
 * <ul>
 *   <li>{@code receiptNumber} : identifiant de la course (unique, attribué par le serveur, stable) ; le format du numéro
 *       reste à fixer ;
 *   <li>{@code issuedAt} : heure du paiement, stable d'une lecture à l'autre ;
 *   <li>course à montant dû nul, sans paiement : mode prévu à la commande, 0 payé ;
 *   <li>{@code vehicle} et {@code driverFirstName}, facultatifs au contrat, sont absents : la story ne les demande pas.
 * </ul>
 *
 * <p>Toujours {@code null} ou vide aujourd'hui : {@code promoCode} (codes promotionnels non codés),
 * {@code providerReference} (le cœur ne crée aucun paiement mobile en ligne et n'en enregistre aucune référence ; une
 * déclaration Wave par le QR fixe n'en a pas), {@code refunds} (remboursement, L1-PAY-03, non codé). Aucune donnée de
 * compte Wave, aucun motif d'écart. La ligne « Montant dû » (ADR 0023) n'a pas de champ au contrat : elle se déduit de
 * {@code announcedPriceXof - discountXof}, comparé à {@code amountPaidXof}.
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
record PaymentReceiptView(
        String receiptNumber,
        UUID rideId,
        Instant issuedAt,
        Instant startedAt,
        Instant completedAt,
        Instant paidAt,
        String pickupLabel,
        String dropoffLabel,
        long announcedPriceXof,
        String promoCode,
        long discountXof,
        long amountPaidXof,
        long refundedAmountXof,
        List<RefundLine> refunds,
        String currency,
        PaymentMethod paymentMethod,
        String providerReference) {

    static final String CURRENCY = "XOF";

    /**
     * Reçu de la course réglée.
     *
     * @param payment paiement qui a réglé la course, {@code null} pour une course à montant dû nul
     */
    static PaymentReceiptView of(ReceiptRide ride, StoredPayment payment) {
        Settlement settlement = Objects.requireNonNull(ride.settlement(), "Course PAYEE sans heure de paiement.");
        PaymentMethod method =
                payment != null ? payment.method() : PaymentMethod.valueOf(ride.paymentMethod());
        return new PaymentReceiptView(
                ride.rideId().toString(),
                ride.rideId(),
                settlement.paidAt(),
                ride.startedAt(),
                ride.completedAt(),
                settlement.paidAt(),
                ride.pickupLabel(),
                ride.dropoffLabel(),
                ride.announcedPriceXof(),
                null,
                ride.discountXof(),
                settlement.amountPaidXof(),
                0L,
                List.of(),
                CURRENCY,
                method,
                null);
    }

    /** Schéma {@code ReceiptRefund} : montant et date seulement. Aucun tant que L1-PAY-03 n'est pas codé. */
    record RefundLine(long amountXof, Instant refundedAt) {}

    /** Ne montre ni les lieux ni les montants. */
    @Override
    public String toString() {
        return "PaymentReceiptView[rideId=" + rideId + "]";
    }
}
