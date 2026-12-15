package sn.fidju.account;

import java.time.Clock;
import java.util.logging.Level;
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

    /**
     * Journal {@code java.util.logging} du client HTTP du JDK ({@code HttpURLConnection}, sous {@link RestClient}) :
     * à {@code FINE}, c'est-à-dire à {@code DEBUG} par le pont de Spring Boot, il écrit la ligne de requête avec
     * l'adresse complète, donc le nom d'utilisateur cherché dans Keycloak (un nom opaque pour un passager, le numéro d'un compte
     * du personnel sans matricule, L1-ACC-01). Tenu par
     * une référence forte : {@code java.util.logging} ne garde que des références faibles, et le niveau d'un journal que
     * personne ne tient se perd au prochain passage du ramasse-miettes.
     */
    private static final java.util.logging.Logger JDK_HTTP_LOG =
            java.util.logging.Logger.getLogger("sun.net.www.protocol.http.HttpURLConnection");

    @Bean
    KeycloakAdmin keycloakAdmin(KeycloakAdminProperties properties, Clock clock) {
        silenceJdkHttpLog();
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

    /**
     * Fixe le journal du client HTTP du JDK à {@code INFO}, à chaque création du bean (après l'initialisation des
     * journaux, qui remet à zéro les niveaux de {@code java.util.logging}), quel que soit le fournisseur choisi.
     */
    static void silenceJdkHttpLog() {
        JDK_HTTP_LOG.setLevel(Level.INFO);
    }

    /** Client HTTP propre à l'administration Keycloak, avec ses délais ; il ne journalise ni requête ni réponse. */
    static RestClient restClient(KeycloakAdminProperties properties) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout((int) properties.connectTimeout().toMillis());
        requestFactory.setReadTimeout((int) properties.readTimeout().toMillis());
        return RestClient.builder().requestFactory(requestFactory).build();
    }
}
