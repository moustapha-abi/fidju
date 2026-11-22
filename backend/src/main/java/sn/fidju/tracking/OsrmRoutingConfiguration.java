package sn.fidju.tracking;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.Locale;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Adaptateur OSRM du service d'itinéraires, actif avec {@code fidju.routing.provider=osrm}. Valide les paramètres au
 * démarrage : un paramètre manquant ou invalide empêche le démarrage, avec un message qui nomme la propriété et la
 * variable d'environnement.
 *
 * <p>Le serveur OSRM est auto-hébergé (dossier de conception, section 4) : les positions ne sortent pas de
 * l'infrastructure de FIDJU. Le client HTTP, propre à l'adaptateur, n'écrit lui-même aucun journal.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "fidju.routing", name = "provider", havingValue = "osrm")
@EnableConfigurationProperties(OsrmProperties.class)
class OsrmRoutingConfiguration {

    static final String PREFIX = "fidju.routing.osrm.";

    @Bean
    RoutingService osrmRoutingService(OsrmProperties properties) {
        URI baseUri = validate(properties);
        return new OsrmRoutingService(restClient(properties), baseUri);
    }

    /**
     * @return l'adresse de base du serveur, validée
     * @throws IllegalStateException si un paramètre manque ou est invalide
     */
    static URI validate(OsrmProperties properties) {
        String value = properties.baseUrl();
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(
                    PREFIX + "base-url (FIDJU_ROUTING_OSRM_BASE_URL) est obligatoire avec le fournisseur « osrm ».");
        }
        URI uri;
        try {
            uri = new URI(value.trim());
        } catch (URISyntaxException e) {
            // Sans la cause : son message reprend l'adresse reçue.
            throw new IllegalStateException(PREFIX + "base-url n'est pas une adresse valide.");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (uri.getHost() == null || uri.getUserInfo() != null || !(scheme.equals("http") || scheme.equals("https"))) {
            throw new IllegalStateException(
                    PREFIX + "base-url doit être une adresse http(s) absolue, sans identifiants.");
        }
        requirePositive(properties.connectTimeout(), "connect-timeout");
        requirePositive(properties.readTimeout(), "read-timeout");
        return uri;
    }

    private static void requirePositive(Duration value, String name) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalStateException(PREFIX + name + " doit être une durée strictement positive.");
        }
    }

    static RestClient restClient(OsrmProperties properties) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout((int) properties.connectTimeout().toMillis());
        requestFactory.setReadTimeout((int) properties.readTimeout().toMillis());
        return RestClient.builder().requestFactory(requestFactory).build();
    }
}
