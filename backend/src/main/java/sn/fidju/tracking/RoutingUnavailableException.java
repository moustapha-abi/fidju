package sn.fidju.tracking;

/**
 * Le service d'itinéraires ({@link RoutingService}) n'a pas pu rendre un itinéraire : panne, délai dépassé, réponse
 * inattendue ou aucun itinéraire entre les deux points. Le message et la cause ne contiennent jamais de coordonnée.
 */
public class RoutingUnavailableException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public RoutingUnavailableException(String message) {
        super(message);
    }
}
