package sn.fidju.ride;

import java.util.Objects;
import java.util.UUID;
import sn.fidju.shared.GeoPoint;

/**
 * Lieu de départ ou d'arrivée (schéma {@code Place} du contrat), déjà contrôlé.
 *
 * <p>Donnée de position : {@link #toString()} ne montre ni le point ni le libellé, qui peut désigner une adresse.
 *
 * @param label libellé lisible, {@code null} s'il est absent ; au plus 200 caractères
 * @param landmarkId repère choisi, {@code null} s'il est absent
 */
record Place(GeoPoint point, String label, UUID landmarkId) {

    Place {
        Objects.requireNonNull(point, "point");
    }

    @Override
    public String toString() {
        return "Place[coordonnées et libellé masqués]";
    }
}
