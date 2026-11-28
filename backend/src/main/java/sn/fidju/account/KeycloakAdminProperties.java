package sn.fidju.account;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Administration des comptes Keycloak (préfixe {@code fidju.account.keycloak-admin}). Détail : {@code backend/README.md},
 * « Annuaire des comptes ».
 *
 * <p>Le secret du compte de service n'a pas de valeur par défaut et ne vient que de l'environnement
 * ({@code FIDJU_KC_BACKEND_CLIENT_SECRET}) ; {@link #toString()} ne le montre jamais (C22).
 *
 * @param provider {@code fake} (faux fournisseur en mémoire, fixé par les profils {@code dev} et {@code recette}) ou
 *     {@code keycloak} ; sans valeur par défaut : vide ou absent, le cœur ne démarre pas
 * @param serverUrl adresse de Keycloak, sans le chemin du royaume (par exemple {@code http://keycloak:8080/auth}) ;
 *     obligatoire avec {@code keycloak}
 * @param realm royaume ; {@code fidju}
 * @param clientId client confidentiel du cœur ; {@code fidju-backend}
 * @param clientSecret secret du client ; obligatoire avec {@code keycloak}
 * @param connectTimeout délai de connexion à Keycloak (valeur technique) ; 2 secondes
 * @param readTimeout délai de réponse de Keycloak (valeur technique) ; 10 secondes
 */
@ConfigurationProperties("fidju.account.keycloak-admin")
record KeycloakAdminProperties(
        String provider,
        String serverUrl,
        @DefaultValue("fidju") String realm,
        @DefaultValue("fidju-backend") String clientId,
        String clientSecret,
        @DefaultValue("2s") Duration connectTimeout,
        @DefaultValue("10s") Duration readTimeout) {

    static final String FAKE = "fake";
    static final String KEYCLOAK = "keycloak";

    /** Sans le secret, dont seule la présence est indiquée. */
    @Override
    public String toString() {
        return "KeycloakAdminProperties[provider=" + provider + ", serverUrl=" + serverUrl + ", realm=" + realm
                + ", clientId=" + clientId + ", clientSecret=" + (isBlank(clientSecret) ? "absent" : "***")
                + ", connectTimeout=" + connectTimeout + ", readTimeout=" + readTimeout + "]";
    }

    static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
