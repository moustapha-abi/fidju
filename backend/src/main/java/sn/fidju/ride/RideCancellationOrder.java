package sn.fidju.ride;

import java.time.Instant;
import java.util.Objects;
import sn.fidju.shared.GeoPoint;

/**
 * Corps {@code RideCancellation} contrôlé par {@link RideRules#cancellation}.
 *
 * @param reason motif, de 1 à 500 caractères, tel que reçu
 * @param position position de l'appareil, ou {@code null} : elle n'entre que dans l'empreinte d'idempotence (même
 *     corps, même réponse) et n'est ni conservée ni journalisée (minimisation, aucun consommateur dans cette partie)
 * @param occurredAt heure du geste sur l'appareil, tronquée à la milliseconde, ou {@code null} ; information seulement
 *     (ADR 0015, point 6)
 */
record RideCancellationOrder(String reason, GeoPoint position, Instant occurredAt) {

    RideCancellationOrder {
        Objects.requireNonNull(reason, "reason");
    }

    @Override
    public String toString() {
        return "RideCancellationOrder[motif et position masqués, occurredAt=" + occurredAt + "]";
    }
}
