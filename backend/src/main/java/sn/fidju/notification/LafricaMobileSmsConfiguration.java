package sn.fidju.notification;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Locale;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

/**
 * Adaptateur LAfricaMobile de la passerelle SMS, actif avec {@code fidju.notification.sms.provider=lafricamobile}.
 * Valide les paramètres au démarrage : un paramètre manquant ou invalide empêche le démarrage, avec un message qui
 * nomme la propriété et ne reprend jamais sa valeur (identifiant, mot de passe, adresse : rien n'est cité).
 *
 * <p>Appels sortants (ADR 0062) : {@code https} obligatoire hors du profil {@code dev} ({@code http} refusé),
 * certificat vérifié par le magasin de confiance du JDK, aucun repli. Le client HTTP, propre à cet adaptateur, n'écrit
 * lui-même aucun journal applicatif, sauf si l'on pose les propriétés JVM de débogage {@code
 * jdk.httpclient.HttpClient.log}, {@code jdk.internal.httpclient.debug} ou {@code
 * jdk.internal.httpclient.disableHostnameVerification}, à ne jamais poser hors du poste de développement ; le corps
 * de la requête reste masqué par {@code Payload.toString()} par précaution.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "fidju.notification.sms", name = "provider", havingValue = "lafricamobile")
@EnableConfigurationProperties(LafricaMobileProperties.class)
class LafricaMobileSmsConfiguration {

    static final String PREFIX = "fidju.notification.sms.lafricamobile.";
    static final String DEV_PROFILE = "dev";
    static final int MAX_SENDER_LENGTH = 11;

    @Bean
    SmsGateway lafricaMobileSmsGateway(LafricaMobileProperties properties, Environment environment) {
        boolean dev = environment.acceptsProfiles(Profiles.of(DEV_PROFILE));
        URI apiUri = validate(properties, dev);
        return new LafricaMobileSmsGateway(httpClient(properties), apiUri, properties);
    }

    /**
     * @return l'adresse de l'API, validée
     * @throws IllegalStateException si un paramètre manque ou est invalide ; le message nomme la propriété, jamais sa
     *     valeur
     */
    static URI validate(LafricaMobileProperties properties, boolean dev) {
        URI apiUri = validateApiUrl(properties.apiUrl(), dev);
        require(properties.accountId(), "account-id", "FIDJU_NOTIFICATION_SMS_LAFRICAMOBILE_ACCOUNT_ID");
        require(properties.password(), "password", "FIDJU_NOTIFICATION_SMS_LAFRICAMOBILE_PASSWORD");
        require(properties.sender(), "sender", "FIDJU_NOTIFICATION_SMS_LAFRICAMOBILE_SENDER");
        String sender = properties.sender();
        if (sender.length() > MAX_SENDER_LENGTH || Character.isDigit(sender.charAt(0))) {
            throw new IllegalStateException(PREFIX + "sender doit compter de 1 à " + MAX_SENDER_LENGTH
                    + " caractères et ne pas commencer par un chiffre.");
        }
        requirePositive(properties.connectTimeout(), "connect-timeout");
        requirePositive(properties.readTimeout(), "read-timeout");
        return apiUri;
    }

    private static URI validateApiUrl(String value, boolean dev) {
        require(value, "api-url", "FIDJU_NOTIFICATION_SMS_LAFRICAMOBILE_API_URL");
        URI uri;
        try {
            uri = new URI(value.trim());
        } catch (URISyntaxException e) {
            // Sans la cause : son message reprend l'adresse reçue.
            throw new IllegalStateException(PREFIX + "api-url n'est pas une adresse valide.");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (uri.getHost() == null || uri.getUserInfo() != null) {
            throw new IllegalStateException(PREFIX + "api-url doit être une adresse absolue, sans identifiants.");
        }
        if (!scheme.equals("https") && !(dev && scheme.equals("http"))) {
            throw new IllegalStateException(PREFIX + "api-url doit commencer par https:// (http:// n'est admis que"
                    + " dans le profil dev).");
        }
        return uri;
    }

    private static void require(String value, String name, String variable) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(
                    PREFIX + name + " (" + variable + ") est obligatoire avec le fournisseur « lafricamobile ».");
        }
    }

    private static void requirePositive(Duration value, String name) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalStateException(PREFIX + name + " doit être une durée strictement positive.");
        }
    }

    /**
     * Client HTTP du JDK propre à cet adaptateur : délai de connexion borné, pas de redirection suivie sur un {@code
     * POST}, aucune confiance supplémentaire accordée aux certificats. L'échéance de l'échange entier est tenue par
     * {@link BoundedHttp}, non par le client.
     */
    static HttpClient httpClient(LafricaMobileProperties properties) {
        return HttpClient.newBuilder()
                .connectTimeout(properties.connectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }
}
