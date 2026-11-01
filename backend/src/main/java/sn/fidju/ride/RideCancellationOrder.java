package sn.fidju.ride;

import java.time.Instant;
import java.util.Objects;
import sn.fidju.shared.GeoPoint;

/**
 * Corps {@code RideCancellation} contrôlé par {@link RideRules#cancellation}.
 *
 * @param reason motif, de 1 à 500 caractères, tel que reçu
 * @param position position de l'appareil, ou {@code null} : sans colonne ni journal (minimisation, aucun consommateur
 *     dans cette partie), elle entre dans l'empreinte SHA-256 non salée de la requête (même corps, même réponse). La
 *     position n'est donc conservée qu'au travers de l'empreinte d'idempotence ; c'est une pseudonymisation, pas une
 *     anonymisation (une empreinte de coordonnées se retrouve par force brute), supprimée avec la clé (#115)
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
