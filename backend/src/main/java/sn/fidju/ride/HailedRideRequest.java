package sn.fidju.ride;

import java.time.Instant;
import java.util.UUID;

/**
 * Corps {@code HailedRideCreate} du contrat, tel que reçu, avant contrôle par {@link RideRules}.
 *
 * <p>Porte des positions : aucun {@code toString()} ne montre de coordonnée ni de libellé.
 *
 * @param pickup départ, obligatoire (schéma {@code Point})
 * @param dropoff arrivée, facultative (schéma {@code Place})
 * @param occurredAt heure du geste sur la tablette, si l'action a été mise en file
 */
record HailedRideRequest(PointBody pickup, PlaceBody dropoff, Instant occurredAt) {

    @Override
    public String toString() {
        return "HailedRideRequest[positions masquées, occurredAt=" + occurredAt + "]";
    }

    /** Schéma {@code Point} reçu ; nombres facultatifs ici pour distinguer un champ absent. */
    record PointBody(Double lat, Double lng) {

        @Override
        public String toString() {
            return "Point[coordonnées masquées]";
        }
    }

    /** Schéma {@code Place} reçu. */
    record PlaceBody(PointBody point, String label, UUID landmarkId) {

        @Override
        public String toString() {
            return "Place[coordonnées et libellé masqués]";
        }
    }
}
