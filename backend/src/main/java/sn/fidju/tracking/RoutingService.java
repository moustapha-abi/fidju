package sn.fidju.tracking;

import sn.fidju.shared.GeoPoint;

/**
 * Temps d'arrivée et distance d'itinéraire entre deux points ({@code docs/conception/evenements-modules.md}, section
 * 3.4 ; dossier de conception, section 6 : le classement des candidats se fait par temps d'arrivée calculé par OSRM,
 * « pas à vol d'oiseau »). Utilisé par le module {@code dispatch} ; le module {@code ride} s'en servira pour le temps
 * d'arrivée affiché au passager.
 *
 * <p>Deux implémentations : l'adaptateur OSRM auto-hébergé ({@code fidju.routing.provider=osrm}) et un faux fournisseur,
 * actif par défaut (développement, recette, tests). Les points sont des positions : aucune implémentation ne les
 * journalise.
 */
public interface RoutingService {

    /**
     * Itinéraire le plus rapide de {@code from} à {@code to}.
     *
     * @throws RoutingUnavailableException si le service d'itinéraires ne répond pas, répond en erreur ou ne trouve aucun
     *     itinéraire : l'appelant décide quoi faire (le message ne contient aucune coordonnée)
     */
    RouteEstimate route(GeoPoint from, GeoPoint to);

    /**
     * Résultat d'un calcul d'itinéraire.
     *
     * @param durationSeconds temps d'arrivée estimé, en secondes, au moins 0
     * @param distanceMeters distance d'itinéraire, en mètres, au moins 0
     */
    record RouteEstimate(int durationSeconds, int distanceMeters) {

        public RouteEstimate {
            if (durationSeconds < 0 || distanceMeters < 0) {
                throw new IllegalArgumentException("Durée et distance d'itinéraire : au moins 0.");
            }
        }
    }
}
