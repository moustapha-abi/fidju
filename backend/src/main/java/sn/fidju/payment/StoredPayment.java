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
 * @param channel canal du paiement ({@code Payment.channel})
 * @param shiftId service de la course, base du montant attendu de la remise de caisse (ADR 0012)
 * @param revision révision propre au paiement ({@code Payment.revision}), 1 à la création
 * @param amountXof montant encaissé (espèces) ou demandé (paiement mobile)
 * @param announcedPriceXof prix annoncé de la course, pour comparaison
 * @param amountDueXof montant dû de la course, pour comparaison
 * @param discrepancyReason motif d'écart (espèces), tel que reçu, ou {@code null}
 * @param recordedByUserId auteur ({@code sub} du jeton), {@code null} pour une action du système
 * @param recordedByRole rôle du contrat de l'auteur ({@code Actor.role}), {@code null} pour une action du système
 * @param occurredAt heure du geste sur l'appareil, information seulement (ADR 0015, point 6), ou {@code null} ; pour une
 *     déclaration par le QR fixe, c'est l'heure de la déclaration ({@code Payment.declaredAt})
 * @param vehicleId véhicule de la tablette appelante (déclaration par le QR fixe), {@code null} sinon
 * @param vehiclePlateNumber immatriculation du véhicule à la déclaration, {@code null} sans véhicule
 * @param vehicleFleetNumber numéro de flotte du véhicule à la déclaration, {@code null} sans véhicule ou sans numéro
 * @param idempotencyKey {@code Idempotency-Key} de la déclaration par le QR fixe, {@code null} sinon
 * @param createdAt heure de réception par le serveur, qui seule fait foi
 * @param completedAt heure de réussite, {@code null} tant que le paiement n'a pas réussi
 */
record StoredPayment(
        UUID id,
        UUID rideId,
        UUID shiftId,
        PaymentMethod method,
        PaymentChannel channel,
        PaymentStatus status,
        long revision,
        long amountXof,
        long announcedPriceXof,
        long amountDueXof,
        String discrepancyReason,
        UUID recordedByUserId,
        String recordedByRole,
        Instant occurredAt,
        UUID vehicleId,
        String vehiclePlateNumber,
        String vehicleFleetNumber,
        UUID idempotencyKey,
        Instant createdAt,
        Instant completedAt) {

    /** Rôle du contrat de l'auteur d'un encaissement en espèces. */
    static final String DRIVER_ROLE = "DRIVER";

    StoredPayment {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(rideId, "rideId");
        Objects.requireNonNull(method, "method");
        Objects.requireNonNull(channel, "channel");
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
                PaymentChannel.CASH_COLLECTION,
                PaymentStatus.SUCCEEDED,
                1L,
                order.amountXof(),
                ride.announcedPriceXof(),
                ride.amountDueXof(),
                order.discrepancyReason(),
                driverId,
                DRIVER_ROLE,
                order.occurredAt(),
                null,
                null,
                null,
                null,
                now,
                now);
    }

    /**
     * Déclaration « payé par Wave » par le QR fixe du marchand ({@code declareWaveQrPayment}) : statut
     * {@code SUCCEEDED} dès sa création, révision 1, mode {@code WAVE}, canal {@code MERCHANT_QR_DECLARATION}, montant
     * égal au montant dû, chauffeur auteur, service et véhicule de la course, heure de la déclaration sur la tablette,
     * aucune référence de fournisseur, réussie à l'heure de réception.
     *
     * @param now heure de réception par le serveur
     */
    static StoredPayment waveQrDeclaration(
            UUID id, PayableRide ride, UUID driverId, WaveQrPaymentOrder order, Instant now) {
        return new StoredPayment(
                id,
                ride.rideId(),
                ride.shiftId(),
                PaymentMethod.WAVE,
                PaymentChannel.MERCHANT_QR_DECLARATION,
                PaymentStatus.SUCCEEDED,
                1L,
                order.amountXof(),
                ride.announcedPriceXof(),
                ride.amountDueXof(),
                null,
                driverId,
                DRIVER_ROLE,
                order.occurredAt(),
                ride.vehicle().id(),
                ride.vehicle().plateNumber(),
                ride.vehicle().fleetNumber(),
                order.idempotencyKey(),
                now,
                now);
    }

    /**
     * Ce paiement annulé ({@code CANCELLED}, « remplacé par un autre mode »), sa révision avancée de 1 : paiement Wave en
     * ligne {@code PENDING} annulé par un encaissement ou une déclaration (ADR 0009, ADR 0082, décision 2).
     */
    StoredPayment cancelled() {
        return new StoredPayment(
                id,
                rideId,
                shiftId,
                method,
                channel,
                PaymentStatus.CANCELLED,
                revision + 1,
                amountXof,
                announcedPriceXof,
                amountDueXof,
                discrepancyReason,
                recordedByUserId,
                recordedByRole,
                occurredAt,
                vehicleId,
                vehiclePlateNumber,
                vehicleFleetNumber,
                idempotencyKey,
                createdAt,
                completedAt);
    }

    @Override
    public String toString() {
        return "StoredPayment[id=" + id + ", rideId=" + rideId + ", method=" + method + ", status=" + status
                + ", revision=" + revision + ", amountXof=" + amountXof + ", amountDueXof=" + amountDueXof
                + ", motif masqué]";
    }
}
