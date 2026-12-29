package sn.fidju.payment;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import sn.fidju.ride.RideQueries.ReceiptRide;

/**
 * Reçu d'une course payée (schéma {@code Receipt} du contrat, L1-PAY-04), composé du reçu enregistré
 * ({@link StoredReceipt} : montants, mode, heures de paiement et d'émission) et de la course (heures et libellés, lus
 * à chaque fois : {@code null} après anonymisation).
 *
 * <p>Choix faits faute de règle écrite (questions ouvertes, à confirmer) :
 *
 * <ul>
 *   <li>{@code receiptNumber} : identifiant de la course (unique, attribué par le serveur, stable) ; le format du numéro
 *       reste à fixer ;
 *   <li>{@code issuedAt} : enregistrement du reçu, stable d'une lecture à l'autre ;
 *   <li>course à montant dû nul, sans paiement : mode prévu à la commande, 0 payé ;
 *   <li>{@code vehicle} et {@code driverFirstName}, facultatifs au contrat, sont absents : la story ne les demande pas.
 * </ul>
 *
 * <p>Toujours {@code null} ou vide aujourd'hui : {@code promoCode} (codes promotionnels non codés),
 * {@code providerReference} (le cœur ne crée aucun paiement mobile en ligne et n'en enregistre aucune référence ; une
 * déclaration Wave par le QR fixe n'en a pas). Aucune donnée de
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
     * Reçu enregistré, complété par les heures et les libellés de la course, avec une ligne par remboursement réussi.
     */
    static PaymentReceiptView of(ReceiptRide ride, StoredReceipt receipt, List<StoredRefund> succeeded) {
        return new PaymentReceiptView(
                receipt.rideId().toString(),
                receipt.rideId(),
                receipt.issuedAt(),
                ride.startedAt(),
                ride.completedAt(),
                receipt.paidAt(),
                ride.pickupLabel(),
                ride.dropoffLabel(),
                receipt.announcedPriceXof(),
                null,
                receipt.discountXof(),
                receipt.amountPaidXof(),
                succeeded.stream().mapToLong(StoredRefund::amountXof).sum(),
                succeeded.stream()
                        .map(refund -> new RefundLine(refund.amountXof(), refund.completedAt()))
                        .toList(),
                CURRENCY,
                receipt.method(),
                null);
    }

    /** Schéma {@code ReceiptRefund} : montant et date seulement. */
    record RefundLine(long amountXof, Instant refundedAt) {}

    /** Ne montre ni les lieux ni les montants. */
    @Override
    public String toString() {
        return "PaymentReceiptView[rideId=" + rideId + "]";
    }
}
