package sn.fidju.payment;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import sn.fidju.ride.RidePaymentUpdates.PayableRide;

/**
 * Ligne de la table {@code payments} (migration V21).
 *
 * <p>Le motif d'écart est un texte libre qui peut contenir des données personnelles : {@link #toString()} ne le montre
 * pas.
 *
 * @param shiftId service de la course, base du montant attendu de la remise de caisse (ADR 0012)
 * @param revision révision propre au paiement ({@code Payment.revision}), 1 à la création
 * @param amountXof montant encaissé (espèces) ou demandé (paiement mobile)
 * @param announcedPriceXof prix annoncé de la course, pour comparaison
 * @param amountDueXof montant dû de la course, pour comparaison
 * @param discrepancyReason motif d'écart (espèces), tel que reçu, ou {@code null}
 * @param recordedByUserId auteur ({@code sub} du jeton), {@code null} pour une action du système
 * @param recordedByRole rôle du contrat de l'auteur ({@code Actor.role}), {@code null} pour une action du système
 * @param occurredAt heure du geste sur l'appareil, information seulement (ADR 0015, point 6), ou {@code null}
 * @param createdAt heure de réception par le serveur, qui seule fait foi
 * @param completedAt heure de réussite, {@code null} tant que le paiement n'a pas réussi
 */
record StoredPayment(
        UUID id,
        UUID rideId,
        UUID shiftId,
        PaymentMethod method,
        PaymentStatus status,
        long revision,
        long amountXof,
        long announcedPriceXof,
        long amountDueXof,
        String discrepancyReason,
        UUID recordedByUserId,
        String recordedByRole,
        Instant occurredAt,
        Instant createdAt,
        Instant completedAt) {

    /** Rôle du contrat de l'auteur d'un encaissement en espèces. */
    static final String DRIVER_ROLE = "DRIVER";

    StoredPayment {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(rideId, "rideId");
        Objects.requireNonNull(method, "method");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(createdAt, "createdAt");
    }

    /**
     * Encaissement en espèces confirmé par le chauffeur : statut {@code SUCCEEDED} dès sa création, révision 1, montants
     * de la course repris pour comparaison, service de la course, réussi à l'heure de réception.
     *
     * @param now heure de réception par le serveur
     */
    static StoredPayment cash(UUID id, PayableRide ride, UUID driverId, CashPaymentOrder order, Instant now) {
        return new StoredPayment(
                id,
                ride.rideId(),
                ride.shiftId(),
                PaymentMethod.CASH,
                PaymentStatus.SUCCEEDED,
                1L,
                order.amountXof(),
                ride.announcedPriceXof(),
                ride.amountDueXof(),
                order.discrepancyReason(),
                driverId,
                DRIVER_ROLE,
                order.occurredAt(),
                now,
                now);
    }

    @Override
    public String toString() {
        return "StoredPayment[id=" + id + ", rideId=" + rideId + ", method=" + method + ", status=" + status
                + ", revision=" + revision + ", amountXof=" + amountXof + ", amountDueXof=" + amountDueXof
                + ", motif masqué]";
    }
}
