package sn.fidju.ride;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Lecture et mise à jour d'une course par le module {@code payment} ({@code docs/conception/evenements-modules.md},
 * section 3.6 : {@code RidePaymentUpdates}), dans la transaction du paiement : la course passe à {@code PAYEE} dans la
 * même transaction que l'écriture du paiement réussi (section 3.8). Pour l'instant, l'encaissement en espèces
 * (L1-PAY-01) ; les paiements mobiles et leurs changements de statut viendront avec L1-PAY-02.
 */
public interface RidePaymentUpdates {

    /**
     * Course à payer, lue et verrouillée jusqu'à la fin de la transaction en cours ({@code SELECT ... FOR UPDATE}) :
     * deux encaissements simultanés de la même course passent l'un après l'autre, et le second voit la course
     * {@code PAYEE}. Exige une transaction en cours.
     *
     * @return la course, ou vide si elle est inconnue
     */
    Optional<PayableRide> lockForPayment(UUID rideId);

    /**
     * Enregistre un paiement réussi sur la course : si elle est {@code TERMINEE}, elle passe à {@code PAYEE}, son prix
     * final prend le montant payé, son dernier paiement et l'heure du paiement sont fixés ; {@code version} et
     * {@code revision} avancent de 1 ; la transition est écrite dans le journal des événements de course avec son auteur
     * et publiée ({@link RideStatusChanged}). Quand la course passe à {@code PAYEE}, le message {@code PAYMENT_RECEIVED}
     * du statut de la course ({@code docs/api/websocket.md}, section 3.4) est préparé avec {@link
     * SucceededPayment#message()}, avant le {@code RIDE_STATUS_CHANGED} vers {@code PAYEE}, à la même révision de
     * course ; il part après validation de la transaction. Une course qui n'est pas {@code TERMINEE} ne change pas et
     * n'émet rien (confirmation tardive sur une course déjà {@code PAYEE}). Exige une transaction en cours.
     *
     * @return vrai si la course est passée à {@code PAYEE}
     */
    boolean applySucceededPayment(UUID rideId, SucceededPayment payment);

    /**
     * Course vue par le module {@code payment} : ce qu'il faut pour décider d'un encaissement. Aucune position ni donnée
     * personnelle.
     *
     * @param driverId chauffeur attribué, {@code null} avant l'attribution
     * @param vehicleId véhicule du service du chauffeur attribué, {@code null} avant l'attribution
     * @param shiftId service du chauffeur attribué, {@code null} avant l'attribution
     * @param announcedPriceXof prix annoncé, fixé à la création (ADR 0007)
     * @param amountDueXof montant dû : prix annoncé moins la réduction (ADR 0013)
     */
    record PayableRide(
            UUID rideId,
            RideStatus status,
            UUID driverId,
            UUID vehicleId,
            UUID shiftId,
            long announcedPriceXof,
            long amountDueXof) {

        public PayableRide {
            Objects.requireNonNull(rideId, "rideId");
            Objects.requireNonNull(status, "status");
        }
    }

    /**
     * Paiement réussi à enregistrer sur la course.
     *
     * @param paymentId paiement réussi, qui devient le dernier paiement de la course
     * @param amountXof montant payé, qui devient le prix final de la course ({@code Ride.finalPriceXof})
     * @param recordedByDriverId chauffeur auteur de l'encaissement, auteur de la transition dans le journal ;
     *     {@code null} pour une action du système (notification d'un fournisseur, à venir)
     * @param occurredAt heure du geste sur l'appareil, si l'action a été mise en file ; information seulement, jamais un
     *     motif de refus (ADR 0015, point 6)
     * @param message le paiement dans sa forme du sujet de la course, dont le module Courses construit {@code
     *     data.payment} de {@code PAYMENT_RECEIVED} ({@code evenements-modules.md}, section 3.6)
     */
    record SucceededPayment(
            UUID paymentId, long amountXof, UUID recordedByDriverId, Instant occurredAt, PaymentMessage message) {

        public SucceededPayment {
            Objects.requireNonNull(paymentId, "paymentId");
            Objects.requireNonNull(message, "message");
            if (amountXof < 0) {
                throw new IllegalArgumentException("Montant payé négatif.");
            }
        }

        /** Identifiant, montant et message restreint seulement. */
        @Override
        public String toString() {
            return "SucceededPayment[paymentId=" + paymentId + ", amountXof=" + amountXof + ", message=" + message + "]";
        }
    }

    /**
     * Objet {@code Payment} du contrat ({@code data.payment} de {@code PAYMENT_RECEIVED}), tel que le module {@code
     * payment} le donne au sujet de la course : jamais de motif d'écart ({@code discrepancyReason}) ni de lien de
     * paiement ({@code checkoutUrl}), quel que soit l'abonné (arbitrage du 6 novembre 2026, question 40). Les clés
     * nulles sont écrites.
     *
     * @param method {@code CASH}, {@code WAVE} ou {@code ORANGE_MONEY}
     * @param status statut du contrat ({@code SUCCEEDED})
     * @param revision révision propre au paiement
     * @param recordedBy auteur de l'encaissement, {@code null} pour une action du système
     */
    record PaymentMessage(
            UUID id,
            UUID rideId,
            String method,
            String status,
            long revision,
            long amountXof,
            Long announcedPriceXof,
            Long amountDueXof,
            long refundedAmountXof,
            long pendingRefundAmountXof,
            String providerReference,
            Instant expiresAt,
            String failureReason,
            Author recordedBy,
            Instant createdAt,
            Instant completedAt) {

        public PaymentMessage {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(rideId, "rideId");
        }

        /**
         * Le même paiement vu par le passager de la course : l'identifiant du compte de l'auteur de l'encaissement (le
         * chauffeur) en est retiré, le rôle reste ; même minimisation que le journal des événements de la course,
         * dont le passager ne reçoit aucun identifiant de compte auteur ({@code RideReader#seesActorAccounts}).
         */
        PaymentMessage forPassenger() {
            return recordedBy == null
                    ? this
                    : new PaymentMessage(
                            id,
                            rideId,
                            method,
                            status,
                            revision,
                            amountXof,
                            announcedPriceXof,
                            amountDueXof,
                            refundedAmountXof,
                            pendingRefundAmountXof,
                            providerReference,
                            expiresAt,
                            failureReason,
                            new Author(null, recordedBy.role(), recordedBy.displayName()),
                            createdAt,
                            completedAt);
        }

        /** Identifiants, méthode, statut, révision et montant seulement : ni référence fournisseur, ni auteur. */
        @Override
        public String toString() {
            return "PaymentMessage[id=" + id + ", rideId=" + rideId + ", method=" + method + ", status=" + status
                    + ", revision=" + revision + ", amountXof=" + amountXof + "]";
        }

        /** Schéma {@code Actor} : {@code displayName} est {@code null} (le cœur ne connaît pas les noms). */
        public record Author(UUID userId, String role, String displayName) {

            /** Rôle seulement : ni compte, ni nom. */
            @Override
            public String toString() {
                return "Author[role=" + role + "]";
            }
        }
    }
}
