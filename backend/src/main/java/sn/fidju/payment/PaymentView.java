package sn.fidju.payment;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.Instant;
import java.util.UUID;

/**
 * Schéma {@code Payment} du contrat. Champs sans source dans cette partie : {@code refundedAmountXof} et
 * {@code pendingRefundAmountXof} valent 0 (remboursements, L1-PAY-03) ; {@code providerReference},
 * {@code checkoutUrl}, {@code expiresAt} et {@code failureReason} sont {@code null} (paiement mobile, L1-PAY-02) ;
 * {@code recordedBy.displayName} est {@code null}, comme les autres auteurs servis par le cœur.
 *
 * <p><strong>Motif d'écart</strong> ({@code discrepancyReason}, question 40, contrat 3.5.0) : porté par
 * {@link #discrepancy()}, écrit à plat dans le JSON. Quand {@code discrepancy} est {@code null}, la clé
 * {@code discrepancyReason} n'est pas écrite (champ absent, comme {@code averageRating} dans {@code listDrivers}) ;
 * sinon elle est écrite, à {@code null} si le chauffeur n'a saisi aucun motif. Deux formes seulement :
 * {@link #of(StoredPayment, PaymentReader)} pour une réponse REST, motif rendu selon
 * {@link PaymentReader#seesDiscrepancyReason} ; {@link #forRideTopic(StoredPayment)} pour {@code data.payment} des
 * messages du sujet de la course ({@code PAYMENT_RECEIVED}, {@code PAYMENT_STATUS_CHANGED}), jamais de motif, quel que
 * soit l'abonné.
 *
 * <p>Le motif d'écart est un texte libre : {@link #toString()} ne le montre pas.
 */
record PaymentView(
        UUID id,
        UUID rideId,
        PaymentMethod method,
        PaymentStatus status,
        long revision,
        long amountXof,
        Long announcedPriceXof,
        Long amountDueXof,
        long refundedAmountXof,
        long pendingRefundAmountXof,
        @JsonUnwrapped Discrepancy discrepancy,
        String providerReference,
        String checkoutUrl,
        Instant expiresAt,
        String failureReason,
        ActorView recordedBy,
        Instant createdAt,
        Instant completedAt) {

    /** Schéma {@code Actor} : auteur d'une action. */
    record ActorView(UUID userId, String role, String displayName) {}

    /**
     * Motif d'écart rendu au lecteur : la clé {@code discrepancyReason} est toujours écrite, à {@code null} sans motif.
     */
    record Discrepancy(@JsonInclude(JsonInclude.Include.ALWAYS) String discrepancyReason) {

        @Override
        public String toString() {
            return "Discrepancy[" + (discrepancyReason == null ? "absent" : "masqué") + "]";
        }
    }

    /**
     * Paiement rendu par une réponse REST à cet appelant : motif d'écart renseigné seulement pour le chauffeur auteur de
     * l'encaissement, le gestionnaire de flotte et l'administrateur ({@link PaymentReader#seesDiscrepancyReason}), absent
     * pour tout autre lecteur.
     */
    static PaymentView of(StoredPayment payment, PaymentReader reader) {
        return of(payment, reader.seesDiscrepancyReason(payment));
    }

    /**
     * Paiement de {@code data.payment} des messages du sujet de la course ({@code /topic/rides/{rideId}/status} :
     * {@code PAYMENT_RECEIVED}, {@code PAYMENT_STATUS_CHANGED}, {@code docs/api/websocket.md}, section 3.4) : jamais de
     * motif d'écart, quel que soit l'abonné. Aucun message n'est encore publié ; leur futur émetteur part de cette forme.
     */
    static PaymentView forRideTopic(StoredPayment payment) {
        return of(payment, false);
    }

    private static PaymentView of(StoredPayment payment, boolean withReason) {
        return new PaymentView(
                payment.id(),
                payment.rideId(),
                payment.method(),
                payment.status(),
                payment.revision(),
                payment.amountXof(),
                payment.announcedPriceXof(),
                payment.amountDueXof(),
                0L,
                0L,
                withReason ? new Discrepancy(payment.discrepancyReason()) : null,
                null,
                null,
                null,
                null,
                payment.recordedByRole() == null
                        ? null
                        : new ActorView(payment.recordedByUserId(), payment.recordedByRole(), null),
                payment.createdAt(),
                payment.completedAt());
    }

    @Override
    public String toString() {
        return "Payment[id=" + id + ", rideId=" + rideId + ", method=" + method + ", status=" + status + ", revision="
                + revision + ", motif masqué]";
    }
}
