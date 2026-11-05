package sn.fidju.ride;

import java.util.List;
import java.util.UUID;
import sn.fidju.ride.RideViews.PointView;

/**
 * Schéma {@code Landmark} du contrat : repère local de Ziguinchor (table {@code landmarks}, migration V20). La catégorie,
 * la source et l'identifiant OSM, conservés en base, n'appartiennent pas au schéma et ne sont pas servis.
 *
 * @param id identifiant (UUID v7 fixé par la migration)
 * @param name nom d'usage du repère
 * @param neighborhood quartier, {@code null} s'il est inconnu
 * @param point point WGS84 du repère
 */
record Landmark(UUID id, String name, String neighborhood, PointView point) {

    /**
     * Schéma {@code LandmarkPage} du contrat.
     *
     * @param nextCursor curseur de la page suivante, {@code null} sur la dernière page
     */
    record Page(List<Landmark> items, String nextCursor) {

        Page {
            items = List.copyOf(items);
        }
    }
}
