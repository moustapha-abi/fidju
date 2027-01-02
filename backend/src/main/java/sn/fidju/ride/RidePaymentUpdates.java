package sn.fidju.ride;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Lecture et mise à jour d'une course par le module {@code payment} ({@code docs/conception/evenements-modules.md},
 * section 3.6 : {@code RidePaymentUpdates}), dans la transaction du paiement : la course passe à {@code PAYEE} dans la
 * même transaction que l'écriture du paiement réussi (section 3.8). Pour l'instant, l'encaissement en espèces
 * (L1-PAY-01), demande de paiement mobile et résultats de la notification du fournisseur (L1-PAY-02).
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
     * Nouvelle tentative de paiement mobile d'une course {@code TERMINEE}, écrite par le module {@code payment} : elle
     * devient le dernier paiement de la course, {@code paymentStatus} vaut {@code PENDING} et {@code revision} avance
     * de 1 ({@code version} ne change pas : aucune transition). {@code PAYMENT_STATUS_CHANGED} est publié pour chaque
     * paiement expiré, puis pour le nouveau, à cette révision, après validation de la transaction. La course doit être
     * verrouillée par l'appelant ({@link #lockForPayment}).
     *
     * @param pending paiement {@code PENDING} créé, sans lien de paiement
     * @param expired paiements en attente que cette tentative vient de passer à {@code EXPIRED}
     * @throws IllegalStateException si la course n'est pas {@code TERMINEE}
     */
    void applyPendingPayment(UUID rideId, PaymentMessage pending, List<PaymentMessage> expired);

    /**
     * Changement de statut d'un paiement existant qui ne fait pas passer la course à {@code PAYEE} (échec notifié par le
     * fournisseur, confirmation tardive sur une course déjà payée) : si la course est {@code TERMINEE} et que ce
     * paiement est son dernier, {@code paymentStatus} prend son statut et {@code revision} avance de 1 ; sinon la course
     * ne change pas. Dans les deux cas {@code PAYMENT_STATUS_CHANGED} est publié après validation de la transaction. La
     * course doit être verrouillée par l'appelant ({@link #lockForPayment}).
     */
    void applyPaymentStatus(UUID rideId, PaymentMessage payment);

    /**
     * Total des remboursements réussis d'un paiement ({@code Ride.refundedAmountXof}, L1-PAY-04, contrat 3.39.0),
     * appelé dans la transaction qui fait passer un remboursement à {@code SUCCEEDED}. Appliqué seulement si {@code
     * paymentId} est le paiement qui a fait passer la course à {@code PAYEE} : {@code revision} avance de 1, sans changer
     * {@code version} ni le statut, sans ligne dans les événements de course et sans message temps réel. Un total déjà
     * appliqué ne change rien. La course doit être verrouillée par l'appelant ({@link #lockForPayment}).
     *
     * @param refundedAmountXof nouveau total, et non le montant du seul remboursement
     */
    void applyRefundedAmount(UUID rideId, UUID paymentId, long refundedAmountXof);

    /**
     * Course vue par le module {@code payment} : ce qu'il faut pour décider d'un encaissement. Aucune position ni donnée
     * personnelle.
     *
     * @param driverId chauffeur attribué, {@code null} avant l'attribution
     * @param vehicleId véhicule du service du chauffeur attribué, {@code null} avant l'attribution
     * @param shiftId service du chauffeur attribué, {@code null} avant l'attribution
     * @param announcedPriceXof prix annoncé, fixé à la création (ADR 0007)
     * @param amountDueXof montant dû : prix annoncé moins la réduction (ADR 0013)
     * @param vehicle véhicule de la course tel que {@code Ride.vehicle} le rend (immatriculation et numéro de flotte),
     *     {@code null} avant l'attribution
     */
    record PayableRide(
            UUID rideId,
            RideStatus status,
            UUID driverId,
            UUID vehicleId,
            UUID shiftId,
            long announcedPriceXof,
            long amountDueXof,
            PaymentVehicle vehicle) {

        public PayableRide {
            Objects.requireNonNull(rideId, "rideId");
            Objects.requireNonNull(status, "status");
        }

        /** Course sans résumé de véhicule (le véhicule reste lisible par {@link #vehicleId()}). */
        public PayableRide(
                UUID rideId,
                RideStatus status,
                UUID driverId,
                UUID vehicleId,
                UUID shiftId,
                long announcedPriceXof,
                long amountDueXof) {
            this(rideId, status, driverId, vehicleId, shiftId, announcedPriceXof, amountDueXof, null);
        }
    }

    /**
     * Véhicule d'un paiement, schéma {@code VehicleSummary} du contrat ({@code Payment.vehicle}). {@code fleetNumber} est
     * {@code null} pour un véhicule sans numéro de flotte.
     */
    record PaymentVehicle(UUID id, String plateNumber, String fleetNumber) {

        public PaymentVehicle {
            Objects.requireNonNull(id, "id");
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
     * @param cancelledPayments paiements Wave en ligne {@code PENDING} que ce paiement vient d'annuler dans la même
     *     transaction (encaissement en espèces ou déclaration par le QR fixe, ADR 0009 et ADR 0082), chacun dans sa forme
     *     du sujet de la course, au statut {@code CANCELLED} et à sa nouvelle révision ; vide s'il n'y en a pas. Le module
     *     Courses n'écrit rien pour eux : il publie {@code PAYMENT_STATUS_CHANGED} pour chacun, avant {@code
     *     PAYMENT_RECEIVED}, à la révision de course de ce passage à {@code PAYEE}
     * @param statusChanged vrai si le paiement existait avant sa réussite (paiement mobile confirmé) : {@code
     *     PAYMENT_STATUS_CHANGED} est alors publié pour lui aussi, avant {@code PAYMENT_RECEIVED} ({@code
     *     websocket.md}, section 3.4)
     */
    record SucceededPayment(
            UUID paymentId,
            long amountXof,
            UUID recordedByDriverId,
            Instant occurredAt,
            PaymentMessage message,
            List<PaymentMessage> cancelledPayments,
            boolean statusChanged) {

        public SucceededPayment {
            Objects.requireNonNull(paymentId, "paymentId");
            Objects.requireNonNull(message, "message");
            if (amountXof < 0) {
                throw new IllegalArgumentException("Montant payé négatif.");
            }
            cancelledPayments = cancelledPayments == null ? List.of() : List.copyOf(cancelledPayments);
        }

        /** Paiement réussi dès sa création (espèces, déclaration par le QR fixe). */
        public SucceededPayment(
                UUID paymentId,
                long amountXof,
                UUID recordedByDriverId,
                Instant occurredAt,
                PaymentMessage message,
                List<PaymentMessage> cancelledPayments) {
            this(paymentId, amountXof, recordedByDriverId, occurredAt, message, cancelledPayments, false);
        }

        /** Paiement réussi qui n'annule aucun paiement en attente. */
        public SucceededPayment(
                UUID paymentId, long amountXof, UUID recordedByDriverId, Instant occurredAt, PaymentMessage message) {
            this(paymentId, amountXof, recordedByDriverId, occurredAt, message, List.of());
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
     * @param channel canal du contrat ({@code PaymentChannel})
     * @param status statut du contrat ({@code SUCCEEDED})
     * @param revision révision propre au paiement
     * @param recordedBy auteur de l'encaissement, {@code null} pour une action du système
     * @param vehicle véhicule d'une déclaration par le QR fixe du marchand, {@code null} sinon
     * @param declaredAt heure de la déclaration sur la tablette (déclaration par le QR fixe), {@code null} sinon
     */
    record PaymentMessage(
            UUID id,
            UUID rideId,
            String method,
            String channel,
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
            PaymentVehicle vehicle,
            Instant declaredAt,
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
                            channel,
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
                            vehicle,
                            declaredAt,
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
