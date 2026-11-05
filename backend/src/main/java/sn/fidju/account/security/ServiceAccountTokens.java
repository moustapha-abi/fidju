package sn.fidju.account.security;

import java.util.Set;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Distingue le jeton du compte de service d'un client (flux client credentials) d'un jeton d'utilisateur (flux code
 * d'autorisation), pour la règle « Rôles selon le flux » du contrat 3.2.0 (section « Sécurité et rôles », point 1 ;
 * ADR 0040, point 3).
 *
 * <p>Le contrat retient le sujet ({@code sub}) comparé à l'identifiant du compte de service du client, « ou une
 * revendication équivalente posée par Keycloak lui-même ». Le cœur ne connaît pas l'identifiant du compte de service
 * d'une tablette sans droit d'administration supplémentaire dans Keycloak (C22, ADR 0040, point 8) : il retient donc la
 * revendication équivalente. Keycloak 26 pose sur le jeton du compte de service d'un client, par sa portée
 * {@code service_account} (attribuée d'office à tout client dont le compte de service est actif), la revendication
 * {@code client_id}, qui porte l'identifiant de ce client. Un jeton est celui du compte de service de son client quand
 * cette revendication est une chaîne égale à son client émetteur ({@code azp}) ; tout autre jeton est un jeton
 * d'utilisateur.
 *
 * <p>Le critère n'est jamais un nom d'utilisateur ({@code preferred_username}) ni le préfixe
 * {@code service-account-} : un nom d'utilisateur se choisit à la création d'un compte, une revendication de Keycloak
 * non.
 *
 * <p>Le nom de la revendication est réglable ({@code fidju.security.service-account-client-claim}), mais seulement dans
 * la liste fermée {@link #ALLOWED_CLIENT_CLAIMS} : toute autre valeur empêche le démarrage. Une revendication présente
 * dans tout jeton et toujours égale au client émetteur ({@code azp} lui-même) ferait passer chaque jeton d'utilisateur
 * pour celui du compte de service, et des revendications comme {@code sub}, {@code iss}, {@code aud}, {@code typ} ou
 * {@code preferred_username} n'ont pas ce sens : aucune n'est admise.
 */
final class ServiceAccountTokens {

    /** Revendication posée par la portée {@code service_account} de Keycloak 26. */
    static final String DEFAULT_CLIENT_CLAIM = "client_id";

    /**
     * Revendications admises : seulement {@code client_id}, nom posé par Keycloak 26 (version déployée en développement
     * et en recette). L'ancien nom {@code clientId} des versions antérieures n'est pas admis : aucune ne le demande.
     */
    static final Set<String> ALLOWED_CLIENT_CLAIMS = Set.of(DEFAULT_CLIENT_CLAIM);

    private final String clientClaim;

    /**
     * @throws IllegalStateException si {@code clientClaim} n'est pas dans {@link #ALLOWED_CLIENT_CLAIMS} (vide compris) :
     *     le cœur ne démarre pas
     */
    ServiceAccountTokens(String clientClaim) {
        if (clientClaim == null || !ALLOWED_CLIENT_CLAIMS.contains(clientClaim)) {
            throw new IllegalStateException("Réglage refusé : fidju.security.service-account-client-claim doit valoir"
                    + " l'une de " + ALLOWED_CLIENT_CLAIMS + " ; valeur reçue : « " + clientClaim + " ».");
        }
        this.clientClaim = clientClaim;
    }

    /** Vrai si le jeton est celui du compte de service de son client émetteur. */
    boolean isServiceAccountToken(Jwt jwt) {
        String authorizedParty = jwt.getClaimAsString(KeycloakRoleConverter.AUTHORIZED_PARTY_CLAIM);
        if (authorizedParty == null || authorizedParty.isBlank()) {
            return false;
        }
        return jwt.getClaims().get(clientClaim) instanceof String client && client.equals(authorizedParty);
    }
}
