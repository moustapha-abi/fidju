package sn.fidju.payment;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.Instant;
import java.util.UUID;
import sn.fidju.ride.RidePaymentUpdates;

/**
 * Schéma {@code Payment} du contrat. {@code refundedAmountXof} et
 * {@code pendingRefundAmountXof} sont les cumuls des remboursements (L1-PAY-03) ; {@code failureReason} est la cause
 * normalisée de l'échec, {@code null} hors d'un paiement {@code FAILED} ; {@code providerReference}, {@code checkoutUrl} et
 * {@code expiresAt} ne sont renseignés que pour un paiement en ligne ;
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
 * <p><strong>Lien de paiement</strong> ({@code checkoutUrl}) : porté par {@link #checkout()}, écrit à plat de la même
 * façon. Une réponse REST écrit toujours la clé ({@code null} hors d'un paiement en ligne {@code PENDING}) ; la
 * forme des messages du sujet de la course ne l'écrit jamais : {@code data.payment} est « sans {@code checkoutUrl} ni
 * {@code discrepancyReason} » ({@code docs/api/websocket.md}, section 3.4).
 *
 * <p>Le motif d'écart est un texte libre : {@link #toString()} ne le montre pas.
 */
record PaymentView(
        UUID id,
        UUID rideId,
        PaymentMethod method,
        PaymentChannel channel,
        PaymentStatus status,
        long revision,
        long amountXof,
        Long announcedPriceXof,
        Long amountDueXof,
        long refundedAmountXof,
        long pendingRefundAmountXof,
        @JsonUnwrapped Discrepancy discrepancy,
        String providerReference,
        @JsonUnwrapped Checkout checkout,
        Instant expiresAt,
        PaymentFailureReason failureReason,
        ActorView recordedBy,
        VehicleView vehicle,
        Instant declaredAt,
        Instant createdAt,
        Instant completedAt) {

    /** Schéma {@code VehicleSummary} : véhicule d'une déclaration par le QR fixe du marchand. */
    record VehicleView(UUID id, String plateNumber, String fleetNumber) {}

    /**
     * Schéma {@code Actor} : auteur d'une action. {@code userId} est absent (clé non écrite) pour un auteur passager vu
     * du chauffeur (ADR 0069).
     */
    record ActorView(@JsonInclude(JsonInclude.Include.NON_NULL) UUID userId, String role, String displayName) {}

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
     * Lien de paiement d'une réponse REST : la clé {@code checkoutUrl} est toujours écrite, à {@code null} sans lien.
     */
    record Checkout(@JsonInclude(JsonInclude.Include.ALWAYS) String checkoutUrl) {}

    /**
     * Paiement rendu par une réponse REST à cet appelant : motif d'écart renseigné seulement pour le chauffeur auteur de
     * l'encaissement, le gestionnaire de flotte et l'administrateur ({@link PaymentReader#seesDiscrepancyReason}), absent
     * pour tout autre lecteur.
     */
    static PaymentView of(StoredPayment payment, PaymentReader reader) {
        return of(payment, reader.seesDiscrepancyReason(payment), true, reader.hidesPassengerAccount());
    }

    /**
     * Paiement de {@code data.payment} des messages du sujet de la course ({@code /topic/rides/{rideId}/status} :
     * {@code PAYMENT_RECEIVED}, {@code PAYMENT_STATUS_CHANGED}, {@code docs/api/websocket.md}, section 3.4) : jamais de
     * motif d'écart ni lien de paiement (clés {@code discrepancyReason} et {@code checkoutUrl} absentes), quel que soit
     * l'abonné. {@code PAYMENT_RECEIVED} la publie ({@link #toMessage()}) ; {@code PAYMENT_STATUS_CHANGED} (paiement Wave en attente annulé) la publie aussi.
     */
    static PaymentView forRideTopic(StoredPayment payment) {
        return of(payment, false, false);
    }

    private static PaymentView of(StoredPayment payment, boolean withReason, boolean withCheckout) {
        return of(payment, withReason, withCheckout, false);
    }

    /**
     * @param hidePassengerAccount vue du chauffeur : le compte d'un auteur de rôle {@code PASSENGER} est masqué, clé
     *     {@code recordedBy.userId} absente (ADR 0069, décision 3)
     */
    private static PaymentView of(
            StoredPayment payment, boolean withReason, boolean withCheckout, boolean hidePassengerAccount) {
        return new PaymentView(
                payment.id(),
                payment.rideId(),
                payment.method(),
                payment.channel(),
                payment.status(),
                payment.revision(),
                payment.amountXof(),
                payment.announcedPriceXof(),
                payment.amountDueXof(),
                payment.refundedAmountXof(),
                payment.pendingRefundAmountXof(),
                withReason ? new Discrepancy(payment.discrepancyReason()) : null,
                payment.providerReference(),
                withCheckout ? new Checkout(payment.checkoutUrl()) : null,
                payment.expiresAt(),
                payment.failureReason(),
                payment.recordedByRole() == null
                        ? null
                        : new ActorView(
                                hidePassengerAccount && PaymentReader.PASSENGER_ROLE.equals(payment.recordedByRole())
                                        ? null
                                        : payment.recordedByUserId(),
                                payment.recordedByRole(),
                                null),
                payment.vehicleId() == null
                        ? null
                        : new VehicleView(payment.vehicleId(), payment.vehiclePlateNumber(), payment.vehicleFleetNumber()),
                payment.channel() == PaymentChannel.MERCHANT_QR_DECLARATION ? payment.occurredAt() : null,
                payment.createdAt(),
                payment.completedAt());
    }

    /**
     * Cette vue pour le module Courses ({@link RidePaymentUpdates.PaymentMessage}) : mêmes champs et mêmes valeurs
     * qu'écrits dans {@code data.payment} ; aucun type de ce module ne traverse la frontière. À appeler sur la forme
     * {@link #forRideTopic} : le motif d'écart et le lien ne sont jamais copiés.
     */
    RidePaymentUpdates.PaymentMessage toMessage() {
        return new RidePaymentUpdates.PaymentMessage(
                id,
                rideId,
                method.name(),
                channel.name(),
                status.name(),
                revision,
                amountXof,
                announcedPriceXof,
                amountDueXof,
                refundedAmountXof,
                pendingRefundAmountXof,
                providerReference,
                expiresAt,
                failureReason == null ? null : failureReason.name(),
                recordedBy == null
                        ? null
                        : new RidePaymentUpdates.PaymentMessage.Author(
                                recordedBy.userId(), recordedBy.role(), recordedBy.displayName()),
                vehicle == null
                        ? null
                        : new RidePaymentUpdates.PaymentVehicle(
                                vehicle.id(), vehicle.plateNumber(), vehicle.fleetNumber()),
                declaredAt,
                createdAt,
                completedAt);
    }

    @Override
    public String toString() {
        return "Payment[id=" + id + ", rideId=" + rideId + ", method=" + method + ", status=" + status + ", revision="
                + revision + ", motif masqué]";
    }
}
