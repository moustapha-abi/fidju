package sn.fidju.account;

import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Choix de l'administration Keycloak ({@link KeycloakAdmin}) selon {@code fidju.account.keycloak-admin.provider} :
 * {@code fake} (défaut) ou {@code keycloak}. Toute autre valeur, ou {@code keycloak} sans adresse ou sans secret,
 * empêche le démarrage avec un message qui nomme la propriété (sans jamais reprendre le secret).
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(KeycloakAdminProperties.class)
class KeycloakAdminConfiguration {

    @Bean
    KeycloakAdmin keycloakAdmin(KeycloakAdminProperties properties, Clock clock) {
        String provider = properties.provider() == null ? "" : properties.provider();
        return switch (provider) {
            case KeycloakAdminProperties.FAKE -> new FakeKeycloakAdmin();
            case KeycloakAdminProperties.KEYCLOAK -> new KeycloakHttpAdmin(restClient(properties), properties, clock);
            default -> throw new IllegalStateException("fidju.account.keycloak-admin.provider doit valoir « fake » ou"
                    + " « keycloak » ; valeur reçue : « " + provider + " ».");
        };
    }

    /** Client HTTP propre à l'administration Keycloak, avec ses délais ; il ne journalise ni requête ni réponse. */
    static RestClient restClient(KeycloakAdminProperties properties) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout((int) properties.connectTimeout().toMillis());
        requestFactory.setReadTimeout((int) properties.readTimeout().toMillis());
        return RestClient.builder().requestFactory(requestFactory).build();
    }
}
