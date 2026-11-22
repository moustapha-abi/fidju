package sn.fidju.tracking;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import sn.fidju.shared.GeoPoint;

/**
 * Faux fournisseur d'itinéraires, actif par défaut ({@code fidju.routing.provider} absent ou {@code fake}), tous profils
 * confondus : développement, recette et tests. Il ne contacte aucun service : la distance est la distance à vol d'oiseau
 * (haversine) et le temps en découle à une vitesse arbitraire de test ({@link #METERS_PER_SECOND}), qui ne dit rien de
 * la vitesse d'un tricycle. Il n'a de valeur que pour exercer le classement ; il ne se substitue pas à OSRM en
 * exploitation.
 *
 * <p>Toute autre valeur de {@code fidju.routing.provider} désactive ce faux fournisseur : seule la valeur {@code osrm}
 * active l'adaptateur réel ; toute autre valeur empêche le cœur de démarrer (aucun {@link RoutingService}).
 */
@Component
@ConditionalOnProperty(prefix = "fidju.routing", name = "provider", havingValue = "fake", matchIfMissing = true)
class FakeRoutingService implements RoutingService {

    /** Vitesse arbitraire du faux fournisseur, en mètres par seconde : valeur de test, pas une règle métier. */
    static final double METERS_PER_SECOND = 5.0;

    private static final double EARTH_RADIUS_METERS = 6_371_008.8;

    @Override
    public RouteEstimate route(GeoPoint from, GeoPoint to) {
        double distance = haversineMeters(from, to);
        return new RouteEstimate((int) Math.ceil(distance / METERS_PER_SECOND), (int) Math.round(distance));
    }

    static double haversineMeters(GeoPoint from, GeoPoint to) {
        double lat1 = Math.toRadians(from.lat());
        double lat2 = Math.toRadians(to.lat());
        double deltaLat = lat2 - lat1;
        double deltaLng = Math.toRadians(to.lng() - from.lng());
        double a = Math.pow(Math.sin(deltaLat / 2), 2)
                + Math.cos(lat1) * Math.cos(lat2) * Math.pow(Math.sin(deltaLng / 2), 2);
        return 2 * EARTH_RADIUS_METERS * Math.asin(Math.min(1.0, Math.sqrt(a)));
    }
}
