package sn.fidju.account.security;

import java.util.Map;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import sn.fidju.account.Role;

/**
 * Réglages de la vérification des jetons (préfixe {@code fidju.security}).
 *
 * @param oidc émetteur, clés et audience attendus
 * @param clients rôles autorisés par client émetteur ({@code azp}) ; un client absent est refusé
 * @param tabletClientPattern expression régulière des identifiants de client des tablettes, autorisés pour les seuls
 *     rôles {@code DRIVER} et {@code TABLET} (ADR 0040, point 1) ; vide pour n'accepter aucune tablette
 * @param serviceAccountClientClaim revendication posée par Keycloak sur le seul jeton du compte de service d'un client,
 *     dont la valeur est l'identifiant de ce client ; elle distingue ce jeton d'un jeton d'utilisateur (contrat 3.2.0,
 *     « Rôles selon le flux ») ; {@code client_id} par défaut (portée {@code service_account} de Keycloak 26), seule
 *     valeur admise ({@link ServiceAccountTokens#ALLOWED_CLIENT_CLAIMS}) : toute autre empêche le démarrage
 */
@ConfigurationProperties("fidju.security")
record FidjuSecurityProperties(
        @DefaultValue Oidc oidc,
        Map<String, Set<Role>> clients,
        String tabletClientPattern,
        @DefaultValue(ServiceAccountTokens.DEFAULT_CLIENT_CLAIM) String serviceAccountClientClaim) {

    FidjuSecurityProperties {
        clients = clients == null ? Map.of() : Map.copyOf(clients);
    }

    /**
     * @param issuerUri émetteur attendu (claim {@code iss}) ; vide : tous les jetons sont refusés
     * @param jwkSetUri adresse des clés publiques du royaume ; vide : déduite de l'émetteur
     * @param audience audience attendue (claim {@code aud}) ; vide : tous les jetons sont refusés
     */
    record Oidc(String issuerUri, String jwkSetUri, String audience) {}
}
