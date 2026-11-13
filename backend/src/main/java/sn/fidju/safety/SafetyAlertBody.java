package sn.fidju.safety;

import java.time.Instant;
import java.util.UUID;

/**
 * Corps {@code SafetyAlertCreate} du contrat, tel que reçu, avant contrôle par {@link SafetyRules#order}.
 *
 * <p>Porte une position : aucun {@code toString()} ne montre de coordonnée.
 *
 * @param rideId course concernée, obligatoire
 * @param position position du déclenchement envoyée par l'appareil, facultative (schéma {@code Point}) : seule la position
 *     du déclenchement part du téléphone du passager, la position suivie ensuite est celle de la tablette
 * @param occurredAt heure du geste sur l'appareil : information seulement, jamais une heure de référence (ADR 0015)
 */
record SafetyAlertBody(UUID rideId, PointBody position, Instant occurredAt) {

    @Override
    public String toString() {
        return "SafetyAlertBody[rideId=" + rideId + ", position masquée, occurredAt=" + occurredAt + "]";
    }

    /** Schéma {@code Point} reçu ; nombres facultatifs ici pour distinguer un champ absent. */
    record PointBody(Double lat, Double lng) {

        @Override
        public String toString() {
            return "Point[coordonnées masquées]";
        }
    }
}
