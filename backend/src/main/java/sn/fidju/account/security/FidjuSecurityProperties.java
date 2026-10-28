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
 * @param tabletClientPattern expression régulière des identifiants de client des tablettes, autorisés pour le seul
 *     rôle {@code TABLET} ; vide pour n'accepter aucune tablette
 */
@ConfigurationProperties("fidju.security")
record FidjuSecurityProperties(
        @DefaultValue Oidc oidc, Map<String, Set<Role>> clients, String tabletClientPattern) {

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
