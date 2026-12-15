package sn.fidju.account;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Ticket du passager et échange avec Keycloak (préfixe {@code fidju.account.passenger-ticket}, L1-ACC-01, ADR 0077 et
 * 0086). Détail : {@code backend/README.md}, « Connexion du passager : ticket et échange avec Keycloak ».
 *
 * <p><b>Sans clé privée, rien n'est actif</b> : aucun {@link PassengerTokenIssuer} n'existe et le cœur démarre. Avec une
 * clé, les autres réglages obligatoires doivent être présents et valides, sinon le démarrage échoue avec un message qui
 * nomme la propriété (jamais la valeur de la clé). Les contrôles sont faits à la création du bean
 * ({@link PassengerTicketConfiguration}), pas ici : une erreur de liaison de Spring recopierait la valeur refusée.
 *
 * <p>La clé et les réglages voisins sont du texte, pour qu'aucune conversion de Spring ne puisse échouer sur la clé et la
 * recopier dans son message ; seuls les deux délais sont des {@link Duration}, sans lien avec la clé. La clé n'a pas de valeur par défaut et ne vient que de l'environnement (ou d'un secret monté) ;
 * {@link #toString()} ne la montre jamais. Aucune route Actuator autre que la santé n'est exposée.
 *
 * @param privateKey clé privée de signature du ticket : EC P-256, PKCS#8 en Base64 (enveloppe PEM admise) ; générée sur le
 *     serveur, une par environnement, hors du dépôt (ADR 0086). Vide ou absente : fonction fermée
 * @param issuer valeur de {@code iss} du ticket, égale au réglage {@code issuer} de l'extension Keycloak ; aucune valeur
 *     par défaut (obligatoire avec une clé)
 * @param audience valeur de {@code aud} du ticket, propre au flux, égale au réglage {@code audience} de l'extension ;
 *     aucune valeur par défaut (obligatoire avec une clé)
 * @param serverUrl adresse de Keycloak jointe par le réseau interne, sans le chemin du royaume (par exemple
 *     {@code http://keycloak:8080/auth}) ; obligatoire avec une clé
 * @param realm royaume ; {@code fidju}
 * @param connectTimeout délai de connexion à Keycloak (valeur technique) ; 2 secondes
 * @param readTimeout délai de réponse de Keycloak (valeur technique) ; 10 secondes
 */
@ConfigurationProperties("fidju.account.passenger-ticket")
record PassengerTicketProperties(
        String privateKey,
        String issuer,
        String audience,
        String serverUrl,
        @DefaultValue("fidju") String realm,
        @DefaultValue("2s") Duration connectTimeout,
        @DefaultValue("10s") Duration readTimeout) {

    static final String PREFIX = "fidju.account.passenger-ticket";

    /** Sans la clé, dont seule la présence est indiquée. */
    @Override
    public String toString() {
        return "PassengerTicketProperties[privateKey=" + (KeycloakAdminProperties.isBlank(privateKey) ? "absent" : "***")
                + ", issuer=" + issuer + ", audience=" + audience + ", serverUrl=" + serverUrl + ", realm=" + realm
                + ", connectTimeout=" + connectTimeout + ", readTimeout=" + readTimeout + "]";
    }
}
