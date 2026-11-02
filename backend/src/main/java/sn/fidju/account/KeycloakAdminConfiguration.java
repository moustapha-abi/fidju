package sn.fidju.account;

import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Choix de l'administration Keycloak ({@link KeycloakAdmin}) selon {@code fidju.account.keycloak-admin.provider} :
 * {@code fake} ou {@code keycloak}, sans valeur par défaut. Une valeur vide ou absente, toute autre valeur, ou
 * {@code keycloak} sans adresse ou sans secret, empêche le démarrage avec un message qui nomme la propriété (sans
 * jamais reprendre le secret). {@code fake} est signalé par un avertissement au démarrage.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(KeycloakAdminProperties.class)
class KeycloakAdminConfiguration {

    private static final Logger log = LoggerFactory.getLogger(KeycloakAdminConfiguration.class);

    @Bean
    KeycloakAdmin keycloakAdmin(KeycloakAdminProperties properties, Clock clock) {
        String provider = properties.provider() == null ? "" : properties.provider();
        if (provider.isBlank()) {
            throw new IllegalStateException("fidju.account.keycloak-admin.provider (FIDJU_KC_ADMIN_PROVIDER) est"
                    + " obligatoire : « fake » ou « keycloak ».");
        }
        return switch (provider) {
            case KeycloakAdminProperties.FAKE -> {
                log.warn("Administration des comptes : faux fournisseur Keycloak actif (fidju.account.keycloak-admin"
                        + ".provider=fake). Aucun compte n'est créé dans Keycloak ; les comptes créés ne peuvent pas se"
                        + " connecter.");
                yield new FakeKeycloakAdmin(clock);
            }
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
