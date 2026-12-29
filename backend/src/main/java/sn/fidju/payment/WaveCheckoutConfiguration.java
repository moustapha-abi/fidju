package sn.fidju.payment;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

/**
 * Choix de la passerelle Wave ({@code fidju.payment.wave.checkout.provider}). Vide : paiement Wave en ligne fermé.
 * Réglage invalide : le cœur ne démarre pas, avec un message qui nomme la propriété sans reprendre sa valeur.
 * {@code https} obligatoire hors du profil {@code dev} pour l'adresse de l'API.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(WaveCheckoutProperties.class)
class WaveCheckoutConfiguration {

    static final String PREFIX = "fidju.payment.wave.checkout.";

    private static final Logger log = LoggerFactory.getLogger(WaveCheckoutConfiguration.class);

    @Bean
    WaveCheckoutGateway waveCheckoutGateway(WaveCheckoutProperties properties, Environment environment) {
        return gateway(properties, environment.acceptsProfiles(Profiles.of("dev")));
    }

    static WaveCheckoutGateway gateway(WaveCheckoutProperties properties, boolean dev) {
        String provider = properties.provider() == null ? "" : properties.provider().trim();
        switch (provider) {
            case "" -> {
                return new DisabledWaveCheckoutGateway();
            }
            case "fake" -> {
                requirePositive(properties.defaultSessionTtl(), "default-session-ttl");
                log.warn("Paiement Wave en ligne : faux fournisseur, aucun paiement réel.");
                return new FakeWaveCheckoutGateway();
            }
            case "wave" -> {
                requireUrl(properties.baseUrl(), "base-url", dev);
                requireText(properties.apiKey(), "api-key");
                requireUrl(properties.successUrl(), "success-url", false);
                requireUrl(properties.errorUrl(), "error-url", false);
                requirePositive(properties.connectTimeout(), "connect-timeout");
                requirePositive(properties.readTimeout(), "read-timeout");
                requirePositive(properties.defaultSessionTtl(), "default-session-ttl");
                return new HttpWaveCheckoutGateway(properties);
            }
            default -> throw new IllegalStateException(PREFIX + "provider doit être vide, « fake » ou « wave ».");
        }
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(PREFIX + name + " est obligatoire avec le fournisseur « wave ».");
        }
    }

    private static void requireUrl(String value, String name, boolean httpAllowed) {
        requireText(value, name);
        URI uri;
        try {
            uri = new URI(value.trim());
        } catch (URISyntaxException e) {
            // Sans la cause : son message reprend l'adresse reçue.
            throw new IllegalStateException(PREFIX + name + " n'est pas une adresse valide.");
        }
        boolean scheme = "https".equalsIgnoreCase(uri.getScheme())
                || (httpAllowed && "http".equalsIgnoreCase(uri.getScheme()));
        if (!scheme || uri.getHost() == null || uri.getUserInfo() != null) {
            throw new IllegalStateException(
                    PREFIX + name + " doit être une adresse absolue en https://, sans identifiants.");
        }
    }

    private static void requirePositive(Duration value, String name) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalStateException(PREFIX + name + " doit être une durée strictement positive.");
        }
    }
}
