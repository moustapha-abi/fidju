package sn.fidju.ride;

import java.time.Instant;

/**
 * Destination d'une course hélée donnée par son chauffeur ({@code setRideDropoff}), après contrôle du corps.
 *
 * @param dropoff destination contrôlée (point, libellé d'au plus 200 caractères)
 * @param occurredAt heure de l'action sur l'appareil, tronquée à la milliseconde, ou {@code null} ; information
 *     seulement (ADR 0015, point 6)
 */
record RideDropoffOrder(Place dropoff, Instant occurredAt) {

    @Override
    public String toString() {
        return "RideDropoffOrder[destination masquée, occurredAt=" + occurredAt + "]";
    }
}
