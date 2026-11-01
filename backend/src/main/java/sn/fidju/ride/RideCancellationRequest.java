package sn.fidju.ride;

import java.time.Instant;
import sn.fidju.ride.HailedRideRequest.PointBody;

/**
 * Corps {@code RideCancellation} du contrat, tel que reçu, avant contrôle par {@link RideRules#cancellation}.
 *
 * <p>Porte un texte libre et une position : aucun {@code toString()} ne montre le motif ni de coordonnée.
 *
 * @param reason motif d'annulation, obligatoire (de 1 à 500 caractères)
 * @param position position de l'appareil, facultative : contrôlée, sans colonne ni journal ; elle n'est conservée qu'au
 *     travers de l'empreinte d'idempotence (pseudonymisation, pas anonymisation, supprimée avec la clé, #115)
 * @param occurredAt heure du geste sur l'appareil, si l'action a été mise en file
 */
record RideCancellationRequest(String reason, PointBody position, Instant occurredAt) {

    @Override
    public String toString() {
        return "RideCancellationRequest[motif et position masqués, occurredAt=" + occurredAt + "]";
    }
}
