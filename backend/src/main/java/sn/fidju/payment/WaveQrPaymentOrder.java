package sn.fidju.payment;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Déclaration « payé par Wave » par le QR fixe du marchand, contrôlée dans sa forme ({@link
 * PaymentRules#waveQrDeclaration}).
 *
 * @param rideId course déclarée payée (chemin de la route)
 * @param amountXof montant déclaré, au moins 0
 * @param occurredAt heure de la déclaration sur la tablette, tronquée à la milliseconde
 * @param idempotencyKey clé {@code Idempotency-Key} de la déclaration, gardée avec elle pour le journal
 */
record WaveQrPaymentOrder(UUID rideId, long amountXof, Instant occurredAt, UUID idempotencyKey) {

    WaveQrPaymentOrder {
        Objects.requireNonNull(rideId, "rideId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        if (amountXof < 0) {
            throw new IllegalArgumentException("Montant déclaré négatif.");
        }
    }
}
