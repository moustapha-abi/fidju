package sn.fidju.account;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.util.StringUtils;

/**
 * Émetteur des jetons du passager ({@link PassengerTokenIssuer}) : créé <b>seulement si une clé privée de signature du
 * ticket est réglée</b> ({@code fidju.account.passenger-ticket.private-key}, variable
 * {@code FIDJU_ACCOUNT_PASSENGER_TICKET_PRIVATE_KEY}). Sans clé, aucun bean : le cœur démarre comme avant et
 * {@link PassengerLoginService} refuse la connexion avant de consommer le code (ADR 0086 : « clé absente : route
 * fermée »). Aucun faux émetteur : la connexion en développement et en recette avec le faux fournisseur SMS reste à
 * décider (ADR 0077).
 *
 * <p>Avec une clé, tout réglage manquant ou invalide (clé illisible, autre que EC P-256, émetteur, audience, adresse de
 * Keycloak, royaume, délais) empêche le démarrage. Le message nomme la propriété, jamais la clé.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PassengerTicketProperties.class)
class PassengerTicketConfiguration {

    @Bean
    @Conditional(PrivateKeyConfigured.class)
    PassengerTokenIssuer passengerTokenIssuer(PassengerTicketProperties properties, Clock clock) {
        PassengerTicketSigner signer = signer(properties);
        URI tokenUri = tokenUri(properties);
        Duration connectTimeout = timeout("connect-timeout", properties.connectTimeout());
        Duration readTimeout = timeout("read-timeout", properties.readTimeout());
        // Le ticket ne doit jamais passer par un mandataire ni être renvoyé à une autre adresse : aucun mandataire,
        // aucune redirection (ADR 0086 : « le cœur, par le réseau interne »). HTTP/1.1 : pas de montée en version.
        HttpClient http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER)
                .proxy(HttpClient.Builder.NO_PROXY)
                .connectTimeout(connectTimeout)
                .build();
        return new KeycloakPassengerTokenIssuer(signer, http, tokenUri, connectTimeout, readTimeout, clock);
    }

    private static PassengerTicketSigner signer(PassengerTicketProperties properties) {
        required("issuer", properties.issuer());
        required("audience", properties.audience());
        try {
            return PassengerTicketSigner.create(properties.privateKey(), properties.issuer(), properties.audience());
        } catch (IllegalArgumentException e) {
            // Texte fixe de PassengerTicketSigner (jamais la clé) ; la cause n'est pas gardée.
            throw new IllegalStateException(PassengerTicketProperties.PREFIX + ".private-key"
                    + " (FIDJU_ACCOUNT_PASSENGER_TICKET_PRIVATE_KEY), "
                    + PassengerTicketProperties.PREFIX + ".issuer ou " + PassengerTicketProperties.PREFIX
                    + ".audience invalide : " + e.getMessage() + " La valeur n'est pas reproduite.");
        }
    }

    private static URI tokenUri(PassengerTicketProperties properties) {
        required("server-url", properties.serverUrl());
        required("realm", properties.realm());
        String server = properties.serverUrl().strip();
        URI base;
        try {
            base = URI.create(server);
        } catch (IllegalArgumentException e) {
            throw invalid("server-url", "adresse illisible");
        }
        if (base.getHost() == null || !("http".equals(base.getScheme()) || "https".equals(base.getScheme()))
                || base.getRawQuery() != null || base.getRawFragment() != null || base.getRawUserInfo() != null) {
            throw invalid("server-url", "une adresse http:// ou https:// sans identifiants, requête ni ancre est attendue");
        }
        String realm = org.springframework.web.util.UriUtils.encodePathSegment(
                properties.realm().strip(), java.nio.charset.StandardCharsets.UTF_8);
        return URI.create((server.endsWith("/") ? server.substring(0, server.length() - 1) : server)
                + "/realms/" + realm + "/protocol/openid-connect/token");
    }

    private static Duration timeout(String name, Duration value) {
        if (value == null || value.isZero() || value.isNegative() || value.compareTo(Duration.ofMinutes(5)) > 0) {
            throw invalid(name, "une durée positive d'au plus 5 minutes est attendue");
        }
        return value;
    }

    private static void required(String name, String value) {
        if (!StringUtils.hasText(value)) {
            throw new IllegalStateException(PassengerTicketProperties.PREFIX + "." + name
                    + " est obligatoire quand une clé privée de signature du ticket est réglée"
                    + " (FIDJU_ACCOUNT_PASSENGER_TICKET_" + name.toUpperCase(java.util.Locale.ROOT).replace('-', '_')
                    + ").");
        }
    }

    private static IllegalStateException invalid(String name, String reason) {
        return new IllegalStateException(PassengerTicketProperties.PREFIX + "." + name + " invalide : " + reason + ".");
    }

    /**
     * Une clé non vide est réglée. Lue dans l'environnement, jamais journalisée ; la condition ne renvoie aucun message
     * qui la reprendrait.
     */
    static final class PrivateKeyConfigured implements org.springframework.context.annotation.Condition {

        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return StringUtils.hasText(context.getEnvironment().getProperty(PassengerTicketProperties.PREFIX + ".private-key"));
        }
    }
}
