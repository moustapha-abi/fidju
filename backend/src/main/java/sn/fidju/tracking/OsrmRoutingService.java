package sn.fidju.tracking;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.RestClient;
import sn.fidju.shared.GeoPoint;

/**
 * Adaptateur OSRM du {@link RoutingService} : {@code GET {base}/route/v1/driving/{lng},{lat};{lng},{lat}?overview=false}
 * (service Route d'OSRM, ordre longitude puis latitude). Le nom de profil du chemin est conventionnel : le serveur
 * {@code osrm-routed} sert les données préparées avec le profil {@code tricycle} de {@code infra/osrm}, quel que soit
 * le nom donné dans l'URL.
 *
 * <p>Toute défaillance (réseau, délai, statut d'erreur, {@code code} différent de {@code Ok}, aucun itinéraire,
 * valeurs absentes ou hors bornes) devient une {@link RoutingUnavailableException}. Ni l'adresse appelée ni les points
 * ne sont journalisés ni repris dans l'exception : l'adresse contient les coordonnées ; seule la classe de l'erreur est
 * journalisée.
 */
class OsrmRoutingService implements RoutingService {

    private static final Logger log = LoggerFactory.getLogger(OsrmRoutingService.class);

    private final RestClient client;
    private final String routeBase;

    OsrmRoutingService(RestClient client, URI baseUri) {
        this.client = client;
        String base = baseUri.toString();
        this.routeBase = (base.endsWith("/") ? base.substring(0, base.length() - 1) : base) + "/route/v1/driving/";
    }

    @Override
    public RouteEstimate route(GeoPoint from, GeoPoint to) {
        URI uri = URI.create(routeBase + coordinates(from) + ";" + coordinates(to) + "?overview=false");
        JsonNode body;
        try {
            body = client.get().uri(uri).retrieve().body(JsonNode.class);
        } catch (RuntimeException e) {
            log.warn("Itinéraire OSRM indisponible : {}.", e.getClass().getSimpleName());
            throw new RoutingUnavailableException("Service d'itinéraires indisponible.");
        }
        return parse(body);
    }

    /** Lit la réponse du service Route ; exposé au paquet pour les tests. */
    static RouteEstimate parse(JsonNode body) {
        if (body == null || !"Ok".equals(body.path("code").asText())) {
            throw new RoutingUnavailableException("Aucun itinéraire rendu par le service d'itinéraires.");
        }
        JsonNode route = body.path("routes").path(0);
        JsonNode duration = route.path("duration");
        JsonNode distance = route.path("distance");
        if (!duration.isNumber() || !distance.isNumber()) {
            throw new RoutingUnavailableException("Réponse inattendue du service d'itinéraires.");
        }
        double seconds = duration.asDouble();
        double meters = distance.asDouble();
        if (!(seconds >= 0) || !(meters >= 0) || seconds > Integer.MAX_VALUE || meters > Integer.MAX_VALUE) {
            throw new RoutingUnavailableException("Réponse inattendue du service d'itinéraires.");
        }
        return new RouteEstimate((int) Math.ceil(seconds), (int) Math.round(meters));
    }

    private static String coordinates(GeoPoint point) {
        return String.format(Locale.ROOT, "%.6f,%.6f", point.lng(), point.lat());
    }
}
