package sn.fidju.payment;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Envoi d'un reçu par SMS demandé ({@code evenements-modules.md}, section 3.8), consommé par le module
 * {@code notification} après validation de la transaction. Identifiants seulement : ni numéro, ni texte, ni montant.
 *
 * @param dispatchId demande d'envoi : au plus un SMS par valeur
 */
public record RideReceiptSmsRequested(UUID receiptId, UUID rideId, UUID dispatchId, Instant occurredAt) {

    public RideReceiptSmsRequested {
        Objects.requireNonNull(receiptId, "receiptId");
        Objects.requireNonNull(rideId, "rideId");
        Objects.requireNonNull(dispatchId, "dispatchId");
        Objects.requireNonNull(occurredAt, "occurredAt");
    }
}
