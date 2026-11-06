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
     * et publiée ({@link RideStatusChanged}). Une course qui n'est pas {@code TERMINEE} ne change pas. Exige une
     * transaction en cours.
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
     */
    record SucceededPayment(UUID paymentId, long amountXof, UUID recordedByDriverId, Instant occurredAt) {

        public SucceededPayment {
            Objects.requireNonNull(paymentId, "paymentId");
            if (amountXof < 0) {
                throw new IllegalArgumentException("Montant payé négatif.");
            }
        }
    }
}
