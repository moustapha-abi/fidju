package sn.fidju.safety;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import sn.fidju.shared.GeoPoint;

/**
 * Déclenchement d'une alerte de sécurité contrôlé ({@link SafetyRules#order}).
 *
 * <p>Porte une position : {@link #toString()} ne montre que la course ({@link GeoPoint#toString()} masque aussi les
 * coordonnées).
 *
 * @param rideId course concernée
 * @param position position du déclenchement, ou {@code null} si l'appareil n'en a pas envoyé
 * @param occurredAt heure du geste sur l'appareil, tronquée à la milliseconde, ou {@code null} : information seulement,
 *     jamais conservée ni utilisée (l'alerte porte l'heure du serveur, ADR 0015) ; elle n'entre que dans l'empreinte de
 *     l'idempotence
 */
record SafetyAlertOrder(UUID rideId, GeoPoint position, Instant occurredAt) {

    SafetyAlertOrder {
        Objects.requireNonNull(rideId, "rideId");
    }

    @Override
    public String toString() {
        return "SafetyAlertOrder[rideId=" + rideId + ", position masquée]";
    }
}
